package app.yejian.english.ui.game

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.domain.game.*
import app.yejian.english.game.GameScreen
import app.yejian.english.game.PlayRequest
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable internal fun PlanChoices(values:List<String>,current:String,pick:(String)->Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        values.forEach { v-> YChip(v,v==current){pick(v)} }
    }
}

@Composable internal fun PlanInput(text:String,label:String,change:(String)->Unit) {
    OutlinedTextField(text,change,Modifier.fillMaxWidth(),singleLine=true,label={Text(label)},colors=yFieldColors())
}

@Composable internal fun NumberControl(label:String,n:Int,range:IntRange,set:(Int)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f))
        TextButton({set(n-1)},enabled=n>range.first){Text("−")}
        Text(n.toString())
        TextButton({set(n+1)},enabled=n<range.last){Text("＋")}
    }
}

@Composable internal fun PictureWindow(state:AppState,id:String,total:Int,current:Int,defaultCount:Int=3,
    hide:Boolean=false,words:(Int,Int)->List<GameWord>) {
    if(total<=0) return
    var opened by remember(id){mutableStateOf(false)}
    val first=current.coerceIn(0,total-1)+1
    var from by remember(id,first){mutableStateOf(first.toString())}
    var to by remember(id,first){mutableStateOf(minOf(total,first+defaultCount-1).toString())}
    SecondaryButton(if(opened)"收起分关配图" else "分关配图 · 从第 $first 关开始",Modifier.fillMaxWidth()){opened=!opened}
    if(!opened) return
    val start=from.toIntOrNull() ?: 0
    val end=to.toIntOrNull() ?: 0
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        listOf(1,3,5,10).forEach { n->
            TextButton({to=minOf(total,start.coerceIn(1,total)+n-1).toString()}){Text("$n 关")}
        }
        TextButton({from=first.toString();to=minOf(total,first+defaultCount-1).toString()}) { Text("回到当前关") }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Box(Modifier.weight(1f)){PlanInput(from,"起始关"){from=it.filter(Char::isDigit).take(6)}}
        Box(Modifier.weight(1f)){PlanInput(to,"结束关"){to=it.filter(Char::isDigit).take(6)}}
    }
    if(start !in 1..total || end !in start..total) { Caption("请选择 1～$total 之间的有效范围");return }
    val batch=remember(id,start,end,total,state.game.plans.collectAsState().value[id]){words(start-1,end-start+1).distinctBy { it.key }}
    Caption("第 $start～$end 关 · 去重后 ${batch.size} 个词。仅在确认后发起请求。")
    ImagePrepPanel(state,batch,hide,confirmCost=true)
}

@Composable internal fun PlanPin(s:AppState,p:StudyPlan,k:String) {
    val a=p.stat(k)
    TextButton({s.game.savePlan(p.copy(stats=p.stats+(k to a.copy(pin=!a.pin,overrideHard=if(a.pin) false else null))))}){
        Text(if(a.pin)"取消置顶并移出" else if(p.hard(k))"置顶难词" else "加入难词本")
    }
}
@Composable internal fun AddHardWord(s:AppState,w:GameWord) {
    val plans by s.game.plans.collectAsState()
    if(plans.isEmpty() || w.answer.isBlank()) return
    var open by remember(w.key){mutableStateOf(false)}
    Box {
        TextButton({open=true}){Text("加入计划难词本")}
        DropdownMenu(open,{open=false}){
            plans.values.forEach { p->
                DropdownMenuItem({Text(p.name+if(p.hard(w.answer))" · 已加入" else "")},{
                    val next=p.append(listOf(PlanWord(w,0,"手动",grade(s,w,""))))
                    s.game.savePlan(next.copy(stats=next.stats+(w.answer to next.stat(w.answer).copy(pin=true))))
                    open=false
                })
            }
        }
    }
}

