package app.yejian.english.domain.game

import java.time.LocalDate

// Older plans only kept stars. Use level order once when upgrading those plans.
fun StudyPlan.clearedOrder():List<Int> = firstPassOrder.ifEmpty {
    progress.stars.filterValues { it>0 }.keys.sorted()
}

fun StudyPlan.stageAnchorDay():Long? {
    if(lastStageDay!=null) return lastStageDay
    val fromDays=days.keys.minOrNull()
    val fromStats=stats.values.mapNotNull { it.effectiveLastDay() }.minOrNull()
    return listOfNotNull(fromDays,fromStats).minOrNull()
}

fun StudyPlan.weeklyStageCandidates(today:Long):List<String> {
    val period=rules.effectiveStageDays()
    if(period<=0) return emptyList()
    val anchor=stageAnchorDay() ?: return emptyList()
    if(today-anchor<period.toLong()) return emptyList()
    val windowStart=today-period.toLong()
    val priority=compareByDescending<String> { hard(it) }
        .thenByDescending { stat(it).dueOn(today,hard(it)) }
        .thenByDescending { stat(it).wrong }
        .thenBy { stat(it).effectiveDueDay(hard(it)) ?: Long.MAX_VALUE }
        .thenBy { stat(it).last }
    return stats.keys.filter { k->
        if(k !in words) return@filter false
        val a=stat(k)
        val ld=a.effectiveLastDay() ?: return@filter false
        if(ld<windowStart || ld>=today) return@filter false
        a.dueOn(today,hard(k)) || hard(k) || (a.wrong>0 && !a.mastered) || personal(k)>=4
    }.sortedWith(priority)
}

fun StudyPlan.activeStagePool(today:Long):List<String> {
    if(rules.effectiveStageDays()<=0) return emptyList()
    val priority=compareByDescending<String> { hard(it) }
        .thenByDescending { stat(it).dueOn(today,hard(it)) }
        .thenByDescending { stat(it).wrong }
        .thenBy { stat(it).effectiveDueDay(hard(it)) ?: Long.MAX_VALUE }
        .thenBy { stat(it).last }
    val queued=stageQueue.filter { it in words && !stat(it).seenOn(today) }
    val freshWeekly=weeklyStageCandidates(today)
    return (queued+freshWeekly).distinct().sortedWith(priority)
}

fun StudyPlan.stageWords(now:Long):List<String> = activeStagePool(planDay(now)).take(20)

fun StudyPlan.stageCount(now:Long=System.currentTimeMillis()):Int =
    if(stageWords(now).isNotEmpty()) 1 else 0

fun StudyPlan.daysUntilNextStage(now:Long):Int? {
    val period=rules.effectiveStageDays()
    if(period<=0) return null
    val today=planDay(now)
    if(activeStagePool(today).isNotEmpty()) return 0
    val anchor=stageAnchorDay() ?: return period
    return (period.toLong()-(today-anchor)).coerceAtLeast(1L).toInt()
}

fun StudyPlan.errorsToTrain()=stats.filterValues { it.wrong>0 && !it.mastered }
    .keys.sortedByDescending { stat(it).wrong }

// Practise unseen or least recently attempted candidates before repeating a full batch.
fun StudyPlan.practiceBatch(keys:List<String>,limit:Int=50)=
    if(keys.size<=limit) keys else keys.sortedBy { stat(it).last }.take(limit)

fun PlanDay.accuracyText()=if(good+bad==0) "—" else "${100L*good/(good+bad)}%"
fun PlanDay.goalText(goal:Int):String {
    val pct=100L*passed/goal.coerceAtLeast(1)
    return "新关目标 $pct%"+if(passed>goal) " · 超额 ${passed-goal} 关" else ""
}

fun StudyPlan.calendar(now:Long):List<Int> {
    val today=planDay(now)
    val bins=IntArray(7)
    for((k,a) in stats) if(a.last>0) {
        val date=a.effectiveDueDay(hard(k)) ?: continue
        val offset=(date-today).coerceAtLeast(0)
        if(offset<7) bins[offset.toInt()]++
    }
    return bins.toList()
}

data class PlanForecast(val goal:LocalDate?,val pace:LocalDate?,val sample:Int,val passes:Int)
fun StudyPlan.forecast(today:Long):PlanForecast {
    val left=levels.size-clearedOrder().size
    val first=days.keys.filter { it<=today }.minOrNull() ?: today
    val n=(today-first+1).coerceIn(1L,7L).toInt()
    val passes=(0 until n).sumOf { days[today-it]?.passed ?: 0 }
    val done=days[today]?.passed ?: 0
    // Rational arithmetic avoids an extra day when a fractional rate divides evenly.
    fun finish(count:Int,period:Int):LocalDate? {
        if(count<=0 || left<=0) return null
        val todayLeft=(count-done.toLong()*period).coerceAtLeast(0L)
        val units=(left.toLong()*period-todayLeft).coerceAtLeast(0L)
        return LocalDate.ofEpochDay(today+(units+count-1)/count)
    }
    return PlanForecast(finish(rules.daily,1),finish(passes,n),n,passes)
}
