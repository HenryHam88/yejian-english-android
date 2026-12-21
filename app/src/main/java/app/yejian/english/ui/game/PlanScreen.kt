package app.yejian.english.ui.game

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.domain.game.*
import app.yejian.english.game.GameScreen
import app.yejian.english.game.PlayRequest
import app.yejian.english.ui.*
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable private fun Choices(values:List<String>,current:String,pick:(String)->Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        values.forEach { v-> YChip(v,v==current){pick(v)} }
    }
}

@Composable private fun Input(text:String,label:String,change:(String)->Unit) {
    OutlinedTextField(text,change,Modifier.fillMaxWidth(),singleLine=true,label={Text(label)},colors=yFieldColors())
}

@Composable private fun NumberControl(label:String,n:Int,range:IntRange,set:(Int)->Unit) {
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
        Box(Modifier.weight(1f)){Input(from,"起始关"){from=it.filter(Char::isDigit).take(6)}}
        Box(Modifier.weight(1f)){Input(to,"结束关"){to=it.filter(Char::isDigit).take(6)}}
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
    val plans by s.game.plans.collectAsState()
    val p=plans[id]
    var page by remember(id){mutableStateOf("概览")}
    var index by remember(id){mutableIntStateOf(0)}
    val home={s.game.go(GameScreen.Plans())}
    if(p==null) {
        var name by remember{mutableStateOf("")}
        GameSubPage("长期闯关",{s.game.go(GameScreen.Hub)}) {
            Caption("每份计划单独记录新词、复习、错词和通关成绩，共用配图。")
            Input(name,"新计划名称"){name=it.take(30)}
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
    val now=System.currentTimeMillis()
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
    GameSubPage(if(page=="概览") p.name else page,{if(page=="概览")home() else page="概览"}) {
        when(page) {
            "导入单词"->PlanImport(s,p){save(it);page="概览"}
            "计划设置"->PlanSettings(p,{save(it);page="概览"},{s.game.dropPlan(p.id);home()})
            "难词本","全部单词","关前预习"->PlanWords(s,p,page,index,{launch(index,p.keys(index,now),"第 ${index+1} 关")},{keys->launch(-1,keys,"专项练习")})
            "关卡地图"->PlanMap(p,{enter(it)},{index=it;page="关前预习"})
            else->Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                val d=p.days[today] ?: PlanDay()
                val due=p.due(now)
                val hard=p.hardKeys()
                val passed=p.progress.stars.values.count { it>0 }
                val stage=rules.every>0 && current>0 && current/rules.every>p.lastStage/rules.every
                val stageKeys=(due+hard+p.levels.take(current).takeLast(rules.every.coerceAtLeast(1)).flatten()).distinct().take(20)
                YCard(Modifier.fillMaxWidth(),emphasized=true) {
                    Text("已通过 $passed / ${p.levels.size} 关",style=MaterialTheme.typography.headlineSmall)
                    LinearProgressIndicator(progress={passed.toFloat()/p.levels.size.coerceAtLeast(1)},modifier=Modifier.fillMaxWidth().padding(vertical=10.dp))
                    Caption("今日新关 ${d.passed}/${rules.daily} · 新词 ${d.fresh}/${rules.newGoal}")
                    Caption("共 ${p.words.size} 词 · 未学 ${p.fresh()} · 掌握 ${p.stats.values.count { it.mastered }}")
                    Caption("待复习 ${due.size} · 难词 ${hard.size} · ${p.progress.totalStars} 星")
                }
                if(paused!=null) {
                    Caption("有一局已暂停，请继续或放弃后再开新局。")
                    PrimaryButton("继续 · "+paused.meta.title,Modifier.fillMaxWidth()){
                        s.game.playing.value=PlayRequest(paused.words,paused.settings,paused.meta,resume=paused)
                    }
                    TextButton({s.game.clearPlanSession(p.id)}){Text("放弃暂停的对局")}
                } else {
                    if(stage && stageKeys.isNotEmpty()) PrimaryButton("阶段复习 · ${stageKeys.size} 词",Modifier.fillMaxWidth()){launch(-2,stageKeys,"阶段复习")}
                    if(current<p.levels.size) PrimaryButton("继续第 ${current+1} 关",Modifier.fillMaxWidth()){enter(current)}
                    else if(current>0) Caption("已完成全部关卡。可以追加单词，或继续复习。")
                    if(due.isNotEmpty()) SecondaryButton("复习到期词 · 本次 ${minOf(30,due.size)} 个",Modifier.fillMaxWidth()){launch(-1,due.take(30),"到期复习")}
                }
                listOf("导入单词" to "计划设置","关卡地图" to "难词本").forEach { pair->
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        listOf(pair.first,pair.second).forEach { v->SecondaryButton(v,Modifier.weight(1f)){page=v} }
                    }
                }
                SecondaryButton("全部单词 · 手动编排",Modifier.fillMaxWidth()){page="全部单词"}
                if(p.words.isEmpty()) Caption("建议先调整每关词数和排列方式，再按序号导入。导入不会请求生图。")
                PictureWindow(s,p.id,p.levels.size,current,rules.pictures,rules.entry==EntryMode.DIRECT){a,b->p.window(a,b,now)}
                if(p.specials.isNotEmpty()) Text("我的专项关",style=MaterialTheme.typography.titleMedium)
                p.specials.forEach { (name,keys)->
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        TextButton({launch(-1,keys,name)},Modifier.weight(1f)){Text("$name · ${keys.size} 词")}
                        TextButton({save(p.copy(specials=p.specials-name))}){Text("移除专项关")}
                    }
                }
                Statistics(p,today)
            }
        }
    }
}

