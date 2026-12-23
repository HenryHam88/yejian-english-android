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
    val pictures:Int=3,val newGoal:Int=30,val stageDays:Int=7
) {
    fun effectiveStageDays():Int = if(every<=0 || stageDays<=0) 0 else stageDays
}

@Serializable data class PlanStat(
    val right:Int=0,val wrong:Int=0,val streak:Int=0,val recent:String="",val last:Long=0,
    val firstWin:Long=0,val missed:Int=0,val mastered:Boolean=false,val trouble:Boolean=false,
    val pin:Boolean=false,val grade:Int=0,val overrideHard:Boolean?=null,
    val lastDay:Long?=null,val dueDay:Long?=null,val dayStreak:Int=-1,
    val shortCycle:Boolean=false,val hardStreak:Int=0
) {
    fun effectiveLastDay():Long? = lastDay ?: if(last>0L) planDay(last) else null
    fun effectiveDayStreak():Int = if(dayStreak>=0) dayStreak else streak
    fun isShortCycle(isHard:Boolean):Boolean = isHard || shortCycle || (last>0L && effectiveDayStreak()<=0)

    fun intervalDays(isHard:Boolean):Long {
        if(isShortCycle(isHard)) {
            return when {
                hardStreak<=0 -> 1L
                hardStreak==1 -> 1L
                hardStreak==2 -> 2L
                else -> 4L
            }
        }
        val s=effectiveDayStreak()
        return when {
            s<=1 -> 1L
            s==2 -> 3L
            s==3 -> 7L
            s==4 -> 14L
            else -> 30L
        }
    }

    fun effectiveDueDay(isHard:Boolean=false):Long? {
        val ld=effectiveLastDay() ?: return null
        val computed=ld+intervalDays(isHard)
        val stored=dueDay
        return when {
            stored==null -> computed
            isHard -> minOf(maxOf(stored,ld+1L),computed)
            else -> maxOf(stored,ld+1L)
        }
    }

    fun seenOn(day:Long):Boolean = effectiveLastDay()==day

    fun dueOn(day:Long,isHard:Boolean=false):Boolean {
        val ld=effectiveLastDay() ?: return false
        if(ld>=day) return false
        val dd=effectiveDueDay(isHard) ?: return false
        return day>=dd
    }

    fun due(now:Long,isHard:Boolean=false):Boolean = dueOn(planDay(now),isHard)

    fun result(o:WordOutcome,rules:PlanRules,now:Long,miss:Int):PlanStat {
        val today=planDay(now)
        val prevDay=effectiveLastDay()
        val sameDay=prevDay!=null && prevDay==today
        val fail=o.wrong>0
        val wins=if(fail) 0 else streak+1
        val start=if(fail) 0L else if(streak==0) now else firstWin
        val history=(recent+if(fail)"x" else "o").takeLast(5)
        val wasHard=pin || (overrideHard ?: (rules.automatic && trouble))
        val wasShort=isShortCycle(wasHard)
        val wasLongInterval=mastered || effectiveDayStreak()>=2
        val learned=wins>=3 && planDay(now)!=planDay(start)
        val flagged=fail && (wrong+o.wrong>=rules.threshold || history.endsWith("x".repeat(rules.consecutive)) ||
            history.count { it=='x' }>=rules.recentLimit || missed+miss>=rules.misses || wasLongInterval)

        if(fail) {
            val nextTrouble=flagged || trouble
            return copy(
                right=right+o.correct,wrong=wrong+o.wrong,streak=0,recent=history,last=now,firstWin=0L,
                missed=missed+miss,mastered=false,trouble=nextTrouble,
                overrideHard=if(flagged) null else overrideHard,
                lastDay=today,dueDay=today+1L,dayStreak=0,shortCycle=true,hardStreak=0
            )
        }

        if(sameDay) {
            // Same calendar day repeat: keep today's scheduled next review day without skipping intervals.
            // Saves from v1.0.35 and earlier have no dueDay; keep the due day derived from the old record
            // instead of shortening it to tomorrow.
            val legacyDue=if(dueDay==null) effectiveDueDay(wasHard) else null
            val curDue=(dueDay ?: legacyDue ?: (today+1L)).coerceAtLeast(today+1L)
            val nextTrouble=trouble && !(learned && !wasShort)
            return copy(
                right=right+o.correct,wrong=wrong+o.wrong,streak=wins,recent=history,last=now,firstWin=start,
                missed=missed+miss,mastered=learned && !nextTrouble,trouble=nextTrouble,
                overrideHard=if(learned && !nextTrouble) null else overrideHard,
                lastDay=today,dueDay=curDue,
                dayStreak=effectiveDayStreak(),shortCycle=wasShort,hardStreak=hardStreak
            )
        }

        if(wasShort) {
            val nextHardStreak=hardStreak+1
            val manualHard=pin || overrideHard==true
            if(!manualHard && nextHardStreak>=4) {
                // Graduated from hard short schedule (1 -> 1 -> 2 -> 4) back to normal schedule (7 -> 14 -> 30).
                val nextDayStreak=3
                return copy(
                    right=right+o.correct,wrong=wrong+o.wrong,streak=wins,recent=history,last=now,firstWin=start,
                    missed=missed+miss,mastered=learned,trouble=false,
                    overrideHard=if(learned) null else overrideHard,
                    lastDay=today,dueDay=today+7L,dayStreak=nextDayStreak,shortCycle=false,hardStreak=0
                )
            }
            val nextInterval=when {
                nextHardStreak<=1 -> 1L
                nextHardStreak==2 -> 2L
                else -> 4L
            }
            val nextTrouble=trouble
            return copy(
                right=right+o.correct,wrong=wrong+o.wrong,streak=wins,recent=history,last=now,firstWin=start,
                missed=missed+miss,mastered=learned && !nextTrouble,trouble=nextTrouble,
                overrideHard=if(learned && !nextTrouble) null else overrideHard,
                lastDay=today,dueDay=today+nextInterval,
                dayStreak=effectiveDayStreak()+1,shortCycle=true,hardStreak=nextHardStreak
            )
        }

        val nextDayStreak=if(prevDay==null) 1 else effectiveDayStreak()+1
        val nextInterval=when {
            nextDayStreak<=1 -> 1L
            nextDayStreak==2 -> 3L
            nextDayStreak==3 -> 7L
            nextDayStreak==4 -> 14L
            else -> 30L
        }
        val nextTrouble=!learned && trouble
        return copy(
            right=right+o.correct,wrong=wrong+o.wrong,streak=wins,recent=history,last=now,firstWin=start,
            missed=missed+miss,mastered=learned,trouble=nextTrouble,
            overrideHard=if(learned) null else overrideHard,
            lastDay=today,dueDay=today+nextInterval,
            dayStreak=nextDayStreak,shortCycle=false,hardStreak=0
        )
    }
}

