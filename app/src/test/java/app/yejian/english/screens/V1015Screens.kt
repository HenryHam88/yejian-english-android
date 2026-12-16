package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.GameImagePipeline
import app.yejian.english.ai.GameImageService
import app.yejian.english.ai.TtsModel
import app.yejian.english.ai.config.*
import app.yejian.english.domain.game.*
import app.yejian.english.ui.*
import app.yejian.english.ui.game.*
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.YejianTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** v1.0.15：检测 / 画图进度、带释义的出图提示、语音配置、语音缓存页（360dp，JVM 渲染）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1000dp-xhdpi")
class V1015Screens {
    @get:Rule val rule = createComposeRule()

    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }
    private fun save(name: String, dark: Boolean) {
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("../screenshots").apply { mkdirs() }
        File(dir, name + (if (dark) "-dark" else "-light") + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun shoot(name: String, dark: Boolean, content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent { YejianTheme(dark) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) { content() } } }
        save(name, dark)
    }

    private fun prep(dark: Boolean) {
        val fails = listOf(GameImageService.Failure("k1", "thunder", "模型拒绝生成（内容审核）"), GameImageService.Failure("k2", "orbit", "HTTP 503：服务繁忙，已重试 4 次"))
        val ws = listOf(GameWord("thunder", "雷", "n."), GameWord("orbit", "轨道", "n."))
        shoot("v1015-pregame-progress", dark) { PrepScreen(GameImagePipeline.State(GameImagePipeline.Stage.DRAW, 30, 30, 12, 22, checkError = null, failures = fails, words = ws), fails, waiting = false, {}, {}, {}) }
    }
    @Test fun prepDark() = prep(true)
    @Test fun prepLight() = prep(false)
    private fun checking(dark: Boolean) {
        val ws = listOf(GameWord("thunder", "雷", "n."))
        shoot("v1015-pregame-checking", dark) { PrepScreen(GameImagePipeline.State(GameImagePipeline.Stage.CHECK, 14, 30, 3, 6, words = ws), emptyList(), waiting = false, {}, {}, {}) }
    }
    @Test fun checkingDark() = checking(true)
    @Test fun checkingLight() = checking(false)

    private fun panel(dark: Boolean) {
        val s = state()
        val ds = s.aiBook.addPreset(ProviderPreset.all.first { it.kind == "deepseek" }); s.aiBook.applyFetched(ds.id, listOf("deepseek-v4-flash" to null)); s.setProviderKey(ds.id, "sk-demo-1234567890abcdef")
        s.aiBook.setAssignment(AiUse.IMAGE, ModelChoice(ds.id, "deepseek-v4-flash")); s.saveAiBook()
        val words = listOf("apple", "river", "freedom", "quickly", "candle", "garden").map { GameWord(it, if (it == "apple") "苹果" else "释义", "n.") }
        val st = s.game.prep.state
        st.value = GameImagePipeline.State(GameImagePipeline.Stage.CHECK, 18, 30, 4, 9,
            notDepictable = listOf(DepictVerdict("a", "freedom", false, "抽象概念，难以画出", true, "自由"), DepictVerdict("b", "quickly", false, "副词，没有具体形象", false, "快地")),
            checkError = "检测超时（30 秒没返回），这部分按词性规则判断", words = words, run = 1)
        shoot("v1015-levelmap-panel", dark) { Box(Modifier.padding(horizontal = 20.dp)) { ImagePrepPanel(s, words) } }
    }
    @Test fun panelDark() = panel(true)
    @Test fun panelLight() = panel(false)

    private fun notice(dark: Boolean) {
        val v = listOf(DepictVerdict("a", "freedom", false, "抽象概念，难以画出", true, "自由"), DepictVerdict("b", "quickly", false, "副词，没有具体形象", false, "快地"),
            DepictVerdict("c", "although", false, "连词，没有具体形象", false, "虽然"), DepictVerdict("d", "importance", false, "抽象名词，难以画出", false, "重要性"))
        shoot("v1015-depict-notice", dark) { DepictNotice(v, "检测超时（30 秒没返回），这部分按词性规则判断", {}, {}, {}) }
    }
    @Test fun noticeDark() = notice(true)
    @Test fun noticeLight() = notice(false)

    private fun voice(dark: Boolean) {
        val s = state()
        val ds = s.aiBook.addPreset(ProviderPreset.all.first { it.kind == "deepseek" }); s.aiBook.applyFetched(ds.id, listOf("deepseek-v4-flash" to null)); s.setProviderKey(ds.id, "sk-demo-1234567890abcdef")
        s.aiBook.setAssignment(AiUse.TTS, ModelChoice(ds.id, "deepseek-v4-flash")); s.saveAiBook()
        shoot("v1015-voice-config", dark) { SettingsScreen(s) }
        rule.onNodeWithText("AI 模型").performClick(); rule.waitForIdle()
        rule.onNodeWithText("朗读与识别", substring = true).performScrollTo(); save("v1015-voice-config", dark)
    }
    @Test fun voiceDark() = voice(true)
    @Test fun voiceLight() = voice(false)

    private fun cache(dark: Boolean) {
        val s = state()
        s.ttsCache.put("apple", TtsModel("https://api.deepseek.com", "k", "tts", "p", "deepseek", "stella", 1), ByteArray(48_000))
        s.ttsCache.put("river", TtsModel("https://api.deepseek.com", "k", "tts", "p", "deepseek", "stella", 1), ByteArray(36_000))
        shoot("v1015-voice-cache", dark) { SettingsScreen(s) }
        rule.onNodeWithText("语音").performScrollTo().performClick(); rule.waitForIdle()
        save("v1015-voice-cache", dark)
    }
    @Test fun cacheDark() = cache(true)
    @Test fun cacheLight() = cache(false)
}
