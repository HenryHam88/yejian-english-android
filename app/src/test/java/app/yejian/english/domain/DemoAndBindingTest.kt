package app.yejian.english.domain

import app.yejian.english.ai.fake.FakeSenseAi
import app.yejian.english.domain.ai.AiSenseRequest
import app.yejian.english.domain.article.ArticleFactory
import app.yejian.english.domain.cards.*
import app.yejian.english.domain.demo.DemoArticle
import app.yejian.english.domain.dict.*
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DemoAndBindingTest {
    private val dict = BuiltinDictionary(); private val wl = WordLookup(dict)
    private val demo = ArticleFactory.create("demo", DemoArticle.TITLE, DemoArticle.PARAGRAPHS, true, 0)
    private fun look(s: String, w: String) = wl.lookupAt(s, Tokenizer.tokens(s).indexOfFirst { it.text == w })!!

    @Test fun demoIsPrdSection2() {
        assertEquals(listOf("On Monday, workers and managers met to discuss a pay rise.", "The talks broke down over pay, but neither side ruled out another meeting.",
            "On Friday, both sides agreed to meet again the following week.", "They had not yet agreed on a pay rise."), demo.current.segments.map { it.text })
        assertTrue(demo.isDemo)
    }
    @Test fun demoPhrasesResolve() {
        val s = demo.current.segments
        assertEquals("break down", look(s[1].text, "broke").entry!!.headword)
        assertEquals("rule out", look(s[1].text, "ruled").entry!!.headword)
        assertEquals("neither", look(s[1].text, "neither").entry!!.headword)
        assertEquals("pay rise", look(s[0].text, "pay").entry!!.headword)
        assertEquals("agree to", look(s[2].text, "agreed").entry!!.headword)
        assertEquals("agree on", look(s[3].text, "agreed").entry!!.headword)
    }
    @Test fun demoCandidates() {
        val keys = CandidateGenerator(dict).generate("demo", demo.current).map { it.point.headword }
        assertTrue(keys.containsAll(listOf("pay rise", "break down", "rule out", "neither", "agree to", "agree on")))
        assertEquals(2, CandidateGenerator(dict).generate("demo", demo.current).first { it.point.headword == "pay rise" }.occurrences.size)
    }
    @Test fun bindingUsesAiSenseOrMarksPending() = runTest {
        val s = demo.current.segments[1].text
        val l = look(s, "broke")
        val ai = FakeSenseAi().contextSense(AiSenseRequest(l.surface, l.entry!!.headword, s, l.entry!!.senses.map { it.id }))
        val b = SenseBinder.bind(l.entry!!, ai)
        assertEquals(TestPoint("break down", "phr v", "break_down.fail"), b.point); assertFalse(b.needsConfirm)
        val pending = SenseBinder.bind(l.entry!!, null)
        assertTrue(pending.needsConfirm); assertNull(pending.point.senseId)
        assertEquals("break_down.machine", SenseBinder.bind(l.entry!!, ai, userPicked = "break_down.machine").point.senseId)
        assertEquals("rule_out.exclude", SenseBinder.bind(look(s, "ruled").entry!!, null).point.senseId)
    }
}
