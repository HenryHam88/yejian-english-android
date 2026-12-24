package app.yejian.english.ui

import android.net.Uri
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.yejian.english.*
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.importer.*
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.*

@Composable internal fun SmartInput(value:String,label:String,lines:Int=1,change:(String)->Unit){
    OutlinedTextField(value,change,Modifier.fillMaxWidth(),label={Text(label)},singleLine=lines==1,maxLines=lines,colors=yFieldColors())
}
@Composable internal fun SmartStrip(content:@Composable RowScope.()->Unit){
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp),
        verticalAlignment=Alignment.CenterVertically,content=content)
}
@Composable internal fun SmartChoices(items:List<String>,current:String,pick:(String)->Unit){
    SmartStrip { items.forEach { YChip(it,it==current){pick(it)} } }
}
@Composable internal fun SmartToggle(title:String,checked:Boolean,change:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
        .clickable { change(!checked) }.padding(vertical=2.dp),verticalAlignment=Alignment.CenterVertically){
        Text(title,Modifier.weight(1f))
        Switch(checked,change)
    }
}
@Composable private fun SmartScroll(content:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom=28.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
}

@Composable internal fun SmartScreen(s:AppState,close:()->Unit,open:(String)->Unit,target:String,classic:()->Unit){
    val c=LocalYejian.current
    val w=s.organizer
    val d by w.draft.collectAsState()
    val busy by w.busy.collectAsState()
    val message by w.notice.collectAsState()
    val articles by s.articles.collectAsState()
    var tab by rememberSaveable {mutableStateOf("资料")}
    var applied by rememberSaveable(d.id){mutableStateOf(false)}
    LaunchedEffect(d.id,busy){
        if(!applied && busy.isBlank()){
            if(d.pages.isEmpty() && target!="default")w.edit(d.copy(prefs=d.prefs.copy(space=s.spaceName(target))))
            applied=true
        }
    }
    var idx by remember {mutableIntStateOf(0)}
    var trial by remember {mutableStateOf(false)}
    var only by remember {mutableStateOf<Int?>(null)}
    var undoId by remember {mutableStateOf("")}
    var from by remember {mutableStateOf("资料")}
    val pageList=rememberLazyListState()
    val rowsList=rememberLazyListState()
    fun go(to:String){tab=to;w.notice.value=""}
    fun back(){
        when(tab){
            "资料"->close()
            "历史"->if(d.saved)close() else go("资料")
            "预览"->go("资料")
            "调整建议","段落","确认入库"->go("预览")
            "校对页面"->go("页面")
            "清空","发送确认","撤销批次"->go(from)
            else->go("资料")
        }
    }
    fun process(sample:Boolean=false,row:Int?=null){
        trial=sample;only=row;from=tab
        if(d.pages.any {it.pending} || d.prefs.cloud || d.rows.isNotEmpty())go("发送确认")
        else w.process(sample,row)
    }
    BackHandler {back()}
    LaunchedEffect(d.saved,d.rows.isNotEmpty(),busy){
        if(busy.isBlank()){
            if(d.saved && tab!="撤销批次" && tab!="清空")tab="历史"
            else if(d.rows.isNotEmpty() && (tab=="发送确认" || tab=="资料"))tab="预览"
            else if(tab=="发送确认" && d.rows.isEmpty())tab="资料"
            else if(tab=="撤销批次")tab="历史"
        }
    }
    Surface(Modifier.fillMaxSize(),color=c.bg,contentColor=c.text){
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal=18.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                TextButton({back()},Modifier.semantics {contentDescription="取消导入"}){Text("返回")}
                Text(when(tab){"资料"->"导入学习资料";"预览"->"阅读预览";"历史"->"导入记录";"设置"->"更多设置";else->tab},Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                if(busy.isBlank() && d.pages.isNotEmpty() && tab in listOf("资料","历史")) TextButton({from=tab;go("清空")}){Text(if(d.saved)"继续导入" else "清空")}
            }
            if(busy.isNotEmpty()){
                YCard(emphasized=true){
                    Text(busy,style=MaterialTheme.typography.titleMedium)
                    val numbers=Regex("""(\d+) / (\d+)""").find(busy)?.groupValues
                    if(numbers!=null)LinearProgressIndicator(progress={numbers[1].toFloat()/numbers[2].toFloat().coerceAtLeast(1f)},modifier=Modifier.fillMaxWidth().padding(vertical=14.dp))
                    else LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=14.dp))
                    Caption("已识别 "+d.pages.count {it.result!=null}+" 页 · 已请求 "+d.calls+" 次")
                    Caption("离开页面可继续。进程终止后，请回到这里确认续跑。")
                    if(!busy.contains("入库") && !busy.contains("清理") && !busy.contains("草稿"))
                        TextButton({w.pause()}){Text("暂停任务")}
                }
                return@Column
            }
            if(message.isNotBlank()) Row(verticalAlignment=Alignment.CenterVertically){
                Text(message,Modifier.weight(1f),color=c.primary,maxLines=4)
                TextButton({w.notice.value=""}){Text("收起")}
            }
            when(tab){
                "清空"->SmartScroll {
                    Text("开始新的导入批次？",style=MaterialTheme.typography.titleLarge)
                    Caption("将清理本批草稿、临时文件、原始页图片和未保存的调整。已入库的文章、学习记录和模板保留。")
                    PrimaryButton("清理草稿并新建"){tab="资料";w.reset()}
                    SecondaryButton("取消",Modifier.fillMaxWidth()){back()}
                }
                "资料"->SmartSources(s,d,{go(it)},{process(it)},classic)
                "书架"->SmartLibrary(articles){ids->go("资料");w.existing(ids)}
                "设置"->SmartScroll {SmartOptions(s,d)}
                "页面"->SmartPages(w,d,pageList){idx=it;go("校对页面")}
                "校对页面"->d.pages.getOrNull(idx)?.let {p->SmartPageEdit(w,p){x->
                    w.edit(d.copy(pages=d.pages.toMutableList().apply {set(idx,x)},rows=emptyList()))
                    go("页面")
                }}
                "发送确认"->SmartScroll {
                    val p=d.prefs
                    val pages=d.pages.filter {it.pending}.let {if(trial)it.take(2) else it}
                    Text(if(trial && pages.isNotEmpty())"试运行 · 仅识别以下图片" else if(trial)"试运行 · 仅分析前两批文字" else "请核对本次发送范围",style=MaterialTheme.typography.titleMedium)
                    if(pages.isNotEmpty()){
                        Caption("页面图像 → "+w.ocrLabel())
                        Text(pages.joinToString("\n"){it.source})
                    }
                    if(p.cloud && p.mode!="仅提取文字" && !(trial && pages.isNotEmpty())){
                        Caption("发送所选正文、内容块、衔接上下文及整理要求，不发送其他书架资料。")
                        Text("结构分析 → "+w.serviceLabel(p.model))
                        if(!trial)listOf("归类" to p.classify,"难度" to p.difficulty,"校对" to p.correct,"摘要" to p.summary).filter {it.second.isNotBlank()}.forEach {
                            Text(it.first+" → "+w.serviceLabel(it.second))
                        }
                        Caption(if(only!=null)"仅重新分析选中篇目" else "包括选中的文字层、已识别图片内容及本批所选已有文章。")
                    }
                    if(d.rows.isNotEmpty())Warn("重新分析会替换相应预览，请先确认校对修改。")
                    if(pages.isNotEmpty() || p.cloud && p.mode!="仅提取文字")Caption("请求可能计费，试运行也会计入预算。失败、取消或中断的请求可能已经计费。")
                    PrimaryButton("确认并继续",Modifier.fillMaxWidth()){w.process(trial,only)}
                    TextButton({back()}){Text("取消")}
                }
                "预览"->SmartPreview(s,d,rowsList,{idx=it;go("段落")},{
                    if(d.rows.all {it.ready() && it.existing.isBlank() && it.duplicate.isBlank() && it.similar.isBlank() && it.issues.isEmpty()} &&
                        d.warnings.isEmpty() && d.pages.none {it.exclude} && d.rows.map {it.space}.distinct().size==1)w.save()
                    else go("确认入库")
                },{process(false,it)},{w.suggestion.value=null;go("调整建议")})
                "调整建议"->SmartScroll {
                    val proposal by w.suggestion.collectAsState()
                    var input by rememberSaveable {mutableStateOf("")}
                    Caption("仅发送本批标题、空间、分组和指令给 "+w.serviceLabel(d.prefs.model)+"，可能计费。可调整命名、归类或合并相邻新篇，最多 80 篇。")
                    SmartInput(input,"例如，把第 2、3 篇合并到真题空间",4){input=it.take(500);w.suggestion.value=null}
                    PrimaryButton("确认发送并查看建议",enabled=input.isNotBlank() && d.rows.size<=80){w.propose(input)}
                    proposal?.let { proposed->
                        Text("调整前 "+d.rows.size+" 篇 → 调整后 "+proposed.size+" 篇")
                        val byPart=d.rows.associateBy {it.parts.first().id}
                        proposed.forEach {x->
                            val originals=x.parts.mapNotNull {byPart[it.id]}
                            if(originals.singleOrNull()!=x)YCard {
                                originals.forEach { Caption(it.title+" · "+it.space+" / "+it.group) }
                                Text("→ "+x.title+" · "+x.space+" / "+x.group)
                            }
                        }
                        PrimaryButton("应用到预览"){w.changeRows(proposed);go("预览")}
                    }
                    TextButton({back()}){Text("放弃调整")}
                }
                "段落"->d.rows.getOrNull(idx)?.let { SmartEdit(s,d,idx){go("预览")} }
                "确认入库"->SmartScroll {
                    val rows=d.rows.filter {it.ready()}
                    val known=s.spaces.collectAsState().value.map {it.name.lowercase()}
                    val new=rows.map {it.space.trim()}.distinctBy {it.lowercase()}.filterNot {it.lowercase() in known}
                    Text("保存 "+rows.size+" 篇 · 新建 "+new.size+" 个空间",style=MaterialTheme.typography.titleLarge)
                    if(new.isNotEmpty())Caption("新建 "+new.joinToString("、"))
                    rows.groupingBy {it.space+" / "+it.group.ifBlank {"未分组"}}.eachCount().forEach { (name,n)->Text("$name · $n 篇") }
                    Caption("未选或跳过 "+(d.rows.size-rows.size)+" 篇 · 排除 "+d.pages.count { it.exclude }+" 页")
                    if(d.warnings.isNotEmpty())Warn(d.warnings.joinToString("\n"))
                    if(rows.any {it.issues.isNotEmpty() || it.similar.isNotBlank()})Warn("存在待检查的内容，请核实后保存。")
                    if(rows.any {it.repair})Warn("将为选中的旧文章修复排版，保留原版本。旧版翻译及批改仍在原版本。")
                    if(rows.any {it.existing.isNotBlank() || it.action in listOf("新版本","关联")})
                        Warn("本批包含已有文章调整。保留文章 ID，撤销批次仅处理新建文章。")
                    PrimaryButton("确认保存到书架",Modifier.fillMaxWidth(),enabled=rows.isNotEmpty()){w.save()}
                    TextButton({back()}){Text("返回校对")}
                }
                "历史"->{
                    if(d.saved) {
                        Caption(d.message)
                        d.rows.filter {it.ready() && it.existing.isNotBlank()}.forEach {row->
                            TextButton({open(row.existing)}){Text("查看已整理文章 · "+row.title)}
                        }
                    }
                    val batches=articles.filter { !it.sourceInfo?.batch.isNullOrBlank() }.groupBy {it.sourceInfo!!.batch}
                    if(batches.isEmpty() && !d.saved)Caption("还没有智能导入的新文章")
                    LazyColumn(Modifier.weight(1f)){
                        batches.forEach { (id,items)->
                            item { Row(verticalAlignment=Alignment.CenterVertically){
                                Text(java.time.Instant.ofEpochMilli(items.first().createdAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()+" · "+items.size+" 篇",Modifier.weight(1f))
                                TextButton({undoId=id;from="历史";go("撤销批次")}){Text("撤销本批")}
                            }}
                            items(items.sortedBy {it.sourceInfo?.order},key={it.id}){ a->
                                TextButton({open(a.id)}){Text(s.spaceName(a.spaceId)+" · "+a.title)}
                            }
                        }
                    }
                }
                "撤销批次"->SmartScroll {
                    Text("仅将本批未学习的新文章移入回收站。已读文章、已有文章修改及空间保留，可在回收站恢复。")
                    PrimaryButton("确认撤销"){w.undoBatch(undoId)}
                    TextButton({back()}){Text("取消")}
                }
            }
        }
    }
}

