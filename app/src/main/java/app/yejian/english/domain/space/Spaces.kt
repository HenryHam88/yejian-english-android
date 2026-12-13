package app.yejian.english.domain.space

import app.yejian.english.domain.article.Article
import app.yejian.english.domain.cards.StoredCard
import app.yejian.english.domain.stats.StatEvent
import kotlinx.serialization.Serializable

const val DEFAULT_SPACE_ID = "default"
const val ALL_SPACES = "ALL"
/** 默认空间的出厂名称与说明（id 仍为 "default"；用户改过名则保留用户的名字）。 */
const val INBOX_NAME = "默认书架"
const val INBOX_DESC = "未分类文章默认保存在这里"
/** v1.0.7 及更早版本的默认书架名 / 说明；升级时若用户没改过就换成新名字（id 不变，文章不动）。 */
val OLD_INBOX_NAMES = setOf("收件箱", "默认空间")
val OLD_INBOX_DESCS = setOf("", "未分类与临时导入")
/** v2 及更早版本的默认空间名，升级时若未被用户改名则改为「收件箱」。 */
const val LEGACY_DEFAULT_NAME = "默认空间"

/** 学习空间：把导入的文章分组（如「考研」「工作」）。卡片与 FSRS 进度仍是全局的，空间只是视图与归类。 */
@Serializable
data class Space(val id: String, val name: String, val description: String = "", val sortOrder: Int = 0, val createdAt: Long = 0, val updatedAt: Long = 0, val isDefault: Boolean = false, val isPinned: Boolean = false)

data class SpaceSummary(val space: Space, val articleCount: Int, val dueCardCount: Int)

sealed interface SpaceResult { data class Ok(val space: Space) : SpaceResult; data class Rejected(val reason: String) : SpaceResult }

/** 空间集合的纯领域逻辑（可 JVM 单测）：创建/重命名/安全删除/归类/过滤。 */
class SpaceBook(initial: List<Space> = emptyList(), private val idGen: () -> String = { java.util.UUID.randomUUID().toString() }) {
    private val map = LinkedHashMap<String, Space>()
    init { initial.forEach { map[it.id] = it } }

    fun load(list: List<Space>) { map.clear(); list.forEach { map[it.id] = it } }
    fun ensureDefault(now: Long): Space? {
        if (map[DEFAULT_SPACE_ID]?.isDefault == true) return null
        val d = Space(DEFAULT_SPACE_ID, INBOX_NAME, INBOX_DESC, -1, now, now, true); map[DEFAULT_SPACE_ID] = d; return d
    }
    /** 升级：把没改过名的「收件箱 / 默认空间」改为「默认书架」。返回需要保存的空间（无需改时为 null）。 */
    fun migrateDefaultName(now: Long): Space? {
        val d = map[DEFAULT_SPACE_ID] ?: return null
        if (d.name !in OLD_INBOX_NAMES) return null
        val n = d.copy(name = INBOX_NAME, description = if (d.description in OLD_INBOX_DESCS) INBOX_DESC else d.description, updatedAt = now)
        map[DEFAULT_SPACE_ID] = n; return n
    }
    /** 书架顺序：置顶空间在前；同组内收件箱在前，其余按 sortOrder、创建时间。 */
    fun all(): List<Space> = map.values.sortedWith(compareBy({ !it.isPinned }, { !it.isDefault }, { it.sortOrder }, { it.createdAt }))
    /** 置顶 / 取消置顶空间。 */
    fun togglePin(id: String, now: Long): Space? { val cur = map[id] ?: return null; val s = cur.copy(isPinned = !cur.isPinned, updatedAt = now); map[id] = s; return s }
    /** 只改说明（最多 60 字）。 */
    fun describe(id: String, description: String, now: Long): SpaceResult {
        val cur = map[id] ?: return SpaceResult.Rejected("空间不存在")
        val d = description.trim(); if (d.length > 60) return SpaceResult.Rejected("说明最多 60 个字")
        val s = cur.copy(description = d, updatedAt = now); map[id] = s; return SpaceResult.Ok(s)
    }
    /** 批量移动：返回真正发生变化（需要写回）的文章。 */
    fun moveAll(articles: List<Article>, ids: Set<String>, toSpaceId: String): List<Article> = if (toSpaceId !in map) emptyList() else articles.filter { it.id in ids }.mapNotNull { move(it, toSpaceId) }
    fun get(id: String) = map[id]
    fun exists(id: String) = id in map
    /** 未知空间一律回落到默认空间（旧备份、被删空间）。 */
    fun resolve(id: String?) = if (id != null && id in map) id else DEFAULT_SPACE_ID

