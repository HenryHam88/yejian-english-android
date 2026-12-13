package app.yejian.english.stage4

import app.yejian.english.domain.article.*
import app.yejian.english.domain.backup.*
import app.yejian.english.domain.cards.*
import app.yejian.english.domain.demo.DemoArticle
import app.yejian.english.domain.space.*
import app.yejian.english.domain.stats.*
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.LocalDate

class SpaceTest {
    private var n = 0
    private fun book() = SpaceBook(emptyList()) { "sp" + (++n) }.also { it.ensureDefault(1) }
    private fun art(id: String, space: String = DEFAULT_SPACE_ID) = ArticleFactory.create(id, "T$id", listOf("Hello world. Second one."), false, 1, space)
    private fun card(id: String, vararg articles: String) = StoredCard(id, TestPoint(id, "n", null), CardMode.RECOGNIZE, "义", articles.map { Occurrence(it, SpanAnchor("s1", 0, 1, 1), id) }, "b")

    @Test fun seedAndCrud() {
        val b = book()
        assertEquals(listOf("默认书架"), b.all().map { it.name }); assertTrue(b.get(DEFAULT_SPACE_ID)!!.isDefault)
        assertNull(b.ensureDefault(2))
        val ok = b.create("  考研 ", 5) as SpaceResult.Ok
        assertEquals("考研", ok.space.name); assertEquals(listOf(DEFAULT_SPACE_ID, ok.space.id), b.all().map { it.id })
        assertTrue(b.create("考研", 6) is SpaceResult.Rejected); assertTrue(b.create("   ", 6) is SpaceResult.Rejected); assertTrue(b.create("x".repeat(21), 6) is SpaceResult.Rejected)
        assertTrue(b.create("默认书架", 6) is SpaceResult.Rejected)
        val r = b.rename(ok.space.id, "工作", 9) as SpaceResult.Ok
        assertEquals("工作", r.space.name); assertEquals(9, r.space.updatedAt)
        assertTrue(b.rename(ok.space.id, "默认书架", 10) is SpaceResult.Rejected)
        assertTrue(b.rename("nope", "a", 1) is SpaceResult.Rejected)
        assertEquals("工作", b.rename(ok.space.id, "工作", 11).let { (it as SpaceResult.Ok).space.name })
    }
    @Test fun safeDeleteMovesArticlesToDefault() {
        val b = book(); val s = (b.create("考研", 1) as SpaceResult.Ok).space; val s2 = (b.create("工作", 1) as SpaceResult.Ok).space
        val arts = listOf(art("a", s.id), art("b", s.id), art("c", s2.id), art("d"))
        val (err, moved) = b.delete(s.id, arts, 9)
        assertNull(err); assertEquals(setOf("a", "b"), moved.map { it.id }.toSet()); assertTrue(moved.all { it.spaceId == DEFAULT_SPACE_ID })
        assertFalse(b.exists(s.id)); assertEquals(arts[0].versions, moved[0].versions, "文章内容原样保留")
        val (e2, m2) = b.delete(DEFAULT_SPACE_ID, arts, 9)
        assertTrue(e2 is SpaceResult.Rejected); assertTrue(m2.isEmpty()); assertTrue(b.exists(DEFAULT_SPACE_ID))
        assertTrue(b.delete("ghost", arts, 9).first is SpaceResult.Rejected)
    }
    @Test fun moveAndSanitize() {
        val b = book(); val s = (b.create("考研", 1) as SpaceResult.Ok).space
        val a = art("a")
        assertEquals(s.id, b.move(a, s.id)!!.spaceId); assertNull(b.move(a, DEFAULT_SPACE_ID)); assertNull(b.move(a, "ghost"))
        val orphan = art("o", "deleted-space")
        assertEquals(DEFAULT_SPACE_ID, b.sanitize(listOf(orphan))[0].spaceId); assertEquals(DEFAULT_SPACE_ID, b.resolve("deleted-space")); assertEquals(s.id, b.resolve(s.id))
    }
    @Test fun demoArticleLivesInDefaultSpace() {
        val demo = ArticleFactory.create("demo", DemoArticle.TITLE, DemoArticle.PARAGRAPHS, true, 1)
        assertEquals(DEFAULT_SPACE_ID, demo.spaceId)
    }
    @Test fun filteredQueriesAndSummaries() {
        val b = book(); val k = (b.create("考研", 1) as SpaceResult.Ok).space
        val arts = listOf(art("a", k.id), art("b"), art("c", k.id))
        assertEquals(setOf("a", "c"), SpaceScope.articlesIn(arts, k.id).map { it.id }.toSet()); assertEquals(3, SpaceScope.articlesIn(arts, ALL_SPACES).size)
        assertNull(SpaceScope.articleIds(arts, ALL_SPACES)); assertEquals(setOf("a", "c"), SpaceScope.articleIds(arts, k.id))
        val cards = listOf(card("x", "a"), card("y", "b"), card("shared", "a", "b"))
        assertEquals(setOf("x", "shared"), SpaceScope.cardsIn(cards, setOf("a", "c")).map { it.id }.toSet())
        assertEquals(3, SpaceScope.cardsIn(cards, null).size)
        val sums = b.summaries(arts, setOf("x", "y"), cards).associateBy { it.space.id }
        assertEquals(1, sums[DEFAULT_SPACE_ID]!!.articleCount); assertEquals(1, sums[DEFAULT_SPACE_ID]!!.dueCardCount)
        assertEquals(2, sums[k.id]!!.articleCount); assertEquals(1, sums[k.id]!!.dueCardCount)
    }
    @Test fun dedupAndGlobalCardsUnaffectedBySpaces() {
        val book = CardBook(); val p = TestPoint("run", "v", "run.v.1")
        fun cand(article: String) = Candidate(p, "跑", listOf(Occurrence(article, SpanAnchor("s", 0, 3, 1), "run")), false)
        val r1 = book.commit("b1", book.plan(listOf(cand("a")), CardMode.RECOGNIZE), CardMode.RECOGNIZE)
        val r2 = book.commit("b2", book.plan(listOf(cand("b")), CardMode.RECOGNIZE), CardMode.RECOGNIZE)
        assertEquals(1, r1.created.size); assertEquals(0, r2.created.size, "跨空间的同一考点仍复用同一张卡")
        assertEquals(1, book.cards.size); assertEquals(2, book.cards.values.first().occurrences.size)
        assertEquals(1, SpaceScope.cardsIn(book.cards.values, setOf("a")).size); assertEquals(1, SpaceScope.cardsIn(book.cards.values, setOf("b")).size)
    }
    @Test fun statsFilteredBySpaceSumOfNumerators() {
        val d = LocalDate.of(2026, 12, 1)
        fun ev(id: String, art: String?, ok: Boolean) = StatEvent(id, StatKind.CARD_REVIEW, id, d, firstAttempt = true, selfRating = if (ok) 3 else 1, due = true, articleId = art)
        val events = listOf(ev("1", "a", true), ev("2", "a", false), ev("3", "b", true), ev("4", null, true))
        val all = StatsEngine(SpaceScope.statsIn(events, null)).firstRecall(d, d)
        val onlyA = StatsEngine(SpaceScope.statsIn(events, setOf("a"))).firstRecall(d, d)
        val onlyB = StatsEngine(SpaceScope.statsIn(events, setOf("b"))).firstRecall(d, d)
        assertEquals(3 to 4, all.numerator to all.denominator); assertEquals(1 to 2, onlyA.numerator to onlyA.denominator); assertEquals(1 to 1, onlyB.numerator to onlyB.denominator)
        assertEquals(2, SpaceScope.statsIn(events, setOf("a", "b")).size - 1, "无文章归属的事件只在全部空间计入")
    }

