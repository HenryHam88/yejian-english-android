package app.yejian.english

import app.yejian.english.domain.game.*
import app.yejian.english.ui.game.planLevelWords
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ReviewFixLegacyAndReplayTest {
    private val zone = ZoneId.systemDefault()
    private fun dayMs(offsetDays: Long, hour: Int = 10): Long =
        LocalDate.of(2026, 12, 1).plusDays(offsetDays).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private val rules = PlanRules(size = 5, order = "原始序号")

    private fun makePlan(wordCount: Int = 60, size: Int = 5): StudyPlan {
        val batch = (1..wordCount).map { PlanWord(GameWord("w$it", "释义$it"), it, "词库", 2) }
        return StudyPlan("p1", "测试计划", rules = rules.copy(size = size)).append(batch)
    }

    private fun outcome(p: StudyPlan, k: String, wrong: Boolean) =
        p.words.getValue(k).w.let { if (wrong) WordOutcome(it.key, it.word, 0, 1) else WordOutcome(it.key, it.word, 1, 0) }

    private fun StudyPlan.play(levelIndex: Int, at: Long, keys: List<String>, wrongKeys: Set<String> = emptySet()): StudyPlan {
        val outcomes = keys.map { outcome(this, it, it in wrongKeys) }
        val res = GameResult(
            level = levelIndex + 1, correct = keys.size - wrongKeys.size, missed = wrongKeys.size, wrongSubmits = 0,
            accuracy = if (keys.isEmpty()) 1f else (keys.size - wrongKeys.size).toFloat() / keys.size,
            durationMs = 20_000L, stars = if (wrongKeys.isEmpty()) 3 else 0, cleared = wrongKeys.isEmpty(),
            outcome = if (wrongKeys.isEmpty()) "CLEARED" else "LIVES_OUT", score = 100, maxCombo = 1,
            wrongWords = wrongKeys.mapNotNull { words[it]?.w }, perWord = outcomes,
        )
        return record(levelIndex, res, at, trusted = true)
    }

    /** A v1.0.35-style record: no lastDay / dueDay / dayStreak. */
    private fun legacy(streak: Int, last: Long, trouble: Boolean = false) =
        PlanStat(right = streak, wrong = if (trouble) 3 else 0, streak = streak, recent = "ooooo", last = last,
            firstWin = last, trouble = trouble)

    @Test
    fun legacyRecordKeepsDerivedDueDayWhenRightAgainSameDay() {
        val d0 = dayMs(0)
        val old = legacy(streak = 5, last = d0) // old streak 5 -> 30-day interval
        assertNull(old.dueDay); assertNull(old.lastDay); assertEquals(-1, old.dayStreak)
        val before = old.effectiveDueDay(false)!!
        assertEquals(planDay(d0) + 30L, before)

        val again = old.result(WordOutcome("w1", "w1", 1, 0), rules, dayMs(0, 20), 0)
        assertEquals("legacy same-day repeat must not shorten the interval to tomorrow", before, again.dueDay)
        assertEquals(before, again.effectiveDueDay(false))
        // Still not due the next day, due on the derived day.
        assertFalse(again.dueOn(planDay(d0) + 1L))
        assertTrue(again.dueOn(planDay(d0) + 30L))
    }

    @Test
    fun legacyRecordDecodedFromOldSaveKeepsDueDayOnSameDayRepeat() {
        var p = makePlan()
        val d0 = dayMs(0)
        p = p.copy(stats = mapOf("w1" to legacy(streak = 4, last = d0))) // 14-day interval
        // Round-trip through the stored codec and confirm the decoded record is the old format.
        val decoded = PlanCodec.decode(PlanCodec.encode(p))!!
        val s = decoded.stat("w1")
        assertNull(s.dueDay)
        val expected = planDay(d0) + 14L
        assertEquals(expected, s.effectiveDueDay(false))
        val again = decoded.play(0, dayMs(0, 21), listOf("w1"))
        assertEquals(expected, again.stat("w1").effectiveDueDay(false))
    }

    @Test
    fun legacyShortCycleRecordKeepsDerivedDueDaySameDay() {
        val d0 = dayMs(0)
        val old = legacy(streak = 0, last = d0, trouble = true) // missed before -> short cycle, due tomorrow
        val before = old.effectiveDueDay(true)!!
        val again = old.result(WordOutcome("w1", "w1", 1, 0), rules, dayMs(0, 20), 0)
        assertEquals(before, again.effectiveDueDay(true))
    }

    @Test
    fun legacyRecordMissedSameDayStillGoesToTomorrow() {
        val d0 = dayMs(0)
        val old = legacy(streak = 5, last = d0)
        val missed = old.result(WordOutcome("w1", "w1", 0, 1), rules, dayMs(0, 20), 0)
        assertEquals(planDay(d0) + 1L, missed.dueDay)
        assertEquals(planDay(d0) + 1L, missed.effectiveDueDay(true))
    }

    @Test
    fun newRecordSameDayRepeatUnchanged() {
        var p = makePlan()
        val d0 = dayMs(0)
        // Build a new-format record with a long interval: correct on 5 distinct days.
        for (d in 0..4) {
            val at = dayMs(d.toLong())
            p = p.play(0, at, listOf("w1"))
        }
        val s = p.stat("w1")
        assertNotNull(s.dueDay)
        val due = s.effectiveDueDay(false)
        val repeat = p.play(0, dayMs(4, 21), listOf("w1")).stat("w1")
        assertEquals(s.dueDay, repeat.dueDay)
        assertEquals(due, repeat.effectiveDueDay(false))
        assertEquals(s.dayStreak, repeat.dayStreak)

        // First-time word, right twice on its first day: due tomorrow, as before.
        var q = makePlan()
        q = q.play(1, d0, listOf("w6"))
        val first = q.stat("w6")
        assertEquals(planDay(d0) + 1L, first.dueDay)
        val twice = q.play(1, dayMs(0, 21), listOf("w6")).stat("w6")
        assertEquals(planDay(d0) + 1L, twice.dueDay)
    }

    @Test
    fun replayNextDayDropsYesterdaysReviewWordsAndAddsTodaysDue() {
        var p = makePlan()
        val d0 = dayMs(0)
        // Day 0: learn w20..w24 (level 3) correctly, so they are due on day 1.
        p = p.play(3, d0, p.levels[3])
        // Day 1: play level 0; w20.. are injected as reviews.
        val d1 = dayMs(1)
        val firstTry = p.keys(0, d1)
        assertTrue(firstTry.any { it in p.levels[3] })
        val yesterdayReviews = firstTry.filter { it !in p.levels[0] }
        assertTrue(yesterdayReviews.isNotEmpty())
        // Fail level 0 on day 1 (miss w1).
        p = p.start(0, d1).play(0, d1, firstTry, wrongKeys = setOf("w1"))

        // Same day replay: words already seen today are not injected again.
        val sameDay = planLevelWords(p, 0, dayMs(1, 18)).map { it.answer }
        assertEquals(p.keys(0, dayMs(1, 18)), sameDay)
        assertTrue(sameDay.none { it in yesterdayReviews })

        // Next day replay: recompute for day 2.
        val d2 = dayMs(2)
        val nextDay = planLevelWords(p, 0, d2).map { it.answer }
        assertEquals(p.keys(0, d2), nextDay)
        assertTrue(p.levels[0].all { it in nextDay })
        // w1 was missed on day 1, so it is due on day 2 and is a base word anyway.
        // Reviews injected on day 1 were seen that day; on day 2 the selection follows day-2 rules.
        for (k in nextDay.filter { it !in p.levels[0] }) {
            assertTrue("$k should be due on day 2", p.stat(k).dueOn(planDay(d2), p.hard(k)) || k in p.stageQueue)
        }
        // Review words are not written into the level.
        val started = p.start(0, d2)
        assertEquals(p.levels[0], started.frozen[0])
        assertEquals(p.levels, started.levels)
    }
}
