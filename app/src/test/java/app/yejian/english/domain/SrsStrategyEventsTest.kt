package app.yejian.english.domain

import app.yejian.english.domain.events.*
import app.yejian.english.domain.srs.*
import app.yejian.english.domain.strategy.*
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
    @Test fun strategyChain() {
        val r = StrategyResolver()
        assertEquals(StrategySource.GLOBAL, r.resolve().retention.source)
        r.set(StrategySource.ARTICLE, StrategyLayer(retention = 0.85), 1)
        r.set(StrategySource.SESSION, StrategyLayer(newPerDay = 5), 2)
        val x = r.resolve()
        assertEquals(Resolved(0.85, StrategySource.ARTICLE), x.retention)
        assertEquals(Resolved(5, StrategySource.SESSION), x.newPerDay)
        r.set(StrategySource.ITEM_LOCK, StrategyLayer(retention = 0.95), 3)
        assertEquals(StrategySource.ITEM_LOCK, r.resolve().retention.source)
        r.restoreInherit(StrategySource.ITEM_LOCK, 4)
        assertEquals(StrategySource.ARTICLE, r.resolve().retention.source)
        assertEquals(4, r.history.size)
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
}
