package app.yejian.english.ai

import app.yejian.english.ai.config.ConnTest
import app.yejian.english.ai.fake.FakeMode
import app.yejian.english.ai.fake.FakePracticeAi
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.cards.StoredCard
import app.yejian.english.domain.practice.Difficulty
import app.yejian.english.domain.practice.ErrorRetryQuestion
import app.yejian.english.domain.practice.ParaphraseQuestion
import app.yejian.english.domain.practice.PracticeValidator
import app.yejian.english.domain.practice.ReadingQuestion
import app.yejian.english.domain.practice.ReadingType
import app.yejian.english.domain.practice.Validation
import app.yejian.english.domain.prompts.PromptTask
import app.yejian.english.domain.prompts.TemplateEngine
import app.yejian.english.domain.translation.Issue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.OkHttpClient
import java.util.UUID

/**
 * 练习三类出题（S2）：reading / paraphrase / errorRetry 全部接「通用文本」真实模型，
 * 生成后过 [PracticeValidator] 内容校验（答案在选项内、题干非模板句、与文章相关、证据在范围内），
 * 不合格抛错说明原因，不拿替身题凑数。未配置且非模拟模式抛 AiNotConfiguredException；
 * 仅模拟模式才用 FakePracticeAi，[isFake] 供 UI 明示。
 * 文章/原句只进 user 定界数据块（中25）；system 取提示词中心用户模板（中1）+ 协议段。
 */
