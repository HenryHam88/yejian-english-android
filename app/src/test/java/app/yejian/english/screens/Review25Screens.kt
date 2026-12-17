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
import app.yejian.english.domain.prompts.*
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

/** 配图库、关卡和结果页的窄屏验收。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class Review25Screens {
    @get:Rule val rule = createComposeRule()

    private val words = listOf(GameWord("apple", "苹果"), GameWord("apply", "申请"), GameWord("develop", "发展"), GameWord("book", "书"), GameWord("banana", "香蕉"), GameWord("internationalization", "国际化"))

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

    private fun render(dark: Boolean, content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent { YejianTheme(dark) {
            androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) {
                Box(Modifier.padding(horizontal = 20.dp)) { content() }
            }
        } }
        settle()
    }

    @Test fun picturePresetsAreSeparateAndReversible() {
        val s = state()
        val pc = s.prompts
        render(false) { PromptsScreen(s) {} }
        fun tap(label: String) { rule.onNodeWithText(label).performScrollTo().performClick() }
        tap("生图提示词")
        tap("写实摄影")
        assertTrue(pc.active(PromptTask.GAME_IMAGE_STYLE).builtin)
        save("review25-photo.png")
        tap("使用「写实摄影」")
        assertTrue(pc.active(PromptTask.GAME_IMAGE_STYLE).text.contains("photograph"))
        tap("← 返回")
        tap("出图检测")
        tap("稳妥识别")
        tap("使用「稳妥识别」")
        save("review25-detect.png")
        assertFalse(pc.active(PromptTask.GAME_DETECT).builtin)
        tap("恢复原版")
        assertTrue(pc.active(PromptTask.GAME_DETECT).builtin)
        assertFalse(pc.active(PromptTask.GAME_IMAGE_STYLE).builtin)
    }

    @Test fun switchOutsideMapControlsNumberedNode() {
        val s = state()
        val list = s.game.saveList("测试", words, 5)
        s.game.setPrefs(GamePrefs(difficulty = Difficulty.CUSTOM))
        s.game.go(GameScreen.Map(list.id))
        val settings = androidx.compose.runtime.mutableStateOf(true)
        render(false) { if (settings.value) SettingsScreen(s) else GameTab(s) }
        rule.onNodeWithText("闯关前显示单词").performScrollTo().performClick()
        rule.onNodeWithText("仅首次显示").assertDoesNotExist()
        save("review25-switch.png")
        val saved = GameKv.decPrefs(GameKv.encPrefs(s.game.prefs.value))
        assertEquals(EntryMode.DIRECT, saved.entry)
        assertEquals(Difficulty.CUSTOM, saved.difficulty)
        rule.runOnIdle { settings.value = false }
        rule.onNodeWithText("1").performClick()
        rule.onNodeWithText("apple").assertDoesNotExist()
        assertEquals(5, s.game.playing.value!!.words.size)
        rule.runOnIdle {
            s.game.playing.value = null
            s.game.go(GameScreen.Map(list.id))
            settings.value = true
        }
        rule.onNodeWithText("闯关前显示单词").performScrollTo().performClick()
        assertEquals(EntryMode.ALWAYS, s.game.prefs.value.entry)
        rule.runOnIdle { settings.value = false }
        rule.onNodeWithText("1").performClick()
        rule.onNodeWithText("apple").assertExists()
        assertNull(s.game.playing.value)
    }

    @Test fun mapToStudyAndPlay() {
        val s = state()
        val list = s.game.saveList("初中词", words, 5)
        s.game.setPrefs(GamePrefs())
        s.game.go(GameScreen.Map(list.id))
        render(false) { GameTab(s) }
        save("review25-map.png")
        rule.onNodeWithText("调整").performClick()
        rule.onNodeWithText("自定义").performClick()
        settle()
        rule.onNode(isDialog()).captureToImage().asAndroidBitmap().let { bmp ->
            File("../screenshots").apply { mkdirs() }.resolve("review25-difficulty.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        rule.onNodeWithText("轻松").performClick()
        rule.onNodeWithText("保存").performClick()
        rule.onNodeWithText("开始第 1 关").performClick()
        settle()
        save("review25-preview.png")
        rule.onNodeWithText("预习单词").performClick()
        rule.onNodeWithText("隐藏英文").performClick()
        rule.onNodeWithText("显示答案").performClick()
        rule.onNodeWithText("下一个").performClick()
        settle()
        save("review25-card.png")
        assertTrue(s.game.history.value.isEmpty())
        rule.onNodeWithText("开始闯关").performClick()
        assertEquals(19f, s.game.playing.value!!.settings.fallSec, 0.01f)
        assertEquals(5, s.game.playing.value!!.words.size)
    }

    @Test fun searchAndSelect() {
        val s = state()
        val b = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        words.forEachIndexed { i, w ->
            b.eraseColor(0xFFA4BEA0.toInt() + i * 780)
            val bytes = java.io.ByteArrayOutputStream()
            b.compress(Bitmap.CompressFormat.PNG, 100, bytes)
            s.gameImageCache.putStored(w, bytes.toByteArray())
        }
        render(true) { GalleryScreen(s) }
        val search = rule.onNode(hasSetTextAction())
        search.performTextInput("APP")
        rule.onNodeWithText("apple").assertExists()
        rule.onNodeWithText("apply").assertExists()
        rule.onNodeWithText("banana").assertDoesNotExist()
        save("review25-gallery.png")
        search.performTextReplacement("苹果")
        rule.onNodeWithText("多选").performClick()
        rule.onNodeWithText("全选结果").performClick()
        rule.onNodeWithText("已选 1 / 1").assertExists()
        rule.onNodeWithText("更多").performClick()
        rule.onNodeWithText("删除所选").performClick()
        rule.onNodeWithText("删除 1 张配图？").assertExists()
        rule.onNode(hasText("取消") and hasAnyAncestor(isDialog())).performClick()
        assertNotNull(s.gameImageCache.get(words.first().key))
    }

    private fun finish(dark: Boolean, won: Boolean) {
        val s = state()
        val list = s.game.saveList("初中词", words, 5)
        val req = app.yejian.english.game.PlayRequest(words.take(5), GamePresets.campaign(1, 5),
            SessionMeta(SessionMeta.MODE_CAMPAIGN, "词单闯关", list.id))
        val bad = words[2]
        val missed = if (won) 0 else 3
        val correct = if (won) 5 else 3
        val outcomes = req.words.take(if (won) 5 else 4).map {
            WordOutcome(it.key, it.word, if (it == bad && !won) 0 else 1, if (it == bad) missed + 1 else 0)
        }
        val r = GameResult(123, correct, missed, 1, correct.toFloat() / (correct + missed + 1), 33000,
            if (won) 2 else 0, won, if (won) "CLEARED" else "FAILED", 3, 1,
            listOf(bad), outcomes,
            mapOf(bad.key to Mistake("develp", 1)))
        s.game.recordResult(req.meta, r)
        render(dark) { GameResultsScreen(s, req, r) {} }
        save("review25-results-" + (if (won) "win" else "fail") + ".png")
        if (won) {
            rule.onNodeWithText("下一关").performClick()
            assertEquals(GameScreen.Preview(list.id, 1), s.game.screen.value)
        } else {
            rule.onNodeWithText("漏写了 o", substring = true).assertExists()
            rule.onNodeWithText("只练错词").performClick()
            val request = s.game.playing.value!!
            assertTrue(request.settings.infiniteLives)
            assertEquals(SessionMeta.MODE_WRONG, request.meta.mode)
            assertEquals(listOf(bad), request.words)
        }
    }
    @Test fun practiceReturnsToSameLevel() {
        val s = state()
        val list = s.game.saveList("复习", words, 5)
        val req = app.yejian.english.game.PlayRequest(words.takeLast(1), mistakeSettings(GameSettings()),
            SessionMeta(SessionMeta.MODE_WRONG, "错词练习", list.id, 1))
        val r = GameResult(20, 1, 0, 0, 1f, 2000, 3, true, "CLEARED", 1, 1,
            emptyList(), listOf(WordOutcome(words.last().key, words.last().word, 1, 0)))
        s.game.recordResult(req.meta, r)
        assertTrue(s.game.progressOf(list.id).stars.isEmpty())
        render(false) { GameResultsScreen(s, req, r) {} }
        rule.onNodeWithText("回原关挑战").performClick()
        assertEquals(SessionMeta.MODE_CAMPAIGN, s.game.playing.value!!.meta.mode)
        assertEquals(1, s.game.playing.value!!.meta.levelIndex)
        assertEquals(1, s.game.playing.value!!.words.size)
    }

    @Test fun failed() = finish(true, false)
    @Test fun cleared() = finish(false, true)
}