@Composable internal fun PlanScreen(s:AppState,id:String?) {
    CompositionLocalProvider(LocalContentColor provides app.yejian.english.ui.theme.LocalYejian.current.text) {
        PlanContent(s,id)
    }
}
@Composable private fun PlanContent(s:AppState,id:String?) {
    val plans by s.game.plans.collectAsState()
    val p=plans[id]
    var page by remember(id){mutableStateOf("概览")}
    var index by remember(id){mutableIntStateOf(0)}
    val home={s.game.go(GameScreen.Plans())}
    if(p==null) {
        var name by remember{mutableStateOf("")}
        GameSubPage("长期闯关",{s.game.go(GameScreen.Hub)}) {
            Caption("每份计划单独记录新词、复习、错词和通关成绩，共用配图。")
            PlanInput(name,"新计划名称"){name=it.take(30)}
            PrimaryButton("创建计划",Modifier.fillMaxWidth(),enabled=name.isNotBlank() && s.game.loaded.collectAsState().value){
                val n=StudyPlan(UUID.randomUUID().toString(),name.trim())
                s.game.savePlan(n);s.game.go(GameScreen.Plans(n.id))
            }
            LazyColumn(Modifier.weight(1f)) {
                items(plans.values.toList(),key={it.id}) { a->
                    YCard(Modifier.fillMaxWidth().padding(vertical=6.dp)) {
                        Text(a.name,style=MaterialTheme.typography.titleLarge)
                        Caption("通过 ${a.progress.stars.values.count { it>0 }}/${a.levels.size} 关 · 新词 ${a.fresh()} · 难词 ${a.hardKeys().size}")
                        TextButton({s.game.go(GameScreen.Plans(a.id))}){Text("进入计划 ›")}
                    }
                }
            }
        }
        return
    }
    val clockTick by s.game.clockVersion.collectAsState()
    LaunchedEffect(Unit) { s.game.syncTrustedTime() }
    val now by produceState(s.game.now(),page,p,clockTick) {
        while(true){
            value=s.game.now()
            val rem=60000L-(value%60000L).let { if(it<0) it+60000L else it }
            kotlinx.coroutines.delay(rem.coerceIn(1000L,60000L))
        }
    }
    val today=planDay(now)
    val current=p.current()
    val rules=p.rules
    val paused=s.game.planSessions.collectAsState().value[p.id]
    fun save(x:StudyPlan){s.game.savePlan(x)}
    fun launch(i:Int,keys:List<String>,title:String){
        if(paused!=null){page="概览";return}
        val items=keys.distinct().mapNotNull { k->p.words[k]?.w?.copy(isNew=p.stat(k).last==0L) }
        if(items.isEmpty()) return
        if(i>=0) save(p.start(i,now))
        val original=s.game.prefs.value.copy(difficulty=rules.speed).levelRules(i.coerceAtLeast(0),items.size)
        val settings=if(i>=0 && rules.order in listOf("原始序号","自定义")) original.copy(order=WordOrder.LIST) else original
        page="概览"
        s.game.playing.value=PlayRequest(items,settings,SessionMeta("plan",p.name+" · "+title,id,i,now))
    }
    fun enter(i:Int){
        if(i !in p.levels.indices || (!rules.skip && !p.progress.unlocked(i))) return
        index=i
        if(rules.entry==EntryMode.ALWAYS || (rules.entry==EntryMode.FIRST && i !in p.frozen)) page="关前预习"
        else launch(i,p.keys(i,now),"第 ${i+1} 关")
    }
    val route=remember(id){PlanRouteState()}
    val overlay=remember(id,page){ImportOverlay()}
    if (page == "关卡地图") {
        val c = LocalYejian.current
        val d = p.days[today] ?: PlanDay()
        androidx.activity.compose.BackHandler { page = "概览"; route.inPreview = false }
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { page = "概览" }.padding(vertical = 6.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("长期闯关", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = c.text)
                    Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp), tint = c.text2)
                }
                Spacer(Modifier.weight(1f))
                Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { s.game.go(GameScreen.Hub) }.padding(vertical = 6.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(androidx.compose.ui.res.painterResource(app.yejian.english.R.drawable.paper_game), null, Modifier.size(18.dp), tint = c.text)
                    Spacer(Modifier.width(5.dp))
                    Text("更多玩法", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = c.text)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { page = "概览" }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(p.name, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Medium), color = c.text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Icon(Icons.Default.KeyboardArrowDown, null, Modifier.padding(start = 4.dp).size(22.dp), tint = c.text)
                }
                IconButton({ route.showTools = !route.showTools }) {
                    Icon(androidx.compose.ui.res.painterResource(app.yejian.english.R.drawable.paper_sliders), "筛选与列表", Modifier.size(20.dp), tint = if (route.showTools) c.primary else c.text2)
                }
            }
            Text("今日新关 ${d.passed} / ${rules.daily}  ·  每关 ${rules.size} 词",
                style = MaterialTheme.typography.bodyMedium, color = c.text2, modifier = Modifier.padding(bottom = 12.dp))
            PlanMap(
                p, route,
                now = now,
                enter = { enter(it); route.inPreview = page == "关前预习" },
                details = { route.inPreview = true; index = it; page = "关前预习" },
                review = { launch(-2, p.stageWords(now), "阶段复习") },
                openHardWords = { page = "难词本" },
                openDashboard = { page = "学习数据中心" }
            )
        }
        return
    }
    GameSubPage(if(page=="概览") p.name else page,{if(page=="概览")home() else if(!overlay.close()) {
        page=if(page=="关前预习" && route.inPreview) "关卡地图" else "概览"
        route.inPreview=false
    }}) {
        when(page) {
            "学习数据中心"->PlanDashboard(p,now)
            "导入单词"->PlanImport(s,p,overlay){save(it);page="概览"}
            "计划设置"->PlanSettings(p,{save(it);page="概览"},{s.game.dropPlan(p.id);home()})
            "难词本","全部单词","关前预习"->PlanWords(s,p,page,index,{launch(index,p.keys(index,now),"第 ${index+1} 关")},{keys->launch(-1,keys,"专项练习")})
            "关卡地图"->PlanMap(p,route,
                now=now,
                enter={enter(it);route.inPreview=page=="关前预习"},
                details={route.inPreview=true;index=it;page="关前预习"},
                review={launch(-2,p.stageWords(now),"阶段复习")})
            else->Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                val d=p.days[today] ?: PlanDay()
                val passed=p.clearedOrder().size
                YCard(Modifier.fillMaxWidth(),emphasized=true) {
                    Text("已通过 $passed / ${p.levels.size} 关",style=MaterialTheme.typography.headlineSmall)
                    LinearProgressIndicator(progress={passed.toFloat()/p.levels.size.coerceAtLeast(1)},modifier=Modifier.fillMaxWidth().padding(vertical=10.dp))
                    Caption("今日新关 ${d.passed}/${rules.daily} · 新词 ${d.fresh}/${rules.newGoal}")
                    Caption("共 ${p.words.size} 词 · 未学 ${p.fresh()} · 掌握 ${p.stats.values.count { it.mastered }}")
                    Caption(d.goalText(rules.daily)+" · ${p.progress.totalStars} 星")
                    TextButton({page="学习数据中心"}){Text("学习数据中心 ›")}
                }
                if(paused!=null) {
                    Caption("有一局已暂停，请继续或放弃后再开新局。")
                    PrimaryButton("继续 · "+paused.meta.title,Modifier.fillMaxWidth()){
                        s.game.playing.value=PlayRequest(paused.words,paused.settings,paused.meta,resume=paused)
                    }
                    TextButton({s.game.clearPlanSession(p.id)}){Text("放弃暂停的对局")}
                } else {
                    if(p.levels.isEmpty()) PrimaryButton("先导入单词开始闯关",Modifier.fillMaxWidth()){page="导入单词"}
                    else if(current<p.levels.size) PrimaryButton("继续第 ${current+1} 关",Modifier.fillMaxWidth()){enter(current)}
                    else if(current>0) Caption("已完成全部关卡。可以追加单词，或继续复习。")
                }
                PracticeGrid(p,now,paused!=null,{page=it}){i,keys,title->launch(i,keys,title)}
                listOf("导入单词" to "计划设置","关卡地图" to "难词本").forEach { pair->
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        listOf(pair.first,pair.second).forEach { v->SecondaryButton(v,Modifier.weight(1f)){page=v} }
                    }
                }
                if(p.words.isEmpty()) Caption("建议先调整每关词数和排列方式，再按序号导入。导入不会请求生图。")
                PictureWindow(s,p.id,p.levels.size,current,rules.pictures,rules.entry==EntryMode.DIRECT){a,b->p.window(a,b,now)}
                if(p.specials.isNotEmpty()) Text("我的专项关",style=MaterialTheme.typography.titleMedium)
                p.specials.forEach { (name,keys)->
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        TextButton({launch(-1,keys,name)},Modifier.weight(1f)){Text("$name · ${keys.size} 词")}
                        TextButton({save(p.copy(specials=p.specials-name))}){Text("移除专项关")}
                    }
                }
            }
        }
    }
}

