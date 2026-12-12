package app.yejian.english.stage5

import app.yejian.english.ai.config.*
import app.yejian.english.ai.ocr.*
import app.yejian.english.domain.cards.CandidateGenerator
import app.yejian.english.domain.dict.*
import app.yejian.english.domain.vocab.BankRegistry
import app.yejian.english.domain.vocab.BankStatus
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.File

/** 内置开源词典：从 app/src/main/assets/dict 读取真实打包数据。 */
object Assets {
    private val dir = listOf(File("src/main/assets/dict"), File("app/src/main/assets/dict")).first { it.exists() }
    fun open(n: String) = File(dir, n).inputStream()
    val ecdict: EcdictDictionary by lazy { EcdictDictionary.load(open("ecdict-core.tsv.gz"), open("forms.tsv.gz")) }
    val layered by lazy { LayeredDictionary(BuiltinDictionary()).also { it.full = ecdict } }
    fun bank(id: String) = BundledBanks.words(open("bank-$id.txt.gz"))
}

class BundledDictionaryTest {
    @Test fun dictionaryIsLargeAndReal() {
        val d = Assets.ecdict
        assertTrue(d.size > 50_000, "entries=" + d.size); assertTrue(d.formCount > 30_000)
        assertFalse(d.isDemoData)
        assertTrue(d.lookup("inflation").first().senses.first().zh.contains("通货膨胀"))
        assertTrue(d.lookup("undermine").isNotEmpty()); assertTrue(d.lookup("bureaucracy").isNotEmpty()); assertTrue(d.lookup("sustainability").isNotEmpty() || d.lookup("sustainable").isNotEmpty())
        assertEquals("go", d.lookup("went").first().headword)
        assertEquals("economist", d.lookup("economists").first().headword)
        assertTrue(d.phonetic("inflation").isNotBlank())
        // 一个词性一个义项：不会整词“义项待确认”
        assertTrue(d.lookup("abandon").all { it.senses.size == 1 })
        assertTrue(d.lookup("abandon").first().pos.startsWith("v"))
    }
    @Test fun examWordlistsAreComplete() {
        val counts = BundledBanks.infos.associate { it.id to Assets.bank(it.id).size }
        assertTrue(counts["cet4"]!! >= 4000, counts.toString()); assertTrue(counts["cet6"]!! >= 3000)
        assertTrue(counts["tem4"]!! >= 8000); assertTrue(counts["tem8"]!! >= 12000)
        assertTrue(counts["kaoyan"]!! >= 5000); assertTrue(counts["ielts"]!! >= 5000); assertTrue(counts["toefl"]!! >= 10000); assertTrue(counts["gre"]!! >= 7000)
        assertEquals(11, counts.size)
    }
    @Test fun bundledBanksInstallWithDefinitionsAndTags() {
        val r = BankRegistry()
        BundledBanks.infos.filter { it.id in setOf("cet4", "cet6", "tem8") }.forEach { r.install(BundledExamPackage(it, Assets.bank(it.id), Assets.layered)) }
        val cet4 = r.banks["cet4"]!!
        assertEquals(BankStatus.BUNDLED, cet4.status); assertFalse(cet4.status.zh.contains("演示"))
        val withZh = cet4.entries.count { it.zh.isNotBlank() }
        assertTrue(withZh >= cet4.entries.size * 0.97, "zh coverage " + withZh + "/" + cet4.entries.size)
        assertTrue(r.examTags("abandon").contains("CET-4"))
        assertTrue(r.search("cet4", "aband", null) { app.yejian.english.domain.vocab.LearnState.NOT_IN_CARDS }.isNotEmpty())
    }
    @Test fun layeredKeepsCuratedSensesAndFindsPhrases() {
        val d = Assets.layered
        assertTrue(d.lookup("address").flatMap { it.senses }.any { it.id == "address.v.deal" })
        val wl = WordLookup(d)
        val s = "The talks may break down tomorrow."
        val toks = Tokenizer.tokens(s); val i = toks.indexOfFirst { it.text == "break" }
        val r = wl.lookupRange(s, i, i + 1)!!
        assertNotNull(r.entry); assertEquals("break down", r.entry!!.headword)
        assertTrue(d.phrasesContaining("account").isNotEmpty())
    }
    @Test fun candidatesSkipBasicWordsWithFullDictionary() {
        val art = app.yejian.english.domain.article.ArticleFactory.create("x", "t", listOf("The government is trying to curb inflation and the markets react."), false, 0)
        val gen = CandidateGenerator(Assets.layered) { w -> w.length <= 2 || app.yejian.english.domain.vocab.WordMasteryBook.BASIC.contains(w) }
        val heads = gen.generate("x", art.current).map { it.point.headword }
        assertTrue(heads.any { "inflation" in it }, heads.toString()); assertTrue("government" in heads) // 词表短语 curb inflation 也能识别
        assertFalse("the" in heads); assertFalse("is" in heads); assertFalse("and" in heads)
    }
}

