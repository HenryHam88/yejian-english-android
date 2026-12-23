package app.yejian.english.ui.game

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import app.yejian.english.domain.game.*
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
import java.time.LocalDate
import java.util.Locale

private fun duration(ms:Long):String = when {
    ms<60000 -> "${ms/1000} 秒"
    ms<3600000 -> "${ms/60000} 分 ${ms/1000%60} 秒"
    else -> "${ms/3600000} 小时 ${ms/60000%60} 分"
}
private fun ratio(a:Int,b:Int)=if(b==0) "—" else String.format(Locale.ROOT,"%.2f%%",a*100.0/b)
private fun PlanDay.measured(value:String)=when {
    attempts==0 || tracked==attempts -> value
    tracked==0 -> "未记录"
    else -> "$value 起"
}

@Composable internal fun PracticeGrid(p:StudyPlan,now:Long,paused:Boolean,open:(String)->Unit,train:(Int,List<String>,String)->Unit) {
    val due=remember(p,now){p.due(now)}
    val hard=remember(p){p.hardKeys()}
    val errors=remember(p){p.errorsToTrain()}
    val stageWords=remember(p,now){p.stageWords(now)}
    val stageDays=p.rules.effectiveStageDays()
    val waitDays=remember(p,now){p.daysUntilNextStage(now)}
    val stage=when {
        stageDays<=0 -> "已关闭"
        stageWords.isNotEmpty() -> "已并入闯关 · ${stageWords.size} 词"
        waitDays!=null -> "还差 $waitDays 天"
        else -> "每 $stageDays 天自动加入"
    }
    var hint by remember(p,paused,due.size){mutableStateOf("")}
    fun sizeText(total:Int,limit:Int)=if(total>limit) "$total 词 · 本次 $limit" else "$total 词"
    fun runWords(i:Int,keys:List<String>,label:String,empty:String) {
        hint=when {
            paused -> "请先继续或放弃暂停的对局。"
            keys.isEmpty() -> empty
            else -> { train(i,keys,label); "" }
        }
    }
    @Composable fun RowScope.tile(label:String,value:String,click:()->Unit) {
        YCard(Modifier.weight(1f),onClick=click,padding=12.dp) {
            Text(label,style=MaterialTheme.typography.titleSmall)
            Caption(value)
        }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        tile("到期复习",sizeText(due.size,30)){
            runWords(-1,due.take(30),"到期复习","暂时没有到期词。当天学过或拼错的词最早明天再复习，会自动加进闯关。")
        }
        tile("难词强化",sizeText(hard.size,50)){
            runWords(-1,p.practiceBatch(hard),"难词强化","可在全部单词里勾选并加入难词，或在计划设置中开启自动收集。")
        }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        tile("错词重练",sizeText(errors.size,50)){
            runWords(-1,p.practiceBatch(errors),"错词重练","本计划暂无答错且尚未掌握的词。")
        }
        tile("阶段复习",stage){
            runWords(-2,stageWords,"阶段复习",when {
                stageDays<=0 -> "在计划设置中把阶段复习周期调到 1 天以上即可开启。"
                else -> "每 $stageDays 天会把这一周学过且到期或偏难的词自动加入闯关，难词优先。"
            })
        }
    }
    if(hint.isNotEmpty()) Caption(hint)
    SecondaryButton("自由练习 · 全部单词与编排",Modifier.fillMaxWidth()){
        if(p.words.isEmpty()) hint="先导入单词，再自主选词练习。" else open("全部单词")
    }
}

