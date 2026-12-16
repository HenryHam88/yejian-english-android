package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.config.*
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.YejianTheme
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** v1.0.16：「测试生图」进行中的提示（360dp 深色，JVM 渲染）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1000dp-xhdpi")
class V1016Screens {
    @get:Rule val rule = createComposeRule()

    @Test fun imageTestRunningDark() {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().headersDelay(60, TimeUnit.SECONDS).body("{}").build())
            val s = AppState(ApplicationProvider.getApplicationContext<Application>())
            val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
            val t0 = System.currentTimeMillis()
            while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
            val p = s.aiBook.addPreset(ProviderPreset.all.first { it.kind == "custom" }, "生图中心", srv.url("/v1").toString())
            s.aiBook.applyFetched(p.id, listOf("gpt-image-2.6-flare" to null)); s.setProviderKey(p.id, "sk-demo-1234567890abcdef")
            s.aiBook.setAssignment(AiUse.IMAGE, ModelChoice(p.id, "gpt-image-2.6-flare")); s.saveAiBook()
            rule.setContent { YejianTheme(true) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) { AiModelsScreen(s, {}) } } }
            rule.onNodeWithText("测试生图").performScrollTo().performClick()
            rule.waitUntil(10_000) { rule.onAllNodesWithText("生图较慢，最多等 3 分钟").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("生图较慢，最多等 3 分钟").performScrollTo()
            val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
            val dir = File("../screenshots").apply { mkdirs() }
            File(dir, "v1016-image-test-running-dark.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { srv.close() }
    }
}