class ThinkingAndModelsTest {
    @Test fun choicesCoverOffLowMediumHighMax() {
        assertEquals(listOf("follow", "off", "low", "medium", "high", "max"), ThinkingChoices.all.map { it.key })
        assertEquals(mapOf("thinking" to mapOf("type" to "enabled"), "reasoning_effort" to "low"), ThinkingParams.map(ThinkingMode.ON, "low"))
        assertEquals("max", ThinkingParams.map(ThinkingMode.ON, "max")["reasoning_effort"])
        assertEquals("low", ThinkingChoices.effective("https://api.deepseek.com", "low"))
        assertEquals("high", ThinkingChoices.effective("https://api.deepseek.com", "medium"))
        assertEquals("medium", ThinkingChoices.effective("https://api.openai.com/v1", "medium"))
        assertTrue(ThinkingChoices.describe("https://api.deepseek.com", ThinkingMode.ON, "medium").contains("实际按 high"))
        assertEquals("low", ThinkingChoices.of(ThinkingMode.ON, "low").key); assertEquals("off", ThinkingChoices.of(ThinkingMode.OFF, null).key)
    }
    @Test fun thinkingTestUsesSelectedEffort() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            repeat(2) { srv.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json").body("{\"choices\":[{\"message\":{\"content\":\"go\",\"reasoning_content\":\"x\"}}]}").build()) }
            val vault = InMemoryVault(); vault.put("k", "sk-1", "localhost:" + srv.port)
            val c = ServiceConfig("t", Capability.TEXT, "t", "http://localhost:" + srv.port + "/v1", "chat/completions", model = "m", credentialRef = "k", thinking = ThinkingMode.ON, effort = "low", allowInsecureLoopback = true)
            val out = CapabilityTester(vault, OkHttpClient()).testThinking(c)
            val b1 = srv.takeRequest().body!!.utf8()
            assertTrue(b1.contains("\"reasoning_effort\":\"low\""), b1); assertFalse(b1.contains("\"high\""))
            assertTrue(out.detail.contains("reasoning_effort=low"), out.detail)
        } finally { srv.close() }
    }
    @Test fun multiModelSelectSwitchRemove() {
        val c0 = ServiceConfig("t", Capability.TEXT, "t", "https://api.deepseek.com", "chat/completions", model = "deepseek-flash")
        val c1 = ModelList.applySelection(c0, listOf("deepseek-flash", "deepseek-v4-pro", "deepseek-flash"))
        assertEquals(listOf("deepseek-flash", "deepseek-v4-pro"), c1.addedModels); assertEquals("deepseek-flash", c1.model)
        val c2 = ModelList.switchTo(c1, "deepseek-v4-pro"); assertEquals("deepseek-v4-pro", c2.model)
        val c3 = ModelList.remove(c2, "deepseek-v4-pro"); assertEquals("deepseek-flash", c3.model); assertEquals(listOf("deepseek-flash"), c3.addedModels)
        val c4 = ModelList.applySelection(c3, listOf("a", "b")); assertEquals("a", c4.model) // 当前模型被取消勾选 → 改用第一个
        val c5 = ModelList.add(c4, " my-model "); assertEquals("my-model", c5.model); assertTrue("my-model" in c5.addedModels)
        assertEquals(c0.fingerprint, c0.copy(addedModels = listOf("x")).fingerprint) // 列表变化不使测试失效
        // 旧版本保存的 JSON（无 addedModels）仍可读
        val old = Json.decodeFromString(ServiceConfig.serializer(), "{\"id\":\"a\",\"capability\":\"TEXT\",\"name\":\"n\",\"baseUrl\":\"https://api.deepseek.com\",\"model\":\"deepseek-chat\"}")
        assertEquals(emptyList<String>(), old.addedModels); assertEquals(listOf("deepseek-chat"), ModelList.all(old))
        val rt = Json.decodeFromString(ServiceConfig.serializer(), Json.encodeToString(ServiceConfig.serializer(), c5)); assertEquals(c5.addedModels, rt.addedModels)
    }
}

