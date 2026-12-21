package app.yejian.english.ui.game

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.yejian.english.*
import app.yejian.english.ai.CachedImage
import app.yejian.english.ai.config.AiUse
import app.yejian.english.domain.game.ImagePrompt
import app.yejian.english.domain.prompts.PicturePresets
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable private fun OptionMenu(label:String, opts:List<String>, choose:(Int)->Unit) {
    var show by remember { mutableStateOf(false) }
    Box {
        SecondaryButton("$label ▾",Modifier.fillMaxWidth()) { show=true }
        DropdownMenu(show,{show=false}) {
            opts.forEachIndexed { i,v -> DropdownMenuItem({Text(v)},{choose(i);show=false}) }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun RedrawSetup(s:AppState,images:List<CachedImage>,close:()->Unit,done:()->Unit) {
    val q=s.redraws
    val db by q.flow.collectAsState()
    val available by q.available.collectAsState()
    val active=db.rows.filter { it.active }.map { it.key }.toSet()
    val skip=images.count { it.key in active }
    val base=s.aiBook.resolved(AiUse.IMAGE)
    val models=s.aiBook.providers.flatMap { p -> p.models.map { p to it } }
    val styles=PicturePresets.styles
    var style by remember { mutableIntStateOf(0) }
    var model by remember { mutableIntStateOf(0) }
    var count by remember { mutableIntStateOf(1) }
    var extra by remember { mutableStateOf("") }
    var again by remember { mutableStateOf(false) }
    val p=if(model==0) s.aiBook.providerById(base.providerId) else models.getOrNull(model-1)?.first
    val m=if(model==0) base.model else models.getOrNull(model-1)?.second.orEmpty()
    val total=(images.size-if(again) 0 else skip)*count
    ModalBottomSheet(onDismissRequest=close,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("重画配图 · ${images.size} 个词",style=MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                (1..4).forEach { YChip("$it 张",count==it){ count=it } }
            }
            val prompts=listOf("使用当前提示词")+styles.map { it.title }
            OptionMenu(prompts[style],prompts){style=it}
            val labels=listOf("当前模型 · ${s.gameImageLabel()}")+models.map { (a,b)->a.name+" · "+a.labelOf(b) }
            OptionMenu(labels.getOrElse(model){labels.first()},labels){model=it}
            OutlinedTextField(extra,{extra=it.take(500)},Modifier.fillMaxWidth(),label={ Text("本次额外要求（选填）") })
            if(skip>0) Row(verticalAlignment=Alignment.CenterVertically) {
                Checkbox(again,{again=it});Text("已有 $skip 个词在队列中，仍然追加")
            }
            Caption("预计 $total 次生图请求，提示词处理和重试可能另计费。请选支持生图的模型。")
            if(p==null || m.isBlank()) TextButton({close();s.goAiSettings.value=true}){Text("去设置生图模型")}
            PrimaryButton("加入重画队列",Modifier.fillMaxWidth(),enabled=available && total>0 && p!=null && m.isNotBlank()) {
                if(p!=null) {
                    q.add(images,DrawConfig(p.id,m,p.baseUrl,styles.getOrNull(style-1)?.text ?: ImagePrompt.template(),extra),count,again)
                    done()
                }
            }
        }
    }
}

@Composable internal fun RedrawBoard(s:AppState,initial:String?,close:()->Unit) {
    val q=s.redraws
    val db by q.flow.collectAsState()
    val note by q.message.collectAsState()
    val undo by q.undoable.collectAsState()
    val groups=remember(db){db.rows.filter { it.ready }.sortedByDescending { it.time }.groupBy { it.key }}
    val waiting=db.rows.filter { it.status=="等待中" }
    val errors=db.rows.filter { !it.ready && !it.active }
    var key by remember { mutableStateOf(initial) }
    var setup by remember { mutableStateOf<CachedImage?>(null) }
    var confirm by remember { mutableStateOf<Pair<String,List<Redraw>>?>(null) }
    val list=groups[key].orEmpty()
    val back={if(key==null) close() else key=null}
    LaunchedEffect(list.isEmpty(),key){ if(list.isEmpty()) key=null }
    GameSubPage(if(list.isEmpty()) "重画队列" else "挑选配图",back) {
        if(note.isNotEmpty() || undo) Row(verticalAlignment=Alignment.CenterVertically) {
            Caption(note,Modifier.weight(1f))
            if(undo) TextButton({q.undo()}) { Text("撤销") }
        }
        if(list.isNotEmpty()) {
            CandidateView(s,list,{setup=it},{a,b->confirm=a to b},{ key=groups.keys.dropWhile { it!=key }.drop(1).firstOrNull() })
        } else {
            var filter by remember { mutableIntStateOf(0) }
            var search by remember { mutableStateOf("") }
            val alts by produceState(emptySet<String>(),s.imagePacks.version.collectAsState().value) {
                value=withContext(Dispatchers.IO){ s.imagePacks.alts.all().map { it.key }.toSet() }
            }
            val visible=groups.values.filter { g-> (filter!=1 || g.size>1) && (filter!=2 || g.first().key in alts) &&
                (g.first().image.word.contains(search,true) || g.first().image.zh.contains(search)) }
            val batch=visible.flatten()
            val ordered=db.rows.sortedBy { when(it.status){"生成中"->0;"等待中"->1;else->2} }.filter { !it.ready }
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                item {
                    Text("待挑选 ${groups.values.sumOf { it.size }} 张 · 等待 ${waiting.size} · 异常 ${errors.size}")
                    Caption("候选占用 ${db.rows.sumOf { it.size }/1024} KB · 长按等待项拖动排序")
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton({ q.pause(!db.paused) }) {Text(if(db.paused) "继续" else "暂停后续")}
                        TextButton(close){Text("＋ 继续添加")}
                        if(waiting.isNotEmpty()) TextButton({confirm="取消等待" to waiting}){Text("取消等待")}
                        if(errors.isNotEmpty()) TextButton({confirm="重试" to errors}){Text("重试异常项")}
                    }
                    if(groups.isNotEmpty()) {
                        OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),singleLine=true,placeholder={Text("搜索候选图")})
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            listOf("最近生成","多张候选","已有备选").forEachIndexed { i,v->YChip(v,i==filter){filter=i} }
                        }
                        if(batch.isNotEmpty()) OptionMenu("批量处理筛选结果",listOf("采用各词最新图","全部存为备选","保留原图并清理候选","追加重画")) {
                            when(it) {
                                0->confirm="设为主图" to visible.map { g->g.first() }
                                1->confirm="存为备选" to batch
                                2->confirm="保留原图" to batch
                                else->confirm="追加重画" to visible.map { g->g.first() }
                            }
                        }
                    }
                }
                items(visible,key={it.first().key}) { group->
                    val r=group.first()
                    Row(Modifier.fillMaxWidth().clickable { key=r.key }.padding(6.dp),verticalAlignment=Alignment.CenterVertically) {
                        BytesThumb(r.id,56.dp){q.bytes(r)}
                        Text("  "+r.image.word,Modifier.weight(1f))
                        Text("挑选 ${group.size} 张 ›")
                    }
                }
                items(ordered,key={it.id}) { r->
                    val pos=if(r.status=="等待中") waiting.indexOf(r) else -1
                    Column(Modifier.fillMaxWidth().then(if(pos<0) Modifier else Modifier.pointerInput(waiting){
                        var dy=0f
                        detectDragGesturesAfterLongPress(onDragStart={dy=0f},onDragEnd={
                            val target=(pos+(dy/size.height.coerceAtLeast(1)).toInt()).coerceIn(0,waiting.lastIndex)
                            if(target!=pos) q.move(r.id,waiting.getOrNull(if(target>pos) target+1 else target)?.id)
                        }) { change,delta->change.consume();dy+=delta.y }
                    })) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(r.image.word+" · "+r.status,Modifier.weight(1f))
                            if(pos>0) TextButton({q.move(r.id,waiting.first().id)}){Text("优先")}
                            if(!r.active) TextButton({confirm="重试" to listOf(r)}){Text("重试")}
                            TextButton({q.cancel(setOf(r.id))}){Text(if(r.active)"取消" else "移除")}
                        }
                        if(r.reason.isNotBlank()) Caption(r.reason)
                    }
                }
            }
        }
    }
    setup?.let { RedrawSetup(s,listOf(it),{setup=null}){setup=null} }
    confirm?.let { (a,rows)->
        AlertDialog(onDismissRequest={confirm=null},title={Text("$a · ${rows.size} 张")},
            text={Text(when(a) {
                "重试","追加重画"->"预计 ${rows.size} 次请求，可能重复计费。"
                "取消等待"->"只移除尚未开始的任务。"
                "保留原图","删除候选"->"所选候选将移入回收站，保留 7 天。"
                else->"立即处理选中图片，替换的旧图保留 7 天。撤销仅针对最后一张。"
            })},dismissButton={TextButton({confirm=null}){Text("返回")}},
            confirmButton={TextButton({
                val ids=rows.map { it.id }.toSet()
                when(a){
                    "重试"->q.retry(ids)
                    "取消等待"->q.cancel(ids,waitingOnly=true)
                    "追加重画"->rows.forEach { q.add(listOf(it.image),it.config,1,true) }
                    else->q.decide(rows,a)
                }
                confirm=null
            }){Text("确认")}})
    }
}