internal val orders=listOf("由易到难","由难到易","原始序号","个人难度","随机","混合","自定义")
@Composable private fun PlanSettings(p:StudyPlan,save:(StudyPlan)->Unit,remove:()->Unit){
    var r by remember { mutableStateOf(p.rules) }
    var name by remember { mutableStateOf(p.name) }
    var deleting by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        PlanInput(name,"计划名称"){name=it.take(30)}
        Caption("单词难度与游戏速度分开设置。调整分关只影响未开始的后续关卡，保留已编排的附加练习。")
        PlanChoices(orders,r.order){r=r.copy(order=it)}
        NumberControl("每关新词",r.size,3..50){r=r.copy(size=it)}
        NumberControl("每日新关目标",r.daily,1..50){r=r.copy(daily=it)}
        NumberControl("每日新词目标",r.newGoal,1..500){r=r.copy(newGoal=it)}
        NumberControl("每关附加复习",r.reviews,0..30){r=r.copy(reviews=it)}
        NumberControl("每关附加难词",r.difficult,0..30){r=r.copy(difficult=it)}
        NumberControl("阶段复习周期（天，0 关闭）",r.effectiveStageDays(),0..30){r=r.copy(stageDays=it,every=it)}
        NumberControl("默认预生成关数",r.pictures,1..30){r=r.copy(pictures=it)}
        Caption("游戏速度与入关方式")
        PlanChoices(Difficulty.entries.map{it.title},r.speed.title){v->r=r.copy(speed=Difficulty.entries.first { it.title==v })}
        if(r.speed==Difficulty.CUSTOM) Caption("沿用游戏关卡设置里的自定义速度和规则")
        PlanChoices(EntryMode.entries.map{it.title},r.entry.title){v->r=r.copy(entry=EntryMode.entries.first { it.title==v })}
        Row(verticalAlignment=Alignment.CenterVertically){Checkbox(r.skip,{r=r.copy(skip=it)});Text("允许跳关")}
        Row(verticalAlignment=Alignment.CenterVertically){Checkbox(r.automatic,{r=r.copy(automatic=it)});Text("自动收集难词")}
        if(r.automatic){
            Caption("满足任一条件或隔了较久又拼错即收录为难词。难词按 1、2、4 天短周期巩固，连续在不同日期拼对后回到普通间隔，置顶词除外。")
            NumberControl("累计错误",r.threshold,1..30){r=r.copy(threshold=it)}
            NumberControl("连续出错局数",r.consecutive,1..5){r=r.copy(consecutive=it)}
            NumberControl("近 5 局出错",r.recentLimit,1..5){r=r.copy(recentLimit=it)}
            NumberControl("累计漏答",r.misses,1..20){r=r.copy(misses=it)}
        }
        PrimaryButton("保存计划",Modifier.fillMaxWidth(),enabled=name.isNotBlank()){save(p.configure(r).copy(name=name.trim()))}
        TextButton({deleting=true}){Text("删除计划")}
    }
    if(deleting) AlertDialog(onDismissRequest={deleting=false},title={Text("删除「${p.name}」？")},
        text={Text("将删除本计划的关卡、难词、存档和学习进度。其他词单、全局对局历史和配图保留。")},
        confirmButton={ TextButton(remove){Text("确认删除")} },dismissButton={TextButton({deleting=false}){Text("取消")}})
}

