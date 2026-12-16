package app.yejian.english.domain

import app.yejian.english.ai.fake.*
import app.yejian.english.domain.ai.*
import app.yejian.english.domain.translation.*
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TranslationTest {
    private val src = "Talks between the union and the city broke down late on Friday."
    @Test fun draftsPerGranularity() {
        val st = DraftStore()
        val k1 = DraftKey("a", 1, Granularity.SENTENCE, "s1"); val k2 = DraftKey("a", 1, Granularity.PARAGRAPH, "p1")
        st.save(k1, "句"); st.save(k2, "段"); st.markDone(k1)
        assertEquals("句", st.get(k1)); assertEquals("段", st.get(k2))
        assertEquals(1 to 6, st.progress("a", Granularity.SENTENCE, 6)); assertEquals(0 to 3, st.progress("a", Granularity.PARAGRAPH, 3))
    }
    @Test fun leakyModelBlocked() = runTest {
        val ai = FakeTranslationAi(FakeMode.LEAKY)
        val draft = "周五晚些时候工会和市政府之间的会谈坏了。"
        val v = CritiqueValidator.validate(ai.critique(src, draft, 1), src, draft)
        val shown = v.issues.joinToString { it.hint + it.draftSpan + it.sourceSpan }
        assertFalse(shown.contains("谈判破裂")); assertFalse(shown.contains("答案"))
        assertEquals(2, v.rejected)
        assertTrue(v.issues.all { it.hint in HintCatalog.hints.values })
        assertEquals(Verdict.SUBSTANTIVE_ERROR, v.overall)
    }
    @Test fun equivalentCorrectTranslationAccepted() = runTest {
        val draft = "周五晚些时候，工会与市政府的谈判破裂了。"
        val v = CritiqueValidator.validate(FakeTranslationAi().critique(src, draft, 1), src, draft)
        assertEquals(Verdict.CORRECT, v.overall); assertTrue(v.issues.isEmpty())
    }
    @Test fun polishVsSubstantive() {
        val draft = "工会和城市之间的谈判周五晚破裂。"
        val raw = RawCritique("POLISH_OPTIONAL", listOf(RawCritiqueItem("POLISH_OPTIONAL", "the city", "城市", "STYLE", "H_FLUENCY")))
        val v = CritiqueValidator.validate(raw, src, draft)
        assertEquals(Verdict.POLISH_OPTIONAL, v.overall)
        // fabricated quote not in source => rejected
        val bad = RawCritique("SUBSTANTIVE_ERROR", listOf(RawCritiqueItem("SUBSTANTIVE_ERROR", "the mayor", "城市", "MEANING", "H_MEANING_SHIFT")))
        val vb = CritiqueValidator.validate(bad, src, draft)
        // 引文对不上的条目被拦截，但模型判的「实质误译」不会被改判为通过
        assertEquals(Verdict.SUBSTANTIVE_ERROR, vb.overall); assertEquals(1, vb.rejected)
        assertTrue(vb.issues.single().draftSpan.isEmpty()); assertEquals(src, vb.issues.single().sourceSpan)
    }
    @Test fun twoRoundsCompareAndDispute() = runTest {
        val ai = FakeTranslationAi()
        val s = TranslationSession(src)
        val d1 = "周五晚些时候工会和市政府之间的会谈坏了。"
        s.submitFirst(d1, CritiqueValidator.validate(ai.critique(src, d1, 1), src, d1))
        assertNull(s.visibleReference())
        assertEquals(1, s.countedErrors(s.first!!))
        s.dispute(s.first!!.issues[0].id); assertEquals(0, s.countedErrors(s.first!!))
        val d2 = "周五晚些时候，工会与市政府的谈判破裂了。"
        val cmp = s.submitRevision(d2, CritiqueValidator.validate(ai.critique(src, d2, 2), src, d2), ai.reference(src))
        assertEquals(1, cmp.fixed.size); assertTrue(cmp.remaining.isEmpty()); assertNotNull(s.visibleReference())
        assertEquals(d1, cmp.firstDraft)
    }
}
