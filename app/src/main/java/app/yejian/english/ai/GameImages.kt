package app.yejian.english.ai
import app.yejian.english.atomicWrite

import app.yejian.english.domain.game.GameImagePick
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

/**
 * 「可能已扣费」：请求已经发到服务商，多半已经画了（等满 3 分钟没返回 / 图片已画好但下载失败）。
 * 不自动重画，免得同一张图扣两次钱；在单词配图页的统计里单独列出。
 */
class MaybeChargedException(message: String) : IllegalStateException(message)

/** 标准 images/generations（与「测试连接」同一个接口和请求体）；返回 b64_json 或 url 都支持。 */
class HttpImageGenerator(private val m: ImageModel, private val client: OkHttpClient = imageClient,
                         /** 返回的是图片链接时：下载失败只重新下载（不重新生成），最多试几次、每次间隔多久。 */
                         private val downloadAttempts: Int = 3, private val downloadRetryDelayMs: Long = 1_500) : ImageGenerator {
    override suspend fun generate(prompt: String): ByteArray = withContext(AiDispatch.io) {
        val b = m.baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions")
        val url = if (b.endsWith("/images/generations")) b else "$b/images/generations"
        val body = buildJsonObject { put("model", m.model.trim()); put("prompt", prompt); put("n", 1) }
        val rb = Request.Builder().url(url).post(body.toString().toRequestBody("application/json".toMediaType()))
        if (m.key.isNotBlank()) rb.header("Authorization", "Bearer " + m.key.trim())
        val text = try { client.newCall(rb.build()).execute().use { r -> val s = r.body.string()
            if (!r.isSuccessful) throw AiHttpException(r.code, refusalOrExplain(r.code, s), AiDispatch.retryAfterMs(r.header("Retry-After"))); s } }
            catch (e: java.io.InterruptedIOException) {
                // 连不上（还没发出去）可以放心再试；已经发出去、等满了还没返回：服务端可能已经在画、已经扣费，不重画
                if ((e.message ?: "").contains("connect", ignoreCase = true)) throw AiHttpException(0, "网络连不上，稍后再试")
                throw MaybeChargedException("等了 " + (WAIT_MS / 60_000) + " 分钟没返回（服务端可能已扣费，没有自动重画）")
            }
            catch (e: IOException) { throw AiHttpException(0, "网络连不上，稍后再试") }
        val first = runCatching { Json.parseToJsonElement(text).jsonObject["data"]!!.jsonArray[0].jsonObject }.getOrNull()
            ?: throw IllegalStateException("返回里没有图片")
        (first["b64_json"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return@withContext java.util.Base64.getMimeDecoder().decode(it.substringAfter("base64,")) }
        val imgUrl = (first["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("返回里没有图片")
        if (imgUrl.startsWith("data:")) return@withContext java.util.Base64.getMimeDecoder().decode(imgUrl.substringAfter("base64,"))
        download(imgUrl)
    }

    /** 图已经画好了，只差下载：失败就只重新下载这一个链接，绝不重新生成（重新生成要再扣一次费）。 */
    private suspend fun download(imgUrl: String): ByteArray {
        var why = ""
        for (i in 0 until downloadAttempts.coerceAtLeast(1)) {
            if (i > 0) delay(downloadRetryDelayMs * i)
            try {
                client.newCall(Request.Builder().url(imgUrl).build()).execute().use { r ->
                    if (r.isSuccessful) { val bytes = r.body.bytes(); if (bytes.isNotEmpty()) return bytes; why = "（空文件）" }
                    else why = "（" + r.code + "）"
                }
            } catch (e: IOException) { why = "：网络连不上" }
        }
        throw MaybeChargedException("图片已画好，但下载失败" + why + "（可能已扣费，没有重新生成）")
    }

    companion object {
        /** 生图通常要 10–60 秒：在共享连接池 / 调度器的基础上放宽超时。 */
        /** 生图最多等 3 分钟（服务商画得慢也不提前放弃：放弃了照样扣费，图却丢了）。 */
        const val WAIT_MS = 180_000L
        val imageClient: OkHttpClient by lazy { ConnTest.defaultClient.newBuilder().readTimeout(WAIT_MS, TimeUnit.MILLISECONDS).callTimeout(WAIT_MS, TimeUnit.MILLISECONDS).build() }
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

    /**
     * 哪些词不发请求（v1.0.17 省请求）：
     * - 检测缓存里有正式结果（模型判断的，或规则 / 已有图定下的）→ 直接用；
     * - 已经有图（[hasImage]：补释义前后的 key 都算）→ 不再检测；
     * - 词性规则就能确定画不出来（功能词、介词、冠词…）→ 不问模型，没有释义也不问；
     * 只有剩下的词、以及上次超时 / 失败只拿到「临时」结果的词才发给模型。
     */
    suspend fun check(words: List<GameWord>, cache: Map<String, DepictVerdict> = emptyMap(),
                      /** 「用新提示词重画」补画面说明：缓存里的结果也重新问一遍（这次会带 scene）。 */
                      refreshBriefs: Boolean = false,
                      /** 这个词是不是已经有图了（有图就不再检测）。 */
                      hasImage: (GameWord) -> Boolean = { false },
                      onBatch: suspend (List<DepictVerdict>) -> Unit = {}): Report {
        val uniq = words.distinctBy { it.key }
        val out = java.util.concurrent.ConcurrentHashMap<String, DepictVerdict>()
        val ask = ArrayList<GameWord>()
        val local = ArrayList<DepictVerdict>()
        uniq.forEach { w -> val c = cache[w.key]
            when {
                // v1.0.19：规则定下画不出来的词（else、介词、代词…），缓存里旧的「能画」/「已有图」结论不再算数
                c != null && !refreshBriefs && (c.byModel || !c.provisional) && !(c.depictable && Depictability.ruleNo(w)) -> { val cv = if (GameMeanings.missing(c.zh) && !GameMeanings.missing(w.zh)) c.copy(zh = GameText.sense(w.zh)) else c; out[w.key] = cv; local += cv }
                !refreshBriefs && hasImage(w) && !Depictability.ruleNo(w) -> DepictVerdict(w.key, w.word, true, HAS_IMAGE, false, if (!GameMeanings.missing(w.zh)) GameText.sense(w.zh) else c?.zh.orEmpty()).also { out[w.key] = it; local += it }
                // 规则就能定画不出来的词：已经有释义就不发；没有释义的只发一次，向模型要中文释义（画不画仍按规则），结果连同释义存下来
                !Depictability.needsModel(w) && (!GameMeanings.missing(w.zh) || !GameMeanings.missing(c?.zh.orEmpty())) ->
                    Depictability.combine(w, null).let { v -> if (GameMeanings.missing(v.zh) && c != null && !GameMeanings.missing(c.zh)) v.copy(zh = c.zh) else v }.also { out[w.key] = it; local += it }
                !Depictability.needsModel(w) && refreshBriefs -> Depictability.combine(w, null).also { out[w.key] = it; local += it }
                else -> ask += w
            } }
        if (local.isNotEmpty()) onBatch(local)
        var err: String? = null; var used = false
        if (ask.isNotEmpty()) {
            val m = runCatching { model() }.getOrNull()
            if (m == null) {
                err = "没配置通用文本模型，按词性规则判断"
                val vs = ask.map { Depictability.combine(it, null).copy(provisional = true) }; vs.forEach { out[it.key] = it }; onBatch(vs)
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
                        // 模型没给结果的词（超时 / 失败 / 漏了）：按规则先定，记成「临时」，下次只重发这些词
                        val vs = batch.mapIndexed { i, w -> Depictability.combine(w, if (ok) parsed?.get(i) else null).let { v ->
                            // 模型给了结果：byModel，或规则定下的词拿到了结果（可能带释义）→ 正式存下，不再发。
                            // 模型没给结果的：临时，下次只重发这些词（规则定下且没释义的词也要再要一次释义）。
                            val answered = ok && parsed?.containsKey(i) == true
                            if (v.byModel || answered) v else v.copy(provisional = true) } }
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
    companion object { const val HAS_IMAGE = "已有图" }
}

/** 一张已缓存的配图（显示在「单词配图」页）。 */
@Serializable
data class CachedImage(val key: String, val word: String, val zh: String, val pos: String = "", val at: Long = 0, val bytes: Long = 0,
                       /** 画这张图时这个词带的例句 / 文章原句（重画时继续用它判断义项）。 */
                       val example: String = "",
                       /** 画的时候这个词还没有正式释义（没有释义 / 检测时模型临时补的）：以后补上释义就把这张图改记到新 key 下，不重画。 */
                       val provisional: Boolean = false)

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

    /**
     * 这个词有没有图，返回图的 key（v1.0.17：补释义前后都认）。
     * 先按「单词|释义」找；找不到就找同一个单词在「还没有正式释义时」画的图：
     * 这个词现在有释义 → 把那张图改记到新 key 下（挪文件，不重画）；还没有释义 → 直接用那张图。
     */
    fun find(w: GameWord): String? {
        if (index.containsKey(w.key)) return w.key
        val norm = GameText.norm(w.word)
        val cand = index.values.filter { it.provisional && GameText.norm(it.word) == norm }.maxByOrNull { it.at } ?: return null
        if (GameMeanings.missing(w.zh)) return cand.key
        return synchronized(this) { if (index.containsKey(w.key)) w.key else if (move(cand.key, w)) w.key else null }
    }
    fun hasFor(w: GameWord): Boolean = find(w) != null
    /** 把一张临时图改记到这个词现在的 key 下（文件改名 + 改记录）。 */
    private fun move(from: String, w: GameWord): Boolean {
        val old = index[from] ?: return false
        val src = file(from); if (!src.exists()) return false
        val dst = file(w.key); if (dst.exists()) dst.delete()
        if (!src.renameTo(dst)) { val ok = runCatching { src.copyTo(dst, true); src.delete() }.isSuccess; if (!ok) return false }
        meta(from).delete(); index.remove(from)
        val n = old.copy(key = w.key, zh = w.zh, pos = old.pos.ifBlank { w.pos }, example = old.example.ifBlank { w.example }, provisional = false)
        runCatching { meta(w.key).writeText(GameJson.json.encodeToString(CachedImage.serializer(), n)) }
        index[w.key] = n; return true
    }
    /** provisional：null = 没有释义就算临时，否则沿用这张图原来的标记。 */
    @Synchronized fun put(w: GameWord, raw: ByteArray, now: Long = System.currentTimeMillis(), provisional: Boolean? = null): CachedImage {
        dir.mkdirs(); val data = transcode(raw)
        val tmp = File(dir, name(w.key) + ".tmp"); tmp.writeBytes(data); val f = file(w.key); if (f.exists()) f.delete(); tmp.renameTo(f)
        val prov = GameMeanings.missing(w.zh) || (provisional ?: index[w.key]?.provisional ?: false)
        val c = CachedImage(w.key, w.word, w.zh, w.pos, now, data.size.toLong(), w.example, prov)
        meta(w.key).writeText(GameJson.json.encodeToString(CachedImage.serializer(), c)); index[w.key] = c; return c
    }
    fun bytes(key: String): ByteArray? = file(key).takeIf { it.exists() }?.readBytes()
    fun get(key: String): CachedImage? = index[key]
    /** v1.0.20：只转码不存（相册选图 / 重新生成的图先去对比页）。 */
    fun transcodeOnly(raw: ByteArray): ByteArray = transcode(raw)
    /** v1.0.20：存一张已经处理好的图（配图包导入 / 对比后换新 / 回收站恢复），原样写入不再转码；立刻算「已有图」，不会再发生图请求。 */
    fun putStored(w: GameWord, data: ByteArray, now: Long = System.currentTimeMillis()): CachedImage = synchronized(this) {
        dir.mkdirs()
        val c = CachedImage(w.key, w.word, w.zh, w.pos, now, data.size.toLong(), w.example, GameMeanings.missing(w.zh))
        val previous = meta(w.key).takeIf { it.exists() }?.readBytes()
        meta(w.key).atomicWrite(GameJson.json.encodeToString(CachedImage.serializer(), c).toByteArray())
        try { file(w.key).atomicWrite(data) }
        catch(e:Exception) {
            if(previous==null) meta(w.key).delete() else meta(w.key).atomicWrite(previous)
            throw e
        }
        index[w.key] = c
        c
    }
    @Synchronized fun delete(key: String) { file(key).delete(); meta(key).delete(); index.remove(key) }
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
 * 预生成 / 补画配图：在 App 级协程里跑（离开页面也继续），按生图模型的并发数并发（ModelGates，同一模型全局共享许可）。
 * 429 / 503 最多重试一次；超时、下载失败不重画（可能已扣费）。已画好的立刻落盘，中途退出下次接着画；每个失败的词都记下原因（绝不悄悄跳过）。
 * 同一个词同一时间只发一个生图请求（预生成、开局补画、重画同时要同一个词时，后来的等第一个的结果）。
 */
class GameImageService(
    val cache: ImageCache,
    private val imageModel: suspend () -> ImageModel?,
    private val scope: CoroutineScope,
    private val generatorOf: (ImageModel) -> ImageGenerator = { HttpImageGenerator(it) },
    private val policy: RetryPolicy = RetryPolicy.images(),
    var prompt: (GameWord) -> String = { ImagePrompt.build(it) },
) {
    data class Failure(val key: String, val word: String, val reason: String)
    data class Progress(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val failures: List<Failure> = emptyList(),
                        val generated: Int = 0, val noModel: Boolean = false, val peak: Int = 0) {
        val label: String get() = "已画 " + done + "/" + total
    }
    /** 一次预生成 / 重画实际发出的生图请求：请求（含重试）、成功、失败、重试、可能已扣费（超时 / 下载失败）。 */
    data class DrawCounts(val requests: Int = 0, val ok: Int = 0, val failed: Int = 0, val retries: Int = 0, val charged: Int = 0) {
        val label: String get() = "请求 " + requests + " · 成功 " + ok + " · 失败 " + failed + " · 重试 " + retries + " · 可能已扣费 " + charged
        val isEmpty: Boolean get() = requests == 0 && ok == 0 && failed == 0
    }
    class DrawCounter(private val onChange: (DrawCounts) -> Unit = {}) {
        val requests = AtomicInteger(); val ok = AtomicInteger(); val failed = AtomicInteger(); val retries = AtomicInteger(); val charged = AtomicInteger()
        val inFlight = AtomicInteger(); val peak = AtomicInteger()
        fun snap() = DrawCounts(requests.get(), ok.get(), failed.get(), retries.get(), charged.get())
        fun changed() = onChange(snap())
    }
    val progress = MutableStateFlow(Progress())
    @Volatile private var job: Job? = null
    val running: Boolean get() = job?.isActive == true
    /** 测试 / 统计用：实际发出的生图请求数（含重试）。 */
    val requests = AtomicInteger()
    /** 正在画的词（key → 结果）：同一个词同一时间只发一个请求。 */
    private val inflight = ConcurrentHashMap<String, CompletableDeferred<Result<CachedImage>>>()
    fun drawingNow(key: String): Boolean = inflight.containsKey(key)

    /**
     * 画一张并存盘（单飞：同一个 key 已经在画就等那一个的结果，不再发请求）。
     * provisional = 这个词的释义是检测时模型临时补的。
     */
    suspend fun drawOnce(w: GameWord, m: ImageModel, gen: ImageGenerator, counter: DrawCounter? = null, provisional: Boolean? = null,
                         retry: RetryPolicy = policy): Result<CachedImage> {
        val mine = CompletableDeferred<Result<CachedImage>>()
        val other = inflight.putIfAbsent(w.key, mine)
        if (other != null) return other.await()
        val r: Result<CachedImage> = try {
            val tries = AtomicInteger()
            val bytes = ModelGates.run(m.gateKey, m.concurrency, retry) {
                if (tries.getAndIncrement() > 0) counter?.retries?.incrementAndGet()
                requests.incrementAndGet(); counter?.requests?.incrementAndGet(); counter?.changed()
                val now = counter?.inFlight?.incrementAndGet() ?: 0; counter?.peak?.accumulateAndGet(now) { x, y -> maxOf(x, y) }
                try { gen.generate(prompt(w)) } finally { counter?.inFlight?.decrementAndGet() }
            }
            try { Result.success(withContext(AiDispatch.io) { cache.put(w, bytes, provisional = provisional) }) }
            catch (e: CancellationException) { throw e }
            catch (e: Throwable) { Result.failure(IllegalStateException("图片无法解码（" + (e.message ?: "格式不支持") + "）")) }
        } catch (e: CancellationException) {
            inflight.remove(w.key, mine); mine.complete(Result.failure(IllegalStateException("已停止"))); throw e
        } catch (e: Throwable) { Result.failure(e) }
        if (counter != null) {
            if (r.isSuccess) counter.ok.incrementAndGet() else { counter.failed.incrementAndGet(); if (r.exceptionOrNull() is MaybeChargedException) counter.charged.incrementAndGet() }
            counter.changed()
        }
        inflight.remove(w.key, mine); mine.complete(r)
        return r
    }

    /** 还缺图的词（补释义前后的 key 都认；没有正式释义时画的图会挪到新 key 下）。在后台线程调用。 */
    fun missing(words: List<GameWord>): List<GameWord> = words.distinctBy { it.key }.filter { cache.find(it) == null }

    /** 后台预生成（离开页面也继续）。已有任务在跑时直接返回那个任务。 */
    fun pregenerate(words: List<GameWord>): Job {
        job?.takeIf { it.isActive }?.let { return it }
        return scope.launch { run(words) }.also { job = it }
    }
    /** 开局前补画缺的（等它画完）。已有后台任务在跑就先等它，再补剩下的。 */
    suspend fun ensure(words: List<GameWord>): Progress { job?.takeIf { it.isActive }?.join(); return run(words) }
    fun cancel() { job?.cancel() }

    private suspend fun run(words: List<GameWord>): Progress {
        val todo = withContext(AiDispatch.io) { missing(words) }
        val total = words.distinctBy { it.key }.size; val already = total - todo.size
        if (todo.isEmpty()) { val p = Progress(false, total, total); progress.value = p; return p }
        val m = withContext(AiDispatch.io) { runCatching { imageModel() }.getOrNull() }
        if (m == null) { val p = Progress(false, already, total, todo.map { Failure(it.key, it.word, "还没配置生图模型") }, noModel = true); progress.value = p; return p }
        val gen = generatorOf(m)
        val done = AtomicInteger(already); val made = AtomicInteger()
        val counter = DrawCounter()
        val fails = java.util.Collections.synchronizedList(ArrayList<Failure>())
        progress.value = Progress(true, already, total)
        fun publish(running: Boolean) { progress.value = Progress(running, done.get(), total, synchronized(fails) { fails.toList() }, made.get(), peak = counter.peak.get()) }
        try {
            coroutineScope {
                todo.forEach { w -> launch(AiDispatch.io) {
                    drawOnce(w, m, gen, counter).onSuccess { done.incrementAndGet(); made.incrementAndGet() }
                        .onFailure { e -> fails += Failure(w.key, w.word, e.message ?: e.javaClass.simpleName) }
                    publish(true)
                } }
            }
        } finally { publish(false) }
        return progress.value
    }

    /** 「单词配图」页：单张重画（先画新的，成功后才替换旧图）。 */
    suspend fun regenerate(w: GameWord): Result<Unit> {
        val m = withContext(AiDispatch.io) { runCatching { imageModel() }.getOrNull() } ?: return Result.failure(IllegalStateException("还没配置生图模型"))
        return drawOnce(w, m, generatorOf(m)).map { }
    }
    fun keyOf(w: GameWord) = GameText.key(w.word, w.zh)

    /** v1.0.20「重新生成」：画一张新图但先不存（交给对比页决定换不换）。 */
    suspend fun drawPreview(w: GameWord, overrideModel: ImageModel? = null, customPrompt: String? = null): Result<ByteArray> {
        val m = overrideModel ?: withContext(AiDispatch.io) { runCatching { imageModel() }.getOrNull() } ?: return Result.failure(IllegalStateException("还没配置生图模型"))
        val gen = generatorOf(m)
        return try {
            val raw = ModelGates.run(m.gateKey, m.concurrency, policy) { requests.incrementAndGet(); gen.generate(customPrompt ?: prompt(w)) }
            Result.success(withContext(AiDispatch.io) { cache.transcodeOnly(raw) })
        } catch (e: CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }
    }

    // ———— 「用新提示词重画」（单词配图页） ————
    data class RedrawProgress(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val replaced: Int = 0,
                              val failures: List<Failure> = emptyList(), val stopped: Boolean = false, val briefs: Int = 0,
                              val counts: DrawCounts = DrawCounts())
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
        return drawOnce(w, m, generatorOf(m)).map { }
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
        val counter = DrawCounter()
        val fails = java.util.Collections.synchronizedList(ArrayList<Failure>())
        fun publish(running: Boolean, stopped: Boolean = false) { redraw.value = redraw.value.copy(running = running, done = done.get(), total = total, replaced = replaced.get(), failures = synchronized(fails) { fails.toList() }, stopped = stopped, counts = counter.snap()) }
        try {
            runCatching { brief(words) }.onFailure { if (it is CancellationException) throw it }
            val m = withContext(AiDispatch.io) { runCatching { imageModel() }.getOrNull() }
            if (m == null) { words.forEach { fails += Failure(it.key, it.word, "还没配置生图模型") }; done.set(total); publish(false); return }
            val gen = generatorOf(m)
            coroutineScope {
                words.forEach { w -> launch(AiDispatch.io) {
                    drawOnce(w, m, gen, counter).onSuccess { replaced.incrementAndGet() }
                        .onFailure { e -> fails += Failure(w.key, w.word, e.message ?: e.javaClass.simpleName) }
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
    private val policy: RetryPolicy = RetryPolicy.images(),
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
        /** 这次任务实际发出的生图请求统计。 */
        val counts: GameImageService.DrawCounts = GameImageService.DrawCounts(),
    ) {
        val running: Boolean get() = stage == Stage.CHECK || stage == Stage.DRAW
        val checking: Boolean get() = stage == Stage.CHECK
        val checkLabel: String get() = "检测 " + checkDone + "/" + checkTotal
        val drawLabel: String get() = "已画 " + drawDone + "/" + drawTotal
    }
    val state = MutableStateFlow(State())
    /** 用户手动给单个单词生成配图后通知配图界面刷新。 */
    var onManualImage: () -> Unit = {}
    @Volatile private var job: Job? = null
    private val lock = Any()
    val running: Boolean get() = job?.isActive == true

    /** 开始一次「检测 + 画图」。已有任务在跑就不动它。force = 不管能不能画都出图（跳过检测）。draw = false 只检测不画。 */
    fun start(words: List<GameWord>, force: Boolean, draw: Boolean = true, abstractOk: Boolean = true, skipFilter: Boolean = false): Job {
        synchronized(lock) {
            job?.takeIf { it.isActive }?.let { return it }
            val j = scope.launch { execute(words.distinctBy { it.key }, force || skipFilter, draw, abstractOk, skipFilter) }
            job = j; return j
        }
    }
    fun cancel() { job?.cancel() }
    suspend fun awaitDone() { job?.join() }

    private fun upd(f: (State) -> State) { synchronized(lock) { state.value = f(state.value) } }

    private suspend fun execute(input: List<GameWord>, force: Boolean, draw: Boolean, abstractOk: Boolean = true, skipFilter: Boolean = false) {
        val runId = state.value.run + 1
        state.value = State(stage = Stage.CHECK, checkTotal = input.size, run = runId)
        val words = runCatching { fillMeanings(input) }.getOrDefault(input).distinctBy { it.key }
        upd { it.copy(checkTotal = words.size, words = words) }
        val live = java.util.concurrent.ConcurrentHashMap<String, GameWord>().also { m -> words.forEach { m[it.key] = it } }
        val byKey = words.associateBy { it.key }
        upd { it.copy(words = words) }
        val queued = java.util.Collections.synchronizedSet(HashSet<String>())
        val counter = GameImageService.DrawCounter { c -> upd { it.copy(counts = c) } }
        /** 释义是检测时模型补的词（画出来的图记成「临时」，以后补上正式释义时挪过去，不重画）。 */
        val modelZh = java.util.Collections.synchronizedSet(HashSet<String>())
        val drawJobs = ArrayList<Deferred<Unit>>()
        val fails = java.util.Collections.synchronizedList(ArrayList<GameImageService.Failure>())
        val notDep = java.util.Collections.synchronizedList(ArrayList<DepictVerdict>())
        val all = java.util.Collections.synchronizedList(ArrayList<DepictVerdict>())
        var model: ImageModel? = null; var modelLoaded = false
        val modelLock = kotlinx.coroutines.sync.Mutex()
        var generator: ImageGenerator? = null
        fun gen(m: ImageModel): ImageGenerator = synchronized(lock) { generator ?: generatorOf(m).also { generator = it } }
        suspend fun modelOnce(): ImageModel? = modelLock.withLock { if (!modelLoaded) { model = withContext(AiDispatch.io) { runCatching { imageModel() }.getOrNull() }; modelLoaded = true }; model }

        try {
            coroutineScope {
                val drawScope = this
                fun offer(all0: List<GameWord>) { val list = if (skipFilter) all0 else GameImagePick.drawable(all0, depictCache(), abstractOk) // 虚词永远不画；关掉「抽象词也配图」时抽象词也不画
                    if (!draw) return
                    val todo = synchronized(drawJobs) { list.filter { queued.add(it.key) } }
                    if (todo.isEmpty()) return
                    upd { it.copy(drawTotal = it.drawTotal + todo.size) }
                    todo.forEach { w ->
                        if (images.cache.find(w) != null) { upd { it.copy(drawDone = it.drawDone + 1) }; return@forEach }
                        synchronized(drawJobs) { drawJobs += drawScope.async(AiDispatch.io) {
                            val m = modelOnce()
                            if (m == null) { fails += GameImageService.Failure(w.key, w.word, "还没配置生图模型"); upd { it.copy(noModel = true, failures = synchronized(fails) { fails.toList() }) }; return@async }
                            images.drawOnce(w, m, gen(m), counter, provisional = if (w.key in modelZh) true else null, retry = policy)
                                .onSuccess {
                                    upd { it.copy(drawDone = it.drawDone + 1) }
                                    if (skipFilter) onManualImage()
                                }
                                .onFailure { e -> fails += GameImageService.Failure(w.key, w.word, e.message ?: e.javaClass.simpleName) }
                            upd { it.copy(failures = synchronized(fails) { fails.toList() }) }
                        } }
                    }
                }

                if (force) {
                    all += words.map { DepictVerdict(it.key, it.word, true, "已打开「全部出图」") }
                    upd { it.copy(checkDone = words.size, verdicts = all.toList()) }
                    offer(words)
                } else {
                    depict.check(words, depictCache(), hasImage = { w -> images.cache.find(w) != null }) { batch ->
                        remember(batch)
                        // 模型补的释义写回这个词（原来没有释义的才补），之后画图、中文卡都用它
                        val zhNew = HashMap<String, String>()
                        batch.forEach { v -> val w = byKey[v.key] ?: return@forEach
                            if (v.zh.isNotBlank() && GameMeanings.missing(w.zh)) { val nw = w.copy(zh = v.zh); live[v.key] = nw; modelZh += nw.key; zhNew[w.word] = v.zh } }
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