private val spellingClusters=Regex("(.)\\1|ough|eigh|tion|sc[ie]")
internal data class GradeReason(val length:Int,val base:Int,val cluster:Boolean,val common:Boolean,val advanced:Boolean) {
    val level=(base+cluster.compareTo(false)+advanced.compareTo(false)-common.compareTo(false)).coerceIn(1,5)
    fun explain()=buildString {
        append("有效长度 ${this@GradeReason.length}，基础 Lv.$base")
        if(cluster) append("；双写或易混拼写 +1")
        if(common) append("；常用词 −1")
        if(advanced) append("；进阶词库 +1")
    }
}
internal fun gradeReason(state:AppState,w:GameWord,source:String):GradeReason {
    val n=GameText.letterCount(w.answer)
    val base=when { n<=3->1; n<=5->2; n<=8->3; n<=11->4; else->5 }
    val dict=state.dict.full
    val stars=dict?.collins(w.answer) ?: 0
    val core=dict?.oxford(w.answer)==true
    return GradeReason(n,base,spellingClusters.containsMatchIn(w.answer),stars>=3 || core,
        source in setOf("GRE","TEM-8","托福","SAT") && !core && stars<2)
}
internal fun grade(state:AppState,w:GameWord,source:String)=gradeReason(state,w,source).level

