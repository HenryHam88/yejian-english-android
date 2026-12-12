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
        assertTrue(b.data.webSearch); assertEquals("deep", b.webMode) // 与 ai-flashcards 默认一致：开 + 深度
        b.setWebSearch(false); b.setWebMode("normal")
        val back = AiBook.decode(AiBook.encode(b))
        assertFalse(back.data.webSearch); assertEquals("normal", back.webMode)
        b.setWebMode("whatever"); assertEquals("deep", b.webMode)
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
        assertTrue(old.data.webSearch); assertEquals(30, old.data.ocrBatchPages); assertEquals(OcrProvider.deepseek, old.ocrProvider)
    }
    @Test fun preferencesAreInBackupButSecretsAreNot() {
        val kv = mapOf("web_search" to "false", "web_mode" to "normal", "ocr_provider" to "local", "ocr_modes" to "text_recognition", "ocr_batch" to "40",
            "ai:book" to "{}", "ocr_key" to "sk-secret")
        val safe = PrefsFilter.safe(kv)
        assertEquals(setOf("web_search", "web_mode", "ocr_provider", "ocr_modes", "ocr_batch"), safe.keys)
    }
    @Test fun ocrKeyFallsBackToDefaultModelProviderKey() {
        val b = AiBook(); val ds = b.addPreset(ProviderPreset.of("deepseek"), now = 1)
        assertEquals(ds.keyRef, b.ocrKeyRef()); b.data = b.data.copy(ocr = b.data.ocr.copy(ownKey = true)); assertEquals("ocr_key", b.ocrKeyRef())
        assertNull(b.kimiKeyRef()); val k = b.addPreset(ProviderPreset.of("kimi"), now = 2); assertEquals(k.keyRef, b.kimiKeyRef())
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
