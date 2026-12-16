package app.yejian.english.ai.config

import app.yejian.english.ai.ocr.DeepSeekOcrService
import app.yejian.english.ai.ocr.OcrApiException
import app.yejian.english.ai.ocr.OcrEndpoint
import app.yejian.english.ai.ocr.OcrPurpose
import app.yejian.english.ai.ocr.OcrUpload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * 连接测试失败的归一化分类（与 ham 仓库 ChannelTestErrorType 相同的取值）。
 * 以 HTTP 状态码为主轴；文本只用来消解 400 / 403 / 429 三个歧义状态。
 */
enum class ChannelTestErrorType(val label: String) {
    auth("密钥无效"), permission("没有权限"), not_found("模型或地址不存在"), rate_limit("请求过快"), quota("额度不足"),
    bad_request("请求无效"), server("服务商异常"), network("无法连接"), timeout("连接超时"), unknown("测试失败");
}

/**
 * 「测试连接」的结果（对应 ham 的 ChannelTestResult）：
 * [ok] 是否成功（只有 HTTP 2xx 且内容正确才算）、[message] 能看懂的说明、[errorType] 归一化分类（成功时为空）、
 * [httpCode] 状态码（网络 / 超时等没有响应时为空）、[latencyMs] 用时（成功失败都有，没发出请求时为空）、
 * [detail] 服务商原始错误摘要（已脱敏并截断）、[model] 测试的模型、[target] 请求地址（不含密钥）。
 */
data class ConnResult(val ok: Boolean, val message: String, val httpCode: Int? = null, val target: String = "",
                      val errorType: ChannelTestErrorType? = null, val latencyMs: Long? = null, val detail: String? = null, val model: String? = null) {
    val statusCode: Int? get() = httpCode
    /** 失败分类标签，如「密钥无效 (401)」「连接超时」。 */
    val errorLabel: String get() = (errorType ?: ChannelTestErrorType.unknown).label + (httpCode?.takeIf { it != 200 }?.let { " ($it)" } ?: "")
    /** 一行摘要：成功「测试成功 · 模型 · 312 ms」，失败「密钥无效 (401)」。 */
    val headline: String get() = if (ok) listOfNotNull("测试成功", model?.takeIf { it.isNotBlank() }, latencyMs?.let { "$it ms" }).joinToString(" · ") else errorLabel
    /** 状态胶囊：「连接正常 · 320ms」/「连接失败 · 401」。 */
    val pill: String get() = if (ok) "连接正常" + (latencyMs?.let { " · " + it + "ms" } ?: "") else "连接失败 · " + (httpCode?.takeIf { it != 200 }?.toString() ?: (errorType ?: ChannelTestErrorType.unknown).label)
}
typealias ChannelTestResult = ConnResult

/** 错误归一化（移植自 ham apps/electron/src/main/lib/channel-test-error.ts）：纯函数，可单元测试。 */
object ChannelTestError {
    const val MAX_DETAIL_LENGTH = 500
    private val AUTH_TEXT = Regex("invalid[_\\s-]?(?:api[_\\s-]?)?key|api[_\\s-]?key[_\\s-]?(?:not[_\\s-]?valid|invalid)|incorrect api key|unauthorized|authentication|invalid token|密钥无效|凭证无效|未认证", RegexOption.IGNORE_CASE)
    private val QUOTA_TEXT = Regex("insufficient[_\\s-]?quota|exceeded your current quota|out of credit|billing|payment[_\\s-]?required|余额不足|额度不足|欠费|充值", RegexOption.IGNORE_CASE)
    private val TIMEOUT_TEXT = Regex("timeout|timed out|etimedout|超时", RegexOption.IGNORE_CASE)
    private val SENSITIVE = listOf(
        Regex("\\bBearer\\s+[A-Za-z0-9._~+/=-]+", RegexOption.IGNORE_CASE) to "Bearer [REDACTED]",
        Regex("\\bsk-[A-Za-z0-9_-]{8,}\\b", RegexOption.IGNORE_CASE) to "[REDACTED]",
        Regex("([\"']?(?:api[_-]?key|x-api-key|access[_-]?token|token|authorization|key)[\"']?\\s*[:=]\\s*[\"']?)[^\"',&\\s}]+", RegexOption.IGNORE_CASE) to "$1[REDACTED]",
    )

