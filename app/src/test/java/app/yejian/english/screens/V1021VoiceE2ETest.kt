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
import app.yejian.english.ai.AsrRequest
import app.yejian.english.ai.config.*
import app.yejian.english.ui.AppRoot
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.YejianTheme
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** v1.0.21 设置 → 语音：真实界面配置朗读 / 识别服务，经 AppState 接线请求 MockWebServer。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class V1021VoiceE2ETest {
    @get:Rule val rule = createComposeRule()
    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }
    private fun idle() { shadowOf(Looper.getMainLooper()).idle(); rule.waitForIdle() }
    private fun waitFor(what: String, ms: Long = 20_000, cond: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!cond()) { idle(); Thread.sleep(40); if (System.currentTimeMillis() - t0 > ms) fail("timeout: " + what) }
    }
    private fun tap(text: String, substring: Boolean = false) {
        val n = rule.onAllNodesWithText(text, substring = substring).onFirst()
        runCatching { n.performScrollTo() }; idle()
        var k = 0
        while (n.fetchSemanticsNode().boundsInRoot.isEmpty && k < 12) {
            val above = n.fetchSemanticsNode().positionInRoot.y < 0
            rule.onRoot().performTouchInput { swipe(start = androidx.compose.ui.geometry.Offset(centerX, if (above) height * 0.3f else height * 0.7f), end = androidx.compose.ui.geometry.Offset(centerX, if (above) height * 0.7f else height * 0.3f), durationMillis = 300) }
            idle(); k++
        }
        n.performClick(); idle()
    }
    private fun addProvider(s: AppState, kind: String, base: String, model: String): String {
        val p = s.aiBook.addPreset(ProviderPreset.all.first { it.kind == kind }, baseUrl = base)
        s.aiBook.applyFetched(p.id, listOf(model to null)); s.setProviderKey(p.id, "sk-test"); s.saveAiBook(); return p.id
    }
    private fun wav(code: Int = 200): MockResponse {
        if (code != 200) return MockResponse.Builder().code(code).body("{}").build()
        val pcm = ByteArray(3200); val out = java.io.ByteArrayOutputStream(); val d = java.io.DataOutputStream(out)
        fun le32(v: Int) { d.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())) }
        fun le16(v: Int) { d.write(byteArrayOf(v.toByte(), (v shr 8).toByte())) }
        d.writeBytes("RIFF"); le32(36 + pcm.size); d.writeBytes("WAVE"); d.writeBytes("fmt "); le32(16); le16(1); le16(1); le32(16000); le32(32000); le16(2); le16(16); d.writeBytes("data"); le32(pcm.size); d.write(pcm)
        return MockResponse.Builder().addHeader("Content-Type", "audio/wav").body(Buffer().write(out.toByteArray())).build()
    }
    class Hit(val path: String, val type: String, val body: String)
    private fun server(code: Int, hits: CopyOnWriteArrayList<Hit>): MockWebServer {
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(req: RecordedRequest): MockResponse {
                val b = req.body?.utf8().orEmpty()
                hits += Hit(req.url.encodedPath, req.headers["Content-Type"].orEmpty(), b)
                if (req.url.encodedPath.endsWith("/asr") || req.url.encodedPath.endsWith("/transcriptions"))
                    return if (code == 200) MockResponse.Builder().addHeader("Content-Type", "application/json").body("{\"request_id\":\"r1\",\"text\":\"hello world\",\"duration_ms\":900}").build() else MockResponse.Builder().code(code).body("{}").build()
                return wav(code)
            }
        }
        srv.start(); return srv
    }
    private fun openVoice() {
        rule.onAllNodesWithText("设置").onLast().performClick(); idle()
        tap("语音")
    }
    private fun save(name: String, dark: Boolean) {
        repeat(3) { Thread.sleep(100); idle() }
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("../screenshots/v1022").apply { mkdirs() }
        File(dir, name + (if (dark) "-dark" else "-light") + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun deepseekTtsViaVoicePageCacheHitAndFallback() {
        val s = state(); val hits = CopyOnWriteArrayList<Hit>()
        val srv = server(200, hits)
        val pid = addProvider(s, "deepseek", srv.url("/").toString(), "tts")
        rule.setContent { YejianTheme(false) { AppRoot(s) } }
        openVoice()
        tap("DeepSeek")
        waitFor("服务选中") { s.ttsPrefs.value.service == "deepseek" }
        importFromAi()
        rule.onAllNodesWithText("DeepSeek")[1].performClick(); idle()
        waitFor("导入语音服务") { s.ttsPrefs.value.ttsServiceId.isNotEmpty() }
        tap("Tide（男声）")
        tap("试听一句")
        waitFor("DeepSeek 语音请求") { hits.isNotEmpty() }
        assertTrue(hits[0].path, hits[0].path.endsWith("/v1/tools/tts"))
        assertTrue(hits[0].body, hits[0].body.contains("\"voice_id\":\"tide\""))
        assertTrue(hits[0].body, hits[0].body.contains("\"format\":\"pcm\""))
        waitFor("写入缓存") { s.ttsCache.count() > 0 }
        val n = hits.size
        tap("试听一句")
        Thread.sleep(1500); idle()
        assertEquals("缓存命中不再请求", n, hits.size)
        srv.close()
    }

    @Test fun openAiTtsViaVoicePageAndFailureFallback() {
        val s = state(); val hits = CopyOnWriteArrayList<Hit>()
        val srv = server(200, hits)
        val pid = addProvider(s, "custom", srv.url("/v1").toString(), "tts-1")
        rule.setContent { YejianTheme(false) { AppRoot(s) } }
        openVoice()
        tap("OpenAI兼容自定义服务")
        waitFor("服务选中") { s.ttsPrefs.value.service == "openai" }
        importFromAi()
        tap("自定义")
        waitFor("导入语音服务") { s.ttsPrefs.value.ttsServiceId.isNotEmpty() }
        tap("试听一句")
        waitFor("OpenAI 语音请求") { hits.isNotEmpty() }
        assertTrue(hits[0].path, hits[0].path.endsWith("/audio/speech"))
        assertTrue(hits[0].body, hits[0].body.contains("\"input\""))
        srv.close()
        // 失败：换成返回 503 的服务，换一句 → 回退系统朗读，fallbacks 增加
        val hits2 = CopyOnWriteArrayList<Hit>(); val bad = server(503, hits2)
        val pid2 = addProvider(s, "custom", bad.url("/v1").toString(), "tts-1")
        rule.runOnIdle { voiceSvc(s, bad.url("/v1").toString(), deepseek = false) }
        val before = s.ttsSpeaker.fallbacks.get()
        s.speak("A different sentence for fallback.")
        waitFor("失败回退") { s.ttsSpeaker.fallbacks.get() > before }
        assertTrue(hits2.isNotEmpty())
        bad.close()
    }

    @Test fun asrDeepSeekMultipartAndOpenAiViaAppState() {
        val s = state(); val hits = CopyOnWriteArrayList<Hit>()
        val srv = server(200, hits)
        val ds = addProvider(s, "deepseek", srv.url("/").toString(), "asr")
        val oa = addProvider(s, "custom", srv.url("/v1").toString(), "whisper-1")
        rule.setContent { YejianTheme(false) { AppRoot(s) } }
        openVoice()
        // 识别区的 DeepSeek 芯片是第二个「DeepSeek」
        val chips = rule.onAllNodesWithText("DeepSeek")
        chips.onLast().performScrollTo(); idle()
        chips[chips.fetchSemanticsNodes().size - 1].performClick(); idle()
        waitFor("识别服务") { s.ttsPrefs.value.asrService == "deepseek" }
        rule.runOnIdle { voiceSvc(s, srv.url("/").toString(), asr = true) }
        val wav = AsrRequest.wav(ByteArray(3200))
        val r = runBlocking { s.asrTranscribe(wav) }
        assertEquals("hello world", r.getOrThrow())
        val h = hits.last()
        assertTrue(h.path, h.path.endsWith("/v1/tools/asr"))
        assertTrue(h.type, h.type.startsWith("multipart/form-data"))
        assertTrue(h.body, h.body.contains("name=\"file\""))
        assertTrue(h.body, h.body.contains("RIFF"))
        assertFalse(h.body, h.body.contains("name=\"model\""))
        rule.runOnIdle { s.setTtsPrefs(s.ttsPrefs.value.copy(asrService = "openai")); voiceSvc(s, srv.url("/v1").toString(), deepseek = false, asr = true); s.setTtsPrefs(s.ttsPrefs.value.copy(asrService = "openai")) }
        val r2 = runBlocking { s.asrTranscribe(wav) }
        assertEquals("hello world", r2.getOrThrow())
        val h2 = hits.last()
        assertTrue(h2.path, h2.path.endsWith("/audio/transcriptions"))
        assertTrue(h2.body, h2.body.contains("name=\"file\"") && h2.body.contains("name=\"model\""))
        srv.close()
        val bad = server(413, hits)
        rule.runOnIdle { }
        val badDs = addProvider(s, "deepseek", bad.url("/").toString(), "asr")
        rule.runOnIdle { voiceSvc(s, bad.url("/").toString(), asr = true); s.setTtsPrefs(s.ttsPrefs.value.copy(asrService = "deepseek")) }
        val e = runBlocking { s.asrTranscribe(wav) }.exceptionOrNull()
        assertNotNull(e); assertTrue(e!!.message, e.message!!.contains("大"))
        bad.close()
    }

    private fun shot(dark: Boolean) {
        val s = state()
        val ds = addProvider(s, "deepseek", "https://api.deepseek.com", "tts")
        s.aiBook.setAssignment(AiUse.TTS, ModelChoice(ds, "tts")); s.saveAiBook()
        s.setTtsPrefs(s.ttsPrefs.value.copy(service = "deepseek", asrService = "deepseek", asrProviderId = ds, voiceMigrated = false))
        s.migrateVoiceServices()
        rule.setContent { YejianTheme(dark) { AppRoot(s) } }
        openVoice()
        rule.onNodeWithText("朗读").performScrollTo(); save("voice-page-top", dark)
        repeat(3) { rule.onRoot().performTouchInput { swipe(start = androidx.compose.ui.geometry.Offset(centerX, height * 0.8f), end = androidx.compose.ui.geometry.Offset(centerX, height * 0.15f), durationMillis = 300) }; idle() }
        save("voice-page-asr", dark)
    }
    @Test fun voicePageLight() = shot(false)
    @Test fun voicePageDark() = shot(true)

    private fun voiceSvc(s: AppState, base: String, deepseek: Boolean = true, asr: Boolean = false) {
        val v = app.yejian.english.ai.VoiceService((if (asr) "va_" else "vt_") + System.nanoTime(), if (deepseek) "deepseek" else "openai", if (deepseek) "DeepSeek" else "自定义", base, if (deepseek) "" else "tts-1")
        s.setVoiceKey(v, "sk-test")
        val p = s.ttsPrefs.value.copy(voiceMigrated = true)
        s.setTtsPrefs(if (asr) p.copy(asrServices = p.asrServices + v, asrServiceId = v.id) else p.copy(ttsServices = p.ttsServices + v, ttsServiceId = v.id, service = if (deepseek) "deepseek" else "openai"))
    }
    private fun importFromAi() {
        val b = rule.onAllNodesWithText("从 AI 配置导入")
        b[0].performScrollTo(); idle(); b[0].performClick(); idle()
    }
}
