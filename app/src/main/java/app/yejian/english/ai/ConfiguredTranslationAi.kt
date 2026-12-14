package app.yejian.english.ai

import app.yejian.english.ai.config.ConnTest
import app.yejian.english.ai.fake.FakeMode
import app.yejian.english.ai.fake.FakeTranslationAi
import app.yejian.english.domain.ai.AiNotConfiguredException
import app.yejian.english.domain.ai.RawCritique
import app.yejian.english.domain.ai.RawCritiqueItem
import app.yejian.english.domain.ai.TranslationAi
import app.yejian.english.domain.prompts.PromptTask
import app.yejian.english.domain.prompts.TemplateEngine
import app.yejian.english.domain.translation.HintCatalog
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient

/**
 * 翻译批改（S1）：照 ConfiguredSenseAi 模式接「通用文本」真实模型。
 * - critique / reference 都是真请求，JSON 严格解析，解析失败抛错，绝不假判 CORRECT；
 * - 未配置（无模型/无密钥）且非模拟模式抛 [AiNotConfiguredException] 供 UI 提示；
 * - 仅模拟模式（FakeMode != NORMAL）才用 FakeTranslationAi，[isFake] 供 UI 明示。
 * 原文/译文只进 user 定界数据块（中25）；system 取提示词中心用户模板（中1）+ 协议段。
 */
class ConfiguredTranslationAi(
    private val fake: FakeTranslationAi,
    private val modeProvider: () -> FakeMode,
    private val modeSetter: (FakeMode) -> Unit,
    private val target: () -> ConfiguredSenseAi.Target?,
    private val client: OkHttpClient = ConnTest.defaultClient,
    private val promptProvider: PromptProvider? = null,
) : TranslationAi {
    /** 与点词共用同一模拟模式开关（设置页「开发与测试」）。 */
    var mode: FakeMode get() = modeProvider(); set(v) { modeSetter(v); fake.mode = v }
    val isFake: Boolean get() = modeProvider() != FakeMode.NORMAL
    val isLive: Boolean get() = !isFake && target() != null
    override val serviceId: String get() = if (isFake) fake.serviceId else target()?.baseUrl ?: "not-configured"

    private fun chat(): ChatClient {
        if (isFake) error("模拟模式不应走真实请求")
        return ChatClient(target, client, "还没有配置 AI 模型，无法批改翻译：请到「设置 → AI 模型」添加服务商、填密钥并选择通用文本模型")
    }

    override suspend fun critique(source: String, draft: String, round: Int): RawCritique {
        if (isFake) { fake.mode = modeProvider(); return fake.critique(source, draft, round) }
        val system = (promptProvider?.invoke(PromptTask.FIRST_DRAFT_HINT, mapOf(
            "source" to source, "draft" to draft, "level" to "CET-6",
        )) ?: (SYSTEM + "\n" + TemplateEngine.DATA_CONSTRAINT)) + "\n" + PROTOCOL
        val user = TemplateEngine.dataBlock("source", source) + "\n\n" + TemplateEngine.dataBlock("draft", draft) +
            "\n\nround: " + round + "\nJudge the draft against the source. Round 1: hints only, never reveal a correct translation."
        val content = chat().chat(system, user, json = true)
        return parseCritique(content)
    }

    override suspend fun reference(source: String): String {
        if (isFake) { fake.mode = modeProvider(); return fake.reference(source) }
        val system = (promptProvider?.invoke(PromptTask.REVISION_EXPLAIN, mapOf(
            "source" to source, "draft" to "", "revised" to "", "level" to "CET-6",
        )) ?: (REFERENCE_SYSTEM + "\n" + TemplateEngine.DATA_CONSTRAINT)) +
            "\nOutput ONLY a natural, faithful Simplified Chinese reference translation of the source in the <data name=\"source\"> block. No notes, no English."
        val user = TemplateEngine.dataBlock("source", source)
        val text = chat().chat(system, user).trim()
        if (text.isBlank()) throw IllegalStateException("模型没有返回参考译文")
        if (text == source.trim()) throw IllegalStateException("模型把原文原样返回了，没有给出参考译文")
        return text
    }

    companion object {
        const val SYSTEM = "You are an English-to-Chinese translation tutor. Compare the learner's draft with the source and point out substantive meaning errors, omissions, additions and polarity/number mistakes. Equivalent correct translations must pass."
        const val REFERENCE_SYSTEM = "You translate English into natural, faithful Simplified Chinese for a Chinese English learner."
        val PROTOCOL: String get() = "Reply ONLY a JSON object {\"overall\":\"CORRECT\"|\"POLISH_OPTIONAL\"|\"SUBSTANTIVE_ERROR\",\"items\":[{\"verdict\":\"POLISH_OPTIONAL\"|\"SUBSTANTIVE_ERROR\",\"sourceSpan\":string,\"draftSpan\":string,\"errorType\":\"MEANING\"|\"OMISSION\"|\"ADDITION\"|\"GRAMMAR\"|\"WORD_CHOICE\"|\"STYLE\"|\"OTHER\",\"hintCode\":string}]}. " +
            "sourceSpan must be copied exactly from the source; draftSpan must be copied exactly from the draft (empty string for omissions). " +
            "hintCode must be one of: " + HintCatalog.hints.keys.joinToString(", ") + ". " +
            "If the draft conveys the source meaning correctly, overall must be CORRECT and items empty. Never include a correct/reference translation anywhere."

        /** 严格解析：结构不对就抛错，不降级成假 CORRECT。 */
        fun parseCritique(content: String): RawCritique {
            val o = ChatClient.jsonObjectOf(content) ?: throw IllegalStateException("模型批改返回看不懂（不是 JSON），请重试")
            val overall = (o["overall"] as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase()
                ?: throw IllegalStateException("模型批改返回缺少 overall 判定，请重试")
            if (overall !in setOf("CORRECT", "POLISH_OPTIONAL", "SUBSTANTIVE_ERROR"))
                throw IllegalStateException("模型批改判定无效（$overall），请重试")
            val arr = o["items"] as? JsonArray ?: throw IllegalStateException("模型批改返回缺少 items 列表，请重试")
            val items = arr.map { el ->
                val it = el as? JsonObject ?: throw IllegalStateException("模型批改条目格式不对，请重试")
                fun s(k: String) = (it[k] as? JsonPrimitive)?.contentOrNull
                RawCritiqueItem(
                    verdict = s("verdict")?.trim()?.uppercase() ?: throw IllegalStateException("模型批改条目缺少 verdict，请重试"),
                    sourceSpan = s("sourceSpan") ?: "",
                    draftSpan = s("draftSpan") ?: "",
                    errorType = s("errorType")?.trim()?.uppercase() ?: "OTHER",
                    hintCode = s("hintCode")?.trim() ?: "",
                    freeText = null, // 模型自由文本永不透传展示（防泄题）
                )
            }
            return RawCritique(overall, items)
        }
    }
}
