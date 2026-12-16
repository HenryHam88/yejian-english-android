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
import app.yejian.english.ai.TranslationChecker
import app.yejian.english.ai.TranslationGrading
import app.yejian.english.ai.config.*
import app.yejian.english.domain.ai.RawCritique
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.text.ImportDraft
import app.yejian.english.domain.translation.DraftKey
import app.yejian.english.domain.translation.Granularity
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.YejianTheme
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** v1.0.13：「翻译」页真实批改的 360dp 截图（误译结果 / 批改中 / 没配置模型）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1000dp-xhdpi")
class V1013Screens {
    @get:Rule val rule = createComposeRule()
    private val p1 = "In today's rapidly changing world, lifelong learning has become more important than ever before. New skills keep appearing every year."
    private val p2 = "Many adults now return to study in their spare time."

    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty()) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }
    private fun configure(s: AppState, baseUrl: String? = null) {
        val ds = s.aiBook.addPreset(ProviderPreset.all.first { it.kind == "deepseek" }, baseUrl = baseUrl)
        s.aiBook.applyFetched(ds.id, listOf("deepseek-v4-flash" to null)); s.setProviderKey(ds.id, "sk-demo-1234567890abcdef")
        s.aiBook.setAssignment(AiUse.TEXT, ModelChoice(ds.id, "deepseek-v4-flash")); s.saveAiBook()
    }
    private fun article(s: AppState): Article = s.importArticle(ImportDraft("", "", "Lifelong learning", listOf(p1, p2), 0)).also { shadowOf(Looper.getMainLooper()).idle() }
    private fun keyOf(a: Article) = DraftKey(a.id, a.current.versionNo, Granularity.SENTENCE, a.current.segments[0].id)

    private fun shoot(name: String, dark: Boolean, s: AppState, a: Article, action: () -> Unit = {}) {
        rule.setContent { YejianTheme(dark) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) { TranslateTab(s, a, 20.dp) } } }
        rule.waitForIdle(); action(); rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("../screenshots").apply { mkdirs() }
        File(dir, name + (if (dark) "-dark" else "-light") + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun waitText(t: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun mistranslation(dark: Boolean) {
        val s = state(); configure(s); val a = article(s); val k = keyOf(a)
        val m = s.translateCheckModel()!!
        val raw = TranslationGrading.parse("{\"overall\":\"SUBSTANTIVE_ERROR\",\"items\":[{\"verdict\":\"SUBSTANTIVE_ERROR\",\"sourceSpan\":\"lifelong learning has become more important than ever before\",\"draftSpan\":\"隐私\",\"errorType\":\"MEANING\",\"hintCode\":\"H_MEANING_SHIFT\"},{\"verdict\":\"SUBSTANTIVE_ERROR\",\"sourceSpan\":\"In today's rapidly changing world\",\"draftSpan\":\"\",\"errorType\":\"OMISSION\",\"hintCode\":\"H_OMISSION\"}]}", a.current.segments[0].text, "隐私")
        s.translationChecker.preload(mapOf(TranslationChecker.cacheKey(k, m, "隐私") to kotlinx.serialization.json.Json.encodeToString(RawCritique.serializer(), raw)))
        s.saveDraft(k, "隐私")
        shoot("translate-mistranslation", dark, s, a) { rule.onNodeWithText("提交初译").performClick(); waitText("有实质误译") }
        rule.onNodeWithText("有实质误译，请改译").assertExists(); rule.onAllNodesWithText("意思准确", substring = true).assertCountEquals(0)
    }
    @Test fun mistranslationLight() = mistranslation(false)
    @Test fun mistranslationDark() = mistranslation(true)

    private fun busy(dark: Boolean) {
        val srv = MockWebServer(); val gate = java.util.concurrent.CountDownLatch(1)
        srv.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { gate.await(8, java.util.concurrent.TimeUnit.SECONDS); return MockResponse.Builder().code(400).build() } }
        srv.start()
        try {
            val s = state(); configure(s, srv.url("/v1").toString().trimEnd('/')); val a = article(s); s.saveDraft(keyOf(a), "隐私")
            shoot("translate-checking", dark, s, a) { rule.onNodeWithText("提交初译").performClick(); waitText("批改中") }
            rule.onNodeWithText("批改中…").assertIsNotEnabled()
        } finally { gate.countDown(); srv.close() }
    }
    @Test fun busyLight() = busy(false)
    @Test fun busyDark() = busy(true)

    private fun noModel(dark: Boolean) {
        val s = state(); val a = article(s); s.saveDraft(keyOf(a), "隐私")
        shoot("translate-no-model", dark, s, a)
        rule.onNodeWithText("还没配置翻译批改模型").assertExists(); rule.onNodeWithText("去设置").assertExists(); rule.onNodeWithText("提交初译").assertIsNotEnabled()
        rule.onNodeWithText("去设置").performClick(); assertTrue(s.goAiSettings.value)
    }
    @Test fun noModelLight() = noModel(false)
    @Test fun noModelDark() = noModel(true)
}
