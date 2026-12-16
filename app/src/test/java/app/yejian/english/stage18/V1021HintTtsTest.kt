package app.yejian.english.stage18

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.*
import app.yejian.english.ai.config.InMemoryVault
import app.yejian.english.domain.game.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** v1.0.21：提示 −N 每按一次多显示一个字母；读音高亮；游戏读音走配置的语音。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V1021HintTtsTest {
    private fun engine(s: GameSettings = GameSettings(accelerate = false, fallSec = 30f, spawnSec = 5f, maxOnScreen = 2, hintFirst = true)) =
        GameEngine(listOf(GameWord("difficult", "困难", "adj.")), s, 7L).also { it.setViewport(360f * 3, 1500f, 120f, 3f) }
    private fun setScore(e: GameEngine, v: Int) { val f = GameEngine::class.java.getDeclaredField("score"); f.isAccessible = true; f.setInt(e, v) }

    @Test fun hintRevealsOneMoreLetterEachPress() {
        val e = engine(); e.step(0.1)
        val c = e.mostUrgentCard()!!
        assertEquals(1, e.revealedOf(c))
        assertEquals("d _ _ _ _ _ _ _ _", GameText.letterHint("difficult", e.revealedOf(c)))
        assertEquals(GameEngine.HintResult.SCORE, e.buyHintResult())
        setScore(e, 100)
        assertEquals(GameEngine.HintResult.OK, e.buyHintResult()); assertEquals(90, e.score)
        assertEquals("d i _ _ _ _ _ _ _", GameText.letterHint("difficult", e.revealedOf(c)))
        assertEquals(GameEngine.HintResult.OK, e.buyHintResult())
        assertEquals("d i f _ _ _ _ _ _", GameText.letterHint("difficult", e.revealedOf(c)))
        assertEquals(80, e.score)
        repeat(5) { assertEquals(GameEngine.HintResult.OK, e.buyHintResult()) }
        assertEquals(8, e.revealedOf(c)); assertEquals(30, e.score)
        assertEquals(GameEngine.HintResult.MAX, e.buyHintResult()); assertEquals(30, e.score)
        val snap = e.snapshot(SessionMeta())
        assertEquals(8, snap.cards.single().hintShown)
    }

    @Test fun hintWithoutFirstLetterStartsFromFirst() {
        val e = engine(GameSettings(accelerate = false, fallSec = 30f, spawnSec = 5f, maxOnScreen = 2, hintFirst = false)); e.step(0.1)
        setScore(e, 50)
        assertEquals(GameEngine.HintResult.OK, e.buyHintResult())
        assertEquals(1, e.revealedOf(e.mostUrgentCard()!!))
    }

    @Test fun speakHighlightMarksUrgentCard() {
        val e = engine(); e.step(0.1)
        val c = e.mostUrgentCard()!!
        assertEquals(0f, e.spokenGlow(c))
        e.markSpoken(c); assertTrue(e.spokenGlow(c) > 0f)
        repeat(200) { e.step(1.0 / 60) }; assertEquals(0f, e.spokenGlow(c))
    }

    @Test fun gameSpeakGoesThroughConfiguredSpeaker() {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val synthCalls = CopyOnWriteArrayList<String>(); val played = CopyOnWriteArrayList<String>(); val system = CopyOnWriteArrayList<String>()
        val model = TtsModel("https://api.deepseek.com", "k", "tts", "prov", "deepseek", "tide", 2)
        val fake = object : TtsSynthesizer { override suspend fun synthesize(text: String): ByteArray { synthCalls += text; return ByteArray(64) { 1 } } }
        val cache = TtsCache(File(System.getProperty("java.io.tmpdir"), "tts21-" + System.nanoTime()).apply { mkdirs() })
        val speaker = TtsSpeaker(cache, { model }, { true }, playFile = { fl, _ -> played += fl.name }, stopFile = {},
            systemSpeak = { t, _ -> system += t }, systemStop = {}, notify = {}, synthOf = { fake }, policy = RetryPolicy(maxRetries = 0, baseDelayMs = 1))
        val sf = AppState::class.java.getDeclaredField("ttsSpeaker"); sf.isAccessible = true; sf.set(s, speaker)
        val notes = CopyOnWriteArrayList<String>()
        s.speakGame("difficult") { notes += it }
        val t0 = System.currentTimeMillis()
        while (synthCalls.isEmpty() && System.currentTimeMillis() - t0 < 10_000) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(30) }
        Thread.sleep(300); shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("difficult"), synthCalls.toList())
        assertTrue(system.isEmpty()); assertTrue(notes.isEmpty())
        speaker.stop(); runBlocking { speaker.speak("difficult") }
        assertEquals(1, synthCalls.size)
        // 没配置语音：回退系统朗读并反馈
        val unconf = TtsSpeaker(cache, { null }, { true }, playFile = { _, _ -> }, stopFile = {}, systemSpeak = { t, _ -> system += t }, systemStop = {}, notify = {}, synthOf = { fake })
        sf.set(s, unconf)
        s.speakGame("apple") { notes += it }
        val t1 = System.currentTimeMillis()
        while (notes.isEmpty() && System.currentTimeMillis() - t1 < 10_000) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(30) }
        assertEquals(listOf("apple"), system.toList()); assertEquals(listOf("未配置语音，已用系统朗读"), notes.toList())
    }
}
