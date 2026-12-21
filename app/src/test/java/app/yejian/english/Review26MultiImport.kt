package app.yejian.english

import app.yejian.english.domain.game.*
import app.yejian.english.data.PlanStorage
import org.junit.Assert.*
import org.junit.Test

class Review26MultiImport {
    private fun word(name:String,number:Int,level:Int,src:String="初中",meaning:String="苹果")=
        PlanWord(GameWord(name,meaning),number,src,level)
    private val a=listOf(word(" apple ",1,2),word("Apple",2,2),word("cat",3,1))
    private val b=listOf(word("APPLE",1,3,"四级","苹果公司"),word("conscientious",2,5,"四级"),word("cats",3,2,"四级"))
    private val pool=mergePlanSources(listOf(a,b))
    private val p=StudyPlan("a","计划")
    @Test fun mergeKeepsSourcesAndInflections(){
        assertEquals(6,pool.raw)
        assertEquals(2,pool.duplicates)
        assertEquals(4,pool.rows.size)
        val apple=pool.rows.first()
        assertEquals(3,apple.entry.origins.size)
        assertTrue(apple.matches("公司"))
        assertEquals(2,apple.entry.grade)
    }
    @Test fun previewAndActualOrderAgree(){
        for(order in listOf("由易到难","由难到易","原始序号","个人难度","随机","混合","自定义")){
            val rows=pool.ordered(order)
            val saved=p.appendPreview(rows.map { it.entry },order)
            assertEquals(rows.map { it.key },saved.levels.flatten())
            assertEquals(saved,PlanCodec.decode(PlanCodec.encode(saved)))
            assertEquals(rows,pool.ordered(order))
        }
    }
    @Test fun numbersDoNotSlideOrLeakBetweenPlans(){
        val rows=pool.ordered("由易到难")
        val first=p.appendPreview(rows.take(2).map {it.entry},"由易到难")
        assertEquals(listOf(3,4),importView(pool,rows,first,ImportFilter(numbers="3～4")).available.map { it.entry.mergedNumber })
        assertEquals(4,importView(pool,rows,p,ImportFilter()).available.size)
        assertEquals(2,importView(pool,rows,first,ImportFilter()).existing)
        assertEquals(setOf("apple","conscientious"),importView(pool,rows,p,ImportFilter(numbers="2",original=true)).available.map { it.key }.toSet())
    }
    @Test fun filtersUseSameNumbersAsList(){
        val rows=pool.ordered("由难到易")
        assertEquals("conscientious",rows.first().key)
        assertEquals("cat",rows.last().key)
        assertEquals(2,importView(pool,rows,p,ImportFilter(low=2,high=2)).available.size)
        assertFalse(importView(pool,rows,p,ImportFilter(numbers="5")).valid)
    }
    @Test fun splitAndJoinAcrossCursorLimit(){
        val k="game:plan:big"
        val raw="ABCD".repeat(600000)
        val parts=PlanStorage.split(k,raw)
        assertTrue(parts.all { it.v.length<500000 })
        assertEquals(raw,PlanStorage.join(parts.reversed())[k])
        assertTrue(runCatching{ PlanStorage.join(parts.dropLast(1)) }.isFailure)
    }
    @Test fun allBundledSpellingsSurviveMergeAndPersistence() {
        val loaded=app.yejian.english.domain.dict.DictAssets.loadAll(
            { path->java.io.File("src/main/assets",path).inputStream() },
            app.yejian.english.domain.dict.BuiltinDictionary())
        assertTrue(loaded.errors.toString(),loaded.errors.isEmpty())
        val byId=loaded.banks.associate { (b,entries)->
            b.bankId to entries.mapIndexed { i,e->
                PlanWord(GameWord(e.originalSpelling,e.zh,e.pos),i+1,b.bankId,2)
            }
        }
        val four=mergePlanSources(listOf("chuzhong","gaozhong","cet4","cet6").map { byId.getValue(it) })
        assertEquals(14265,four.raw)
        assertEquals(7552,four.rows.size)
        val combined=mergePlanSources(byId.values.toList())
        assertEquals(67330,combined.raw)
        assertEquals(19937,combined.rows.size)
        assertTrue(combined.rows.any { it.key=="socks" })
        val plan=p.appendPreview(combined.ordered("原始序号").map { it.entry },"原始序号")
        val packed=PlanCodec.encode(plan)
        val key="game:plan:"+p.id
        val split=PlanStorage.split(key,packed)
        assertTrue(split.size>1)
        val restored=PlanCodec.decode(PlanStorage.join(split).getValue(key))!!
        assertEquals(plan.words.size,restored.words.size)
        assertEquals(plan.levels,restored.levels)
        assertEquals(plan.words["socks"],restored.words["socks"])
    }
}
