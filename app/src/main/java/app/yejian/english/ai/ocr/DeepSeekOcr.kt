package app.yejian.english.ai.ocr

import app.yejian.english.ai.HttpLimits
import app.yejian.english.ai.executeCancellableText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

enum class OcrPurpose(val wire: String) { TEXT("text_recognition"), RICH_LAYOUT("rich_layout_recognition") }

data class OcrUpload(val fileName: String, val mime: String, val bytes: ByteArray, val userPages: List<Int>)
data class OcrPageResult(val index: Int, val userPage: Int, val text: String)
data class OcrResult(val pages: List<OcrPageResult>, val missingUserPages: List<Int>, val issues: List<String>)

/** 独立 OCR 服务接口（与通用/视觉模型解耦）。 */
interface OcrService { val serviceName: String; val endpoint: String; suspend fun recognize(upload: OcrUpload, purpose: OcrPurpose): OcrResult }

/** 响应解析：容忍前导空白；pages[].index 从 0 开始，映射到用户页码；核对页数、页序与缺页。 */
object OcrResponseParser {
    fun parse(body: String, userPages: List<Int>): OcrResult {
        val root = Json.parseToJsonElement(body.trim()).jsonObject
        root["error"]?.let { e -> val o = e as? JsonObject
            throw OcrApiException(o?.get("message")?.jsonPrimitive?.contentOrNull ?: e.toString(), o?.get("code")?.jsonPrimitive?.contentOrNull ?: o?.get("type")?.jsonPrimitive?.contentOrNull) }
        val arr = root["pages"]?.jsonArray ?: JsonArray(emptyList())
        val issues = mutableListOf<String>()
        val raw = arr.mapNotNull { it as? JsonObject }.mapNotNull { o ->
            val idx = (o["index"] as? JsonPrimitive)?.intOrNull ?: run { issues += "有一页缺少 index，已忽略"; return@mapNotNull null }
            val text = OcrText.clean((o["text"] ?: o["markdown"] ?: o["content"])?.jsonPrimitive?.contentOrNull.orEmpty())
            if (o["finish_reason"]?.jsonPrimitive?.contentOrNull == "length") issues += "第 " + (idx + 1) + " 页输出达到上限，可能被截断"
            idx to text
        }
        if (raw.map { it.first } != raw.map { it.first }.sorted()) issues += "页序错乱，已按 index 重排"
        if (raw.size != userPages.size) issues += "页数不一致：发送 ${userPages.size} 页，返回 ${raw.size} 页"
        val pages = raw.sortedBy { it.first }.mapNotNull { (i, t) ->
            val up = userPages.getOrNull(i); if (up == null) { issues += "多余页 index=$i"; null } else OcrPageResult(i, up, t) }
        val missing = userPages.filterIndexed { i, _ -> pages.none { it.index == i } }
        return OcrResult(pages, missing, issues)
    }
}

/** 服务在 200 响应体里返回的 {"error":{...}}（识别开始后失败不会改状态码）。 */
class OcrApiException(msg: String, val code: String?) : Exception("OCR 失败：" + msg)

/** 清理 DeepSeek OCR 的定位标记：<｜ref｜>标题<｜/ref｜><｜box｜>[[x1,y1,x2,y2]]<｜/box｜> → 标题。 */
object OcrText {
    private val BAR = "[｜|]"
    private val BOX = Regex("<" + BAR + "box" + BAR + ">.*?<" + BAR + "/box" + BAR + ">", RegexOption.DOT_MATCHES_ALL)
    private val DET = Regex("<" + BAR + "det" + BAR + ">.*?<" + BAR + "/det" + BAR + ">", RegexOption.DOT_MATCHES_ALL)
    private val TAG = Regex("<" + BAR + "/?[a-z_]+" + BAR + ">")
    fun clean(s: String): String = s.replace(BOX, "").replace(DET, "").replace(TAG, "").lines().joinToString("\n") { it.trimEnd() }.replace(Regex("\n{3,}"), "\n\n").trim()
}

/** 官方地址：https://api.deepseek.com/v1/tools/ocr（来源：api-docs.deepseek.com/guides/ocr）。 */
object OcrEndpoint {
    const val DEEPSEEK = "https://api.deepseek.com/v1/tools/ocr"
    /** 由基础地址推出完整接口：已含 /tools/ocr 原样；以 /v1 结尾补 /tools/ocr；DeepSeek 官方域名补 /v1/tools/ocr。 */
    fun normalize(base: String): String {
        val b = base.trim().trimEnd('/')
        return when {
            b.endsWith("/tools/ocr") -> b
            b.endsWith("/v1") -> b + "/tools/ocr"
            Regex("^https?://api\\.deepseek\\.com$").matches(b) -> b + "/v1/tools/ocr"
            else -> b + "/tools/ocr"
        }
    }
    val sharedClient: OkHttpClient by lazy {
        OkHttpClient.Builder().dispatcher(app.yejian.english.ai.AiDispatch.okDispatcher()).connectionPool(app.yejian.english.ai.AiDispatch.pool()).connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS).writeTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).callTimeout(190, java.util.concurrent.TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    }
}

