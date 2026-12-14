package app.yejian.english.domain.practice

import app.yejian.english.domain.article.Article
import app.yejian.english.domain.cards.TestPoint
import app.yejian.english.domain.suggestion.PracticeSuggestion
import app.yejian.english.domain.suggestion.SuggestionGate
import app.yejian.english.domain.translation.ErrorType
import kotlinx.serialization.Serializable

enum class PracticeKind(val zh: String) { PARAPHRASE("换句考同义"), ERROR_RETRY("翻译错因再练"), READING("整篇阅读") }
enum class Difficulty { EASY, MEDIUM, HARD }
data class PracticeRequest(val kind: PracticeKind, val scopeIds: List<String>, val count: Int, val difficulty: Difficulty, val startedByUser: Boolean)

/** 换句题：AI 新句，必须同一义项、标注“AI 例句”、不伪造原文出处。 */
@Serializable
data class ParaphraseQuestion(val id: String, val point: TestPoint, val sentence: String, val claimedSenseId: String?, val isAiExample: Boolean = true,
                              val claimedSourceArticleId: String? = null, val acceptableMeanings: List<String>, val originCardId: String)

/** 错因再练题：新句检验同类错因，可回看旧译文。 */
@Serializable
data class ErrorRetryQuestion(val id: String, val errorType: ErrorType, val hintCode: String, val sentence: String, val originalSource: String, val oldDraft: String, val keyChecks: List<String>)

enum class ReadingType(val zh: String) { MAIN("主旨"), DETAIL("细节"), INFERENCE("推断") }
@Serializable
data class ReadingQuestion(val id: String, val type: ReadingType, val stem: String, val options: List<String>, val answer: Int,
                           val distractorReasons: Map<Int, String>, val evidenceSegmentIds: List<String>, val explanation: String)

sealed interface Validation { data object Ok : Validation; data class Rejected(val reason: String) : Validation }

object PracticeValidator {
    /** 模板句 / 占位句：替身或模型偷懒生成的句子不得当真题。 */
    private val templateRe = Regex("(?i)^\\s*(this is an? (ai )?example|example sentence|here is an? example|the word .{0,40} means)\\b")
    fun isTemplateSentence(s: String): Boolean = templateRe.containsMatchIn(s) || s.contains("AI example using", ignoreCase = true)
    private fun wordCount(s: String) = s.trim().split(Regex("\\s+")).count { it.isNotBlank() }

    fun paraphrase(q: ParaphraseQuestion, targetSenseId: String, surfaceForms: List<String>, previousSentences: Set<String>): Validation = when {
        q.claimedSenseId != targetSenseId -> Validation.Rejected("义项不同（${q.claimedSenseId}），不是目标义项")
        !q.isAiExample || q.claimedSourceArticleId != null -> Validation.Rejected("AI 新句不得冒充原文出处")
        surfaceForms.none { q.sentence.contains(it, ignoreCase = true) } -> Validation.Rejected("新句不含目标词")
        isTemplateSentence(q.sentence) -> Validation.Rejected("模板句不是真题")
        wordCount(q.sentence) < 5 -> Validation.Rejected("新句太短，缺少语境")
        q.acceptableMeanings.isEmpty() || q.acceptableMeanings.all { it.isBlank() } -> Validation.Rejected("缺少可接受义项，无法判分")
        q.sentence in previousSentences -> Validation.Rejected("与上次材料相同，需要换材料")
        else -> Validation.Ok
    }
    fun errorRetry(q: ErrorRetryQuestion, previous: Set<String>): Validation = when {
        q.sentence.trim() == q.originalSource.trim() -> Validation.Rejected("不能用原题，需要新句")
        q.sentence in previous -> Validation.Rejected("与上次材料相同")
        isTemplateSentence(q.sentence) -> Validation.Rejected("模板句不是真题")
        wordCount(q.sentence) < 4 -> Validation.Rejected("新句太短，缺少语境")
        q.keyChecks.isEmpty() || q.keyChecks.all { it.isBlank() } -> Validation.Rejected("缺少判分要点")
        else -> Validation.Ok
    }
    /** 阅读题：单一最佳答案、干扰项有排除理由、证据句存在且在覆盖段落内；主旨题必须覆盖全文。 */
    fun reading(q: ReadingQuestion, article: Article, coveredParagraphIds: Set<String>): Validation {
        val v = article.current
        val segToPara = v.paragraphs.flatMap { p -> p.segments.map { it.id to p.id } }.toMap()
        val articleWords = v.fullText.lowercase().split(Regex("[^a-z']+")).filter { it.length >= 4 }.toSet()
        val stemWords = (q.stem + " " + q.options.joinToString(" ")).lowercase().split(Regex("[^a-z']+")).filter { it.length >= 4 }.toSet()
        return when {
            q.stem.isBlank() || isTemplateSentence(q.stem) -> Validation.Rejected("题干为空或为模板句")
            q.options.size < 2 || q.answer !in q.options.indices -> Validation.Rejected("选项无效（答案不在选项内）")
            q.options.any { it.isBlank() } -> Validation.Rejected("选项为空")
            q.explanation.isBlank() -> Validation.Rejected("缺少解析")
            // 内容相关性：题干+选项须与文章有实质词汇交集（主旨题放宽为至少 1 个，细节/推断至少 2 个）
            stemWords.intersect(articleWords).size < if (q.type == ReadingType.MAIN) 1 else 2 -> Validation.Rejected("题目与文章内容无关")
            q.options.distinct().size != q.options.size -> Validation.Rejected("选项重复，可能多解")
            q.options.indices.filter { it != q.answer }.any { q.distractorReasons[it].isNullOrBlank() } -> Validation.Rejected("干扰项缺少排除理由")
            q.evidenceSegmentIds.isEmpty() || q.evidenceSegmentIds.any { it !in segToPara } -> Validation.Rejected("证据无效")
            q.evidenceSegmentIds.any { segToPara[it] !in coveredParagraphIds } -> Validation.Rejected("证据超出练习范围")
            q.type == ReadingType.MAIN && coveredParagraphIds != v.paragraphs.map { it.id }.toSet() -> Validation.Rejected("主旨题须检查全文")
            else -> Validation.Ok
        }
    }
    fun coverageLabel(article: Article, covered: Set<String>) = if (covered.containsAll(article.current.paragraphs.map { it.id })) "全文练习" else "选段练习（${covered.size}/${article.current.paragraphs.size} 段）"
}

