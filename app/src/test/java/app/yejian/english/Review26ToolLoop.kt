package app.yejian.english

import app.yejian.english.domain.article.ArticleFactory
import app.yejian.english.domain.space.Space
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class Review26ToolLoop {
    private val spaces=listOf(Space("four","四级"),Space("read","四级阅读"),Space("private","私人"))
    private val a=ArticleFactory.create("a","考试",listOf("Secret body."),false,1,"four")
    private val grant=Grant(destination="four",catalog=setOf("four","read"),writable=setOf("read"),readable=setOf("a"),update=true)
    private fun engine(g:Grant=grant)=AgentTools(Conversation(grant=g),spaces,listOf(a,a.copy(id="b",title="隐私")))
    @Test fun observesAndPlans()=runBlocking {
        val calls=ArrayDeque(listOf("""{"tool":"spaces"}""","""{"tool":"search","ref":"S1"}""",
            """{"tool":"plan","target":"S2","changes":[{"ref":"A1","group":"June"}]}"""))
        val trace=mutableListOf<String>()
        val result=engine().run("查找考试",{
            assertFalse(it.contains("私人") || it.contains("隐私") || it.contains("Secret body"))
            if(calls.size==1)assertTrue(it.contains("考试"))
            calls.removeFirst()
        }){k,_->trace.add(k)}
        val p=result.proposal!!
        assertEquals("read",p.targetId)
        assertEquals("a",p.rows.single().existing)
        assertEquals("June",p.rows.single().group)
        assertEquals(listOf("查询空间","查找文章"),trace)
        p.checkAccess(grant,false)
    }
    @Test fun blocksForgedAndUnseenRefs()=runBlocking {
        for(call in listOf("""{"tool":"sql"}""","""{"tool":"plan","target":"S9"}""",
            """{"tool":"plan","changes":[{"ref":"A1"}]}""","""{"tool":"read","ref":"A1"}""","""{"tool":"search"}""")){
            assertTrue(runCatching {engine().run("",{call}){_,_->}}.isFailure)
        }
    }
    @Test fun cannotRecycleWithoutGrant()=runBlocking {
        val calls=ArrayDeque(listOf("""{"tool":"search"}""","""{"tool":"plan","changes":[{"ref":"A1","action":"trash"}]}"""))
        assertTrue(runCatching {engine().run("",{calls.removeFirst()}){_,_->}}.isFailure)
    }
    @Test fun repairCannotRewrite()=runBlocking {
        val calls=ArrayDeque(listOf("""{"tool":"search"}""","""{"tool":"plan","changes":[{"ref":"A1","action":"repair","paragraphs":["New content."]}]}"""))
        assertTrue(runCatching {engine(grant.copy(repair=true)).run("",{calls.removeFirst()}){_,_->}}.isFailure)
    }
}