@Composable private fun Statistics(p:StudyPlan,today:Long){
    val days=p.days
    val last=if(today in days) today else today-1
    val streak=generateSequence(last){ it-1 }.takeWhile { it in days }.count()
    val remaining=p.levels.size-p.progress.stars.values.count { it>0 }
    Text("学习统计",style=MaterialTheme.typography.titleLarge)
    Caption("学习 ${days.size} 天 · 连续 $streak 天 · 对局 ${days.values.sumOf { it.attempts }} 次")
    Caption("已接触 ${p.words.size-p.fresh()} · 攻克难词 ${p.stats.values.count { it.mastered && it.wrong>0 }}")
    if(remaining>0) Caption("按每日 ${p.rules.daily} 关，预计 ${java.time.LocalDate.ofEpochDay(today+(remaining-1)/p.rules.daily)} 完成首轮")
    val week=days.filterKeys { it in today-6..today }.values
    Caption("近七天 · 新词 ${week.sumOf { it.fresh }} · 新关 ${week.sumOf { it.passed }}")
    days.toSortedMap(reverseOrder()).entries.take(7).forEach { (k,d)->
        Caption("${java.time.LocalDate.ofEpochDay(k)}　${d.attempts} 局　正确率 ${100*d.good/(d.good+d.bad).coerceAtLeast(1)}%")
    }
}

