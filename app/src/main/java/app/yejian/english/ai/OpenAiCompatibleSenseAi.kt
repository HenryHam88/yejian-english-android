package app.yejian.english.ai

import app.yejian.english.domain.ai.AiOfflineException
import app.yejian.english.domain.ai.AiSenseRequest
import app.yejian.english.domain.ai.AiSenseResult
import app.yejian.english.domain.ai.SenseAi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * OpenAI 兼容 chat/completions 通用服务（支持同域不同端口与路径前缀的中转站）。
 * 注意：阶段 1 仅以 MockWebServer 做协议拼装测试，尚未与真实服务联调。
 * 密钥仅在内存中传入请求头，不进入日志与缓存键。
 */
class OpenAiCompatibleSenseAi(
    private val baseUrl: String,
    private val apiKey: () -> String,
    override val modelId: String,
    private val client: OkHttpClient = OkHttpClient(),
) : SenseAi {
    override val serviceId: String get() = baseUrl.trimEnd('/')
    override val promptVersion = "sense-v1"

    fun endpoint(): String = baseUrl.trimEnd('/') + (if (baseUrl.trimEnd('/').endsWith("/v1")) "" else "/v1") + "/chat/completions"

    fun buildBody(req: AiSenseRequest): String = buildJsonObject {
        put("model", modelId)
        put("temperature", 0)
        putJsonObject("response_format") { put("type", "json_object") }
        putJsonArray("messages") {
            addJsonObject { put("role", "system"); put("content", "You explain the meaning of an English word or phrase in its sentence for Chinese learners. Reply JSON {headword, contextMeaningZh, evidence, senseId}. senseId must be one of the given candidate ids or null. Only explain this sentence's sense.") }
            addJsonObject { put("role", "user"); put("content", "sentence: ${req.sentence}\nselection: ${req.surface}\nheadword: ${req.headword ?: ""}\ncandidateSenseIds: ${req.candidateSenseIds.joinToString(",")}") }
        }
    }.toString()

    override suspend fun contextSense(req: AiSenseRequest): AiSenseResult = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(endpoint())
            .header("Authorization", "Bearer " + apiKey())
            .post(buildBody(req).toRequestBody("application/json".toMediaType())).build()
        val text = try { client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            r.body.string()
        } } catch (e: IOException) { throw AiOfflineException() }
        val content = Json.parseToJsonElement(text).jsonObject["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
        val o = Json.parseToJsonElement(content).jsonObject
        AiSenseResult(o["headword"]?.jsonPrimitive?.content ?: req.surface, o["contextMeaningZh"]!!.jsonPrimitive.content, o["evidence"]?.jsonPrimitive?.content ?: "", o["senseId"]?.jsonPrimitive?.contentOrNull?.takeIf { it in req.candidateSenseIds })
    }
}
