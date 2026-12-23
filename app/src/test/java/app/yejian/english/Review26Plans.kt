package app.yejian.english
import kotlinx.coroutines.*
import app.yejian.english.ai.*
import app.yejian.english.game.GameCenter
import app.yejian.english.domain.game.*
import org.junit.Test
import org.junit.Assert.*

class Review26Plans {
    private val fruit=GameWord("apple","苹果")
    private val input=(1..15).map { PlanWord(if(it==1) fruit else GameWord("other$it","另一"),it,"源",2) }
    private fun base(id:String)=StudyPlan(id,id,rules=PlanRules(size=3,order="原始序号")).append(input)
    private val miss=GameResult(0,0,1,0,0f,42L,0,false,"FAILED",0,1,listOf(fruit),listOf(WordOutcome(fruit.key,fruit.word,0,3)))
    @Test fun sameWordDifferentPlan() {
        val a=base("A").record(0,miss,100L)
        val b=base("B")
        assertTrue(a.hard("apple"))
        assertFalse(b.hard("apple"))
        assertEquals(14,a.fresh())
        assertEquals(15,b.fresh())
        assertTrue(a.due(100L).isEmpty())
        assertEquals(1,a.due(100L+WordDraw.DAY_MS).size)
        assertTrue(b.due(100L+WordDraw.DAY_MS).isEmpty())
        assertEquals(1,a.progress.failures[0])
        assertTrue(b.progress.failures.isEmpty())
        assertEquals(a,GameJson.json.decodeFromString(StudyPlan.serializer(),GameJson.json.encodeToString(StudyPlan.serializer(),a)))
    }
    @Test fun appendAndResizeKeepStartedLevels() {
        val a=base("A").start(1,100L)
        val b=a.append(input+PlanWord(GameWord("orange","橙子"),16,"源",1)).configure(a.rules.copy(size=4))
        assertEquals(a.levels.take(2),b.levels.take(2))
        assertEquals(16,b.words.size)
        assertEquals(16,b.levels.flatten().distinct().size)
        assertEquals(a.frozen,b.frozen)
    }
    @Test fun boundedPictureWindow() {
        val a=base("A")
        assertEquals(9,a.window(0,3,0L).size)
        assertEquals(3,a.window(4,10,0L).size)
        assertEquals(0,a.window(5,1,0L).size)
        assertEquals(0,a.window(-1,1,0L).size)
    }
    @Test fun indexRangesRejectBadNumbers() {
        assertEquals(listOf(1,3,4,5),planIndices("1、3～5,4",15)?.toList())
        assertNull(planIndices("1-99999999",15))
        assertNull(planIndices("3-1",15))
        assertNull(planIndices("0",15))
    }
    @Test fun saveReloadAndDeleteRemainScoped()=runBlocking {
        val store=mutableMapOf<String,String>()
        val dir=java.nio.file.Files.createTempDirectory("plan").toFile()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        fun center()=GameCenter(scope,{ k,v->store[k]=v },GameImageService(ImageCache(dir),{null},scope),DepictabilityChecker({null}),flushDelayMs=60000)
        try {
            val g=center()
            val a=base("A")
            val b=base("B")
            g.savePlan(a)
            g.savePlan(b)
            val meta=SessionMeta("plan","A","A",0,500L)
            g.recordResult(meta,miss,600L)
            val engine=GameEngine(listOf(fruit),GameSettings(),123L)
            g.saveSession(engine.snapshot(meta))
            g.saveSession(engine.snapshot(meta.copy(listId="B")))
            g.flushNow()
            val h=center()
            h.preload(store)
            assertEquals(2,h.planSessions.value.size)
            assertEquals(b,h.plans.value["B"])
            assertTrue(h.plans.value.getValue("A").hard("apple"))
            assertTrue(h.spell.stats.isEmpty())
            h.dropPlan("A")
            h.flushNow()
            val last=center()
            last.preload(store)
            assertEquals(setOf("B"),last.plans.value.keys)
            assertEquals(setOf("B"),last.planSessions.value.keys)
        } finally {scope.cancel();dir.deleteRecursively()}
        Unit
    }
    @Test fun masteryNeedsAnotherDayAndPinSurvives() {
        val good=WordOutcome(fruit.key,"apple",1,0)
        val rules=PlanRules()
        var a=PlanStat(pin=true)
        repeat(3){ a=a.result(good,rules,1000L,0) }
        assertFalse(a.mastered)
        a=a.result(good,rules,1000L+WordDraw.DAY_MS,0)
        assertTrue(a.mastered && a.pin)
    }
    @Test fun specialisedPracticeDoesNotAdvanceLevels() {
        val a=base("A").record(-1,miss,100L)
        assertTrue(a.progress.stars.isEmpty())
        assertEquals(0,a.current())
        assertEquals(1,a.days.values.single().attempts)
        val keys=a.keys(0,100L)
        assertEquals(keys.distinct(),keys)
        assertEquals(1,keys.count { it=="apple" })
    }
    @Test fun fullCetSizePlanKeepsOrderAndBounds() {
        val words=(1..4544).map { PlanWord(GameWord("word$it","义项$it"),it,"CET-4",1+it%5) }
        val a=StudyPlan("cet","四级",PlanRules(order="原始序号")).append(words.asReversed())
        assertEquals(455,a.levels.size)
        assertEquals("word1",a.levels.first().first())
        assertEquals("word4544",a.levels.last().last())
        assertEquals(30,a.window(36,3,0L).size)
        assertEquals(4,a.window(454,10,0L).size)
        val packed=PlanCodec.encode(a)
        assertTrue(packed.length<1024*1024)
        assertEquals(a,PlanCodec.decode(packed))
        assertNull(PlanCodec.decode("invalid"))
    }
    @Test fun noWrongWordsOrReviewsCrossPlanBoundaries() {
        val a=base("A").record(0,miss,100L)
        val b=base("B")
        assertFalse("apple" in a.keys(1,200L))
        val nextDay=100L+WordDraw.DAY_MS
        assertTrue("apple" in a.keys(1,nextDay))
        assertFalse("apple" in b.keys(1,nextDay))
        assertEquals(1,a.window(0,3,nextDay).count { it.answer=="apple" })
        assertEquals(a.current(),a.start(1,nextDay).current())
    }
}