/**
 * DeepSeek 官方 OCR：POST https://api.deepseek.com/v1/tools/ocr，Authorization: Bearer 密钥，
 * multipart/form-data 只含 file（带文件名）+ purpose 两个字段；多余字段（model、prompt 等）会被 400 拒绝。
 * 响应先有换行保活，再给一个 JSON（pages[].index 从 0 开始）；失败时 200 里也可能是 {"error":…}。
 */
class DeepSeekOcrService(private val baseUrl: String = OcrEndpoint.DEEPSEEK, private val apiKey: () -> String, private val client: OkHttpClient = OcrEndpoint.sharedClient) : OcrService {
    override val serviceName = "DeepSeek OCR"
    override val endpoint: String get() = OcrEndpoint.normalize(baseUrl)
    fun buildMultipart(upload: OcrUpload, purpose: OcrPurpose): MultipartBody = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("file", upload.fileName, upload.bytes.toRequestBody(upload.mime.toMediaType()))
        .addFormDataPart("purpose", purpose.wire).build()
    fun buildRequest(upload: OcrUpload, purpose: OcrPurpose): Request = Request.Builder().url(endpoint)
        .header("Authorization", "Bearer " + apiKey()).post(buildMultipart(upload, purpose)).build()
    override suspend fun recognize(upload: OcrUpload, purpose: OcrPurpose): OcrResult {
        val r = client.executeCancellableText(buildRequest(upload, purpose), HttpLimits.OCR_BYTES)
        if (!r.isSuccessful) { val msg = runCatching { ((Json.parseToJsonElement(r.body) as? JsonObject)?.get("error") as? JsonObject)?.get("message")?.let { (it as? JsonPrimitive)?.contentOrNull } }.getOrNull()
            throw app.yejian.english.ai.AiHttpException(r.code, "OCR HTTP " + r.code + (msg?.let { "：" + it } ?: ""), app.yejian.english.ai.AiDispatch.retryAfterMs(r.retryAfter)) }
        return OcrResponseParser.parse(r.body, upload.userPages)
    }
}


/** Kimi 文件解析：POST {base}/files（purpose=file-extract）→ GET /files/{id}/content → 删除文件。整份文字记在第一页。 */
class KimiFileService(private val baseUrl: String, private val apiKey: () -> String, private val client: OkHttpClient = OcrEndpoint.sharedClient) : OcrService {
    override val serviceName = "Kimi 文件解析"
    override val endpoint: String get() = baseUrl.trim().trimEnd('/') + "/files"
    /** 最近一次服务端文件删除失败的 id（已重试仍失败时上报，界面可提示手动清理）；成功清理后为 null。 */
    @Volatile var lastDeleteFailureId: String? = null; private set

    override suspend fun recognize(upload: OcrUpload, purpose: OcrPurpose): OcrResult {
        val b = baseUrl.trim().trimEnd('/')
        val up = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("purpose", "file-extract")
            .addFormDataPart("file", upload.fileName, upload.bytes.toRequestBody(upload.mime.toMediaType())).build()
        val uploadResp = client.executeCancellableText(Request.Builder().url("$b/files").header("Authorization", "Bearer " + apiKey()).post(up).build(), HttpLimits.OCR_BYTES)
        if (!uploadResp.isSuccessful) error("Kimi 上传失败（" + uploadResp.code + "）")
        val id = ((runCatching { Json.parseToJsonElement(uploadResp.body) as? JsonObject }.getOrNull())?.get("id") as? JsonPrimitive)?.contentOrNull
            ?: error("Kimi 上传返回里没有文件 id")
        // id 进 URL 前编码，防路径注入（中26）
        val encId = java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20")
        var deleteIssue: String? = null
        try {
            val contentResp = client.executeCancellableText(Request.Builder().url("$b/files/$encId/content").header("Authorization", "Bearer " + apiKey()).get().build(), HttpLimits.OCR_BYTES)
            if (!contentResp.isSuccessful) error("Kimi 取回内容失败（" + contentResp.code + "）")
            val raw = contentResp.body
            val text = runCatching { (Json.parseToJsonElement(raw) as? JsonObject)?.get("content")?.let { (it as? JsonPrimitive)?.contentOrNull } }.getOrNull() ?: raw
            val first = upload.userPages.firstOrNull() ?: 1
            val issues = mutableListOf<String>()
            if (upload.userPages.size > 1) issues += "Kimi 整批返回一段文字，已记在第 " + first + " 页"
            deleteIssue = deleteWithRetry(b, encId, id)
            deleteIssue?.let { issues += it }
            return OcrResult(listOf(OcrPageResult(0, first, text.trim())), upload.userPages.drop(1), issues)
        } catch (e: Throwable) {
            // 取回失败/取消也要清理服务端孤儿文件（NonCancellable 保证取消时也删），删除失败记入 lastDeleteFailureId 上报
            withContext(NonCancellable) { deleteWithRetry(b, encId, id) }
            throw e
        }
    }