@Composable private fun CandidateView(s:AppState,list:List<Redraw>,settings:(CachedImage)->Unit,
    confirm:(String,List<Redraw>)->Unit,next:()->Unit) {
    val q=s.redraws
    var selected by remember(list.first().key) { mutableStateOf(list.first().id) }
    val r=list.find { it.id==selected } ?: list.first()
    LaunchedEffect(r.id){selected=r.id}
    var zoom by remember { mutableStateOf<ImageBitmap?>(null) }
    val im=r.image
    val current=s.gameImageCache.get(r.key)
    val stale=current?.at!=im.at
    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(im.word+"  "+im.zh,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
            TextButton(next){ Text("稍后 ›") }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val dim=maxWidth/2-6.dp
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Column {
                    BytesThumb(r.key+current?.at,dim,onClick={zoom=it}){s.gameImageCache.bytes(r.key)}
                    Caption("当前主图")
                }
                Column {
                    BytesThumb(r.id,dim,onClick={zoom=it}){q.bytes(r)}
                    Caption("候选 ${list.indexOf(r)+1} / ${list.size}")
                }
            }
        }
        LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            items(list,key={it.id}) { a->
                BytesThumb(a.id,72.dp,Modifier.border(if(a==r) 3.dp else 0.dp,LocalYejian.current.sage),onClick={selected=a.id}){q.bytes(a)}
            }
        }
        Caption(r.config.model+" · "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(r.time)))
        var details by remember { mutableStateOf(false) }
        Row {
            TextButton({details=!details}){Text("提示词")}
            TextButton({settings(current ?: im)},enabled=!stale){Text("调整重画")}
            TextButton({confirm("删除候选",listOf(r))}){Text("删除候选")}
        }
        if(details) Text(r.config.template+"\n"+r.config.extra)
        SecondaryButton("＋ 再画一张（可能计费）",Modifier.fillMaxWidth(),enabled=!stale){ q.add(listOf(im),r.config,1,true) }
        Caption(if(stale) "原图已变化，请存为备选后重新对比" else "换下的主图可在回收站恢复")
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            SecondaryButton("保留原图",Modifier.weight(1f)){confirm("保留原图",list)}
            SecondaryButton("存为备选",Modifier.weight(1f)){q.decide(listOf(r),"存为备选")}
        }
        PrimaryButton("设为主图",Modifier.fillMaxWidth(),enabled=!stale){q.decide(listOf(r),"设为主图")}
    }
    zoom?.let { img->
        Dialog({zoom=null},properties=DialogProperties(usePlatformDefaultWidth=false)){
            var scale by remember { mutableFloatStateOf(1f) }
            Box(Modifier.fillMaxSize().background(LocalYejian.current.bg).pointerInput(img){
                detectTransformGestures { _,_,z,_->scale=(scale*z).coerceIn(1f,5f) }
            },contentAlignment=Alignment.Center) {
                Image(img,null,Modifier.fillMaxWidth().graphicsLayer(scaleX=scale,scaleY=scale))
                TextButton({zoom=null},Modifier.align(Alignment.TopEnd)){Text("关闭")}
            }
        }
    }
}