@Composable private fun SmartSources(s:AppState,d:SmartDraft,go:(String)->Unit,run:(Boolean)->Unit,classic:()->Unit){
    val w=s.organizer
    val ctx=LocalContext.current
    val docs=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){ if(it.isNotEmpty())w.importUris(it) }
    val gallery=rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()){if(it.isNotEmpty())w.importUris(it)}
    val tree=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()){if(it!=null)w.importUris(listOf(it),true)}
    var photo by rememberSaveable {mutableStateOf("")}
    val camera=rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()){if(it)w.importUris(listOf(Uri.parse(photo)))}
    var mode by remember {mutableStateOf("")}
    var input by remember {mutableStateOf("")}
    var title by remember {mutableStateOf("")}
    val pending=d.pages.count {it.pending}
    val p=d.prefs
    val selected=d.pages.filterNot {it.exclude}
    val chars=selected.sumOf {it.raw.length}
    val count=remember(d.pages,p.cloud,p.mode,p.joinPhotos){if(p.cloud && p.mode!="仅提取文字")SmartRules.chunks(d).size+pending else 0}
    val used=remember(d.pages){d.pages.distinctBy {it.file}.sumOf {runCatching {w.files.file(it.file).length()}.getOrDefault(0L)}}
    var extra by rememberSaveable {mutableStateOf(false)}
    var adding by rememberSaveable {mutableStateOf(false)}
    var instruct by rememberSaveable {mutableStateOf(false)}
    SmartScroll {
        if(d.pages.isEmpty() || adding){
            YCard(emphasized=true){
                Text("选择资料",style=MaterialTheme.typography.titleLarge)
                Caption("可多选。先在手机上读取，确认后才会发送给识别服务。")
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    SecondaryButton("拍照导入",Modifier.weight(1f)){
                    runCatching {
                        val dir=java.io.File(ctx.cacheDir,"smart-camera").apply {mkdirs()}
                        val uri=androidx.core.content.FileProvider.getUriForFile(ctx,ctx.packageName+".smartcamera",java.io.File.createTempFile("page",".jpg",dir))
                        photo=uri.toString();camera.launch(uri)
                    }.onFailure {w.notice.value="无法打开相机，请从相册多选"}
                    }
                    SecondaryButton("从相册选",Modifier.weight(1f)){gallery.launch("image/*")}
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    SecondaryButton("选择文件",Modifier.weight(1f)){docs.launch(arrayOf("*/*"))}
                    SecondaryButton("粘贴文字",Modifier.weight(1f)){mode=if(mode=="粘贴文字")"" else "粘贴文字"}
                }
                Caption("支持照片、PDF、Word（DOCX）和纯文本")
            }
        }
        if(mode.isNotEmpty()){
            if(mode=="粘贴文字")SmartInput(title,"资料名称"){title=it}
            SmartInput(input,if(mode=="网页链接")"网页链接" else "英文正文",6){input=it}
            if(mode=="网页链接")Caption("会向配置的网页服务发送网址")
            PrimaryButton("添加资料",Modifier.fillMaxWidth(),enabled=input.isNotBlank()){
                if(mode=="网页链接")w.web(input) else w.paste(title,input)
                adding=false
            }
        }
        if(d.pages.isNotEmpty()){
            YCard(emphasized=true){
                val names=selected.distinctBy {it.file}.map {it.name}
                Text(names.take(2).joinToString("、"),style=MaterialTheme.typography.titleMedium,maxLines=3)
                Caption(""+names.size+" 份 · 已选 "+selected.size+" 页")
                val kind=remember(d.pages){
                    val sample=selected.take(4).joinToString(" "){it.name+" "+it.raw.take(900)}
                    when {
                        Regex("四级|六级|真题|试卷|Passage (One|Two)|Questions? [0-9]",RegexOption.IGNORE_CASE).containsMatchIn(sample)->"英语试卷"
                        Regex("Unit [0-9]|Lesson [0-9]",RegexOption.IGNORE_CASE).containsMatchIn(sample)->"教材"
                        pending>0->"图片或扫描件"
                        else->"阅读资料"
                    }
                }
                Text("初步判断为"+kind)
                Caption(if(pending>0)"需识别 $pending 页图片，再合并断句、整理文章。" else "自动合并断行、整理文章，先预览再保存。")
                Caption("存入位置 · "+p.space.ifBlank {"自动匹配或新建空间"})
                if(d.pages.any {it.error.isNotBlank()})Warn("有页面识别失败，可重试或查看原页。")
                Row {
                    TextButton({go("页面")}){Text("查看原页")}
                    TextButton({adding=!adding;mode=""}){Text(if(adding)"收起" else "继续添加")}
                }
            }
            if(instruct || p.prompt.isNotBlank())SmartInput(p.prompt,"告诉 AI 怎么整理",4){
                w.edit(d.copy(prefs=p.copy(prompt=it.take(2500),cloud=true,mode="自定义")))}
            else TextButton({instruct=true}){Text("＋ 写下整理要求（可选）")}
            Caption(if(p.cloud && p.mode!="仅提取文字")"使用 AI 整理，发送前会请你确认。" else "使用本地规则整理文字")
            if(d.rows.isNotEmpty())PrimaryButton("返回预览",Modifier.fillMaxWidth()){go("预览")}
            PrimaryButton(if(d.rows.isEmpty())"开始整理" else "重新整理",Modifier.fillMaxWidth(),enabled=selected.isNotEmpty()){run(false)}
        }
        d.warnings.forEach {Warn(it)}
        Row {
            TextButton({extra=!extra}){Text(if(extra)"收起设置" else "更多设置")}
            TextButton({go("历史")}){Text("导入记录")}
        }
        if(extra){
            YCard {
                Text("其他来源",style=MaterialTheme.typography.titleMedium)
                SmartStrip {
                    TextButton({tree.launch(null)}){Text("文件夹")}
                    TextButton({mode="网页链接";input=""}){Text("网页链接")}
                    TextButton({go("书架")}){Text("整理已有文章")}
                }
                TextButton(classic){Text("使用旧版导入")}
                Text("整理方式",style=MaterialTheme.typography.titleMedium)
                SmartChoices(SmartRules.modes,p.mode){w.edit(d.copy(prefs=p.copy(mode=it)))}
                if(p.mode!="仅提取文字")SmartToggle("使用 AI 分析文章结构",p.cloud){w.edit(d.copy(prefs=p.copy(cloud=it)))}
                TextButton({go("设置")}){Text("空间、模板、AI 与费用")}
                if(d.pages.isNotEmpty()){
                    Caption("原文件 "+(used/1048576)+" MB · 可用 "+w.free+" MB · $chars 字符")
                    Caption("预计识别 $pending 页，分析约 $count 批，附加模型按篇另计")
                    Caption("已请求 "+d.calls+" 次 · 估算 "+("%.3f".format(d.cost))+" 元")
                    SecondaryButton("先试少量内容",Modifier.fillMaxWidth()){run(true)}
                }
            }
        }
    }
}

