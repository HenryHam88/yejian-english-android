package app.yejian.english.ai

import app.yejian.english.ai.config.ChatRequest
import app.yejian.english.ai.config.ConnTest
import app.yejian.english.domain.game.DepictVerdict
import app.yejian.english.domain.game.Depictability
import app.yejian.english.domain.game.GameJson
import app.yejian.english.domain.game.GameMeanings
import app.yejian.english.domain.game.GameText
import app.yejian.english.domain.game.GameWord
import app.yejian.english.domain.game.ImagePrompt
import app.yejian.english.domain.importer.Hashing
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    /** 生图专用的并发许可键：加前缀，和通用文本模型（出图检测等）的许可完全分开，即使同一个服务商下模型名相同也不互相占名额。 */
    val gateKey: String get() = "image|" + Concurrency.key(providerId, model)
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
class ChatJsonCaller(private val m: CheckModel, private val client: OkHttpClient = ConnTest.defaultClient, private val policy: RetryPolicy = RetryPolicy(),
                     /** 覆盖思考档位（出图检测用最低档 / 关闭）；null = 按用户给这个用途选的档位。 */
                     private val levelOverride: String? = null) {
    suspend fun call(msgs: JsonArray): String {
        val t = m.target
        val body = ChatRequest.body(t.model, msgs, t.kind, levelOverride ?: t.level)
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

/** 这个模型能选的最低思考档位：有「关闭」（none / minimal）就用它，否则用列表里最低的一档；不认识的模型返回 null（请求不加思考字段，保持原样）。 */
fun lowestReasoningLevel(kind: String, model: String): String? = app.yejian.english.ai.config.Reasoning.of(kind, model)?.levels?.firstOrNull()?.id

/**
 * 出图前的检测：规则能确定的直接定；其余每 [Depictability.BATCH] 个词一批问通用文本模型，JSON 输出；结果按词缓存。
 * 各批同时发，占的是通用文本模型自己的并发许可（ModelGates，键 = 服务商|模型），和生图模型的许可互不相干。
 * 请求用最低思考档位（简单分类，不用思考）；每批最多等 [timeoutMs]（含排队和重试）。
 * 模型没配置 / 某批失败 / 超时：这一批用本地词性规则兜底，并把原因告诉界面。
 * 每批一出结果就回调 onBatch（流式：可以马上把能画的词排进生图队列，不用等全部批次）。
 */
class DepictabilityChecker(private val model: suspend () -> CheckModel?,
                           private val callerOf: (CheckModel) -> suspend (JsonArray) -> String = { m -> { msgs -> ChatJsonCaller(m, levelOverride = lowestReasoningLevel(m.target.kind, m.target.model)).call(msgs) } },
                           private val timeoutMs: Long = 30_000) {
    data class Report(val verdicts: List<DepictVerdict>, val usedModel: Boolean, val modelError: String?) {
        val notDepictable: List<DepictVerdict> get() = verdicts.filter { !it.depictable }
    }

    /** 要检测的词数（显示「检测 x/y」的分母）：规则能直接定的和已缓存的也算。 */
    fun countToCheck(words: List<GameWord>): Int = words.distinctBy { it.key }.size

    suspend fun check(words: List<GameWord>, cache: Map<String, DepictVerdict> = emptyMap(),
                      /** 「用新提示词重画」补画面说明：缓存里的结果也重新问一遍（这次会带 scene）。 */
                      refreshBriefs: Boolean = false,
                      onBatch: suspend (List<DepictVerdict>) -> Unit = {}): Report {
        val uniq = words.distinctBy { it.key }
        val out = java.util.concurrent.ConcurrentHashMap<String, DepictVerdict>()
        val ask = ArrayList<GameWord>()
        val local = ArrayList<DepictVerdict>()
        uniq.forEach { w -> val c = cache[w.key]
            when { c != null && c.byModel && !refreshBriefs -> { val cv = if (GameMeanings.missing(c.zh) && !GameMeanings.missing(w.zh)) c.copy(zh = GameText.sense(w.zh)) else c; out[w.key] = cv; local += cv }
                !Depictability.needsModel(w) && !GameMeanings.missing(w.zh) -> Depictability.combine(w, null).also { out[w.key] = it; local += it }
                else -> ask += w } }
        if (local.isNotEmpty()) onBatch(local)
        var err: String? = null; var used = false
        if (ask.isNotEmpty()) {
            val m = runCatching { model() }.getOrNull()
            if (m == null) {
                err = "没配置通用文本模型，按词性规则判断"
                val vs = ask.map { Depictability.combine(it, null) }; vs.forEach { out[it.key] = it }; onBatch(vs)
            } else {
                val call = callerOf(m)
                val errs = java.util.Collections.synchronizedList(ArrayList<String>())
                val usedA = java.util.concurrent.atomic.AtomicBoolean(false)
                coroutineScope {
                    ask.chunked(Depictability.BATCH).forEach { batch -> launch {
                        var why: String? = null
                        val parsed = try {
                            withTimeout(timeoutMs) { Depictability.parse(call(Depictability.messages(batch)), batch) }.also { if (it.isEmpty()) why = "模型回复看不懂" }
                        } catch (e: TimeoutCancellationException) { why = "检测超时（" + (timeoutMs / 1000) + " 秒没返回）"; null }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { why = e.message ?: "检测失败"; null }
                        val ok = parsed != null && parsed.isNotEmpty()
                        if (ok) usedA.set(true) else errs += (why ?: "检测失败")
                        val vs = batch.mapIndexed { i, w -> Depictability.combine(w, if (ok) parsed?.get(i) else null) }
                        vs.forEach { out[it.key] = it }
                        onBatch(vs)
                    } }
                }
                used = usedA.get()
                if (errs.isNotEmpty()) err = errs.distinct().joinToString("；") + "，这部分按词性规则判断"
            }
        }
        return Report(uniq.mapNotNull { out[it.key] }, used, err)
    }
}

/** 一张已缓存的配图（显示在「单词配图」页）。 */
@Serializable
data class CachedImage(val key: String, val word: String, val zh: String, val pos: String = "", val at: Long = 0, val bytes: Long = 0,
                       /** 画这张图时这个词带的例句 / 文章原句（重画时继续用它判断义项）。 */
                       val example: String = "")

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
        val c = CachedImage(w.key, w.word, w.zh, w.pos, now, data.size.toLong(), w.example)
        meta(w.key).writeText(GameJson.json.encodeToString(CachedImage.serializer(), c)); index[w.key] = c; return c
    }
    fun bytes(key: String): ByteArray? = file(key).takeIf { it.exists() }?.readBytes()
    fun delete(key: String) { file(key).delete(); meta(key).delete(); index.remove(key) }
    fun clear() { dir.listFiles()?.forEach { it.delete() }; index.clear() }
    fun all(): List<CachedImage> = index.values.sortedByDescending { it.at }
    val count: Int get() = index.size
    fun totalBytes(): Long = index.values.sumOf { it.bytes }
    fun wordOf(key: String): GameWord? = index[key]?.let { GameWord(it.word, it.zh, it.pos, it.example) }
    /** 例句是后补的（旧图没存）：只改记录，不动图片。 */
    fun rememberExample(key: String, example: String) { val c = index[key] ?: return; if (example.isBlank() || c.example == example) return
        val n = c.copy(example = example); runCatching { meta(key).writeText(GameJson.json.encodeToString(CachedImage.serializer(), n)) }; index[key] = n }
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
    var prompt: (GameWord) -> String = { ImagePrompt.build(it) },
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

    // ———— 「用新提示词重画」（单词配图页） ————
    data class RedrawProgress(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val replaced: Int = 0,
                              val failures: List<Failure> = emptyList(), val stopped: Boolean = false, val briefs: Int = 0)
    val redraw = MutableStateFlow(RedrawProgress())
    @Volatile private var redrawJob: Job? = null
    val redrawing: Boolean get() = redrawJob?.isActive == true

    /**
     * 用新提示词重画一张：先画新的，成功后才替换旧图；失败 / 停止时旧图原样保留。
     * [brief] 在画之前调用（没有画面说明时先去要一份）。
     */
    suspend fun redrawOne(w: GameWord, brief: suspend (List<GameWord>) -> Unit = {}): Result<Unit> {
        runCatching { brief(listOf(w)) }
        val m = withContext(AiDispatch.io) { runCatching { imageModel() }.getOrNull() } ?: return Result.failure(IllegalStateException("还没配置生图模型"))
        return runCatching { val bytes = ModelGates.run(m.gateKey, m.concurrency, policy) { requests.incrementAndGet(); generatorOf(m).generate(prompt(w)) }
            withContext(AiDispatch.io) { cache.put(w, bytes) }; Unit }
    }

    /** 后台全部重画（离开页面也继续）。已有重画或预生成在跑时不重复开始。 */
    fun redrawAll(words: List<GameWord>, brief: suspend (List<GameWord>) -> Unit = {}): Job? {
        if (redrawing || running) return redrawJob
        val j = scope.launch { runRedraw(words.distinctBy { it.key }, brief) }
        redrawJob = j; return j
    }
    fun cancelRedraw() { redrawJob?.cancel() }

    private suspend fun runRedraw(words: List<GameWord>, brief: suspend (List<GameWord>) -> Unit) {
        val total = words.size
        redraw.value = RedrawProgress(true, 0, total)
        val done = AtomicInteger(); val replaced = AtomicInteger()
        val fails = java.util.Collections.synchronizedList(ArrayList<Failure>())
        fun publish(running: Boolean, stopped: Boolean = false) { redraw.value = redraw.value.copy(running = running, done = done.get(), total = total, replaced = replaced.get(), failures = synchronized(fails) { fails.toList() }, stopped = stopped) }
        try {
            runCatching { brief(words) }.onFailure { if (it is CancellationException) throw it }
            val m = withContext(AiDispatch.io) { runCatching { imageModel() }.getOrNull() }
            if (m == null) { words.forEach { fails += Failure(it.key, it.word, "还没配置生图模型") }; done.set(total); publish(false); return }
            val gen = generatorOf(m)
            coroutineScope {
                words.forEach { w -> launch(AiDispatch.io) {
                    val r = runCatching { ModelGates.run(m.gateKey, m.concurrency, policy) { requests.incrementAndGet(); gen.generate(prompt(w)) } }
                    r.onSuccess { bytes -> runCatching { cache.put(w, bytes) }.onSuccess { replaced.incrementAndGet() }
                        .onFailure { fails += Failure(w.key, w.word, "图片无法解码（" + (it.message ?: "格式不支持") + "）") } }
                    r.onFailure { e -> if (e is CancellationException) throw e; fails += Failure(w.key, w.word, e.message ?: e.javaClass.simpleName) }
                    done.incrementAndGet(); publish(true)
                } }
            }
            publish(false)
        } catch (e: CancellationException) {
            publish(false, stopped = true)
            throw e
        }
    }
}


