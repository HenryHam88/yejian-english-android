package app.yejian.english

import app.yejian.english.domain.game.*
import org.junit.Assert.*
import org.junit.Test

class Review25RefreshTest {
    @Test fun sameFallAndScoreAcrossRefreshRates() {
        var reference: Int? = null
        for (hz in listOf(60, 90, 120, 144, 165)) {
            val rules = GamePresets.campaign(1, 5).copy(fallSec = 10f, maxOnScreen = 1,
                timer = TimerMode.COUNTDOWN, countdownSec = 30)
            val e = GameEngine(listOf(GameWord("apple", "苹果")), rules)
            e.step(0.0)
            repeat(hz) { e.step(1.0 / hz) }
            val card = e.cards.first { it.active }
            e.paused = true
            repeat(hz) { e.step(1.0 / hz) }
            assertEquals(1.0, e.simT, 0.00001)
            assertFalse(e.onInput("apple"))
            e.paused = false
            repeat(hz) { e.step(1.0 / hz) }
            assertEquals(28.0, e.timeLeft, 0.00001)
            assertEquals(0.2f, e.progress(card), 0.0001f)
            assertTrue(e.onInput("apple"))
            assertEquals(reference ?: e.score, e.score)
            reference = e.score
        }
    }
}
