package app.yejian.english.ui.game

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import app.yejian.english.AppState
import app.yejian.english.domain.game.*
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.*

private data class WordSourceOption(val id:String,val name:String,val count:Int?=null,val articleIds:List<String> = emptyList())
@Composable private fun SourcePicker(options:List<WordSourceOption>,current:Set<String>,close:()->Unit,apply:(Set<String>)->Unit) {
    var choice by remember { mutableStateOf(current) }
    var search by remember { mutableStateOf("") }
    val visible=options.filter { it.name.contains(search.trim(),true) }
    val ids=visible.map { it.id }.toSet()
    val c=LocalYejian.current
    BackHandler(onBack=close)
    Box(Modifier.fillMaxSize().imePadding()) {
        Surface(shape=MaterialTheme.shapes.extraLarge,color=c.surface,contentColor=c.text) {
            Column(Modifier.fillMaxSize().padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text("选择词汇来源",style=MaterialTheme.typography.titleLarge)
                PlanInput(search,"搜索来源"){search=it}
                Row(Modifier.horizontalScroll(rememberScrollState())){
                    TextButton({choice=choice+ids}){Text("全选当前")}
                    TextButton({choice=(choice-ids)+(ids-choice)}){Text("反选")}
                    TextButton({choice=emptySet()}){Text("清空")}
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(visible,key={it.id}) { o->
                        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable{
                            choice=if(o.id in choice)choice-o.id else choice+o.id
                        },verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(o.id in choice,null)
                            Text(o.name,Modifier.weight(1f).padding(start=10.dp),maxLines=2,color=c.text)
                            o.count?.let {Caption("$it")}
                        }
                    }
                }
                PrimaryButton("确认选择 ${choice.size} 个来源",Modifier.fillMaxWidth(),enabled=choice.isNotEmpty()){apply(choice)}
                TextButton(close,Modifier.fillMaxWidth()){Text("取消")}
            }
        }
    }
}

@Composable internal fun OriginDetails(x:PlanWord) {
    var show by remember(x.w.answer){mutableStateOf(false)}
    val labels=x.origins.map { it.name }.distinct().joinToString("、")
    TextButton({show=true}){Text("合并 #${x.mergedNumber} · $labels ›",maxLines=2)}
    if(show) AlertDialog(onDismissRequest={show=false},title={Text(x.w.word)},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            x.origins.forEach { Text("${it.name} #${it.number}  ${it.pos}  ${it.zh}",Modifier.padding(vertical=6.dp)) }
        }
    },confirmButton={TextButton({show=false}){Text("关闭")}})
}

private suspend fun buildPool(s:AppState,sources:List<WordSourceOption>,manual:String):ImportPool {
    val history=s.game.history.value
    val stats=s.game.spell.stats.values.toList()
    val parts=sources.sortedBy { it.id }.map { o->
        val code=o.id.substringAfter(':')
        val entries=if(o.id.startsWith("b:")) s.banks.banks[code]?.entries?.toList() else null
        val list=when{
            o.articleIds.isNotEmpty()->o.articleIds.flatMap { s.gameWordsFromArticle(it) }
            o.id.startsWith("a:")->s.gameWordsFromArticle(code)
            o.id.startsWith("l:")->s.game.list(code)?.words.orEmpty()
            o.id=="n"->s.gameWordsNotebook()
            else->emptyList()
        }
        withContext(Dispatchers.Default){
            val words=when{
                entries!=null->entries.map { GameWord(it.originalSpelling.ifBlank { it.headword },it.zh,it.pos,it.example) }
                o.id=="h"->history.asReversed().flatMap { it.wrongWords }.distinct().map { GameWord(it,"") }
                o.id=="m"->manual.lines().filter { it.isNotBlank() }.map { line->
                    val parts=line.trim().split(Regex("[\\t,， ]+"),limit=2)
                    GameWord(parts.first(),parts.getOrNull(1).orEmpty())
                }
                else->list
            }
            words.mapIndexed { i,w-> PlanWord(w,i+1,o.name,grade(s,w,o.name)) }
        }
    }
    return withContext(Dispatchers.Default){mergePlanSources(parts,stats,history)}
}

internal class ImportOverlay {
    val menu=mutableStateOf(false)
    val pending=mutableStateOf<List<PlanWord>?>(null)
    val reason=mutableStateOf<PlanWord?>(null)
    fun close():Boolean {
        when {
            menu.value -> menu.value=false
            pending.value!=null -> pending.value=null
            reason.value!=null -> reason.value=null
            else -> return false
        }
        return true
    }
}

