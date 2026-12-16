package app.yejian.english.ai

import app.yejian.english.ai.config.ConnResult
import app.yejian.english.ai.config.ConnTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** 「语音」用的模型：服务商、模型、音色、并发都按这个用途自己的设置。DeepSeek 走 /v1/tools/tts，其他走 OpenAI 兼容的 /audio/speech。 */
data class TtsModel(val baseUrl: String, val key: String, val model: String, val providerId: String, val kind: String, val voice: String,
                    val concurrency: Int, val label: String = model) {
    val deepseek: Boolean get() = TtsRequest.isDeepSeek(kind, baseUrl)
    /** 语音专用的并发许可键，和文本 / 生图分开。 */
    val gateKey: String get() = "tts|" + Concurrency.key(providerId, model)
    val voiceId: String get() = voice.ifBlank { if (deepseek) "stella" else "alloy" }
}

object TtsRequest {
    val DEEPSEEK_VOICES = listOf("stella" to "Stella（女声）", "tide" to "Tide（男声）")
    fun isDeepSeek(kind: String, baseUrl: String): Boolean = kind == "deepseek" || runCatching { baseUrl.trim().toHttpUrlOrNull()?.host == "api.deepseek.com" }.getOrDefault(false)

    private fun root(base: String) = base.trim().trimEnd('/').removeSuffix("/chat/completions").trimEnd('/')

    /** DeepSeek：POST {base}/v1/tools/tts（base 已带 /v1 时只接 /tools/tts）。 */
    fun deepseekUrl(base: String): String { val b = root(base)
        return when { b.endsWith("/tools/tts") -> b; b.endsWith("/v1") -> b + "/tools/tts"; else -> b + "/v1/tools/tts" } }

    /** OpenAI 兼容：POST {base}/audio/speech。 */
    fun openAiUrl(base: String): String { val b = root(base); return if (b.endsWith("/audio/speech")) b else b + "/audio/speech" }

    fun url(m: TtsModel) = if (m.deepseek) deepseekUrl(m.baseUrl) else openAiUrl(m.baseUrl)

    fun body(m: TtsModel, text: String): String = buildJsonObject {
        if (m.deepseek) { put("text", text); put("voice_id", if (m.voiceId in listOf("stella", "tide")) m.voiceId else "stella"); put("format", "pcm") }
        else { put("model", m.model.trim()); put("input", text); put("voice", m.voiceId); put("response_format", "wav") }
    }.toString()

    /** 错误说明。 */
    fun explain(code: Int, body: String, deepseek: Boolean): String = when {
        deepseek && code == 400 -> "请求不对：没有可朗读的文字，或内容未通过审核"
        code == 429 -> "请求太频繁（429），稍后再试"
        deepseek && code == 503 -> "语音服务暂时不可用（503）"
        deepseek && code == 504 -> "语音服务超时（504）"
        else -> ConnTest.explain(code, body).message
    }
}

fun interface TtsSynthesizer { /** 合成一段语音，返回完整音频字节（wav / mp3）。 */ suspend fun synthesize(text: String): ByteArray }

class TtsException(message: String) : IllegalStateException(message)

class HttpTtsSynthesizer(private val m: TtsModel, private val client: OkHttpClient = ttsClient) : TtsSynthesizer {
    override suspend fun synthesize(text: String): ByteArray = withContext(AiDispatch.io) {
        val rb = Request.Builder().url(TtsRequest.url(m)).post(TtsRequest.body(m, text).toRequestBody("application/json".toMediaType()))
        if (m.key.isNotBlank()) rb.header("Authorization", "Bearer " + m.key.trim())
        try {
            client.newCall(rb.build()).execute().use { r ->
                if (!r.isSuccessful) { val s = r.body.string(); throw AiHttpException(r.code, TtsRequest.explain(r.code, s, m.deepseek), AiDispatch.retryAfterMs(r.header("Retry-After"))) }
                val declared = r.body.contentLength()
                val bytes = try { r.body.bytes() } catch (e: IOException) { throw TtsException("语音没接收完（连接中断）") }
                if (declared >= 0 && bytes.size.toLong() < declared) throw TtsException("语音没接收完（提前结束）")
                checkComplete(bytes)
                bytes
            }
        } catch (e: IOException) { throw AiHttpException(0, "网络连不上，稍后再试").also { it.initCause(e) } }
    }

