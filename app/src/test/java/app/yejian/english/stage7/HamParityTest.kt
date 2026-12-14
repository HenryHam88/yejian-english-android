package app.yejian.english.stage7

import app.yejian.english.ai.config.*
import app.yejian.english.ai.web.*
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** ham 同款：连接测试错误归一化、用时 / 状态码、脱敏；搜索服务、网页抓取、模型拉取。 */
class HamParityTest {
    private val okBody = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"好\"}}]}"

    @Test fun classifyByStatus() {
        val c = ChannelTestError
        assertEquals(ChannelTestErrorType.auth, c.classifyHttpStatus(401))
        assertEquals(ChannelTestErrorType.permission, c.classifyHttpStatus(403, "{\"error\":{\"message\":\"forbidden\"}}"))
        assertEquals(ChannelTestErrorType.auth, c.classifyHttpStatus(403, "API key not valid"))
        assertEquals(ChannelTestErrorType.not_found, c.classifyHttpStatus(404))
        assertEquals(ChannelTestErrorType.quota, c.classifyHttpStatus(402))
        assertEquals(ChannelTestErrorType.rate_limit, c.classifyHttpStatus(429, "slow down"))
        assertEquals(ChannelTestErrorType.quota, c.classifyHttpStatus(429, "{\"error\":{\"code\":\"insufficient_quota\"}}"))
        assertEquals(ChannelTestErrorType.bad_request, c.classifyHttpStatus(400, "bad field"))
        assertEquals(ChannelTestErrorType.auth, c.classifyHttpStatus(400, "API key not valid. Please pass a valid API key."))
        assertEquals(ChannelTestErrorType.server, c.classifyHttpStatus(500)); assertEquals(ChannelTestErrorType.server, c.classifyHttpStatus(503))
        assertEquals(ChannelTestErrorType.timeout, c.classifyHttpStatus(408))
        assertEquals(ChannelTestErrorType.bad_request, c.classifyHttpStatus(422))
        assertEquals(ChannelTestErrorType.unknown, c.classifyHttpStatus(418))
        assertEquals(ChannelTestErrorType.timeout, c.classifyThrowable(java.net.SocketTimeoutException("timeout")))
        assertEquals(ChannelTestErrorType.network, c.classifyThrowable(java.net.UnknownHostException("api.x.com")))
        assertEquals(ChannelTestErrorType.network, c.classifyThrowable(java.net.ConnectException("refused")))
    }

    @Test fun extractAndSanitize() {
        assertEquals("bad key", ChannelTestError.extractErrorMessage("{\"error\":{\"message\":\"bad key\"}}"))
        assertEquals("top", ChannelTestError.extractErrorMessage("{\"message\":\"top\"}"))
        assertEquals("plain text", ChannelTestError.extractErrorMessage("plain text"))
        val d = ChannelTestError.summarizeDetail("Incorrect key sk-abcdefghijklmnop, header Bearer xyz.123 api_key=SECRET123")!!
        assertFalse(d.contains("sk-abcdefghijklmnop")); assertFalse(d.contains("xyz.123")); assertFalse(d.contains("SECRET123")); assertTrue(d.contains("[REDACTED]"))
        val long = ChannelTestError.summarizeDetail("a ".repeat(800))!!
        assertEquals(ChannelTestError.MAX_DETAIL_LENGTH + 1, long.length); assertTrue(long.endsWith("…"))
        assertNull(ChannelTestError.summarizeDetail("   "))
    }

