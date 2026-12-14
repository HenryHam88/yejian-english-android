package app.yejian.english.ai

import app.yejian.english.ai.config.ConnTest
import app.yejian.english.ai.fake.FakeMode
import app.yejian.english.ai.fake.FakeSenseAi
import app.yejian.english.ai.web.WebAugment
import app.yejian.english.ai.web.WebContext
import app.yejian.english.domain.ai.AiNotConfiguredException
import app.yejian.english.domain.ai.AiSenseRequest
import app.yejian.english.domain.ai.AiSenseResult
import app.yejian.english.domain.ai.SenseAi
import app.yejian.english.domain.prompts.PromptTask
import app.yejian.english.domain.prompts.TemplateEngine
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/** 提示词中心接线：按任务+变量渲染用户模板为 system 提示词；返回 null 时用内置默认。 */
typealias PromptProvider = (PromptTask, Map<String, String>) -> String?

/**
 * 点词补义（本句语境义）：
 * - 配置了「通用文本」模型（且有密钥，见 AppState.textTarget）时走真实 chat/completions；
 * - 仅「开发与测试」模拟模式（FakeMode != NORMAL）才用本地测试替身，结果带 isFake 标记；
 * - 未配置且非模拟模式抛 [AiNotConfiguredException]，禁止替身冒充（S1/S2 同口径）。
 * 联网资料与原句只进 user 角色定界数据块（中25）；联网失败不冒充联网版：
 * 结果 webUsed=false 且 lastWebError 有原因，AppState 据此不把失败结果按联网版持久缓存（中10）。
 */
class ConfiguredSenseAi(
    val fake: FakeSenseAi,
    private val target: () -> Target?,
    private val webContext: suspend (String) -> WebAugment.GatherOutcome,
    private val client: OkHttpClient = ConnTest.defaultClient,
    private val promptProvider: PromptProvider? = null,
    private val promptVersionProvider: () -> String = { "sense-v3" },
) : SenseAi {
    data class Target(val baseUrl: String, val key: String, val model: String, val kind: String, val level: String?, val web: Boolean)

    var mode: FakeMode get() = fake.mode; set(v) { fake.mode = v }
    val isFakeMode: Boolean get() = fake.mode != FakeMode.NORMAL
    /** 最近一次请求实际用到的联网资料（界面显示「联网参考」）；失败/未用时为 null。 */
    @Volatile var lastWeb: WebContext? = null; private set
    /** 最近一次联网增强失败原因（请求了联网但没拿到资料时非空）；成功或未请求联网时为 null。 */
    @Volatile var lastWebError: String? = null; private set
    /** 最近一次结果是否真的用了联网资料。 */
    @Volatile var lastWebUsed: Boolean = false; private set

    private fun live(): Target? = if (!isFakeMode) target() else null
    /** 真实模型可用（模拟模式不算已配置，中13）。 */
    val isLive: Boolean get() = live() != null
    override val serviceId: String get() = live()?.let { t -> t.baseUrl.trim().toHttpUrlOrNull()?.host ?: t.baseUrl } ?: fake.serviceId
    override val modelId: String get() = live()?.model ?: fake.modelId
    override val promptVersion: String get() = promptVersionProvider() + if (live()?.web == true) "+web" else ""

    override suspend fun contextSense(req: AiSenseRequest): AiSenseResult {
        if (isFakeMode) return fake.contextSense(req).copy(isFake = true)
        val t = live() ?: throw AiNotConfiguredException()
        var web: WebContext? = null
        lastWeb = null; lastWebError = null; lastWebUsed = false
        if (t.web) {
            val outcome = try { webContext(query(req)) } catch (e: CancellationException) { throw e }
            web = outcome.context
            lastWeb = web
            lastWebUsed = web != null
            lastWebError = if (web == null) outcome.error ?: "联网搜索没有返回可用资料" else null
        }
        val system = (promptProvider?.invoke(PromptTask.CONTEXT_SENSE, mapOf(
            "target" to (req.headword ?: req.surface), "sentence" to req.sentence, "level" to "CET-6", "language" to "中文",
        )) ?: (SYSTEM + "\n" + TemplateEngine.DATA_CONSTRAINT)) + "\n" + PROTOCOL
        val user = buildString {
            append(TemplateEngine.dataBlock("sentence", req.sentence)).append('\n')
            append("selection: ").append(req.surface).append('\n')
            append("headword: ").append(req.headword ?: "").append('\n')
            append("candidateSenseIds: ").append(req.candidateSenseIds.joinToString(","))
            if (web != null) append("\n\n").append(TemplateEngine.dataBlock("web", WebAugment.dataText(web)))
        }
        val content = ChatClient({ t }, client).chat(system, user, json = true)
        val r = parse(content, req)
        return r.copy(
            evidence = if (web == null) r.evidence else (r.evidence + "（联网参考：" +
                web.sources.take(3).mapNotNull { it.toHttpUrlOrNull()?.host }.distinct().joinToString("、") + "）").trim(),
            webUsed = web != null,
            isFake = false,
        )
    }

    companion object {
        const val SYSTEM = "You explain the meaning of an English word or phrase in its sentence for Chinese learners. Only explain this sentence's sense."
        const val PROTOCOL = "Reply ONLY a JSON object {\"headword\":string,\"contextMeaningZh\":string,\"evidence\":string,\"senseId\":string|null}. senseId must be one of the given candidate ids or null."
        fun query(req: AiSenseRequest): String = "\"" + (req.headword ?: req.surface) + "\" meaning in \"" + app.yejian.english.ai.web.WebTools.clip(req.sentence, 80) + "\""
        fun parse(content: String, req: AiSenseRequest): AiSenseResult {
            val o = ChatClient.jsonObjectOf(content)
                ?: return AiSenseResult(req.headword ?: req.surface, content.trim().take(200), "", null)
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            return AiSenseResult(s("headword") ?: req.headword ?: req.surface, s("contextMeaningZh") ?: content.trim().take(200), s("evidence") ?: "", s("senseId")?.takeIf { it in req.candidateSenseIds })
        }
    }
}
