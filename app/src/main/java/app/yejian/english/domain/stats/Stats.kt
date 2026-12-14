package app.yejian.english.domain.stats

import app.yejian.english.domain.events.EventType
import app.yejian.english.domain.events.Granularity
import app.yejian.english.domain.events.LearningEvent
import app.yejian.english.domain.events.StudyDay
import java.time.LocalDate

enum class StatKind { CARD_REVIEW, NEW_SENTENCE, FIRST_DRAFT, REVISION, ERROR_RETEST, READING }

/** 统计事件（本机）：按本地学习日归档。新字段带默认值，兼容 PracticeAttempt 侧字段缺失（S3）。 */
data class StatEvent(
    val eventId: String, val kind: StatKind, val itemId: String, val day: LocalDate,
    val firstAttempt: Boolean = false, val helped: Boolean = false, val selfRating: Int? = null, val correct: Boolean? = null,
    val relearn: Boolean = false, val due: Boolean = false, val granularity: String? = null, val polishOnly: Boolean = false,
    val readingType: String? = null, val fullCoverage: Boolean? = null, val sawHintOnThisItem: Boolean = false,
    val isDemo: Boolean = false, val isTest: Boolean = false, val undone: Boolean = false, val judgeFailed: Boolean = false, val disputedPending: Boolean = false, val voided: Boolean = false,
    /** 可读证据标签；为空时由引擎生成事件摘要，禁止裸 eventId/itemId 上屏（中32）。 */
    val evidenceRef: String = "",
    val articleId: String? = null,
    /** 替身/模拟产生的数据（如假批改、假练习），正式统计一律排除（S3）。 */
    val isSubstitute: Boolean = false,
    /** 原始时刻与时区：齐备时自然日以事件自带 zoneId 为准重算（旧9）。 */
    val epochMillis: Long? = null,
    val zoneId: String? = null,
) {
    /** 归属自然日：有 epoch+zone 时按事件时区算，否则用传入 day。 */
    val localDay: LocalDate get() = if (epochMillis != null && zoneId != null) StudyDay.localDay(epochMillis, zoneId) else day

    fun summary(): String {
        if (evidenceRef.isNotBlank()) return evidenceRef
        val kindZh = when (kind) {
            StatKind.CARD_REVIEW -> if (relearn) "重学复习" else "复习卡片"
            StatKind.NEW_SENTENCE -> "换句理解"
            StatKind.FIRST_DRAFT -> if (Granularity.normalize(granularity) == Granularity.PARAGRAPH) "逐段初译" else "逐句初译"
            StatKind.REVISION -> if (Granularity.normalize(granularity) == Granularity.PARAGRAPH) "逐段改译" else "逐句改译"
            StatKind.ERROR_RETEST -> "错因复测"
            StatKind.READING -> "阅读理解"
        }
        val res = when {
            correct == true -> "答对"
            correct == false -> "答错"
            selfRating != null -> "自评$selfRating"
            else -> ""
        }
        return listOf(localDay.toString(), kindZh, itemId, res).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    internal fun canonical(): String = listOf(kind.name, itemId, day.toString(), firstAttempt.toString(), helped.toString(),
        selfRating.toString(), correct.toString(), relearn.toString(), due.toString(), granularity.orEmpty(),
        isDemo.toString(), undone.toString(), epochMillis.toString(), zoneId.orEmpty()).joinToString("|")

    companion object {
        /**
         * LearningEvent → StatEvent 的唯一映射（A 批 AppState.statEvents 应改走这里）：
         * 自然日按事件 zoneId、粒度透传真值、REVISION 真产生、自评透传不伪造、due 不再无条件 true
         *（到期数由 StatsEngine.due 的 dueCardIds 真算）。
         */
        fun fromLearningEvent(e: LearningEvent, undoneIds: Set<String>): StatEvent? {
            val kind = when (e.type) {
                EventType.CARD_REVIEW -> StatKind.CARD_REVIEW
                EventType.TRANSLATION_SUBMIT -> StatKind.FIRST_DRAFT
                EventType.TRANSLATION_REVISION -> StatKind.REVISION
                else -> return null
            }
            return StatEvent(
                eventId = e.eventId, kind = kind, itemId = e.itemKey, day = e.localDay,
                firstAttempt = e.firstIndependent, helped = e.helped, selfRating = e.selfRating,
                correct = e.correct, relearn = e.relearn, granularity = Granularity.normalize(e.granularity),
                isDemo = e.isDemo, isTest = e.isTest, undone = e.eventId in undoneIds || e.undoesEventId != null,
                evidenceRef = e.summary(), articleId = e.articleId, epochMillis = e.epochMillis, zoneId = e.zoneId,
            )
        }
    }
}

data class Metric(val name: String, val numerator: Int, val denominator: Int, val evidence: List<String>, val note: String = "") {
    val display: String get() = when {
        denominator == 0 -> "暂无记录"
        else -> "${numerator}/${denominator}（${Math.round(numerator * 100.0 / denominator)}%）" + if (denominator < 5) " · 样本不足，不做趋势判断" else ""
    }
    /** 图表的文字等价信息。 */
    val accessibleText get() = "$name：$display" + if (note.isNotEmpty()) "，$note" else ""
}

data class DueSummary(val dueCards: Int, val completedCards: Int, val relearnCount: Int, val evidence: List<String>)

/** §10.4 口径：全部本机计算；跨日 = 分子之和 ÷ 分母之和；全局按事件去重（顺序无关）；排除示例/测试/替身/撤销/判定失败/争议未决/作废。 */
class StatsEngine(events: List<StatEvent>) {
    private val clean: List<StatEvent> = events
        .groupBy { it.eventId }
        .map { (_, dup) -> dup.minBy { it.canonical() } }
        .filter { !(it.isDemo || it.isTest || it.isSubstitute || it.undone || it.judgeFailed || it.disputedPending || it.voided) }
        .sortedWith(compareBy({ it.localDay }, { it.epochMillis ?: 0L }, { it.eventId }))

    private fun range(from: LocalDate, to: LocalDate) = clean.filter { !it.localDay.isBefore(from) && !it.localDay.isAfter(to) }

    /** 同一项只取定序后的第一条（首试），与事件写入顺序无关（旧16）。 */
    private fun firsts(list: List<StatEvent>) = list.distinctBy { it.itemId }

    /**
     * 到期/完成/重学。[dueCardIds] 为调用方按 FSRS 状态真算的到期卡（ReviewScheduler.dueNow 或自然日末队列），
     * 传入时到期数以它为准（真到期，不再拿「区间内复习过的卡」冒充）；未传时退回事件 due 标记（旧口径，仅兼容）。
     */
    fun due(from: LocalDate, to: LocalDate, dueCardIds: Collection<String>? = null): DueSummary {
        val e = range(from, to).filter { it.kind == StatKind.CARD_REVIEW }
        val dueCards = dueCardIds?.distinct()?.size ?: e.filter { it.due }.map { it.itemId }.distinct().size
        val completed = if (dueCardIds != null) {
            val dueSet = dueCardIds.toSet()
            e.filter { !it.relearn && it.itemId in dueSet }.map { it.itemId }.distinct().size
        } else e.filter { !it.relearn }.map { it.itemId }.distinct().size
        return DueSummary(dueCards, completed, e.count { it.relearn }, e.map { it.summary() }.distinct())
    }

    /** 首次独立回忆：首次有效正式尝试中无帮助且自评 2–4 ÷ 有效首试数（标明自评）。 */
    fun firstRecall(from: LocalDate, to: LocalDate): Metric { val firsts = firsts(range(from, to).filter { it.kind == StatKind.CARD_REVIEW && it.firstAttempt })
        val num = firsts.filter { !it.helped && (it.selfRating ?: 0) in 2..4 }
        return Metric("首次独立回忆", num.size, firsts.size, firsts.map { it.summary() }, "基于自评") }

    fun newSentence(from: LocalDate, to: LocalDate) = firstCorrect("换句理解", StatKind.NEW_SENTENCE, from, to)
    /** 错因独立复测：同类错因新题首答；看过提示的原题改对不计。 */
    fun errorRetest(from: LocalDate, to: LocalDate): Metric { val f = firsts(range(from, to).filter { it.kind == StatKind.ERROR_RETEST && it.firstAttempt && !it.sawHintOnThisItem })
        return Metric("错因独立复测", f.count { it.correct == true && !it.helped }, f.size, f.map { it.summary() }) }
    private fun firstCorrect(name: String, k: StatKind, from: LocalDate, to: LocalDate): Metric { val f = firsts(range(from, to).filter { it.kind == k && it.firstAttempt })
        return Metric(name, f.count { it.correct == true && !it.helped }, f.size, f.map { it.summary() }) }

    /** 初译准确（分句/分段真区分）：粒度不明的事件不计入任何一档；润色不算错。 */
    fun firstDraft(from: LocalDate, to: LocalDate, granularity: String): Metric {
        val g = Granularity.normalize(granularity)
        val f = firsts(range(from, to).filter { it.kind == StatKind.FIRST_DRAFT && g != null && Granularity.normalize(it.granularity) == g })
        return Metric("初译准确（${if (g == Granularity.PARAGRAPH) "分段" else "分句"}）", f.count { it.correct == true || it.polishOnly }, f.size, f.map { it.summary() })
    }
    fun revisionFix(from: LocalDate, to: LocalDate, granularity: String): Metric {
        val g = Granularity.normalize(granularity)
        val f = firsts(range(from, to).filter { it.kind == StatKind.REVISION && g != null && Granularity.normalize(it.granularity) == g })
        return Metric("改译纠正（${if (g == Granularity.PARAGRAPH) "分段" else "分句"}）", f.count { it.correct == true }, f.size, f.map { it.summary() })
    }

    fun reading(from: LocalDate, to: LocalDate, type: String, full: Boolean): Metric { val f = firsts(range(from, to).filter { it.kind == StatKind.READING && it.readingType == type && it.fullCoverage == full && it.firstAttempt })
        val typeZh = when (type) { "MAIN" -> "主旨"; "DETAIL" -> "细节"; "INFERENCE" -> "推断"; else -> type }
        return Metric("阅读理解 · $typeZh · ${if (full) "全文" else "选段"}", f.count { it.correct == true }, f.size, f.map { it.summary() }) }

    /** 按日分项（用于图表），汇总时用分子之和 ÷ 分母之和。 */
    fun daily(from: LocalDate, to: LocalDate, metric: (LocalDate, LocalDate) -> Metric): List<Pair<LocalDate, Metric>> =
        generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { it to metric(it, it) }.toList()
    fun aggregate(days: List<Metric>): Metric = Metric(days.firstOrNull()?.name ?: "", days.sumOf { it.numerator }, days.sumOf { it.denominator }, days.flatMap { it.evidence }.distinct())
}

enum class StatRange(val zh: String) { TODAY("今天"), WEEK("最近 7 天"), MONTH("最近 30 天"), CUSTOM("自选日期") }
object Ranges { fun of(r: StatRange, today: LocalDate, custom: Pair<LocalDate, LocalDate>? = null) = when (r) {
    StatRange.TODAY -> today to today; StatRange.WEEK -> today.minusDays(6) to today; StatRange.MONTH -> today.minusDays(29) to today
    StatRange.CUSTOM -> custom?.let { (a, b) -> if (a <= b) a to b else b to a } ?: (today to today) } }
