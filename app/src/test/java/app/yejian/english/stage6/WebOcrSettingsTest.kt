package app.yejian.english.stage6

import app.yejian.english.ai.config.*
import app.yejian.english.ai.ocr.*
import app.yejian.english.domain.backup.PrefsFilter
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WebOcrSettingsTest {
    @Test fun webSearchAndModePersist() {
        val b = AiBook()
        assertFalse(b.data.webSearch); assertEquals("normal", b.webMode) // 中15：联网默认关、深度默认关
        b.setWebSearch(true); b.setWebMode("deep")
        val back = AiBook.decode(AiBook.encode(b))
        assertTrue(back.data.webSearch); assertEquals("deep", back.webMode)
        b.setWebMode("whatever"); assertEquals("normal", b.webMode)
    }
    @Test fun ocrProviderModesBatchPersist() {
        val b = AiBook()
        assertEquals(OcrProvider.deepseek, b.ocrProvider); assertEquals(listOf(OcrModes.TEXT), b.ocrModes); assertEquals(30, b.data.ocrBatchPages)
        b.setOcrProvider(OcrProvider.kimi)
        assertTrue(b.setOcrMode(OcrModes.RICH, true)); assertEquals(listOf(OcrModes.TEXT, OcrModes.RICH), b.ocrModes)
        assertTrue(b.setOcrMode(OcrModes.TEXT, false)); assertFalse(b.setOcrMode(OcrModes.RICH, false)) // 至少保留一种
        assertEquals(listOf(OcrModes.RICH), b.ocrModes)
        b.setOcrBatchPages(5); assertEquals(10, b.data.ocrBatchPages); b.setOcrBatchPages(500); assertEquals(200, b.data.ocrBatchPages); b.setOcrBatchPages(50)
        val back = AiBook.decode(AiBook.encode(b))
        assertEquals(OcrProvider.kimi, back.ocrProvider); assertEquals(listOf(OcrModes.RICH), back.ocrModes); assertEquals(50, back.data.ocrBatchPages)
        assertEquals("https://api.deepseek.com/v1", back.data.ocr.baseUrl); assertEquals("https://api.moonshot.cn/v1", back.data.ocr.kimiBaseUrl)
        assertEquals(listOf("deepseek", "kimi", "local"), OcrProvider.entries.map { it.name }); assertFalse(OcrProvider.local.word)
    }
    @Test fun oldSavedBookStillLoadsWithDefaults() {
        val old = AiBook.decode("{\"providers\":[],\"ocr\":{\"baseUrl\":\"https://api.deepseek.com\"}}")
        assertFalse(old.data.webSearch); // 旧存档无此字段时默认关 assertEquals(30, old.data.ocrBatchPages); assertEquals(OcrProvider.deepseek, old.ocrProvider)
    }
    @Test fun preferencesAreInBackupButSecretsAreNot() {
        val kv = mapOf("web_search" to "false", "web_mode" to "normal", "ocr_provider" to "local", "ocr_modes" to "text_recognition", "ocr_batch" to "40",
            "ai:book" to "{}", "ocr_key" to "sk-secret")
        val safe = PrefsFilter.safe(kv)
        assertEquals(setOf("web_search", "web_mode", "ocr_provider", "ocr_modes", "ocr_batch"), safe.keys)
    }
    @Test fun ocrKeyFallsBackOnlyToSameHostSameKindProvider() {
        // S5：同主机同类型才复用（官方 DeepSeek 服务商 + 官方 OCR 地址）
        val b = AiBook(); val ds = b.addPreset(ProviderPreset.of("deepseek"), now = 1)
        assertEquals(ds.keyRef, b.ocrKeyRef()); b.data = b.data.copy(ocr = b.data.ocr.copy(ownKey = true)); assertEquals("ocr_key", b.ocrKeyRef())
        assertNull(b.kimiKeyRef()); val k = b.addPreset(ProviderPreset.of("kimi"), now = 2); assertEquals(k.keyRef, b.kimiKeyRef())
    }
    @Test fun ocrKeyNeverReusesOtherProviderOrSpoofedHost() {
        // 通用文本是别家（通义）时，绝不把别家密钥发给 DeepSeek OCR
        val b = AiBook(); b.addPreset(ProviderPreset.of("qwen"), now = 1)
        b.addModel(b.providers[0].id, "qwen-max"); b.setAssignment(AiUse.TEXT, ModelChoice(b.providers[0].id, "qwen-max"))
        assertNull(b.ocrKeyRef())
        // kind=deepseek 但地址是仿冒域名：不复用
        val evil = AiBook(); evil.addPreset(ProviderPreset.of("deepseek"), baseUrl = "https://evildeepseek.com", now = 1)
        assertNull(evil.ocrKeyRef()); assertFalse(evil.providers[0].isDeepSeek)
        // http 明文同主机：不同源，不复用
        val plain = AiBook(); plain.addPreset(ProviderPreset.of("deepseek"), baseUrl = "http://api.deepseek.com", now = 1)
        assertNull(plain.ocrKeyRef()); assertFalse(plain.providers[0].isDeepSeek)
        // 非标端口冒充官方：不算官方、不复用（OCR 地址是 443）
        val port = AiBook(); port.addPreset(ProviderPreset.of("deepseek"), baseUrl = "https://api.deepseek.com:8443", now = 1)
        assertNull(port.ocrKeyRef()); assertFalse(port.providers[0].isDeepSeek)
        // Kimi：含 moonshot 子串的仿冒域名不复用
        val km = AiBook(); km.addPreset(ProviderPreset.of("kimi"), baseUrl = "https://api.moonshot.cn.evil.com/v1", now = 1)
        assertNull(km.kimiKeyRef())
        val km2 = AiBook(); km2.addPreset(ProviderPreset.of("custom"), baseUrl = "https://moonshot.example.com/v1", now = 1)
        assertNull(km2.kimiKeyRef())
    }
    @Test fun checkUrlRejectsCleartextExceptLoopback() {
        assertNull(ConnTest.checkUrl("https://api.deepseek.com"))
        assertNull(ConnTest.checkUrl("http://127.0.0.1:11434/v1")) // Ollama 本机明文例外
        assertNull(ConnTest.checkUrl("http://localhost:11434/v1"))
        assertNotNull(ConnTest.checkUrl("http://api.deepseek.com"))
        assertNotNull(ConnTest.checkUrl("http://relay.example.com/v1"))
        assertNotNull(ConnTest.checkUrl("https://user:pass@api.deepseek.com"))
        assertNotNull(ConnTest.checkUrl(""))
        assertEquals("deepseek", Reasoning.kindOfUrl("https://api.deepseek.com"))
        assertEquals("custom", Reasoning.kindOfUrl("https://evildeepseek.com"))
        assertEquals("custom", Reasoning.kindOfUrl("https://api.deepseek.com.evil.com"))
        assertEquals("custom", Reasoning.kindOfUrl("http://api.deepseek.com"))
        assertEquals("custom", Reasoning.kindOfUrl("https://api.deepseek.com:8443"))
        assertEquals("kimi", Reasoning.kindOfUrl("https://api.moonshot.cn/v1"))
        assertEquals("custom", Reasoning.kindOfUrl("https://moonshot.example.com/v1"))
        assertEquals("ollama", Reasoning.kindOfUrl("http://127.0.0.1:11434/v1"))
    }
    @Test fun kimiFileFlowAndLocalOcr() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().body("{\"id\":\"f1\"}").build())
            srv.enqueue(MockResponse.Builder().body("{\"content\":\"Test 1+1=2\"}").build())
            srv.enqueue(MockResponse.Builder().body("{}").build())
            assertTrue(ConnTest.kimiFile(srv.url("/v1").toString(), "sk-k", OkHttpClient()).ok)
            val up = srv.takeRequest(); assertEquals("/v1/files", up.url.encodedPath); assertTrue(up.body!!.utf8().contains("file-extract"))
            assertEquals("/v1/files/f1/content", srv.takeRequest().url.encodedPath)
            val del = srv.takeRequest(); assertEquals("DELETE", del.method)
            assertEquals("还没有填写 Kimi 密钥", ConnTest.kimiFile("https://api.moonshot.cn/v1", "").message)
        } finally { srv.close() }
        assertThrows(IllegalStateException::class.java) { runBlocking { LocalTextOnlyOcr().recognize(OcrUpload("a.png", "image/png", ByteArray(1), listOf(1)), OcrPurpose.TEXT) } }
    }
    @Test fun deepseekOcrTestHonoursSelectedMode() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().body("{\"pages\":[{\"index\":0,\"text\":\"x\"}]}").build())
            assertTrue(ConnTest.deepseekOcr(srv.url("/v1").toString(), "sk", OcrModes.RICH, OkHttpClient()).ok)
            val req = srv.takeRequest(); assertEquals("/v1/tools/ocr", req.url.encodedPath); assertTrue(req.body!!.utf8().contains("rich_layout_recognition"))
        } finally { srv.close() }
    }
}