    companion object {
        val ttsClient: OkHttpClient by lazy { ConnTest.defaultClient.newBuilder().readTimeout(60, TimeUnit.SECONDS).callTimeout(90, TimeUnit.SECONDS).build() }

        /** WAV 头里写的长度比实际收到的长 → 流被提前截断，算失败。不是 WAV（如 mp3）只检查不为空。 */
        fun checkComplete(bytes: ByteArray) {
            if (bytes.size < 12) throw TtsException("返回的不是音频")
            val riff = String(bytes, 0, 4, Charsets.US_ASCII); val wave = String(bytes, 8, 4, Charsets.US_ASCII)
            if (riff != "RIFF" || wave != "WAVE") return
            fun le32(o: Int) = (bytes[o].toLong() and 0xff) or ((bytes[o + 1].toLong() and 0xff) shl 8) or ((bytes[o + 2].toLong() and 0xff) shl 16) or ((bytes[o + 3].toLong() and 0xff) shl 24)
            val riffSize = le32(4)
            if (riffSize in 1 until 0xFFFFFFFFL && bytes.size.toLong() < riffSize + 8) throw TtsException("语音没接收完（提前结束）")
            // 找 data 块
            var p = 12
            while (p + 8 <= bytes.size) {
                val id = String(bytes, p, 4, Charsets.US_ASCII); val size = le32(p + 4)
                if (id == "data") { if (size in 1 until 0xFFFFFFFFL && bytes.size.toLong() < p + 8 + size) throw TtsException("语音没接收完（提前结束）"); return }
                p += 8 + size.toInt() + (size.toInt() and 1)
            }
        }
    }
}

/** 语音缓存：按 文本 + 音色 + 服务商 + 模型 存文件，永久保留，不进备份。 */
class TtsCache(val dir: File) {
    private fun name(text: String, m: TtsModel): String {
        val d = MessageDigest.getInstance("SHA-256").digest((text.trim() + "\u0000" + m.voiceId + "\u0000" + m.providerId + "\u0000" + m.model + "\u0000" + (if (m.deepseek) "ds" else "oa")).toByteArray())
        return d.joinToString("") { "%02x".format(it) }.take(40) + ".aud"
    }
    fun file(text: String, m: TtsModel) = File(dir, name(text, m))
    /** v1.0.22：取出时修正旧缓存里长度字段是占位值的 WAV。 */
    fun get(text: String, m: TtsModel): File? = file(text, m).takeIf { it.isFile && it.length() > 0 }?.let { WavAudio.repairFile(it) }
    fun put(text: String, m: TtsModel, raw: ByteArray): File { val bytes = normalizeAudio(raw); dir.mkdirs(); val f = file(text, m); val tmp = File(dir, f.name + ".tmp"); tmp.writeBytes(bytes); if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }; return f }
    fun count(): Int = dir.listFiles()?.count { it.name.endsWith(".aud") } ?: 0
    fun totalBytes(): Long = dir.listFiles()?.filter { it.name.endsWith(".aud") }?.sumOf { it.length() } ?: 0
    fun clear() { dir.listFiles()?.forEach { it.delete() } }
}

/**
 * 朗读调度：有缓存直接播；没有就按该模型并发合成（429 / 5xx 退避）并缓存。
 * 再点一次（或点别的）会停掉当前朗读；合成和播放都不在主线程。
 * 没配置 / 失败 / 没网 → 回退系统发音，原因只提示一次。
 */
