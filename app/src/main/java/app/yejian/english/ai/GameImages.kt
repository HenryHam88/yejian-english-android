package app.yejian.english.ai

import app.yejian.english.ai.config.ChatRequest
import app.yejian.english.ai.config.ConnTest
import app.yejian.english.domain.game.DepictVerdict
import app.yejian.english.domain.game.Depictability
import app.yejian.english.domain.game.GameJson
import app.yejian.english.domain.game.GameText
import app.yejian.english.domain.game.GameWord
import app.yejian.english.domain.game.ImagePrompt
import app.yejian.english.domain.importer.Hashing
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 「生图」用途实际用的模型（设置 → AI 模型 → 生图）。key 是密钥：只在后台线程取。 */
data class ImageModel(val baseUrl: String, val key: String, val model: String, val providerId: String, val concurrency: Int, val label: String = model) {
    val gateKey: String get() = Concurrency.key(providerId, model)
}

/** 画一张图，返回图片原始字节（PNG / JPEG / WebP）。并发与退避由调用方（GameImageService）统一套 ModelGates。 */
fun interface ImageGenerator { suspend fun generate(prompt: String): ByteArray }

/** 标准 images/generations（与「测试连接」同一个接口和请求体）；返回 b64_json 或 url 都支持。 */
class HttpImageGenerator(private val m: ImageModel, private val client: OkHttpClient = imageClient) : ImageGenerator {
    override suspend fun generate(prompt: String): ByteArray = withContext(AiDispatch.io) {
        val b = m.baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions")
        val url = if (b.endsWith("/images/generations")) b else "$b/images/generations"
        val body = buildJsonObject { put("model", m.model.trim()); put("prompt", prompt); put("n", 1) }
        val rb = Request.Builder().url(url).post(body.toString().toRequestBody("application/json".toMediaType()))
        if (m.key.isNotBlank()) rb.header("Authorization", "Bearer " + m.key.trim())
        val text = try { client.newCall(rb.build()).execute().use { r -> val s = r.body.string()
            if (!r.isSuccessful) throw AiHttpException(r.code, refusalOrExplain(r.code, s), AiDispatch.retryAfterMs(r.header("Retry-After"))); s } }
            catch (e: IOException) { throw AiHttpException(0, "网络连不上，稍后再试") }
        val first = runCatching { Json.parseToJsonElement(text).jsonObject["data"]!!.jsonArray[0].jsonObject }.getOrNull()
            ?: throw IllegalStateException("返回里没有图片")
        (first["b64_json"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return@withContext java.util.Base64.getMimeDecoder().decode(it.substringAfter("base64,")) }
        val imgUrl = (first["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("返回里没有图片")
        if (imgUrl.startsWith("data:")) return@withContext java.util.Base64.getMimeDecoder().decode(imgUrl.substringAfter("base64,"))
        try { client.newCall(Request.Builder().url(imgUrl).build()).execute().use { r -> if (!r.isSuccessful) throw AiHttpException(r.code, "图片下载失败（" + r.code + "）"); r.body.bytes() } }
        catch (e: IOException) { throw AiHttpException(0, "图片下载失败：网络连不上") }
    }
    companion object {
        /** 生图通常要 10–60 秒：在共享连接池 / 调度器的基础上放宽超时。 */
        val imageClient: OkHttpClient by lazy { ConnTest.defaultClient.newBuilder().readTimeout(120, TimeUnit.SECONDS).callTimeout(180, TimeUnit.SECONDS).build() }
        /** 内容审核拒绝要说清楚是被拒绝了（列在失败清单里）。 */
        fun refusalOrExplain(code: Int, body: String): String {
            val low = body.lowercase()
            if (code == 400 && listOf("safety", "policy", "moderation", "sensitive", "content_filter", "rejected", "违规", "敏感").any { it in low }) return "模型拒绝生成（内容审核）"
            return ConnTest.explain(code, body).message
        }
    }
}

/** 通用文本模型发一次 chat/completions（和翻译批改同一套：思考档位、该模型的并发许可、429 / 5xx 退避）。 */
class ChatJsonCaller(private val m: CheckModel, private val client: OkHttpClient = ConnTest.defaultClient, private val policy: RetryPolicy = RetryPolicy()) {
    suspend fun call(msgs: JsonArray): String {
        val t = m.target
        val body = ChatRequest.body(t.model, msgs, t.kind, t.level)
        val text = ModelGates.run(m.gateKey, m.concurrency, policy) { withContext(AiDispatch.io) {
            val rb = Request.Builder().url(ChatRequest.url(t.baseUrl)).post(body.toString().toRequestBody("application/json".toMediaType()))
            if (t.key.isNotBlank()) rb.header("Authorization", "Bearer " + t.key.trim())
            try { client.newCall(rb.build()).execute().use { r -> val s = r.body.string(); if (!r.isSuccessful) throw AiHttpException(r.code, ConnTest.explain(r.code, s).message, AiDispatch.retryAfterMs(r.header("Retry-After"))); s } }
            catch (e: IOException) { throw AiHttpException(0, "网络连不上，稍后再试") }
        } }
        return runCatching { Json.parseToJsonElement(text).jsonObject["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content }
            .getOrElse { throw IllegalStateException("模型返回的内容看不懂") }
    }
}

/**
 * 出图前的检测：规则能确定的直接定；其余分批（每批 40 个）问通用文本模型，JSON 输出；结果按词缓存。
 * 模型没配置 / 请求失败时用本地词性规则兜底，并把原因告诉界面（modelError）。
 */
class DepictabilityChecker(private val model: suspend () -> CheckModel?, private val callerOf: (CheckModel) -> suspend (JsonArray) -> String = { m -> { msgs -> ChatJsonCaller(m).call(msgs) } }) {
    data class Report(val verdicts: List<DepictVerdict>, val usedModel: Boolean, val modelError: String?) {
        val notDepictable: List<DepictVerdict> get() = verdicts.filter { !it.depictable }
    }
    suspend fun check(words: List<GameWord>, cache: Map<String, DepictVerdict> = emptyMap()): Report {
        val out = LinkedHashMap<String, DepictVerdict>()
        val ask = ArrayList<GameWord>()
        words.forEach { w -> val c = cache[w.key]
            when { c != null && c.byModel -> out[w.key] = c
                !Depictability.needsModel(w) -> out[w.key] = Depictability.combine(w, null)
                else -> ask += w } }
        var err: String? = null; var used = false
        if (ask.isNotEmpty()) {
            val m = runCatching { model() }.getOrNull()
            if (m == null) { err = "没配置通用文本模型，按词性规则判断"; ask.forEach { out[it.key] = Depictability.combine(it, null) } }
            else {
                val call = callerOf(m)
                val results = coroutineScope { ask.chunked(Depictability.BATCH).map { batch -> async {
                    batch to runCatching { Depictability.parse(call(Depictability.messages(batch)), batch) } } }.awaitAll() }
                results.forEach { (batch, r) ->
                    val parsed = r.getOrNull()
                    if (parsed == null) err = (r.exceptionOrNull()?.message ?: "检测失败") + "，这部分按词性规则判断" else used = true
                    batch.forEachIndexed { i, w -> out[w.key] = Depictability.combine(w, parsed?.get(i)) }
                }
            }
        }
        return Report(words.mapNotNull { out[it.key] }, used, err)
    }
}

/** 一张已缓存的配图（显示在「单词配图」页）。 */
@Serializable
data class CachedImage(val key: String, val word: String, val zh: String, val pos: String = "", val at: Long = 0, val bytes: Long = 0)

/**
 * 配图永久缓存：按「单词 + 义项」存成文件（已缩小），换局、换文章都直接用，不再花 Token。
 * 所有文件操作都在后台线程调用。
 */
class ImageCache(val dir: File, private val transcode: (ByteArray) -> ByteArray = { it }) {
    private val index = ConcurrentHashMap<String, CachedImage>()
    @Volatile var loaded = false; private set
    fun name(key: String): String = Hashing.sha256(key).take(32)
    fun file(key: String) = File(dir, name(key) + ".img")
    private fun meta(key: String) = File(dir, name(key) + ".json")
    /** 启动时在后台读一遍目录。 */
    fun load() { dir.mkdirs(); index.clear()
        dir.listFiles { f -> f.name.endsWith(".json") }?.forEach { f -> runCatching { GameJson.json.decodeFromString(CachedImage.serializer(), f.readText()) }.getOrNull()
            ?.let { c -> if (file(c.key).exists()) index[c.key] = c.copy(bytes = file(c.key).length()) } }
        loaded = true }
    fun has(key: String): Boolean = index.containsKey(key)
    fun put(w: GameWord, raw: ByteArray, now: Long = System.currentTimeMillis()): CachedImage {
        dir.mkdirs(); val data = transcode(raw)
        val tmp = File(dir, name(w.key) + ".tmp"); tmp.writeBytes(data); val f = file(w.key); if (f.exists()) f.delete(); tmp.renameTo(f)
        val c = CachedImage(w.key, w.word, w.zh, w.pos, now, data.size.toLong())
        meta(w.key).writeText(GameJson.json.encodeToString(CachedImage.serializer(), c)); index[w.key] = c; return c
    }
    fun bytes(key: String): ByteArray? = file(key).takeIf { it.exists() }?.readBytes()
    fun delete(key: String) { file(key).delete(); meta(key).delete(); index.remove(key) }
    fun clear() { dir.listFiles()?.forEach { it.delete() }; index.clear() }
    fun all(): List<CachedImage> = index.values.sortedByDescending { it.at }
    val count: Int get() = index.size
    fun totalBytes(): Long = index.values.sumOf { it.bytes }
    fun wordOf(key: String): GameWord? = index[key]?.let { GameWord(it.word, it.zh, it.pos) }
}

/**
 * 预生成 / 补画配图：在 App 级协程里跑（离开页面也继续），按生图模型的并发数并发（ModelGates，同一模型全局共享许可），
 * 429 / 5xx 自动退避；已画好的立刻落盘，中途退出下次接着画；每个失败的词都记下原因（绝不悄悄跳过）。
 */
class GameImageService(
    val cache: ImageCache,
    private val imageModel: suspend () -> ImageModel?,
    private val scope: CoroutineScope,
    private val generatorOf: (ImageModel) -> ImageGenerator = { HttpImageGenerator(it) },
    private val policy: RetryPolicy = RetryPolicy(),
    private val prompt: (GameWord) -> String = { ImagePrompt.build(it) },
) {
    data class Failure(val key: String, val word: String, val reason: String)
    data class Progress(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val failures: List<Failure> = emptyList(),
                        val generated: Int = 0, val noModel: Boolean = false, val peak: Int = 0) {
        val label: String get() = "已画 " + done + "/" + total
    }
    val progress = MutableStateFlow(Progress())
    @Volatile private var job: Job? = null
    val running: Boolean get() = job?.isActive == true
    /** 测试 / 统计用：实际发出的生图请求数。 */
    val requests = AtomicInteger()

    fun missing(words: List<GameWord>): List<GameWord> = words.distinctBy { it.key }.filter { !cache.has(it.key) }

    /** 后台预生成（离开页面也继续）。已有任务在跑时直接返回那个任务。 */
    fun pregenerate(words: List<GameWord>): Job {
        job?.takeIf { it.isActive }?.let { return it }
        return scope.launch { run(words) }.also { job = it }
    }
    /** 开局前补画缺的（等它画完）。已有后台任务在跑就先等它，再补剩下的。 */
    suspend fun ensure(words: List<GameWord>): Progress { job?.takeIf { it.isActive }?.join(); return run(words) }
    fun cancel() { job?.cancel() }

    private suspend fun run(words: List<GameWord>): Progress {
        val todo = missing(words)
        val total = words.distinctBy { it.key }.size; val already = total - todo.size
        if (todo.isEmpty()) { val p = Progress(false, total, total); progress.value = p; return p }
        val m = withContext(AiDispatch.io) { runCatching { imageModel() }.getOrNull() }
        if (m == null) { val p = Progress(false, already, total, todo.map { Failure(it.key, it.word, "还没配置生图模型") }, noModel = true); progress.value = p; return p }
        val gen = generatorOf(m)
        val done = AtomicInteger(already); val made = AtomicInteger(); val inFlight = AtomicInteger(); val peak = AtomicInteger()
        val fails = java.util.Collections.synchronizedList(ArrayList<Failure>())
        progress.value = Progress(true, already, total)
        fun publish(running: Boolean) { progress.value = Progress(running, done.get(), total, synchronized(fails) { fails.toList() }, made.get(), peak = peak.get()) }
        try {
            coroutineScope {
                todo.forEach { w -> launch(AiDispatch.io) {
                    val r = runCatching {
                        ModelGates.run(m.gateKey, m.concurrency, policy) {
                            val now = inFlight.incrementAndGet(); peak.accumulateAndGet(now) { a, b -> maxOf(a, b) }
                            try { requests.incrementAndGet(); gen.generate(prompt(w)) } finally { inFlight.decrementAndGet() }
                        }
                    }
                    r.onSuccess { bytes -> runCatching { cache.put(w, bytes) }.onSuccess { done.incrementAndGet(); made.incrementAndGet() }
                        .onFailure { fails += Failure(w.key, w.word, "图片无法解码（" + (it.message ?: "格式不支持") + "）") } }
                    r.onFailure { e -> if (e is CancellationException) throw e; fails += Failure(w.key, w.word, e.message ?: e.javaClass.simpleName) }
                    publish(true)
                } }
            }
        } finally { publish(false) }
        return progress.value
    }

    /** 「单词配图」页：单张重画（先画新的，成功后才替换旧图）。 */
    suspend fun regenerate(w: GameWord): Result<Unit> {
        val m = withContext(AiDispatch.io) { runCatching { imageModel() }.getOrNull() } ?: return Result.failure(IllegalStateException("还没配置生图模型"))
        return runCatching { val bytes = ModelGates.run(m.gateKey, m.concurrency, policy) { requests.incrementAndGet(); generatorOf(m).generate(prompt(w)) }
            withContext(AiDispatch.io) { cache.put(w, bytes) }; Unit }
    }
    fun keyOf(w: GameWord) = GameText.key(w.word, w.zh)
}