@Composable internal fun ColumnScope.PlanImport(s:AppState,p:StudyPlan,overlay:ImportOverlay,done:(StudyPlan)->Unit) {
    val c=LocalYejian.current
    val articles by s.articles.collectAsState()
    val lists by s.game.lists.collectAsState()
    val version by s.banksVersion.collectAsState()
    val spaces by s.spaces.collectAsState()
    val options=remember(version,articles,lists,spaces) {
        val collections=spaces.flatMap { space->
            val batch=articles.filter { it.spaceId==space.id && !it.isDemo && !it.archived }.sortedBy {it.sourceInfo?.order ?: Int.MAX_VALUE}
            val groups=batch.flatMap { a->a.sourceInfo?.let { listOf(it.group)+it.links }.orEmpty() }.filter { it.isNotBlank() }.distinct()
            if(batch.isEmpty()) emptyList() else listOf(WordSourceOption("s:"+space.id,"空间 · "+space.name,articleIds=batch.map {it.id}))+groups.map { g->
                WordSourceOption("g:"+space.id+":"+g,"分组 · "+space.name+" / "+g,articleIds=batch.filter { a->a.sourceInfo?.let {it.group==g || g in it.links}==true }.map {it.id})
            }
        }
        s.gameBanks().map { WordSourceOption("b:"+it.first,it.second,s.banks.banks[it.first]?.entries?.size) }+
            lists.map { WordSourceOption("l:"+it.id,it.name,it.words.size) }+
            listOf(WordSourceOption("n","生词本"),WordSourceOption("h","游戏错词"),WordSourceOption("m","手动输入"))+
            collections+articles.map { WordSourceOption("a:"+it.id,"文章 · "+it.title) }
    }
    var sources by remember {mutableStateOf(setOf(options.first().id))}
    val selected=options.filter { it.id in sources }
    var menu by overlay.menu
    var manual by remember {mutableStateOf("")}
    var order by remember {mutableStateOf(p.rules.order)}
    var pick by remember(sources,manual,version){mutableStateOf<Set<String>?>(null)}
    var filters by remember(sources){mutableStateOf(ImportFilter())}
    var random by remember(sources){mutableStateOf("")}
    var advanced by remember {mutableStateOf(false)}
    var pending by overlay.pending
    var reason by overlay.reason
    var saving by remember {mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    val scroll=rememberLazyListState()
    val pool by key(selected,manual,version){produceState<ImportPool?>(null){
        if("m" in sources) delay(160)
        value=buildPool(s,selected,manual)
    }}
    val data=pool
    val ordered by key(data,order){produceState<List<ImportRow>?>(null){
        if(data!=null) value=withContext(Dispatchers.Default){data.ordered(order,p)}
    }}
    val rows=ordered
    val view by key(data,order,rows!=null,filters){produceState<ImportView?>(null){
        if(data!=null && rows!=null) {
            val f=filters
            value=withContext(Dispatchers.Default){ importView(data,rows,p,f) }
        }
    }}
    val v=view
    val counts=remember(data){data?.rows?.groupingBy { it.entry.grade }?.eachCount().orEmpty()}
    val chosen=pick
    val batch=remember(v,chosen,rows) {
        if(chosen==null) v?.available.orEmpty() else rows.orEmpty().filter { it.key in chosen && it.key !in p.words }
    }
    val n=if(random.isEmpty()) batch.size else random.toIntOrNull() ?: 0
    if(menu) {
        SourcePicker(options,sources,{menu=false}){sources=it;menu=false}
        return
    }
    pending?.let { words->
        val added=(words.size+p.rules.size-1)/p.rules.size
        BackHandler { pending=null }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Text("新增 ${words.size} 词 · $added 关",style=MaterialTheme.typography.titleLarge,color=c.text)
            Text("按$order 追加，保留原有关卡和成绩。前几个词为\n"+words.take(8).joinToString("、"){it.w.word},color=c.text)
        }
        PrimaryButton("确认导入",Modifier.fillMaxWidth()){
            pending=null
            saving=true
            scope.launch {
                val next=withContext(Dispatchers.Default){p.appendPreview(words,order)}
                done(next)
            }
        }
        TextButton({pending=null},Modifier.fillMaxWidth()){Text("返回")}
        return
    }
    reason?.let { x->
        val why=gradeReason(s,x.w,x.source)
        val k=x.w.answer
        BackHandler { reason=null }
        CompositionLocalProvider(LocalContentColor provides c.text) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text("${x.w.word} · Lv.${x.grade}",style=MaterialTheme.typography.titleLarge)
                Text(why.explain())
                Caption("拼写难度估算，范围 1～5。相同拼写取各来源最低级。")
                val dict=s.dict.full
                if(dict!=null) Caption("柯林斯 ${dict.collins(x.w.answer)} 星 · "+if(dict.oxford(x.w.answer))"牛津核心词" else "未标记为牛津核心词")
                if(k in p.words) Text("本计划个人难度 Lv.${p.personal(k)} · 错 ${p.stat(k).wrong} 次")
                else Caption("当前计划未收录，暂无个人练习数据。")
                x.origins.forEach { Text("${it.name} #${it.number}  ${it.pos}  ${it.zh}",Modifier.padding(vertical=5.dp)) }
            }
        }
        PrimaryButton("知道了",Modifier.fillMaxWidth()){reason=null}
        return
    }
    LazyColumn(Modifier.weight(1f),state=scroll,verticalArrangement=Arrangement.spacedBy(6.dp)){
        item {
            SecondaryButton("来源 · "+(if(selected.size==1) selected.first().name else "已选 ${selected.size} 个")+" ▾",Modifier.fillMaxWidth()){menu=true}
            if(selected.size>1) Row(Modifier.horizontalScroll(rememberScrollState())) {
                selected.forEach { o->TextButton({sources=sources-o.id}){Text(o.name+" ×")} }
            }
            if("m" in sources) OutlinedTextField(manual,{manual=it},Modifier.fillMaxWidth(),label={Text("每行一个词和释义，空格分隔")},maxLines=4,colors=yFieldColors())
            if(data!=null) Caption("原始 ${data.raw} · 重复 ${data.duplicates} · 去重后 ${data.rows.size}"+if(data.invalid>0)" · 空词 ${data.invalid}" else "")
            PlanInput(filters.query,"搜索英文或中文"){filters=filters.copy(query=it)}
            PlanChoices(orders,order){order=it}
            if(order=="个人难度") Caption("按本计划个人难度从高到低排列，新词沿用基础等级。")
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                YChip("全部",filters.low==1 && filters.high==5){filters=filters.copy(low=1,high=5)}
                (1..5).forEach { g->
                    val on=filters.low==g && filters.high==g
                    YChip("Lv.$g · ${counts[g] ?: 0}",on){
                        filters=if(on)filters.copy(low=1,high=5) else filters.copy(low=g,high=g)
                    }
                }
            }
            TextButton({advanced=!advanced}){Text(if(advanced)"收起高级筛选" else "高级筛选 · 序号、难度范围、随机抽取 ▾")}
            if(advanced){
                val modes=listOf("合并编号","各来源原号")
                PlanChoices(modes,if(filters.original)modes.last() else modes.first()){filters=filters.copy(original=it==modes.last())}
                Caption(if(filters.original)"范围应用于每个来源，任一来源命中就保留。" else "先排序编号，再排除已有词。保持来源和排序一致即可分批导入。")
                PlanInput(filters.numbers,"序号，如 1～50、88、100-120"){filters=filters.copy(numbers=it)}
                NumberControl("最低难度",filters.low,1..filters.high){filters=filters.copy(low=it)}
                NumberControl("最高难度",filters.high,filters.low..5){filters=filters.copy(high=it)}
                NumberControl("全局错误至少",filters.wrong,0..20){filters=filters.copy(wrong=it)}
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(filters.unmastered,{filters=filters.copy(unmastered=it)})
                    Text("只看全局未掌握",color=c.text)
                }
                PlanInput(random,"随机抽取数量，留空全部"){random=it.filter(Char::isDigit).take(6)}
                TextButton({filters=ImportFilter();random=""}){Text("重置筛选")}
            }
            if(v==null) Caption("正在整理词库…")
            else if(!v.valid) Text("序号无效，可用范围 1～${v.limit}",color=c.danger)
            else {
                Caption("匹配 ${v.shown.size} · 计划已有 ${v.existing} · 可追加 ${v.available.size}")
                Row(Modifier.horizontalScroll(rememberScrollState())){
                    TextButton({pick=chosen.orEmpty()+v.available.map { it.key }}){Text("全选结果")}
                    TextButton({
                        val keys=v.available.map { it.key }.toSet()
                        pick=(chosen.orEmpty()-keys)+(keys-chosen.orEmpty())
                    }){Text("反选")}
                    TextButton({pick=emptySet()}){Text("清空")}
                    if(chosen!=null) TextButton({pick=null}){Text("按筛选导入")}
                }
            }
        }
        items(v?.shown.orEmpty(),key={it.key}) { row->
            val x=row.entry
            val old=row.key in p.words
            val checked=row.key in chosen.orEmpty()
            Row(Modifier.fillMaxWidth().heightIn(min=54.dp).clickable(enabled=!old) {
                pick=if(checked) chosen.orEmpty()-row.key else chosen.orEmpty()+row.key
            },verticalAlignment=Alignment.CenterVertically){
                Checkbox(checked,null,enabled=!old)
                Column(Modifier.weight(1f).padding(horizontal=8.dp)){
                    Text("#${x.mergedNumber}  ${x.w.word} · ${x.w.zh}",color=c.text,maxLines=2)
                    Caption(x.origins.take(3).joinToString(" · "){"${it.name} #${it.number}"}+if(old)" · 已有" else "")
                }
                TextButton({reason=x}){ Text("Lv.${x.grade} ›",color=c.text) }
            }
        }
    }
    if(chosen!=null) Caption("已勾选 ${batch.size} 词（含其他搜索结果），仅导入勾选项")
    if(n>batch.size) Text("抽取数量超过可用词数",color=c.danger)
    PrimaryButton(if(saving)"正在分关…" else "追加 $n 词 · 不生成图片",Modifier.fillMaxWidth(),
        enabled=v?.valid==true && n in 1..batch.size && !saving){
        val sample=if(random.isEmpty()) batch else batch.shuffled().take(n).sortedBy { it.entry.mergedNumber }
        pending=sample.map { it.entry }
    }
}
