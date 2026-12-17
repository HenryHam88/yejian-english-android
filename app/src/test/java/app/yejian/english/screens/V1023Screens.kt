package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.config.InMemoryVault
import app.yejian.english.domain.game.GameEngine
import app.yejian.english.domain.game.GameSettings
import app.yejian.english.domain.game.GameWord
import app.yejian.english.domain.text.ImportDraft
import app.yejian.english.ui.AppRoot
import app.yejian.english.ui.game.GamePlayScreen
import app.yejian.english.domain.game.SessionMeta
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

/** v1.0.23 全界面新视觉截图验收（412dp 浅色/深色）：五页 + 阅读页 + 游戏内。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
class V1023Screens {
    @get:Rule val rule = createComposeRule()

    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }

    private fun seed(s: AppState) {
        s.importArticle(ImportDraft("", "", "The Benefits of Reading Every Day",
            listOf("Reading a little every day builds a strong vocabulary over time.",
                "It also helps you think clearly and write with confidence."), 0))
        s.importArticle(ImportDraft("", "", "The Importance of Lifelong Learning",
            listOf("In today's rapidly changing world, lifelong learning has become more important than ever before.",
                "People who keep learning adapt faster and stay curious about the world around them.",
                "A small daily habit, repeated for years, quietly changes what you are able to do."), 0))
        val words = listOf("apple" to "苹果", "window" to "窗户", "difficult" to "困难", "journey" to "旅程",
            "morning" to "早晨", "garden" to "花园", "picture" to "图画", "teacher" to "老师",
            "weather" to "天气", "library" to "图书馆", "mountain" to "山", "river" to "河流",
            "friend" to "朋友", "school" to "学校", "family" to "家庭", "market" to "市场",
            "bridge" to "桥", "village" to "村庄", "season" to "季节", "autumn" to "秋天",
            "winter" to "冬天", "summer" to "夏天", "spring" to "春天", "evening" to "傍晚",
            "kitchen" to "厨房", "bedroom" to "卧室", "station" to "车站", "airport" to "机场",
            "museum" to "博物馆", "hospital" to "医院").map { GameWord(it.first, it.second, "n.") }
        s.game.saveList("初中 1", words, 10)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun save(name: String, dark: Boolean) {
        repeat(3) { Thread.sleep(120); shadowOf(Looper.getMainLooper()).idle(); rule.waitForIdle() }
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        assertTrue("截图不应为空白: $name", bmp.width > 0 && bmp.height > 0)
        val dir = File("../screenshots/v1023").apply { mkdirs() }
        File(dir, name + (if (dark) "-dark" else "-light") + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun exists(text: String) =
        assertTrue("应存在文案: $text", rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty())

    private fun fivePages(dark: Boolean) {
        val s = state(); seed(s)
        rule.setContent { YejianTheme(dark) { AppRoot(s) } }
        rule.waitForIdle()
        exists("继续上次"); exists("导入新文章"); save("today", dark)
        rule.onAllNodesWithText("文章").onLast().performClick(); rule.waitForIdle()
        exists("新建空间"); exists("学习空间"); save("articles", dark)
        rule.onAllNodesWithText("词库").onLast().performClick(); rule.waitForIdle()
        exists("导入词表"); exists("考试词库"); save("vocab", dark)
        rule.onAllNodesWithText("游戏").onLast().performClick(); rule.waitForIdle()
        exists("词单闯关"); exists("自由模式"); save("game-hub", dark)
        rule.onAllNodesWithText("设置").onLast().performClick(); rule.waitForIdle()
        exists("外观主题"); exists("AI 模型"); save("settings", dark)
    }
    @Test fun fivePagesLight() = fivePages(false)
    @Test fun fivePagesDark() = fivePages(true)

    private fun reader(dark: Boolean) {
        val s = state(); seed(s)
        rule.setContent { YejianTheme(dark) { AppRoot(s) } }
        rule.waitForIdle()
        rule.onNodeWithText("The Importance of Lifelong Learning").performClick(); rule.waitForIdle()
        exists("阅读"); exists("闪卡"); save("reader", dark)
    }
    @Test fun readerLight() = reader(false)
    @Test fun readerDark() = reader(true)

    private fun gameplay(dark: Boolean) {
        val s = state()
        val words = listOf(GameWord("difficult", "困难", "adj."), GameWord("apple", "苹果", "n."), GameWord("window", "窗户", "n."))
        val e = GameEngine(words, GameSettings(accelerate = false, fallSec = 14f, spawnSec = 2.2f, maxOnScreen = 3, hintFirst = true, imagePct = 0, lives = 3), 5L)
        e.setViewport(824f, 1200f, 88f, 2f)
        repeat(60 * 5) { e.step(1.0 / 60) }
        val f = GameEngine::class.java.getDeclaredField("score"); f.isAccessible = true; f.setInt(e, 120)
        rule.setContent { YejianTheme(dark) { GamePlayScreen(s, e, arrayOfNulls(words.size), SessionMeta(SessionMeta.MODE_FREE, "自由模式"), autoRun = false, fakeIme = 250.dp) } }
        save("gameplay", dark)
    }
    @Test fun gameplayLight() = gameplay(false)
    @Test fun gameplayDark() = gameplay(true)
}
