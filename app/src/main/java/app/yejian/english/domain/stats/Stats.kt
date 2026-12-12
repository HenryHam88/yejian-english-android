package app.yejian.english.domain.stats

import java.time.LocalDate

enum class StatKind { CARD_REVIEW, NEW_SENTENCE, FIRST_DRAFT, REVISION, ERROR_RETEST, READING }

/** 统计事件（本机）：按本地学习日归档。 */
data class StatEvent(
    val eventId: String, val kind: StatKind, val itemId: String, val day: LocalDate,
    val firstAttempt: Boolean = false, val helped: Boolean = false, val selfRating: Int? = null, val correct: Boolean? = null,
    val relearn: Boolean = false, val due: Boolean = false, val granularity: String? = null, val polishOnly: Boolean = false,
    val readingType: String? = null, val fullCoverage: Boolean? = null, val sawHintOnThisItem: Boolean = false,
    val isDemo: Boolean = false, val isTest: Boolean = false, val undone: Boolean = false, val judgeFailed: Boolean = false, val disputedPending: Boolean = false, val voided: Boolean = false,
    val evidenceRef: String = itemId,
    val articleId: String? = null,
)

data class Metric(val name: String, val numerator: Int, val denominator: Int, val evidence: List<String>, val note: String = "") {
    val display: String get() = when {
        denominator == 0 -> "暂无记录"
        else -> "${numerator}/${denominator}（${Math.round(numerator * 100.0 / denominator)}%）" + if (denominator < 5) " · 样本不足，不做趋势判断" else ""
    }
    /** 图表的文字等价信息。 */
    val accessibleText get() = "$name：$display" + if (note.isNotEmpty()) "，$note" else ""
}

data class DueSummary(val dueCards: Int, val completedCards: Int, val relearnCount: Int, val evidence: List<String>)

/** §10.4 口径：全部本机计算；跨日 = 分子之和 ÷ 分母之和；全局按事件去重；排除示例/测试/撤销/判定失败/争议未决/作废。 */
class StatsEngine(events: List<StatEvent>) {
    private val clean = events.distinctBy { it.eventId }.filter { !(it.isDemo || it.isTest || it.undone || it.judgeFailed || it.disputedPending || it.voided) }
    private fun range(from: LocalDate, to: LocalDate) = clean.filter { !it.day.isBefore(from) && !it.day.isAfter(to) }

    fun due(from: LocalDate, to: LocalDate): DueSummary { val e = range(from, to).filter { it.kind == StatKind.CARD_REVIEW }
        return DueSummary(e.filter { it.due }.map { it.itemId }.distinct().size, e.filter { !it.relearn }.map { it.itemId }.distinct().size, e.count { it.relearn }, e.map { it.evidenceRef }.distinct()) }

    /** 首次独立回忆：首次有效正式尝试中无帮助且自评 2–4 ÷ 有效首试数（标明自评）。 */
    fun firstRecall(from: LocalDate, to: LocalDate): Metric { val firsts = range(from, to).filter { it.kind == StatKind.CARD_REVIEW && it.firstAttempt }.distinctBy { it.itemId }
        val num = firsts.filter { !it.helped && (it.selfRating ?: 0) in 2..4 }
        return Metric("首次独立回忆", num.size, firsts.size, firsts.map { it.evidenceRef }, "基于自评") }

    fun newSentence(from: LocalDate, to: LocalDate) = firstCorrect("换句理解", StatKind.NEW_SENTENCE, from, to)
    /** 错因独立复测：同类错因新题首答；看过提示的原题改对不计。 */
    fun errorRetest(from: LocalDate, to: LocalDate): Metric { val f = range(from, to).filter { it.kind == StatKind.ERROR_RETEST && it.firstAttempt && !it.sawHintOnThisItem }.distinctBy { it.itemId }
        return Metric("错因独立复测", f.count { it.correct == true && !it.helped }, f.size, f.map { it.evidenceRef }) }
    private fun firstCorrect(name: String, k: StatKind, from: LocalDate, to: LocalDate): Metric { val f = range(from, to).filter { it.kind == k && it.firstAttempt }.distinctBy { it.itemId }
        return Metric(name, f.count { it.correct == true && !it.helped }, f.size, f.map { it.evidenceRef }) }

    /** 初译准确（分句/分段分别）：润色不算错。 */
    fun firstDraft(from: LocalDate, to: LocalDate, granularity: String): Metric { val f = range(from, to).filter { it.kind == StatKind.FIRST_DRAFT && it.granularity == granularity }.distinctBy { it.itemId }
        return Metric("初译准确（${if (granularity == "SENTENCE") "分句" else "分段"}）", f.count { it.correct == true || it.polishOnly }, f.size, f.map { it.evidenceRef }) }
    fun revisionFix(from: LocalDate, to: LocalDate, granularity: String): Metric { val f = range(from, to).filter { it.kind == StatKind.REVISION && it.granularity == granularity }.distinctBy { it.itemId }
        return Metric("改译纠正（${if (granularity == "SENTENCE") "分句" else "分段"}）", f.count { it.correct == true }, f.size, f.map { it.evidenceRef }) }

    fun reading(from: LocalDate, to: LocalDate, type: String, full: Boolean): Metric { val f = range(from, to).filter { it.kind == StatKind.READING && it.readingType == type && it.fullCoverage == full && it.firstAttempt }.distinctBy { it.itemId }
        return Metric("阅读理解·$type·${if (full) "全文" else "选段"}", f.count { it.correct == true }, f.size, f.map { it.evidenceRef }) }

    /** 按日分项（用于图表），汇总时用分子之和 ÷ 分母之和。 */
    fun daily(from: LocalDate, to: LocalDate, metric: (LocalDate, LocalDate) -> Metric): List<Pair<LocalDate, Metric>> =
        generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { it to metric(it, it) }.toList()
    fun aggregate(days: List<Metric>): Metric = Metric(days.firstOrNull()?.name ?: "", days.sumOf { it.numerator }, days.sumOf { it.denominator }, days.flatMap { it.evidence })
}

enum class StatRange(val zh: String) { TODAY("今天"), WEEK("最近 7 天"), MONTH("最近 30 天"), CUSTOM("自选日期") }
object Ranges { fun of(r: StatRange, today: LocalDate, custom: Pair<LocalDate, LocalDate>? = null) = when (r) {
    StatRange.TODAY -> today to today; StatRange.WEEK -> today.minusDays(6) to today; StatRange.MONTH -> today.minusDays(29) to today; StatRange.CUSTOM -> custom ?: (today to today) } }