@Composable private fun ColumnScope.PlanWords(s:AppState,p:StudyPlan,page:String,i:Int,start:()->Unit,train:(List<String>)->Unit){
    val preview=page=="关前预习"
    val hard=page=="难词本"
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("默认") }
    var pick by remember { mutableStateOf(setOf<String>()) }
    var target by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var edit by remember { mutableStateOf<String?>(null) }
    val now=System.currentTimeMillis()
    val visible=remember(p,query,sort) {
        val all=when { preview->p.keys(i,now);hard->p.hardKeys();else->p.levels.flatten() }
        val hit=all.filter { k->k.contains(query,true) || p.words[k]?.w?.zh?.contains(query)==true }
        when(sort) {
            "错得多"->hit.sortedByDescending { p.stat(it).wrong }
            "错误率"->hit.sortedByDescending { k->p.stat(k).let {it.wrong.toDouble()/(it.wrong+it.right).coerceAtLeast(1)} }
            "难度"->hit.sortedByDescending(p::personal)
            "近期易错"->hit.sortedByDescending { p.stat(it).recent.count { c->c=='x' } }
            "到期"->hit.filter { p.stat(it).due(now,p.hard(it)) }
            "未掌握"->hit.filterNot { p.stat(it).mastered }
            else->hit
        }
    }
    val selected=visible.filter { it in pick }
    fun save(x:StudyPlan){s.game.savePlan(x)}
    PlanInput(query,if(preview)"第 ${i+1} 关 · 搜索" else "搜索单词或释义"){query=it}
    PlanChoices(listOf("默认","错得多","错误率","难度","近期易错","到期","未掌握"),sort){sort=it}
    Row(Modifier.horizontalScroll(rememberScrollState())){
        TextButton({pick=if(selected.size==visible.size) emptySet() else visible.toSet()}){Text(if(selected.size==visible.size && selected.isNotEmpty()) "清空选择" else "全选 · ${selected.size}/${visible.size}")}
        TextButton({train(selected.ifEmpty { visible }.take(50))},enabled=visible.isNotEmpty()){Text("练习 ${minOf(50,selected.ifEmpty {visible}.size)} 词")}
        if(selected.isNotEmpty()) {
            TextButton({save(p.copy(stats=p.stats+selected.associateWith { p.stat(it).copy(pin=true) }));pick=emptySet()}){Text("加入难词")}
            TextButton({note="已加入 ${s.addGameWordsToCards(selected.mapNotNull {p.words[it]?.w})} 张闪卡"}){Text("制卡")}
            TextButton({edit=""}){Text("编排到关卡")}
        }
    }
    if(note.isNotEmpty()) Caption(note)
    LazyColumn(Modifier.weight(1f)){
        items(visible,key={it}) { k->
            val x=p.words.getValue(k)
            val a=p.stat(k)
            Column(Modifier.fillMaxWidth().padding(vertical=5.dp)) {
                Row(Modifier.clickable { pick=if(k in pick) pick-k else pick+k },verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(k in pick,null)
                    Text("  "+x.w.word+"  "+x.w.zh,Modifier.weight(1f))
                }
                if(x.origins.isNotEmpty()) OriginDetails(x)
                Caption("${x.source} #${x.number} · 基础 ${x.grade} / 我的 ${p.personal(k)} · 错 ${a.wrong} · "+when{
                    a.mastered->"已掌握"
                    a.last==0L->"新词"
                    else->"正确率 ${100*a.right/(a.right+a.wrong).coerceAtLeast(1)}%"
                })
                Row {
                    PlanPin(s,p,k)
                    TextButton({edit=k}){Text("调整")}
                    TextButton({train(listOf(k))}){Text("单练")}
                }
            }
        }
    }
    if(preview) PrimaryButton("开始第 ${i+1} 关",Modifier.fillMaxWidth()){start()}
    edit?.let { k->
        AlertDialog(onDismissRequest={edit=null},title={Text(k.ifEmpty { "编排 ${selected.size} 个词" })},
            text={Column(Modifier.verticalScroll(rememberScrollState())) {
                if(k=="") {
                    PlanInput(target,"追加到第几关"){target=it.filter(Char::isDigit).take(6)}
                    val idx=(target.toIntOrNull() ?: 0)-1
                    TextButton({
                        save(p.copy(extras=p.extras+(idx to (p.extras[idx].orEmpty()+selected).distinct())))
                        note="已加入第 ${idx+1} 关附加练习";edit=null
                    },enabled=idx in p.levels.indices){Text("追加练习，保留星级")}
                    PlanInput(name,"专项关名称（同名继续追加）"){name=it.take(24)}
                    TextButton({
                        save(p.copy(specials=p.specials+(name to (p.specials[name].orEmpty()+selected).distinct())))
                        note="已保存专项关";edit=null
                    },enabled=name.isNotBlank()){Text("保存为长期专项关")}
                } else {
                    val a=p.stat(k)
                    fun update(x:PlanStat){save(p.copy(stats=p.stats+(k to x)));edit=null}
                    Caption("手动指定个人难度，0 为自动")
                    PlanChoices((0..5).map { it.toString() },a.grade.toString()){update(a.copy(grade=it.toInt()))}
                    TextButton({update(a.copy(pin=false,overrideHard=false))}){Text("移出难词本")}
                    TextButton({update(a.copy(mastered=true,last=now,streak=3,firstWin=now,pin=false,overrideHard=false))}){Text("标记已掌握")}
                    val index=p.levels.indexOfFirst { k in it }
                    val unlocked=index !in p.frozen && index !in p.progress.stars
                    fun shift(by:Int) {
                        val keys=p.levels.flatten().toMutableList()
                        val pos=keys.indexOf(k)
                        val dest=pos+by
                        if(dest !in keys.indices) return
                        val other=p.levels.indexOfFirst { keys[dest] in it }
                        if(!unlocked || other in p.frozen || other in p.progress.stars) {note="已开始的关卡不能移动";edit=null;return}
                        java.util.Collections.swap(keys,pos,dest)
                        var offset=0
                        save(p.copy(levels=p.levels.map { l-> keys.subList(offset,offset+l.size).toList().also {offset+=l.size} }))
                        edit=null
                    }
                    if(unlocked) Row {TextButton({shift(-1)}){Text("上移")};TextButton({shift(1)}){Text("下移")}}
                }
            }},confirmButton={TextButton({edit=null}){Text("关闭")}})
    }
}