/** 开放题按意思判：可接受的义项关键词任一命中即对。 */
object MeaningJudge {
    fun judge(answer: String, acceptable: List<String>): Boolean { val a = answer.replace(Regex("\\s"), ""); return acceptable.any { k -> k.split("|").any { a.contains(it) } } }
}

enum class AttemptKind { ORIGINAL_RECALL, NEW_SENTENCE, ERROR_RETEST, READING }
@Serializable
data class PracticeAttempt(val id: String, val questionId: String, val kind: AttemptKind, val correct: Boolean, val helped: Boolean, val firstAttempt: Boolean,
                           val voided: Boolean = false, val readingType: ReadingType? = null, val fullCoverage: Boolean? = null, val epochMillis: Long = 0, val articleId: String? = null,
                           /** 示例文 / 测试替身作答打标：统计层应排除（默认 false 兼容旧 JSON）。 */
                           val isDemo: Boolean = false)

/** 练习会话：仅用户启动；作答前不展示解析；报错换题不记失败；做错只生成建议（确认后才入队/制卡）。 */
class PracticeSession<Q : Any>(val request: PracticeRequest, private val gate: SuggestionGate, val isDemo: Boolean = false, private val idOf: (Q) -> String) {
    init { require(request.startedByUser) { "练习必须由用户点“练一下”启动" } }
    val questions = mutableListOf<Q>()
    private val answered = HashSet<String>()
    val attempts = mutableListOf<PracticeAttempt>()
    fun add(q: Q) { questions += q }
    fun explanationVisible(qid: String) = qid in answered
    fun answer(qid: String, kind: AttemptKind, correct: Boolean, helped: Boolean = false, readingType: ReadingType? = null, full: Boolean? = null, now: Long = 0): PracticeAttempt {
        val first = attempts.none { it.questionId == qid }
        val a = PracticeAttempt("att:$qid:${attempts.size}", qid, kind, correct, helped, first, readingType = readingType, fullCoverage = full, epochMillis = now, isDemo = isDemo)
        attempts += a; answered += qid
        if (!correct) gate.offer(PracticeSuggestion("retry:$qid", "本题答错：建议再练同类题", 3, 2, 0))
        return a
    }
    fun reportProblem(qid: String, reason: String): PracticeAttempt? {
        val i = attempts.indexOfLast { it.questionId == qid }
        questions.removeAll { idOf(it) == qid }
        return if (i >= 0) attempts[i].copy(voided = true).also { attempts[i] = it } else null
    }
}