@Composable internal fun SmartLibrary(articles:List<Article>,initial:Set<String> = emptySet(),take:(Set<String>)->Unit){
    var picked by remember(initial) {mutableStateOf(initial)}
    var query by remember {mutableStateOf("")}
    val options=articles.filterNot {it.isDemo}.filter {it.title.contains(query,true)}
    Column(Modifier.fillMaxSize()){
        Caption("默认只整理分类。在预览中可选择修复旧文章断句，保留原版本。")
        SmartInput(query,"搜索已有文章"){query=it}
        TextButton({picked=options.map {it.id}.toSet()}){Text("全选搜索结果")}
        LazyColumn(Modifier.weight(1f)){
            items(options,key={it.id}) {a->
                SmartToggle(a.title,a.id in picked){picked=if(it)picked+a.id else picked-a.id}
            }
        }
        PrimaryButton("加入 "+picked.size+" 篇",Modifier.fillMaxWidth(),enabled=picked.isNotEmpty()){take(picked)}
    }
}

@Composable private fun SmartOptions(s:AppState,d:SmartDraft){
    val w=s.organizer
    val p=d.prefs
    fun set(x:ImportPrefs){w.edit(d.copy(prefs=x))}
    val spaces by s.spaces.collectAsState()
    SmartInput(p.space,"存入指定空间，留空自动规划"){set(p.copy(space=it.take(20)))}
    SmartChoices(listOf("自动")+spaces.map {it.name},p.space.ifBlank {"自动"}){set(p.copy(space=if(it=="自动")"" else it))}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){allowed->
        set(p.copy(notifyDone=allowed))
        if(!allowed)w.notice.value="未开启通知，仍可在任务中查看进度"
    }
    SmartToggle("整理结束时通知我",p.notifyDone){
        if(it && android.os.Build.VERSION.SDK_INT>=33)permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        else set(p.copy(notifyDone=it))
    }
    SmartToggle("连续图片按一份资料分析",p.joinPhotos){set(p.copy(joinPhotos=it))}
    Text("整理模板",style=MaterialTheme.typography.titleMedium)
    var name by remember {mutableStateOf("")}
    val all=SmartRules.presets+p.templates
    SmartChoices(all.keys.toList(),all.entries.find {it.value==p.prompt}?.key.orEmpty()){
        set(p.copy(prompt=all.getValue(it),mode="自定义",cloud=true))
    }
    SmartInput(p.prompt,"自定义要求（AI 分析时使用）",5){set(p.copy(prompt=it.take(2500)))}
    SmartInput(name,"另存为模板"){name=it.take(24)}
    SmartStrip {
        TextButton({set(p.copy(templates=p.templates+(name to p.prompt)));name=""},enabled=name.isNotBlank() && p.prompt.isNotBlank() && name !in SmartRules.presets){Text("保存模板")}
        TextButton({set(p.copy(templates=p.templates.filterValues {it!=p.prompt}))},enabled=p.prompt in p.templates.values){Text("移除此自定义模板")}
        TextButton({set(p.copy(prompt=""))}){Text("清空要求")}
    }
    SectionTitle("服务与并发")
    Caption("OCR · "+w.ocrLabel()+"。在设置的文档解析中更换。")
    SmartToggle("启用 AI 整理",p.cloud){set(p.copy(cloud=it))}
    if(p.cloud){
        val choices=s.aiBook.providers.flatMap { provider->provider.models.map { (provider.id+"|"+it) to (provider.name+" · "+it) } }
        @Composable fun choose(label:String,k:String,change:(String)->Unit){
            Text(label)
            SmartStrip {
                YChip(if(label=="结构分析")"通用文本" else if(label=="可选摘要")"关闭" else "沿用分析结果",k.isEmpty()){change("")}
                choices.forEach { (id,n)->YChip(n,k==id){change(id)} }
            }
        }
        choose("结构分析",p.model){set(p.copy(model=it))}
        choose("可选摘要",p.summary){set(p.copy(summary=it))}
        choose("分类整理",p.classify){set(p.copy(classify=it))}
        choose("难度评估",p.difficulty){set(p.copy(difficulty=it))}
        choose("文字纠错建议",p.correct){set(p.copy(correct=it))}
        Caption("另选模型时会按篇增加请求，每篇取前 6000 字。纠错只给出建议。")
    }
    @Composable fun number(label:String,n:Int,values:IntRange,update:(Int)->Unit){
        Text(label)
        SmartChoices(values.map { it.toString() },n.toString()){update(it.toInt())}
    }
    number("本任务总并发",p.global,1..8){set(p.copy(global=it))}
    number("OCR 并发（受文档设置限制）",p.slots,1..3){set(p.copy(slots=it))}
    number("结构分析并发",p.analyzeSlots,1..8){set(p.copy(analyzeSlots=it))}
    number("分类与校对并发",p.classifySlots,1..8){set(p.copy(classifySlots=it))}
    number("临时网络错误重试",p.retries,0..3){set(p.copy(retries=it))}
    SectionTitle("本批预算")
    Caption("按一次识别或分析任务计数，含重试。服务商内部请求、Token 单价和实际账单可能不同。")
    SmartInput(if(p.budget>0)p.budget.toString() else "","调用次数上限，留空不限"){set(p.copy(budget=it.filter(Char::isDigit).take(6).toIntOrNull() ?: 0))}
    fun valid(t:String)=t.isEmpty() || Regex("[0-9]{1,7}([.][0-9]{0,6})?").matches(t)
    SmartInput(p.pagePrice,"每页 OCR 估价（元）"){if(valid(it))set(p.copy(pagePrice=it))}
    SmartInput(p.aiPrice,"每次分析估价（元）"){if(valid(it))set(p.copy(aiPrice=it))}
    SmartInput(p.costLimit,"估算金额上限（元），留空不限"){if(valid(it))set(p.copy(costLimit=it))}
}