private val orders=listOf("由易到难","由难到易","原始序号","个人难度","随机","混合","自定义")
@Composable private fun PlanSettings(p:StudyPlan,save:(StudyPlan)->Unit,remove:()->Unit){
    var r by remember { mutableStateOf(p.rules) }
    var name by remember { mutableStateOf(p.name) }
    var deleting by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Input(name,"计划名称"){name=it.take(30)}
        Caption("单词难度与游戏速度分开设置。调整分关只影响未开始的后续关卡，保留已编排的附加练习。")
        Choices(orders,r.order){r=r.copy(order=it)}
        NumberControl("每关新词",r.size,3..50){r=r.copy(size=it)}
        NumberControl("每日新关目标",r.daily,1..50){r=r.copy(daily=it)}
        NumberControl("每日新词目标",r.newGoal,1..500){r=r.copy(newGoal=it)}
        NumberControl("每关附加复习",r.reviews,0..30){r=r.copy(reviews=it)}
        NumberControl("每关附加难词",r.difficult,0..30){r=r.copy(difficult=it)}
        NumberControl("每几关阶段复习（0 关闭）",r.every,0..30){r=r.copy(every=it)}
        NumberControl("默认预生成关数",r.pictures,1..30){r=r.copy(pictures=it)}
        Caption("游戏速度与入关方式")
        Choices(Difficulty.entries.map{it.title},r.speed.title){v->r=r.copy(speed=Difficulty.entries.first { it.title==v })}
        if(r.speed==Difficulty.CUSTOM) Caption("沿用游戏关卡设置里的自定义速度和规则")
        Choices(EntryMode.entries.map{it.title},r.entry.title){v->r=r.copy(entry=EntryMode.entries.first { it.title==v })}
        Row(verticalAlignment=Alignment.CenterVertically){Checkbox(r.skip,{r=r.copy(skip=it)});Text("允许跳关")}
        Row(verticalAlignment=Alignment.CenterVertically){Checkbox(r.automatic,{r=r.copy(automatic=it)});Text("自动收集难词")}
        if(r.automatic){
            Caption("满足任一条件或掌握后再次出错即收录。连续三次正确且跨天后自动降频，置顶词除外。")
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
private fun grade(state:AppState,w:GameWord,source:String):Int {
    val n=GameText.letterCount(w.answer)
    val base=when {
        n<=4->1
        n<=6->2
        n<=9->3
        n<=12->4
        else->5
    }
    val dict=state.dict.full
    val stars=dict?.collins(w.word) ?: 0
    val core=dict?.oxford(w.word)==true
    val frequency=when {
        stars>=4 -> -2
        stars>=2 || core -> -1
        else -> 0
    }
    val band=when {
        source.contains("初中")-> -1
        source in setOf("GRE","TEM-8","托福","SAT") && !core && stars<2 -> 1
        else->0
    }
    return (base+band+frequency+if(spellingClusters.containsMatchIn(w.answer)) 1 else 0).coerceIn(1,5)
}

@Composable private fun ColumnScope.PlanImport(s:AppState,p:StudyPlan,done:(StudyPlan)->Unit) {
    val articles by s.articles.collectAsState()
    val lists by s.game.lists.collectAsState()
    s.banksVersion.collectAsState()
    val sources=s.gameBanks().map { "b:"+it.first to it.second }+lists.map { "l:"+it.id to it.name }+
        listOf("n" to "生词本","h" to "游戏错词","m" to "手动输入")+articles.map { "a:"+it.id to "文章 · "+it.title }
    var source by remember { mutableStateOf(sources.first().first) }
    var menu by remember { mutableStateOf(false) }
    val title=sources.firstOrNull { it.first==source }?.second.orEmpty()
    var manual by remember {mutableStateOf("")}
    var order by remember { mutableStateOf(p.rules.order) }
    var pick by remember(source) { mutableStateOf(setOf<Int>()) }
    var filter by remember(source){mutableStateOf("")}
    var query by remember(source){mutableStateOf("")}
    var random by remember(source){mutableStateOf("")}
    var low by remember(source){mutableIntStateOf(1)}
    var high by remember(source){mutableIntStateOf(5)}
    var wrong by remember(source){mutableIntStateOf(0)}
    var unknown by remember(source){mutableStateOf(false)}
    var pending by remember { mutableStateOf<List<PlanWord>?>(null) }
    val pool by key(source,manual) { produceState<List<PlanWord>?>(null,source,manual) {
        value=null
        val sel=source
        val src=title
        val typed=manual
        val code=sel.substringAfter(':')
        val poolWords=when {
            sel.startsWith("b:")->s.banks.banks[code]?.entries.orEmpty().map { GameWord(it.headword,it.zh,it.pos,it.example,source=src) }
            sel.startsWith("a:")->s.gameWordsFromArticle(code)
            sel.startsWith("l:")->s.game.list(code)?.words.orEmpty()
            sel=="n"->s.gameWordsNotebook()
            sel=="h"->s.game.history.value.asReversed().flatMap { it.wrongWords }.distinct().map { GameWord(it,"") }
            else->typed.lines().filter { it.isNotBlank() }.map { line->
                val parts=line.trim().split(Regex("[\\t,， ]+"),limit=2)
                GameWord(parts.first(),parts.getOrNull(1).orEmpty())
            }
        }
        value=withContext(Dispatchers.Default) {
            val ordered=poolWords.mapIndexed { i,w->PlanWord(w.copy(isNew=true),i+1,src,grade(s,w,src)) }
            ordered
        }
    }
    }
    val indices=remember(filter,pool){planIndices(filter,pool?.size ?: 0)}
    val errors=remember(pool,wrong) {
        if(wrong==0) emptyMap() else s.game.history.value.flatMap { it.wrongWords }.groupingBy { GameText.norm(it) }.eachCount()
    }
    val shown=remember(pool,indices,query,low,high,wrong,unknown) {
        pool.orEmpty().filter { x->indices!=null && (indices.isEmpty() || x.number in indices) &&
            (x.w.word.contains(query,true) || x.w.zh.contains(query)) && x.grade in low..high &&
            (wrong==0 || (s.game.spell.get(x.w.key)?.wrong ?: errors[x.w.answer] ?: 0)>=wrong) &&
            (!unknown || !s.game.spell.isMastered(x.w.key))
        }
    }
    val candidates=remember(shown,pick,p) {
        shown.filter { (pick.isEmpty() || it.number in pick) && it.w.answer.isNotEmpty() && it.w.answer !in p.words }.distinctBy { it.w.answer }
    }
    LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        item {
            Box {
                SecondaryButton("来源 · $title ▾",Modifier.fillMaxWidth()){menu=true}
                DropdownMenu(menu,{menu=false}){sources.forEach { (code,label)->DropdownMenuItem({Text(label)},{source=code;menu=false}) }}
            }
            if(source=="m") OutlinedTextField(manual,{manual=it;pick=emptySet()},Modifier.fillMaxWidth(),label={Text("每行输入单词和释义，空格分隔")})
            Caption("原始编号按来源保留。不同来源可分批追加，同计划按英文拼写去重。")
            Input(filter,"序号，如 1～50、88、100-120"){filter=it;pick=emptySet()}
            if(indices==null) Caption("序号无效，范围为 1～${pool?.size ?: 0}")
            Input(query,"英文或中文"){query=it;pick=emptySet()}
            NumberControl("最低难度",low,1..high){low=it;pick=emptySet()}
            NumberControl("最高难度",high,low..5){high=it;pick=emptySet()}
            Caption("难度参考柯林斯星级、牛津核心词、词长、拼写和词库估算，导入后可手动调整。下方全局条件仅筛选来源，不带入成绩。")
            NumberControl("全局错误至少",wrong,0..20){wrong=it;pick=emptySet()}
            Row(verticalAlignment=Alignment.CenterVertically){Checkbox(unknown,{unknown=it;pick=emptySet()});Text("只看全局未掌握")}
            Input(random,"随机抽取数量，留空选全部匹配"){random=it.filter(Char::isDigit).take(6)}
            Choices(orders,order){order=it}
            Caption(if(pool==null)"读取中…" else "匹配 ${shown.size} · 勾选 ${pick.size} · 去重可追加 ${candidates.size}")
        }
        items(shown,key={it.number}) { v->
            val exists=v.w.answer in p.words
            Row(Modifier.fillMaxWidth().clickable(enabled=!exists) {pick=if(v.number in pick)pick-v.number else pick+v.number},verticalAlignment=Alignment.CenterVertically) {
                Checkbox(v.number in pick,null,enabled=!exists)
                Text("  #${v.number}  ${v.w.word} · ${v.w.zh}",Modifier.weight(1f),maxLines=2)
                Caption(if(exists)"已有" else "Lv.${v.grade}")
            }
        }
    }
    val n=if(random.isEmpty()) candidates.size else random.toIntOrNull() ?: 0
    PrimaryButton("追加 ${n} 词 · 不生成图片",Modifier.fillMaxWidth(),enabled=n in 1..candidates.size) {
        pending=if(random.isEmpty()) candidates else candidates.shuffled().take(n)
    }
    pending?.let { batch->
        AlertDialog(onDismissRequest={pending=null},title={Text("按$order 追加 ${batch.size} 词？")},
            text={Text("新关卡接在第 ${p.levels.size} 关之后。已有成绩与关卡保持不变。\n"+batch.take(8).joinToString("、"){it.w.word})},
            confirmButton={TextButton({done(p.copy(rules=p.rules.copy(order=order)).append(batch))}){Text("确认导入")}},
            dismissButton={TextButton({pending=null}){Text("返回")}})
    }
}

@Composable private fun ColumnScope.PlanMap(p:StudyPlan,enter:(Int)->Unit,details:(Int)->Unit) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("全部") }
    val current=p.current().coerceAtMost(p.levels.lastIndex).coerceAtLeast(0)
    val visible=remember(query,filter,p) {p.levels.indices.filter { i->
        val m=query.trim()
        val match=m.isEmpty() || (i+1).toString()==m || p.levels[i].any { k->
            if(m.startsWith("#")) p.words[k]?.number==m.drop(1).toIntOrNull()
            else k.contains(m,true) || p.words[k]?.w?.zh?.contains(m)==true
        }
        match && when(filter){
            "未满星"->(p.progress.stars[i] ?: 0)<3
            "易错"->(p.progress.failures[i] ?: 0)>0 || (p.progress.bestAccuracy[i] ?: 1f)<0.8f
            else->true
        }
    }}
    val scroll=rememberLazyListState()
    var locate by remember { mutableIntStateOf(0) }
    LaunchedEffect(query,filter,locate) {
        if(visible.isNotEmpty()) scroll.scrollToItem(if(query.isEmpty() && filter=="全部")current else 0)
    }
    Input(query,"关号、#来源序号或单词"){query=it}
    Row(verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.weight(1f)){Choices(listOf("全部","未满星","易错"),filter){filter=it}}
        TextButton({query="";filter="全部";locate++}){Text("定位当前")}
    }
    LazyColumn(Modifier.weight(1f),state=scroll){
        items(visible,key={it}) { i->
            val ok=p.rules.skip || p.progress.unlocked(i)
            if(i%50==0) Caption("第 ${i/50+1} 章")
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("第 ${i+1} 关　${p.progress.stars[i] ?: 0} ★",Modifier.weight(1f))
                TextButton({details(i)},enabled=ok){Text("详情")}
                TextButton({enter(i)},enabled=ok){Text(if(ok)"挑战" else "未解锁")}
            }
        }
    }
}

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
            "到期"->hit.filter { p.stat(it).due(now) }
            "未掌握"->hit.filterNot { p.stat(it).mastered }
            else->hit
        }
    }
    val selected=visible.filter { it in pick }
    fun save(x:StudyPlan){s.game.savePlan(x)}
    Input(query,if(preview)"第 ${i+1} 关 · 搜索" else "搜索单词或释义"){query=it}
    Choices(listOf("默认","错得多","错误率","难度","近期易错","到期","未掌握"),sort){sort=it}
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
                    Input(target,"追加到第几关"){target=it.filter(Char::isDigit).take(6)}
                    val idx=(target.toIntOrNull() ?: 0)-1
                    TextButton({
                        save(p.copy(extras=p.extras+(idx to (p.extras[idx].orEmpty()+selected).distinct())))
                        note="已加入第 ${idx+1} 关附加练习";edit=null
                    },enabled=idx in p.levels.indices){Text("追加练习，保留星级")}
                    Input(name,"专项关名称（同名继续追加）"){name=it.take(24)}
                    TextButton({
                        save(p.copy(specials=p.specials+(name to (p.specials[name].orEmpty()+selected).distinct())))
                        note="已保存专项关";edit=null
                    },enabled=name.isNotBlank()){Text("保存为长期专项关")}
                } else {
                    val a=p.stat(k)
                    fun update(x:PlanStat){save(p.copy(stats=p.stats+(k to x)));edit=null}
                    Caption("手动指定个人难度，0 为自动")
                    Choices((0..5).map { it.toString() },a.grade.toString()){update(a.copy(grade=it.toInt()))}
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
