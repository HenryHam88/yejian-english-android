package app.yejian.english.ai

import app.yejian.english.ai.config.ChatRequest
import app.yejian.english.ai.config.ConnTest
import app.yejian.english.ai.fake.FakeMode
import app.yejian.english.ai.fake.FakeSenseAi
import app.yejian.english.ai.web.WebAugment
import app.yejian.english.ai.web.WebContext
import app.yejian.english.domain.ai.AiOfflineException
import app.yejian.english.domain.ai.AiSenseRequest
import app.yejian.english.domain.ai.AiSenseResult
import app.yejian.english.domain.ai.SenseAi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * 点词补义（本句语境义）：配置了「通用文本」模型时走真实的 chat/completions（请求体只有标准字段，思考参数按用户所选档位），
 * 「AI 联网搜索」开启且有可用搜索服务时，先走搜索链（深度搜索再读网页正文）把资料作为不可信参考放进系统提示；
 * 没配置模型或在「开发与测试」里开了模拟时，用本地测试替身。
 */
class ConfiguredSenseAi(
    val fake: FakeSenseAi,
    private val target: () -> Target?,
    private val webContext: suspend (String) -> WebContext?,
    private val client: OkHttpClient = ConnTest.defaultClient,
) : SenseAi {
    data class Target(val baseUrl: String, val key: String, val model: String, val kind: String, val level: String?, val web: Boolean)

    var mode: FakeMode get() = fake.mode; set(v) { fake.mode = v }
    /** 最近一次请求实际用到的联网资料（界面显示「联网参考」）。 */
    @Volatile var lastWeb: WebContext? = null; private set

    private fun live(): Target? = if (fake.mode == FakeMode.NORMAL) target() else null
    val isLive: Boolean get() = live() != null
    override val serviceId: String get() = live()?.let { t -> t.baseUrl.trim().toHttpUrlOrNull()?.host ?: t.baseUrl } ?: fake.serviceId
    override val modelId: String get() = live()?.model ?: fake.modelId
    override val promptVersion: String get() = if (live()?.web == true) "sense-v2-web" else "sense-v2"

    override suspend fun contextSense(req: AiSenseRequest): AiSenseResult {
        val t = live() ?: return fake.contextSense(req)
        val web = if (t.web) runCatching { webContext(query(req)) }.getOrNull() else null
        lastWeb = web
        val body = ChatRequest.body(t.model, messages(req, web), t.kind, t.level)
        val text = withContext(AiDispatch.io) {
            val rb = Request.Builder().url(ChatRequest.url(t.baseUrl)).post(body.toString().toRequestBody("application/json".toMediaType()))
            if (t.key.isNotBlank()) rb.header("Authorization", "Bearer " + t.key.trim())
            try { client.newCall(rb.build()).execute().use { r -> val s = r.body.string(); if (!r.isSuccessful) throw AiHttpException(r.code, ConnTest.explain(r.code, s).message, AiDispatch.retryAfterMs(r.header("Retry-After"))); s } }
            catch (e: IOException) { throw AiOfflineException() }
        }
        val content = runCatching { Json.parseToJsonElement(text).jsonObject["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content }
            .getOrElse { throw IllegalStateException("模型返回的内容看不懂") }
        val r = parse(content, req)
        return if (web == null) r else r.copy(evidence = (r.evidence + "（联网参考：" + web.sources.take(3).mapNotNull { it.toHttpUrlOrNull()?.host }.distinct().joinToString("、") + "）").trim())
    }

    companion object {
        const val SYSTEM = "You explain the meaning of an English word or phrase in its sentence for Chinese learners. Reply ONLY a JSON object {\"headword\":string,\"contextMeaningZh\":string,\"evidence\":string,\"senseId\":string|null}. senseId must be one of the given candidate ids or null. Only explain this sentence's sense."
        fun query(req: AiSenseRequest): String = "\"" + (req.headword ?: req.surface) + "\" meaning in \"" + WebTools0.clip(req.sentence, 80) + "\""
        fun messages(req: AiSenseRequest, web: WebContext?): JsonArray = buildJsonArray {
            addJsonObject { put("role", "system"); put("content", SYSTEM + (web?.let { "\n\n" + WebAugment.systemBlock(it) } ?: "")) }
            addJsonObject { put("role", "user"); put("content", "sentence: " + req.sentence + "\nselection: " + req.surface + "\nheadword: " + (req.headword ?: "") + "\ncandidateSenseIds: " + req.candidateSenseIds.joinToString(",")) }
        }
        fun parse(content: String, req: AiSenseRequest): AiSenseResult {
            val raw = content.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val jsonText = raw.substring(raw.indexOf('{').coerceAtLeast(0), (raw.lastIndexOf('}') + 1).coerceAtLeast(0).takeIf { it > 0 } ?: raw.length)
            val o = runCatching { Json.parseToJsonElement(jsonText).jsonObject }.getOrNull()
                ?: return AiSenseResult(req.headword ?: req.surface, raw.take(200), "", null)
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            return AiSenseResult(s("headword") ?: req.headword ?: req.surface, s("contextMeaningZh") ?: raw.take(200), s("evidence") ?: "", s("senseId")?.takeIf { it in req.candidateSenseIds })
        }
    }
}

private typealias WebTools0 = app.yejian.english.ai.web.WebTools
