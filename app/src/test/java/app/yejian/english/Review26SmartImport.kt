package app.yejian.english

import app.yejian.english.domain.article.*
import app.yejian.english.domain.importer.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class Review26SmartImport {
    private fun plan(vararg pages:SmartPage,prefs:ImportPrefs=ImportPrefs()):List<Outline>{
        val d=SmartDraft(pages=pages.toList(),prefs=prefs)
        val chunks=SmartRules.chunks(d)
        return SmartRules.assemble(d,chunks,chunks.map(SmartRules::local))
    }
    private fun page(i:Int,text:String,file:String="A")=SmartPage(file,"英语教材.pdf",i,text)
    @Test fun examAndCrossPage(){
        val r=plan(page(1,"Unit 1\nPassage One\nThe river flows through"),
            page(2,"a small town.\nQuestions\n1. Why?\nA. Yes\n答案 A\n解析 因果关系\nPassage Two\nNew topic.\n译文 新话题。"))
        assertEquals(2,r.size)
        assertEquals("Unit 1",r.first().group)
        assertEquals("The river flows through a small town.",r.first().paragraphs().single())
        val a=r.first().info("b",0)
        assertTrue(a.attachments.getValue("题目").contains("Why"))
        assertTrue(a.attachments.getValue("答案").contains("A"))
        assertEquals(2,a.pages.size)
        assertTrue("原文翻译" in r.last().info("b",1).attachments)
    }
    @Test fun libraryAndTextStaySeparate(){
        val pages=listOf(page(1,"Chapter 1\nSome text.\nChapter 2\nA second section."),page(1,"A different file.","B"))
        assertEquals(3,plan(*pages.toTypedArray()).size)
        assertEquals(2,plan(*pages.toTypedArray(),prefs=ImportPrefs(mode="仅提取文字")).size)
        val a=plan(pages.first().copy(articleId="kept"))
        assertEquals("kept",a.single().existing)
        assertEquals(4,a.single().parts.size)
    }
    @Test fun rejectsIncompleteOrOverlappingAssignments(){
        val c=SmartRules.chunks(SmartDraft(pages=listOf(page(1,"First.\nSecond.")))).single()
        val good="""{"blocks":[[0,"正文","文章一","考研","真题","社会",3],[1,"正文"]]}"""
        assertEquals("真题",SmartRules.parseMarks(c,good).first().space)
        for(bad in listOf(good.replace("[1,","[0,"),good.replace("[1,","[2,"),good.replace("正文","未知"),"""{"blocks":[]}"""))
            assertTrue(runCatching {SmartRules.parseMarks(c,bad)}.isFailure)
    }
    @Test fun repeatedScreenshotsAndSplitWords(){
        val t="Many people plant flowers by the river near our home."
        val a=page(1,"The first line.\n$t").copy(image=true)
        val b=page(1,"$t\nThe last line.","B").copy(image=true)
        val x=plan(a,b).single()
        assertEquals(1,x.parts.count { it.kind=="重叠内容" })
        assertEquals(3,x.paragraphs().size)
        assertEquals(2,plan(a,b,prefs=ImportPrefs(joinPhotos=false)).size)
        assertEquals("A whole international school.",plan(page(1,"A whole inter-"),page(2,"national school.")).single().paragraphs().single())
    }
    @Test fun normalizedDedupAgainstTrashAndBatch(){
        val old=ArticleFactory.create("old","A",listOf("The school."),false,0).copy(trashedAt=20)
        val rows=plan(page(1,"Passage One\nTHE   SCHOOL.\nPassage Two\nHello.\nPassage Three\nHello."))
        val match=SmartRules.match(rows,listOf(old))
        assertEquals("old",match[0].duplicate)
        assertEquals("@2",match[2].duplicate)
        assertEquals(1,match.count {it.ready()})
        assertEquals(1,SmartRules.match(match.mapIndexed {i,r->r.copy(include=i!=1)},listOf(old)).count {it.ready()})
    }
    @Test fun fiveHundredPageOrderAndRoundTrip(){
        val pages=(1..500).map { page(it,"Lesson $it\nThe school day $it.") }
        val items=plan(*pages.toTypedArray(),prefs=ImportPrefs(mode="按主题"))
        assertEquals(500,items.size)
        assertEquals("Lesson 500",items.last().title)
        assertEquals("教育",items.last().space)
        assertEquals(1000,items.flatMap {it.parts}.map {it.id}.distinct().size)
        val d=SmartDraft(pages=pages,rows=items)
        assertEquals(d,Json.decodeFromString(SmartDraft.serializer(),Json.encodeToString(SmartDraft.serializer(),d)))
    }
    @Test fun oldArticleWithoutSourceReadsAndHasStableAnchors(){
        val a=ArticleFactory.create("a","A",listOf("My book."),false,1)
        val json=Json.encodeToString(Article.serializer(),a)
        assertFalse(json.contains("sourceInfo"))
        val old=Json.decodeFromString(Article.serializer(),json)
        val x=old.copy(sourceInfo=SourceInfo(group="Unit 1"))
        assertEquals(a.current,x.current)
        assertEquals(x,Json.decodeFromString(Article.serializer(),Json.encodeToString(Article.serializer(),x)))
    }
    @Test fun neverInventBodyWhenOnlyAnswers(){
        val q=plan(page(1,"答案 A\n解析 只有参考答案。")).single()
        assertTrue(q.paragraphs().isEmpty())
        assertTrue(q.issues.isNotEmpty())
    }
    @Test fun revisionAndLossGuard(){
        val pages=listOf(page(1,"Passage One\nRain.\nPassage Two\nSnow."))
        val rows=plan(pages.single())
        val merged=SmartRules.revisions(rows,"""{"groups":[{"ids":[1,2],"space":"天气"}]}""")
        val d=SmartDraft(pages=pages,rows=merged)
        SmartRules.verify(d)
        assertEquals("天气",merged.single().space)
        assertEquals(listOf("Rain.","Snow."),merged.single().paragraphs())
        for(ids in listOf("1","1,1","2,1","1,2,3","")){
            assertTrue(runCatching {SmartRules.revisions(rows,"""{"groups":[{"ids":[$ids]}]}""")}.isFailure)
        }
        assertTrue(runCatching { SmartRules.verify(d.copy(rows=rows.drop(1))) }.isFailure)
        assertTrue(runCatching { SmartRules.verify(d.copy(rows=listOf(rows.first(),rows.first()))) }.isFailure)
    }
    @Test fun headersAndSkippedPages(){
        val x=plan(*(listOf(1,3,4).map {page(it,"English Weekly\nThe news on day $it.\n$it")}).toTypedArray()).single()
        assertEquals(3,x.paragraphs().size)
        assertTrue(x.issues.any {it.contains("页码不连续")})
        assertTrue(x.info("batch",1).original.contains("English Weekly"))
    }
    @Test fun wrappedExamWithLetteredBodyAndOptions(){
        val a=plan(page(1,"A) The author wanted to know\nwhy birds travel. Naturally,\nthey follow the seasons.\nB) The team took pictures of\nseveral birds.\nQuestions\n1. Which bird?\nA) Finch\nB) Crow")).single()
        assertEquals(listOf("A) The author wanted to know why birds travel. Naturally, they follow the seasons.","B) The team took pictures of several birds."),a.paragraphs())
        assertTrue(a.info("k",0).attachments.getValue("题目").contains("B) Crow"))
        assertEquals(3,ArticleFactory.create("a","Birds",a.paragraphs(),false,0).current.segments.size)
    }
    @Test fun pageBreakAndAbbreviations(){
        val a=plan(page(1,"Dr.\nTaylor works in the U.S.\nresearch center. A well-"),page(2,"known team works here.\n\nNext paragraph.")).single()
        assertEquals(listOf("Dr. Taylor works in the U.S. research center. A well-known team works here.","Next paragraph."),a.paragraphs())
    }
    @Test fun fixWordBoundaryButDoNotInventCorrection(){
        val x=plan(page(1,"An inter-\nnational project55 was announced.")).single()
        assertEquals("An international project55 was announced.",x.paragraphs().single())
        assertTrue(x.issues.any {it.contains("数字")})
    }
    @Test fun preserveSourceCardWhenRepairing(){
        val a=ArticleFactory.create("a","Test",listOf("The museum displays works of","modern artists."),false,0)
        val anchor=SpanAnchor(a.current.segments.last().id,0,6,1)
        val result=ReadingFlow.repaired(a,listOf("The museum displays works of modern artists."))
        assertEquals(2,result.versions.size)
        assertEquals(a.current,result.versions.first())
        val mapped=ArticleEditor.remap(result,anchor,"modern")!!
        assertEquals("modern",result.current.segment(mapped.segmentId)!!.text.substring(mapped.start,mapped.end))
        assertTrue(runCatching {ReadingFlow.repaired(a,listOf("The museum displays works."))}.isFailure)
    }
    @Test fun aiMayLinkButNeverReplaceWords(){
        val d=SmartDraft(pages=listOf(page(1,"First.\nNext.")))
        val c=SmartRules.chunks(d).single()
        val marks=SmartRules.parseMarks(c,"""{"blocks":[[0,"正文"],[1,"正文","","","","",2,"续行"]]}""")
        val x=SmartRules.assemble(d,listOf(c),listOf(marks)).single()
        assertEquals("First. Next.",x.paragraphs().single())
        assertEquals("First.\nNext.",x.info("test",0).original)
    }
}
