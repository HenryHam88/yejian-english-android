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
@Config(sdk = [35], qualifiers = "w400dp-h1500dp-xhdpi")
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
        s.saveAiBook()
        return s
    }

    private fun shoot(name: String, dark: Boolean, content: @androidx.compose.runtime.Composable (AppState) -> Unit) {
        val s = state()
        rule.setContent { YejianTheme(dark) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) { content(s) } } }
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("../screenshots").apply { mkdirs() }
        File(dir, name + (if (dark) "-dark" else "-light") + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun settingsLight() = shoot("settings", false) { SettingsScreen(it) }
    @Test fun settingsDark() = shoot("settings", true) { SettingsScreen(it) }
    @Test fun aiModelsLight() = shoot("ai-models", false) { AiModelsScreen(it) {} }
    @Test fun aiModelsDark() = shoot("ai-models", true) { AiModelsScreen(it) {} }
    @Test fun ocrLight() = shoot("ocr", false) { OcrSettingsScreen(it) {} }
    @Test fun ocrDark() = shoot("ocr", true) { OcrSettingsScreen(it) {} }
}
