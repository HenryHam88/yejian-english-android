package app.yejian.english.domain.game

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

fun planIndices(text:String,count:Int):Set<Int>? {
    val found=linkedSetOf<Int>()
    if(text.isBlank()) return found
    for(token in text.trim().split(Regex("[,，、;；\\s]+"))) {
        val bounds=token.split('-','~','～','—','至')
        val a=bounds.first().toIntOrNull() ?: return null
        val b=bounds.last().toIntOrNull() ?: return null
        if(bounds.size>2 || a !in 1..count || b !in a..count) return null
        found.addAll(a..b)
    }
    return found
}

@Serializable data class PlanWord(val w:GameWord,val number:Int,val source:String,val grade:Int,val origins:List<WordOrigin> = emptyList(),val mergedNumber:Int=0)
@Serializable data class PlanRules(
    val size:Int=10,val order:String="由易到难",val reviews:Int=3,val difficult:Int=2,
    val daily:Int=3,val every:Int=5,val threshold:Int=3,val consecutive:Int=2,
    val recentLimit:Int=3,val misses:Int=2,val automatic:Boolean=true,val skip:Boolean=false,
    val entry:EntryMode=EntryMode.FIRST,val speed:Difficulty=Difficulty.AUTO,
    val pictures:Int=3,val newGoal:Int=30
)
@Serializable data class PlanStat(
    val right:Int=0,val wrong:Int=0,val streak:Int=0,val recent:String="",val last:Long=0,
    val firstWin:Long=0,val missed:Int=0,val mastered:Boolean=false,val trouble:Boolean=false,
    val pin:Boolean=false,val grade:Int=0,val overrideHard:Boolean?=null
) {
    fun due(now:Long)=last>0 && now-last>=WordDraw.reviewIntervalMs(streak)
    fun result(o:WordOutcome,rules:PlanRules,now:Long,miss:Int):PlanStat {
        val fail=o.wrong>0
        val wins=if(fail) 0 else streak+1
        val start=if(fail) 0L else if(streak==0) now else firstWin
        val history=(recent+if(fail)"x" else "o").takeLast(5)
        val learned=wins>=3 && planDay(now)!=planDay(start)
        val flagged=fail && (wrong+o.wrong>=rules.threshold || history.endsWith("x".repeat(rules.consecutive)) ||
            history.count { it=='x' }>=rules.recentLimit || missed+miss>=rules.misses || mastered)
        return copy(right=right+o.correct,wrong=wrong+o.wrong,streak=wins,recent=history,last=now,firstWin=start,
            missed=missed+miss,mastered=learned,trouble=!learned && (flagged || trouble),
            overrideHard=if(learned || flagged) null else overrideHard)
    }
}
fun planDay(ms:Long)=Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
@Serializable data class PlanDay(val attempts:Int=0,val passed:Int=0,val fresh:Int=0,val good:Int=0,val bad:Int=0,
    val activeMs:Long=0, val tracked:Int=0,
    val reviewed:Set<String> = emptySet(), val reinforced:Set<String> = emptySet(),
    val stages:Int=0)