@Composable private fun bar(label:String,n:Int,max:Int,detail:String) {
    Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
        Text(label,style=MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(progress={n.toFloat()/max.coerceAtLeast(1)},modifier=Modifier.weight(1f).padding(horizontal=10.dp))
        Caption(detail)
    }
}
@Composable internal fun PlanDashboard(p:StudyPlan,now:Long) {
    val today=planDay(now)
    val d=p.days[today] ?: PlanDay()
    val mastered=p.stats.values.count { it.mastered }
    val seen=p.words.size-p.fresh()
    val passed=p.clearedOrder().size
    val days=p.days.values
    val forecast=p.forecast(today)
    val calendar=remember(p,now){p.calendar(now)}
    val top=remember(p){p.stats.filterValues { it.wrong>0 }.entries.sortedByDescending { it.value.wrong }.take(10)}
    val active=p.days.filterValues { it.attempts>0 }.keys
    val streak=generateSequence(if(today in active)today else today-1){it-1}.takeWhile {it in active}.count()
    var span by remember { mutableIntStateOf(7) }
    val history=(0 until span).map { p.days[today-it] ?: PlanDay() }
    val scroll=rememberScrollState()
    Column(Modifier.fillMaxSize().verticalScroll(scroll),verticalArrangement=Arrangement.spacedBy(12.dp)){
        YCard(emphasized=true) {
            Text(p.name+" · 今日",style=MaterialTheme.typography.titleMedium)
            Text("新关 ${d.passed}/${p.rules.daily}   新词 ${d.fresh}/${p.rules.newGoal}",style=MaterialTheme.typography.titleLarge)
            Caption(d.goalText(p.rules.daily))
            Caption("复习 ${d.measured("${d.reviewed.size} 词")} · 难词强化 ${d.measured("${d.reinforced.size} 词")}")
            Caption("${d.attempts} 局 · 正确率 ${d.accuracyText()} · ${d.measured(duration(d.activeMs))}")
            Caption("按结算日统计。复习与强化各自按词去重，同一个词可计入两项。")
        }
        YCard {
            Text("首轮进度",style=MaterialTheme.typography.titleMedium)
            bar("已通过",passed,p.levels.size,"$passed / ${p.levels.size} 关")
            bar("已掌握",mastered,p.words.size,ratio(mastered,p.words.size))
            Caption("共 ${p.words.size} 词 · 已学 $seen · 未学 ${p.fresh()}")
            Caption("已掌握 $mastered · 待巩固 ${seen-mastered} · 攻克难词 ${p.stats.values.count { it.mastered && it.wrong>0 }}")
            if(passed<p.levels.size){
                Caption("预计完成 · 每天 ${p.rules.daily} 关 · ${forecast.goal}")
                Caption("按近 ${forecast.sample} 天过 ${forecast.passes} 关 · "+(forecast.pace?.toString() ?: "通过新关后预测"))
            } else Caption(if(passed>0)"已完成首轮" else "导入单词后可预测完成日期")
        }
        YCard {
            Text("未来七天复习",style=MaterialTheme.typography.titleMedium)
            Caption("今天含逾期和稍后到期的词，每词只计下一次。")
            calendar.forEachIndexed { i,n->
                val date=LocalDate.ofEpochDay(today+i)
                bar(when(i){0->"今天";1->"明天";else->"${date.monthValue}/${date.dayOfMonth}"},n,calendar.maxOrNull() ?: 1,"$n 词")
            }
        }
        YCard {
            Text("学习趋势",style=MaterialTheme.typography.titleMedium)
            Caption("累计 ${active.size} 天 · 连续 $streak 天 · ${days.sumOf { it.attempts }} 局")
            if(days.isEmpty() || days.any { it.tracked>0 })
                Caption("有效对局时间 ${duration(days.sumOf {it.activeMs})} · 阶段复习 ${days.sumOf { it.stages }} 轮")
            if(days.any { it.tracked<it.attempts }) Caption("旧版缺少的时长、复习和强化记录未计入。")
            Row { listOf(7,30).forEach { n->YChip("近 $n 天",span==n){span=n} } }
            Caption("新关 ${history.sumOf { it.passed }} · 新词 ${history.sumOf { it.fresh }} · ${history.sumOf { it.attempts }} 局")
            val peak=history.maxOf { it.fresh }.coerceAtLeast(1)
            val colors=LocalYejian.current
            val studyDays=history.indices.filter { history[it].attempts>0 }
            var expanded by remember(span){mutableStateOf(false)}
            Caption("每日新词 · 从左到右为过去 $span 天，含今天")
            Row(Modifier.fillMaxWidth().height(64.dp).padding(vertical=6.dp),
                horizontalArrangement=Arrangement.spacedBy(3.dp),verticalAlignment=Alignment.Bottom){
                history.asReversed().forEach { a->
                    Box(Modifier.weight(1f).height((2f+50f*a.fresh/peak).dp)
                        .background(if(a.fresh==0) colors.track else colors.primary,MaterialTheme.shapes.extraSmall))
                }
            }
            if(studyDays.isEmpty()) Caption("这段时间没有已结算的对局。")
            for(i in if(expanded) studyDays else studyDays.take(7)){
                val date=LocalDate.ofEpochDay(today-i)
                val a=history[i]
                Caption("${date.monthValue}/${date.dayOfMonth}　${a.passed} 关 · ${a.fresh} 新词 · ${a.attempts} 局 · ${a.accuracyText()}")
            }
            if(studyDays.size>7) TextButton({expanded=!expanded}){
                Text(if(expanded)"收起" else "查看全部 ${studyDays.size} 个学习日")
            }
        }
        YCard {
            Text("基础难度掌握率",style=MaterialTheme.typography.titleMedium)
            for(g in 1..5){
                val total=p.words.values.count { it.grade==g }
                val n=p.stats.count { (k,a)->a.mastered && p.words[k]?.grade==g }
                bar("Lv.$g",n,total,"$n/$total · ${ratio(n,total)}")
            }
        }
        YCard {
            Text("易错词排行",style=MaterialTheme.typography.titleMedium)
            if(top.isEmpty()) Caption("本计划还没有错词。")
            top.forEachIndexed { i,(k,a)-> Caption("${i+1}. ${p.words[k]?.w?.word ?: k} · 错 ${a.wrong} 次"+if(a.mastered)" · 已掌握" else "") }
        }
        Spacer(Modifier.height(12.dp))
    }
}
