package app.yejian.english.stage2

import app.yejian.english.domain.cards.*
import app.yejian.english.domain.srs.*
import app.yejian.english.domain.strategy.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class StrategyCrossSourceTest {
    private val addrV = TestPoint("address", "v", "address.v.deal")
    private val addrN = TestPoint("address", "n", "address.n.place")
    private val art = LearnSource.ArticleSrc("a1"); private val cet6 = LearnSource.BankSrc("cet6")

    @Test fun addressAcrossSources() {
        val pol = CrossSourcePolicy()
        pol.setSource(art, SourcePolicy(setOf(CardMode.RECOGNIZE)))
        pol.setSource(cet6, SourcePolicy(setOf(CardMode.RECOGNIZE, CardMode.SPELL)))
        // 文章：只理解
        val dA = pol.decide(addrV, listOf(art), emptySet())
        assertEquals(setOf(CardMode.RECOGNIZE), dA.modes)
        // 文章里先建了理解卡；在六级库再遇到 → 复用理解、补拼写
        val dB = pol.decide(addrV, listOf(art, cet6), setOf(CardMode.RECOGNIZE))
        assertEquals(setOf(CardMode.RECOGNIZE, CardMode.SPELL), dB.modes); assertEquals(setOf(CardMode.SPELL), dB.missingModes)
        assertEquals("文章 a1", dB.sourceByMode[CardMode.RECOGNIZE]); assertEquals("词库 cet6", dB.sourceByMode[CardMode.SPELL])
        assertEquals("已学过理解，可新增：拼写卡", pol.excludeOldPrompt(dB))
        // 来源策略互不覆盖：回到文章仍只理解
        assertEquals(setOf(CardMode.RECOGNIZE), pol.decide(addrV, listOf(art), setOf(CardMode.RECOGNIZE, CardMode.SPELL)).modes)
        // 名词义（地址）是独立考点
        assertEquals(setOf(CardMode.RECOGNIZE, CardMode.SPELL), pol.decide(addrN, listOf(cet6), emptySet()).missingModes)
    }
    @Test fun progressSharedPerModeAndIndependentSpelling() {
        val book = CardBook(); val sch = ReviewScheduler()
        fun cand(p: TestPoint, art: String) = Candidate(p, "处理", listOf(Occurrence(art, app.yejian.english.domain.article.SpanAnchor("s1", 0, 7, 1), "address")), false)
        book.commit("r1", book.plan(listOf(cand(addrV, "a1")), CardMode.RECOGNIZE), CardMode.RECOGNIZE)
        val rec = book.cards.values.single().id
        sch.rate(rec, Rating.GOOD, 0, QueueKind.ARTICLE_NEW)
        val p2 = book.plan(listOf(cand(addrV, "bank:cet6")), CardMode.RECOGNIZE); assertEquals(1, p2.reuseCount)
        book.commit("r2", p2, CardMode.RECOGNIZE)
        val sp = book.plan(listOf(cand(addrV, "bank:cet6")), CardMode.SPELL); assertEquals(1, sp.newCount)
        val spell = book.commit("s1", sp, CardMode.SPELL).created.single()
        assertTrue(sch.state(spell).isNew); assertFalse(sch.state(rec).isNew) // 拼写独立评分，理解进度复用
        val n = book.plan(listOf(cand(addrN, "bank:cet4")), CardMode.RECOGNIZE); assertEquals(1, n.newCount) // 名词义不混入
    }
    @Test fun lockSessionAndRestoreInheritance() {
        val pol = CrossSourcePolicy(); pol.setSource(cet6, SourcePolicy(setOf(CardMode.RECOGNIZE, CardMode.SPELL)))
        pol.lock(addrV, setOf(CardMode.RECOGNIZE))
        assertEquals("锁定词项", pol.decide(addrV, listOf(cet6), emptySet()).sourceByMode[CardMode.RECOGNIZE])
        pol.sessionCustom(addrV, setOf(CardMode.SPELL))
        assertEquals(setOf(CardMode.SPELL), pol.decide(addrV, listOf(cet6), emptySet()).modes)
        pol.endSession(); pol.unlock(addrV)
        assertEquals(setOf(CardMode.RECOGNIZE, CardMode.SPELL), pol.decide(addrV, listOf(cet6), emptySet()).modes)
        assertEquals(5, pol.history.size) // 历史不删
        // 全局自适应默认
        assertTrue(pol.global.adaptive)
        assertEquals("全局默认", pol.decide(addrN, emptyList(), emptySet()).sourceByMode[CardMode.RECOGNIZE])
    }
}
