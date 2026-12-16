package app.yejian.english.screens

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.config.*
import app.yejian.english.domain.game.*
import app.yejian.english.game.PlayRequest
import app.yejian.english.ui.AppRoot
import app.yejian.english.ui.theme.YejianTheme
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList

/** v1.0.21 端到端：真实游戏界面里点「提示 −N」和「读音」（读音走配置的语音服务，MockWebServer）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class V1021GameE2ETest {
    @get:Rule val rule = createComposeRule()
    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }
    private fun idle() { shadowOf(Looper.getMainLooper()).idle(); rule.waitForIdle() }
    private fun waitFor(what: String, ms: Long = 20_000, cond: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!cond()) { idle(); Thread.sleep(40); if (System.currentTimeMillis() - t0 > ms) fail("timeout: " + what) }
    }
    private val words = listOf(GameWord("difficult", "困难", "adj."), GameWord("apple", "苹果", "n."), GameWord("window", "窗户", "n."))
    private fun setScore(e: GameEngine, v: Int) { val f = GameEngine::class.java.getDeclaredField("score"); f.isAccessible = true; f.setInt(e, v) }

    /** 走真实开局流程：playing → GamePlayRoute → 游戏画面。返回引擎。 */
    private fun startGame(s: AppState): GameEngine {
        s.game.playing.value = PlayRequest(words, GameSettings(accelerate = false, fallSec = 60f, spawnSec = 0.3f, maxOnScreen = 3, hintFirst = true, imagePct = 0, buyHint = true, hintSpeak = true), SessionMeta(SessionMeta.MODE_FREE, "自由模式"))
        rule.setContent { YejianTheme(false) { AppRoot(s) } }
        waitFor("游戏画面") { rule.onAllNodesWithText("读音").fetchSemanticsNodes().isNotEmpty() }
        // 取引擎：从 GamePlayRoute 不好拿，改为等卡片出现后由快照不可用，所以用反射找
        return engineOf()
    }
    private var holder: Any? = null
    private fun engineOf(): GameEngine {
        // GamePlayRoute 内部 remember 的引擎：从 Compose 树拿不到，改用 GameCenter 会话？这里直接扫描 holder
        return holder as GameEngine
    }

    @Test fun hintButtonRevealsAndGivesFeedback() {
        val s = state()
        val e = GameEngine(words, GameSettings(accelerate = false, fallSec = 60f, spawnSec = 0.3f, maxOnScreen = 3, hintFirst = true, imagePct = 0), 3L)
        e.setViewport(720f, 1000f, 88f, 2f); repeat(120) { e.step(1.0 / 60) }
        rule.setContent { YejianTheme(false) { app.yejian.english.ui.game.GamePlayScreen(s, e, arrayOfNulls(words.size), SessionMeta(SessionMeta.MODE_FREE, "自由模式"), autoRun = false) } }
        idle()
        val c = e.mostUrgentCard()!!
        assertEquals(1, e.revealedOf(c))
        tapText("提示 −10")
        rule.onNodeWithText("分数不够").assertExists()
        assertEquals(1, e.revealedOf(c))
        setScore(e, 100)
        var prev = e.revealedOf(c); var prevScore = e.score
        repeat(2) {
            tapText("提示 −10")
            assertEquals(prev + 1, e.revealedOf(c)); assertEquals(prevScore - 10, e.score)
            prev = e.revealedOf(c); prevScore = e.score
        }
        assertEquals(3, e.revealedOf(c)); assertEquals(80, e.score)
        assertEquals(0, rule.onAllNodesWithText("分数不够").fetchSemanticsNodes().size)
    }
    private fun tapText(t: String) { rule.onNodeWithText(t).performClick(); idle() }

    private fun ttsServer(fail: Boolean, hits: CopyOnWriteArrayList<String>): MockWebServer {
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse {
            hits += request.url.encodedPath + " " + request.body?.utf8().orEmpty()
            if (fail) return MockResponse.Builder().code(503).body("{\"error\":\"busy\"}").build()
            // 简单 wav
            val pcm = ByteArray(3200); val out = java.io.ByteArrayOutputStream(); val d = java.io.DataOutputStream(out)
            fun le32(v: Int) { d.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())) }
            fun le16(v: Int) { d.write(byteArrayOf(v.toByte(), (v shr 8).toByte())) }
            d.writeBytes("RIFF"); le32(36 + pcm.size); d.writeBytes("WAVE"); d.writeBytes("fmt "); le32(16); le16(1); le16(1); le32(16000); le32(32000); le16(2); le16(16); d.writeBytes("data"); le32(pcm.size); d.write(pcm)
            return MockResponse.Builder().addHeader("Content-Type", "audio/wav").body(Buffer().write(out.toByteArray())).build()
        } }
        srv.start(); return srv
    }

    private fun speakCase(fail: Boolean) {
        val s = state()
        val hits = CopyOnWriteArrayList<String>()
        val srv = ttsServer(fail, hits)
        val p = s.aiBook.addPreset(ProviderPreset.all.first { it.kind == "deepseek" }, baseUrl = srv.url("/").toString())
        s.aiBook.applyFetched(p.id, listOf("tts" to null)); s.setProviderKey(p.id, "sk-test")
        s.aiBook.setAssignment(AiUse.TTS, ModelChoice(p.id, "tts")); s.saveAiBook()
        voiceSvc(s, srv.url("/").toString())
        val e = GameEngine(words, GameSettings(accelerate = false, fallSec = 60f, spawnSec = 0.3f, maxOnScreen = 3, hintFirst = true, imagePct = 0), 3L)
        e.setViewport(720f, 1000f, 88f, 2f); repeat(120) { e.step(1.0 / 60) }
        rule.setContent { YejianTheme(false) { app.yejian.english.ui.game.GamePlayScreen(s, e, arrayOfNulls(words.size), SessionMeta(SessionMeta.MODE_FREE, "自由模式"), autoRun = false) } }
        idle()
        val urgent = e.words[e.mostUrgentCard()!!.word].word
        tapText("读音")
        waitFor("语音请求") { hits.isNotEmpty() }
        assertTrue(hits[0], hits[0].contains("/v1/tools/tts"))
        assertTrue(hits[0], hits[0].contains("\"" + urgent + "\""))
        assertTrue("被读的卡应高亮", e.spokenGlow(e.mostUrgentCard()!!) > 0f)
        if (fail) waitFor("失败反馈") { rule.onAllNodesWithText("语音服务失败，已用系统朗读").fetchSemanticsNodes().isNotEmpty() }
        srv.close()
    }
    @Test fun speakUsesConfiguredService() = speakCase(false)
    @Test fun speakFallsBackWhenServiceFails() = speakCase(true)

    /** v1.0.22：语音页自己的服务列表 */
    private fun voiceSvc(s: AppState, base: String, deepseek: Boolean = true, asr: Boolean = false) {
        val v = app.yejian.english.ai.VoiceService((if (asr) "va_" else "vt_") + System.nanoTime(), if (deepseek) "deepseek" else "openai", if (deepseek) "DeepSeek" else "自定义", base, if (deepseek) "" else "tts-1")
        s.setVoiceKey(v, "sk-test")
        val p = s.ttsPrefs.value.copy(voiceMigrated = true)
        s.setTtsPrefs(if (asr) p.copy(asrServices = p.asrServices + v, asrServiceId = v.id) else p.copy(ttsServices = p.ttsServices + v, ttsServiceId = v.id, service = if (deepseek) "deepseek" else "openai"))
    }
}
