package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.*
import app.yejian.english.ai.config.*
import app.yejian.english.domain.game.*
import app.yejian.english.ui.AppRoot
import app.yejian.english.ui.VoiceRecorder
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.YejianTheme
import mockwebserver3.*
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

/** v1.0.22：真实界面点击 试听一句 / 连接测试 / 游戏读音（图片卡）/ 录一句试试，检查送到播放出口的是有效 PCM。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class V1022VoicePlaybackTest {
    @get:Rule val rule = createComposeRule()
    class Played(val bytes: ByteArray, val speed: Float)
    class FakeSink : AudioSink {
        val played = CopyOnWriteArrayList<Played>()
        var stops = 0
        override fun play(file: File, speed: Float, onDone: (String?) -> Unit): String? { played += Played(file.readBytes(), speed); onDone(null); return null }
        override fun stop() { stops++ }
    }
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
    private fun tap(text: String) {
        val n = rule.onAllNodesWithText(text).onFirst()
        runCatching { n.performScrollTo() }; idle()
        var k = 0
        while (n.fetchSemanticsNode().boundsInRoot.isEmpty && k < 12) {
            rule.onRoot().performTouchInput { swipe(start = androidx.compose.ui.geometry.Offset(centerX, height * 0.7f), end = androidx.compose.ui.geometry.Offset(centerX, height * 0.3f), durationMillis = 300) }
            idle(); k++
        }
        n.performClick(); idle()
    }
    private fun res(n: String) = javaClass.classLoader!!.getResourceAsStream("voice/" + n)!!.readBytes()
    private val hits = CopyOnWriteArrayList<String>()
    private fun server(pcm: Boolean): MockWebServer {
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(req: RecordedRequest): MockResponse {
                hits += req.body?.utf8().orEmpty() + " @" + req.url.encodedPath
                if (req.url.encodedPath.endsWith("/asr")) return MockResponse.Builder().body("{\"request_id\":\"r\",\"text\":\"hello world\",\"duration_ms\":500}").build()
                val b = if (pcm) res("deepseek.pcm") else res("deepseek-stream.wav")
                return MockResponse.Builder().addHeader("Content-Type", if (pcm) "audio/pcm" else "audio/wav").body(Buffer().write(b)).build()
            }
        }
        srv.start(); return srv
    }
    private fun setup(s: AppState, base: String): FakeSink {
        val v = VoiceService("vt_test", "deepseek", "DeepSeek", base, "")
        s.setVoiceKey(v, "sk-test")
        s.setTtsPrefs(s.ttsPrefs.value.copy(voiceMigrated = true, service = "deepseek", deepseekVoice = "tide", speed = 1.3f, ttsServices = listOf(v), ttsServiceId = v.id))
        val sink = FakeSink(); s.audioSink = sink; return sink
    }
    private fun assertValidPcm(p: Played) {
        val pcm = WavAudio.parse(p.bytes)
        assertNotNull("送到出口的应是 WAV", pcm)
        assertFalse("长度字段已修正", WavAudio.needsFix(p.bytes))
        assertEquals(16, pcm!!.bits)
        var peak = 0; var i = pcm.offset
        while (i + 1 < pcm.offset + pcm.length) { val v = ((pcm.data[i].toInt() and 0xff) or (pcm.data[i + 1].toInt() shl 8)).toShort().toInt(); if (Math.abs(v) > peak) peak = Math.abs(v); i += 2 }
        assertTrue("PCM 有声音", peak > 1000)
        assertEquals(1.3f, p.speed, 0.001f)
    }
    private fun openVoice() { rule.onAllNodesWithText("设置").onLast().performClick(); idle(); tap("语音") }

    private fun previewCase(pcm: Boolean) {
        val s = state(); val srv = server(pcm); val sink = setup(s, srv.url("/").toString())
        rule.setContent { YejianTheme(false) { AppRoot(s) } }
        openVoice()
        tap("试听一句")
        waitFor("试听送到出口") { sink.played.isNotEmpty() }
        assertValidPcm(sink.played.last())
        assertTrue(hits.first(), hits.first().contains("/v1/tools/tts"))
        if (pcm) assertTrue(hits.first(), hits.first().contains("\"format\":\"pcm\""))
        val n = hits.size
        // 播完后再次试听：缓存直接播放
        Thread.sleep(300)
        tap("试听一句")
        waitFor("缓存重播") { sink.played.size >= 2 }
        assertEquals(n, hits.size)
        sink.played.forEach { assertValidPcm(it) }
        tap("连接测试")
        waitFor("连接测试结果") { rule.onAllNodesWithText("开始播放", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertValidPcm(sink.played.last())
        srv.close()
    }
    @Test fun previewAndConnTestPlayRealStreamedWav() = previewCase(false)
    @Test fun previewAndConnTestPlayRealPcm() = previewCase(true)

    @Test fun gameSpeakWithImageCardsReachesSink() {
        val s = state(); val srv = server(true); val sink = setup(s, srv.url("/").toString())
        val words = listOf(GameWord("difficult", "困难", "adj."), GameWord("apple", "苹果", "n."), GameWord("window", "窗户", "n."))
        val png = javaClass.classLoader!!.getResourceAsStream("packsample/apple-flat.png")!!.readBytes()
        val bmp = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size)
        val e = GameEngine(words, GameSettings(accelerate = false, fallSec = 60f, spawnSec = 0.3f, maxOnScreen = 3, hintFirst = true, imagePct = 100), 3L, hasImage = { true })
        e.setViewport(720f, 1000f, 88f, 2f); repeat(120) { e.step(1.0 / 60) }
        assertTrue("应有图片卡", e.cards.any { it.active && it.kind == CardKind.IMAGE })
        rule.setContent { YejianTheme(false) { app.yejian.english.ui.game.GamePlayScreen(s, e, Array<Bitmap?>(words.size) { bmp }, SessionMeta(SessionMeta.MODE_FREE, "自由模式"), autoRun = false) } }
        idle()
        tap("读音")
        waitFor("读音送到出口") { sink.played.isNotEmpty() }
        assertValidPcm(sink.played.last())
        val urgent = e.words[e.mostUrgentCard()!!.word].word
        assertTrue(hits.first(), hits.first().contains("\"" + urgent + "\""))
        srv.close()
    }

    @Test fun asrRecordButtonThroughUiAutoSelectsProvider() {
        val s = state(); val srv = server(true)
        val v = VoiceService("vt_a", "deepseek", "DeepSeek", srv.url("/").toString(), "")
        s.setVoiceKey(v, "sk-test")
        // 朗读已配置 DeepSeek；识别列表为空 → 选 DeepSeek 时应自动建立 / 选择识别服务？这里模拟迁移后的识别列表
        s.setTtsPrefs(s.ttsPrefs.value.copy(voiceMigrated = true, service = "deepseek", ttsServices = listOf(v), ttsServiceId = v.id))
        val rec = object : VoiceRecorder {
            override fun start() = true
            override fun stop() = AsrRequest.wav(ByteArray(3200))
            override val isRunning = true
            override val seconds = 2f
            override val limitReached = false
            override val error: String? = null
        }
        app.yejian.english.ui.voiceRecorderFactory = { rec }
        org.robolectric.Shadows.shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        rule.setContent { YejianTheme(false) { AppRoot(s) } }
        openVoice()
        val chips = rule.onAllNodesWithText("DeepSeek")
        chips[chips.fetchSemanticsNodes().size - 1].performScrollTo(); idle()
        chips[chips.fetchSemanticsNodes().size - 1].performClick(); idle()
        waitFor("识别服务") { s.ttsPrefs.value.asrService == "deepseek" }
        waitFor("自动选择识别服务") { s.ttsPrefs.value.asrServiceId.isNotEmpty() }
        assertEquals(s.ttsPrefs.value.ttsServices[0].baseUrl, s.ttsPrefs.value.asrServices.first { it.id == s.ttsPrefs.value.asrServiceId }.baseUrl)
        rule.runOnIdle { val a = VoiceService("va_a", "deepseek", "DeepSeek", srv.url("/").toString(), ""); s.setVoiceKey(a, "sk-test"); s.setTtsPrefs(s.ttsPrefs.value.copy(asrServices = listOf(a), asrServiceId = a.id)) }
        tap("录一句试试")
        waitFor("录音中") { rule.onAllNodesWithText("停止并识别", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("停止并识别", substring = true).onFirst().performClick(); idle()
        waitFor("识别结果") { rule.onAllNodesWithText("识别结果：hello world").fetchSemanticsNodes().isNotEmpty() }
        val h = hits.last()
        assertTrue(h, h.contains("@/v1/tools/asr"))
        srv.close()
    }

    private fun shot(dark: Boolean) {
        val s = state()
        val v = VoiceService("vt_s", "deepseek", "DeepSeek", "https://api.deepseek.com", "")
        s.setTtsPrefs(s.ttsPrefs.value.copy(voiceMigrated = true, service = "deepseek", deepseekVoice = "tide", ttsServices = listOf(v), ttsServiceId = v.id, asrService = "deepseek", asrServices = listOf(v.copy(id = "va_s")), asrServiceId = "va_s"))
        rule.setContent { YejianTheme(dark) { AppRoot(s) } }
        openVoice()
        save("voice-top", dark)
        repeat(4) { rule.onRoot().performTouchInput { swipe(start = androidx.compose.ui.geometry.Offset(centerX, height * 0.8f), end = androidx.compose.ui.geometry.Offset(centerX, height * 0.15f), durationMillis = 300) }; idle() }
        save("voice-asr", dark)
    }
    private fun save(name: String, dark: Boolean) {
        repeat(3) { Thread.sleep(100); idle() }
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("../screenshots/v1022").apply { mkdirs() }
        File(dir, name + (if (dark) "-dark" else "-light") + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun screensLight() = shot(false)
    @Test fun screensDark() = shot(true)
    private fun aiShot(dark: Boolean) {
        val s = state()
        val v = VoiceService("vt_s", "deepseek", "DeepSeek", "https://api.deepseek.com", "")
        s.setTtsPrefs(s.ttsPrefs.value.copy(voiceMigrated = true, service = "deepseek", deepseekVoice = "tide", ttsServices = listOf(v), ttsServiceId = v.id))
        // 真实界面里 AI 模型页放在 Scaffold(containerColor = c.bg) 里；单独渲染时补上同样的底色
        rule.setContent { YejianTheme(dark) { androidx.compose.material3.Surface(color = LocalYejian.current.bg) { app.yejian.english.ui.AiModelsScreen(s) {} } } }
        idle()
        rule.onNodeWithText("朗读与识别", substring = true).performScrollTo(); save("ai-voice-summary", dark)
    }
    @Test fun aiSummaryLight() = aiShot(false)
    @Test fun aiSummaryDark() = aiShot(true)

    private fun article(s: AppState): app.yejian.english.domain.article.Article =
        s.importArticle(app.yejian.english.domain.text.ImportDraft("", "", "Lifelong learning", listOf("In today's rapidly changing world, lifelong learning has become more important than ever before.", "Many adults now return to study in their spare time."), 0)).also { shadowOf(Looper.getMainLooper()).idle() }

    private fun hasSpeak() = rule.onAllNodesWithContentDescription("发音").fetchSemanticsNodes().isNotEmpty()

    /** 在正文段落上点不同位置，直到出现查词浮层的「发音」按钮。 */
    private fun openWordSheet(): Boolean {
        val paras = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("lifelong", substring = true, ignoreCase = true))
        val n = paras.fetchSemanticsNodes().size
        for (k in 0 until n) for (fy in listOf(0.3f, 0.6f)) for (fx in listOf(0.1f, 0.25f, 0.4f, 0.55f, 0.7f, 0.85f)) {
            paras[k].performTouchInput { click(androidx.compose.ui.geometry.Offset(width * fx, height * fy)) }
            idle(); Thread.sleep(150); idle()
            if (hasSpeak()) return true
        }
        return false
    }
    private fun settle() { repeat(4) { Thread.sleep(150); idle() } }

    @Test fun articleWordSheetSpeakReachesSinkAndStopsOnCloseAndLeave() {
        val s = state(); val srv = server(false); val sink = setup(s, srv.url("/").toString())
        val a = article(s)
        val shown = androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { YejianTheme(false) { if (shown.value) app.yejian.english.ui.ArticleScreen(s, a) {} } }
        idle()
        assertTrue("点正文打开查词浮层", openWordSheet())
        rule.onAllNodesWithContentDescription("发音").onFirst().performClick(); idle()
        waitFor("查词浮层发音送到出口") { sink.played.isNotEmpty() }
        assertValidPcm(sink.played.last())
        assertTrue(hits.first(), hits.first().contains("/v1/tools/tts"))
        val n = hits.size
        // 关闭查词浮层 → 停止播放
        var before = sink.stops
        tap("关闭")
        settle()
        assertFalse("浮层已关闭", hasSpeak())
        assertTrue("关闭浮层后停止播放", sink.stops > before)
        // 再次打开并朗读（缓存），然后离开文章 → 停止播放
        assertTrue(openWordSheet())
        val played = sink.played.size
        rule.onAllNodesWithContentDescription("发音").onFirst().performClick(); idle()
        waitFor("缓存重播") { sink.played.size > played }
        assertValidPcm(sink.played.last())
        assertEquals("缓存重播不再请求", n, hits.size)
        before = sink.stops
        rule.runOnIdle { shown.value = false }
        settle()
        assertTrue("离开文章后停止播放", sink.stops > before)
        srv.close()
    }

    @Test fun flashcardSpeakReachesSinkAndStopsOnExit() {
        val s = state(); val srv = server(true); val sink = setup(s, srv.url("/").toString())
        val a = article(s)
        val cands = s.candidateGen.generate(a.id, a.current)
        assertTrue(cands.isNotEmpty())
        s.commitCards("v1022", s.book.plan(cands, app.yejian.english.domain.cards.CardMode.RECOGNIZE), app.yejian.english.domain.cards.CardMode.RECOGNIZE, false)
        shadowOf(Looper.getMainLooper()).idle()
        val shown = androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { YejianTheme(false) { if (shown.value) app.yejian.english.ui.ArticleScreen(s, a) {} } }
        idle()
        tap("闪卡")
        rule.onAllNodesWithText("开始学习", substring = true).onFirst().performClick(); idle()
        waitFor("闪卡发音按钮") { hasSpeak() }
        rule.onAllNodesWithContentDescription("发音").onFirst().performClick(); idle()
        waitFor("闪卡发音送到出口") { sink.played.isNotEmpty() }
        assertValidPcm(sink.played.last())
        val before = sink.stops
        rule.runOnIdle { shown.value = false }
        settle()
        assertTrue("离开文章（闪卡）后停止播放", sink.stops > before)
        srv.close()
    }
}
