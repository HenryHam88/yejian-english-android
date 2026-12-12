package app.yejian.english.stage4

import app.yejian.english.domain.article.*
import app.yejian.english.domain.backup.*
import app.yejian.english.domain.cards.*
import app.yejian.english.domain.space.*
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ShelfTest {
    private var n = 0
    private fun book() = SpaceBook(emptyList()) { "sp" + (++n) }.also { it.ensureDefault(1) }
    private fun art(id: String, space: String = DEFAULT_SPACE_ID, title: String = "T$id", created: Long = 1, opened: Long = 0, pinned: Boolean = false, status: ReadingStatus = ReadingStatus.UNREAD, text: String = "Hello world. Second one.") =
        ArticleFactory.create(id, title, listOf(text), false, created, space).copy(lastOpenedAt = opened, isPinned = pinned, readingStatus = status.name)
    private fun card(id: String, vararg articles: String) = StoredCard(id, TestPoint(id, "n", null), CardMode.RECOGNIZE, "义", articles.map { Occurrence(it, SpanAnchor("s1", 0, 1, 1), id) }, "b")

    @Test fun inboxSeededWithDescription() {
        val b = book(); val d = b.get(DEFAULT_SPACE_ID)!!
        assertEquals(INBOX_NAME, d.name); assertEquals(INBOX_DESC, d.description); assertTrue(d.isDefault); assertFalse(d.isPinned)
    }
    @Test fun batchMove() {
        val b = book(); val k = (b.create("考研", 1) as SpaceResult.Ok).space
        val arts = listOf(art("a"), art("b"), art("c", k.id), art("d"))
        val moved = b.moveAll(arts, setOf("a", "b", "c", "ghost"), k.id)
        assertEquals(setOf("a", "b"), moved.map { it.id }.toSet(), "已在目标空间的不重复写回")
        assertTrue(moved.all { it.spaceId == k.id })
        assertTrue(b.moveAll(arts, setOf("a"), "nope").isEmpty())
    }
    @Test fun batchStatusAndDelete() {
        val arts = listOf(art("a"), art("b", status = ReadingStatus.COMPLETED), art("c"))
        val ch = Shelf.setStatus(arts, setOf("a", "b"), ReadingStatus.COMPLETED)
        assertEquals(listOf("a"), ch.map { it.id }); assertEquals(ReadingStatus.COMPLETED, ch[0].status)
        val (keep, gone) = Shelf.remove(arts, setOf("a", "c", "ghost"))
        assertEquals(listOf("b"), keep.map { it.id }); assertEquals(setOf("a", "c"), gone)
        assertEquals(ReadingStatus.UNREAD, ReadingStatus.parse("weird"))
    }
    @Test fun pinnedFirstThenSort() {
        val arts = listOf(art("1", title = "banana", created = 10, opened = 50), art("2", title = "Apple", created = 30, opened = 0), art("3", title = "cherry", created = 20, opened = 90, pinned = false), art("4", title = "zebra", created = 5, opened = 0, pinned = true))
        assertEquals(listOf("4", "3", "1", "2"), Shelf.sort(arts, ArticleSort.RECENT_STUDY).map { it.id })
        assertEquals(listOf("4", "2", "3", "1"), Shelf.sort(arts, ArticleSort.RECENT_IMPORT).map { it.id })
        assertEquals(listOf("4", "2", "1", "3"), Shelf.sort(arts, ArticleSort.TITLE).map { it.id })
        assertTrue(Shelf.togglePin(arts[0]).isPinned)
    }
    @Test fun spacePinningOrdersBookshelf() {
        val b = book(); val k = (b.create("考研", 1) as SpaceResult.Ok).space; val w = (b.create("工作", 2) as SpaceResult.Ok).space
        assertEquals(listOf(DEFAULT_SPACE_ID, k.id, w.id), b.all().map { it.id })
        assertTrue(b.togglePin(w.id, 5)!!.isPinned)
        assertEquals(listOf(w.id, DEFAULT_SPACE_ID, k.id), b.all().map { it.id })
        assertFalse(b.togglePin(w.id, 6)!!.isPinned); assertNull(b.togglePin("ghost", 1))
        assertTrue(b.describe(k.id, "x".repeat(61), 1) is SpaceResult.Rejected)
        assertEquals("真题精读", (b.describe(k.id, " 真题精读 ", 1) as SpaceResult.Ok).space.description)
    }
    @Test fun bookshelfSummaryStats() {
        val b = book(); val k = (b.create("考研", 1) as SpaceResult.Ok).space
        val arts = listOf(art("a", k.id, status = ReadingStatus.COMPLETED, opened = 500), art("b", k.id, status = ReadingStatus.IN_PROGRESS), art("c", k.id), art("d"))
        val cards = listOf(card("x", "a"), card("y", "b"), card("z", "d"))
        val sums = Shelf.summaries(b, arts, setOf("x", "y", "z"), cards).associateBy { it.space.id }
        val s = sums[k.id]!!
        assertEquals(3, s.articleCount); assertEquals(1, s.completed); assertEquals(1, s.inProgress); assertEquals(1, s.unread); assertEquals(2, s.dueCardCount)
        assertEquals(500, s.lastActiveAt); assertEquals(1f / 3, s.progress, 1e-4f)
        assertEquals(1, sums[DEFAULT_SPACE_ID]!!.articleCount); assertEquals(1, sums[DEFAULT_SPACE_ID]!!.dueCardCount)
    }
    @Test fun globalSearchAndStatusFilter() {
        val b = book(); val k = (b.create("考研", 1) as SpaceResult.Ok).space
        val arts = listOf(art("a", title = "Climate talks", text = "Leaders met in Paris."), art("b", k.id, title = "Economy", text = "The climate for investment improved sharply this year."), art("c", k.id, title = "Sports", text = "Nothing here."))
        val hits = Shelf.search(arts, "CLIMATE")
        assertEquals(listOf("a", "b"), hits.map { it.article.id }, "标题命中排前，跨空间")
        assertTrue(hits[1].snippet.contains("climate", ignoreCase = true)); assertEquals(k.id, hits[1].article.spaceId)
        assertTrue(Shelf.search(arts, "   ").isEmpty())
        val inK = arts.filter { it.spaceId == k.id }
        assertEquals(listOf("b"), Shelf.search(inK, "climate").map { it.article.id })
        val mixed = listOf(art("1", status = ReadingStatus.COMPLETED), art("2", status = ReadingStatus.IN_PROGRESS), art("3"))
        assertEquals(listOf("2"), Shelf.filter(mixed, ReadingStatus.IN_PROGRESS).map { it.id }); assertEquals(3, Shelf.filter(mixed, null).size)
    }
    @Test fun openingMovesUnreadToInProgress() {
        val a = Shelf.opened(art("a"), 1234)
        assertEquals(ReadingStatus.IN_PROGRESS, a.status); assertEquals(1234, a.lastOpenedAt)
        val done = Shelf.opened(art("b", status = ReadingStatus.COMPLETED), 99)
        assertEquals(ReadingStatus.COMPLETED, done.status, "已完成的文章再次打开不回退"); assertEquals(99, done.lastOpenedAt)
    }
    @Test fun continueLearningAndToggleAll() {
        val arts = listOf(art("a", opened = 10), art("b", opened = 30, status = ReadingStatus.COMPLETED), art("c", opened = 20), art("d", opened = 5), art("e"))
        assertEquals(listOf("c", "a"), Shelf.continueLearning(arts).map { it.id })
        assertEquals(setOf("x", "a", "b"), Shelf.toggleAll(setOf("x"), listOf("a", "b")))
        assertEquals(setOf("x"), Shelf.toggleAll(setOf("x", "a", "b"), listOf("a", "b")))
    }
    @Test fun legacyStatusInference() {
        val arts = listOf(art("a"), art("b"), art("c"), art("d", status = ReadingStatus.COMPLETED))
        val ch = Shelf.inferLegacyStatus(arts, mapOf("a" to 0.4f, "b" to 0.97f, "d" to 0.1f)).associateBy { it.id }
        assertEquals(ReadingStatus.IN_PROGRESS, ch["a"]!!.status); assertEquals(ReadingStatus.COMPLETED, ch["b"]!!.status); assertNull(ch["c"]); assertNull(ch["d"])
    }
    @Test fun relativeTime() {
        val now = 10_000_000_000L
        assertEquals("刚刚", Shelf.relative(now - 5_000, now)); assertEquals("5 分钟前", Shelf.relative(now - 300_000, now))
        assertEquals("3 小时前", Shelf.relative(now - 3 * 3_600_000L, now)); assertEquals("昨天", Shelf.relative(now - 30 * 3_600_000L, now))
        assertEquals("4 天前", Shelf.relative(now - 4 * 86_400_000L, now)); assertEquals("从未", Shelf.relative(0, now))
    }
    @Test fun newFieldsBackupRoundTripAndOldJsonCompat() {
        val a = art("a", pinned = true, status = ReadingStatus.COMPLETED, opened = 777)
        val sp = Space("k", "考研", "d", 1, 2, 3, false, isPinned = true)
        val codec = BackupCodec(1000)
        val payload = BackupPayload(articles = listOf(Json.encodeToString(Article.serializer(), a)), spaces = listOf(Json.encodeToString(Space.serializer(), sp)))
        val back = codec.decode(codec.encode(payload, "password1".toCharArray(), 1), "password1".toCharArray()).second
        val a2 = Json.decodeFromString(Article.serializer(), back.articles[0])
        assertTrue(a2.isPinned); assertEquals(ReadingStatus.COMPLETED, a2.status); assertEquals(777, a2.lastOpenedAt)
        assertTrue(SpaceRestore.fromBackup(back.spaces, 1).first { it.id == "k" }.isPinned)
        val old = Json { ignoreUnknownKeys = true }.decodeFromString(Article.serializer(), """{"id":"o","title":"T","isDemo":false,"versions":[],"createdAt":1,"spaceId":"default"}""")
        assertFalse(old.isPinned); assertEquals(ReadingStatus.UNREAD, old.status); assertEquals(0, old.lastOpenedAt)
        val oldSpace = Json { ignoreUnknownKeys = true }.decodeFromString(Space.serializer(), """{"id":"k","name":"考研"}""")
        assertFalse(oldSpace.isPinned)
        assertEquals(INBOX_NAME, SpaceRestore.fromBackup(emptyList(), 1)[0].name)
    }
}