    /** 删除服务端文件：失败重试一次；仍失败返回上报文案并记 lastDeleteFailureId，不再静默（中26）。 */
    private suspend fun deleteWithRetry(base: String, encId: String, rawId: String): String? {
        repeat(2) {
            val ok = try {
                client.executeCancellableText(Request.Builder().url("$base/files/$encId").header("Authorization", "Bearer " + apiKey()).delete().build()).isSuccessful
            } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            if (ok) { lastDeleteFailureId = null; return null }
        }
        lastDeleteFailureId = rawId
        return "Kimi 服务端文件删除失败（id=$rawId），已重试仍失败，可能在服务端留有副本，可稍后在 Kimi 控制台手动删除"
    }
}

/**
 * 未配置 OCR 密钥时的服务（中9）：recognize 明确抛 AiNotConfiguredException，
 * 不再静默换模拟替身把假文本入库。serviceName/endpoint 供 UI 显示未配置状态。
 */
class UnconfiguredOcrService(private val reason: String = "还没有配置 OCR 密钥") : OcrService {
    override val serviceName = "未配置 OCR"
    override val endpoint = ""
    override suspend fun recognize(upload: OcrUpload, purpose: OcrPurpose): OcrResult =
        throw app.yejian.english.domain.ai.AiNotConfiguredException(reason + "：请到「设置 → 文档解析 / OCR」填密钥，或改用本地提取")
}

/** 本地提取：只读 PDF 文字层，不能识别图片。 */
class LocalTextOnlyOcr : OcrService {
    override val serviceName = "本地提取文字层"
    override val endpoint = "local://text-layer"
    override suspend fun recognize(upload: OcrUpload, purpose: OcrPurpose): OcrResult = error("当前解析方式是「本地提取」，它只读取 PDF 自带的文字层，不能识别图片或扫描页。请在 设置 → 文档解析 / OCR 改用 DeepSeek OCR 或 Kimi。")
}

/** 按设置里选的模式（纯文字 / 版面）决定 DeepSeek 的 purpose。 */
class ConfiguredOcr(private val inner: OcrService, private val modes: () -> List<String>) : OcrService {
    override val serviceName get() = inner.serviceName
    override val endpoint get() = inner.endpoint
    override suspend fun recognize(upload: OcrUpload, purpose: OcrPurpose): OcrResult =
        inner.recognize(upload, if (modes().firstOrNull() == "rich_layout_recognition") OcrPurpose.RICH_LAYOUT else purpose)
}


/** 多页并发识别：每页单独请求，同时在途不超过 OCR 并发数（1–1000）；某页失败只记为缺页，可单独重试。 */
object OcrBatch {
    suspend fun recognizePages(svc: OcrService, pages: List<Pair<Int, ByteArray>>, mime: String, purpose: OcrPurpose, concurrency: Int,
                               policy: app.yejian.english.ai.RetryPolicy = app.yejian.english.ai.RetryPolicy(), onProgress: (Int, Int) -> Unit = { _, _ -> }): OcrResult {
        val got = java.util.concurrent.ConcurrentHashMap<Int, String>(); val issues = java.util.Collections.synchronizedList(mutableListOf<String>())
        val n = java.util.concurrent.atomic.AtomicInteger()
        app.yejian.english.ai.ConcurrentRunner.run(pages, concurrency, policy, onEach = { (page, _), err -> if (err != null) issues += "第 $page 页：" + (err.message ?: "失败"); onProgress(n.incrementAndGet(), pages.size) }) { (page, bytes) ->
            val r = svc.recognize(OcrUpload("page-$page." + (if (mime.contains("png")) "png" else "pdf"), mime, bytes, listOf(page)), purpose)
            got[page] = r.pages.joinToString("\n\n") { it.text }.trim()
        }
        val ordered = pages.map { it.first }
        return OcrResult(ordered.filter { got.containsKey(it) }.mapIndexed { i, p -> OcrPageResult(i, p, got[p].orEmpty()) }, ordered.filter { !got.containsKey(it) }, issues.toList())
    }
}