    fun classifyHttpStatus(status: Int, bodyText: String = ""): ChannelTestErrorType = when {
        status >= 500 -> ChannelTestErrorType.server
        status == 401 -> ChannelTestErrorType.auth
        status == 402 -> ChannelTestErrorType.quota
        status == 403 -> if (AUTH_TEXT.containsMatchIn(bodyText)) ChannelTestErrorType.auth else ChannelTestErrorType.permission
        status == 404 -> ChannelTestErrorType.not_found
        status == 408 -> ChannelTestErrorType.timeout
        status == 429 -> if (QUOTA_TEXT.containsMatchIn(bodyText)) ChannelTestErrorType.quota else ChannelTestErrorType.rate_limit
        status == 400 -> if (AUTH_TEXT.containsMatchIn(bodyText)) ChannelTestErrorType.auth else ChannelTestErrorType.bad_request
        status in setOf(405, 409, 413, 415, 422) -> ChannelTestErrorType.bad_request
        else -> ChannelTestErrorType.unknown
    }

    /** 兼容 {error:{message}} / {message} / {error:"..."}；非 JSON 原样返回。 */
    fun extractErrorMessage(bodyText: String): String {
        val t = bodyText.trim(); if (t.isEmpty()) return ""
        return runCatching {
            val j = Json.parseToJsonElement(t) as? JsonObject ?: return t
            val e = j["error"]
            if (e is JsonPrimitive) return e.content
            val target = (e as? JsonObject) ?: j
            fun str(k: String) = (target[k] as? JsonPrimitive)?.content.orEmpty()
            str("message").ifEmpty { str("code").ifEmpty { str("type").ifEmpty { str("status") } } }.ifEmpty { t }
        }.getOrDefault(t)
    }

    /** 脱敏、压缩空白并截断。 */
    fun summarizeDetail(text: String, max: Int = MAX_DETAIL_LENGTH): String? {
        var r = text
        SENSITIVE.forEach { (p, rep) -> r = p.replace(r, rep) }
        r = r.replace(Regex("\\s+"), " ").trim()
        if (r.isEmpty()) return null
        return if (r.length > max) r.take(max) + "…" else r
    }

    fun classifyThrowable(e: Throwable): ChannelTestErrorType {
        val t = e.toString() + " " + (e.cause?.toString() ?: "")
        return when {
            e is java.io.InterruptedIOException || TIMEOUT_TEXT.containsMatchIn(t) -> ChannelTestErrorType.timeout
            e is IllegalArgumentException -> ChannelTestErrorType.bad_request
            else -> ChannelTestErrorType.network
        }
    }
}

/**
 * 与 ai-flashcards lib/services/conn_test.dart 相同的测试方式：
 * 对话模型发一句「你好」，请求体只有 model / messages / max_tokens / stream，绝不附带思考或其它扩展字段。
 */
