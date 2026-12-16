package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.config.InMemoryVault
import app.yejian.english.domain.game.*
import app.yejian.english.domain.prompts.PromptTask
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

/** v1.0.21 截图（360dp）：生图提示词页（已保存未启用 / 已启用）、游戏里显示 3 个字母的提示。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class V1021Screens {
    @get:Rule val rule = createComposeRule()
    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }
    private fun save(name: String, dark: Boolean) {
        repeat(3) { Thread.sleep(100); shadowOf(Looper.getMainLooper()).idle(); rule.waitForIdle() }
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("../screenshots/v1021").apply { mkdirs() }
        File(dir, name + (if (dark) "-dark" else "-light") + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun content(dark: Boolean, c: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent { YejianTheme(dark) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) {
            Box(Modifier.padding(horizontal = 20.dp)) { c() } } } }
    }
    /** 竖向滚动到节点真正可见（boundsInRoot 非空）再点；performScrollTo 在这页有时不把它带进可视区。 */
    private fun tap(text: String, substring: Boolean = false) {
        val n = rule.onNodeWithText(text, substring = substring)
        runCatching { n.performScrollTo() }; rule.waitForIdle()
        var k = 0
        while (n.fetchSemanticsNode().boundsInRoot.isEmpty && k < 12) {
            val above = n.fetchSemanticsNode().positionInRoot.y < 0
            rule.onRoot().performTouchInput { swipe(start = androidx.compose.ui.geometry.Offset(centerX, if (above) height * 0.3f else height * 0.7f), end = androidx.compose.ui.geometry.Offset(centerX, if (above) height * 0.7f else height * 0.3f), durationMillis = 300) }
            rule.waitForIdle(); k++
        }
        n.performClick(); rule.waitForIdle()
    }
    private val realistic = "Style: ultra-realistic photograph, natural lighting, real textures."

    private fun prompts(dark: Boolean) {
        val s = state(); val t = PromptTask.GAME_IMAGE_STYLE
        val (v, _) = s.prompts.saveAsNewPrompt(t, "写实照片", realistic)
        content(dark) { AppRoot(s) }
        rule.onNodeWithText("设置").performClick(); rule.waitForIdle()
        rule.onNodeWithText("提示词").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText(t.zh).performScrollTo().performClick(); rule.waitForIdle()
        tap("写实照片")
        rule.onNodeWithText("已保存 v" + v!!.version + "，但还没启用", substring = true).assertExists()
        rule.onNodeWithText("当前生效", substring = true).performScrollTo(); save("prompt-style-saved-not-enabled", dark)
        tap("写实照片")
        tap("试运行（替身）")
        tap("启用")
        assertFalse(s.prompts.active(t).builtin)
        rule.onNodeWithText("当前生效：写实照片", substring = true).performScrollTo()
        save("prompt-style-enabled", dark)
    }
    @Test fun promptsLight() = prompts(false)
    @Test fun promptsDark() = prompts(true)

    private fun hint(dark: Boolean) {
        val s = state()
        val words = listOf(GameWord("difficult", "困难", "adj."), GameWord("apple", "苹果", "n."), GameWord("window", "窗户", "n."))
        val e = GameEngine(words, GameSettings(accelerate = false, fallSec = 14f, spawnSec = 2.2f, maxOnScreen = 3, hintFirst = true, imagePct = 0, lives = 3), 5L)
        e.setViewport(720f, 1000f, 88f, 2f)
        repeat(60 * 5) { e.step(1.0 / 60) }
        val f = GameEngine::class.java.getDeclaredField("score"); f.isAccessible = true; f.setInt(e, 100)
        val c = e.mostUrgentCard()!!
        if (e.words[c.word].word != "difficult") { /* 最紧急的卡不是 difficult 时也没关系：截图看最紧急那张 */ }
        repeat(2) { assertEquals(GameEngine.HintResult.OK, e.buyHintResult()) }
        assertEquals(3, e.revealedOf(c))
        rule.setContent { YejianTheme(dark) { GamePlayScreen(s, e, arrayOfNulls(words.size), SessionMeta(SessionMeta.MODE_FREE, "自由模式"), autoRun = false, fakeIme = 250.dp) } }
        save("game-hint-3-letters", dark)
    }
    @Test fun hintLight() = hint(false)
    @Test fun hintDark() = hint(true)
}
