package app.yejian.english.domain.translation

import app.yejian.english.domain.ai.RawCritique
import kotlinx.serialization.Serializable

@Serializable
enum class Granularity { SENTENCE, PARAGRAPH }

@Serializable
data class DraftKey(val articleId: String, val versionNo: Int, val granularity: Granularity, val unitId: String)

/** 分粒度草稿与完成范围。 */
class DraftStore {
    val drafts = LinkedHashMap<DraftKey, String>()
    val completed = LinkedHashSet<DraftKey>()
    fun save(k: DraftKey, text: String) { drafts[k] = text }
    fun get(k: DraftKey) = drafts[k].orEmpty()
    fun markDone(k: DraftKey) { completed += k }
    fun progress(articleId: String, g: Granularity, total: Int) = completed.count { it.articleId == articleId && it.granularity == g } to total
}

enum class Verdict { CORRECT, POLISH_OPTIONAL, SUBSTANTIVE_ERROR }
enum class ErrorType { MEANING, OMISSION, ADDITION, GRAMMAR, WORD_CHOICE, STYLE, OTHER }

@Serializable
data class Issue(val id: String, val verdict: Verdict, val sourceSpan: String, val draftSpan: String, val errorType: ErrorType, val hint: String, val disputed: Boolean = false)

data class ValidatedCritique(val overall: Verdict, val issues: List<Issue>, val rejected: Int)

/** 本地提示文案映射：只展示这些文案，模型自由文本一律丢弃（防泄题）。 */
object HintCatalog {
    val hints = mapOf(
        "H_MEANING_SHIFT" to "这里的意思和原文有出入，再看看原文这部分在说什么。",
        "H_OMISSION" to "原文这部分的信息在译文里没有体现。",
        "H_ADDITION" to "译文这里多出了原文没有的信息。",
        "H_TENSE" to "注意原文的时态/时间关系。",
        "H_PHRASAL" to "这是一个固定搭配，整体意思不等于逐词相加。",
        "H_POLARITY" to "注意否定/肯定的方向。",
        "H_NUMBER" to "核对数字、比例或数量。",
        "H_WORD_CHOICE" to "用词可以更贴切。",
        "H_FLUENCY" to "意思没错，语序可以更自然（可选润色）。",
    )
}

object CritiqueValidator {
    /**
     * 应用层硬校验：sourceSpan 必须在原文中、draftSpan 必须在译文中（或为空表示漏译），
     * hintCode 必须在本地目录中；不满足的条目丢弃。 freeText 永不展示。
     */
    fun validate(raw: RawCritique, source: String, draft: String, reference: String? = null): ValidatedCritique {
        var rejected = 0
        val issues = raw.items.mapIndexedNotNull { i, it ->
            val v = runCatching { Verdict.valueOf(it.verdict) }.getOrNull()
            val et = runCatching { ErrorType.valueOf(it.errorType) }.getOrDefault(ErrorType.OTHER)
            val hint = HintCatalog.hints[it.hintCode]
            val srcOk = it.sourceSpan.isNotBlank() && source.contains(it.sourceSpan)
            val draftOk = it.draftSpan.isEmpty() || draft.contains(it.draftSpan)
            // 引文不得超出用户自己写的内容：若 draftSpan 不在草稿中，可能是模型夹带的参考译文
            if (v == null || v == Verdict.CORRECT || hint == null || !srcOk || !draftOk) { rejected++; null }
            else Issue("i$i", v, it.sourceSpan, it.draftSpan, et, hint)
        }
        val overallRaw = runCatching { Verdict.valueOf(raw.overall) }.getOrNull()
        // 模型判了「有实质误译」但条目都被拦截（引文对不上 / 疑似泄题）：仍按误译处理，给一条只引用原文的通用提示，绝不改判为通过。
        val all = if (issues.none { it.verdict == Verdict.SUBSTANTIVE_ERROR } && overallRaw == Verdict.SUBSTANTIVE_ERROR && source.isNotBlank())
            issues + Issue("i_overall", Verdict.SUBSTANTIVE_ERROR, source.trim(), "", ErrorType.MEANING, HintCatalog.hints.getValue("H_MEANING_SHIFT"))
        else issues
        val overall = when {
            all.any { it.verdict == Verdict.SUBSTANTIVE_ERROR } -> Verdict.SUBSTANTIVE_ERROR
            all.isNotEmpty() -> Verdict.POLISH_OPTIONAL
            else -> Verdict.CORRECT
        }
        return ValidatedCritique(overall, all, rejected)
    }
}

data class RoundComparison(val firstDraft: String, val revised: String, val fixed: List<Issue>, val remaining: List<Issue>, val reference: String, val countedErrors: Int)

/** 两轮翻译会话：第一轮仅提示不给答案；第二轮后才展示参考译文。 */
class TranslationSession(val source: String) {
    var firstDraft: String? = null; private set
    var first: ValidatedCritique? = null; private set
    var second: ValidatedCritique? = null; private set
    var revealedReference: String? = null; private set
    private val disputed = HashSet<String>()

    fun submitFirst(draft: String, critique: ValidatedCritique) { firstDraft = draft; first = critique }
    fun submitRevision(revised: String, critique: ValidatedCritique, reference: String): RoundComparison {
        val f = first ?: error("需要先提交初译")
        second = critique; revealedReference = reference
        val remainingKeys = critique.issues.map { it.sourceSpan }.toSet()
        val fixed = f.issues.filter { it.sourceSpan !in remainingKeys }
        return RoundComparison(firstDraft!!, revised, fixed, critique.issues, reference, countedErrors(critique))
    }
    /** 质疑批改：该条不计错。 */
    fun dispute(issueId: String) { disputed += issueId }
    fun countedErrors(c: ValidatedCritique) = c.issues.count { it.verdict == Verdict.SUBSTANTIVE_ERROR && it.id !in disputed }
    /** 首轮任何时刻都不得暴露参考译文。 */
    fun visibleReference(): String? = if (second != null) revealedReference else null
}
