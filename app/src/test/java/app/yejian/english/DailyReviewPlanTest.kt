package app.yejian.english

import app.yejian.english.domain.game.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DailyReviewPlanTest {
    private val zone = ZoneId.systemDefault()
    private fun dayMs(offsetDays: Long, hour: Int = 10): Long =
        LocalDate.of(2026, 12, 1).plusDays(offsetDays).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun makePlan(wordCount: Int = 60, size: Int = 5): StudyPlan {
        val batch = (1..wordCount).map {
            PlanWord(GameWord("w$it", "释义$it"), it, "词库", 2)
        }
        return StudyPlan("p1", "测试计划", rules = PlanRules(size = size, order = "原始序号")).append(batch)
    }

    private fun StudyPlan.play(
        levelIndex: Int,
        at: Long,
        keys: List<String>,
        wrongKeys: Set<String> = emptySet(),
        trusted: Boolean = true,
    ): StudyPlan {
        val outcomes = keys.map { k ->
            val w = words.getValue(k).w
            if (k in wrongKeys) WordOutcome(w.key, w.word, 0, 1) else WordOutcome(w.key, w.word, 1, 0)
        }
        val wrongWords = wrongKeys.mapNotNull { words[it]?.w }
        val res = GameResult(
            level = levelIndex + 1,
            correct = keys.size - wrongKeys.size,
            missed = wrongKeys.size,
            wrongSubmits = 0,
            accuracy = if (keys.isEmpty()) 1f else (keys.size - wrongKeys.size).toFloat() / keys.size,
            durationMs = 20_000L,
            stars = if (wrongKeys.isEmpty()) 3 else 1,
            cleared = true,
            outcome = "CLEARED",
            score = 100,
            maxCombo = 1,
            wrongWords = wrongWords,
            perWord = outcomes,
        )
        return record(levelIndex, res, at, trusted = trusted)
    }

    @Test
    fun sameDayMissedAndLearnedWordsDoNotAppearInLaterLevelsSameDay() {
        var p = makePlan()
        val d1 = dayMs(0)
        // Level 0 on Day 1: w1 and w2 missed, w3..w5 right.
        val l0 = p.keys(0, d1)
        assertEquals(p.levels[0], l0)
        p = p.start(0, d1).play(0, d1, l0, wrongKeys = setOf("w1", "w2"))

        // Level 1 and Level 2 on the SAME day must NOT include w1..w5.
        val l1 = p.keys(1, d1 + 60_000L)
        assertEquals(p.levels[1], l1)
        assertTrue(l1.intersect(l0.toSet()).isEmpty())

        p = p.start(1, d1 + 60_000L).play(1, d1 + 120_000L, l1)
        val l2 = p.keys(2, d1 + 180_000L)
        assertEquals(p.levels[2], l2)
        assertTrue(l2.intersect((l0 + l1).toSet()).isEmpty())
    }

    @Test
    fun nextDayAutoInjectsUpToLimitAndContinuesAcrossSameDayLevels() {
        var p = makePlan()
        val d1 = dayMs(0)
        val d2 = dayMs(1)

        // Day 1: clear levels 0 and 1 (10 words). Make w1, w2, w3 hard (3 errors each).
        p = p.play(0, d1, p.levels[0], wrongKeys = setOf("w1", "w2", "w3"))
        p = p.play(-1, d1 + 1000L, listOf("w1", "w2", "w3"), wrongKeys = setOf("w1", "w2", "w3"))
        p = p.play(-1, d1 + 2000L, listOf("w1", "w2", "w3"), wrongKeys = setOf("w1", "w2", "w3"))
        assertTrue(p.hard("w1") && p.hard("w2") && p.hard("w3"))
        p = p.play(1, d1 + 3000L, p.levels[1])

        // Day 2: Level 2 gets base 5 + up to 2 hard + up to 3 normal = 10 words.
        val l2 = p.keys(2, d2)
        val injected2 = l2 - p.levels[2].toSet()
        assertEquals(2, injected2.count { p.hard(it) })
        assertEquals(3, injected2.count { !p.hard(it) })
        p = p.start(2, d2).play(2, d2, l2)

        // Day 2: Level 3 gets remaining 1 hard + remaining 3 normal (none of injected2 repeated!).
        val l3 = p.keys(3, d2 + 60_000L)
        val injected3 = l3 - p.levels[3].toSet()
        assertTrue(injected3.intersect(injected2.toSet()).isEmpty())
        assertEquals(1, injected3.count { p.hard(it) })
        assertEquals(3, injected3.count { !p.hard(it) })
        p = p.start(3, d2 + 60_000L).play(3, d2 + 120_000L, l3)

        // Day 2: Level 4 gets remaining 1 normal word.
        val l4 = p.keys(4, d2 + 180_000L)
        val injected4 = l4 - p.levels[4].toSet()
        assertEquals(1, injected4.size)
        assertTrue(injected4.intersect((injected2 + injected3).toSet()).isEmpty())
        p = p.start(4, d2 + 180_000L).play(4, d2 + 240_000L, l4)

        // Day 2: Level 5 has no due words left today.
        assertEquals(p.levels[5], p.keys(5, d2 + 300_000L))
    }

    @Test
    fun replayGetsTodaysReviewsAndDoesNotPermanentlyFreezeThemAndMigratesOldFrozen() {
        var p = makePlan()
        val d1 = dayMs(0)
        val d2 = dayMs(1)
        val d5 = dayMs(4)

        // Day 1: play level 0 and level 1.
        p = p.start(0, d1).play(0, d1, p.levels[0])
        p = p.start(1, d1).play(1, d1, p.levels[1])

        // Day 2: user ONLY replays old level 0 -> due words from level 1 are injected!
        val replayKeys = p.keys(0, d2)
        val injected = replayKeys - p.levels[0].toSet()
        assertEquals(3, injected.size)
        assertTrue(injected.all { it in p.levels[1] })

        // Calling start(0, d2) must NOT bake injected reviews into frozen[0].
        p = p.start(0, d2)
        assertEquals(p.levels[0], p.frozen[0])

        // Simulate a legacy saved plan whose frozen[0] had old review words baked in.
        val legacy = p.copy(frozen = p.frozen + (0 to (p.levels[0] + listOf("w50", "w51"))))
        val legacyKeys = legacy.keys(0, d5)
        assertFalse("w50" in legacyKeys)
        assertFalse("w51" in legacyKeys)
    }

    @Test
    fun normalScheduleFollows1_3_7_14_30DaysAndMissOnLongIntervalRevertsToHardNextDay() {
        var p = makePlan()
        val k = "w1"
        val d = { offset: Long -> dayMs(offset) }

        // Day 0: first win -> due Day 1 (+1)
        p = p.play(0, d(0), listOf(k))
        assertEquals(planDay(d(1)), p.stat(k).effectiveDueDay(p.hard(k)))
        // Same-day replay does NOT advance to +3
        p = p.play(0, d(0) + 3600_000L, listOf(k))
        assertEquals(planDay(d(1)), p.stat(k).effectiveDueDay(p.hard(k)))
        assertFalse(p.stat(k).due(d(0), p.hard(k)))
        assertTrue(p.stat(k).due(d(1), p.hard(k)))

        // Day 1: 2nd different-day win -> due Day 4 (+3)
        p = p.play(0, d(1), listOf(k))
        assertEquals(planDay(d(4)), p.stat(k).effectiveDueDay(p.hard(k)))
        assertFalse(p.stat(k).due(d(3), p.hard(k)))
        assertTrue(p.stat(k).due(d(4), p.hard(k)))

        // Day 4: 3rd different-day win -> due Day 11 (+7)
        p = p.play(0, d(4), listOf(k))
        assertEquals(planDay(d(11)), p.stat(k).effectiveDueDay(p.hard(k)))

        // Day 11: 4th different-day win -> due Day 25 (+14)
        p = p.play(0, d(11), listOf(k))
        assertEquals(planDay(d(25)), p.stat(k).effectiveDueDay(p.hard(k)))

        // Day 25: 5th different-day win -> due Day 55 (+30)
        p = p.play(0, d(25), listOf(k))
        assertEquals(planDay(d(55)), p.stat(k).effectiveDueDay(p.hard(k)))

        // Day 55: long-interval word missed -> back to next day (+1) and flagged hard!
        p = p.play(0, d(55), listOf(k), wrongKeys = setOf(k))
        assertTrue(p.hard(k))
        assertFalse(p.stat(k).mastered)
        assertEquals(planDay(d(56)), p.stat(k).effectiveDueDay(p.hard(k)))
    }

    @Test
    fun hardWordShortScheduleIsNextDayThen1_2_4ThenNormalAndPinStaysShort() {
        var p = makePlan()
        val k = "w1"
        val pinned = "w2"
        val d = { offset: Long -> dayMs(offset) }

        // Make w1 auto-hard by failing 3 times on Day 0.
        repeat(3) { p = p.play(0, d(0) + it * 1000L, listOf(k), wrongKeys = setOf(k)) }
        assertTrue(p.hard(k))
        assertEquals(planDay(d(1)), p.stat(k).effectiveDueDay(p.hard(k))) // Next day

        // Day 1 win (#1) -> +1 day (Day 2)
        p = p.play(0, d(1), listOf(k))
        assertTrue(p.hard(k))
        assertEquals(planDay(d(2)), p.stat(k).effectiveDueDay(p.hard(k)))

        // Day 2 win (#2) -> +2 days (Day 4)
        p = p.play(0, d(2), listOf(k))
        assertTrue(p.hard(k))
        assertEquals(planDay(d(4)), p.stat(k).effectiveDueDay(p.hard(k)))

        // Day 4 win (#3) -> +4 days (Day 8)
        p = p.play(0, d(4), listOf(k))
        assertTrue(p.hard(k))
        assertEquals(planDay(d(8)), p.stat(k).effectiveDueDay(p.hard(k)))

        // Day 8 win (#4) -> graduates back to normal schedule (+7 days -> Day 15)!
        p = p.play(0, d(8), listOf(k))
        assertFalse(p.hard(k))
        assertFalse(p.stat(k).shortCycle)
        assertEquals(planDay(d(15)), p.stat(k).effectiveDueDay(p.hard(k)))

        // Day 15 win -> normal +14 days (Day 29)
        p = p.play(0, d(15), listOf(k))
        assertEquals(planDay(d(29)), p.stat(k).effectiveDueDay(p.hard(k)))

        // Manually pinned hard word stays on short schedule (1 -> 2 -> 4 -> 4)
        p = p.copy(stats = p.stats + (pinned to PlanStat(pin = true)))
        p = p.play(0, d(0), listOf(pinned))
        assertEquals(planDay(d(1)), p.stat(pinned).effectiveDueDay(p.hard(pinned)))
        p = p.play(0, d(1), listOf(pinned))
        assertEquals(planDay(d(3)), p.stat(pinned).effectiveDueDay(p.hard(pinned)))
        p = p.play(0, d(3), listOf(pinned))
        assertEquals(planDay(d(7)), p.stat(pinned).effectiveDueDay(p.hard(pinned)))
        p = p.play(0, d(7), listOf(pinned))
        assertTrue(p.hard(pinned))
        assertEquals(planDay(d(11)), p.stat(pinned).effectiveDueDay(p.hard(pinned)))
    }

    @Test
    fun weeklyStageReviewAutoQueuesIntoNormalLevelsWithHardPriority() {
        var p = makePlan()
        // Day 0: study level 0 (all right)
        p = p.play(0, dayMs(0), p.levels[0])
        // Day 5: study level 1, miss w6 once (so w6 is not yet due on Day 7 if it had 2-day, wait: miss -> due Day 6; make w7 right on Day 5 and Day 6 -> due Day 9, NOT due on Day 7, but make w6 hard on Day 5 and win on Day 6 so w6 due Day 7 or Day 8)
        repeat(3) { p = p.play(1, dayMs(5) + it * 1000L, listOf("w6"), wrongKeys = setOf("w6")) }
        // Advance w6 on Day 6 (+1) -> due Day 7, and also play w7 right on Day 5 (due Day 6) then win on Day 6 (due Day 9)
        p = p.play(1, dayMs(5), listOf("w7"))
        p = p.play(1, dayMs(6), listOf("w7"))

        // Before Day 7: weekly stage has not triggered
        assertEquals(0, p.stageCount(dayMs(6)))
        assertEquals(1, p.daysUntilNextStage(dayMs(6)))

        // Day 7 (7 days after Day 0 anchor): weekly stage triggers automatically!
        assertEquals(1, p.stageCount(dayMs(7)))
        val stage = p.stageWords(dayMs(7))
        assertTrue("w6" in stage)
        assertEquals("w6", stage.first()) // hard word prioritized first

        // Starting normal Level 2 on Day 7 automatically includes weekly stage words!
        val l2 = p.keys(2, dayMs(7))
        assertTrue("w6" in l2)
    }

    @Test
    fun trustedClockIgnoresDeviceClockTamperWithoutRebootAndReconcilesOfflineForwardTamper() = runBlocking {
        var wall = dayMs(10)
        var elapsed = 100_000L
        var boot = 5
        var netTime: Long? = dayMs(10)

        val clock = TrustedClock(
            wallClock = { wall },
            elapsedClock = { elapsed },
            bootCountProvider = { boot },
            networkFetcher = { netTime },
        )

        // Sync on Day 10
        assertEquals(dayMs(10), clock.syncFromNetwork(force = true))
        assertTrue(clock.now().trusted)

        // User moves phone clock forward by 5 days WITHOUT rebooting -> ignored!
        wall = dayMs(15)
        elapsed += 60_000L
        val r1 = clock.now()
        assertTrue(r1.trusted)
        assertEquals(planDay(dayMs(10)), planDay(r1.epochMs))

        // User moves phone clock backward by 5 days WITHOUT rebooting -> ignored!
        wall = dayMs(5)
        elapsed += 60_000L
        val r2 = clock.now()
        assertTrue(r2.trusted)
        assertEquals(planDay(dayMs(10)), planDay(r2.epochMs))

        // Simulate reboot while offline (boot increments, elapsed resets, network fails)
        val savedState = clock.snapshot()
        boot = 6
        elapsed = 5_000L
        netTime = null
        val clockAfterReboot = TrustedClock(
            wallClock = { wall },
            elapsedClock = { elapsed },
            bootCountProvider = { boot },
            networkFetcher = { netTime },
        )
        clockAfterReboot.restore(savedState)

        // Offline after reboot with clock set BACKWARD -> clamps to maxTrustedMs!
        wall = dayMs(5)
        val rBack = clockAfterReboot.now()
        assertFalse(rBack.trusted)
        assertEquals(planDay(dayMs(10)), planDay(rBack.epochMs))

        // Offline after reboot with clock set FORWARD to Day 15 -> unverified review
        var p = makePlan()
        p = p.play(0, dayMs(10), listOf("w1"), trusted = true)
        assertEquals(planDay(dayMs(11)), p.stat("w1").effectiveDueDay(false))

        wall = dayMs(15)
        val rFwd = clockAfterReboot.now()
        assertFalse(rFwd.trusted)
        p = p.play(0, rFwd.epochMs, listOf("w1"), trusted = rFwd.trusted)
        // Tentatively advanced to Day 18 (3-day interval from fake Day 15)
        assertEquals(planDay(dayMs(18)), p.stat("w1").effectiveDueDay(false))
        assertEquals(1, p.unverifiedReviews.size)

        // Next network sync reveals real time is still Day 10 -> forward-tampered review does NOT count toward interval!
        netTime = dayMs(10) + 3_600_000L
        val synced = clockAfterReboot.syncFromNetwork(force = true)
        assertNotNull(synced)
        p = p.reconcileWithNetworkTime(synced!!)
        assertTrue(p.unverifiedReviews.isEmpty())
        assertEquals(planDay(dayMs(11)), p.stat("w1").effectiveDueDay(false))
        assertEquals(1, p.stat("w1").effectiveDayStreak())

        // Legitimate offline review (Day 11, synced on Day 12) IS preserved!
        p = p.play(0, dayMs(11), listOf("w1"), trusted = false)
        assertEquals(planDay(dayMs(14)), p.stat("w1").effectiveDueDay(false))
        p = p.reconcileWithNetworkTime(dayMs(12))
        assertTrue(p.unverifiedReviews.isEmpty())
        assertEquals(planDay(dayMs(14)), p.stat("w1").effectiveDueDay(false))
        assertEquals(2, p.stat("w1").effectiveDayStreak())

        // Round-trip codec check
        assertEquals(p, PlanCodec.decode(PlanCodec.encode(p)))
    }

    @Test
    fun unverifiedMissRecordedOnFutureDayIsRevertedOnNextNetworkSync() {
        var p = makePlan()
        val k = "w1"
        // Trusted Day 0 first win -> due Day 1, day streak 1.
        p = p.play(0, dayMs(0), listOf(k))
        val before = p.stat(k)
        assertEquals(planDay(dayMs(1)), before.effectiveDueDay(false))

        // Offline after reboot, clock moved forward to Day 6: the word is missed there.
        p = p.play(0, dayMs(6), listOf(k), wrongKeys = setOf(k), trusted = false)
        assertEquals(1, p.unverifiedReviews.size)
        assertTrue(p.stat(k).shortCycle)

        // Network says it is still Day 0 -> the early miss must not count.
        p = p.reconcileWithNetworkTime(dayMs(0) + 3_600_000L)
        assertTrue(p.unverifiedReviews.isEmpty())
        val after = p.stat(k)
        assertEquals(before.last, after.last)
        assertEquals(before.effectiveLastDay(), after.effectiveLastDay())
        assertEquals(before.effectiveDueDay(false), after.effectiveDueDay(false))
        assertEquals(before.streak, after.streak)
        assertEquals(before.effectiveDayStreak(), after.effectiveDayStreak())
        assertEquals(before.shortCycle, after.shortCycle)
        assertEquals(before.hardStreak, after.hardStreak)
        assertEquals(before.mastered, after.mastered)
        assertEquals(before.trouble, after.trouble)
        assertFalse(p.hard(k))
        // Accuracy counts stay.
        assertEquals(1, after.wrong)
    }

    @Test
    fun unverifiedFirstTimeWordRecordedOnFutureDayIsRevertedAndLegitimateMissStays() {
        var p = makePlan()
        val k = "w3"
        // Offline, clock moved forward to Day 5: brand-new word learned and spelled right.
        p = p.play(0, dayMs(5), listOf(k), trusted = false)
        assertEquals(1, p.unverifiedReviews.size)
        assertEquals(planDay(dayMs(5)), p.stat(k).effectiveLastDay())

        // Network says Day 1 -> the future first study must not count toward spacing.
        p = p.reconcileWithNetworkTime(dayMs(1))
        assertTrue(p.unverifiedReviews.isEmpty())
        assertEquals(0L, p.stat(k).last)
        assertNull(p.stat(k).effectiveLastDay())
        assertNull(p.stat(k).effectiveDueDay(false))
        assertFalse(p.stat(k).seenOn(planDay(dayMs(5))))

        // Legitimate unverified miss on the real day (Day 1) stays after sync on Day 2.
        var q = makePlan()
        q = q.play(0, dayMs(0), listOf(k))
        q = q.play(0, dayMs(1), listOf(k), wrongKeys = setOf(k), trusted = false)
        val missedState = q.stat(k)
        assertEquals(planDay(dayMs(2)), missedState.effectiveDueDay(q.hard(k)))
        q = q.reconcileWithNetworkTime(dayMs(2))
        assertTrue(q.unverifiedReviews.isEmpty())
        assertEquals(missedState, q.stat(k))

        // Legitimate unverified first-time word on the real day stays too.
        var f = makePlan()
        f = f.play(0, dayMs(3), listOf("w4"), trusted = false)
        val firstState = f.stat("w4")
        f = f.reconcileWithNetworkTime(dayMs(3) + 3_600_000L)
        assertEquals(firstState, f.stat("w4"))
    }

    @Test
    fun unverifiedReviewFollowedByFutureTamperedReviewRestoresStateAfterLegitimateReview() {
        var p = makePlan()
        val k = "w1"
        p = p.play(0, dayMs(0), listOf(k))
        // Legitimate offline review on Day 1.
        p = p.play(0, dayMs(1), listOf(k), trusted = false)
        val legit = p.stat(k)
        // Then the clock is pushed to Day 9 and the word is reviewed again.
        p = p.play(0, dayMs(9), listOf(k), trusted = false)
        assertEquals(2, p.unverifiedReviews.size)
        p = p.reconcileWithNetworkTime(dayMs(1) + 3_600_000L)
        assertEquals(legit.last, p.stat(k).last)
        assertEquals(legit.effectiveDueDay(false), p.stat(k).effectiveDueDay(false))
        assertEquals(legit.effectiveDayStreak(), p.stat(k).effectiveDayStreak())
    }

}
