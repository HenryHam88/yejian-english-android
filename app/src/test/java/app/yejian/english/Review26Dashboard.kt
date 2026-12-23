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
        // 7-day stage review triggers after 7 days rather than same-day after 5 levels.
        assertEquals(0,p.stageCount(noon))
        val weekLater=noon+7*WordDraw.DAY_MS
        assertEquals(1,p.stageCount(weekLater))
        val a=p.stageWords(weekLater)
        assertTrue(a.isNotEmpty())
        p=p.round(-2,weekLater,a)
        assertEquals(1,p.days.getValue(day+7).stages)
        assertEquals(12,p.current())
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
        val weekLater=noon+7*WordDraw.DAY_MS
        assertEquals(1,p.stageCount(weekLater))
        assertEquals(5,p.clearedOrder().size)
        assertEquals(0,p.current())
        assertEquals(0,p.copy(rules=p.rules.copy(every=0)).stageCount(weekLater))
    }
    @Test fun weeklyStagePrioritizesHardAndRotatesLargeHardPools(){
        var p=plan()
        repeat(5){p=p.round(it,noon,p.levels[it])}
        val hardest=p.levels[4].last()
        repeat(3){p=p.round(-1,noon+1+it,listOf(hardest),false)}
        val weekLater=noon+7*WordDraw.DAY_MS
        assertEquals(hardest,p.stageWords(weekLater).first())
        val pool=p.words.keys.take(120)
        p=p.copy(stats=pool.associateWith { PlanStat(pin=true) })
        val used=mutableSetOf<String>()
        repeat(3){
            val batch=p.practiceBatch(p.hardKeys())
            assertEquals(50,batch.size)
            used.addAll(batch)
            p=p.round(-1,noon+it,batch)
        }
        assertEquals(120,used.size)
        assertEquals(120,p.days.getValue(day).reinforced.size)
    }
    @Test fun calendarSeparatesOverdueTodayLaterAndFuture(){
        val p=plan().copy(stats=mapOf(
            "word1" to PlanStat(last=noon-86400000L,streak=0),
            "word2" to PlanStat(last=noon-86400000L+3600000L,streak=1),
            "word3" to PlanStat(last=noon,streak=2),
            "word4" to PlanStat(last=noon,streak=3),
            "word5" to PlanStat(pin=true)))
        // Both word1 (missed yesterday) and word2 (1-day interval from yesterday) are due today by calendar day.
        assertEquals(setOf("word1","word2"),p.due(noon).toSet())
        assertEquals(listOf(2,0,0,1,0,0,0),p.calendar(noon))
    }
    @Test fun targetAndActualUseRemainingProgressAndRestDays(){
        var p=plan(180)
        repeat(12){p=p.round(it,noon,p.levels[it])}
        assertEquals(LocalDate.ofEpochDay(day+2),p.forecast(day).goal)
        assertEquals(LocalDate.ofEpochDay(day+1),p.forecast(day).pace)
        val afterBreak=p.forecast(day+6)
        assertEquals(7,afterBreak.sample)
        assertEquals(LocalDate.ofEpochDay(day+9),afterBreak.pace)
        assertNull(p.forecast(day+7).pace)
    }
    @Test fun oldPlanWithStarsContinuesWithoutRecounting(){
        var p=plan().copy(progress=ListProgress("test",stars=(0..5).associateWith {3}),
            days=mapOf(day to PlanDay(attempts=6,passed=6,fresh=60)),lastStage=5)
        p=PlanCodec.decode(PlanCodec.encode(p))!!
        assertEquals(6,p.clearedOrder().size)
        for(i in 6..9) p=p.round(i,noon,p.levels[i])
        assertEquals(10,p.days.getValue(day).passed)
        assertEquals(4,p.days.getValue(day).tracked)
        assertEquals(0,p.stageCount(noon))
        assertEquals(1,p.stageCount(noon+7*WordDraw.DAY_MS))
    }
}
