package app.yejian.english.ai.ocr

import kotlinx.coroutines.Dispatchers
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
        val root = Json.parseToJsonElement(body.trimStart()).jsonObject
        val arr = root["pages"]?.jsonArray ?: JsonArray(emptyList())
        val issues = mutableListOf<String>()
        val raw = arr.map { it.jsonObject }.map { o ->
            val idx = o["index"]!!.jsonPrimitive.int
            val text = (o["text"] ?: o["markdown"] ?: o["content"])?.jsonPrimitive?.contentOrNull.orEmpty()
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

/**
 * DeepSeek 官方参考协议：POST {base}/tools/ocr，multipart/form-data：
 * file（带文件名）+ purpose；绝不加入 model 或提示词字段。阶段 2 仅做协议拼装测试，未真实联调。
 */
class DeepSeekOcrService(private val baseUrl: String, private val apiKey: () -> String, private val client: OkHttpClient = OkHttpClient()) : OcrService {
    override val serviceName = "DeepSeek OCR"
    override val endpoint: String get() = baseUrl.trimEnd('/') + "/tools/ocr"
    fun buildMultipart(upload: OcrUpload, purpose: OcrPurpose): MultipartBody = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("file", upload.fileName, upload.bytes.toRequestBody(upload.mime.toMediaType()))
        .addFormDataPart("purpose", purpose.wire).build()
    fun buildRequest(upload: OcrUpload, purpose: OcrPurpose): Request = Request.Builder().url(endpoint)
        .header("Authorization", "Bearer " + apiKey()).post(buildMultipart(upload, purpose)).build()
    override suspend fun recognize(upload: OcrUpload, purpose: OcrPurpose): OcrResult = withContext(Dispatchers.IO) {
        client.newCall(buildRequest(upload, purpose)).execute().use { r ->
            if (!r.isSuccessful) error("OCR HTTP ${r.code}")
            OcrResponseParser.parse(r.body.string(), upload.userPages)
        }
    }
}