fun planDay(ms:Long)=Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

@Serializable data class PlanDay(val attempts:Int=0,val passed:Int=0,val fresh:Int=0,val good:Int=0,val bad:Int=0,
    val activeMs:Long=0, val tracked:Int=0,
    val reviewed:Set<String> = emptySet(), val reinforced:Set<String> = emptySet(),
    val stages:Int=0)

@Serializable data class PendingReview(
    val key:String,
    val recordedDay:Long,
    val recordedMs:Long,
    val prevStat:PlanStat
)

@Serializable data class StudyPlan(
    val id:String,val name:String,val rules:PlanRules=PlanRules(),
    val words:Map<String,PlanWord> = emptyMap(),val levels:List<List<String>> = emptyList(),
    val frozen:Map<Int,List<String>> = emptyMap(),val extras:Map<Int,List<String>> = emptyMap(),
    val stats:Map<String,PlanStat> = emptyMap(),val progress:ListProgress=ListProgress(id),
    val days:Map<Long,PlanDay> = emptyMap(),val lastStage:Int=0,
    val specials:Map<String,List<String>> = emptyMap(),
    val firstPassOrder:List<Int> = emptyList(),
    val lastStageDay:Long?=null,
    val stageQueue:List<String> = emptyList(),
    val unverifiedReviews:List<PendingReview> = emptyList()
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

    fun due(now:Long):List<String> {
        val today=planDay(now)
        return stats.keys
            .filter { it in words && stat(it).dueOn(today,hard(it)) }
            .sortedWith(
                compareByDescending<String> { hard(it) }
                    .thenBy { stat(it).effectiveDueDay(hard(it)) ?: Long.MAX_VALUE }
                    .thenBy { stat(it).last }
            )
    }

    fun hardKeys()=stats.keys.filter { it in words && hard(it) }
        .sortedWith(compareByDescending<String> { stat(it).pin }.thenByDescending { stat(it).wrong })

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

    /**
     * Level words for this play session:
     * - Base words are always the level's fixed new words (levels[i]) + extras[i], never old frozen reviews.
     * - Dynamically injects up to rules.difficult due hard words and rules.reviews due normal words
     *   that have not already appeared today (including on replays).
     */
    fun keys(i:Int,now:Long):List<String> {
        if(i !in levels.indices) return emptyList()
        val today=planDay(now)
        val base=linkedSetOf<String>()
        base.addAll(levels[i])
        base.addAll(extras[i].orEmpty())

        val stageSet=activeStagePool(today).toSet()

        val dueHard=words.keys
            .filter { k->
                k !in base &&
                hard(k) &&
                !stat(k).seenOn(today) &&
                (stat(k).dueOn(today,isHard=true) || k in stageSet || (stat(k).pin && stat(k).last==0L))
            }
            .sortedWith(
                compareBy<String> { stat(it).effectiveDueDay(true) ?: today }
                    .thenByDescending { stat(it).pin }
                    .thenByDescending { stat(it).wrong }
                    .thenBy { stat(it).last }
            )
            .take(rules.difficult)

        val picked=linkedSetOf<String>()
        picked.addAll(base)
        picked.addAll(dueHard)

        val dueNormal=stats.keys
            .filter { k->
                k in words &&
                k !in picked &&
                !hard(k) &&
                !stat(k).seenOn(today) &&
                (stat(k).dueOn(today,isHard=false) || k in stageSet)
            }
            .sortedWith(
                compareBy<String> { stat(it).effectiveDueDay(false) ?: today }
                    .thenByDescending { it in stageSet }
                    .thenBy { stat(it).last }
                    .thenByDescending { stat(it).wrong }
            )
            .take(rules.reviews)

        picked.addAll(dueNormal)
        return picked.toList()
    }

    fun window(start:Int,count:Int,now:Long):List<GameWord> {
        if(start !in levels.indices || count<1) return emptyList()
        return (start until start+minOf(levels.size-start,count)).flatMap { keys(it,now) }.distinct().mapNotNull { words[it]?.w }
    }

    /** Record level as started without permanently baking dynamic review words into the level. */
    fun start(i:Int,now:Long):StudyPlan =
        if(i !in levels.indices) this else copy(frozen=frozen+(i to levels[i]))

    fun record(i:Int,r:GameResult,now:Long,trusted:Boolean=true):StudyPlan {
        val updated=stats.toMutableMap()
        val pending=unverifiedReviews.toMutableList()
        val day=planDay(now)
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
            val nextStat=prev.result(o,rules,now,(o.wrong-(r.mistakes[o.key]?.count ?: 0)).coerceAtLeast(0))
            updated[k]=nextStat
            // Every settlement made on an unverified clock is kept so a forward-tampered day
            // (including misses and first-time words) can be rolled back on the next network sync.
            if(!trusted && pending.none { it.key==k && it.recordedDay==day }) {
                pending.add(PendingReview(key=k,recordedDay=day,recordedMs=now,prevStat=prev))
            }
        }
        val d=days[day] ?: PlanDay()
        val pass=if(i in levels.indices && r.cleared && r.stars>0 && (progress.stars[i] ?: 0)==0) 1 else 0
        val stagePeriod=rules.effectiveStageDays()
        val anchor=stageAnchorDay() ?: day
        val weeklyTriggered=stagePeriod>0 && day-anchor>=stagePeriod.toLong()
        val mergedStage=if(weeklyTriggered) {
            (stageQueue+weeklyStageCandidates(day)).distinct().filter { it in words && it !in touched }
        } else {
            stageQueue.filter { it in words && it !in touched }
        }
        val nextStageDay=if(weeklyTriggered) day else anchor
        val stageCleared=i == -2 && r.cleared && r.stars>0
        val summary=d.copy(attempts=d.attempts+1,passed=d.passed+pass,fresh=d.fresh+added,
            good=d.good+r.correct,bad=d.bad+r.missed+r.wrongSubmits,
            tracked=d.tracked+1,activeMs=d.activeMs+r.durationMs.coerceAtLeast(0L),
            reviewed=d.reviewed+reviews,reinforced=d.reinforced+hardWords,
            stages=d.stages+if(stageCleared) 1 else 0)
        return copy(
            stats=updated,
            progress=if(i in levels.indices) progress.record(i,r) else progress,
            firstPassOrder=if(pass==1) clearedOrder()+i else firstPassOrder,
            lastStageDay=nextStageDay,
            stageQueue=mergedStage,
            unverifiedReviews=pending,
            days=days+(day to summary)
        )
    }

    /**
     * Reconcile unverified offline reviews once real network time is known.
     * Any review recorded on a future day (> realDay) does not count toward advancing intervals.
     */
    fun reconcileWithNetworkTime(realNowMs:Long):StudyPlan {
        if(unverifiedReviews.isEmpty() && (lastStageDay==null || lastStageDay<=planDay(realNowMs))) return this
        val realDay=planDay(realNowMs)
        val updated=stats.toMutableMap()
        var changed=false
        // Revert earliest forward-tampered pending review per key.
        val futureByKey=unverifiedReviews
            .filter { it.recordedDay>realDay }
            .groupBy { it.key }
            .mapValues { (_, list) -> list.minBy { it.recordedMs } }
        for((k, entry) in futureByKey) {
            val cur=updated[k] ?: continue
            val prev=entry.prevStat
            // Preserve cumulative accuracy counts and manual flags, revert spacing progression.
            updated[k]=cur.copy(
                streak=prev.streak,
                last=prev.last,
                firstWin=prev.firstWin,
                mastered=prev.mastered,
                trouble=prev.trouble,
                missed=prev.missed,
                overrideHard=prev.overrideHard,
                lastDay=prev.lastDay,
                dueDay=prev.dueDay,
                dayStreak=prev.dayStreak,
                shortCycle=prev.shortCycle,
                hardStreak=prev.hardStreak
            )
            changed=true
        }
        val fixedStageDay=lastStageDay?.let { if(it>realDay) realDay else it }
        if(fixedStageDay!=lastStageDay) changed=true
        if(!changed && unverifiedReviews.isEmpty()) return this
        return copy(stats=updated,lastStageDay=fixedStageDay,unverifiedReviews=emptyList())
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
