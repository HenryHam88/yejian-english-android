package app.yejian.english

import app.yejian.english.domain.importer.SmartPage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.*
import org.junit.Assert.*
import org.junit.Test

class Review26Agent {
    private val dest=Grant(destination="four")
    private val row=Proposal(title="Time",paragraphs=listOf("Time is precious."))
    private val plan=ChangeSet(grant=dest,spaceVersion="v1",rows=listOf(row))
    private fun denied(p:ChangeSet,active:Grant=p.grant,auto:Boolean=false){
        assertTrue(runCatching {p.checkAccess(active,auto)}.isFailure)
    }
    @Test fun exactAuthorization(){
        plan.checkAccess(dest,false)
        denied(plan,dest.copy(destination="four-exams"))
        denied(plan.copy(grant=dest.copy(mode="只读")))
        denied(plan.copy(grant=dest.copy(until=1)))
        denied(plan.copy(newSpace="four"))
        denied(plan.copy(renameTo="four"))
        denied(plan.copy(rows=listOf(row.copy(existing="fake")),grant=dest.copy(update=true,readable=setOf("real"))))
        denied(plan.copy(rows=listOf(row.copy(issues=listOf("check")))))
        denied(plan.copy(rows=List(21){row}))
    }
    @Test fun automaticIsNarrow(){
        val p=plan.copy(grant=dest.copy(mode="限自动"))
        p.checkAccess(p.grant,true)
        denied(plan,auto=true)
        denied(p.copy(rows=listOf(row.copy(duplicate=true))),auto=true)
        denied(p.copy(rows=listOf(row.copy(issues=listOf("missing"),verified=true))),auto=true)
    }
    @Test fun fiveHundredPages(){
        val pages=(1..500).map {SmartPage("paper","paper.pdf",it,"Page $it\n"+"word ".repeat(300))}
        val items=AgentDocument.evidence(pages)
        assertEquals(1000,items.size)
        val batches=AgentDocument.batches(items,22000)
        assertEquals(items,batches.flatten())
        assertTrue(batches.size>30)
        val a=OutlineRef(1,"Test",body=(1..999).toList(),other=mapOf("答案" to listOf(1000)))
        AgentDocument.validate(OutlinePlan("",listOf(a)),items)
        for(last in listOf(emptyList(),listOf(1),listOf(1001),listOf(1000,1000))){
            assertTrue(runCatching {AgentDocument.validate(OutlinePlan("",listOf(a.copy(other=mapOf("答案" to last)))),items)}.isFailure)
        }
    }
    @Test fun rebuildAndCheckNumbers()=runBlocking {
        val items=AgentDocument.evidence(listOf(SmartPage("file","paper",1,"A Test\nA) Mr. Smith worked\n15 hours.\n1. What happened?")))
        val a=OutlineRef(1,"科技",body=listOf(2,3),other=mapOf("标题" to listOf(1),"题目" to listOf(4)))
        val p=AgentDocument.rebuild(a,items.associateBy {it.num},"",5000,false){_,_->"""{"paragraphs":["A) Mr. Smith worked 15 hours."]}"""}
        assertEquals("A Test",p.title)
        assertEquals("1. What happened?",p.extras["题目"])
        assertEquals("A) Mr. Smith worked 15 hours.",p.paragraphs.single())
        assertTrue(AgentDocument.verify(p.original,"A) Mr. Smith worked 16 hours.").isNotEmpty())
    }
    @Test fun historyRoundTrip(){
        val c=Conversation(grant=dest,turns=List(20){Turn(true,"turn $it")},plan=plan)
        val next=c.revise(plan.copy(rows=listOf(row.copy(group="June"))))
        val restored=agentJson.decodeFromString<Conversation>(agentJson.encodeToString(next))
        assertEquals(next,restored)
        assertEquals(plan,restored.past.single())
        assertNotEquals(plan.id,restored.plan!!.id)
    }
}