    @Test fun llmReportsLatencyStatusAndType() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            val base = srv.url("/v1").toString()
            srv.enqueue(MockResponse.Builder().body(okBody).build())
            val ok = ConnTest.llm(base, "sk-test", "deepseek-chat", client = OkHttpClient())
            assertTrue(ok.ok); assertEquals(200, ok.statusCode); assertNotNull(ok.latencyMs); assertNull(ok.errorType)
            assertEquals("deepseek-chat", ok.model); assertTrue(ok.headline.startsWith("测试成功 · deepseek-chat · ")); assertTrue(ok.pill.startsWith("连接正常 · "))
            val cases = listOf(401 to ChannelTestErrorType.auth, 402 to ChannelTestErrorType.quota, 403 to ChannelTestErrorType.permission, 429 to ChannelTestErrorType.rate_limit, 500 to ChannelTestErrorType.server, 400 to ChannelTestErrorType.bad_request)
            for ((code, type) in cases) {
                srv.enqueue(MockResponse.Builder().code(code).body("{\"error\":{\"message\":\"boom sk-abcdefghijklmnop\"}}").build())
                val r = ConnTest.llm(base, "sk-test", "m", client = OkHttpClient())
                assertFalse(r.ok); assertEquals(code, r.statusCode); assertEquals(type, r.errorType, "code $code"); assertNotNull(r.latencyMs)
                assertEquals(type.label + " (" + code + ")", r.errorLabel); assertEquals("连接失败 · " + code, r.pill)
                assertFalse(r.detail.orEmpty().contains("sk-abcdefghijklmnop"))
            }
            srv.enqueue(MockResponse.Builder().code(404).body("{\"error\":{\"message\":\"Model Not Exist\"}}").build())
            assertEquals(ChannelTestErrorType.not_found, ConnTest.llm(base, "k", "nope", client = OkHttpClient()).errorType)
            // 没发出请求：不记用时
            val noKey = ConnTest.llm(base, "", "m", client = OkHttpClient())
            assertEquals(ChannelTestErrorType.auth, noKey.errorType); assertNull(noKey.latencyMs)
        } finally { srv.close() }
        // 连不上：network，无状态码
        val down = ConnTest.llm("http://127.0.0.1:1/v1", "k", "m", client = OkHttpClient())
        assertFalse(down.ok); assertNull(down.statusCode); assertTrue(down.errorType == ChannelTestErrorType.network || down.errorType == ChannelTestErrorType.timeout)
    }

    @Test fun fetchModelsHamStyle() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().body("{\"data\":[{\"id\":\"b-model\"},{\"id\":\"a-model\"}]}").build())
            val r = ModelCatalog.fetchModels(srv.url("/v1").toString(), "k", "custom", OkHttpClient())
            assertTrue(r.success); assertEquals(listOf("a-model", "b-model"), r.models.map { it.first }); assertEquals("成功获取 2 个模型", r.message)
            assertEquals("/v1/models", srv.takeRequest().url.encodedPath)
            srv.enqueue(MockResponse.Builder().code(401).body("{\"error\":{\"message\":\"invalid api key\"}}").build())
            val f = ModelCatalog.fetchModels(srv.url("/v1").toString(), "k", "custom", OkHttpClient())
            assertFalse(f.success); assertEquals(ChannelTestErrorType.auth, f.result.errorType); assertTrue(f.message.startsWith("密钥无效 (401)"))
        } finally { srv.close() }
        assertEquals("https://api.deepseek.com/models", ModelCatalog.modelsUrlFor("deepseek", "https://api.deepseek.com/anthropic"))
        assertEquals("https://api.moonshot.cn/v1/models", ModelCatalog.modelsUrlFor("kimi", "https://api.moonshot.cn/anthropic"))
    }

    @Test fun deepseekSearchAndFetchAndTest() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            val base = srv.url("/v1").toString()
            assertEquals(base.trimEnd('/') + "/tools/search", WebTools.deepseekToolsUrl(base, "search"))
            assertEquals("https://api.deepseek.com/v1", WebTools.normalizeDeepSeekBase(""))
            assertEquals("https://x.com/v1", WebTools.normalizeDeepSeekBase("https://x.com/"))
            srv.enqueue(MockResponse.Builder().body("{\"results\":[{\"title\":\"T\",\"url\":\"https://a.com\",\"summary\":\"S\"}]}").build())
            srv.enqueue(MockResponse.Builder().body("{\"title\":\"Example\",\"content\":\"hello\"}").build())
            val svc = SearchService("deepseek", "deepseek", baseUrl = base)
            val r = WebTools.testService(svc, "sk-k", OkHttpClient())
            assertTrue(r.ok, r.message); assertTrue(r.message.contains("抓取可用"), r.message); assertNotNull(r.latencyMs)
            val body = srv.takeRequest().body!!.utf8(); assertTrue(body.contains("\"need_content\":false")); assertTrue(body.contains("\"count\":3"))
            srv.takeRequest()
            srv.enqueue(MockResponse.Builder().code(402).body("{\"error\":{\"message\":\"Insufficient Balance\"}}").build())
            val f = WebTools.testService(svc, "sk-k", OkHttpClient())
            assertFalse(f.ok); assertEquals(402, f.statusCode); assertEquals(ChannelTestErrorType.quota, f.errorType)
            // 搜索链：第一个失败自动换下一个（SearXNG 自建）
            srv.enqueue(MockResponse.Builder().code(401).body("bad").build())
            srv.enqueue(MockResponse.Builder().body("{\"results\":[{\"title\":\"X\",\"url\":\"https://x.com\",\"content\":\"c\"}]}").build())
            val (used, res) = WebTools.searchChain(listOf(svc to "k", SearchService("searxng", "searxng", baseUrl = srv.url("/").toString()) to ""), "q", 5, OkHttpClient())
            assertEquals("searxng", used.id); assertEquals("X", res.first().title)
        } finally { srv.close() }
        val nk = WebTools.testService(SearchService("tavily", "tavily"), "", OkHttpClient())
        assertFalse(nk.ok); assertEquals(ChannelTestErrorType.auth, nk.errorType); assertNull(nk.latencyMs)
        assertThrows(WebToolError::class.java) { runBlocking { WebTools.searchChain(emptyList(), "q") } }
    }

    @Test fun keyReuseOnlyForOfficialDeepSeek() {
        assertEquals("own", WebTools.resolveDeepSeekKey("own", "https://other.com", "official"))
        assertEquals("official", WebTools.resolveDeepSeekKey("", null, "official"))
        assertEquals("official", WebTools.resolveDeepSeekKey("", "https://api.deepseek.com", "official"))
        assertEquals("", WebTools.resolveDeepSeekKey("", "https://other.com/v1", "official"))
        // S5 绕过用例：仿冒域名 / http / 非标端口 / 子域名后缀都不是官方，不得复用官方密钥
        for (evil in listOf("https://evildeepseek.com", "https://evildeepseek.com/v1", "https://api.deepseek.com.evil.com",
            "https://deepseek.com.evil.com", "http://api.deepseek.com", "https://api.deepseek.com:8443",
            "https://api.deepseek.com@evil.com", "https://sub.api.deepseek.com"))
            assertEquals("", WebTools.resolveDeepSeekKey("", evil, "official"), evil)
        assertTrue(WebTools.isOfficialDeepSeekBase("https://api.deepseek.com/v1"))
        assertFalse(WebTools.isOfficialDeepSeekBase("https://evildeepseek.com/v1"))
    }

    @Test fun errorRedactionCoversPasswordUserinfoAndKeyFormats() {
        val cases = listOf(
            "login failed password=hunter2secret" to "hunter2secret",
            "POST https://user:p4ssw0rd@relay.example.com/v1 failed" to "p4ssw0rd",
            "key is sk-1234567890abcdef" to "sk-1234567890abcdef",
            "aws AKIAIOSFODNN7EXAMPLE denied" to "AKIAIOSFODNN7EXAMPLE",
            "google AIzaSyD12345678901234567890123456789012 invalid" to "AIzaSyD12345678901234567890123456789012",
            "token ghp_1234567890123456789012345678901234" to "ghp_1234567890123456789012345678901234",
            "Authorization: Bearer abcdef1234567890" to "abcdef1234567890",
            "jwt eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.signaturepart" to "eyJhbGciOiJIUzI1NiJ9",
            "{\"api_key\":\"supersecretvalue\"}" to "supersecretvalue",
            "client_secret=shhh-do-not-leak" to "shhh-do-not-leak",
        )
        for ((input, secret) in cases) {
            val out = ChannelTestError.summarizeDetail(input)!!
            assertFalse(out.contains(secret), input + " -> " + out)
            assertTrue(out.contains("[REDACTED]"), input + " -> " + out)
        }
        // 服务端 body 原样进 UI 的路径（ConnTest.detail / WebTools.statusError）同样脱敏
        assertFalse(ConnTest.detail("{\"error\":{\"message\":\"bad password=hunter2secret\"}}").contains("hunter2secret"))
        val e = WebTools.statusError("svc", 500, "boom password=hunter2secret sk-1234567890abcdef")
        assertFalse(e.message!!.contains("hunter2secret")); assertFalse(e.body.contains("sk-1234567890abcdef"))
    }

    @Test fun htmlAndUrlSafety() {
        val html = "<html><head><title>Hi &amp; bye</title><script>x()</script></head><body><nav>menu</nav><h1>Head</h1><p>One&nbsp;two</p><ul><li>a</li><li>b</li></ul></body></html>"
        assertEquals("Hi & bye", WebTools.extractTitle(html))
        val t = WebTools.htmlToText(html)
        assertTrue(t.contains("# Head")); assertTrue(t.contains("One two")); assertTrue(t.contains("- a")); assertFalse(t.contains("x()")); assertFalse(t.contains("menu"))
        for (bad in listOf("http://localhost/x", "http://127.0.0.1/", "http://192.168.1.2/", "http://10.0.0.1/", "http://a.local/", "http://user:p@example.com/"))
            assertThrows(WebToolError::class.java, { WebTools.assertPublicHttpUrl(bad) }, bad)
        assertThrows(WebToolError::class.java) { WebTools.assertPublicHttpUrl("ftp://example.com") }
        assertEquals("example.com", WebTools.assertPublicHttpUrl("https://example.com/a").host)
        // 中30 SSRF 绕过用例：尾点 localhost、异形 IPv4、IPv4-mapped IPv6、保留/组播/文档段、内网后缀
        for (bad in listOf("http://localhost./x", "http://sub.localhost./", "http://2130706433/", "http://0x7f000001/",
            "http://0177.0.0.1/", "http://[::ffff:127.0.0.1]/", "http://[0:0:0:0:0:ffff:7f00:1]/", "http://[::1]/",
            "http://[fe80::1]/", "http://[fd00::1]/", "http://[ff02::1]/", "http://[2001:db8::1]/",
            "http://198.18.0.1/", "http://224.0.0.1/", "http://240.0.0.1/", "http://169.254.169.254/latest/meta-data/",
            "http://100.64.0.1/", "http://172.31.255.255/", "http://nas.internal/", "http://router.home.arpa/",
            "http://[64:ff9b::a9fe:a9fe]/", "http://0.0.0.0/"))
            assertThrows(WebToolError::class.java, { WebTools.assertPublicHttpUrl(bad) }, bad)
        // 公网地址（含尾点域名、公网 IP）放行
        assertEquals("example.com.", WebTools.assertPublicHttpUrl("https://example.com./a").host)
        assertEquals("8.8.8.8", WebTools.assertPublicHttpUrl("https://8.8.8.8/a").host)
        assertFalse(WebTools.isNonPublicIpLiteral("8.8.8.8")); assertTrue(WebTools.isNonPublicIpLiteral("::ffff:10.0.0.1"))
        val (txt, cut) = WebTools.truncateText("x".repeat(25_000)); assertTrue(cut); assertTrue(txt.contains("已截断"))
        assertEquals(128, WebTools.clampQuery("y".repeat(300)).length)
    }

    @Test fun searchServicesPersistWithBook() {
        val b = AiBook(); assertEquals(listOf("deepseek", "bocha", "tavily"), b.data.searchServices.map { it.id })
        b.data = b.data.copy(searchServices = b.data.searchServices + SearchService("jina", "jina", enabled = false))
        val back = AiBook.decode(AiBook.encode(b))
        assertEquals(4, back.data.searchServices.size); assertFalse(back.data.searchServices.last().enabled)
        assertFalse(AiBook.encode(b).contains("sk-"))
    }
}