    // —— 备份 / 恢复 ——
    @Test fun backupRoundTripWithSpaces() {
        val spaces = listOf(Space(DEFAULT_SPACE_ID, "默认空间", "", -1, 1, 1, true), Space("k", "考研", "d", 1, 2, 3, false)).map { Json.encodeToString(Space.serializer(), it) }
        val arts = listOf(art("a", "k"), art("b")).map { Json.encodeToString(Article.serializer(), it) }
        val codec = BackupCodec(1000)
        val (_, back) = codec.decode(codec.encode(BackupPayload(articles = arts, spaces = spaces), "password1".toCharArray(), 1), "password1".toCharArray())
        val restored = SpaceRestore.fromBackup(back.spaces, 9)
        assertEquals(listOf(DEFAULT_SPACE_ID, "k"), restored.map { it.id }); assertEquals("考研", restored[1].name)
        assertEquals(listOf("k", DEFAULT_SPACE_ID), back.articles.map { Json.decodeFromString(Article.serializer(), it).spaceId })
    }
    @Test fun oldBackupWithoutSpacesStillRestores() {
        val oldJson = """{"articles":["{\"id\":\"a\",\"title\":\"T\",\"isDemo\":false,\"versions\":[],\"createdAt\":1}"],"cards":[],"events":[]}"""
        val p = Json { ignoreUnknownKeys = true }.decodeFromString(BackupPayload.serializer(), oldJson)
        assertTrue(p.spaces.isEmpty())
        val sp = SpaceRestore.fromBackup(p.spaces, 7)
        assertEquals(listOf(DEFAULT_SPACE_ID), sp.map { it.id }); assertTrue(sp[0].isDefault)
        assertEquals(DEFAULT_SPACE_ID, Json { ignoreUnknownKeys = true }.decodeFromString(Article.serializer(), p.articles[0]).spaceId)
        val enc = BackupCodec(1000); assertEquals(0, enc.decode(enc.encode(p, "password1".toCharArray(), 1), "password1".toCharArray()).second.spaces.size)
    }
    @Test fun corruptOrDuplicateDefaultSpacesAreRepaired() {
        val bad = listOf("garbage", Json.encodeToString(Space.serializer(), Space("k", "考研", isDefault = true)), Json.encodeToString(Space.serializer(), Space("k", "dup")),
            Json.encodeToString(Space.serializer(), Space(DEFAULT_SPACE_ID, "改名的默认", isDefault = false)))
        val r = SpaceRestore.fromBackup(bad, 5)
        assertEquals(listOf(DEFAULT_SPACE_ID, "k"), r.map { it.id }); assertTrue(r[0].isDefault); assertFalse(r[1].isDefault)
    }
}
