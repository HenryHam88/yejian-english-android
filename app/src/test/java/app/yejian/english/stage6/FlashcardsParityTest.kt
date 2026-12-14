package app.yejian.english.stage6

import app.yejian.english.ai.config.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** 与 ai-flashcards 同构的 AI 配置：请求体干净、思考字段只在选过档位且模型支持时发送。 */
class FlashcardsParityTest {
    private fun keys(o: JsonObject) = o.keys.toSet()
    private val okBody = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"好\"}}]}"

    @Test fun chatBodyIsCleanByDefault() {
        val b = ChatRequest.body("deepseek-fetch", ChatRequest.userText("你好"), kind = "custom", maxTokens = 16)
        assertEquals(setOf("model", "messages", "max_tokens", "stream"), keys(b))
        assertFalse(b.toString().contains("thinking")); assertFalse(b.toString().contains("reasoning_effort"))
        assertEquals("https://www.hejuapi.com/v1/chat/completions", ChatRequest.url("https://www.hejuapi.com/v1"))
        assertEquals("https://www.hejuapi.com/v1/chat/completions", ChatRequest.url("https://www.hejuapi.com/v1/chat/completions/"))
    }
    @Test fun reasoningOnlyForKnownModelsAndChosenLevels() {
        // 第三方接口上的 deepseek-fetch：不认识的模型 → 没有思考选项，选什么都不发
        assertNull(Reasoning.of("custom", "deepseek-fetch"))
        assertEquals(setOf("model", "messages", "stream"), keys(ChatRequest.body("deepseek-fetch", ChatRequest.userText("x"), "custom", level = "none")))
        // DeepSeek 官方模型：没选过档位 → 不发；选了才按官方格式发
        assertEquals(setOf("model", "messages", "stream"), keys(ChatRequest.body("deepseek-flash", ChatRequest.userText("x"), "deepseek", level = null)))
        val off = ChatRequest.body("deepseek-flash", ChatRequest.userText("x"), "deepseek", level = "none")
        assertEquals("disabled", off["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content); assertNull(off["reasoning_effort"])
        val low = ChatRequest.body("deepseek-flash", ChatRequest.userText("x"), "deepseek", level = "low")
        assertEquals("enabled", low["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content); assertEquals("low", low["reasoning_effort"]!!.jsonPrimitive.content)
        assertEquals(listOf("none", "low", "high", "max"), Reasoning.of("deepseek", "deepseek-flash")!!.levels.map { it.id })
        // 档位不在该模型支持范围内 → 不发
        assertEquals(setOf("model", "messages", "stream"), keys(ChatRequest.body("deepseek-flash", ChatRequest.userText("x"), "deepseek", level = "medium")))
        // 其它家族按各自约定
        assertEquals(false, ChatRequest.body("qwen3-max", ChatRequest.userText("x"), "qwen", level = "none")["enable_thinking"]!!.jsonPrimitive.boolean)
        assertEquals("high", ChatRequest.body("gpt-5", ChatRequest.userText("x"), "custom", level = "high")["reasoning_effort"]!!.jsonPrimitive.content)
    }
    @Test fun webTestOnThirdPartyEndpointSendsOnlyStandardFields() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json").body(okBody).build())
            val book = AiBook()
            val heju = book.addPreset(ProviderPreset.of("custom"), name = "hejuapi", baseUrl = srv.url("/v1").toString().trimEnd('/'))
            book.addModel(heju.id, "deepseek-fetch")
            book.setAssignment(AiUse.WEB, ModelChoice(heju.id, "deepseek-fetch"))
            book.setReasoning(AiUse.WEB, heju.id, "deepseek-fetch", "none") // 即使存了“关闭”，不认识的模型也不发
            val r = book.resolved(AiUse.WEB)
            assertEquals("deepseek-fetch", r.model); assertFalse(r.follow)
            val res = ConnTest.llm(r.baseUrl, "sk-web", r.model, client = OkHttpClient())
            assertTrue(res.ok, res.message)
            val req = srv.takeRequest()
            assertEquals("/v1/chat/completions", req.url.encodedPath); assertEquals("POST", req.method)
            assertEquals("Bearer sk-web", req.headers["Authorization"])
            val body = Json.parseToJsonElement(req.body!!.utf8()).jsonObject
            assertEquals(setOf("model", "messages", "max_tokens", "stream"), keys(body))
            assertEquals("deepseek-fetch", body["model"]!!.jsonPrimitive.content)
            listOf("thinking", "reasoning_effort", "query", "max_results", "response_format", "tools", "web_search").forEach { assertFalse(body.containsKey(it), it) }
        } finally { srv.close() }
    }
    @Test fun connTestErrorsAndMaxCompletionTokensRetry() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().code(400).body("{\"error\":{\"message\":\"Unsupported parameter: 'max_tokens', use 'max_completion_tokens'\"}}").build())
            srv.enqueue(MockResponse.Builder().body(okBody).build())
            assertTrue(ConnTest.llm(srv.url("/v1").toString(), "k", "gpt-5", client = OkHttpClient()).ok)
            srv.takeRequest(); assertTrue(srv.takeRequest().body!!.utf8().contains("max_completion_tokens"))
            srv.enqueue(MockResponse.Builder().code(401).body("{\"error\":{\"message\":\"bad key\"}}").build())
            val r401 = ConnTest.llm(srv.url("/v1").toString(), "k", "m", client = OkHttpClient()); assertFalse(r401.ok); assertTrue(r401.message.contains("401"))
            srv.enqueue(MockResponse.Builder().code(404).body("{\"error\":{\"message\":\"Model Not Exist\"}}").build())
            assertTrue(ConnTest.llm(srv.url("/v1").toString(), "k", "m", client = OkHttpClient()).message.contains("找不到这个模型"))
            srv.enqueue(MockResponse.Builder().body("{\"data\":[{\"id\":\"m\"}]}").build())
            assertFalse(ConnTest.llm(srv.url("/v1").toString(), "k", "m", client = OkHttpClient()).ok) // 只拿到模型列表不算可用
            assertEquals("还没有填写 API 密钥", ConnTest.llm("https://x.example/v1", "", "m").message)
        } finally { srv.close() }
    }
    @Test fun ocrAndImageTestsUseCleanEndpoints() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().body("\n\n{\"pages\":[{\"index\":0,\"text\":\"Test 1+1=2\"}]}").build())
            assertTrue(ConnTest.deepseekOcr(srv.url("/").toString(), "sk", client = OkHttpClient()).ok)
            val o = srv.takeRequest(); assertEquals("/tools/ocr", o.url.encodedPath.removePrefix("/v1").let { if (o.url.encodedPath.startsWith("/v1")) it else o.url.encodedPath })
            // 中14：生图真实计费，未确认不发请求
            assertFalse(ConnTest.image(srv.url("/v1").toString(), "sk", "img-1", OkHttpClient()).ok)
            srv.enqueue(MockResponse.Builder().body("{\"data\":[{\"url\":\"https://img.example/a.png\"}]}").build())
            assertTrue(ConnTest.image(srv.url("/v1").toString(), "sk", "img-1", OkHttpClient(), confirmed = true).ok)
            val i = srv.takeRequest(); assertEquals("/v1/images/generations", i.url.encodedPath)
            assertEquals(setOf("model", "prompt", "n", "size"), keys(Json.parseToJsonElement(i.body!!.utf8()).jsonObject))
            assertEquals("https://api.deepseek.com/v1/tools/ocr", app.yejian.english.ai.ocr.OcrEndpoint.normalize(OcrSettings().baseUrl))
        } finally { srv.close() }
    }
    @Test fun bookFlowMatchesFlashcards() {
        val b = AiBook()
        val ds = b.addPreset(ProviderPreset.of("deepseek"), now = 1)
        assertEquals(listOf("deepseek-flash", "deepseek-v4-pro"), ds.models)
        assertEquals(ModelChoice(ds.id, "deepseek-flash"), b.assignment(AiUse.TEXT))
        // 视觉 / 联网默认跟随通用文本
        val web = b.resolved(AiUse.WEB); assertTrue(web.follow); assertEquals("deepseek-flash", web.model)
        // 思考：没选过 → null（不发）；选了按 功能|服务商|模型 记住
        assertNull(b.reasoningOf(AiUse.TEXT)); b.setReasoning(AiUse.TEXT, ds.id, "deepseek-flash", "low"); assertEquals("low", b.reasoningOf(AiUse.TEXT))
        assertEquals("low", b.reasoningOf(AiUse.WEB)) // 跟随时思考也跟随
        // 拉取：替换列表，保留昵称
        b.addModel(ds.id, "deepseek-flash", "日常")
        b.applyFetched(ds.id, listOf("deepseek-flash" to null, "deepseek-v4-pro" to "DeepSeek V4 Pro"))
        assertEquals("日常", b.providerById(ds.id)!!.labelOf("deepseek-flash")); assertEquals("DeepSeek V4 Pro", b.providerById(ds.id)!!.labelOf("deepseek-v4-pro"))
        // 删除正在用的模型：通用文本改用第一个
        b.setAssignment(AiUse.TEXT, ModelChoice(ds.id, "deepseek-v4-pro")); b.removeModel(ds.id, "deepseek-v4-pro")
        assertEquals("deepseek-flash", b.assignment(AiUse.TEXT).modelId)
        // 生图不能跟随
        assertTrue(b.resolved(AiUse.IMAGE).model.isEmpty())
        // 兼容配置 + OCR 用 DeepSeek 服务商的密钥
        val cfgs = b.toServiceConfigs()
        assertEquals(setOf(Capability.TEXT, Capability.VISION, Capability.WEB, Capability.OCR), cfgs.map { it.capability }.toSet())
        assertEquals(ds.keyRef, cfgs.first { it.capability == Capability.OCR }.credentialRef)
        assertEquals("https://api.deepseek.com/chat/completions", UrlResolver.resolve(cfgs.first { it.capability == Capability.TEXT }).toString())
        // 持久化往返
        val back = AiBook.decode(AiBook.encode(b)); assertEquals(b.data, back.data)
        // 删除服务商：通用文本没有可用的 → 空
        b.removeProvider(ds.id); assertTrue(b.providers.isEmpty()); assertTrue(b.resolved(AiUse.TEXT).model.isEmpty())
    }
    @Test fun ocrKeyReuseRequiresSameHostSameKind() {
        // S5：通用文本在第三方中转时，OCR 不得复用中转密钥发给 DeepSeek 官方
        val b = AiBook()
        val relay = b.addPreset(ProviderPreset.of("custom"), baseUrl = "https://www.hejuapi.com/v1", now = 1)
        b.addModel(relay.id, "deepseek-fetch"); b.setAssignment(AiUse.TEXT, ModelChoice(relay.id, "deepseek-fetch"))
        assertNull(b.ocrKeyRef())
        assertTrue(b.toServiceConfigs().none { it.capability == Capability.OCR })
        // 另有官方 DeepSeek 服务商时复用它的（同主机同类型），与通用文本选谁无关
        val ds = b.addPreset(ProviderPreset.of("deepseek"), now = 2)
        assertEquals(ds.keyRef, b.ocrKeyRef())
        // 明文 http 地址拼请求直接拒绝（本机回环除外）
        assertThrows(ConfigException::class.java) { ChatRequest.url("http://www.hejuapi.com/v1") }
        assertEquals("http://127.0.0.1:11434/v1/chat/completions", ChatRequest.url("http://127.0.0.1:11434/v1"))
    }
    @Test fun legacyConfigsMigrateWithoutThinkingFields() {
        val old = listOf(
            ServiceConfig("a", Capability.TEXT, "DeepSeek 官方", "https://api.deepseek.com", "chat/completions", model = "deepseek-flash", credentialRef = "k1", thinking = ThinkingMode.OFF),
            ServiceConfig("b", Capability.WEB, "联网", "https://www.hejuapi.com/v1", "chat/completions", model = "deepseek-fetch", credentialRef = "k2", thinking = ThinkingMode.OFF, addedModels = listOf("deepseek-fetch", "gpt-x")),
            ServiceConfig("c", Capability.OCR, "OCR", "https://api.deepseek.com", "v1/tools/ocr", credentialRef = "k3"))
        val (b, keyMap) = AiBook.migrate(old)
        assertEquals(2, b.providers.size)
        val heju = b.providers.first { it.baseUrl == "https://www.hejuapi.com/v1" }
        assertEquals("custom", heju.kind); assertEquals(listOf("deepseek-fetch", "gpt-x"), heju.models)
        assertEquals("deepseek-fetch", b.resolved(AiUse.WEB).model)
        assertTrue(b.data.reasoning.isEmpty()) // 旧的“关闭思考”不迁移 → 不再发送 thinking
        assertEquals(heju.keyRef, keyMap["k2"]); assertEquals("ocr_key", keyMap["k3#ocr"])
        assertEquals("https://api.deepseek.com", b.data.ocr.baseUrl)
    }
}
