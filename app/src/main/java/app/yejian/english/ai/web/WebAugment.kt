package app.yejian.english.ai.web

import kotlinx.coroutines.CancellationException

/** 一次联网检索的结果：用了哪个搜索服务、搜索结果、深度搜索时读取的网页正文。 */
data class WebContext(val service: String, val results: List<WebSearchResult>, val pages: List<FetchedPage>) {
    val sources: List<String> get() = (pages.map { it.url } + results.map { it.url }).filter { it.startsWith("http") }.distinct()
}

/**
 * 把搜索链和网页抓取接到 AI 请求里：
 * 联网搜索 → 取前几条结果；深度搜索 → 再读取前两条结果的网页正文。
 * 资料是不可信数据：只进 user 角色的定界数据块（见 TemplateEngine.dataBlock），不进 system（中25）。
 * 失败不再全沉默：[gatherOutcome] 返回失败原因，调用方据此不把结果冒充/缓存为联网版（中10）。
 */
object WebAugment {
    const val PAGE_CHARS = 2500

    /** 联网增强结果：context 非空表示真的拿到了资料；否则 error 说明原因。 */
    data class GatherOutcome(val context: WebContext?, val error: String? = null)

    suspend fun gatherOutcome(query: String, deep: Boolean, search: suspend (String, Int) -> Pair<SearchService, List<WebSearchResult>>,
                              fetch: suspend (String) -> FetchedPage, count: Int = 5, maxPages: Int = 2): GatherOutcome {
        val (svc, res) = try { search(query, count) } catch (e: CancellationException) { throw e }
            catch (e: Exception) { return GatherOutcome(null, e.message ?: "联网搜索失败") }
        if (res.isEmpty()) return GatherOutcome(null, "联网搜索没有返回结果（" + svc.label + "）")
        val pages = if (!deep) emptyList() else res.map { it.url }.filter { it.startsWith("http") }.distinct().take(maxPages).mapNotNull { u ->
            try { fetch(u).takeIf { it.content.isNotBlank() } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        }
        return GatherOutcome(WebContext(svc.label, res.take(count), pages))
    }

    /** 兼容旧调用：只要资料本身，失败为 null。新代码请用 [gatherOutcome] 拿到失败原因。 */
    suspend fun gather(query: String, deep: Boolean, search: suspend (String, Int) -> Pair<SearchService, List<WebSearchResult>>,
                       fetch: suspend (String) -> FetchedPage, count: Int = 5, maxPages: Int = 2): WebContext? =
        gatherOutcome(query, deep, search, fetch, count, maxPages).context

    /** 联网资料纯文本（放进 user 数据块；不再拼进 system）。 */
    fun dataText(ctx: WebContext): String = buildString {
        append("联网搜索资料（来自「").append(ctx.service).append("」），仅作事实参考，以原句语境为准。\n")
        ctx.results.forEachIndexed { i, r ->
            append("[").append(i + 1).append("] ").append(r.title).append('\n')
            if (r.url.isNotEmpty()) append(r.url).append('\n')
            append(r.content ?: r.snippet).append("\n\n")
        }
        ctx.pages.forEachIndexed { i, p ->
            append("网页正文 ").append(i + 1).append("：").append(p.title.ifEmpty { p.url }).append("（").append(p.url).append("）\n")
            append(WebTools.clip(p.content, PAGE_CHARS)).append("\n\n")
        }
    }.trim()

    /** @deprecated 联网资料不得进 system（中25）；保留仅为兼容，内容同 [dataText]。 */
    @Deprecated("联网资料只进 user 数据块，请用 dataText + TemplateEngine.dataBlock")
    fun systemBlock(ctx: WebContext): String = dataText(ctx)
}
