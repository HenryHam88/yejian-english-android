package app.yejian.english.ai

import app.yejian.english.ai.config.ConnTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** v1.0.21 语音识别（ASR）用的服务。deepseek = true 走 /v1/tools/asr，否则 OpenAI 兼容 /audio/transcriptions。 */
data class AsrModel(val baseUrl: String, val key: String, val model: String, val providerId: String, val deepseek: Boolean, val concurrency: Int = 2) {
    /** 识别专用并发许可，和朗读 / 文本 / 生图分开。 */
    val gateKey: String get() = "asr|" + Concurrency.key(providerId, model)
}

object AsrRequest {
    const val SAMPLE_RATE = 16_000
    const val MAX_SECONDS = 120
    const val MAX_BYTES = 8 * 1024 * 1024

    private fun root(base: String) = base.trim().trimEnd('/').removeSuffix("/chat/completions").trimEnd('/')
    fun deepseekUrl(base: String): String { val b = root(base)
        return when { b.endsWith("/tools/asr") -> b; b.endsWith("/v1") -> b + "/tools/asr"; else -> b + "/v1/tools/asr" } }
    fun openAiUrl(base: String): String { val b = root(base); return if (b.endsWith("/audio/transcriptions")) b else b + "/audio/transcriptions" }
    fun url(m: AsrModel) = if (m.deepseek) deepseekUrl(m.baseUrl) else openAiUrl(m.baseUrl)

    /** 16 位 PCM、16kHz、单声道 WAV。 */
    fun wav(pcm: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(); fun le32(v: Int) { out.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())) }
        fun le16(v: Int) { out.write(byteArrayOf(v.toByte(), (v shr 8).toByte())) }
        out.write("RIFF".toByteArray()); le32(36 + pcm.size); out.write("WAVE".toByteArray()); out.write("fmt ".toByteArray()); le32(16)
        le16(1); le16(1); le32(SAMPLE_RATE); le32(SAMPLE_RATE * 2); le16(2); le16(16); out.write("data".toByteArray()); le32(pcm.size); out.write(pcm)
        return out.toByteArray()
    }

    fun explain(code: Int, body: String): String = when (code) {
        400 -> "请求不对（400）：音频格式不支持或内容未通过审核"
        401, 403 -> "密钥不对或没有权限（" + code + "）"
        408 -> "上传超时（408），请再试一次"
        413 -> "录音太大（413）：最长 120 秒、最大 8 MB"
        429 -> "请求太频繁（429），稍后再试"
        503 -> "识别服务暂时不可用（503）"
        504 -> "识别服务超时（504）"
        else -> ConnTest.explain(code, body).message
    }

    fun parseText(body: String): String {
        val o = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: throw TtsException("识别结果看不懂")
        return (o["text"] as? JsonPrimitive)?.contentOrNull ?: throw TtsException("识别结果里没有文字")
    }
}

class HttpAsrClient(private val m: AsrModel, private val client: OkHttpClient = client0) {
    /** 上传 WAV，返回识别文字。 */
    suspend fun transcribe(wav: ByteArray): String = withContext(AiDispatch.io) {
        if (wav.size > AsrRequest.MAX_BYTES) throw TtsException("录音太大：最大 8 MB")
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", "speech.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .also { if (!m.deepseek) { it.addFormDataPart("model", m.model.ifBlank { "whisper-1" }); it.addFormDataPart("response_format", "json") } }
            .build()
        val rb = Request.Builder().url(AsrRequest.url(m)).post(body)
        if (m.key.isNotBlank()) rb.header("Authorization", "Bearer " + m.key.trim())
        try {
            client.newCall(rb.build()).execute().use { r ->
                val s = r.body.string()
                if (!r.isSuccessful) throw AiHttpException(r.code, AsrRequest.explain(r.code, s), AiDispatch.retryAfterMs(r.header("Retry-After")))
                AsrRequest.parseText(s)
            }
        } catch (e: IOException) { throw AiHttpException(0, "网络连不上，稍后再试").also { it.initCause(e) } }
    }
    companion object {
        val client0: OkHttpClient by lazy { ConnTest.defaultClient.newBuilder().readTimeout(90, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS).build() }
    }
}

/** 录音：16kHz 单声道 16 位 PCM；到 120 秒或 8 MiB 自动停止。需要 RECORD_AUDIO 权限。 */
class PcmRecorder {
    @Volatile private var running = false
    private var thread: Thread? = null
    private val pcm = ByteArrayOutputStream()
    @Volatile var limitReached = false; private set
    @Volatile var error: String? = null; private set
    val seconds: Float get() = synchronized(pcm) { pcm.size() } / (AsrRequest.SAMPLE_RATE * 2f)

    fun cancel() { running = false }

    @SuppressWarnings("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        if (thread?.isAlive == true) return false
        val min = android.media.AudioRecord.getMinBufferSize(AsrRequest.SAMPLE_RATE, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
        val rec = try { android.media.AudioRecord(android.media.MediaRecorder.AudioSource.MIC, AsrRequest.SAMPLE_RATE, android.media.AudioFormat.CHANNEL_IN_MONO,
            android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 4096) * 2) } catch (e: Throwable) { error = "打不开麦克风"; return false }
        if (rec.state != android.media.AudioRecord.STATE_INITIALIZED) { runCatching { rec.release() }; error = "打不开麦克风（可能没有录音权限）"; return false }
        running = true; limitReached = false; error = null
        synchronized(pcm) { pcm.reset() }
        thread = Thread {
            val buf = ByteArray(3200)
            try {
                rec.startRecording()
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n < 0) { error = "读取麦克风失败"; break }
                    if (n > 0) synchronized(pcm) {
                        pcm.write(buf, 0, n)
                        if (pcm.size() >= AsrRequest.MAX_BYTES - 44 || pcm.size() >= AsrRequest.SAMPLE_RATE * 2 * AsrRequest.MAX_SECONDS) { limitReached = true; running = false }
                    }
                }
            } catch (e: Throwable) { error = "录音出错" } finally { running = false; runCatching { rec.stop() }; runCatching { rec.release() } }
        }.also { it.start() }
        return true
    }

    /** 停止并返回 WAV。 */
    fun stop(): ByteArray { running = false; runCatching { thread?.join(1500) }; if (thread?.isAlive != true) thread = null; return AsrRequest.wav(synchronized(pcm) { pcm.toByteArray() }) }
    val isRunning: Boolean get() = running
}

/** 系统识别（手机自带的语音识别服务）。 */
fun systemRecognize(ctx: android.content.Context, onResult: (Result<String>) -> Unit): android.speech.SpeechRecognizer? {
    if (!android.speech.SpeechRecognizer.isRecognitionAvailable(ctx)) { onResult(Result.failure(TtsException("这台手机没有系统语音识别"))); return null }
    val sr = android.speech.SpeechRecognizer.createSpeechRecognizer(ctx)
    sr.setRecognitionListener(object : android.speech.RecognitionListener {
        override fun onReadyForSpeech(p: android.os.Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(v: Float) {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onError(code: Int) { onResult(Result.failure(TtsException("系统识别失败（" + code + "）"))); runCatching { sr.destroy() } }
        override fun onResults(res: android.os.Bundle?) {
            val t = res?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            onResult(Result.success(t)); runCatching { sr.destroy() }
        }
        override fun onPartialResults(p: android.os.Bundle?) {}
        override fun onEvent(t: Int, p: android.os.Bundle?) {}
    })
    val i = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "en-US")
    sr.startListening(i)
    return sr
}
