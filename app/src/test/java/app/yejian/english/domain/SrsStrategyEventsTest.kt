package app.yejian.english.domain

import app.yejian.english.domain.events.*
import app.yejian.english.domain.srs.*
import app.yejian.english.domain.suggestion.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SrsStrategyEventsTest {
    private val day = Fsrs.DAY
    @Test fun fsrsMonotonicAndRetention() {
        val f = Fsrs()
        val p = f.preview(SrsState(), 0)
        assertTrue(p[Rating.AGAIN]!!.due!! < p[Rating.HARD]!!.due!!)
        assertTrue(p[Rating.HARD]!!.due!! <= p[Rating.GOOD]!!.due!!)
        assertTrue(p[Rating.GOOD]!!.due!! < p[Rating.EASY]!!.due!!)
        // At desired retention, R(interval) ≈ 0.9
        val s = 10.0; val i = f.intervalDays(s)
        assertEquals(0.9, f.retrievability(i.toDouble(), s), 0.02)
        assertTrue(Fsrs(0.8).intervalDays(s) > Fsrs(0.95).intervalDays(s))
        val g = f.review(p[Rating.GOOD]!!, Rating.GOOD, p[Rating.GOOD]!!.due!!)
        assertTrue(g.stability > p[Rating.GOOD]!!.stability)
        val a = f.review(g, Rating.AGAIN, g.due!!); assertTrue(a.stability < g.stability); assertEquals(1, a.lapses)
    }
    @Test fun undoRestoresAndFreePracticeNoChange() {
        val sch = ReviewScheduler()
        assertNull(sch.rate("c1", Rating.GOOD, 0, QueueKind.FREE_PRACTICE)); assertTrue(sch.state("c1").isNew)
        sch.rate("c1", Rating.GOOD, 0, QueueKind.ARTICLE_NEW)
        assertFalse(sch.state("c1").isNew)
        sch.undoLast(); assertTrue(sch.state("c1").isNew)
    }
    @Test fun queues() {
        val sch = ReviewScheduler()
        sch.rate("old", Rating.GOOD, 0, QueueKind.ARTICLE_NEW)
        val now = 30 * day
        val all = listOf("old", "new1", "other")
        assertEquals(listOf("old"), sch.queue(QueueKind.DUE_TODAY, all, setOf("old", "new1"), now, now + day))
        assertEquals(listOf("new1"), sch.queue(QueueKind.ARTICLE_NEW, all, setOf("old", "new1"), now, now + day))
        assertEquals(listOf("old"), sch.queue(QueueKind.ARTICLE_DUE, all, setOf("old", "new1"), now, now + day))
        assertEquals(2, sch.queue(QueueKind.FREE_PRACTICE, all, setOf("old", "new1"), now, now + day).size)
    }
    @Test fun suggestionGate() {
        val done = mutableListOf<String>()
        val g = SuggestionGate { done += it.id }
        g.offer(PracticeSuggestion("s1", "3 个词两次都忘了", 6, 4, 0))
        assertEquals(1, g.summary().size); assertTrue(done.isEmpty())
        assertTrue(g.confirm("s1")); assertFalse(g.confirm("s1")); assertEquals(1, g.executions)
        g.offer(PracticeSuggestion("s1", "x", 1, 1, 0)); assertTrue(g.summary().isEmpty())
        g.offer(PracticeSuggestion("s2", "y", 1, 1, 1)); g.dismiss("s2"); assertFalse(g.confirm("s2"))
    }
    @Test fun eventsDedupDemoUndo() {
        val log = LearningEventLog()
        fun e(id: String, demo: Boolean = false, undo: String? = null, first: Boolean = true, helped: Boolean = false, item: String = "k") =
            LearningEvent(id, EventType.CARD_REVIEW, item, "a", first, helped, demo, 0, "America/Los_Angeles", true, undo)
        assertTrue(log.record(e("1"))); assertFalse(log.record(e("1")))
        log.record(e("2", demo = true)); log.record(e("3", item = "k2", helped = true)); log.record(e("4", item = "k3"))
        assertEquals(3, log.formalReviewCount()); assertEquals(2, log.firstIndependentCorrect())
        log.record(e("5", undo = "4")); assertEquals(2, log.formalReviewCount()); assertEquals(1, log.firstIndependentCorrect())
    }

    @Test fun sameDayRelearnStepsAndStabilityGrowth() {
        val f = Fsrs(); val t0 = 100 * day
        val learned = f.review(SrsState(), Rating.GOOD, t0)
        val again = f.review(learned, Rating.AGAIN, learned.due!!)
        assertEquals(1, again.step); assertEquals(learned.due!! + 60_000L, again.due) // 1 分钟重学步
        val again2 = f.review(again, Rating.AGAIN, again.due!!)
        assertEquals(2, again2.step); assertEquals(again.due!! + 10 * 60_000L, again2.due) // 10 分钟步
        assertTrue(again2.stability < again.stability)
        // 同日答对：短期公式让稳定性真增长并毕业到天级间隔
        val good = f.review(again2, Rating.GOOD, again2.due!!)
        assertTrue(good.stability > again2.stability, "${again2.stability} -> ${good.stability}")
        assertEquals(0, good.step); assertTrue(good.due!! >= again2.due!! + day)
        // 重学步中 HARD 留在步内
        val hard = f.review(again, Rating.HARD, again.due!!)
        assertEquals(1, hard.step); assertEquals(again.due!! + 10 * 60_000L, hard.due)
    }
    @Test fun corruptedStateSanitized() {
        val f = Fsrs(); val now = 100 * day
        val bad = SrsState(Double.NaN, -5.0, reps = 3, lapses = 99, lastReview = now + 10 * day, due = null, step = 9)
        val fixed = bad.sanitized(now)
        assertTrue(fixed.stability in 0.1..36500.0); assertTrue(fixed.difficulty in 1.0..10.0)
        assertEquals(3, fixed.lapses); assertNotNull(fixed.due); assertTrue(fixed.step in 0..2)
        val r = f.review(bad, Rating.GOOD, now)
        assertTrue(r.stability.isFinite() && r.due!! > now)
        assertEquals(SrsState(), SrsState(5.0, 5.0, reps = 0).sanitized(now))
    }
    @Test fun multiLevelUndoCarriesOwnEventId() {
        val sch = ReviewScheduler()
        val r1 = sch.rate("c1", Rating.GOOD, 0, QueueKind.ARTICLE_NEW, eventId = "e1")!!
        val r2 = sch.rate("c1", Rating.GOOD, day, QueueKind.DUE_TODAY, eventId = "e2")!!
        val r3 = sch.rate("c2", Rating.HARD, day, QueueKind.ARTICLE_NEW, eventId = "e3")!!
        assertEquals("e3", sch.undoLast()!!.eventId)
        assertEquals("e2", sch.undoLast()!!.eventId) // 不再连撤同一事件
        assertEquals("e1", sch.undoLast()!!.eventId)
        assertNull(sch.undoLast()); assertTrue(sch.state("c1").isNew)
        assertEquals(listOf(r1, r2, r3).map { it.eventId }, listOf("e1", "e2", "e3"))
    }
    @Test fun studyQueueAgainRequeues() {
        val q = StudyQueue(listOf("a", "b", "c"))
        assertEquals("a", q.current())
        assertEquals("b", q.advance(Rating.AGAIN)) // a 回队尾
        assertEquals(listOf("b", "c", "a"), q.snapshot())
        assertEquals("c", q.advance(Rating.GOOD))
        assertEquals("a", q.advance(Rating.GOOD))
        assertEquals("a", q.advance(Rating.AGAIN)) // 只剩自己时原地再评
        assertNull(q.advance(Rating.GOOD)); assertNull(q.current())
        assertEquals("a", q.undoAdvance())
    }
    @Test fun eventsOrderIndependentDedupAndRevision() {
        fun e(id: String, undo: String? = null, correct: Boolean = true, item: String = "k") =
            LearningEvent(id, EventType.CARD_REVIEW, item, "a", true, false, false, 0, "Asia/Shanghai", correct, undo)
        // 撤销先于原事件到达，结果一致
        val log1 = LearningEventLog(); log1.record(e("u", undo = "1")); log1.record(e("1"))
        val log2 = LearningEventLog(); log2.record(e("1")); log2.record(e("u", undo = "1"))
        assertEquals(0, log1.formalReviewCount()); assertEquals(log1.formalReviewCount(), log2.formalReviewCount())
        // 同 ID 内容冲突：两种顺序选同一条
        val a = LearningEventLog(); a.record(e("x", correct = true)); a.record(e("x", correct = false))
        val b = LearningEventLog(); b.record(e("x", correct = false)); b.record(e("x", correct = true))
        assertEquals(a.byId("x"), b.byId("x"))
        // REVISION 真产生且粒度真区分
        val log = LearningEventLog()
        val rev = log.recordRevision("s1", "art", false, true, Granularity.PARAGRAPH, epochMillis = 0, zoneId = "Asia/Shanghai")!!
        assertEquals(EventType.TRANSLATION_REVISION, rev.type); assertEquals("PARAGRAPH", rev.granularity)
        assertTrue(rev.summary().contains("逐段改译"))
    }
    @Test fun naturalDayAndZone() {
        // 2026-12-14T16:30Z = 上海 12-15 00:30 / 洛杉矶 12-14 08:30
        val t = java.time.Instant.parse("2026-12-14T16:30:00Z").toEpochMilli()
        assertEquals(java.time.LocalDate.of(2026, 12, 15), StudyDay.localDay(t, "Asia/Shanghai"))
        assertEquals(java.time.LocalDate.of(2026, 12, 14), StudyDay.localDay(t, "America/Los_Angeles"))
        val end = StudyDay.endOfDayMillis(t, java.time.ZoneId.of("Asia/Shanghai"))
        assertEquals(java.time.LocalDate.of(2026, 12, 15), StudyDay.localDay(end, "Asia/Shanghai"))
        assertTrue(end - t < day) // 自然日末，不是滚动 24 小时
    }
}