class TtsSpeaker(
    private val cache: TtsCache,
    private val model: suspend () -> TtsModel?,
    private val online: () -> Boolean,
    private val playFile: (File, onDone: () -> Unit) -> Unit,
    private val stopFile: () -> Unit,
    private val systemSpeak: (String, Float) -> Unit,
    private val systemStop: () -> Unit,
    private val notify: (String) -> Unit,
    private val synthOf: (TtsModel) -> TtsSynthesizer = { HttpTtsSynthesizer(it) },
    /** v1.0.21：没配置语音服务时的提示（null = 用户主动选了系统朗读，不提示）。 */
    private val missingReason: () -> String? = { null },
    private val policy: RetryPolicy = RetryPolicy(),
) {
    private val gen = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var currentText: String? = null
    @Volatile var speaking = false; private set
    private val told = java.util.Collections.synchronizedSet(HashSet<String>())
    val requests = java.util.concurrent.atomic.AtomicInteger()
    val fallbacks = java.util.concurrent.atomic.AtomicInteger()

    /** v1.0.22：是否已经真正开始出声（加载中再点一次不算停止）。 */
    @Volatile var audible = false; private set
    fun markAudible() { audible = true }
    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    /** 用户主动点的朗读每次都提示；同一原因 1.5 秒内只提示一次（避免重复）。 */
    @Volatile private var lastTold = ""; @Volatile private var lastToldAt = 0L
    private fun tellOnce(reason: String) {
        val now = System.currentTimeMillis()
        if (reason == lastTold && now - lastToldAt < 1500) return
        lastTold = reason; lastToldAt = now; notify(reason)
    }

    fun stop() { gen.incrementAndGet(); currentText = null; speaking = false; audible = false; stopFile(); systemStop() }

    /** 点朗读：正在读同一段 → 停止；否则开始读。speed 只对系统发音有效。 */
    suspend fun speak(text: String, speed: Float = 1f) {
        val t = text.trim(); if (t.isEmpty()) return
        if (speaking && currentText == t) { if (audible) stop(); return }
        stop()
        audible = false
        val my = gen.incrementAndGet(); currentText = t; speaking = true
        val m = withContext(AiDispatch.io) { runCatching { model() }.getOrNull() }
        if (m == null) { fallback(my, t, speed, missingReason()); return }
        val cached = withContext(AiDispatch.io) { cache.get(t, m) }
        if (cached != null) { if (my == gen.get()) playFile(cached) { if (my == gen.get()) { speaking = false; audible = false } }; return }
        if (!online()) { fallback(my, t, speed, "没有网络，改用系统发音"); return }
        val r = runCatching { ModelGates.run(m.gateKey, m.concurrency, policy) { requests.incrementAndGet(); synthOf(m).synthesize(t) } }
        if (my != gen.get()) return
        r.onSuccess { bytes -> val f = withContext(AiDispatch.io) { cache.put(t, m, bytes) }; if (my == gen.get()) playFile(f) { if (my == gen.get()) { speaking = false; audible = false } } }
        r.onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e; fallback(my, t, speed, "AI 语音失败（" + (e.message ?: "未知错误") + "），改用系统发音") }
    }

    /** v1.0.22：预取：只合成并写入缓存，不播放（游戏里屏幕上的卡提前准备好，点「读音」立刻出声）。 */
    suspend fun prefetch(text: String) {
        val t = text.trim(); if (t.isEmpty()) return
        val m = withContext(AiDispatch.io) { runCatching { model() }.getOrNull() } ?: return
        if (withContext(AiDispatch.io) { cache.get(t, m) } != null || !online()) return
        runCatching { ModelGates.run(m.gateKey, m.concurrency, policy) { requests.incrementAndGet(); synthOf(m).synthesize(t) } }
            .onSuccess { bytes -> withContext(AiDispatch.io) { cache.put(t, m, bytes) } }
    }

    private fun fallback(my: Long, t: String, speed: Float, reason: String?) {
        if (my != gen.get()) return
        fallbacks.incrementAndGet()
        if (reason != null) tellOnce(reason)
        systemSpeak(t, speed)
    }
}
