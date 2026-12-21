package app.yejian.english

import app.yejian.english.domain.game.*
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class Review26Dashboard {
    private val noon=LocalDate.of(2026,12,21).atTime(12,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val day=planDay(noon)
    private fun plan(n:Int=150)=StudyPlan("test","test").append((1..n).map {
        PlanWord(GameWord("word$it","释义$it"),it,"词库",2)
    })
    private fun StudyPlan.round(i:Int,at:Long,keys:List<String>,win:Boolean=true):StudyPlan {
        val list=keys.map { words.getValue(it).w }
        val result=GameResult(1,if(win) list.size else 0,if(win)0 else list.size,0,if(win)1f else 0f,
            30000L,if(win)3 else 0,win,if(win)"CLEARED" else "FAILED",0,1,if(win) emptyList() else list,
            list.map { WordOutcome(it.key,it.word,if(win)1 else 0,if(win)0 else 1) })
        return record(i,result,at)
    }
    @Test fun twelveEngineGamesInOneDayAndTwoDeferredStages(){
        var p=plan()
        repeat(12){i->
            p=p.start(i,noon)
            val words=p.keys(i,noon).map { p.words.getValue(it).w }
            val e=GameEngine(words,GameSettings(),i.toLong()+1)
            e.paused=true
            repeat(500){e.step(0.1)}
            assertEquals(0L,e.result().durationMs)
            e.paused=false
            var tick=0
            while(e.outcome==null && tick++<5000){
                e.step(.1)
                for(c in e.cards) if(c.active && c.state==GameEngine.CardState.FALLING)
                    e.onInput(words[c.word].word)
            }
            assertTrue(e.result().cleared)
            p=p.record(i,e.result(),noon+i*60000L)
            assertEquals(i+1,p.current())
        }
        val d=p.days.getValue(day)
        assertEquals(12,d.passed)
        assertTrue(d.goalText(3).contains("400%"))
        assertEquals(120,d.fresh)
        assertEquals(120,p.calendar(noon)[1])
        assertEquals(2,p.stageCount())
        val a=p.stageWords(noon)
        p=p.round(-2,noon+900000,a,false)
        assertEquals(2,p.stageCount())
        p=p.round(-2,noon+930000,a)
        val b=p.stageWords(noon)
        assertTrue(a.intersect(b.toSet()).isEmpty())
        p=p.round(-2,noon+960000,b)
        assertEquals(0,p.stageCount())
        assertEquals(2,p.days.getValue(day).stages)
        assertEquals(12,p.current())
        assertEquals(40,p.days.getValue(day).reviewed.size)
        assertEquals(p,PlanCodec.decode(PlanCodec.encode(p)))
    }
    @Test fun failureRetryFiveReplaysAndMidnight(){
        var p=plan()
        val keys=p.levels.first()
        val midnight=noon+43200000L
        p=p.round(0,midnight-900000,keys,false)
        assertEquals(0,p.days.getValue(day).passed)
        assertEquals(10,p.errorsToTrain().size)
        repeat(6){p=p.round(0,midnight-600000+it*30000,keys)}
        val a=p.days.getValue(day)
        assertEquals(1,a.passed)
        assertEquals(10,a.fresh)
        assertEquals(10,a.reviewed.size)
        assertEquals(210000L,a.activeMs)
        assertEquals("85%",a.accuracyText())
        p=p.round(-1,midnight+1000,keys)
        assertEquals(0,p.days.getValue(day+1).fresh)
        assertEquals(10,p.days.getValue(day+1).reviewed.size)
        assertEquals(0,p.days.getValue(day+1).passed)
        assertTrue(p.errorsToTrain().isEmpty())
    }
    @Test fun oldSaveAndMixedDayRemainReadable(){
        val old="""{"id":"a","name":"A","days":{"123":{"attempts":2,"passed":1,"fresh":10,"good":18,"bad":2}}}"""
        val p=GameJson.json.decodeFromString(StudyPlan.serializer(),old)
        assertEquals(0,p.days.getValue(123L).tracked)
        assertEquals("90%",p.days.getValue(123L).accuracyText())
        assertEquals(p,PlanCodec.decode(PlanCodec.encode(p)))
    }
    @Test fun longRunThirtyDaysAcrossPlansAndRestarts(){
        var p=plan(13611)
        assertEquals(1362,p.levels.size)
        val q=plan().copy(id="other")
        var count=0
        repeat(30){n->
            val now=noon+n*86400000L
            repeat(n%8+1){
                p=p.round(count,now,p.levels[count])
                count++
            }
            if(n%7==0) p=PlanCodec.decode(PlanCodec.encode(p))!!
            assertEquals(count,p.current())
            assertEquals(n%8+1,p.days.getValue(day+n).passed)
        }
        assertEquals(30,p.days.size)
        assertEquals(7,p.forecast(day+29).sample)
        assertNotNull(p.forecast(day+29).pace)
        assertNull(p.forecast(day+40).pace)
        assertTrue(q.days.isEmpty())
        assertTrue(q.stats.isEmpty())
    }
    @Test fun outOfOrderAndRepeatedHardPractice(){
        var p=plan()
        val one=listOf("word1")
        repeat(3){p=p.round(-1,noon,one,false)}
        assertEquals(one,p.hardKeys())
        p=p.round(-1,noon+1000,one)
        assertEquals(one.toSet(),p.days.getValue(day).reinforced)
        for(i in listOf(7,2,4,6,9,9)) p=p.round(i,noon+2000,p.levels[i])
        assertEquals(1,p.stageCount())
        assertEquals(5,p.clearedOrder().size)
        assertEquals(0,p.current())
        assertEquals(0,p.copy(rules=p.rules.copy(every=0)).stageCount())
    }
}
