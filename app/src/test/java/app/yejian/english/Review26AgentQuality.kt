package app.yejian.english

import app.yejian.english.domain.importer.SmartPage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class Review26AgentQuality {
    @Test fun conflictingLayersAndOrder(){
        assertTrue(AgentDocument.compareLayers("It costs 20.","It costs 30.","").contains("数字"))
        val p=SmartPage("p","a.pdf",2,"Many people live in the countryside. ".repeat(6))
        val warnings=AgentDocument.pageWarnings(listOf(p,p.copy(number=1),p.copy(number=4)))
        assertTrue(warnings.getValue("p-1").contains("颠倒"))
        assertTrue(warnings.getValue("p-4").contains("重复"))
        assertTrue(warnings.getValue("p-4").contains("连续"))
    }
    @Test fun cacheLifecycle(){
        val c=Conversation(cache=mapOf("old" to "a","fresh" to "b"),retentionDays=1,
            cacheTime=mapOf("old" to 1L,"fresh" to 90000000L))
        assertEquals(setOf("fresh"),c.prune(91000000L).cache.keys)
        assertEquals(2,c.copy(pending="resume").prune(91000000L).cache.size)
    }
    @Test fun safeStream(){
        assertEquals("",AgentDocument.visible("""{"paragraphs":["Never show raw data"]}"""))
        assertEquals("两篇",AgentDocument.visible("""{"tool":"plan","message":"两篇"""))
        assertEquals("",AgentDocument.visible("""{"tool":"read","ref":"A1"}"""))
    }
    @Test fun requestMissingTailOnly()=runBlocking {
        val article=OutlineRef(1,"Example",body=listOf(1,2))
        val items=AgentDocument.evidence(listOf(SmartPage("p","example",1,"One sentence.\nAnother sentence.")))
        var count=0
        val result=AgentDocument.rebuild(article,items.associateBy {it.num},"",6000,false){_,prompt->
            if(++count==1)"""{"paragraphs":["One sentence."]}"""
            else {
                assertFalse(prompt.contains("One sentence."))
                assertTrue(prompt.contains("Another sentence."))
                """{"paragraphs":["Another sentence."]}"""
            }
        }
        assertEquals(listOf("One sentence.","Another sentence."),result.paragraphs)
        assertEquals(2,count)
    }
    @Test fun tokenBoundaryChangeIsVisible(){
        assertTrue(AgentDocument.verify("a part","apart").isNotEmpty())
        assertTrue(AgentDocument.verify("This is\nfine.","This is fine.").isEmpty())
    }
}
