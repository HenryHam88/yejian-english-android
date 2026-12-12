package app.yejian.english.ai.web

import app.yejian.english.ai.config.ChannelTestError
import app.yejian.english.ai.config.ChannelTestErrorType
import app.yejian.english.ai.config.ConnResult
import app.yejian.english.ai.config.ConnTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * 联网搜索 / 网页抓取（移植自 ham apps/electron/src/main/lib/web-tools）：
 * 多个搜索服务按顺序组成「搜索链」，前一个失败（密钥无效 / 余额不足 / 限流 / 网络 / 无结果）自动换下一个；
 * 网页抓取先在本机抓取并提取正文，失败或正文过短时改用 DeepSeek 抓取接口。
 */
enum class SearchKind(val label: String, val needsKey: Boolean = true, val hasBase: Boolean = false, val hasCx: Boolean = false, val site: String = "", val desc: String = "") {
    deepseek("DeepSeek 搜索", hasBase = true, site = "platform.deepseek.com", desc = "约 5 元 / 千次。官方接口在未单独填密钥时会复用官方 DeepSeek 服务商的密钥；填了其它接口地址时必须填写该地址自己的密钥。"),
    bocha("博查搜索", site = "open.bochaai.com", desc = "国内结果好，新用户有免费额度。"),
    tavily("Tavily", site = "tavily.com", desc = "面向 AI 的搜索，海外。"),
    brave("Brave Search", site = "brave.com/search/api", desc = "独立索引，隐私友好，有免费档。"),
    exa("Exa", site = "exa.ai", desc = "语义搜索，结果带正文片段。"),
    serper("Serper（Google）", site = "serper.dev", desc = "Google 搜索结果的 API，按次计费，有免费额度。"),
    jina("Jina 搜索", site = "jina.ai", desc = "s.jina.ai，有免费额度。"),
    google("Google 自定义搜索", hasCx = true, site = "console.cloud.google.com", desc = "Programmable Search Engine：需要 API 密钥和搜索引擎 ID（cx）。每天 100 次免费。"),
    searxng("SearXNG（自建）", needsKey = false, hasBase = true, site = "docs.searxng.org", desc = "自己部署的 SearXNG，需开启 JSON 格式（settings.yml 的 search.formats 含 json）。密钥可选。"),
    custom("自定义搜索接口", needsKey = false, hasBase = true, site = "", desc = "任意 HTTP 搜索 API：自己填地址、密钥放哪里、结果字段怎么对应。"),
    model("联网模型", needsKey = false, site = "", desc = "OpenAI 兼容的联网模型（Perplexity sonar、通义千问 enable_search 等）：搜索时把问题发给模型，用它的回答和引用来源当作结果。");
}

/** 自定义搜索接口（ham CustomApiConfig）。 */
@Serializable
data class CustomApi(
    val method: String = "GET", val queryParam: String = "q", val countParam: String = "", val bodyTemplate: String = "",
    /** none / header / query / bearer */
    val keyIn: String = "bearer", val keyName: String = "",
    /** 每行一个「名称: 值」，值里可用 {key}。 */
    val headers: String = "",
    val results: String = "results", val title: String = "title", val url: String = "url", val snippet: String = "snippet|description", val content: String = "",
)

@Serializable
data class SearchService(val id: String, val kind: String, val enabled: Boolean = true, val baseUrl: String = "", val cx: String = "",
                         val name: String = "", val custom: CustomApi? = null,
                         /** 联网模型：用哪个已添加的服务商 / 模型，以及合并进请求体的额外参数（JSON 对象）。 */
                         val providerId: String = "", val modelId: String = "", val extraBody: String = "",
                         /** SearXNG：勾选使用的引擎 / 分类，以及上次「拉取」到的可选项；联网模型（自定义地址）：上次拉取到的模型。 */
                         val engines: List<String> = emptyList(), val categories: List<String> = emptyList(),
                         val availEngines: List<String> = emptyList(), val availCategories: List<String> = emptyList(), val availModels: List<String> = emptyList()) {
    val k: SearchKind get() = runCatching { SearchKind.valueOf(kind) }.getOrDefault(SearchKind.deepseek)
    val label: String get() = name.trim().ifEmpty { k.label }
    companion object {
        /** 与 ham 的默认链一致：DeepSeek → 博查 → Tavily（没有密钥的会被跳过）。 */
        val defaults = listOf(SearchService("deepseek", "deepseek"), SearchService("bocha", "bocha"), SearchService("tavily", "tavily"))
    }
}

data class WebSearchResult(val title: String, val url: String, val snippet: String, val content: String? = null, val site: String? = null, val date: String? = null)
data class FetchedPage(val url: String, val title: String, val content: String, val truncated: Boolean, val via: String)

class WebToolError(message: String, val code: String, val status: Int? = null, val body: String = "") : Exception(message)