object ConnTest {
    private val JSON = "application/json".toMediaType()
    private val parser = Json { ignoreUnknownKeys = true }
    val defaultClient: OkHttpClient by lazy { OkHttpClient.Builder().dispatcher(app.yejian.english.ai.AiDispatch.okDispatcher()).connectionPool(app.yejian.english.ai.AiDispatch.pool()).connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS).addInterceptor(app.yejian.english.ai.RequestStats.interceptor).build() }

    fun checkUrl(baseUrl: String): String? {
        if (baseUrl.isBlank()) return "还没有填写接口地址"
        val u = baseUrl.trim().toHttpUrlOrNull() ?: return "接口地址格式不对，应该以 https:// 开头"
        if (u.host.isEmpty()) return "接口地址格式不对，应该以 https:// 开头"
        return null
    }

    fun detail(body: String): String {
        var s = body.trim()
        runCatching { val j = parser.parseToJsonElement(s)
            val e = (j as? JsonObject)?.get("error")
            s = when { e is JsonObject && e["message"] != null -> e["message"]!!.jsonPrimitive.content
                e is JsonPrimitive -> e.content
                j is JsonObject && j["message"] != null -> j["message"]!!.jsonPrimitive.content
                else -> s } }
        s = s.replace(Regex("\\s+"), " ")
        return if (s.length > 100) s.take(100) + "…" else s
    }

    private val modelMissing = Regex("model.{0,40}(not exist|not found|does not exist|not supported|invalid|unknown|no such|unavailable)|(not exist|not found|unknown|invalid|no such).{0,20}model|model_not_found|模型.{0,10}(不存在|无效|不可用|不支持)", RegexOption.IGNORE_CASE)

    fun explain(code: Int, body: String, model: Boolean = true): ConnResult {
        val hint = detail(body); val more = if (hint.isEmpty()) "" else "（$hint）"
        val msg = when {
            code == 401 -> "密钥不对，或者已经失效（401）$more"
            code == 402 -> "账户余额不足（402）"
            code == 403 -> if (model && modelMissing.containsMatchIn(body)) "这个密钥没有用这个模型的权限（403）" else "密钥没有权限（403），检查密钥是否属于这个服务商$more"
            code == 404 || code == 400 || code == 422 -> when {
                model && modelMissing.containsMatchIn(body) -> "找不到这个模型，检查模型名有没有写对（$code）"
                code == 404 -> "接口地址不对（404）。一般要写到 /v1 这一级，比如 https://api.xxx.com/v1"
                else -> "服务商拒绝了请求（$code）$more"
            }
            code == 429 -> "请求太频繁，或额度用完了（429），稍后再试$more"
            code >= 500 -> "服务商那边暂时出了问题（$code），稍后再试"
            else -> "请求失败（$code）$more"
        }
        val type = if (model && code in setOf(400, 403, 404, 422) && modelMissing.containsMatchIn(body)) ChannelTestErrorType.not_found else ChannelTestError.classifyHttpStatus(code, body)
        return ConnResult(false, msg, code, errorType = type, detail = ChannelTestError.summarizeDetail(ChannelTestError.extractErrorMessage(body)))
    }

    /** 生图 / 语音测试超时：写明实际等待上限（秒）。 */
    fun timeoutLimit(r: ConnResult, seconds: Int): ConnResult =
        if (r.errorType == ChannelTestErrorType.timeout) r.copy(message = "等了 " + seconds + " 秒没有回应（超时），检查接口地址和网络") else r

    fun network(e: Throwable): ConnResult {
        val t = e.toString()
        val msg = when {
            e is java.io.InterruptedIOException || t.contains("timeout", true) -> "等了很久没有回应（超时），检查接口地址和网络"
            t.contains("SSL", true) || t.contains("CERTIFICATE", true) || t.contains("Handshake", true) -> "安全连接失败，检查地址是 https 还是 http"
            e is java.net.UnknownHostException || e is java.net.ConnectException || t.contains("Unable to resolve host") -> "连不上服务器，检查接口地址和网络"
            e is IllegalArgumentException -> "接口地址格式不对"
            else -> "测试失败：" + (e.message ?: t)
        }
        return ConnResult(false, msg, errorType = ChannelTestError.classifyThrowable(e), detail = ChannelTestError.summarizeDetail(e.message ?: t))
    }

    /** 补齐结果：用时、模型；没有分类的失败按状态码 / 文字归类。没发出请求（target 为空）时不记用时。 */
    fun finish(r: ConnResult, elapsedMs: Long, model: String?): ConnResult {
        val type = if (r.ok) null else r.errorType ?: when {
            r.httpCode != null && r.httpCode != 200 -> ChannelTestError.classifyHttpStatus(r.httpCode, r.message)
            r.httpCode == 200 -> if (modelMissing.containsMatchIn(r.message) || r.message.contains("找不到这个模型")) ChannelTestErrorType.not_found else ChannelTestErrorType.unknown
            r.target.isEmpty() -> if (r.message.contains("密钥")) ChannelTestErrorType.auth else ChannelTestErrorType.bad_request
            else -> ChannelTestErrorType.unknown
        }
        return r.copy(errorType = type, latencyMs = if (r.target.isEmpty()) r.latencyMs else elapsedMs, model = r.model ?: model?.trim()?.takeIf { it.isNotEmpty() })
    }

    private suspend fun timed(model: String?, block: suspend () -> ConnResult): ConnResult {
        val t0 = System.nanoTime(); val r = block(); return finish(r, (System.nanoTime() - t0) / 1_000_000, model)
    }

    /** 服务商还没有模型时的连通性测试：GET {base}/models，仅 2xx 算成功。 */
    suspend fun modelsProbe(baseUrl: String, apiKey: String, keyOptional: Boolean = false, client: OkHttpClient = defaultClient): ConnResult = timed(null) {
        checkUrl(baseUrl)?.let { return@timed ConnResult(false, it) }
        if (apiKey.isBlank() && !keyOptional) return@timed ConnResult(false, "还没有填写 API 密钥")
        val url = ModelCatalog.modelsUrlOf(baseUrl)
        try {
            withContext(Dispatchers.IO) {
                val rb = Request.Builder().url(url).get()
                if (apiKey.isNotBlank()) rb.header("Authorization", "Bearer " + apiKey.trim())
                client.newCall(rb.build()).execute().use { r -> val body = r.body.string()
                    if (r.isSuccessful) ConnResult(true, "连接正常，可以拉取模型列表", r.code, url) else explain(r.code, body, model = false).copy(target = url) }
            }
        } catch (e: Exception) { network(e).copy(target = url) }
    }

    private suspend fun post(client: OkHttpClient, url: String, key: String, body: JsonObject): Pair<Int, String> = withContext(Dispatchers.IO) {
        val rb = Request.Builder().url(url).post(body.toString().toRequestBody(JSON)).header("Content-Type", "application/json")
        if (key.isNotBlank()) rb.header("Authorization", "Bearer " + key.trim())
        client.newCall(rb.build()).execute().use { r -> r.code to r.body.string() }
    }

    /** 对话模型（通用 / 联网 / 视觉都用它）：发一句「你好」，只要很短的回答。[imagePngBase64] 不为空时附一张小图。 */
    suspend fun llm(baseUrl: String, apiKey: String, model: String, keyOptional: Boolean = false, imagePngBase64: String? = null,
                    client: OkHttpClient = defaultClient): ConnResult = timed(model) { llmRaw(baseUrl, apiKey, model, keyOptional, imagePngBase64, client) }
    private suspend fun llmRaw(baseUrl: String, apiKey: String, model: String, keyOptional: Boolean, imagePngBase64: String?, client: OkHttpClient): ConnResult {
        checkUrl(baseUrl)?.let { return ConnResult(false, it) }
        if (model.isBlank()) return ConnResult(false, "还没有填写模型名称")
        if (apiKey.isBlank() && !keyOptional) return ConnResult(false, "还没有填写 API 密钥")
        val url = ChatRequest.url(baseUrl)
        val started = System.currentTimeMillis()
        return try {
            val messages = if (imagePngBase64 == null) ChatRequest.userText("你好，回复一个字就行。") else ChatRequest.userWithImage("图里是什么颜色？回复一个词。", imagePngBase64)
            var (code, body) = post(client, url, apiKey, ChatRequest.body(model, messages, maxTokens = 16))
            // 个别新模型只认 max_completion_tokens
            if (code == 400 && body.contains("max_completion_tokens")) { val r2 = post(client, url, apiKey, ChatRequest.body(model, messages, maxTokens = 16, limitKey = "max_completion_tokens")); code = r2.first; body = r2.second }
            if (code != 200) return explain(code, body).copy(target = url)
            val j = runCatching { parser.parseToJsonElement(body) as? JsonObject }.getOrNull()
            if (j?.get("error") != null) return ConnResult(false, if (modelMissing.containsMatchIn(body)) "找不到这个模型，检查模型名有没有写对" else "服务商返回了错误：" + detail(body), 200, url)
            if (j == null || j["choices"] !is JsonArray) return ConnResult(false, "这个地址返回的不是模型接口的内容，检查地址是否写到 /v1 这一级", 200, url)
            val secs = Math.round((System.currentTimeMillis() - started) / 100.0) / 10.0
            ConnResult(true, (if (imagePngBase64 != null) "可以用，能接收图片，" else "可以用，") + "用时 " + secs + " 秒", 200, url)
        } catch (e: Exception) { network(e).copy(target = url) }
    }

    /** 生图：POST {base}/images/generations，只发 model / prompt / n。拿到图片地址或数据才算可用。 */
    suspend fun image(baseUrl: String, apiKey: String, model: String, client: OkHttpClient = app.yejian.english.ai.HttpImageGenerator.imageClient): ConnResult = timed(model) { imageRaw(baseUrl, apiKey, model, client) }
    private suspend fun imageRaw(baseUrl: String, apiKey: String, model: String, client: OkHttpClient): ConnResult {
        checkUrl(baseUrl)?.let { return ConnResult(false, it) }
        if (model.isBlank()) return ConnResult(false, "还没有填写模型名称")
        if (apiKey.isBlank()) return ConnResult(false, "还没有填写 API 密钥")
        val b = baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions")
        val url = if (b.endsWith("/images/generations")) b else "$b/images/generations"
        return try {
            val (code, body) = post(client, url, apiKey, buildJsonObject { put("model", model.trim()); put("prompt", "a small plain blue circle on white"); put("n", 1) })
            if (code != 200) return explain(code, body).copy(target = url)
            val first = runCatching { (parser.parseToJsonElement(body) as JsonObject)["data"]!!.jsonArray[0].jsonObject }.getOrNull()
            if (first?.get("url") != null || first?.get("b64_json") != null) ConnResult(true, "可以用，已生成图片", 200, url)
            else ConnResult(false, "返回里没有图片：" + detail(body), 200, url)
        } catch (e: Exception) { timeoutLimit(network(e), 180).copy(target = url) }
    }

    /** 一页很小的 PDF，用来试 OCR（内容是一行字）。 */
    fun tinyPdf(): ByteArray {
        val stream = "BT /F1 18 Tf 20 100 Td (Test 1+1=2) Tj ET"
        val objs = listOf("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 160] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
            "<< /Length " + stream.length + " >>\nstream\n" + stream + "\nendstream", "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
        val out = StringBuilder("%PDF-1.4\n"); val offsets = ArrayList<Int>()
        objs.forEachIndexed { i, o -> offsets += out.length; out.append(i + 1).append(" 0 obj\n").append(o).append("\nendobj\n") }
        val xref = out.length
        out.append("xref\n0 ").append(objs.size + 1).append("\n0000000000 65535 f \n")
        offsets.forEach { out.append(it.toString().padStart(10, '0')).append(" 00000 n \n") }
        out.append("trailer\n<< /Size ").append(objs.size + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n")
        return out.toString().toByteArray()
    }

    /** Kimi 文件解析：传一个很小的文本文件，成功后马上删掉。 */
    suspend fun kimiFile(baseUrl: String, apiKey: String, client: OkHttpClient = OcrEndpoint.sharedClient): ConnResult = timed("Kimi 文件解析") { kimiRaw(baseUrl, apiKey, client) }
    private suspend fun kimiRaw(baseUrl: String, apiKey: String, client: OkHttpClient): ConnResult {
        checkUrl(baseUrl)?.let { return ConnResult(false, it) }
        if (apiKey.isBlank()) return ConnResult(false, "还没有填写 Kimi 密钥")
        val url = baseUrl.trim().trimEnd('/') + "/files"
        return try {
            val r = app.yejian.english.ai.ocr.KimiFileService(baseUrl, { apiKey.trim() }, client).recognize(OcrUpload("test.txt", "text/plain", "测试 1+1=2".toByteArray(), listOf(1)), OcrPurpose.TEXT)
            if (r.pages.isNotEmpty()) ConnResult(true, "可以用，文件解析服务正常", 200, url) else ConnResult(false, "没有取回内容", 200, url)
        } catch (e: IllegalStateException) {
            val code = Regex("（(\\d+)）").find(e.message.orEmpty())?.groupValues?.get(1)?.toInt()
            if (code == 404) ConnResult(false, "接口地址不对（404）。Kimi 官方地址是 https://api.moonshot.cn/v1", 404, url) else if (code != null) explain(code, "", model = false).copy(target = url) else network(e).copy(target = url)
        } catch (e: Exception) { network(e).copy(target = url) }
    }

    /** DeepSeek OCR：POST {base}/v1/tools/ocr，multipart 只有 file + purpose。 */
    suspend fun deepseekOcr(baseUrl: String, apiKey: String, purpose: String = OcrModes.TEXT, client: OkHttpClient = OcrEndpoint.sharedClient): ConnResult = timed("DeepSeek OCR") { ocrRaw(baseUrl, apiKey, purpose, client) }
    private suspend fun ocrRaw(baseUrl: String, apiKey: String, purpose: String, client: OkHttpClient): ConnResult {
        checkUrl(baseUrl)?.let { return ConnResult(false, it) }
        if (apiKey.isBlank()) return ConnResult(false, "还没有填写密钥（OCR 密钥留空时用 DeepSeek 服务商的密钥，那边也没填）")
        val url = OcrEndpoint.normalize(baseUrl)
        return try {
            DeepSeekOcrService(url, { apiKey.trim() }, client).recognize(OcrUpload("test.pdf", "application/pdf", tinyPdf(), listOf(1)), if (purpose == OcrModes.RICH) OcrPurpose.RICH_LAYOUT else OcrPurpose.TEXT)
            ConnResult(true, "可以用，OCR 服务正常", 200, url)
        } catch (e: OcrApiException) { ConnResult(false, e.message.orEmpty(), 200, url)
        } catch (e: IllegalStateException) {
            val code = Regex("HTTP (\\d+)").find(e.message.orEmpty())?.groupValues?.get(1)?.toInt()
            if (code == 404) ConnResult(false, "接口地址不对，或者这个地址不支持 OCR（404）。DeepSeek 官方地址是 https://api.deepseek.com", 404, url)
            else if (code != null) explain(code, e.message.orEmpty().substringAfter("：", ""), model = false).copy(target = url) else network(e).copy(target = url)
        } catch (e: Exception) { network(e).copy(target = url) }
    }
}
