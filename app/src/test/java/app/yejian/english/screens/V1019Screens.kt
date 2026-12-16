package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.config.*
import app.yejian.english.data.GameImageCodec
import app.yejian.english.domain.game.*
import app.yejian.english.domain.prompts.PromptTask
import app.yejian.english.game.PlayRequest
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

/** v1.0.19 截图（360dp 浅色 / 深色）：配置备份页、导出对话框、导入预览、提示词编辑、游戏（帧率浮层带最长一帧）、结算页。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class V1019Screens {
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
        val dir = File("../screenshots/v1019").apply { mkdirs() }
        File(dir, name + (if (dark) "-dark" else "-light") + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun saveDialog(name: String, dark: Boolean) = save(name, dark)
    private fun content(dark: Boolean, padded: Boolean = false, c: @Composable () -> Unit) {
        rule.setContent { YejianTheme(dark) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) {
            Box(if (padded) Modifier.padding(horizontal = 20.dp) else Modifier) { c() } } } }
        rule.waitForIdle()
    }

    private val book = AiBookData(
        providers = listOf(AiProvider("p_ds", "deepseek", "DeepSeek", "https://api.deepseek.com", listOf("deepseek-flash", "deepseek-v4-pro")),
            AiProvider("p_sf", "siliconflow", "硅基流动", "https://api.siliconflow.cn/v1", listOf("Kolors")),
            AiProvider("p_cu", "openai", "自定义服务", "https://api.example.com:8443/v1", listOf("gpt-image-1", "gpt-4o-mini"))),
        assignments = mapOf("TEXT" to ModelChoice("p_ds", "deepseek-flash"), "IMAGE" to ModelChoice("p_sf", "Kolors")),
        concurrency = mapOf("p_sf|Kolors" to 12))
    private val snap = AiConfigBackup.Snapshot(book, listOf("""{"task":"CONTEXT_SENSE","version":2,"text":"Explain {{target}} in {{sentence}}","builtin":false,"validated":true}""", "active:CONTEXT_SENSE=2"),
        mapOf("provider_key_p_ds" to "sk-1", "provider_key_p_sf" to "sk-2", "provider_key_p_cu" to "sk-3"))

    // ———— 配置备份页（经 AppRoot：设置子页面不显示底部导航） ————
    private fun backupPage(dark: Boolean) {
        val s = state()
        content(dark) { AppRoot(s) }
        rule.onNodeWithText("设置").performClick(); rule.waitForIdle()
        rule.onNodeWithText("配置备份").performScrollTo().performClick(); rule.waitForIdle()
        save("backup-page", dark)
    }
    @Test fun backupPageLight() = backupPage(false)
    @Test fun backupPageDark() = backupPage(true)

    private fun exportDialog(dark: Boolean) {
        content(dark) { ExportConfigDialog(AiConfigBackup.summary(snap), busy = false, error = null, done = null, onDismiss = {}, inline = true, onExport = {}) }
        saveDialog("backup-export-dialog", dark)
    }
    @Test fun exportLight() = exportDialog(false)
    @Test fun exportDark() = exportDialog(true)

    private fun importDialog(dark: Boolean) {
        val text = AiConfigBackup.build(snap, "correct horse", "1.0.19", iterations = 1000).text
        val plan = AiConfigBackup.parse(text)
        val current = AiConfigBackup.Snapshot(AiBookData(providers = listOf(book.providers[0])), emptyList(), emptyMap())
        val pv = AiConfigBackup.preview(plan, current)
        content(dark) { ImportConfigDialog(backupFileName(java.time.LocalDate.of(2026, 12, 16)), pv, busy = false, error = null, done = null, onDismiss = {}, inline = true, onImport = { _, _ -> }) }
        saveDialog("backup-import-preview", dark)
    }
    @Test fun importLight() = importDialog(false)
    @Test fun importDark() = importDialog(true)

    // ———— 提示词编辑 ————
    private fun promptEditor(dark: Boolean) {
        val s = state()
        content(dark) { AppRoot(s) }
        rule.onNodeWithText("设置").performClick(); rule.waitForIdle()
        rule.onNodeWithText("提示词").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText(PromptTask.CONTEXT_SENSE.zh).performScrollTo().performClick(); rule.waitForIdle()
        save("prompt-editor", dark)
    }
    @Test fun promptLight() = promptEditor(false)
    @Test fun promptDark() = promptEditor(true)

    // ———— 游戏（帧率浮层：最长一帧） ————
    private val words = listOf(GameWord("apple", "苹果", "n.", "She ate an apple after lunch.", true), GameWord("river", "河；江", "n.", "", true),
        GameWord("candle", "蜡烛", "n.", "", true), GameWord("ladder", "梯子", "n.", "", false), GameWord("swim", "游泳", "v.", "", true),
        GameWord("along", "沿着", "prep.", "", true), GameWord("umbrella", "雨伞", "n.", "", true), GameWord("bicycle", "自行车", "n.", "", true),
        GameWord("garden", "花园", "n.", "", false), GameWord("bottle", "瓶子", "n.", "", true), GameWord("pencil", "铅笔", "n.", "", true), GameWord("tiger", "老虎", "n.", "", true))
    private fun fakeArt(color: Int, size: Int = 240): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        c.drawColor(0xFFE8E5DF.toInt()); val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        c.drawCircle(size / 2f, size / 2f + 8, size * 0.3f, p); return b
    }
    private fun game(dark: Boolean) {
        val s = state()
        val bitmaps = Array<Bitmap?>(words.size) { i -> if (i % 3 == 1) GameImageCodec.bakeCard(fakeArt(intArrayOf(0xFFC8553D.toInt(), 0xFF4F7C8A.toInt(), 0xFFD9B36A.toInt())[i % 3]), 160, 22f) else null }
        val e = GameEngine(words, GameSettings(accelerate = false, fallSec = 12f, spawnSec = 1.4f, maxOnScreen = 4, imagePct = 100, levelEvery = 20, lives = 3), 11L) { i -> bitmaps[i] != null }
        e.setViewport(720f, 1000f, 88f, 2f)
        repeat(60 * 6) { e.step(1.0 / 60) }
        val f = e.cards.filter { it.active && it.state == GameEngine.CardState.FALLING }.sortedBy { it.seq }
        e.onInput(words[f[0].word].word); repeat(5) { e.step(1.0 / 60) }
        content(dark) { Box(Modifier.fillMaxSize()) {
            GamePlayScreen(s, e, bitmaps, SessionMeta(SessionMeta.MODE_CAMPAIGN, "词单闯关", null, 2), autoRun = false, fakeIme = 250.dp)
            FpsOverlay(Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 8.dp), preview = fpsLabel(60, 60, 0, 2, 17.0, 34.0))
        } }
        save("game-fps-longest", dark)
    }
    @Test fun gameLight() = game(false)
    @Test fun gameDark() = game(true)

    // ———— 结算 ————
    private fun results(dark: Boolean) {
        val s = state(); val l = s.game.saveList("高考核心词", words, 10)
        val r = GameResult(486, 9, 1, 2, 0.75f, 102_000, 2, true, "CLEARED", 6, 1, listOf(GameWord("compare", "比较, 对照", "v."), GameWord("dollar", "美元", "n."), GameWord("famous", "著名的", "a."), words[5]), emptyList())
        val req = PlayRequest(words.take(10), GamePresets.campaign(1, 10), SessionMeta(SessionMeta.MODE_CAMPAIGN, "词单闯关", l.id, 0))
        content(dark) { GameResultsScreen(s, req, r) {} }
        rule.mainClock.advanceTimeBy(4_000); save("game-results", dark)
        rule.onNodeWithText("错词加入闪卡").performScrollTo(); save("game-results-wrong-words", dark)
    }
    @Test fun resultsLight() = results(false)
    @Test fun resultsDark() = results(true)

    // ———— 游戏设置：抽象词也配图 + 开局红心 ————
    private fun hubSettings(dark: Boolean) {
        val s = state(); s.game.updatePrefs { it.copy(startLives = StartLives.INFINITE) }
        content(dark) { AppRoot(s) }
        rule.onNodeWithText("游戏").performClick(); rule.waitForIdle()
        rule.onNodeWithText("开局红心").performScrollTo(); save("game-settings-abstract", dark)
        rule.onNodeWithText("开局红心").performScrollTo(); rule.onNodeWithText("自定义").performScrollTo(); save("game-settings-hearts", dark)
    }
    @Test fun hubSettingsLight() = hubSettings(false)
    @Test fun hubSettingsDark() = hubSettings(true)

    // ———— 游戏中：无限红心 ————
    private fun gameInfinite(dark: Boolean) {
        val s = state()
        val e = GameEngine(words, StartLives.apply(GameSettings(accelerate = false, fallSec = 12f, spawnSec = 1.4f, maxOnScreen = 4, imagePct = 0, levelEvery = 20), StartLives.INFINITE), 11L) { false }
        e.setViewport(720f, 1000f, 88f, 2f); repeat(60 * 5) { e.step(1.0 / 60) }
        content(dark) { GamePlayScreen(s, e, arrayOfNulls(words.size), SessionMeta(SessionMeta.MODE_FREE, "自由模式"), autoRun = false, fakeIme = 250.dp) }
        save("game-hearts-infinite", dark)
    }
    @Test fun gameInfiniteLight() = gameInfinite(false)
    @Test fun gameInfiniteDark() = gameInfinite(true)

    // ———— 自定义提示词 ————
    private fun customPrompt(dark: Boolean) {
        val s = state(); val t = PromptTask.CONTEXT_SENSE
        s.prompts.createPrompt(t, "考试版", fromBuiltin = true)
        val (v, _) = s.prompts.saveAsNewPrompt(t, "精简版", "Explain {{target}} in {{sentence}} in one short line.")
        s.prompts.markTrialResult(t, v!!.version, true); s.prompts.tryActivate(t, v.version)
        content(dark) { AppRoot(s) }
        rule.onNodeWithText("设置").performClick(); rule.waitForIdle()
        rule.onNodeWithText("提示词").performScrollTo().performClick(); rule.waitForIdle()
        save("prompts-list", dark)
        rule.onNodeWithText(t.zh).performScrollTo().performClick(); rule.waitForIdle()
        save("prompt-custom-editor", dark)
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("Explain {{target}} only."); rule.waitForIdle()
        rule.onNodeWithText("缺少必需的变量", substring = true).performScrollTo(); save("prompt-missing-vars", dark)
        rule.onNodeWithText("← 返回").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText(PromptTask.GAME_IMAGE_STYLE.zh).performScrollTo().performClick(); rule.waitForIdle()
        save("prompt-game-style", dark)
    }
    @Test fun customPromptLight() = customPrompt(false)
    @Test fun customPromptDark() = customPrompt(true)
}