@Composable private fun ColumnScope.SmartPages(w:SmartOrganizer,d:SmartDraft,list:LazyListState,edit:(Int)->Unit){
    var failed by remember {mutableStateOf(false)}
    val pages=d.pages
    fun replace(x:List<SmartPage>){w.edit(d.copy(pages=x,rows=emptyList()))}
    fun move(i:Int,j:Int){val xs=pages.toMutableList();xs.add(j,xs.removeAt(i));replace(xs)}
    if(pages.isEmpty()){Caption("请在资料页添加文档或图片。");return}
    Caption("共 "+pages.size+" 页 · "+pages.count { it.pending }+" 页待识别。改变页面会清空分篇预览，识别结果仍保留。")
    SmartStrip {
        YChip("只看失败",failed){failed=!failed}
        TextButton({replace(pages.sortedWith(compareBy<SmartPage>{Regex("[0-9]+").replace(it.name.lowercase()){n->n.value.padStart(15,'0')}}.thenBy{it.number}))}){Text("按名称")}
        TextButton({replace(pages.sortedBy {it.stamp})}){Text("按拍摄或修改时间")}
        TextButton({replace(pages.map {it.copy(exclude=false)})}){Text("全部保留")}
        TextButton({replace(pages.map {it.copy(exclude=true)})}){Text("全部排除")}
    }
    LazyColumn(Modifier.weight(1f),state=list,verticalArrangement=Arrangement.spacedBy(8.dp)){
        items(pages.indices.filter { !failed || pages[it].error.isNotBlank() },key={pages[it].id}) { i->
            val x=pages[i]
            YCard(padding=12.dp){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(!x.exclude,{v->replace(pages.toMutableList().apply {set(i,x.copy(exclude=!v))})})
                    Column(Modifier.weight(1f)){
                        Text(x.source,maxLines=2)
                        Caption(when {x.exclude->"排除";x.pending->"待 OCR";x.selected->"已识别";else->"本地文本"})
                    }
                    if(x.image || x.scan)SmartPicture(w,x,66)
                }
                if(x.warning.isNotBlank())Caption(x.warning)
                if(x.error.isNotBlank())Warn(x.error)
                if(x.raw.isNotBlank())Text(x.raw.take(130),maxLines=2)
                SmartStrip {
                    TextButton({edit(i)}){Text("校对")}
                    TextButton({move(i,i-1)},enabled=i>0){Text("上移")}
                    TextButton({move(i,i+1)},enabled=i<pages.lastIndex){Text("下移")}
                    TextButton({replace(pages.filterIndexed { j,_->i!=j })}){Text("移除")}
                }
            }
        }
    }
}
@Composable private fun SmartPicture(w:SmartOrganizer,p:SmartPage,size:Int){
    val bitmap by produceState<android.graphics.Bitmap?>(null,p.file,p.number,p.rotation,p.crop,size){
        value=withContext(Dispatchers.IO){runCatching { w.files.bitmap(p,if(size<100)200 else 1400) }.getOrNull()}
    }
    bitmap?.let { Image(it.asImageBitmap(),"原始页",if(size<100)Modifier.size(size.dp) else Modifier.fillMaxWidth().heightIn(max=size.dp)) }
}
@Composable private fun SmartPageEdit(w:SmartOrganizer,p:SmartPage,save:(SmartPage)->Unit){
    var x by remember(p.id){mutableStateOf(p)}
    var raw by remember(p.id){mutableStateOf(p.raw.ifBlank {p.text})}
    SmartScroll {
        Text(x.source)
        if(p.image || p.scan || p.name.endsWith(".pdf",true)){
            SmartPicture(w,x,400)
            SmartStrip {
                TextButton({x=x.copy(rotation=(x.rotation+90)%360,result=null,selected=true);raw=""}){Text("旋转 90°")}
                TextButton({x=x.copy(crop=(x.crop+5)%25,result=null,selected=true);raw=""}){Text("上下裁剪 "+x.crop+"%")}
                TextButton({x=p;raw=p.raw}){Text("还原")}
            }
            SmartToggle("发送本页图像做 OCR",x.selected){x=x.copy(selected=it);raw=if(it)x.result.orEmpty() else p.text}
            if(x.selected)TextButton({x=x.copy(result=null,error="");raw=""}){Text("清除本页结果，下一次重新识别")}
        }
        if(p.articleId.isEmpty())SmartInput(raw,"校对文字，待 OCR 的页面可留空",14){raw=it}
        else Text(p.text)
        PrimaryButton("保存页面",enabled=x.selected || raw.isNotBlank()){
            val prior=if(raw.isNotBlank() && raw!=x.raw)x.beforeEdit ?: x.raw.takeIf {it.isNotBlank()} else x.beforeEdit
            save(if(x.selected)x.copy(result=raw.takeIf {it.isNotBlank()},error="",beforeEdit=prior) else x.copy(text=raw,error="",beforeEdit=prior))
        }
    }
}