    private fun validName(name: String, exceptId: String? = null): String? {
        val n = name.trim()
        return when {
            n.isEmpty() -> "空间名称不能为空"
            n.length > 20 -> "空间名称最多 20 个字"
            map.values.any { it.id != exceptId && it.name.equals(n, ignoreCase = true) } -> "已有同名空间"
            else -> null
        }
    }
    fun create(name: String, now: Long, description: String = ""): SpaceResult {
        validName(name)?.let { return SpaceResult.Rejected(it) }
        val s = Space(idGen(), name.trim(), description.trim(), (map.values.maxOfOrNull { it.sortOrder } ?: 0) + 1, now, now)
        map[s.id] = s; return SpaceResult.Ok(s)
    }
    fun rename(id: String, name: String, now: Long, description: String? = null): SpaceResult {
        val cur = map[id] ?: return SpaceResult.Rejected("空间不存在")
        validName(name, id)?.let { return SpaceResult.Rejected(it) }
        val s = cur.copy(name = name.trim(), description = description?.trim() ?: cur.description, updatedAt = now); map[id] = s; return SpaceResult.Ok(s)
    }
    /** 删除自定义空间：其文章改归默认空间（不删文章）。返回需要写回的文章；默认空间不可删。 */
    fun delete(id: String, articles: List<Article>, now: Long): Pair<SpaceResult?, List<Article>> {
        val cur = map[id] ?: return SpaceResult.Rejected("空间不存在") to emptyList()
        if (cur.isDefault || id == DEFAULT_SPACE_ID) return SpaceResult.Rejected("「" + cur.name + "」是默认空间，不能删除") to emptyList()
        val moved = articles.filter { it.spaceId == id }.map { it.copy(spaceId = DEFAULT_SPACE_ID) }
        map.remove(id); return null to moved
    }
    fun move(article: Article, toSpaceId: String): Article? = if (toSpaceId in map && article.spaceId != toSpaceId) article.copy(spaceId = toSpaceId) else null
    /** 载入/恢复后的体检：指向不存在空间的文章回落默认空间。 */
    fun sanitize(articles: List<Article>): List<Article> = articles.map { if (it.spaceId in map) it else it.copy(spaceId = DEFAULT_SPACE_ID) }

    fun summaries(articles: List<Article>, dueCardIds: Set<String>, cards: Collection<StoredCard>): List<SpaceSummary> = all().map { s ->
        val ids = articles.filter { it.spaceId == s.id }.map { it.id }.toSet()
        SpaceSummary(s, ids.size, SpaceScope.cardsIn(cards, ids).count { it.id in dueCardIds })
    }
}

/** 空间过滤：只改变“看哪些”，不改变去重（CardBook）与全局 FSRS。 */
object SpaceScope {
    fun articlesIn(articles: List<Article>, selected: String) = if (selected == ALL_SPACES) articles else articles.filter { it.spaceId == selected }
    fun articleIds(articles: List<Article>, selected: String): Set<String>? = if (selected == ALL_SPACES) null else articlesIn(articles, selected).map { it.id }.toSet()
    /** 卡片只要有一处出处在所选文章中就算属于该空间（一张卡可同时出现在多个空间的视图里）。 */
    fun cardsIn(cards: Collection<StoredCard>, articleIds: Set<String>?): List<StoredCard> = if (articleIds == null) cards.toList() else cards.filter { c -> c.occurrences.any { it.articleId in articleIds } }
    /** 统计过滤：只保留属于所选文章的事件；无文章归属的事件仅在“全部空间”下计入。 */
    fun statsIn(events: List<StatEvent>, articleIds: Set<String>?): List<StatEvent> = if (articleIds == null) events else events.filter { it.articleId != null && it.articleId in articleIds }
}