/**
 * 「检测 + 画图」一条龙，在应用级后台跑（离开页面也继续）。
 * 检测：每 4 个词一批，各批同时发（受通用文本模型并发限制）；一批结果一回来就缓存，并把这一批里能画、还没图的词马上交给生图。
 * 生图：另外一组后台任务，受生图模型自己的并发限制（ModelGates 按 服务商|模型 分开，两段互不占对方的名额）。
 * 「停止」两段一起取消；已经画好的图和已经检测出的结果保留。
 */
class GameImagePipeline(
    private val scope: CoroutineScope,
    private val depict: DepictabilityChecker,
    val images: GameImageService,
    private val depictCache: () -> Map<String, DepictVerdict>,
    private val remember: (List<DepictVerdict>) -> Unit,
    private val imageModel: suspend () -> ImageModel?,
    private val generatorOf: (ImageModel) -> ImageGenerator = { HttpImageGenerator(it) },
    private val policy: RetryPolicy = RetryPolicy(),
    var prompt: (GameWord) -> String = { ImagePrompt.build(it) },
    /** 补中文释义（语境义 → 闪卡 → 词典 → 以前模型补的）；在检测之前做。 */
    private val fillMeanings: suspend (List<GameWord>) -> List<GameWord> = { it },
    /** 保存模型补的释义（单词 → 释义）。 */
    private val rememberZh: (Map<String, String>) -> Unit = {},
) {
    enum class Stage { IDLE, CHECK, DRAW, DONE, STOPPED }
    data class State(
        val stage: Stage = Stage.IDLE,
        val checkDone: Int = 0, val checkTotal: Int = 0,
        val drawDone: Int = 0, val drawTotal: Int = 0,
        val notDepictable: List<DepictVerdict> = emptyList(),
        val verdicts: List<DepictVerdict> = emptyList(),
        val checkError: String? = null,
        val failures: List<GameImageService.Failure> = emptyList(),
        val noModel: Boolean = false,
        /** 第几次任务（界面区分新旧结果）。 */
        val run: Long = 0,
        /** 这次任务的词（已补释义，含模型补的）。 */
        val words: List<GameWord> = emptyList(),
    ) {
        val running: Boolean get() = stage == Stage.CHECK || stage == Stage.DRAW
        val checking: Boolean get() = stage == Stage.CHECK
        val checkLabel: String get() = "检测 " + checkDone + "/" + checkTotal
        val drawLabel: String get() = "已画 " + drawDone + "/" + drawTotal
    }
    val state = MutableStateFlow(State())
    @Volatile private var job: Job? = null
    private val lock = Any()
    val running: Boolean get() = job?.isActive == true

    /** 开始一次「检测 + 画图」。已有任务在跑就不动它。force = 不管能不能画都出图（跳过检测）。draw = false 只检测不画。 */
    fun start(words: List<GameWord>, force: Boolean, draw: Boolean = true): Job {
        synchronized(lock) {
            job?.takeIf { it.isActive }?.let { return it }
            val j = scope.launch { execute(words.distinctBy { it.key }, force, draw) }
            job = j; return j
        }
    }
    fun cancel() { job?.cancel() }
    suspend fun awaitDone() { job?.join() }

    private fun upd(f: (State) -> State) { synchronized(lock) { state.value = f(state.value) } }

    private suspend fun execute(input: List<GameWord>, force: Boolean, draw: Boolean) {
        val runId = state.value.run + 1
        state.value = State(stage = Stage.CHECK, checkTotal = input.size, run = runId)
        val words = runCatching { fillMeanings(input) }.getOrDefault(input).distinctBy { it.key }
        upd { it.copy(checkTotal = words.size, words = words) }
        val live = java.util.concurrent.ConcurrentHashMap<String, GameWord>().also { m -> words.forEach { m[it.key] = it } }
        val byKey = words.associateBy { it.key }
        upd { it.copy(words = words) }
        val queued = java.util.Collections.synchronizedSet(HashSet<String>())
        val drawJobs = ArrayList<Deferred<Unit>>()
        val fails = java.util.Collections.synchronizedList(ArrayList<GameImageService.Failure>())
        val notDep = java.util.Collections.synchronizedList(ArrayList<DepictVerdict>())
        val all = java.util.Collections.synchronizedList(ArrayList<DepictVerdict>())
        var model: ImageModel? = null; var modelLoaded = false
        val modelLock = kotlinx.coroutines.sync.Mutex()
        suspend fun modelOnce(): ImageModel? = modelLock.withLock { if (!modelLoaded) { model = withContext(AiDispatch.io) { runCatching { imageModel() }.getOrNull() }; modelLoaded = true }; model }

        try {
            coroutineScope {
                val drawScope = this
                fun offer(list: List<GameWord>) {
                    if (!draw) return
                    val todo = synchronized(drawJobs) { list.filter { queued.add(it.key) } }
                    if (todo.isEmpty()) return
                    upd { it.copy(drawTotal = it.drawTotal + todo.size) }
                    todo.forEach { w ->
                        if (images.cache.has(w.key)) { upd { it.copy(drawDone = it.drawDone + 1) }; return@forEach }
                        synchronized(drawJobs) { drawJobs += drawScope.async(AiDispatch.io) {
                            val m = modelOnce()
                            if (m == null) { fails += GameImageService.Failure(w.key, w.word, "还没配置生图模型"); upd { it.copy(noModel = true, failures = synchronized(fails) { fails.toList() }) }; return@async }
                            val r = runCatching { ModelGates.run(m.gateKey, m.concurrency, policy) { images.requests.incrementAndGet(); generatorOf(m).generate(prompt(w)) } }
                            r.onSuccess { bytes -> runCatching { images.cache.put(w, bytes) }
                                .onSuccess { upd { it.copy(drawDone = it.drawDone + 1) } }
                                .onFailure { fails += GameImageService.Failure(w.key, w.word, "图片无法解码（" + (it.message ?: "格式不支持") + "）") } }
                            r.onFailure { e -> if (e is CancellationException) throw e; fails += GameImageService.Failure(w.key, w.word, e.message ?: e.javaClass.simpleName) }
                            upd { it.copy(failures = synchronized(fails) { fails.toList() }) }
                        } }
                    }
                }

                if (force) {
                    all += words.map { DepictVerdict(it.key, it.word, true, "已打开「全部出图」") }
                    upd { it.copy(checkDone = words.size, verdicts = all.toList()) }
                    offer(words)
                } else {
                    depict.check(words, depictCache()) { batch ->
                        remember(batch)
                        // 模型补的释义写回这个词（原来没有释义的才补），之后画图、中文卡都用它
                        val zhNew = HashMap<String, String>()
                        batch.forEach { v -> val w = byKey[v.key] ?: return@forEach
                            if (v.zh.isNotBlank() && GameMeanings.missing(w.zh)) { live[v.key] = w.copy(zh = v.zh); zhNew[w.word] = v.zh } }
                        rememberZh(zhNew)
                        all += batch
                        val nd = batch.filter { !it.depictable }
                        notDep += nd
                        upd { it.copy(checkDone = (it.checkDone + batch.size).coerceAtMost(it.checkTotal), notDepictable = synchronized(notDep) { notDep.toList() }, verdicts = synchronized(all) { all.toList() }) }
                        offer(batch.filter { it.depictable }.mapNotNull { live[it.key] })
                    }.also { rep -> upd { it.copy(checkError = rep.modelError) } }
                }
                upd { it.copy(stage = Stage.DRAW, words = words.map { w -> live[w.key] ?: w }) }
                drawJobs.toList().awaitAll()
            }
            upd { it.copy(stage = Stage.DONE) }
        } catch (e: CancellationException) {
            upd { it.copy(stage = Stage.STOPPED) }
            throw e
        }
    }
}