@Composable private fun ColumnScope.SmartPreview(s:AppState,d:SmartDraft,list:LazyListState,edit:(Int)->Unit,save:()->Unit,again:(Int)->Unit,adjust:()->Unit){
    val w=s.organizer
    val rows=d.rows
    if(rows.isEmpty()){Caption("添加资料并完成整理后，可在这里核对分篇与空间。");return}
    var filter by remember {mutableStateOf("全部")}
    fun update(i:Int,x:Outline){w.changeRows(rows.toMutableList().apply{set(i,x)})}
    fun merge(i:Int){
        val a=rows[i];val b=rows[i+1]
        w.changeRows(rows.take(i)+a.copy(abstractText="",parts=a.parts+b.parts,issues=(a.issues+b.issues).distinct())+rows.drop(i+2))
    }
    val n=rows.count {it.ready()}
    val errors=rows.count {it.issues.isNotEmpty()}
    val dup=rows.count {it.duplicate.isNotEmpty() || it.similar.isNotEmpty()}
    Caption("共 "+rows.size+" 篇 · 待检查 $errors · 重复或相似 $dup")
    var adjusting by rememberSaveable {mutableStateOf(false)}
    if(adjusting){
    SmartChoices(listOf("全部","待检查","重复","按空间"),filter){filter=it}
    SmartStrip {
        if(d.prefs.cloud)TextButton(adjust){Text("AI 调整")}
        TextButton({w.reverse(false)}){Text("撤销")}
        TextButton({w.reverse(true)}){Text("恢复")}
        TextButton({w.changeRows(rows)}){Text("重新查重")}
        TextButton({w.changeRows(rows.map {it.copy(include=true)})}){Text("全选")}
        TextButton({w.changeRows(rows.map {it.copy(include=false)})}){Text("清空选择")}
    }
    }
    val indices=when(if(adjusting)filter else "全部"){
        "待检查"->rows.indices.filter {rows[it].issues.isNotEmpty()}
        "重复"->rows.indices.filter {rows[it].duplicate.isNotEmpty() || rows[it].similar.isNotEmpty()}
        "按空间"->rows.indices.sortedWith(compareBy<Int>{rows[it].space}.thenBy { rows[it].group })
        else->rows.indices.toList()
    }
    LazyColumn(Modifier.weight(1f),state=list,verticalArrangement=Arrangement.spacedBy(10.dp)){
        items(indices,key={it}){i->
            val x=rows[i]
            YCard(padding=14.dp){
                Row(verticalAlignment=Alignment.CenterVertically){
                    if(adjusting)Checkbox(x.include,{update(i,x.copy(include=it))})
                    Text(""+(i+1)+" · "+x.title,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                }
                Caption(listOf(x.space,x.group,x.topic,"Lv."+x.grade).filter {it.isNotBlank()}.joinToString(" / "))
                Caption(x.parts.map {it.page}.distinct().take(3).joinToString("、"))
                if(!x.include)Caption("这篇不会导入")
                if(x.existing.isNotBlank())SmartToggle("修复旧文章断句并保留原版本",x.repair){update(i,x.copy(repair=it))}
                val paragraphs=remember(x){if(x.existing.isNotBlank() && !x.repair)x.parts.map {it.text} else x.paragraphs()}
                var full by rememberSaveable {mutableStateOf(false)}
                val excerpt=remember(paragraphs){paragraphs.take(2).joinToString("\n\n").take(450)}
                Text(excerpt,style=MaterialTheme.typography.bodyLarge,modifier=Modifier.padding(vertical=10.dp))
                TextButton({full=true}){Text("阅读全文 · "+paragraphs.size+" 段")}
                if(full)androidx.compose.ui.window.Dialog(onDismissRequest={full=false}){
                    Surface(color=LocalYejian.current.bg,contentColor=LocalYejian.current.text,shape=MaterialTheme.shapes.large){
                        Column(Modifier.fillMaxWidth().fillMaxHeight(.88f).padding(16.dp)){
                            Text(x.title,style=MaterialTheme.typography.titleMedium)
                            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(14.dp)){
                                items(paragraphs){paragraph->Text(paragraph,style=MaterialTheme.typography.bodyLarge)}
                            }
                            TextButton({full=false}){Text("返回预览")}
                        }
                    }
                }
                x.issues.forEach {Warn(it)}
                val id=x.duplicate.ifBlank {x.similar}
                if(id.isNotBlank()){
                    val old=s.article(id)
                    val prior=old ?: s.trash.value.firstOrNull {it.id==id}
                    val match=prior?.title ?: "本批第 "+id.removePrefix("@")+" 篇"
                    Warn((if(x.duplicate.isBlank())"近似，请对照 " else "相同正文 ")+match+if(prior!=null && old==null)"（回收站）" else "")
                    var diff by remember(x){mutableStateOf(false)}
                    TextButton({diff=!diff}){Text(if(diff)"收起对照" else "对照原文")}
                    if(diff){
                        val source=prior?.current?.fullText ?: id.removePrefix("@").toIntOrNull()?.let { rows.getOrNull(it-1)?.paragraphs()?.joinToString("\n") }
                        Text("已有内容\n"+source.orEmpty().take(4200))
                        Text("待导入内容\n"+x.paragraphs().joinToString("\n").take(4200))
                    }
                    if(x.duplicate.isNotBlank()){
                        val actions=if(old==null)listOf("跳过","另存") else listOf("跳过","另存","关联","新版本")
                        SmartChoices(actions,x.action){action->
                            update(i,x.copy(action=action,space=if(action=="关联" && old!=null)s.spaceName(old.spaceId) else x.space))
                        }
                        if(x.action=="关联")Caption("在编辑中填写同空间分组名，复用已有文章。")
                    }
                }
                if(adjusting)SmartStrip {
                    TextButton({edit(i)}){Text("编辑分篇")}
                    if(x.existing.isBlank()){
                        if(i>0 && rows[i-1].existing.isBlank())TextButton({merge(i-1)}){Text("并入上篇")}
                        if(i<rows.lastIndex && rows[i+1].existing.isBlank())TextButton({merge(i)}){Text("合并下篇")}
                        TextButton({again(i)}){Text("重新分析")}
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        SecondaryButton(if(adjusting)"完成调整" else "调整内容",Modifier.weight(1f)){adjusting=!adjusting}
        PrimaryButton("确认导入 $n 篇",Modifier.weight(1.35f),enabled=n>0){save()}
    }
}

@Composable private fun SmartEdit(s:AppState,d:SmartDraft,i:Int,done:()->Unit){
    val w=s.organizer
    val x=d.rows[i]
    val locked=x.existing.isNotBlank()
    var row by remember {mutableStateOf(x)}
    val parts=row.parts
    var image by remember {mutableStateOf("")}
    var target by remember {mutableStateOf(-1)}
    fun finish(out:List<Outline>){
        w.changeRows(out);done()
    }
    fun replace(index:Int,a:Part){row=row.copy(abstractText="",parts=parts.toMutableList().apply {set(index,a)})}
    fun split(index:Int){
        val other=row.copy(abstractText="",parts=parts.drop(index),title=parts[index].text.take(65),issues=emptyList(),duplicate="",similar="",action="跳过")
        finish(d.rows.take(i)+row.copy(abstractText="",parts=parts.take(index))+other+d.rows.drop(i+1))
    }
    fun shift(index:Int,offset:Int){
        val xs=parts.toMutableList()
        xs.add(index+offset,xs.removeAt(index))
        row=row.copy(parts=xs)
    }
    fun transfer(dst:Int){
        val list=d.rows.toMutableList()
        list[i]=row.copy(abstractText="",parts=parts.filterIndexed {j,_->j!=target})
        val into=list[dst]
        list[dst]=into.copy(abstractText="",parts=if(dst<i)into.parts+parts[target] else listOf(parts[target])+into.parts)
        finish(list)
    }
    Column(Modifier.fillMaxSize()){
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
            item {
                if(!locked)SmartInput(row.title,"标题"){row=row.copy(title=it)}
                SmartInput(row.space,"空间"){row=row.copy(space=it.take(20))}
                SmartChoices(s.spaces.collectAsState().value.map {it.name},row.space){row=row.copy(space=it)}
                SmartInput(row.group,"分组（可留空）"){row=row.copy(group=it.take(60))}
                SmartInput(row.topic,"主题"){row=row.copy(topic=it.take(60))}
                SmartChoices((1..5).map {"Lv.$it"},"Lv."+row.grade){row=row.copy(grade=it.last().digitToInt())}
                Caption("所有段落均保留。只有正文进入阅读区，其余内容可在「原始资料」中展开。")
            }
            if(!locked)itemsIndexed(parts,key={_,b->b.id}){j,b->
                YCard(padding=12.dp){
                    val src=d.pages.firstOrNull { b.id.startsWith(it.id+"-") }
                    TextButton({image=if(image==b.id)"" else b.id}){Text(b.page+" · 对照")}
                    if(image==b.id){
                        if(src!=null && (src.scan || src.image || src.name.endsWith(".pdf",true)))SmartPicture(w,src,400)
                        Text(b.original)
                        TextButton({replace(j,b.copy(text=b.original))}){Text("还原原文")}
                    }
                    SmartChoices(SmartRules.types,b.kind){replace(j,b.copy(kind=it))}
                    if(j>0 && b.kind=="正文")SmartChoices(listOf("自动","接上段","分段"),b.boundary){replace(j,b.copy(boundary=it))}
                    ReadingFlow.suspect(b.text)?.let { suspect->
                        Warn("疑似识别错误 · "+suspect.value+"，请先对照原文")
                        TextButton({replace(j,b.copy(text=b.text.replaceRange(suspect.range,suspect.groupValues[1])))}){Text("改为 "+suspect.groupValues[1])}
                    }
                    SmartInput(b.text,"原文块 "+(j+1),8){replace(j,b.copy(text=it))}
                    SmartStrip {
                        TextButton({split(j)},enabled=j>0){Text("从此拆分")}
                        TextButton({shift(j,-1)},enabled=j>0){Text("上移")}
                        TextButton({shift(j,1)},enabled=j<parts.lastIndex){Text("下移")}
                        if(parts.size>1)TextButton({target=if(target==j)-1 else j}){Text("移到其他篇")}
                    }
                    if(target==j)SmartStrip {
                        d.rows.forEachIndexed {k,a->if(k!=i && a.existing.isBlank())TextButton({transfer(k)}){Text("第 "+(k+1)+" 篇")}}
                    }
                }
            }
        }
        PrimaryButton("应用修改",Modifier.fillMaxWidth(),enabled=row.title.isNotBlank() && row.space.isNotBlank()){
            val refreshed=row.issues.filterNot {it.startsWith("有单词混入") || it.startsWith("有段落可能") || it.startsWith("引号或括号")}+ReadingFlow.warnings(row.paragraphs())
            finish(d.rows.toMutableList().apply {set(i,row.copy(issues=refreshed.distinct()))})
        }
    }
}

@Composable internal fun SourcePanel(a:Article){
    val data=a.sourceInfo ?: return
    var visible by remember(a.id){mutableStateOf(false)}
    var tab by remember(a.id){mutableStateOf("")}
    TextButton({visible=!visible}){Text(if(visible)"收起原始资料" else "原始资料 · "+data.group.ifBlank {data.topic})}
    if(visible){
        YCard {
            Text(data.topic+" · Lv."+data.difficulty+"（估算）")
            Caption(data.pages.joinToString("、"))
            val choices=data.attachments.keys.toList()+if(data.original.isNotBlank())listOf("识别原文") else emptyList()
            SmartChoices(choices,tab){tab=if(it==tab)"" else it}
            if(tab.isNotEmpty()){
                val t=if(tab=="识别原文")data.original else data.attachments[tab].orEmpty()
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(t,Modifier.heightIn(max=330.dp).verticalScroll(rememberScrollState()))
                }
            }
        }
    }
}
