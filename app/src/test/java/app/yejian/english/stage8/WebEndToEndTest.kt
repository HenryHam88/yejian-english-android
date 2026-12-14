package app.yejian.english.stage8

import app.yejian.english.ai.ConfiguredSenseAi
import app.yejian.english.ai.fake.FakeMode
import app.yejian.english.ai.fake.FakeSenseAi
import app.yejian.english.ai.web.*
import app.yejian.english.domain.ai.AiSenseRequest
import app.yejian.english.domain.importer.WebArticle
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** ham 剩余能力：自定义搜索接口、联网模型、搜索链接入点词补义（含深度搜索读网页）、网页链接导入。 */
class WebEndToEndTest {
    private val c = OkHttpClient()

    @Test fun customGetWithQueryKeyAndMapping() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().body("{\"data\":{\"items\":[{\"name\":\"A\",\"link\":\"https://a.com\",\"desc\":\"aa\"},{\"name\":\"B\",\"link\":\"\"}]}}").build())
            val svc = SearchService("custom", "custom", baseUrl = srv.url("/search?fixed=1").toString(),
                custom = CustomApi(method = "GET", queryParam = "query", countParam = "n", keyIn = "query", keyName = "token", headers = "X-App: yejian\nX-Key: {key}",
                    results = "data.items", title = "name", url = "link", snippet = "snippet|desc"))
            val r = WebTools.search(svc, "K1", "hello world", 5, c)
            assertEquals(1, r.size); assertEquals("A", r[0].title); assertEquals("aa", r[0].snippet)
            val req = srv.takeRequest()
            assertEquals("hello world", req.url.queryParameter("query")); assertEquals("5", req.url.queryParameter("n")); assertEquals("K1", req.url.queryParameter("token")); assertEquals("1", req.url.queryParameter("fixed"))
            assertEquals("yejian", req.headers["X-App"]); assertEquals("K1", req.headers["X-Key"])
            // POST 模板 + Bearer + 根数组 $
            srv.enqueue(MockResponse.Builder().body("[{\"title\":\"T\",\"url\":\"https://t.com\",\"content\":\"ccc\"}]").build())
            val post = svc.copy(custom = CustomApi(method = "POST", bodyTemplate = "{\"q\":\"{query}\",\"num\":{count}}", keyIn = "bearer", results = "$", content = "content"))
            val r2 = WebTools.search(post, "K2", "say \"hi\"", 3, c)
            assertEquals("ccc", r2[0].content)
            val req2 = srv.takeRequest(); assertEquals("Bearer K2", req2.headers["Authorization"])
            val body = Json.parseToJsonElement(req2.body!!.utf8()).jsonObject
            assertEquals("say \"hi\"", body["q"]!!.jsonPrimitive.content); assertEquals(3, body["num"]!!.jsonPrimitive.int)
            // 映射错误：bad_mapping，测试显示原因
            srv.enqueue(MockResponse.Builder().body("{\"x\":1}").build())
            val bad = WebTools.testService(svc, "K1", c)
            assertFalse(bad.ok); assertTrue(bad.message.contains("结果映射不正确"))
        } finally { srv.close() }
        assertThrows(WebToolError::class.java) { WebTools.buildCustomRequest(CustomApi(method = "POST", bodyTemplate = "{q:{query}}"), "https://x.com", "", "q", 1) }
        // 需要密钥但没填
        val nk = WebTools.testService(SearchService("custom", "custom", baseUrl = "https://x.com", custom = CustomApi(keyIn = "header")), "", c)
        assertFalse(nk.ok); assertNull(nk.latencyMs)
    }

    @Test fun webModelSearchParsesAnswerAndCitations() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().body("{\"choices\":[{\"message\":{\"content\":\"Answer text\",\"annotations\":[{\"url_citation\":{\"url\":\"https://c.com\",\"title\":\"C\"}}]}}],\"search_results\":[{\"title\":\"S\",\"url\":\"https://s.com\",\"snippet\":\"ss\"}],\"citations\":[\"https://s.com\",\"https://d.com\"]}").build())
            val svc = SearchService("model", "model", baseUrl = srv.url("/v1").toString(), modelId = "sonar", extraBody = "{\"enable_search\":true}")
            val r = WebTools.search(svc, "pk", "what is x", 5, c)
            assertEquals("模型回答", r[0].site); assertEquals("https://s.com", r[0].url); assertEquals(listOf("https://s.com", "https://d.com", "https://c.com"), r.drop(1).map { it.url })
            val req = srv.takeRequest(); assertEquals("/v1/chat/completions", req.url.encodedPath); assertEquals("Bearer pk", req.headers["Authorization"])
            val body = Json.parseToJsonElement(req.body!!.utf8()).jsonObject
            assertEquals(true, body["enable_search"]!!.jsonPrimitive.boolean); assertEquals("sonar", body["model"]!!.jsonPrimitive.content); assertEquals(false, body["stream"]!!.jsonPrimitive.boolean)
        } finally { srv.close() }
        val e = runCatching { runBlocking { WebTools.search(SearchService("model", "model", baseUrl = "https://x.com/v1"), "", "q", 3, c) } }.exceptionOrNull()
        assertTrue(e is WebToolError && e.message!!.contains("还没有选择模型"))
        val bad = runCatching { runBlocking { WebTools.search(SearchService("model", "model", baseUrl = "https://x.com/v1", modelId = "m", extraBody = "[1]"), "", "q", 3, c) } }.exceptionOrNull()
        assertTrue(bad is WebToolError && bad.message!!.contains("额外请求参数"))
    }

    @Test fun searxngEnginesAndModelListPull() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().body("{\"engines\":[{\"name\":\"google\",\"categories\":[\"general\"]},{\"name\":\"arxiv\",\"categories\":[\"science\"],\"enabled\":false}],\"categories\":[\"general\",\"science\"]}").build())
            val (e, cats) = WebTools.pullSearxngConfig(srv.url("/").toString(), "", c)
            assertEquals(listOf("google", "arxiv"), e); assertEquals(listOf("general", "science"), cats)
            assertEquals("/config", srv.takeRequest().url.encodedPath)
            srv.enqueue(MockResponse.Builder().body("{\"results\":[{\"title\":\"X\",\"url\":\"https://x.com\",\"content\":\"c\"}]}").build())
            WebTools.search(SearchService("searxng", "searxng", baseUrl = srv.url("/").toString(), engines = listOf("google"), categories = listOf("general")), "", "q", 3, c)
            val q = srv.takeRequest().url
            assertEquals("google", q.queryParameter("engines")); assertEquals("general", q.queryParameter("categories")); assertEquals("json", q.queryParameter("format"))
            srv.enqueue(MockResponse.Builder().body("{\"data\":[{\"id\":\"sonar\"},{\"id\":\"sonar-pro\"},{\"id\":\"sonar\"}]}").build())
            assertEquals(listOf("sonar", "sonar-pro"), WebTools.pullModelList(srv.url("/v1/chat/completions").toString(), "k", c))
            assertEquals("/v1/models", srv.takeRequest().url.encodedPath)
        } finally { srv.close() }
    }

    @Test fun chainEmptyResultIsNotAnError() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().body("{\"results\":[]}").build())
            srv.enqueue(MockResponse.Builder().code(500).body("x").build())
            val a = SearchService("searxng", "searxng", baseUrl = srv.url("/").toString())
            val (used, res) = WebTools.searchChain(listOf(a to "", a.copy(id = "b") to ""), "q", 3, c)
            assertEquals("searxng", used.id); assertTrue(res.isEmpty())
        } finally { srv.close() }
    }

    @Test fun senseAiUsesSearchChainAndDeepFetch() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            val content = "```json" + "\n" + buildJsonObject { put("headword", "break down"); put("contextMeaningZh", "（车辆）抛锚"); put("evidence", "the car"); put("senseId", "bd.machine") }.toString() + "\n```"
            srv.enqueue(MockResponse.Builder().body(buildJsonObject { putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", content) } } } }.toString()).build())
            var searched: String? = null; val fetched = ArrayList<String>()
            val results = listOf(WebSearchResult("Cambridge", "https://dictionary.cambridge.org/x", "break down: to stop working"), WebSearchResult("Other", "https://o.com", "o"), WebSearchResult("Third", "https://t.com", "t"))
            val ai = ConfiguredSenseAi(FakeSenseAi(), target = { ConfiguredSenseAi.Target(srv.url("/v1").toString(), "sk-x", "deepseek-chat", "deepseek", null, web = true) },
                webContext = { q -> searched = q; WebAugment.gatherOutcome(q, deep = true, search = { _, _ -> SearchService("tavily", "tavily") to results },
                    fetch = { u -> fetched += u; FetchedPage(u, "Page " + u, "Full page text about break down for " + u, false, "local") }) }, client = c)
            assertEquals("deepseek-chat", ai.modelId); assertEquals("sense-v3+web", ai.promptVersion); assertTrue(ai.isLive)
            val req = AiSenseRequest("broke down", "break down", "Our car broke down on the highway.", listOf("bd.machine", "bd.fail"))
            val r = ai.contextSense(req)
            assertEquals("（车辆）抛锚", r.contextMeaningZh); assertEquals("bd.machine", r.senseId); assertTrue(r.evidence.contains("联网参考"))
            assertTrue(searched!!.contains("break down")); assertEquals(listOf("https://dictionary.cambridge.org/x", "https://o.com"), fetched)
            val body = Json.parseToJsonElement(srv.takeRequest().body!!.utf8()).jsonObject
            val sys = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content
            val user = body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content
            // 中25：联网资料只进 user 定界数据块，不进 system
            assertTrue(sys.contains("strictly as data")); assertFalse(sys.contains("Full page text"))
            assertTrue(user.contains("<data name=\"web\">")); assertTrue(user.contains("Tavily")); assertTrue(user.contains("网页正文 1")); assertTrue(user.contains("Full page text"))
            assertEquals(setOf("model", "messages", "stream", "response_format"), body.keys)
            assertNotNull(ai.lastWeb)
        } finally { srv.close() }
        // 模拟模式 / 未配置：走本地替身
        val fake = FakeSenseAi(FakeMode.NORMAL)
        val off = ConfiguredSenseAi(fake, target = { null }, webContext = { WebAugment.GatherOutcome(null, "off") })
        assertEquals("fake-local", off.serviceId); assertFalse(off.isLive)
        val on = ConfiguredSenseAi(fake, target = { ConfiguredSenseAi.Target("https://api.deepseek.com", "k", "m", "deepseek", null, false) }, webContext = { WebAugment.GatherOutcome(null, "off") })
        assertEquals("api.deepseek.com", on.serviceId); assertEquals("sense-v3", on.promptVersion)
        on.mode = FakeMode.OFFLINE; assertFalse(on.isLive)
        // 普通联网搜索不读网页；搜索失败时不带资料
        var fetchedCount = 0
        val ctx = WebAugment.gather("q", deep = false, search = { _, _ -> SearchService("bocha", "bocha") to listOf(WebSearchResult("A", "https://a.com", "s")) }, fetch = { u -> fetchedCount++; FetchedPage(u, "", "x", false, "local") })
        assertEquals(0, fetchedCount); assertEquals(1, ctx!!.results.size)
        assertNull(WebAugment.gather("q", true, search = { _, _ -> throw WebToolError("x", "auth") }, fetch = { error("no") }))
    }

    @Test fun urlImportExtractsCleanEnglish() = runBlocking {
        val html = "<html><head><title>Why Sleep Matters - The Science Weekly</title></head><body><nav>Home News Sign in</nav><article>" +
            "<h1>Why sleep matters</h1><p>Sleep is not a luxury. It is a biological necessity that shapes how we learn and remember.</p>" +
            "<p>Subscribe to our newsletter</p><p>Researchers found that students who slept eight hours remembered more words the next day.</p>" +
            "<table><tr><td>a</td><td>b</td></tr></table><p>这是一段中文说明，不应该进入英文文章。</p>" + "<p>" + "filler ".repeat(80) + "end.</p></article><footer>© 2026</footer></body></html>"
        val title = WebTools.extractTitle(html); val text = WebTools.htmlToText(html)
        val (t, ps) = WebArticle.extract(title, "https://science.example.com/sleep", text)!!
        assertEquals("Why Sleep Matters", t)
        assertTrue(ps.first().startsWith("Sleep is not a luxury.")); assertTrue(ps.any { it.startsWith("Researchers found") })
        assertTrue(ps.none { it.contains("Subscribe") || it.contains("中文") || it.contains("|") })
        assertNull(WebArticle.extract("x", "https://a.com", "只有中文内容。没有英文。"))
        assertEquals("a.com", WebArticle.cleanTitle("", "https://a.com/x"))
        // 抓取走 DeepSeek 接口（本机地址不能直接抓，模拟 DeepSeek fetch）
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().body(buildJsonObject { put("title", "Example Domain"); put("content", "This domain is for use in illustrative examples in documents. You may use this domain in literature without asking.") }.toString()).build())
            val page = WebTools.fetchPageDeepSeek("https://example.com", "sk", srv.url("/v1").toString(), c)
            assertEquals("deepseek", page.via)
            val (t2, ps2) = WebArticle.extract(page.title, page.url, page.content)!!
            assertEquals("Example Domain", t2); assertEquals(1, ps2.size)
            assertEquals("/v1/tools/fetch", srv.takeRequest().url.encodedPath)
        } finally { srv.close() }
        assertThrows(WebToolError::class.java) { runBlocking { WebTools.fetchPage("http://192.168.0.1/x") } }
    }
}
