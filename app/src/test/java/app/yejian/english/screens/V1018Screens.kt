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
import app.yejian.english.ai.config.*
import app.yejian.english.domain.game.*
import app.yejian.english.game.GameScreen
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

/** v1.0.18：选词页「随机抽」、随机抽对话框、设置 → 随机抽记忆（360dp 浅色 / 深色）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1000dp-xhdpi")
class V1018Screens {
    @get:Rule val rule = createComposeRule()

    private val words = (1..40).map { GameWord("word" + it, "释义" + it, "n.", "", it % 4 != 0) }

    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }
    private fun save(name: String) {
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        File("../screenshots").apply { mkdirs() }
        File("../screenshots", name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun settle(ms: Long = 400) { val t0 = System.currentTimeMillis(); while (System.currentTimeMillis() - t0 < ms) { Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle(); rule.waitForIdle() } }

    private fun picker(dark: Boolean) {
        val s = state(); val l = s.game.saveList("初中词", words, 10)
        s.game.setDrawPrefs(DrawPrefs(reviewPct = 0, excludeSaved = false))
        s.game.go(GameScreen.Picker("list", listId = l.id))
        rule.setContent { YejianTheme(dark) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) { Box(Modifier.padding(horizontal = 20.dp)) { GameTab(s) } } } }
        rule.waitUntil(30_000) { rule.onAllNodesWithText("加载中", substring = true).fetchSemanticsNodes().isEmpty() }

        rule.waitUntil(30_000) { rule.onAllNodesWithText("加载中", substring = true).fetchSemanticsNodes().isEmpty() }
        settle()
        rule.onNodeWithText("清空").performClick(); settle()
        val tag = if (dark) "-dark" else "-light"
        save("v1018-picker" + tag + ".png")
        rule.onNodeWithText("随机抽").performClick(); settle()
        rule.waitUntil(15_000) { rule.onAllNodesWithText("本次可抽 20 / 20", substring = true).fetchSemanticsNodes().isNotEmpty() }
        save("v1018-draw-dialog" + tag + ".png")
        rule.onNodeWithText("抽取").performClick(); settle(800)
        save("v1018-picker-drawn" + tag + ".png")
        rule.onNodeWithText("新词 20", substring = true).assertExists()
        assertEquals(20, WordDraw.shared(s.game.decks()).drawn.size)
        rule.onNodeWithText("撤销上次抽取").performClick(); settle()
        assertTrue(WordDraw.shared(s.game.decks()).drawn.isEmpty())
        rule.onNodeWithText("已选 0 /", substring = true).assertExists()
    }
    @Test fun pickerDark() = picker(true)
    @Test fun pickerLight() = picker(false)

    private fun settings(dark: Boolean) {
        val s = state()
        val now = System.currentTimeMillis()
        listOf("初中" to 1803, "高中" to 3600, "生词本 + 雅思" to 420).forEachIndexed { i, (label, n) ->
            val ids = (1..n).map { "w" + it }
            var d = WordDraw.sync(null, "src" + i, label, ids, 5L + i, now)
            d = d.copy(drawn = d.order.take(60 * (i + 1)).toSet(), cycle = if (i == 2) 1 else 0)
            s.game.saveDeck(d)
        }
        rule.setContent { YejianTheme(dark) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) { Box(Modifier.padding(horizontal = 20.dp)) { DrawMemoryPage(s) {} } } } }
        settle()
        save("v1018-draw-memory" + (if (dark) "-dark" else "-light") + ".png")
        rule.onNodeWithText("全部清零重新洗牌").assertExists()
    }
    @Test fun settingsDark() = settings(true)
    @Test fun settingsLight() = settings(false)
}
