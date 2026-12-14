package app.yejian.english.stage3

import app.yejian.english.domain.stats.*
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class StatsTest {
    private val d1 = LocalDate.of(2026, 12, 10); private val d2 = d1.plusDays(1)
    @Test fun a41DueDedupAndFirstRecall() {
        val ev = listOf(
            StatEvent("e1", StatKind.CARD_REVIEW, "c1", d1, firstAttempt = true, selfRating = 3, due = true),
            StatEvent("e1", StatKind.CARD_REVIEW, "c1", d1, firstAttempt = true, selfRating = 3, due = true), // 重复事件
            StatEvent("e2", StatKind.CARD_REVIEW, "c1", d1, relearn = true, selfRating = 1, due = true),
            StatEvent("e3", StatKind.CARD_REVIEW, "c2", d1, firstAttempt = true, helped = true, selfRating = 3, due = true),
            StatEvent("e4", StatKind.CARD_REVIEW, "c3", d1, firstAttempt = true, selfRating = 1),
            StatEvent("e5", StatKind.CARD_REVIEW, "c4", d1, firstAttempt = true, selfRating = 4, isDemo = true),
            StatEvent("e6", StatKind.CARD_REVIEW, "c5", d1, firstAttempt = true, selfRating = 4, undone = true))
        val s = StatsEngine(ev)
        val due = s.due(d1, d1); assertEquals(2, due.dueCards); assertEquals(1, due.relearnCount)
        val fr = s.firstRecall(d1, d1); assertEquals(1, fr.numerator); assertEquals(3, fr.denominator); assertTrue(fr.display.contains("样本不足")); assertEquals("基于自评", fr.note)
        // 证据列表可读化：事件摘要而非裸 id（中32）
        assertEquals(3, fr.evidence.size)
        assertTrue(fr.evidence.all { it.contains("复习卡片") && it.contains(d1.toString()) }, fr.evidence.toString())
        assertTrue(fr.evidence.none { it in setOf("c1", "c2", "c3", "e1") })
        assertEquals("暂无记录", s.newSentence(d1, d1).display)
    }
    @Test fun a42TranslationErrorRetestReading() {
        val ev = listOf(
            StatEvent("t1", StatKind.FIRST_DRAFT, "s1", d1, correct = false, polishOnly = true, granularity = "SENTENCE"),
            StatEvent("t2", StatKind.FIRST_DRAFT, "s2", d1, correct = false, granularity = "SENTENCE"),
            StatEvent("t3", StatKind.FIRST_DRAFT, "p1", d1, correct = true, granularity = "PARAGRAPH"),
            StatEvent("t4", StatKind.REVISION, "s2", d1, correct = true, granularity = "SENTENCE"),
            StatEvent("r1", StatKind.ERROR_RETEST, "q1", d1, firstAttempt = true, correct = true),
            StatEvent("r2", StatKind.ERROR_RETEST, "orig", d1, firstAttempt = true, correct = true, sawHintOnThisItem = true),
            StatEvent("n1", StatKind.NEW_SENTENCE, "nq", d1, firstAttempt = true, correct = true),
            StatEvent("n2", StatKind.NEW_SENTENCE, "nq2", d1, firstAttempt = true, correct = true, helped = true),
            StatEvent("a1", StatKind.READING, "rq1", d1, firstAttempt = true, correct = true, readingType = "MAIN", fullCoverage = true),
            StatEvent("a2", StatKind.READING, "rq2", d1, firstAttempt = true, correct = false, readingType = "DETAIL", fullCoverage = false),
            StatEvent("a3", StatKind.READING, "rq3", d1, firstAttempt = true, correct = true, readingType = "DETAIL", fullCoverage = false, disputedPending = true))
        val s = StatsEngine(ev)
        assertEquals(1 to 2, s.firstDraft(d1, d1, "SENTENCE").let { it.numerator to it.denominator }) // 润色不算错
        assertEquals(1 to 1, s.firstDraft(d1, d1, "PARAGRAPH").let { it.numerator to it.denominator })
        assertEquals(1 to 1, s.revisionFix(d1, d1, "SENTENCE").let { it.numerator to it.denominator })
        assertEquals(1 to 1, s.errorRetest(d1, d1).let { it.numerator to it.denominator })
        assertEquals(1 to 2, s.newSentence(d1, d1).let { it.numerator to it.denominator })
        assertEquals(1 to 1, s.reading(d1, d1, "MAIN", true).let { it.numerator to it.denominator })
        assertEquals(0 to 1, s.reading(d1, d1, "DETAIL", false).let { it.numerator to it.denominator })
    }
    @Test fun a43SumOfRatiosNotAverage() {
        val ev = (1..1).map { StatEvent("a$it", StatKind.CARD_REVIEW, "x$it", d1, firstAttempt = true, selfRating = 3) } +
            (1..9).map { StatEvent("b$it", StatKind.CARD_REVIEW, "y$it", d2, firstAttempt = true, selfRating = if (it == 1) 3 else 1) }
        val s = StatsEngine(ev)
        val daily = s.daily(d1, d2) { a, b -> s.firstRecall(a, b) }
        assertEquals(listOf(1, 9), daily.map { it.second.denominator })
        val agg = s.aggregate(daily.map { it.second }); assertEquals(2, agg.numerator); assertEquals(10, agg.denominator)
        assertEquals(s.firstRecall(d1, d2).numerator, agg.numerator)
        assertTrue(agg.display.startsWith("2/10（20%）")) // 不是 (100%+11%)/2
        assertEquals(LocalDate.of(2026, 12, 5) to d2, Ranges.of(StatRange.WEEK, d2))
        assertTrue(agg.accessibleText.contains("20%"))
    }

    @Test fun dueUsesRealDueCardsAndExcludesSubstitute() {
        val ev = listOf(
            StatEvent("e1", StatKind.CARD_REVIEW, "c1", d1, firstAttempt = true, selfRating = 3),
            StatEvent("e2", StatKind.CARD_REVIEW, "c2", d1, firstAttempt = true, selfRating = 3, isSubstitute = true),
            StatEvent("e3", StatKind.CARD_REVIEW, "c3", d1, relearn = true, selfRating = 1))
        val s = StatsEngine(ev)
        // 真到期集合含未复习的 c9：到期数以它为准，不拿复习过的冒充
        val due = s.due(d1, d1, dueCardIds = listOf("c1", "c9"))
        assertEquals(2, due.dueCards); assertEquals(1, due.completedCards); assertEquals(1, due.relearnCount)
        assertEquals(1, s.firstRecall(d1, d1).denominator) // 替身事件排除
    }
    @Test fun dedupOrderIndependentAndGranularityStrict() {
        val ev = listOf(
            StatEvent("t1", StatKind.FIRST_DRAFT, "s1", d1, correct = true, granularity = "SENTENCE"),
            StatEvent("t1", StatKind.FIRST_DRAFT, "s1", d1, correct = false, granularity = "SENTENCE"),
            StatEvent("t2", StatKind.FIRST_DRAFT, "s2", d1, correct = true, granularity = null),
            StatEvent("t3", StatKind.REVISION, "s1", d1, correct = true, granularity = "paragraph"))
        val a = StatsEngine(ev); val b = StatsEngine(ev.reversed())
        assertEquals(a.firstDraft(d1, d1, "SENTENCE").numerator, b.firstDraft(d1, d1, "SENTENCE").numerator)
        assertEquals(1, a.firstDraft(d1, d1, "SENTENCE").denominator) // 粒度不明不混入分句
        assertEquals(1, a.revisionFix(d1, d1, "PARAGRAPH").numerator)
        assertEquals(0, a.revisionFix(d1, d1, "SENTENCE").denominator)
    }
    @Test fun fromLearningEventKeepsZoneGranularityRevision() {
        val t = java.time.Instant.parse("2026-12-14T16:30:00Z").toEpochMilli() // 上海 12-15
        val e = app.yejian.english.domain.events.LearningEvent("r1",
            app.yejian.english.domain.events.EventType.TRANSLATION_REVISION, "s1", "art", false, false, false,
            t, "Asia/Shanghai", true, null, granularity = "PARAGRAPH")
        val se = StatEvent.fromLearningEvent(e, emptySet())!!
        assertEquals(StatKind.REVISION, se.kind); assertEquals("PARAGRAPH", se.granularity)
        assertEquals(java.time.LocalDate.of(2026, 12, 15), se.localDay)
        assertTrue(se.summary().contains("逐段改译"))
    }
}