class ConfiguredPracticeAi(
    private val fake: FakePracticeAi,
    private val modeProvider: () -> FakeMode,
    private val target: () -> ConfiguredSenseAi.Target?,
    private val client: OkHttpClient = ConnTest.defaultClient,
    private val promptProvider: PromptProvider? = null,
) {
    val isFake: Boolean get() = modeProvider() != FakeMode.NORMAL
    val isLive: Boolean get() = !isFake && target() != null

    private fun chat() = ChatClient(target, client, "还没有配置 AI 模型，无法出题：请到「设置 → AI 模型」添加服务商、填密钥并选择通用文本模型")

    private fun system(task: PromptTask, values: Map<String, String>, fallback: String, protocol: String): String =
        (promptProvider?.invoke(task, values) ?: (fallback + "\n" + TemplateEngine.DATA_CONSTRAINT)) + "\n" + protocol

    /** 整篇/选段阅读题：真请求 + 逐题校验，只返回合格题；一题都不合格则抛错。 */
    suspend fun reading(article: Article, covered: Set<String>, count: Int = 3, difficulty: Difficulty = Difficulty.MEDIUM): List<ReadingQuestion> {
        if (isFake) return fake.reading(article, covered).take(count.coerceAtLeast(1))
        val v = article.current
        val coveredParas = v.paragraphs.filter { it.id in covered }
        require(coveredParas.isNotEmpty()) { "练习范围为空" }
        val segText = coveredParas.flatMap { p -> p.segments.map { "[${it.id}] ${it.text}" } }.joinToString("\n")
        val full = covered.containsAll(v.paragraphs.map { it.id })
        val sys = system(PromptTask.PRACTICE_READING, mapOf("article" to segText, "level" to "CET-6", "count" to count.toString()),
            "You write English reading-comprehension questions for Chinese learners, strictly based on the passage.",
            "Reply ONLY a JSON array of $count objects {\"type\":\"MAIN\"|\"DETAIL\"|\"INFERENCE\",\"stem\":string,\"options\":[string,string,string],\"answer\":0|1|2," +
                "\"distractorReasons\":{\"0\":string,\"1\":string,\"2\":string},\"evidenceSegmentIds\":[string],\"explanation\":string}. " +
                "Each question must be answerable only from the passage in the <data name=\"article\"> block; evidenceSegmentIds must use the [id] labels shown there. " +
                "Exactly one option is correct; distractorReasons explains in Chinese why each wrong option is wrong. Difficulty: ${difficulty.name}." +
                if (full) " Include one MAIN idea question." else " Do NOT include MAIN idea questions (partial passage).")
        val content = chat().chat(sys, TemplateEngine.dataBlock("article", segText), json = true)
        val arr = ChatClient.jsonArrayOf(content) ?: throw IllegalStateException("模型出题返回看不懂（不是 JSON 数组），请重试")
        val parsed = arr.mapNotNull { el -> parseReading(el as? JsonObject ?: return@mapNotNull null) }
        val valid = parsed.filter { PracticeValidator.reading(it, article, covered) is Validation.Ok }
        if (valid.isEmpty()) {
            val why = parsed.firstOrNull()?.let { (PracticeValidator.reading(it, article, covered) as? Validation.Rejected)?.reason }
            throw IllegalStateException("模型出的阅读题未通过内容校验" + (why?.let { "（$it）" } ?: "") + "，请重试")
        }
        return valid.take(count.coerceAtLeast(1))
    }

    /** 换句考同义：新句必须含目标词同一义项，过校验才返回。 */
    suspend fun paraphrase(card: StoredCard): ParaphraseQuestion {
        if (isFake) return fake.paraphrase(card) ?: throw IllegalStateException("模拟替身没有这张卡的题（义项不在替身题库）")
        val senseId = card.point.senseId ?: throw IllegalStateException("这张卡没有绑定义项，无法换句考同义")
        val sys = system(PromptTask.PRACTICE_PARAPHRASE, mapOf(
            "target" to card.point.headword, "sense" to card.senseZh, "level" to "CET-6", "count" to "1"),
            "You write one new English example sentence using a target word/phrase in a specified sense.",
            "Reply ONLY a JSON object {\"sentence\":string,\"acceptableMeanings\":[string]}. The sentence must naturally use \"${card.point.headword}\" " +
                "in exactly this sense: ${card.senseZh}. It must be a fresh sentence (not a template like \"This is an example using...\"). " +
                "acceptableMeanings lists short Chinese phrases a learner might answer with for that sense in your sentence.")
        val user = "target: ${card.point.headword} (${card.point.pos})\nsenseZh: ${card.senseZh}\nsenseId: $senseId"
        val content = chat().chat(sys, user, json = true)
        val o = ChatClient.jsonObjectOf(content) ?: throw IllegalStateException("模型出题返回看不懂（不是 JSON），请重试")
        val sentence = (o["sentence"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val meanings = (o["acceptableMeanings"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            ?.takeIf { it.isNotEmpty() } ?: listOf(card.senseZh)
        val q = ParaphraseQuestion("pq:" + card.id + ":" + UUID.randomUUID().toString().take(8), card.point, sentence, senseId,
            acceptableMeanings = meanings, originCardId = card.id)
        when (val r = PracticeValidator.paraphrase(q, senseId, surfaceForms(card.point.headword), emptySet())) {
            is Validation.Rejected -> throw IllegalStateException("模型出的换句题未通过校验（${r.reason}），请重试")
            Validation.Ok -> return q
        }
    }

    /** 错因再练：针对同一错因出新句 + 判分要点，过校验才返回。 */
    suspend fun errorRetry(issue: Issue, source: String, oldDraft: String): ErrorRetryQuestion {
        if (isFake) return fake.errorRetry(issue, source, oldDraft)
        val sys = system(PromptTask.PRACTICE_ERROR, mapOf(
            "errorType" to issue.errorType.name, "source" to source, "draft" to oldDraft, "level" to "CET-6"),
            "You write one new English sentence that tests the same translation error type a learner just made.",
            "Reply ONLY a JSON object {\"sentence\":string,\"keyChecks\":[string]}. The new sentence must be different from the original, " +
                "and must contain the same trap (error type ${issue.errorType.name}: ${issue.hint}). " +
                "keyChecks lists short Chinese phrases/numbers that a correct translation of your sentence must contain.")
        val user = TemplateEngine.dataBlock("source", source) + "\n\n" + TemplateEngine.dataBlock("draft", oldDraft) +
            "\n\nerrorSpan: ${issue.sourceSpan}\nhint: ${issue.hint}"
        val content = chat().chat(sys, user, json = true)
        val o = ChatClient.jsonObjectOf(content) ?: throw IllegalStateException("模型出题返回看不懂（不是 JSON），请重试")
        val sentence = (o["sentence"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val checks = (o["keyChecks"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }.orEmpty()
        val q = ErrorRetryQuestion("eq:" + issue.id + ":" + UUID.randomUUID().toString().take(8), issue.errorType, issue.hint, sentence, source, oldDraft, checks)
        when (val r = PracticeValidator.errorRetry(q, emptySet())) {
            is Validation.Rejected -> throw IllegalStateException("模型出的再练题未通过校验（${r.reason}），请重试")
            Validation.Ok -> return q
        }
    }

    companion object {
        fun parseReading(o: JsonObject): ReadingQuestion? {
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            val type = runCatching { ReadingType.valueOf(s("type")?.trim()?.uppercase() ?: "") }.getOrNull() ?: return null
            val stem = s("stem")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val options = (o["options"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull?.trim().orEmpty() } ?: return null
            val answer = (o["answer"] as? JsonPrimitive)?.intOrNull ?: return null
            val reasons = (o["distractorReasons"] as? JsonObject)?.entries?.mapNotNull { (k, v) ->
                k.toIntOrNull()?.let { idx -> (v as? JsonPrimitive)?.contentOrNull?.let { idx to it } }
            }?.toMap() ?: emptyMap()
            val evidence = (o["evidenceSegmentIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }.orEmpty()
            return ReadingQuestion("rq:" + UUID.randomUUID().toString().take(8), type, stem, options, answer, reasons, evidence, s("explanation")?.trim().orEmpty())
        }

        /** 目标词的常见表面形式（供校验新句确实含目标词）：原形 + 规则变形 + 短语首词变形。 */
        fun surfaceForms(headword: String): List<String> {
            val hw = headword.trim().lowercase()
            val forms = linkedSetOf(hw)
            val parts = hw.split(" ")
            val first = parts.first()
            val rest = if (parts.size > 1) " " + parts.drop(1).joinToString(" ") else ""
            val irregular = mapOf("break" to listOf("broke", "broken"), "take" to listOf("took", "taken"), "make" to listOf("made"),
                "give" to listOf("gave", "given"), "come" to listOf("came"), "go" to listOf("went", "gone"), "see" to listOf("saw", "seen"),
                "bring" to listOf("brought"), "think" to listOf("thought"), "buy" to listOf("bought"), "catch" to listOf("caught"),
                "teach" to listOf("taught"), "leave" to listOf("left"), "feel" to listOf("felt"), "keep" to listOf("kept"),
                "meet" to listOf("met"), "pay" to listOf("paid"), "say" to listOf("said"), "sell" to listOf("sold"),
                "tell" to listOf("told"), "find" to listOf("found"), "hold" to listOf("held"), "stand" to listOf("stood"),
                "understand" to listOf("understood"), "write" to listOf("wrote", "written"), "speak" to listOf("spoke", "spoken"),
                "choose" to listOf("chose", "chosen"), "drive" to listOf("drove", "driven"), "fall" to listOf("fell", "fallen"),
                "grow" to listOf("grew", "grown"), "know" to listOf("knew", "known"), "rise" to listOf("rose", "risen"),
                "run" to listOf("ran"), "set" to listOf("set"), "put" to listOf("put"), "cut" to listOf("cut"))
            var firstForms: List<String> = mutableListOf(first, first + "s", first + "es", first + "d", first + "ed", first + "ing",
                first.removeSuffix("e") + "ing", first.removeSuffix("e") + "ed") + (irregular[first] ?: emptyList())
            if (first.endsWith("y")) firstForms += first.dropLast(1) + "ied"
            firstForms.forEach { forms += it + rest }
            return forms.toList()
        }
    }
}