class DeepSeekOcrOfficialTest {
    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
    @Test fun keyOnlyPresetResolvesOfficialEndpoint() {
        val c = ServicePresets.apply(ServicePresets.all.first { it.id == "deepseek" }, ServiceConfig("o", Capability.OCR, "OCR", ""))
        assertEquals("", c.model)
        assertEquals(OcrEndpoint.DEEPSEEK, OcrEndpoint.normalize(UrlResolver.resolve(c).toString()))
        // 旧配置（只填了基础地址）也能自动补成官方地址
        assertEquals(OcrEndpoint.DEEPSEEK, OcrEndpoint.normalize("https://api.deepseek.com"))
        assertEquals(OcrEndpoint.DEEPSEEK, OcrEndpoint.normalize("https://api.deepseek.com/v1/"))
        assertEquals(OcrEndpoint.DEEPSEEK, DeepSeekOcrService(apiKey = { "sk" }).endpoint)
        assertEquals("https://x.example/proxy/tools/ocr", OcrEndpoint.normalize("https://x.example/proxy"))
        assertEquals("deepseek-flash", ServicePresets.all.first { it.id == "deepseek" }.models[Capability.TEXT])
    }
    @Test fun officialProtocolKeepAliveAndTokenStripping() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            val body = "\n\n\n{\"id\":\"ocr-1\",\"object\":\"ocr.result\",\"created\":1,\"purpose\":\"text_recognition\",\"page_count\":1,\"pages\":[{\"index\":0,\"text\":\"<｜ref｜>Climate Report<｜/ref｜><｜box｜>[[52, 40, 948, 96]]<｜/box｜>\\nRising inflation <|ref|>hits<|/ref|><|box|>[[1,2,3,4]]<|/box|> markets.\",\"finish_reason\":\"stop\"}],\"usage\":{\"input_tokens\":10,\"output_tokens\":20,\"total_tokens\":30}}"
            srv.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build())
            val svc = DeepSeekOcrService(srv.url("/v1").toString(), { "sk-only-key" }, OkHttpClient())
            val r = svc.recognize(OcrUpload("scan.png", "image/png", png, listOf(1)), OcrPurpose.TEXT)
            assertEquals("Climate Report\nRising inflation hits markets.", r.pages.single().text)
            val req = srv.takeRequest()
            assertEquals("/v1/tools/ocr", req.url.encodedPath); assertEquals("POST", req.method)
            assertEquals("Bearer sk-only-key", req.headers["Authorization"])
            assertTrue(req.headers["Content-Type"]!!.startsWith("multipart/form-data"))
            val s = req.body!!.utf8()
            assertTrue(s.contains("name=\"file\"; filename=\"scan.png\"")); assertTrue(s.contains("name=\"purpose\"")); assertTrue(s.contains("text_recognition"))
            assertEquals(2, Regex("Content-Disposition: form-data").findAll(s).count()) // 只有 file + purpose
            assertFalse(s.contains("model")); assertFalse(s.contains("prompt"))
        } finally { srv.close() }
    }
    @Test fun errorObjectInsideHttp200AndHttpErrors() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().body("\n\n{\"error\":{\"message\":\"Document has too many pages\",\"type\":\"invalid_request_error\",\"param\":\"file\",\"code\":\"invalid_file\"}}").build())
            val svc = DeepSeekOcrService(srv.url("/v1").toString(), { "k" }, OkHttpClient())
            val e = assertThrows<OcrApiException> { runBlocking { svc.recognize(OcrUpload("a.pdf", "application/pdf", png, listOf(1)), OcrPurpose.TEXT) } }
            assertTrue(e.message!!.contains("too many pages")); assertEquals("invalid_file", e.code)
            srv.enqueue(MockResponse.Builder().code(402).body("{\"error\":{\"message\":\"Insufficient Balance\"}}").build())
            val e2 = assertThrows<IllegalStateException> { runBlocking { svc.recognize(OcrUpload("a.pdf", "application/pdf", png, listOf(1)), OcrPurpose.TEXT) } }
            assertTrue(e2.message!!.contains("402")); assertTrue(e2.message!!.contains("Insufficient Balance"))
        } finally { srv.close() }
    }
    @Test fun truncatedPageIsReported() {
        val r = OcrResponseParser.parse("{\"pages\":[{\"index\":0,\"text\":\"abc\",\"finish_reason\":\"length\"}]}", listOf(1))
        assertTrue(r.issues.any { it.contains("截断") })
    }
}
