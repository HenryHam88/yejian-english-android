package app.yejian.english.domain

import app.yejian.english.domain.article.*
import app.yejian.english.domain.demo.DemoArticle
import app.yejian.english.domain.text.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TextAndArticleTest {
    @Test fun blankNotImported() { assertNull(PasteImporter.prepare("   \n \t ")) }
    @Test fun keepsParagraphsAndCleansSpacesUndoable() {
        val raw = "Hello\u00A0 world  , friend.\n\nSecond   para."
        val d = PasteImporter.prepare(raw, "My title")!!
        assertEquals(listOf("Hello world, friend.", "Second para."), d.paragraphs)
        assertEquals("My title", d.title)
        assertTrue(d.cleanedChanges > 0)
        val u = d.undoCleaning()
        assertEquals(2, u.paragraphs.size); assertTrue(u.paragraphs[0].contains("  "))
    }
    @Test fun splitHandlesAbbrevAndDecimals() {
        val s = SentenceSplitter.split("Dr. Lee asked for a 3.5% rise. Neither side agreed! Is it over? Yes.")
        assertEquals(listOf("Dr. Lee asked for a 3.5% rise.", "Neither side agreed!", "Is it over?", "Yes."), s)
    }
    @Test fun splitInitialsAndUs() {
        assertEquals(1, SentenceSplitter.split("J. K. Rowling visited the U.S. in May.").size)
        assertEquals(2, SentenceSplitter.split("Prices rose e.g. food. Then they fell.").size)
    }
    @Test fun demoSplits() {
        val a = ArticleFactory.create("a", DemoArticle.TITLE, DemoArticle.PARAGRAPHS, true, 0)
        assertEquals(2, a.current.paragraphs.size)
        assertEquals(4, a.current.segments.size)
        assertEquals("The talks broke down over pay, but neither side ruled out another meeting.", a.current.segments[1].text)
        assertTrue(a.isDemo)
    }
    @Test fun mergeAndSplitKeepAnchors() {
        var a = ArticleFactory.create("a", "t", listOf("Talks broke down. Neither side moved."), false, 0)
        val s1 = a.current.segments[0]; val s2 = a.current.segments[1]
        val anchor = SpanAnchor(s2.id, 0, 7, 1) // "Neither"
        a = ArticleEditor.merge(a, s1.id, s2.id)
        assertEquals(1, a.current.segments.size)
        val m = ArticleEditor.remap(a, anchor, "Neither")!!
        assertEquals(s1.id, m.segmentId); assertEquals("Neither", a.current.segment(m.segmentId)!!.text.substring(m.start, m.end))
        // split back
        val at = a.current.segments[0].text.indexOf("Neither")
        a = ArticleEditor.split(a, s1.id, at)
        val m2 = ArticleEditor.remap(a, anchor, "Neither")!!
        assertNotEquals(s1.id, m2.segmentId)
        assertEquals("Neither", a.current.segment(m2.segmentId)!!.text.substring(m2.start, m2.end))
        val first = ArticleEditor.remap(a, SpanAnchor(s1.id, 6, 11, 1), "broke")!!
        assertEquals(s1.id, first.segmentId)
    }
    @Test fun editedTextDoesNotMisbind() {
        var a = ArticleFactory.create("a", "t", listOf("The talks broke down."), false, 0)
        val id = a.current.segments[0].id
        a = ArticleEditor.editText(a, id, "The negotiations failed.")
        assertNull(ArticleEditor.remap(a, SpanAnchor(id, 10, 15, 1), "broke"))
    }
}
