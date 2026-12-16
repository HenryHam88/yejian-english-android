package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.GameImagePipeline
import app.yejian.english.ai.GameImageService
import app.yejian.english.ai.RequestStats
import app.yejian.english.ai.config.*
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.game.GameWord
import app.yejian.english.domain.text.ImportDraft
import app.yejian.english.stage9.V108Test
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
import java.io.ByteArrayOutputStream
import java.io.File

/** v1.0.17：单词配图页的请求统计、预生成面板的请求统计、设置 → 请求统计、闪卡「AI 重点」的「重新生成」（360dp）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1000dp-xhdpi")
class V1017Screens {
    @get:Rule val rule = createComposeRule()

    private fun await(what: String, cond: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!cond()) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout: $what"); Thread.sleep(50) }
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun state(dict: Boolean = false): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        if (dict) await("dict") { s.dictReady.value }
        await("loaded") { s.spaces.value.isNotEmpty() && s.game.loaded.value }
        return s
    }
    private fun png(): ByteArray {
        val b = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888); b.eraseColor(0xFFD9CBB8.toInt())
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
    private fun shoot(name: String, dark: Boolean, settle: Long = 0, content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent { YejianTheme(dark) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) { content() } } }
        rule.waitForIdle()
        if (settle > 0) { val t0 = System.currentTimeMillis(); while (System.currentTimeMillis() - t0 < settle) { Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle(); rule.waitForIdle() } }
        save(name + (if (dark) "-dark" else "-light") + ".png")
    }
    private fun save(file: String) {
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        File("../screenshots").apply { mkdirs() }
        File("../screenshots", file).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private val counts = GameImageService.DrawCounts(requests = 88, ok = 84, failed = 2, retries = 3, charged = 1)

    private fun gallery(dark: Boolean) {
        val s = state()
        listOf(GameWord("apple", "苹果", "n."), GameWord("lead", "带领", "v."), GameWord("keep", "保存", "v."), GameWord("lion", "狮子", "n.")).forEach { s.gameImageCache.put(it, png()) }
        s.game.prep.state.value = GameImagePipeline.State(GameImagePipeline.Stage.DONE, 85, 85, 84, 85, counts = counts, run = 1)
        shoot("v1017-gallery-counts", dark) { Box(Modifier.padding(horizontal = 20.dp)) { GalleryScreen(s) } }
        rule.onNodeWithText("本次预生成（已完成）").assertExists()
        rule.onNodeWithText("可能已扣费 1 张：超时或下载失败，没有自动重画").assertExists()
    }
    @Test fun galleryDark() = gallery(true)
    @Test fun galleryLight() = gallery(false)

    private fun prepPanel(dark: Boolean) {
        val s = state()
        val ds = s.aiBook.addPreset(ProviderPreset.all.first { it.kind == "deepseek" })
        s.aiBook.applyFetched(ds.id, listOf("deepseek-v4-flash" to null)); s.setProviderKey(ds.id, "sk-demo-1234567890abcdef")
        s.aiBook.setAssignment(AiUse.IMAGE, ModelChoice(ds.id, "deepseek-v4-flash")); s.saveAiBook()
        assertTrue(s.gameImageConfigured())
        val ws = (1..6).map { GameWord("noun$it", "名$it", "n.") }
        ws.take(4).forEach { s.gameImageCache.put(it, png()) }
        s.game.prep.state.value = GameImagePipeline.State(GameImagePipeline.Stage.DRAW, 6, 6, 4, 6, counts = GameImageService.DrawCounts(5, 4, 0, 1, 0), run = 1)
        shoot("v1017-prep-panel", dark, settle = 600) { Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) { ImagePrepPanel(s, ws) } }
        rule.onNodeWithText("已有图 4 / 6 个词").assertExists()
    }
    @Test fun prepPanelDark() = prepPanel(true)
    @Test fun prepPanelLight() = prepPanel(false)

    private fun requests(dark: Boolean) {
        state()
        RequestStats.persist = {}; RequestStats.clear()
        repeat(212) { RequestStats.add("deepseek-v4-flash", "api.deepseek.com") }
        repeat(87) { RequestStats.add("gpt-image-2", "img.example.com") }
        repeat(6) { RequestStats.add("（tts）", "api.deepseek.com") }
        shoot("v1017-request-stats", dark) { Box(Modifier.padding(horizontal = 20.dp)) { RequestStatsPage {} } }
        rule.onAllNodesWithText("305").assertCountEquals(2)
        rule.onNodeWithText("今天 212").assertExists(); rule.onNodeWithText("累计 87").assertExists()
        RequestStats.clear()
    }
    @Test fun requestStatsDark() = requests(true)
    @Test fun requestStatsLight() = requests(false)

    private fun focus(dark: Boolean) {
        val s = state(dict = true)
        val ds = s.aiBook.addPreset(ProviderPreset.all.first { it.kind == "deepseek" })
        s.aiBook.applyFetched(ds.id, listOf("deepseek-v4-flash" to null)); s.setProviderKey(ds.id, "sk-demo-1234567890abcdef")
        s.aiBook.setAssignment(AiUse.TEXT, ModelChoice(ds.id, "deepseek-v4-flash")); s.saveAiBook()
        val a: Article = s.importArticle(ImportDraft("", "", V108Test.SEASON_TITLE, V108Test.SEASON, 0)).also { shadowOf(Looper.getMainLooper()).idle() }
        val base = s.candidateGen.generate(a.id, a.current)
        val picks = base.map { it.point.headword }.distinct().filter { it in setOf("undoubtedly", "harvest", "pumpkin", "grateful", "peaceful", "countryside", "gradually", "crops") }
        s.focusCache.preload(mapOf(s.focusKey(a.id, a.current.versionNo, base, a.current.fullText) to picks))
        shoot("v1017-ai-focus", dark, settle = 300) { CardsTab(s, a, 20.dp) }
        rule.onNode(hasText("AI 重点") and hasClickAction() and androidx.compose.ui.test.isSelectable()).performClick(); rule.waitForIdle()
        save("v1017-ai-focus" + (if (dark) "-dark" else "-light") + ".png")
        rule.onNodeWithText("重新生成").assertExists()
    }
    @Test fun focusDark() = focus(true)
    @Test fun focusLight() = focus(false)
}
