package app.yejian.english

import app.yejian.english.domain.srs.*
import app.yejian.english.domain.cards.*
import app.yejian.english.ui.askMessages
import app.yejian.english.ui.parseRetryExample
import app.yejian.english.ui.retryPrompt
import app.yejian.english.domain.article.*
import app.yejian.english.domain.translation.*
import org.junit.Assert.*
import org.junit.Test

class Review26Test {
    @Test fun undoNeverCrossesReview() {
        val s = ReviewScheduler()
        val first = s.rate("a", Rating.GOOD, 100L, QueueKind.ARTICLE_NEW)!!
        val second = s.rate("b", Rating.HARD, 101L, QueueKind.ARTICLE_NEW)!!
        assertNull(s.rate("a", Rating.AGAIN, 103L, QueueKind.FREE_PRACTICE))
        assertFalse(s.undoIfCurrent(first))
        assertTrue(s.undoIfCurrent(second))
        assertFalse(s.undoIfCurrent(second))
        assertTrue(s.undoIfCurrent(first))
        assertTrue(s.state("a").isNew)
    }
    @Test fun sparseIdsAndStalePlan() {
        val p = TestPoint("river","n","river")
        val saved = StoredCard("c2",p,CardMode.RECOGNIZE,"河流",emptyList(),"saved")
        val book = CardBook(listOf(saved))
        val c = Candidate(TestPoint("bank","n","shore"),"河岸",emptyList(),false)
        val plan = book.plan(listOf(c,c),CardMode.RECOGNIZE)
        assertEquals(1,book.commit("first",plan,CardMode.RECOGNIZE).created.size)
        assertEquals(saved,book.cards["c2"])
        assertTrue(book.commit("second",plan,CardMode.RECOGNIZE).created.isEmpty())
        val demo = book.commit("demo",plan,CardMode.RECOGNIZE,isDemo=true)
        assertTrue(book.cards.getValue(demo.created.single()).isDemo)
    }

    @Test fun againWaitsTenMinutes() {
        val s = ReviewScheduler()
        s.rate("a",Rating.AGAIN,0L,QueueKind.ARTICLE_NEW)
        for (kind in listOf(QueueKind.DUE_TODAY,QueueKind.ARTICLE_DUE)) {
            assertTrue(s.queue(kind,listOf("a"),setOf("a"),599999L,86400000L).isEmpty())
            assertEquals(listOf("a"),s.queue(kind,listOf("a"),setOf("a"),600000L,86400000L))
        }
    }

    @Test fun boundedUndo() {
        val s = ReviewScheduler()
        val first = s.rate("first", Rating.GOOD, 10L, QueueKind.ARTICLE_NEW)!!
        repeat(ReviewScheduler.UNDO_LIMIT) { s.rate("a",Rating.GOOD,20L+it,QueueKind.ARTICLE_NEW) }
        repeat(ReviewScheduler.UNDO_LIMIT) { assertNotNull(s.undoLast()) }
        assertNull(s.undoLast())
        assertEquals(first.after,s.state("first"))
    }
    @Test fun oldArticleMetadata() {
        val a = kotlinx.serialization.json.Json.decodeFromString(Article.serializer(), """{"id":"a","title":"old","isDemo":false,"createdAt":0,"versions":[{"versionNo":1,"paragraphs":[]}]}""")
        assertFalse(a.archived || a.favorite)
        assertNull(a.trashedAt)
        assertTrue(a.corrections.isEmpty())
    }
    @Test fun onlyExplicitQuestion() {
        val req = askMessages("hello",false)
        assertEquals(2,req.size)
        assertEquals("""{"role":"user","content":"hello"}""", req[1].toString())
        assertFalse(askMessages("Hi",true).toString().contains("直接闯关"))
    }
    @Test fun correctionsFollowUnitAndVersion() {
        val key = DraftKey("a", 1, Granularity.SENTENCE, "s1")
        val issue = Issue("one", Verdict.SUBSTANTIVE_ERROR, "bank", "银行", ErrorType.MEANING, "检查词义")
        val bad = ValidatedCritique(Verdict.SUBSTANTIVE_ERROR, listOf(issue, issue.copy(id="two")), 0)
        val good = ValidatedCritique(Verdict.CORRECT, emptyList(), 0)
        val first = emptyList<Correction>().graded(key, "river bank", "河银行", bad)
        val confirmed = listOf(first.single().copy(retry = true))
        assertEquals(confirmed, confirmed.graded(key, "river bank", "河银行", bad))
        assertEquals(confirmed, confirmed.graded(key.copy(versionNo=2), "river bank", "河岸", good))
        assertEquals(confirmed, confirmed.graded(key, "river bank", "河岸", good.copy(rejected=1)))
        val fixed = confirmed.graded(key, "river bank", "河岸", good).single()
        assertTrue(fixed.fixed && fixed.retry)
        val json = kotlinx.serialization.json.Json
        assertEquals(fixed, json.decodeFromString(Correction.serializer(), json.encodeToString(Correction.serializer(), fixed)))
    }
    @Test fun retryExampleHidesDraftAndRejectsRepetition() {
        val key = DraftKey("private-id",1,Granularity.SENTENCE,"private-unit")
        val issue = Issue("id",Verdict.SUBSTANTIVE_ERROR,"bank","私密译文",ErrorType.MEANING,"注意词义")
        val item = Correction(key,issue,"Sit by the bank.","私密译文")
        val prompt = retryPrompt(item).toString()
        assertFalse(prompt.contains("私密译文") || prompt.contains("private-id"))
        val json = """{"english":"Walk along the bank.","translation":"沿河岸走。","explanation":"这里指河岸。"}"""
        assertEquals("沿河岸走。",parseRetryExample(json,item.source).translation)
        assertTrue(runCatching { parseRetryExample(json,"Walk along the bank!") }.isFailure)
        assertTrue(runCatching { parseRetryExample(json.replace("Walk","答案"),item.source) }.isFailure)
    }
}
