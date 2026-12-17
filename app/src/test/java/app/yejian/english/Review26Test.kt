package app.yejian.english

import app.yejian.english.domain.srs.*
import app.yejian.english.ui.askMessages
import app.yejian.english.domain.article.*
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
}
