package app.yejian.english.domain.game

import java.time.LocalDate
import kotlin.math.ceil

// Older plans only kept stars. Use level order once when upgrading those plans.
fun StudyPlan.clearedOrder():List<Int> = firstPassOrder.ifEmpty {
    progress.stars.filterValues { it>0 }.keys.sorted()
}
fun StudyPlan.stageCount():Int = if(rules.every<=0) 0 else
    (clearedOrder().size/rules.every-lastStage/rules.every).coerceAtLeast(0)
fun StudyPlan.nextStageEnd():Int? = if(stageCount()==0) null else (lastStage/rules.every+1)*rules.every
fun StudyPlan.stageWords(now:Long):List<String> {
    val end=nextStageEnd() ?: return emptyList()
    val group=clearedOrder().subList(end-rules.every,end).flatMap { levels[it] }.distinct()
    // Keep each milestone tied to its own lessons, even when several are waiting.
    return group.sortedWith(compareByDescending<String> { stat(it).due(now) }
        .thenByDescending { hard(it) }.thenByDescending { stat(it).wrong }).take(20)
}
fun StudyPlan.errorsToTrain()=stats.filterValues { it.wrong>0 && !it.mastered }
    .keys.sortedByDescending { stat(it).wrong }
fun PlanDay.accuracyText()=if(good+bad==0) "—" else "${100L*good/(good+bad)}%"
fun PlanDay.goalText(goal:Int):String {
    val pct=100L*passed/goal.coerceAtLeast(1)
    return "新关目标 $pct%"+if(passed>goal) " · 超额 ${passed-goal} 关" else ""
}
fun StudyPlan.calendar(now:Long):List<Int> {
    val today=planDay(now)
    val bins=IntArray(7)
    for(a in stats.values) if(a.last>0){
        val date=planDay(a.last+WordDraw.reviewIntervalMs(a.streak))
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
    fun finish(rate:Double):LocalDate? {
        if(rate<=0 || left<=0) return null
        val todayLeft=(rate-done).coerceAtLeast(0.0)
        return LocalDate.ofEpochDay(today+ceil((left-todayLeft).coerceAtLeast(0.0)/rate).toLong())
    }
    return PlanForecast(finish(rules.daily.toDouble()),finish(passes.toDouble()/n),n,passes)
}
