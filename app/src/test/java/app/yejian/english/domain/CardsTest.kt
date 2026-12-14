package app.yejian.english.domain

import app.yejian.english.domain.article.*
import app.yejian.english.domain.cards.*
import app.yejian.english.domain.demo.DemoArticle
import app.yejian.english.domain.dict.BuiltinDictionary
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CardsTest {
    private val dict = BuiltinDictionary()
    private val gen = CandidateGenerator(dict)
    private val demo = ArticleFactory.create("demo", "Pay Talks Break Down", OLD, true, 0)
    companion object { val OLD = listOf(
        "Talks between the union and the city broke down late on Friday. Dr. Lee, who chaired the meeting, said neither side was willing to move.",
        "Workers had asked for a pay rise of 3.5% to keep up with inflation. The city offered less, and union leaders did not rule out a strike next month.",
        "On the way home, Dr. Lee's car broke down on the highway. While she waited for a mechanic, she wrote a short note: the city must address workers' concerns before further talks can begin.") }

    private fun hintsFor(a: Article): Map<String, String> = a.current.segments.flatMap { s ->
        Regex("broke down").findAll(s.text).map { "${s.id}:${it.range.first}" to if (s.text.contains("car")) "break_down.machine" else "break_down.fail" }.toList() +
        Regex("address").findAll(s.text).map { "${s.id}:${it.range.first}" to "address.v.deal" }.toList()
    }.toMap()

    @Test fun fullCandidateListThenAiOverlayKeepsSelection() {
        val cands = gen.overlayAi(gen.generate("demo", demo.current, hintsFor(demo)), listOf("rule out|phr v|rule_out.exclude", "neither|det/pron|neither.1"))
        val keys = cands.map { it.point.key }
        assertTrue(keys.containsAll(listOf("break down|phr v|break_down.fail", "break down|phr v|break_down.machine", "pay rise|n|pay_rise.1", "union|n|union.n.1")))
        val sel = SelectionState(cands)
        sel.showAiOnly = false; sel.toggle("union|n|union.n.1"); sel.toggle("rule out|phr v|rule_out.exclude")
        sel.showAiOnly = true
        assertEquals(2, sel.selected.size); assertEquals(1, sel.hiddenSelectedCount())
    }
    @Test fun sameArticleInflectionsMergeOccurrences() {
        val a = ArticleFactory.create("x", "t", listOf("Talks broke down. Later the deal breaks down again."), false, 0)
        val h = a.current.segments.associate { s -> "${s.id}:${s.text.indexOf("br")}" to "break_down.fail" }
        val c = gen.generate("x", a.current, h).first { it.point.headword == "break down" }
        assertEquals(2, c.occurrences.size)
    }
    @Test fun ambiguousGoesPending() {
        val cands = gen.generate("demo", demo.current) // no sense hints => break down ambiguous
        val bd = cands.first { it.point.headword == "break down" }
        assertTrue(bd.ambiguous)
        val plan = CardBook().plan(listOf(bd), CardMode.RECOGNIZE)
        assertEquals(1, plan.pendingCount)
    }
    @Test fun crossArticleDedupAndModeSeparation() {
        val book = CardBook()
        val c1 = gen.generate("demo", demo.current, hintsFor(demo))
        val pick = c1.filter { it.point.headword in setOf("pay rise", "union", "address") }
        val p1 = book.plan(pick, CardMode.RECOGNIZE); assertEquals("新建 3 · 复用 0 · 待判断 0", p1.preview)
        book.commit("b1", p1, CardMode.RECOGNIZE)
        val other = ArticleFactory.create("o", "t", listOf("The union asked for a pay rise. Write the address on the card."), false, 0)
        val oh = other.current.segments.associate { s -> "${s.id}:${s.text.indexOf("address").coerceAtLeast(0)}" to "address.n.place" }
        val c2 = gen.generate("o", other.current, oh).filter { it.point.headword in setOf("pay rise", "union", "address") }
        val p2 = book.plan(c2, CardMode.RECOGNIZE)
        // address(n, 地址) is a new sense -> NEW, not excluded
        assertEquals(2, p2.reuseCount); assertEquals(1, p2.newCount)
        val spell = book.plan(c2, CardMode.SPELL); assertEquals(0, spell.reuseCount) // 考法分离
        val r = book.commit("b2", p2, CardMode.RECOGNIZE)
        assertEquals(1, r.created.size)
        val union = book.cards.values.first { it.point.headword == "union" && it.mode == CardMode.RECOGNIZE }
        assertEquals(3, union.occurrences.size) // 复用不复制：示例 2 处 + 新文 1 处
        assertEquals(4, book.cards.size)
    }
    @Test fun idempotentRetryUndoAndExclude() {
        val book = CardBook()
        val pick = gen.generate("demo", demo.current, hintsFor(demo)).filter { it.point.headword in setOf("pay rise", "union") }
        val plan = book.plan(pick, CardMode.RECOGNIZE)
        val r1 = book.commit("b1", plan, CardMode.RECOGNIZE, failKeys = setOf("union|n|union.n.1"))
        assertEquals(1, r1.created.size); assertEquals(1, r1.failed.size)
        assertSame(r1, book.commit("b1", plan, CardMode.RECOGNIZE)) // 幂等
        val r2 = book.retry("b1", plan, CardMode.RECOGNIZE, "union|n|union.n.1")
        assertEquals(2, r2.created.size); assertEquals(0, r2.failed.size); assertEquals(2, book.cards.size)
        // reuse in b2 then undo b2: old cards keep, extra occurrence removed
        val other = ArticleFactory.create("o", "t", listOf("The union met."), false, 0)
        val p2 = book.plan(gen.generate("o", other.current).filter { it.point.headword == "union" }, CardMode.RECOGNIZE)
        book.commit("b2", p2, CardMode.RECOGNIZE)
        val unionId = book.cards.values.first { it.point.headword == "union" }.id
        assertEquals(3, book.cards[unionId]!!.occurrences.size)
        book.undo("b2"); assertEquals(2, book.cards[unionId]!!.occurrences.size); assertEquals(2, book.cards.size, book.cards.values.joinToString { it.id + it.point.key + it.createdBatch })
        book.excludeOld(unionId)
        assertEquals(1, book.plan(gen.generate("o", other.current).filter { it.point.headword == "union" }, CardMode.RECOGNIZE).newCount)
        book.undo("b1"); assertEquals(0, book.cards.size)
    }

    @Test fun uuidIdsNeverCollideAfterDelete() {
        val book = CardBook()
        fun cand(w: String) = Candidate(TestPoint(w, "n", "$w.n.1"), "义", emptyList(), false)
        val r1 = book.commit("b1", book.plan(listOf(cand("alpha"), cand("beta")), CardMode.RECOGNIZE), CardMode.RECOGNIZE)
        assertEquals(2, r1.created.distinct().size)
        assertTrue(r1.created.all { it.startsWith("c_") })
        // 删掉一张后再制卡：旧实现用 cards.size 生成 ID 会覆盖另一张
        assertTrue(book.deleteCard(r1.created[0]))
        val r2 = book.commit("b2", book.plan(listOf(cand("gamma")), CardMode.RECOGNIZE), CardMode.RECOGNIZE)
        assertEquals(2, book.cards.size)
        assertTrue(book.cards.containsKey(r1.created[1]))
        assertFalse(r2.created.single() in r1.created)
    }
    @Test fun pendingSensePersistedCountedAndResolved() {
        val book = CardBook()
        val bd = gen.generate("demo", demo.current).first { it.point.headword == "break down" }
        val r = book.commit("b1", book.plan(listOf(bd), CardMode.RECOGNIZE), CardMode.RECOGNIZE, isDemo = true)
        assertEquals(1, r.pendingCount); assertTrue(r.summary.contains("待确认 1"))
        assertEquals(1, book.pendingList().size)
        assertTrue(book.pendingList().single().isDemo)
        // 落盘模型可序列化往返（重启后恢复）
        val json = kotlinx.serialization.json.Json
        val back = json.decodeFromString(PendingSense.serializer(), json.encodeToString(PendingSense.serializer(), book.pendingList().single()))
        assertEquals(book.pendingList().single(), back)
        val card = book.resolvePending(back.id, "break_down.fail", "破裂")!!
        assertEquals("break_down.fail", card.point.senseId); assertTrue(card.isDemo)
        assertTrue(book.pendingList().isEmpty()); assertEquals(1, book.cards.size)
    }
    @Test fun demoCardsCarryIsDemoFlag() {
        val book = CardBook()
        val pick = gen.generate("demo", demo.current, hintsFor(demo)).filter { it.point.headword == "union" }
        book.commit("b1", book.plan(pick, CardMode.RECOGNIZE), CardMode.RECOGNIZE, isDemo = true)
        assertTrue(book.cards.values.single().isDemo)
        val book2 = CardBook()
        book2.commit("b1", book2.plan(pick, CardMode.RECOGNIZE), CardMode.RECOGNIZE)
        assertFalse(book2.cards.values.single().isDemo)
    }
}
