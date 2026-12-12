package app.yejian.english.ai.fake

import app.yejian.english.ai.ocr.*
import kotlinx.coroutines.delay

/** 本地 OCR 模拟替身（明确标注：非真实联调）。failPages 中的用户页返回缺失，用于失败页重试测试。 */
class FakeOcrService(var failPages: MutableSet<Int> = mutableSetOf(), var offline: Boolean = false) : OcrService {
    override val serviceName = "本地 OCR 模拟替身"
    override val endpoint = "fake://tools/ocr"
    val uploads = mutableListOf<OcrUpload>()
    override suspend fun recognize(upload: OcrUpload, purpose: OcrPurpose): OcrResult {
        if (offline) throw java.io.IOException("网络不可用")
        uploads += upload; delay(10)
        val json = buildString {
            append("\n  {\"pages\":[")
            append(upload.userPages.mapIndexedNotNull { i, p -> if (p in failPages) null else "{\"index\":$i,\"text\":\"【模拟OCR】第 $p 页 recognized text.\"}" }.joinToString(","))
            append("]}")
        }
        return OcrResponseParser.parse(json, upload.userPages)
    }
}