object WebTools {
    const val SEARCH_TIMEOUT_MS = 20_000L
    const val FETCH_MAX_BYTES = 3 * 1024 * 1024
    const val FETCH_MAX_CHARS = 20_000
    const val DEFAULT_DEEPSEEK_TOOLS_BASE = "https://api.deepseek.com/v1"
    private const val SNIPPET = 200
    private const val CONTENT = 900
    private val JSONT = "application/json".toMediaType()
    val client: OkHttpClient by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build() }

    fun normalizeDeepSeekBase(raw: String?): String {
        val src = raw?.trim().orEmpty().ifEmpty { DEFAULT_DEEPSEEK_TOOLS_BASE }
        val u = src.toHttpUrlOrNull() ?: throw WebToolError("接口地址不是有效的网址（需要以 http:// 或 https:// 开头）", "bad_request")
        var path = u.encodedPath.trimEnd('/')
        if (!Regex("/v\\d+$", RegexOption.IGNORE_CASE).containsMatchIn(path)) path += "/v1"
        val origin = u.scheme + "://" + u.host + (if (u.port != okhttp3.HttpUrl.defaultPort(u.scheme)) ":" + u.port else "")
        return origin + path
    }
    fun isOfficialDeepSeekBase(baseUrl: String?): Boolean = baseUrl.isNullOrBlank() || runCatching { normalizeDeepSeekBase(baseUrl).toHttpUrlOrNull()!!.host.lowercase().endsWith("deepseek.com") }.getOrDefault(false)
    /** 自定义地址不得复用官方 DeepSeek 服务商的密钥，避免把官方密钥发到别处。 */
    fun resolveDeepSeekKey(ownKey: String, baseUrl: String?, officialProviderKey: String): String = ownKey.trim().ifEmpty { if (isOfficialDeepSeekBase(baseUrl)) officialProviderKey.trim() else "" }
    fun deepseekToolsUrl(baseUrl: String?, kind: String) = normalizeDeepSeekBase(baseUrl) + "/tools/" + kind

    fun clampQuery(q: String): String { val t = q.replace(Regex("\\s+"), " ").trim(); val cps = t.codePoints().toArray(); return String(cps, 0, minOf(cps.size, 128)) }
    fun clip(s: String?, n: Int): String = if (s.isNullOrEmpty()) "" else if (s.length > n) s.take(n) + "…" else s

    fun statusError(service: String, status: Int, body: String): WebToolError {
        val brief = body.replace(Regex("\\s+"), " ").take(200)
        val type = ChannelTestError.classifyHttpStatus(status, body)
        val msg = when (type) {
            ChannelTestErrorType.auth, ChannelTestErrorType.permission -> service + " 的 API 密钥无效或没有权限（HTTP " + status + "）。请检查密钥"
            ChannelTestErrorType.quota -> service + " 余额不足（HTTP " + status + "）：" + brief
            ChannelTestErrorType.rate_limit -> service + " 请求过于频繁（HTTP " + status + "）：" + brief
            ChannelTestErrorType.bad_request -> service + " 拒绝了请求（HTTP " + status + "）：" + brief
            else -> service + " 返回错误（HTTP " + status + "）：" + brief
        }
        return WebToolError(msg, type.name, status, body)
    }
    fun describeNetworkError(e: Throwable, target: String): WebToolError = when {
        e is WebToolError -> e
        ChannelTestError.classifyThrowable(e) == ChannelTestErrorType.timeout -> WebToolError("连接 " + target + " 超时，请检查网络后重试", "timeout")
        e is java.net.UnknownHostException || e is java.net.ConnectException -> WebToolError("网络不可用，无法连接 " + target + "。请检查网络连接", "network")
        else -> WebToolError("请求 " + target + " 失败：" + (e.message ?: e.toString()), "network")
    }

    suspend fun requestJson(service: String, url: String, method: String = "POST", headers: Map<String, String> = emptyMap(), body: JsonElement? = null, c: OkHttpClient = client): JsonElement = withContext(Dispatchers.IO) {
        val rb = try { Request.Builder().url(url) } catch (e: IllegalArgumentException) { throw WebToolError("接口地址不是有效的网址", "bad_request") }
        rb.header("Accept", "application/json"); headers.forEach { (k, v) -> rb.header(k, v) }
        if (method == "GET") rb.get() else rb.post((body ?: JsonObject(emptyMap())).toString().toRequestBody(JSONT))
        val (code, text) = try { c.newCall(rb.build()).execute().use { r -> r.code to r.body.string() } } catch (e: Exception) { throw describeNetworkError(e, service) }
        if (code !in 200..299) throw statusError(service, code, text)
        try { Json.parseToJsonElement(text) } catch (e: Exception) { throw WebToolError(service + " 返回了无法解析的响应（不是 JSON）：" + text.replace(Regex("\\s+"), " ").take(80), "bad_mapping") }
    }

    private fun JsonElement?.str(): String = when (this) { is JsonPrimitive -> if (this is JsonNull) "" else content; is JsonArray -> joinToString(" ") { it.str() }; else -> "" }
    private fun JsonElement?.at(path: String): JsonElement? { var cur = this; for (p in path.split('.')) { cur = (cur as? JsonObject)?.get(p) ?: return null }; return cur }
    /** ham getPath：a.b[0].c、a.b.0.c、$.a；空路径或 $ 表示根。 */
    fun getPath(root: JsonElement?, path: String): JsonElement? {
        val p = path.trim().replace(Regex("""^\$\.?"""), ""); if (p.isEmpty()) return root
        var cur = root
        for (part in p.replace(Regex("""\[(\d+)]"""), ".$1").split('.').filter { it.isNotEmpty() }) {
            cur = when (cur) { is JsonObject -> cur[part]; is JsonArray -> part.toIntOrNull()?.let { cur.getOrNull(it) }; else -> null } ?: return null
        }
        return cur
    }
    /** 路径可用 | 写多个候选，取第一个有值的。 */
    fun pick(item: JsonElement?, path: String?): String { if (path.isNullOrBlank()) return ""
        for (cand in path.split('|')) { val t = getPath(item, cand).str(); if (t.isNotEmpty()) return t }; return "" }

    fun mapCustomResults(data: JsonElement, m: CustomApi, service: String): List<WebSearchResult> {
        val arr = getPath(data, m.results) as? JsonArray ?: throw WebToolError(service + " 的结果映射不正确：路径「" + m.results.ifBlank { "$" } + "」没有指向数组。请用「测试搜索」核对返回内容与映射", "bad_mapping")
        val out = arr.mapNotNull { it -> val u = pick(it, m.url); if (u.isEmpty()) null else { val content = pick(it, m.content); val snip = pick(it, m.snippet)
            WebSearchResult(pick(it, m.title).ifEmpty { u }, u, clip(snip.ifEmpty { content }, SNIPPET), if (content.isNotEmpty()) clip(content, CONTENT) else null) } }
        if (arr.isNotEmpty() && out.isEmpty()) throw WebToolError(service + " 的结果映射不正确：返回了 " + arr.size + " 条，但按路径「" + m.url + "」取不到网址", "bad_mapping")
        return out
    }

    private fun jsonEscape(v: String) = JsonPrimitive(v).toString().let { it.substring(1, it.length - 1) }

    /** ham buildCustomRequest：返回 (url, method, headers, body)。 */
    fun buildCustomRequest(cfg: CustomApi, baseUrl: String, key: String, query: String, count: Int): Triple<String, Map<String, String>, String?> {
        val u = baseUrl.trim().toHttpUrlOrNull() ?: throw WebToolError("接口地址不是有效的网址：" + baseUrl, "bad_request")
        val b = u.newBuilder(); val headers = LinkedHashMap<String, String>()
        cfg.headers.lines().forEach { l -> val i = l.indexOf(':'); if (i > 0) { val n = l.substring(0, i).trim(); if (n.isNotEmpty()) headers[n] = l.substring(i + 1).trim().replace("{key}", key) } }
        if (key.isNotEmpty()) when (cfg.keyIn) {
            "bearer" -> headers["Authorization"] = "Bearer " + key
            "header" -> headers[cfg.keyName.trim().ifEmpty { "X-API-KEY" }] = key
            "query" -> b.setQueryParameter(cfg.keyName.trim().ifEmpty { "api_key" }, key)
        }
        if (cfg.method.uppercase() == "GET") {
            b.setQueryParameter(cfg.queryParam.trim().ifEmpty { "q" }, query)
            if (cfg.countParam.isNotBlank()) b.setQueryParameter(cfg.countParam.trim(), count.toString())
            return Triple(b.build().toString(), headers, null)
        }
        val tpl = cfg.bodyTemplate.trim().ifEmpty { "{\"q\":\"{query}\",\"num\":{count}}" }
        val body = tpl.replace("{query}", jsonEscape(query)).replace("{count}", count.toString()).replace("{key}", jsonEscape(key))
        runCatching { Json.parseToJsonElement(body) }.getOrElse { throw WebToolError("请求体模板不是有效的 JSON（注意 {query} 要放在引号里，{count} 不加引号）", "bad_request") }
        return Triple(b.build().toString(), headers, body)
    }

    private fun modelBase(baseUrl: String): String { baseUrl.trim().toHttpUrlOrNull() ?: throw WebToolError("接口地址不是有效的网址：" + baseUrl, "bad_request")
        return baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions") }

    /** ham parseModelAnswer：模型回答 + 引用来源（Perplexity search_results / citations、通义 search_info、OpenAI annotations）。 */
    fun parseModelAnswer(d: JsonElement, query: String): List<WebSearchResult> {
        val msg = getPath(d, "choices.0.message") as? JsonObject
        val answer = msg?.get("content").str().trim()
        val sources = LinkedHashMap<String, Triple<String, String, String?>>()
        fun add(url: JsonElement?, title: JsonElement? = null, snippet: JsonElement? = null, date: JsonElement? = null) { val u = url.str()
            if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(u) || sources.containsKey(u)) return
            sources[u] = Triple(title.str().ifEmpty { u }, snippet.str(), date.str().ifEmpty { null }) }
        ((d as? JsonObject)?.get("search_results") as? JsonArray)?.forEach { r -> val o = r as? JsonObject ?: return@forEach; add(o["url"], o["title"], o["snippet"], o["date"]) }
        ((d as? JsonObject)?.get("citations") as? JsonArray)?.forEach { c -> if (c is JsonPrimitive) add(c) else (c as? JsonObject)?.let { add(it["url"], it["title"]) } }
        (getPath(d, "search_info.search_results") as? JsonArray)?.forEach { r -> val o = r as? JsonObject ?: return@forEach; add(o["url"], o["title"], o["snippet"] ?: o["site_name"]) }
        (msg?.get("annotations") as? JsonArray)?.forEach { a -> val o = a as? JsonObject ?: return@forEach; val c = (o["url_citation"] as? JsonObject) ?: o; add(c["url"], c["title"]) }
        val out = ArrayList<WebSearchResult>()
        if (answer.isNotEmpty()) out += WebSearchResult("「" + clip(query, 30) + "」联网回答", sources.keys.firstOrNull() ?: "", clip(answer, SNIPPET), clip(answer, 3000), "模型回答")
        sources.forEach { (u, v) -> out += WebSearchResult(v.first, u, clip(v.second, SNIPPET), date = v.third) }
        return out
    }

    suspend fun searchViaModel(svc: SearchService, key: String, query: String, c: OkHttpClient = client): List<WebSearchResult> {
        if (svc.baseUrl.isBlank()) throw WebToolError(svc.label + " 还没有选择服务商（接口地址为空）", "not_configured")
        if (svc.modelId.isBlank()) throw WebToolError(svc.label + " 还没有选择模型", "not_configured")
        val extra: JsonObject = if (svc.extraBody.isBlank()) JsonObject(emptyMap()) else runCatching { Json.parseToJsonElement(svc.extraBody) as JsonObject }.getOrElse { throw WebToolError(svc.label + " 的额外请求参数不是有效的 JSON 对象", "bad_request") }
        val body = buildJsonObject { put("model", svc.modelId); putJsonArray("messages") { addJsonObject { put("role", "user"); put("content", query) } }; put("stream", false); extra.forEach { (k, v) -> put(k, v) } }
        val mc = c.newBuilder().callTimeout(60, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
        return parseModelAnswer(requestJson(svc.label, modelBase(svc.baseUrl) + "/chat/completions", headers = if (key.isNotBlank()) mapOf("Authorization" to "Bearer " + key.trim()) else emptyMap(), body = body, c = mc), query)
    }

    /** ham usable：去掉没有网址的条目（模型回答条目除外）。 */
    fun usable(r: List<WebSearchResult>) = r.filter { it.url.isNotEmpty() || !it.content.isNullOrEmpty() }.map { it.copy(title = it.title.ifEmpty { it.url.ifEmpty { "（无标题）" } }) }
    private fun JsonElement?.arr(path: String): List<JsonObject> = (this.at(path) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    /** 用一个服务搜索。[key] 已解析好（DeepSeek 可复用官方服务商的密钥）。 */
    suspend fun search(svc: SearchService, key: String, query: String, count: Int = 8, c: OkHttpClient = client): List<WebSearchResult> {
        val q = clampQuery(query); if (q.isEmpty()) throw WebToolError("搜索词不能为空", "bad_request")
        val n = count.coerceIn(1, 20); val L = svc.label
        if (svc.k.needsKey && key.isBlank()) throw WebToolError(L + " 还没有填写 API 密钥", "not_configured")
        if (svc.k == SearchKind.model) return searchViaModel(svc, key, q, c)
        if (svc.k == SearchKind.custom) {
            if (svc.baseUrl.isBlank()) throw WebToolError(L + " 还没有填写接口地址", "not_configured")
            val cfg = svc.custom ?: throw WebToolError(L + " 还没有配置请求与结果映射", "not_configured")
            if (cfg.keyIn != "none" && key.isBlank()) throw WebToolError(L + " 还没有填写 API 密钥", "not_configured")
            val (url, headers, body) = buildCustomRequest(cfg, svc.baseUrl, key.trim(), q, n)
            return mapCustomResults(requestJson(L, url, if (body == null) "GET" else "POST", headers, body?.let { Json.parseToJsonElement(it) }, c), cfg, L).take(n)
        }
        val bearer = mapOf("Authorization" to "Bearer " + key.trim())
        return when (svc.k) {
            SearchKind.deepseek -> requestJson(L, deepseekToolsUrl(svc.baseUrl, "search"), headers = bearer, body = buildJsonObject { put("query", q); put("count", n); put("need_content", false) }, c = c).arr("results").map { r ->
                val summary = (r["summary"] ?: r["content"]).str(); val snip = r["snippet"].str().trim().ifEmpty { summary }
                WebSearchResult(r["title"].str(), r["url"].str(), clip(snip.replace(Regex("\\s+"), " ").trim(), SNIPPET), clip(summary, CONTENT).ifEmpty { null }, r["site_name"].str().ifEmpty { null }, r["date"].str().ifEmpty { null }) }
            SearchKind.bocha -> { val d = requestJson(L, "https://api.bocha.cn/v1/web-search", headers = bearer, body = buildJsonObject { put("query", q); put("count", n); put("summary", true); put("freshness", "noLimit") }, c = c)
                val code = (d.at("code") as? JsonPrimitive)?.intOrNull
                if (code != null && code != 200) throw WebToolError("博查搜索返回错误（" + code + "）：" + (d.at("msg") ?: d.at("message")).str(), if (code == 401 || code == 403) "auth" else "unknown", code)
                d.arr("data.webPages.value").map { r -> WebSearchResult(r["name"].str(), r["url"].str(), r["snippet"].str(), clip(r["summary"].str(), CONTENT).ifEmpty { null }, r["siteName"].str().ifEmpty { null }, (r["datePublished"] ?: r["dateLastCrawled"]).str().ifEmpty { null }) } }
            SearchKind.tavily -> requestJson(L, "https://api.tavily.com/search", headers = bearer, body = buildJsonObject { put("query", q); put("max_results", n); put("search_depth", "basic") }, c = c).arr("results").map { r ->
                WebSearchResult(r["title"].str(), r["url"].str(), clip(r["content"].str(), SNIPPET), clip(r["content"].str(), CONTENT).ifEmpty { null }, date = r["published_date"].str().ifEmpty { null }) }
            SearchKind.brave -> requestJson(L, "https://api.search.brave.com/res/v1/web/search?q=" + enc(q) + "&count=" + n, "GET", mapOf("X-Subscription-Token" to key.trim()), c = c).arr("web.results").map { r ->
                WebSearchResult(r["title"].str(), r["url"].str(), clip(r["description"].str().replace(Regex("<[^>]+>"), ""), SNIPPET), clip(r["description"].str() + " " + r["extra_snippets"].str(), CONTENT).trim().ifEmpty { null }, (r["profile"] as? JsonObject)?.get("name").str().ifEmpty { null }, r["page_age"].str().ifEmpty { null }) }
            SearchKind.exa -> requestJson(L, "https://api.exa.ai/search", headers = mapOf("x-api-key" to key.trim()), body = buildJsonObject { put("query", q); put("numResults", n); putJsonObject("contents") { putJsonObject("text") { put("maxCharacters", CONTENT) } } }, c = c).arr("results").map { r ->
                val t = (r["text"] ?: r["summary"]).str(); WebSearchResult(r["title"].str(), r["url"].str(), clip(t, SNIPPET), clip(t, CONTENT).ifEmpty { null }, date = r["publishedDate"].str().ifEmpty { null }) }
            SearchKind.serper -> requestJson(L, "https://google.serper.dev/search", headers = mapOf("X-API-KEY" to key.trim()), body = buildJsonObject { put("q", q); put("num", n) }, c = c).arr("organic").map { r ->
                WebSearchResult(r["title"].str(), r["link"].str(), clip(r["snippet"].str(), SNIPPET), date = r["date"].str().ifEmpty { null }) }
            SearchKind.jina -> requestJson(L, "https://s.jina.ai/?q=" + enc(q), "GET", bearer + ("X-Respond-With" to "no-content"), c = c).arr("data").take(n).map { r ->
                WebSearchResult(r["title"].str(), r["url"].str(), clip((r["description"] ?: r["content"]).str(), SNIPPET), clip((r["content"] ?: r["description"]).str(), CONTENT).ifEmpty { null }, date = r["date"].str().ifEmpty { null }) }
            SearchKind.google -> { if (svc.cx.isBlank()) throw WebToolError(L + " 还没有填写搜索引擎 ID（cx）", "not_configured")
                requestJson(L, "https://www.googleapis.com/customsearch/v1?key=" + enc(key.trim()) + "&cx=" + enc(svc.cx.trim()) + "&q=" + enc(q) + "&num=" + minOf(n, 10), "GET", c = c).arr("items").map { r ->
                    WebSearchResult(r["title"].str(), r["link"].str(), clip(r["snippet"].str(), SNIPPET), site = r["displayLink"].str().ifEmpty { null }) } }
            SearchKind.custom, SearchKind.model -> emptyList()
            SearchKind.searxng -> { if (svc.baseUrl.isBlank()) throw WebToolError(L + " 还没有填写站点地址", "not_configured")
                val base = svc.baseUrl.trim().trimEnd('/').removeSuffix("/search")
                val extra = (if (svc.engines.isNotEmpty()) "&engines=" + enc(svc.engines.joinToString(",")) else "") + (if (svc.categories.isNotEmpty()) "&categories=" + enc(svc.categories.joinToString(",")) else "")
                requestJson(L, base + "/search?q=" + enc(q) + "&format=json" + extra, "GET", if (key.isNotBlank()) bearer else emptyMap(), c = c).arr("results").take(n).map { r ->
                    WebSearchResult(r["title"].str(), r["url"].str(), clip(r["content"].str(), SNIPPET), clip(r["content"].str(), CONTENT).ifEmpty { null }, r["engine"].str().ifEmpty { null }, r["publishedDate"].str().ifEmpty { null }) } }
        }
    }
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    const val NO_SEARCH_SERVICE_MESSAGE = "尚未配置可用的搜索服务：请到「设置 → AI 模型 → 搜索服务」添加并启用至少一个搜索服务（DeepSeek、博查、Tavily、Brave、Exa、Serper、Jina、Google、SearXNG、自定义接口或联网模型；已配置官方 DeepSeek 服务商时会自动复用其密钥）。网页读取无需配置，仍可使用。"

    /** ham searchChain：按顺序试，失败 / 无结果换下一个；有服务正常响应但没有结果时返回空列表；全部失败时报出每个服务的原因。 */
    suspend fun searchChain(chain: List<Pair<SearchService, String>>, query: String, count: Int = 8, c: OkHttpClient = client, onFallback: ((SearchService, String) -> Unit)? = null): Pair<SearchService, List<WebSearchResult>> {
        if (chain.isEmpty()) throw WebToolError(NO_SEARCH_SERVICE_MESSAGE, "not_configured")
        val errs = ArrayList<Pair<String, String>>(); var emptyFrom: SearchService? = null
        chain.forEachIndexed { i, (svc, key) ->
            try { val r = usable(search(svc, key, query, count, c)); if (r.isNotEmpty()) return svc to r
                if (emptyFrom == null) emptyFrom = svc; errs += svc.label to "没有返回结果"; if (i < chain.size - 1) onFallback?.invoke(svc, "没有返回结果") }
            catch (e: WebToolError) { errs += svc.label to e.message.orEmpty(); if (i < chain.size - 1) onFallback?.invoke(svc, e.message.orEmpty()) }
        }
        emptyFrom?.let { return it to emptyList() }
        val detail = errs.joinToString("；") { it.first + "：" + it.second }
        throw WebToolError(if (errs.size == 1) detail else "所有搜索服务都失败了（共 " + errs.size + " 个）——" + detail + "。请到「设置 → AI 模型 → 搜索服务」检查", "unknown")
    }

    fun formatSearchResults(results: List<WebSearchResult>): String = buildJsonArray { results.forEach { r -> addJsonObject { put("title", r.title); put("url", r.url); put("snippet", r.snippet); r.content?.let { put("content", it) }; r.site?.let { put("site", it) }; r.date?.let { put("date", it) } } } }.toString()

    // ===== 网页抓取 =====
    /** 只允许公网 http(s)；拒绝本机 / 局域网地址。 */
    fun assertPublicHttpUrl(raw: String): okhttp3.HttpUrl {
        val u = raw.trim().toHttpUrlOrNull() ?: throw WebToolError("不是有效的网址：" + raw, "bad_request")
        if (u.username.isNotEmpty() || u.password.isNotEmpty()) throw WebToolError("网址不能包含用户名或密码", "blocked")
        val h = u.host.lowercase().trim('[', ']')
        val privateV4 = Regex("^(127\\.|10\\.|0\\.|169\\.254\\.|192\\.168\\.|172\\.(1[6-9]|2\\d|3[01])\\.|100\\.(6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])\\.)")
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h == "::1" || h == "::" || privateV4.containsMatchIn(h) || Regex("^f[cd][0-9a-f]{2}:").containsMatchIn(h) || h.startsWith("fe80:"))
            throw WebToolError("出于安全考虑，不能抓取本机或局域网地址", "blocked")
        return u
    }
    private val ENT = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’", "hellip" to "…", "mdash" to "—", "ndash" to "–", "middot" to "·", "copy" to "©", "reg" to "®", "yen" to "¥", "times" to "×")
    fun decodeEntities(s: String): String = Regex("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+);").replace(s) { m -> val code = m.groupValues[1]
        if (code.startsWith("#")) { val n = if (code.length > 1 && (code[1] == 'x' || code[1] == 'X')) code.drop(2).toIntOrNull(16) else code.drop(1).toIntOrNull()
            if (n != null && n in 1..0x10FFFF) String(Character.toChars(n)) else m.value } else ENT[code.lowercase()] ?: m.value }
    fun extractTitle(html: String): String = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.let { decodeEntities(it.replace(Regex("\\s+"), " ").trim()) }.orEmpty()
    fun htmlToText(html: String): String {
        val I = RegexOption.IGNORE_CASE
        var s = html.replace(Regex("<!--[\\s\\S]*?-->"), "")
        s = Regex("<(script|style|noscript|svg|template|iframe|head|canvas|form|button|select)\\b[\\s\\S]*?</\\1>", I).replace(s, "")
        s = Regex("<(nav|footer|aside)\\b[\\s\\S]*?</\\1>", I).replace(s, "\n")
        val main = Regex("<article\\b[\\s\\S]*?</article>", I).find(s)?.value ?: Regex("<main\\b[\\s\\S]*?</main>", I).find(s)?.value
        if (main != null && main.length > 500) s = main
        s = Regex("<h([1-6])[^>]*>([\\s\\S]*?)</h\\1>", I).replace(s) { m -> "\n\n" + "#".repeat(m.groupValues[1].toInt()) + " " + m.groupValues[2].replace(Regex("<[^>]+>"), "").trim() + "\n\n" }
        s = Regex("<li[^>]*>", I).replace(s, "\n- ")
        s = Regex("<(br|hr)\\s*/?>", I).replace(s, "\n")
        s = Regex("</(p|div|section|article|ul|ol|table|blockquote|pre|header|main)>", I).replace(s, "\n\n")
        s = Regex("</(tr)>", I).replace(s, "\n")
        s = Regex("</(td|th)>", I).replace(s, " | ")
        s = Regex("<a\\b[^>]*>([\\s\\S]*?)</a>", I).replace(s) { it.groupValues[1] }
        s = s.replace(Regex("<[^>]+>"), "")
        s = decodeEntities(s)
        s = s.replace(Regex("[ \\t\\u000B\\f\\u00a0]+"), " ")
        s = s.split("\n").joinToString("\n") { it.trim() }
        s = s.replace(Regex("\n{3,}"), "\n\n")
        return s.trim()
    }
    fun truncateText(text: String, max: Int = FETCH_MAX_CHARS): Pair<String, Boolean> = if (text.length <= max) text to false else (text.take(max) + "\n\n…（内容过长，已截断，原文共约 " + text.length + " 字）") to true
    fun looksEmpty(p: FetchedPage) = p.content.replace(Regex("\\s+"), "").length < 200

    suspend fun fetchPageLocal(rawUrl: String, c: OkHttpClient = client): FetchedPage = withContext(Dispatchers.IO) {
        var url = assertPublicHttpUrl(rawUrl)
        var hop = 0
        while (true) {
            val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Mobile Safari/537.36 Yejian")
                .header("Accept", "text/html,application/xhtml+xml,text/plain,application/json;q=0.9,*/*;q=0.5").header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8").build()
            val resp = try { c.newCall(req).execute() } catch (e: Exception) { throw describeNetworkError(e, url.host) }
            resp.use { r ->
                val loc = r.header("Location")
                if (r.code in 300..399 && loc != null) { if (hop >= 5) throw WebToolError("网页跳转次数过多", "unknown"); hop++
                    url = assertPublicHttpUrl(url.resolve(loc)?.toString() ?: throw WebToolError("网页跳转地址无效", "bad_request")); return@use null }
                if (!r.isSuccessful) throw WebToolError("网页返回 HTTP " + r.code, if (r.code == 401 || r.code == 403) "blocked" else ChannelTestError.classifyHttpStatus(r.code).name, r.code)
                val ct = (r.header("Content-Type") ?: "").lowercase()
                if (ct.isNotEmpty() && !Regex("text/|html|xml|json|javascript").containsMatchIn(ct)) throw WebToolError("该链接不是网页（" + ct.substringBefore(';') + "），无法读取正文", "bad_request")
                val src = r.body.source(); src.request(FETCH_MAX_BYTES.toLong()); val bytes = src.buffer.let { b -> b.readByteArray(minOf(b.size, FETCH_MAX_BYTES.toLong())) }
                val cs = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(ct)?.groupValues?.get(1)
                    ?: Regex("<meta[^>]+charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).find(String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1))?.groupValues?.get(1) ?: "utf-8"
                val charset = runCatching { java.nio.charset.Charset.forName(if (cs.lowercase() in setOf("gb2312", "gbk")) "GB18030" else cs) }.getOrDefault(Charsets.UTF_8)
                val raw = String(bytes, charset)
                val isHtml = ct.contains("html") || Regex("^\\s*<(!doctype|html)", RegexOption.IGNORE_CASE).containsMatchIn(raw)
                val (text, trunc) = truncateText(if (isHtml) htmlToText(raw) else raw.trim())
                FetchedPage(url.toString(), if (isHtml) extractTitle(raw) else "", text, trunc, "local")
            }?.let { return@withContext it }
        }
        @Suppress("UNREACHABLE_CODE") throw IllegalStateException()
    }

    suspend fun fetchPageDeepSeek(rawUrl: String, key: String, baseUrl: String? = null, c: OkHttpClient = client): FetchedPage {
        val url = assertPublicHttpUrl(rawUrl)
        if (key.isBlank()) throw WebToolError("DeepSeek 网页抓取 还没有填写 API 密钥", "not_configured")
        val d = requestJson("DeepSeek 网页抓取", deepseekToolsUrl(baseUrl, "fetch"), headers = mapOf("Authorization" to "Bearer " + key.trim()), body = buildJsonObject { put("url", url.toString()) }, c = c)
        val (text, trunc) = truncateText(d.at("content").str().trim())
        return FetchedPage(url.toString(), d.at("title").str(), text, trunc, "deepseek")
    }

    /** 先本机抓取；失败（地址被拒除外）或正文过短时改用 DeepSeek 抓取接口。 */
    suspend fun fetchPage(rawUrl: String, deepseekKey: String = "", deepseekBase: String? = null, c: OkHttpClient = client): FetchedPage {
        var local: FetchedPage? = null; var localErr: WebToolError? = null
        try { local = fetchPageLocal(rawUrl, c); if (!looksEmpty(local)) return local } catch (e: WebToolError) { if (e.code == "blocked" && e.status == null) throw e; localErr = e }
        if (deepseekKey.isNotBlank()) try { val p = fetchPageDeepSeek(rawUrl, deepseekKey, deepseekBase, c); if (local == null || p.content.length > local.content.length) return p } catch (e: WebToolError) { if (local == null) throw WebToolError((localErr?.message ?: "") + "；" + e.message, e.code, e.status) }
        return local ?: throw (localErr ?: WebToolError("抓取失败", "unknown"))
    }

    // ===== 测试连接（与 ham testSearchService 相同：真实搜一次；DeepSeek 另测网页抓取） =====
    const val TEST_QUERY = "Yejian English"
    private fun typeOf(e: WebToolError): ChannelTestErrorType = runCatching { ChannelTestErrorType.valueOf(e.code) }.getOrElse { when (e.code) {
        "not_configured" -> if (e.message.orEmpty().contains("密钥")) ChannelTestErrorType.auth else ChannelTestErrorType.bad_request
        "blocked" -> ChannelTestErrorType.permission; "bad_mapping" -> ChannelTestErrorType.bad_request; else -> ChannelTestErrorType.unknown } }

    /** ham testSearchService：真实搜一次（「Yejian English」）；DeepSeek 另测网页抓取，两者都通才算通过。 */
    suspend fun testService(svc: SearchService, key: String, c: OkHttpClient = client): ConnResult {
        val t0 = System.nanoTime(); fun ms() = (System.nanoTime() - t0) / 1_000_000
        val target = runCatching { when (svc.k) { SearchKind.deepseek -> deepseekToolsUrl(svc.baseUrl, "search"); SearchKind.custom, SearchKind.searxng -> svc.baseUrl; SearchKind.model -> svc.baseUrl.trimEnd('/') + "/chat/completions"; else -> svc.k.site } }.getOrDefault("")
        val search: ConnResult = try {
            val r = usable(search(svc, key, TEST_QUERY, 5, c))
            if (r.isEmpty()) ConnResult(false, svc.label + " 响应正常，但「" + TEST_QUERY + "」没有返回结果" + (if (svc.k == SearchKind.custom) "（若接口确有结果，请检查结果数组路径）" else ""), 200, target, ChannelTestErrorType.unknown, ms(), model = svc.label)
            else ConnResult(true, "可用：" + r.size + " 条结果；第一条：" + r.first().title, 200, target, null, ms(), model = svc.label)
        } catch (e: WebToolError) {
            ConnResult(false, e.message.orEmpty(), e.status, if (e.code == "not_configured") "" else target, typeOf(e), if (e.code == "not_configured") null else ms(),
                ChannelTestError.summarizeDetail(ChannelTestError.extractErrorMessage(e.body)), svc.label)
        }
        if (svc.k != SearchKind.deepseek || search.target.isEmpty()) return search
        val f0 = System.nanoTime()
        return try { val p = fetchPageDeepSeek("https://example.com", key, svc.baseUrl, c); val fms = (System.nanoTime() - f0) / 1_000_000
            if (search.ok) search.copy(message = "搜索" + search.message.removePrefix("可用") + "；抓取可用，用时 " + fms + " ms；标题：" + p.title.ifEmpty { p.url }, latencyMs = ms())
            else search.copy(message = "搜索：" + search.message + "；抓取可用", latencyMs = ms())
        } catch (e: WebToolError) {
            if (search.ok) ConnResult(false, "抓取：" + e.message, e.status, deepseekToolsUrl(svc.baseUrl, "fetch"), typeOf(e), ms(), ChannelTestError.summarizeDetail(ChannelTestError.extractErrorMessage(e.body)), svc.label)
            else search.copy(message = "搜索：" + search.message + "；抓取：" + e.message, latencyMs = ms())
        }
    }

    /** ham pullSearxngConfig：读取站点 /config 的引擎与分类（引擎名后带「（停用）」表示站点里已停用）。 */
    suspend fun pullSearxngConfig(baseUrl: String, key: String, c: OkHttpClient = client): Pair<List<String>, List<String>> {
        val base = modelBase(baseUrl).removeSuffix("/search")
        val d = requestJson("SearXNG", base + "/config", "GET", if (key.isNotBlank()) mapOf("Authorization" to "Bearer " + key.trim()) else emptyMap(), c = c)
        val engines = ((d as? JsonObject)?.get("engines") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val names = engines.mapNotNull { e -> e["name"].str().takeIf { it.isNotEmpty() } }.distinct()
        val cats = (((d as? JsonObject)?.get("categories") as? JsonArray)?.map { it.str() } ?: engines.flatMap { (it["categories"] as? JsonArray).orEmpty().map { x -> x.str() } }).filter { it.isNotEmpty() }.distinct()
        if (names.isEmpty() && cats.isEmpty()) throw WebToolError("SearXNG 的 /config 没有返回引擎或分类（是否填成了别的站点？）", "empty")
        return names to cats
    }

    /** 拉取 OpenAI 兼容接口的模型列表（联网模型用）。 */
    suspend fun pullModelList(baseUrl: String, key: String, c: OkHttpClient = client): List<String> {
        val d = requestJson("模型列表", modelBase(baseUrl) + "/models", "GET", if (key.isNotBlank()) mapOf("Authorization" to "Bearer " + key.trim()) else emptyMap(), c = c)
        val arr = (d as? JsonArray) ?: ((d as? JsonObject)?.get("data") ?: (d as? JsonObject)?.get("models")) as? JsonArray ?: JsonArray(emptyList())
        val ids = arr.map { if (it is JsonPrimitive) it.content else ((it as? JsonObject)?.get("id") ?: (it as? JsonObject)?.get("name")).str() }.filter { it.isNotEmpty() }
        if (ids.isEmpty()) throw WebToolError("接口没有返回模型列表（/models 为空或格式不是 OpenAI 兼容的）", "empty")
        return ids.distinct().sorted()
    }

    /** 网页抓取测试：抓 https://example.com，报告来源（本机 / DeepSeek）、字数与用时。 */
    suspend fun testFetch(deepseekKey: String, deepseekBase: String?, url: String = "https://example.com", c: OkHttpClient = client): ConnResult {
        val t0 = System.nanoTime()
        return try { val p = fetchPage(url, deepseekKey, deepseekBase, c)
            ConnResult(true, "网页抓取正常（" + (if (p.via == "local") "本机抓取" else "DeepSeek 抓取") + "）：「" + p.title.ifEmpty { p.url } + "」" + p.content.length + " 字", 200, url, null, (System.nanoTime() - t0) / 1_000_000, model = "网页抓取")
        } catch (e: WebToolError) { ConnResult(false, e.message.orEmpty(), e.status, url, runCatching { ChannelTestErrorType.valueOf(e.code) }.getOrDefault(if (e.code == "blocked") ChannelTestErrorType.permission else ChannelTestErrorType.network), (System.nanoTime() - t0) / 1_000_000, model = "网页抓取") }
    }
}