@Serializable data class StudyPlan(
    val id:String,val name:String,val rules:PlanRules=PlanRules(),
    val words:Map<String,PlanWord> = emptyMap(),val levels:List<List<String>> = emptyList(),
    val frozen:Map<Int,List<String>> = emptyMap(),val extras:Map<Int,List<String>> = emptyMap(),
    val stats:Map<String,PlanStat> = emptyMap(),val progress:ListProgress=ListProgress(id),
    val days:Map<Long,PlanDay> = emptyMap(),val lastStage:Int=0,
    val specials:Map<String,List<String>> = emptyMap(),
    val firstPassOrder:List<Int> = emptyList()
) {
    fun stat(k:String)=stats[k] ?: PlanStat()
    fun hard(k:String)=stat(k).let { it.pin || (it.overrideHard ?: (rules.automatic && it.trouble)) }
    fun personal(k:String):Int {
        val a=stat(k)
        return if(a.grade>0) a.grade else ((words[k]?.grade ?: 3)+when {
            a.mastered-> -2
            hard(k)->2
            a.wrong>a.right->1
            else->0
        }).coerceIn(1,5)
    }
    fun fresh()=words.size-stats.values.count { it.last>0 }
    fun due(now:Long)=stats.keys.filter { stat(it).due(now) }.sortedBy { stat(it).last }
    fun hardKeys()=stats.keys.filter { hard(it) }.sortedWith(compareByDescending<String> { stat(it).pin }.thenByDescending {stat(it).wrong})
    fun current()=levels.indices.firstOrNull { (progress.stars[it] ?: 0)==0 } ?: levels.size
    fun arrange(keys:List<String>):List<List<String>> {
        val sorted=when(rules.order) {
            "由易到难"->keys.sortedBy { words[it]?.grade }
            "由难到易"->keys.sortedByDescending { words[it]?.grade }
            "原始序号"->keys.sortedBy { words[it]?.number }
            "个人难度"->keys.sortedByDescending { personal(it) }
            "随机"->keys.shuffled()
            "混合"->keys.sortedBy { words[it]?.grade }.let { a->a.indices.map { i->a[if(i%2==0)i/2 else a.lastIndex-i/2] } }
            else->keys
        }
        return sorted.chunked(rules.size.coerceIn(3,50))
    }
    fun append(batch:List<PlanWord>):StudyPlan {
        val add=batch.filter { it.w.answer.isNotBlank() && it.w.answer !in words }.distinctBy { it.w.answer }.associateBy { it.w.answer }
        if(add.isEmpty()) return this
        val next=copy(words=words+add)
        return next.copy(levels=levels+next.arrange(add.keys.toList()))
    }
    fun configure(value:PlanRules):StudyPlan {
        val next=copy(rules=value)
        if(value.size==rules.size && value.order==rules.order) return next
        val start=((frozen.keys+extras.keys+progress.stars.keys).maxOrNull() ?: -1)+1
        return next.copy(levels=levels.take(start)+next.arrange(levels.drop(start).flatten()))
    }
    fun keys(i:Int,now:Long):List<String> {
        if(i !in levels.indices) return emptyList()
        val result=linkedSetOf<String>()
        result.addAll(frozen[i] ?: levels[i])
        result.addAll(extras[i].orEmpty())
        if(i !in frozen) {
            val hard=hardKeys()
            val difficult=hard.toSet()
            result.addAll(hard.filterNot { it in result }.take(rules.difficult))
            result.addAll(due(now).filterNot { it in result || it in difficult }.take(rules.reviews))
        }
        return result.toList()
    }
    fun window(start:Int,count:Int,now:Long):List<GameWord> {
        if(start !in levels.indices || count<1) return emptyList()
        return (start until start+minOf(levels.size-start,count)).flatMap { keys(it,now) }.distinct().mapNotNull { words[it]?.w }
    }
    fun start(i:Int,now:Long)=copy(frozen=frozen+(i to keys(i,now)))
    fun record(i:Int,r:GameResult,now:Long):StudyPlan {
        val updated=stats.toMutableMap()
        // One occurrence per spelling per settled round. Repeat answers still affect accuracy.
        val touched=mutableSetOf<String>()
        val reviews=mutableSetOf<String>()
        val hardWords=mutableSetOf<String>()
        var added=0
        for(o in r.perWord) {
            val k=GameText.norm(o.word)
            if(k !in words || o.correct+o.wrong==0 || !touched.add(k)) continue
            val prev=stat(k)
            if(prev.last==0L) added++ else reviews.add(k)
            if(hard(k)) hardWords.add(k)
            updated[k]=prev.result(o,rules,now,(o.wrong-(r.mistakes[o.key]?.count ?: 0)).coerceAtLeast(0))
        }
        val day=planDay(now)
        val d=days[day] ?: PlanDay()
        val pass=if(i in levels.indices && r.cleared && r.stars>0 && (progress.stars[i] ?: 0)==0) 1 else 0
        val stage=if(i == -2 && r.cleared && r.stars>0) nextStageEnd() else null
        val summary=d.copy(attempts=d.attempts+1,passed=d.passed+pass,fresh=d.fresh+added,
            good=d.good+r.correct,bad=d.bad+r.missed+r.wrongSubmits,
            tracked=d.tracked+1,activeMs=d.activeMs+r.durationMs.coerceAtLeast(0L),
            reviewed=d.reviewed+reviews,reinforced=d.reinforced+hardWords,
            stages=d.stages+if(stage!=null) 1 else 0)
        return copy(stats=updated,progress=if(i in levels.indices) progress.record(i,r) else progress,
            firstPassOrder=if(pass==1) clearedOrder()+i else firstPassOrder,
            lastStage=stage ?: lastStage,days=days+(day to summary))
    }
}

// Keep each large plan below the Android cursor window by compressing repeated strings.
object PlanCodec {
    fun encode(plan:StudyPlan):String {
        val bytes=java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(bytes).bufferedWriter().use { it.write(GameJson.json.encodeToString(StudyPlan.serializer(),plan)) }
        return java.util.Base64.getEncoder().encodeToString(bytes.toByteArray())
    }
    fun decode(raw:String):StudyPlan?=runCatching {
        val bytes=java.util.Base64.getDecoder().decode(raw)
        val text=java.util.zip.GZIPInputStream(bytes.inputStream()).bufferedReader().use { it.readText() }
        GameJson.json.decodeFromString(StudyPlan.serializer(),text)
    }.getOrNull()
}
