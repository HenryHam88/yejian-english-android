package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.config.*
import app.yejian.english.ui.AiModelsScreen
import app.yejian.english.ui.OcrSettingsScreen
import app.yejian.english.ui.SettingsScreen
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.YejianTheme
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 在 JVM 上渲染设置页截图到 screenshots/（不需要模拟器）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h7600dp-xhdpi")
class SettingsScreenshots {
    @get:Rule val rule = createComposeRule()

    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        Thread.sleep(800)
        val ds = s.aiBook.addPreset(ProviderPreset.all.first { it.kind == "deepseek" })
        s.aiBook.applyFetched(ds.id, listOf("deepseek-v4-flash" to null, "deepseek-v4-pro" to null))
        s.setProviderKey(ds.id, "sk-demo-1234567890abcdef")
        s.aiBook.setAssignment(AiUse.TEXT, ModelChoice(ds.id, "deepseek-v4-flash"))
        s.aiBook.setConcurrency(ds.id, "deepseek-v4-flash", 20); s.aiBook.setOcrConcurrency(10)
        s.saveAiBook()
        return s
    }

    private fun assertTexts(vararg texts: String) {
        for (t in texts) assertTrue("missing node text: $t",
            rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    private fun shoot(name: String, dark: Boolean, tested: Boolean = false, action: () -> Unit = {},
                      checks: Array<String> = emptyArray(), content: @androidx.compose.runtime.Composable (AppState) -> Unit) {
        val s = state()
        if (tested) {
            val pid = s.aiBook.providers.first().id
            s.providerTests[pid] = ConnResult(true, "可以用，用时 0.3 秒", 200, "https://api.deepseek.com/chat/completions", latencyMs = 312, model = "deepseek-v4-flash")
            s.providerFetch[pid] = ConnResult(true, "成功获取 2 个模型", 200, "https://api.deepseek.com/models", latencyMs = 205)
            s.useTests[AiUse.TEXT.name] = ConnResult(false, "密钥不对，或者已经失效（401）", 401, "https://api.deepseek.com/chat/completions", ChannelTestErrorType.auth, 287, "Authentication Fails, Your api key: [REDACTED] is invalid", "deepseek-v4-flash")
            s.searchTests["deepseek"] = ConnResult(true, "DeepSeek 搜索 正常，返回 3 条结果；网页抓取正常", 200, "", latencyMs = 640, model = "DeepSeek 搜索")
            s.setSearchServices(s.aiBook.data.searchServices + app.yejian.english.ai.web.SearchService("custom", "custom", baseUrl = "https://api.example.com/v1/search", custom = app.yejian.english.ai.web.CustomApi()) + app.yejian.english.ai.web.SearchService("model", "model", providerId = pid, modelId = "deepseek-v4-flash"))
            s.searchTests["bocha"] = ConnResult(false, "博查搜索 余额不足（HTTP 402）", 402, "", ChannelTestErrorType.quota, 410, model = "博查搜索")
        }
        rule.setContent { YejianTheme(dark) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) { content(s) } } }
        rule.waitForIdle(); action(); rule.waitForIdle()
        assertTexts(*checks)
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        assertTrue("screenshot bitmap empty", bmp.width > 0 && bmp.height > 0)
        val dir = File("../screenshots").apply { mkdirs() }
        File(dir, name + (if (dark) "-dark" else "-light") + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun settingsLight() = shoot("settings", false, checks = arrayOf("设置", "AI 模型", "数据与备份")) { SettingsScreen(it) }
    @Test fun settingsDark() = shoot("settings", true, checks = arrayOf("设置", "AI 模型")) { SettingsScreen(it) }
    @Test fun aiModelsLight() = shoot("ai-models", false, checks = arrayOf("AI 模型", "添加服务商")) { AiModelsScreen(it) {} }
    @Test fun aiModelsDark() = shoot("ai-models", true, checks = arrayOf("AI 模型", "添加服务商")) { AiModelsScreen(it) {} }
    private val openConcurrency = { rule.onAllNodesWithText("调整")[0].performClick(); Unit }
    @Test fun aiModelsConcurrencyLight() = shoot("ai-models-concurrency", false, action = openConcurrency, checks = arrayOf("并发")) { AiModelsScreen(it) {} }
    @Test fun aiModelsConcurrencyDark() = shoot("ai-models-concurrency", true, action = openConcurrency, checks = arrayOf("并发")) { AiModelsScreen(it) {} }
    @Test fun aiModelsTestedLight() = shoot("ai-models-tested", false, true, checks = arrayOf("连接正常")) { AiModelsScreen(it) {} }
    @Test fun aiModelsTestedDark() = shoot("ai-models-tested", true, true, checks = arrayOf("连接正常")) { AiModelsScreen(it) {} }
    @Test fun importUrlLight() = shoot("import-url", false, checks = arrayOf("导入文章", "网页链接")) { app.yejian.english.ui.ImportScreen(it, "inbox", {}, app.yejian.english.ui.ImportMode.URL, "https://www.bbc.com/future/article/sleep") {} }
    @Test fun importUrlDark() = shoot("import-url", true, checks = arrayOf("导入文章", "网页链接")) { app.yejian.english.ui.ImportScreen(it, "inbox", {}, app.yejian.english.ui.ImportMode.URL, "https://www.bbc.com/future/article/sleep") {} }
    @Test fun ocrLight() = shoot("ocr", false, checks = arrayOf("文档解析", "每批页数")) { OcrSettingsScreen(it) {} }
    @Test fun ocrDark() = shoot("ocr", true, checks = arrayOf("文档解析", "每批页数")) { OcrSettingsScreen(it) {} }
}
