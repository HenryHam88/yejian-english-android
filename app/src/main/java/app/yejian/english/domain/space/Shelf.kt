package app.yejian.english.domain.space

import app.yejian.english.domain.article.Article
import app.yejian.english.domain.cards.StoredCard

/** 文章阅读状态（存储为字符串，未知值按未开始处理）。 */
enum class ReadingStatus(val zh: String) {
    UNREAD("未开始"), IN_PROGRESS("学习中"), COMPLETED("已完成");
    companion object { fun parse(s: String?) = entries.firstOrNull { it.name == s } ?: UNREAD }
}

val Article.status: ReadingStatus get() = ReadingStatus.parse(readingStatus)

/** 空间内排序方式；无论哪种，置顶文章总在最前。 */
enum class ArticleSort(val zh: String) { RECENT_STUDY("最近学习"), RECENT_IMPORT("最近导入"), TITLE("名称") }

/** 书架卡片上的空间概览。 */
data class ShelfSummary(
    val space: Space,
    val articleCount: Int,
    val completed: Int,
    val inProgress: Int,
    val unread: Int,
    val dueCardCount: Int,
    /** 最近活跃时间：空间内最近打开/导入的文章，或空间自身的更新时间。 */
    val lastActiveAt: Long,
) {
    val progress: Float get() = if (articleCount == 0) 0f else completed.toFloat() / articleCount
}

data class SearchHit(val article: Article, val snippet: String, val inTitle: Boolean)

/** 书架与批量管理的纯领域逻辑（JVM 可测）。 */
object Shelf {
    fun summaries(book: SpaceBook, articles: List<Article>, dueCardIds: Set<String>, cards: Collection<StoredCard>): List<ShelfSummary> = book.all().map { s ->
        val list = articles.filter { it.spaceId == s.id }
        val ids = list.map { it.id }.toSet()
        val last = (list.map { maxOf(it.lastOpenedAt, it.createdAt) } + s.updatedAt + s.createdAt).max()
        ShelfSummary(s, list.size, list.count { it.status == ReadingStatus.COMPLETED }, list.count { it.status == ReadingStatus.IN_PROGRESS },
            list.count { it.status == ReadingStatus.UNREAD }, SpaceScope.cardsIn(cards, ids).count { it.id in dueCardIds }, last)
    }

    /** 置顶在前；其后按所选方式排序；最后用 id 保证稳定。 */
    fun sort(list: List<Article>, by: ArticleSort): List<Article> {
        val secondary: Comparator<Article> = when (by) {
            ArticleSort.RECENT_STUDY -> compareByDescending<Article> { it.lastOpenedAt }.thenByDescending { it.createdAt }
            ArticleSort.RECENT_IMPORT -> compareByDescending { it.createdAt }
            ArticleSort.TITLE -> compareBy<Article> { it.title.trim().lowercase() }.thenByDescending { it.createdAt }
        }
        return list.sortedWith(compareBy<Article> { !it.isPinned }.then(secondary).thenBy { it.id })
    }

    fun filter(list: List<Article>, status: ReadingStatus?) = if (status == null) list else list.filter { it.status == status }

    /** 跨空间（或空间内）搜索标题与正文；返回带上下文片段的结果，标题命中排在前面。 */
    fun search(list: List<Article>, query: String, snippetRadius: Int = 28): List<SearchHit> {
        val q = query.trim(); if (q.isEmpty()) return emptyList()
        return list.mapNotNull { a ->
            val text = a.current.fullText.replace(Regex("\\s+"), " ")
            val inTitle = a.title.contains(q, ignoreCase = true) || a.tags.any { it.contains(q, true) }
            val i = text.indexOf(q, ignoreCase = true)
            if (!inTitle && i < 0) null else {
                val snip = if (i < 0) text.take(snippetRadius * 2) else {
                    val s = (i - snippetRadius).coerceAtLeast(0); val e = (i + q.length + snippetRadius).coerceAtMost(text.length)
                    (if (s > 0) "…" else "") + text.substring(s, e).trim() + (if (e < text.length) "…" else "")
                }
                SearchHit(a, snip, inTitle)
            }
        }.sortedWith(compareBy<SearchHit> { !it.inTitle }.thenByDescending { maxOf(it.article.lastOpenedAt, it.article.createdAt) })
    }

    /** 打开文章：记录时间；未开始 → 学习中（已完成的保持不变）。 */
    fun opened(a: Article, now: Long): Article = a.copy(lastOpenedAt = now, readingStatus = if (a.status == ReadingStatus.UNREAD) ReadingStatus.IN_PROGRESS.name else a.readingStatus)

    /** 批量改状态：只返回真正变化的文章。 */
    fun setStatus(list: List<Article>, ids: Set<String>, status: ReadingStatus): List<Article> =
        list.filter { it.id in ids && it.status != status }.map { it.copy(readingStatus = status.name) }

    fun togglePin(a: Article): Article = a.copy(isPinned = !a.isPinned)

    /** 批量删除：返回 (保留的文章, 被删除的 id)。闪卡与复习记录是全局的，不随文章删除。 */
    fun remove(list: List<Article>, ids: Set<String>): Pair<List<Article>, Set<String>> {
        val gone = list.filter { it.id in ids }.map { it.id }.toSet(); return list.filter { it.id !in gone } to gone
    }

    /** 「继续学习」：最近打开过、未完成的文章，最多 limit 篇。 */
    fun continueLearning(list: List<Article>, limit: Int = 2): List<Article> =
        list.filter { it.lastOpenedAt > 0 && it.status != ReadingStatus.COMPLETED }.sortedByDescending { it.lastOpenedAt }.take(limit)

    /** 全选/取消全选：当前可见的都已选中则清空，否则全选可见项（保留其它已选）。 */
    fun toggleAll(selected: Set<String>, visible: List<String>): Set<String> =
        if (visible.isNotEmpty() && selected.containsAll(visible)) selected - visible.toSet() else selected + visible

    /** 一次性推断旧版本的阅读状态：有阅读进度的未开始文章 → 学习中，读到 95% 以上 → 已完成。 */
    fun inferLegacyStatus(list: List<Article>, progress: Map<String, Float>): List<Article> = list.mapNotNull { a ->
        val p = progress[a.id] ?: 0f
        when { a.status != ReadingStatus.UNREAD || p <= 0f -> null; p >= 0.95f -> a.copy(readingStatus = ReadingStatus.COMPLETED.name); else -> a.copy(readingStatus = ReadingStatus.IN_PROGRESS.name) }
    }

    /** 相对时间（中文）。 */
    fun relative(ms: Long, now: Long): String {
        if (ms <= 0) return "从未"
        val d = (now - ms).coerceAtLeast(0) / 1000
        return when {
            d < 60 -> "刚刚"; d < 3600 -> (d / 60).toString() + " 分钟前"; d < 86_400 -> (d / 3600).toString() + " 小时前"
            d < 2 * 86_400 -> "昨天"; d < 30 * 86_400 -> (d / 86_400).toString() + " 天前"
            else -> { val t = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate(); t.monthValue.toString() + "月" + t.dayOfMonth + "日" }
        }
    }
}
