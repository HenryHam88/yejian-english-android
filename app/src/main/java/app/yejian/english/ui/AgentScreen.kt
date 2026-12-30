package app.yejian.english.ui

import android.net.Uri
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material3.*
import androidx.compose.ui.res.painterResource
import app.yejian.english.R
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import app.yejian.english.*
import app.yejian.english.ai.*
import app.yejian.english.domain.importer.*
import app.yejian.english.ui.theme.LocalYejian
import java.io.File

@Composable internal fun AgentEntrySheet(close:()->Unit,pick:(String)->Unit){
    BackHandler {close()}
    val c=LocalYejian.current
    Surface(Modifier.fillMaxSize(),color=c.bg,contentColor=c.text){
        Box(Modifier.fillMaxSize().systemBarsPadding().padding(20.dp),contentAlignment=Alignment.BottomCenter){
            Column(verticalArrangement=Arrangement.spacedBy(14.dp)){
                Text("导入文章",style=MaterialTheme.typography.headlineMedium)
                YCard(emphasized=true){
                    Text("发资料，说说你想怎么整理。",style=MaterialTheme.typography.titleMedium)
                    Caption("可一次导入多份试卷、图片和答案，也可以整理书架。")
                    Spacer(Modifier.height(14.dp))
                    PrimaryButton("AI 对话导入",Modifier.fillMaxWidth()){pick("对话")}
                }
                SecondaryButton("普通导入",Modifier.fillMaxWidth()){pick("普通")}
                TextButton(close,Modifier.fillMaxWidth()){Text("取消")}
            }
        }
    }
}

@Composable private fun AgentScroll(content:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom=24.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
}

@Composable internal fun AgentScreen(s:AppState,target:String,close:()->Unit,openShelf:(String)->Unit={close()},openSettings:()->Unit={close()},open:(String)->Unit){
    val w=s.sessions
    val d by w.current.collectAsState()
    val busy by w.busy.collectAsState()
    val alert by w.alert.collectAsState()
    val rooms by s.spaces.collectAsState()
    val articles by s.articles.collectAsState()
    val aiVersion by s.aiVersion.collectAsState()
    val ctx=LocalContext.current
    val c=LocalYejian.current
    val idle=busy.isBlank()
    val g=d.grant
    val dest=rooms.find {it.id==g.destination}?.name?:if(g.destination.isBlank())"新空间" else "目标失效"
    val plan=d.plan
    val modelConfigured = aiVersion >= 0 && w.isModelConfigured()
    val hasMaterials = d.pages.any { !it.exclude } || g.readable.isNotEmpty() || plan != null || d.focus.isNotBlank()
    var tab by rememberSaveable(d.id){mutableStateOf("")}
    var only by rememberSaveable {mutableStateOf("")}
    var item by rememberSaveable {mutableStateOf("")}
    var input by remember {mutableStateOf("")}
    var photo by rememberSaveable {mutableStateOf("")}
    var retry by remember {mutableStateOf(false)}
    var pasteOffer by remember(d.id){mutableStateOf(false)}
    val inputFocus = remember { FocusRequester() }
    val notification=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){w.edit(d.copy(notify=it))}
    val documents=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){if(it.isNotEmpty())w.attach(it)}
    val folder by w.pendingFolder.collectAsState()
    val tree=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()){if(it!=null)w.previewFolder(it)}
    LaunchedEffect(folder){if(folder.isNotEmpty())tab="选择文件"}
    val camera=rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()){if(it)w.attach(listOf(Uri.parse(photo)))}
    LaunchedEffect(Unit){w.start(target)}
    fun back(){when(tab){""->close();"核对文章","确认写入"->tab="整理结果";"校对"->tab="资料";else->tab=""}}
    fun addSource(option:String){
        tab=""
        runCatching {
            when(option){
                "文档"->documents.launch(arrayOf("*/*"))
                "相册"->documents.launch(arrayOf("image/*"))
                "文件夹"->tree.launch(null)
                "拍照"->{
                    val dir=File(ctx.cacheDir,"smart-camera").apply {mkdirs()}
                    val uri=androidx.core.content.FileProvider.getUriForFile(ctx,ctx.packageName+".smartcamera",File.createTempFile("page",".jpg",dir))
                    photo=uri.toString();camera.launch(uri)
                }
                else->{input="";tab=option}
            }
        }.onFailure {w.alert.value="无法打开，请检查系统应用和权限"}
    }
    BackHandler {back()}
    Surface(Modifier.fillMaxSize(),color=c.bg,contentColor=c.text){
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal=16.dp)){
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment=Alignment.CenterVertically){
                IconActionButton(Icons.AutoMirrored.Filled.ArrowBack, "返回") { back() }
                Text(if(tab=="资料")"已添加的资料" else tab.ifEmpty {"AI 对话导入"}, Modifier.weight(1f).padding(start = 4.dp),
                    style=MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium))
                if(tab==""){
                    IconButton({w.refresh();tab="历史"}) {
                        Icon(painterResource(R.drawable.paper_history), "历史", Modifier.size(22.dp), tint = c.text)
                    }
                    IconActionButton(Icons.Default.MoreVert, "设置") { tab="设置" }
                }
            }
            val shownAlert = alert.ifBlank { if (d.pending.isNotBlank()) d.lastError else "" }
            if (tab != "" && shownAlert.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(12.dp)).background(c.dangerSoft).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(shownAlert, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = c.danger)
                    Text("关闭", style = MaterialTheme.typography.labelMedium, color = c.danger,
                        modifier = Modifier.clickable { w.alert.value = ""; if (d.lastError.isNotEmpty()) w.edit(d.copy(lastError = "")) }.padding(start = 8.dp))
                }
            }
            if (tab != "" && !idle) {
                LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape), color = c.primary, trackColor = c.track)
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Caption(busy, Modifier.weight(1f))
                    if (busy !in listOf("写入中", "撤销中", "切换中")) TextButton({ w.pause() }) { Text("暂停") }
                }
            }
            when(tab){
                ""->{
                    if (!modelConfigured) {
                        YCard {
                            Text("尚未配置 AI 模型", style = MaterialTheme.typography.titleSmall, color = c.danger)
                            Caption("请先前往「设置 → AI 模型」配置文本模型，再开始整理。")
                            TextButton({ openSettings() }, contentPadding = PaddingValues(0.dp)) { Text("去设置") }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    val list=rememberLazyListState()
                    LaunchedEffect(d.turns.size, plan?.id, d.proposedPlan, d.receipts.size, idle){val total=list.layoutInfo.totalItemsCount; if(total>0 && !list.isScrollInProgress)list.scrollToItem(total-1, 10000)}
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=list,verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(vertical=12.dp)){
                        if(d.turns.isEmpty())item{
                            Spacer(Modifier.height(18.dp))
                            Text("想整理什么资料？",style=MaterialTheme.typography.headlineSmall)
                            Spacer(Modifier.height(6.dp))
                            Caption("先添加资料，再告诉我怎么整理。")
                            Spacer(Modifier.height(18.dp))
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                listOf("拍照" to R.drawable.agent_camera,"相册" to R.drawable.agent_photo,
                                    "文档" to R.drawable.agent_document,"粘贴文字" to R.drawable.agent_paste).forEach {(name,icon)->
                                    Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(c.surface)
                                        .clickable(enabled=idle){addSource(name)}.padding(vertical=16.dp),
                                        horizontalAlignment=Alignment.CenterHorizontally){
                                        Icon(painterResource(icon),null,tint=c.primary,modifier=Modifier.size(24.dp))
                                        Spacer(Modifier.height(8.dp))
                                        Text(if(name=="粘贴文字")"粘贴" else name,style=MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                            TextButton({addSource("书架")},enabled=idle){Text("从书架选择已有文章  ›")}
                            Spacer(Modifier.height(18.dp))
                            Caption("试试这样说")
                            listOf("按套卷分篇，保留英文原标题，题解单放","把选中的文章按主题分组").forEach {q->
                                TextButton({w.edit(d.copy(draft=q))}){Text(q)}
                            }
                        }
                        val visibleTurns = d.turns.mapIndexedNotNull { idx, t ->
                            val trimmed = t.text.trim()
                            val isZeroNoise = !t.user && trimmed.startsWith("已添加 ") && trimmed.contains("重复跳过 0 页")
                            val isDupCommit = !t.user && d.receipts.isNotEmpty() && (
                                trimmed.startsWith("已存入书架") || trimmed.startsWith("草稿 ") && trimmed.contains("篇待核对")
                            )
                            if (isZeroNoise || isDupCommit) null else idx to t
                        }
                        val firstUserIdx = visibleTurns.firstOrNull { it.second.user }?.first
                        itemsIndexed(visibleTurns, key = { _, pair -> "turn-${pair.first}" }) { pos, (index, t) ->
                            if (t.user) {
                                var branchOpen by remember(index) { mutableStateOf(false) }
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                    Column(
                                        Modifier.widthIn(max = 296.dp)
                                            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp))
                                            .background(c.userBubble)
                                            .clickable(enabled = idle) { branchOpen = !branchOpen }
                                            .padding(horizontal = 15.dp, vertical = 11.dp)
                                    ) {
                                        if (d.pages.isNotEmpty() && index == firstUserIdx) {
                                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                                                Icon(painterResource(R.drawable.agent_document), null, Modifier.size(16.dp), tint = c.primary)
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    d.pages.first().name.ifBlank { "已附资料 · ${d.pages.size} 份" },
                                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                                    color = c.primary, maxLines = 1, overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        SelectionContainer { AgentMessage(t.text, collapsible = false) }
                                        if (branchOpen && idle) TextButton({ item = index.toString(); tab = "从此处分支" }, contentPadding = PaddingValues(0.dp)) {
                                            Text("编辑并新建分支", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            } else {
                                val prevAssistant = pos > 0 && !visibleTurns[pos - 1].second.user
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
                                    if (!prevAssistant) {
                                        Icon(painterResource(R.drawable.paper_mark), null, Modifier.padding(top = 3.dp, end = 10.dp).size(18.dp), tint = c.primary)
                                    } else {
                                        Spacer(Modifier.width(28.dp))
                                    }
                                    Column(Modifier.weight(1f)) {
                                        SelectionContainer { AgentMessage(t.text, collapsible = true) }
                                    }
                                }
                            }
                        }
                        if (d.turns.isNotEmpty() && !hasMaterials && d.receipts.isEmpty() && idle) item(key = "add-materials-prompt") {
                            YCard {
                                Text("请先添加要整理的资料", style = MaterialTheme.typography.titleSmall)
                                Spacer(Modifier.height(10.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("拍照" to R.drawable.agent_camera, "相册" to R.drawable.agent_photo,
                                        "文档" to R.drawable.agent_document, "粘贴文字" to R.drawable.agent_paste).forEach { (name, icon) ->
                                        Column(Modifier.weight(1f).clip(RoundedCornerShape(Radii.inner)).background(c.bgAlt)
                                            .clickable(enabled = idle) { addSource(name) }.padding(vertical = 12.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(painterResource(icon), null, tint = c.primary, modifier = Modifier.size(20.dp))
                                            Spacer(Modifier.height(6.dp))
                                            Text(if (name == "粘贴文字") "粘贴" else name, style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                                TextButton({ addSource("书架") }, enabled = idle, contentPadding = PaddingValues(0.dp)) { Text("从书架选择已有文章  ›") }
                            }
                        }
                        if (!idle) item(key = "progress-card") {
                            val stream by w.live.collectAsState()
                            val steps = listOf("读取资料", "分篇", "核对原文", "生成结果")
                            val activeStep = when {
                                busy.contains("写入") || busy.contains("生成") || busy.contains("保存") -> 3
                                busy.contains("核对") || busy.contains("正文") || busy.contains("整理") -> 2
                                busy.contains("分篇") || busy.contains("方案") || busy.contains("思考") || busy.startsWith("通读") -> 1
                                else -> 0
                            }
                            YCard {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(friendlyBusy(busy), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = c.text)
                                    if (busy !in listOf("写入中", "撤销中", "切换中")) {
                                        Text("暂停", style = MaterialTheme.typography.labelMedium, color = c.text2,
                                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { w.pause() }.padding(horizontal = 8.dp, vertical = 4.dp))
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    steps.forEachIndexed { i, label ->
                                        val done = i < activeStep
                                        val current = i == activeStep
                                        Row(Modifier.fillMaxWidth().heightIn(min = 30.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                                                when {
                                                    done -> Box(Modifier.size(20.dp).clip(CircleShape).background(c.successSoft), contentAlignment = Alignment.Center) {
                                                        Text("✓", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = c.success)
                                                    }
                                                    current -> Box(Modifier.size(20.dp).clip(CircleShape).background(if (c.isDark) c.selection else c.userBubble), contentAlignment = Alignment.Center) {
                                                        Box(Modifier.size(8.dp).clip(CircleShape).background(c.primary))
                                                    }
                                                    else -> Box(Modifier.size(18.dp).clip(CircleShape).border(1.5.dp, c.line, CircleShape))
                                                }
                                            }
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                label,
                                                Modifier.weight(1f),
                                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal),
                                                color = when {
                                                    done -> c.text
                                                    current -> c.primary
                                                    else -> c.text2
                                                }
                                            )
                                            if (current) Text("进行中", style = MaterialTheme.typography.labelSmall, color = c.primary)
                                        }
                                        if (current) {
                                            LinearProgressIndicator(
                                                Modifier.padding(start = 32.dp, end = 4.dp, bottom = 6.dp).fillMaxWidth().height(3.dp).clip(CircleShape),
                                                color = c.primary,
                                                trackColor = if (c.isDark) c.line else c.selection,
                                            )
                                        }
                                    }
                                }
                                if (stream.isNotBlank()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(stream.takeLast(140), style = MaterialTheme.typography.bodySmall, color = c.text2, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        if (shownAlert.isNotEmpty() && idle) item(key = "error-card") {
                            var showDetail by remember(shownAlert) { mutableStateOf(false) }
                            val friendlyCause = remember(shownAlert) {
                                shownAlert.replace(Regex("""[（(]?HTTP\s*\d+[）)]?"""), "").trim().ifEmpty { "模型服务暂时没有响应，请稍后重试。" }
                            }
                            YCard {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(28.dp).clip(CircleShape).background(c.dangerSoft), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.Warning, null, Modifier.size(16.dp), tint = c.danger)
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Text("整理未能完成", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(friendlyCause, style = MaterialTheme.typography.bodyMedium, color = c.text2)
                                if (friendlyCause != shownAlert) {
                                    Text(
                                        if (showDetail) "收起详情" else "查看详情",
                                        style = MaterialTheme.typography.labelSmall, color = c.text3,
                                        modifier = Modifier.clickable { showDetail = !showDetail }.padding(top = 4.dp)
                                    )
                                    if (showDetail) Caption(shownAlert, Modifier.padding(top = 2.dp))
                                }
                                Spacer(Modifier.height(14.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    PrimaryButton(if (d.pending.isNotBlank()) "继续上次任务" else "重试", Modifier.weight(1f), enabled = modelConfigured && idle) {
                                        w.alert.value = ""
                                        if (d.lastError.isNotEmpty()) w.edit(d.copy(lastError = ""))
                                        if (d.pending.isNotBlank()) {
                                            if (d.sendConfirmed && !d.refreshAll) {
                                                w.send(d.pending, true, w.services(), true)
                                            } else {
                                                retry = true; tab = "发送确认"
                                            }
                                        }
                                    }
                                    SecondaryButton("修改要求", Modifier.weight(1f)) {
                                        w.alert.value = ""
                                        if (d.lastError.isNotEmpty()) w.edit(d.copy(lastError = ""))
                                        runCatching { inputFocus.requestFocus() }
                                    }
                                }
                            }
                        }
                        if (d.proposedPlan.isNotBlank() && plan == null && idle && d.pendingPages().isNotEmpty() && shownAlert.isEmpty() && d.pending.isBlank()) item(key = "proposal-actions") {
                            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                ProposalPrimaryButton("按方案开始整理", Modifier.weight(1f), enabled = g.cloud && modelConfigured && idle) {
                                    w.alert.value = ""
                                    w.send("按方案开始整理", true, w.services(), false)
                                }
                                SecondaryButton("我想调整", Modifier.weight(1f), enabled = idle) {
                                    runCatching { inputFocus.requestFocus() }
                                }
                            }
                        }
                        if (plan != null && idle) item(key = "inline-plan") {
                            Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Default.Check, null, Modifier.size(15.dp), tint = c.success)
                                    Text("已整理 ${plan.rows.size} 篇", style = MaterialTheme.typography.labelMedium, color = c.text2)
                                }
                                YCard(padding = 16.dp) {
                                    plan.rows.forEachIndexed { idx, row ->
                                        if (idx > 0) HorizontalDivider(color = c.line.copy(alpha = 0.4f), thickness = 0.5.dp)
                                        Row(Modifier.fillMaxWidth().clickable { tab = "整理结果" }.padding(vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically) {
                                            Text("%02d".format(idx + 1),
                                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                                color = c.text3, modifier = Modifier.width(28.dp))
                                            Text(row.title.ifBlank { "未命名文章" },
                                                style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium, fontSize = 17.sp),
                                                color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = c.text3)
                                        }
                                    }
                                    HorizontalDivider(color = c.line.copy(alpha = 0.4f), thickness = 0.5.dp)
                                    Row(Modifier.fillMaxWidth().clickable { tab = "权限与空间" }.padding(top = 12.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text("存入书架", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = c.text2)
                                        Text(dest, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = c.text)
                                        Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp), tint = c.text3)
                                    }
                                }
                                PrimaryButton("查看并写入 ${plan.rows.size} 篇", Modifier.fillMaxWidth()) { tab = "整理结果" }
                            }
                        }
                        items(d.receipts.reversed(), key = { "receipt-${it.id}" }) { r ->
                            var menuOpen by remember(r.id) { mutableStateOf(false) }
                            YCard(padding = 16.dp) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(26.dp).clip(CircleShape).background(c.successSoft), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.Check, null, Modifier.size(15.dp), tint = c.success)
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Text("已存入书架 · ${r.ids.size} 篇", Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                                    if (r.note.isBlank()) {
                                        Box {
                                            IconButton({ menuOpen = true }, Modifier.size(32.dp)) {
                                                Icon(Icons.Default.MoreVert, "更多操作", Modifier.size(18.dp), tint = c.text3)
                                            }
                                            DropdownMenu(menuOpen, { menuOpen = false }, containerColor = c.surface) {
                                                DropdownMenuItem({ Text("撤销本次导入", color = c.danger) }, {
                                                    menuOpen = false; item = r.id; only = ""; tab = "撤销入库"
                                                })
                                                if (!r.merged) {
                                                    r.ids.filter { it !in r.undone }.forEach { id ->
                                                        val a = articles.find { it.id == id }
                                                        if (a != null) {
                                                            DropdownMenuItem({ Text("撤销 · ${a.title.take(18)}") }, {
                                                                menuOpen = false; item = r.id; only = id; tab = "撤销入库"
                                                            })
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                // 回执里的 id 来自数据库主键顺序，不一定是原文顺序；按来源顺序展示
                                val orderedIds = r.ids.sortedBy { id -> articles.find { it.id == id }?.sourceInfo?.order ?: Int.MAX_VALUE }
                                orderedIds.forEachIndexed { idx, id ->
                                    if (idx > 0) HorizontalDivider(color = c.line.copy(alpha = 0.35f), thickness = 0.5.dp)
                                    val a = articles.find { it.id == id }
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .then(if (a != null) Modifier.clickable { open(id) } else Modifier)
                                            .padding(vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            a?.title ?: "已移出书架",
                                            Modifier.weight(1f),
                                            style = MaterialTheme.typography.bodyLarge.copy(fontFamily = if (a != null) FontFamily.Serif else FontFamily.Default),
                                            color = if (a != null) c.text else c.text3,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                        if (a != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = c.text3)
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                PrimaryButton("去书架查看", Modifier.fillMaxWidth()) { openShelf(g.destination.ifBlank { "default" }) }
                                if (r.note.isNotBlank()) {
                                    Spacer(Modifier.height(8.dp))
                                    Caption(r.note)
                                }
                            }
                        }
                    }
                    val activePages = d.pages.count { !it.exclude }
                    if (idle && (activePages > 0 || g.readable.isNotEmpty())) {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (activePages > 0) {
                                Row(
                                    Modifier.clip(RoundedCornerShape(12.dp)).background(c.surface)
                                        .border(0.5.dp, c.line.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                                        .clickable { tab = "资料" }.padding(horizontal = 11.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(painterResource(R.drawable.agent_document), null, Modifier.size(14.dp), tint = c.primary)
                                    Spacer(Modifier.width(6.dp))
                                    Text("已添加 ${activePages} 份资料 · 查看", style = MaterialTheme.typography.labelMedium, color = c.text2)
                                }
                            }
                            if (g.readable.isNotEmpty()) {
                                Text(
                                    "已选书架 ${g.readable.size} 篇 · 查看",
                                    style = MaterialTheme.typography.labelMedium, color = c.primary,
                                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(c.bgAlt)
                                        .clickable { tab = "书架" }.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                    if (d.focus.isNotEmpty()) TextButton({ w.edit(d.copy(focus = "")) }) { Text("只改选中篇 · 取消") }
                    if (idle && pasteOffer && d.draft.length >= 100) {
                        YCard {
                            Text("检测到较长文本，是否作为待整理资料添加？", style = MaterialTheme.typography.bodyMedium)
                            SmartStrip {
                                TextButton({ pasteOffer = false; w.pasteFromDraft() }) { Text("作为资料添加") }
                                TextButton({ pasteOffer = false }) { Text("留在输入框") }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    val queued by w.queued.collectAsState()
                    val canSend = d.draft.isNotBlank() || d.pages.isNotEmpty() || g.readable.isNotEmpty() || d.focus.isNotBlank()
                    val sendEnabled = canSend && modelConfigured
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(28.dp)).background(c.bgAlt).padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton({ tab = "添加资料" }, enabled = idle) {
                            Icon(Icons.Default.Add, "添加资料", tint = c.text)
                        }
                        OutlinedTextField(
                            value = if (idle) d.draft else queued,
                            onValueChange = { next ->
                                if (idle) {
                                    val jumped = next.length - d.draft.length >= 100
                                    if (next.length >= 160 && (jumped || next.lines().size >= 3)) pasteOffer = true
                                    else if (next.length < 80) pasteOffer = false
                                    w.edit(d.copy(draft = next))
                                } else {
                                    w.queued.value = next
                                }
                            },
                            modifier = Modifier.weight(1f).focusRequester(inputFocus),
                            enabled = idle || d.pending.isNotEmpty(),
                            placeholder = {
                                Text(
                                    if (!modelConfigured) "请先配置 AI 模型"
                                    else if (plan == null) "告诉我怎么整理…" else "继续调整…",
                                    color = c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            },
                            maxLines = 4,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color.Transparent,
                                unfocusedBorderColor = Color.Transparent,
                                disabledBorderColor = Color.Transparent,
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                disabledContainerColor = Color.Transparent,
                                cursorColor = c.primary,
                                focusedTextColor = c.text,
                                unfocusedTextColor = c.text
                            )
                        )
                        if (idle) {
                            IconButton(
                                onClick = {
                                    if (!hasMaterials) {
                                        w.alert.value = "请先添加资料，再开始整理。"
                                    } else if (d.sendConfirmed && !d.refreshAll) {
                                        pasteOffer = false
                                        w.alert.value = ""
                                        w.send(d.draft, true, w.services(), false)
                                    } else {
                                        pasteOffer = false
                                        retry = false
                                        tab = "发送确认"
                                    }
                                },
                                enabled = sendEnabled,
                                modifier = Modifier.padding(end = 4.dp).size(38.dp).clip(CircleShape)
                                    .background(if (sendEnabled) c.primary else c.primary.copy(alpha = 0.35f))
                            ) {
                                Icon(painterResource(R.drawable.paper_arrow_up), "发送", tint = c.onPrimary, modifier = Modifier.size(20.dp))
                            }
                        } else {
                            TextButton({ w.supplement() }, enabled = queued.isNotBlank()) { Text("补充") }
                        }
                    }
                }
                "选择文件"->{
                    var chosen by remember(folder){mutableStateOf(folder.map {it.first}.toSet())}
                    LazyColumn(Modifier.weight(1f)){
                        items(folder){(uri,name)->SmartToggle(name,uri in chosen){chosen=if(it)chosen+uri else chosen-uri}}
                    }
                    PrimaryButton("添加 "+chosen.size+" 个文件",enabled=idle && chosen.isNotEmpty()){
                        w.attach(chosen.toList());w.pendingFolder.value=emptyList();tab=""
                    }
                }
                "添加资料"->AgentScroll{
                    Caption("可分多次添加，重复的文件会跳过")
                    listOf("拍照","相册","文档","文件夹","粘贴文字","网页链接").chunked(2).forEach {pair->
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                            pair.forEach {option->SecondaryButton(option,Modifier.weight(1f)){addSource(option)}}
                        }
                    }
                    SecondaryButton("从书架选择已有文章",Modifier.fillMaxWidth()){addSource("书架")}
                    if(d.pages.isNotEmpty())TextButton({tab="资料"}){Text("管理已添加的资料 · "+d.pages.size+" 页")}
                    Caption("支持 PDF、DOCX、TXT、Markdown 和图片。文件夹会读取子目录。")
                }
                "粘贴文字","网页链接"->AgentScroll{
                    SmartInput(input,tab,12){input=it}
                    PrimaryButton(if(tab=="网页链接")"访问并读取网页" else "添加到对话",enabled=input.isNotBlank()){
                        if(tab=="网页链接")w.web(input) else w.paste(input)
                        input="";tab=""
                    }
                }
                "书架"->SmartLibrary(articles,initial=g.readable){w.grant(addReadableGrant(g,it));tab=""}
                "资料"->LazyColumn {
                    item{
                        Caption("按当前顺序处理 · 排除页不会发送")
                        TextButton({w.edit(d.copy(pages=d.pages.map {if(it.text.isNotBlank())it.copy(selected=false) else it}))}){Text("有文字的页改用文字层")}
                    }
                    itemsIndexed(d.pages,key={_,p->p.id}){i,p->
                        YCard {
                            Text(p.source)
                            Caption(when {p.exclude->"已排除";p.pending->"待识别";p.id in d.indexed->"已处理";else->"待整理"})
                            if(p.warning.isNotBlank())Caption(p.warning)
                            Caption(p.raw.take(100))
                            SmartStrip {
                                TextButton({item=p.id;input=p.raw;tab="校对"}){Text("校对")}
                                TextButton({w.edit(d.copy(pages=d.pages.toMutableList().apply {set(i,p.copy(exclude=!p.exclude))}))}){Text(if(p.exclude)"恢复" else "排除")}
                                if(i>0)TextButton({w.edit(d.copy(pages=d.pages.toMutableList().apply {add(i-1,removeAt(i))}))}){Text("上移")}
                                if(i<d.pages.lastIndex)TextButton({w.edit(d.copy(pages=d.pages.toMutableList().apply {add(i+1,removeAt(i))}))}){Text("下移")}
                                TextButton({w.edit(d.copy(pages=d.pages-p))}){Text("移除")}
                            }
                        }
                    }
                }
                "校对"->AgentScroll{
                    val p=d.pages.firstOrNull {it.id==item}
                    if(p!=null){
                        Text(p.source);Caption(p.warning)
                        if(p.image || p.name.endsWith(".pdf",true)){
                            val image by produceState<android.graphics.Bitmap?>(null,p){
                                value=withContext(Dispatchers.IO){runCatching {w.sources().bitmap(p,1100)}.getOrNull()}
                            }
                            image?.let {Image(it.asImageBitmap(),p.source,Modifier.fillMaxWidth().heightIn(max=450.dp))}
                            fun transform(next:SmartPage){
                                input=""
                                w.edit(d.copy(pages=d.pages.map {if(it.id==p.id)next.copy(selected=true,result=null) else it}))
                            }
                            SmartStrip {
                                TextButton({transform(p.copy(rotation=(p.rotation+90)%360))}){Text("旋转 90°")}
                                TextButton({transform(p.copy(crop=(p.crop+5)%25))}){Text("上下裁切 "+p.crop+"%")}
                                if(p.text.isNotEmpty())TextButton({input=p.text}){Text("查看文字层")}
                                if(!p.result.isNullOrEmpty())TextButton({input=p.result.orEmpty()}){Text("查看 OCR")}
                            }
                        }
                        SmartInput(input,"页面文字",16){input=it}
                        PrimaryButton("采用文字",enabled=input.isNotBlank()){
                            w.edit(d.copy(pages=d.pages.map {if(it.id==item)p.copy(text=input,selected=false) else it}));back()
                        }
                        if(p.image || p.name.endsWith(".pdf",true))TextButton({
                            w.edit(d.copy(pages=d.pages.map {if(it.id==item)p.copy(selected=true,result=null) else it}));back()
                        }){Text("下次重新识别此页")}
                    }
                }
                "发送确认"->AgentScroll{
                    val label=w.services()
                    var showMore by remember {mutableStateOf(false)}
                    YCard {
                        Caption("本次要求")
                        Text(if(retry)d.pending else d.draft.ifBlank {"按原文整理，题解单放"}, style=MaterialTheme.typography.bodyLarge)
                    }
                    YCard {
                        Caption("发送内容")
                        if(d.focus.isBlank()){
                            val pages=if(d.refreshAll)d.pages.filterNot {it.exclude} else d.pendingPages()
                            if(pages.isEmpty()) Text("当前对话与已选书架文章")
                            else {
                                val pendingOcr=pages.count {it.pending}
                                Text("共 ${pages.size} 页资料" + if(pendingOcr>0) "（其中 $pendingOcr 页需 OCR 识别）" else "")
                                pages.groupBy {it.file}.values.forEach {batch->Caption(batch.first().name+" · "+batch.size+" 页")}
                            }
                            if(g.readable.isNotEmpty()) Caption("附带已选书架文章 ${g.readable.size} 篇")
                        } else {
                            Text("仅重新整理选中的 1 篇文章" + if(d.pendingPages().isNotEmpty()) "及 ${d.pendingPages().size} 页新增资料" else "")
                        }
                        Spacer(Modifier.height(6.dp))
                        Caption("存入书架 · $dest")
                        Caption("使用模型 · " + s.organizer.serviceLabel(d.model))
                        if(d.pendingPages().any {it.pending}) Caption("OCR 识别 · " + s.organizer.ocrLabel())
                    }
                    if(g.mode=="限自动") Text("无风险新增将直接存入 $dest")
                    PrimaryButton("确认发送",Modifier.fillMaxWidth(),enabled=g.cloud && modelConfigured && idle){
                        w.alert.value=""
                        w.send(if(retry)d.pending else d.draft,true,label,retry);tab=""
                    }
                    Caption("首次发送确认一次，本对话后续将直接发送。")
                    TextButton({showMore=!showMore}){Text(if(showMore)"收起更多选项" else "更多选项")}
                    if(showMore){
                        if(d.focus.isBlank() && d.indexed.isNotEmpty() && d.pages.isNotEmpty())
                            SmartToggle("重新发送全部未排除页",d.refreshAll){w.edit(d.copy(refreshAll=it))}
                        if(d.turns.any {it.user}){
                            Caption("本次沿用的历次要求")
                            d.turns.forEachIndexed {i,t->
                                if(t.user)TextButton({w.edit(d.copy(turns=d.turns.toMutableList().apply {removeAt(i)}))}){Text(t.text+" · 移除")}
                            }
                        }
                        if(d.focus.isBlank()){
                            SecondaryButton("仅本地分篇与归类",Modifier.fillMaxWidth()){
                                w.send(if(retry)d.pending else d.draft,false,label,retry);tab=""
                            }
                            Caption("本地模式只使用已有文字层，不调用 AI 模型。")
                        }
                        Caption("调用 AI 服务可能产生费用，中断后重试可能重复计费。")
                    }
                }

                "书架工具"->AgentScroll{
                    Caption("读取空间会选中该空间当前的文章。授权不自动包含未来新增文章。写入仍需核对，敏感操作另行确认。")
                    SmartToggle("允许按需读取正文",g.body){w.grant(g.copy(body=it))}
                    if(g.mode in listOf("确认","自定义")){
                        SmartToggle("更新已有文章",g.update){w.grant(g.copy(update=it))}
                        SmartToggle("仅修复断句和段落",g.repair){w.grant(g.copy(repair=it,update=g.update||it))}
                        SmartToggle("移入回收站",g.recycle){w.grant(g.copy(recycle=it,update=g.update||it))}
                        SmartToggle("合并后移除或删除空空间",g.remove){w.grant(g.copy(remove=it))}
                    }
                    rooms.forEach {r->
                        val ids=articles.filter {it.spaceId==r.id && !it.isDemo}.map {it.id}.toSet()
                        YCard {
                            Text(r.name+" · "+ids.size+" 篇")
                            SmartToggle("允许检索",r.id in g.catalog){yes->
                                w.grant(if(yes)g.copy(catalog=g.catalog+r.id,readable=g.readable+ids)
                                    else g.copy(catalog=g.catalog-r.id,readable=g.readable-ids,writable=g.writable-r.id))
                            }
                            if(r.id in g.catalog && g.mode in listOf("确认","自定义"))SmartToggle("允许作为操作目标",r.id in g.writable){
                                w.grant(g.copy(writable=if(it)g.writable+r.id else g.writable-r.id))
                            }
                        }
                    }
                    TextButton({w.grant(Grant(destination=g.destination,cloud=g.cloud));tab=""}){Text("撤销所有书架工具授权")}
                    PrimaryButton("完成"){tab=""}
                }
                "权限与空间"->AgentScroll{
                    SmartChoices(listOf("只读","确认","限自动","自定义"),g.mode){
                        w.grant(g.copy(mode=it,create=false,update=false,rename=false,until=0,repair=false,recycle=false,remove=false,writable=emptySet()))
                    }
                    Caption(when(g.mode){
                        "只读"->"只生成草稿，禁止入库"
                        "限自动"->"仅限指定空间新增无风险文章，其他操作需确认"
                        else->"保存前逐批确认，已有文章仅可调整标题、分组和归属"
                    })
                    SmartToggle("允许发送给配置的模型",g.cloud){w.grant(g.copy(cloud=it))}
                    TextButton({tab="书架工具"}){Text("书架工具与可读写空间")}
                    if(g.mode in listOf("确认","自定义")){
                        SmartToggle("允许新建空间",g.create){w.grant(g.copy(create=it,destination=if(it)"" else "default"))}
                        SmartToggle("允许移动和更新所选文章",g.update){w.grant(g.copy(update=it))}
                        if(g.destination.isNotEmpty())SmartToggle("允许改名当前目标空间",g.rename){w.grant(g.copy(rename=it))}
                    }
                    if(g.mode=="自定义" || g.mode=="限自动"){
                        Caption("每批篇数上限")
                        SmartChoices(listOf("1","5","20","100"),g.limit.toString()){w.grant(g.copy(limit=it.toInt()))}
                        TextButton({w.grant(g.copy(until=if(g.until==0L)System.currentTimeMillis()+900000L else 0))}){Text(if(g.until==0L)"改为仅授权 15 分钟" else "已限时 · 取消时限")}
                    }
                    Text("存入 · $dest")
                    var filter by remember {mutableStateOf("")}
                    SmartInput(filter,"按名称查找目标空间"){filter=it}
                    rooms.filter {it.name.contains(filter.trim(),true)}.forEach {r->
                        TextButton({w.grant(g.copy(destination=r.id,create=false,rename=false))}){
                            Text(r.name+" · "+articles.count {it.spaceId==r.id}+" 篇")
                        }
                    }
                    TextButton({tab="书架"}){Text("选择可读取的文章 · "+g.readable.size)}
                    if(g.readable.isNotEmpty() || g.catalog.isNotEmpty())TextButton({w.grant(clearReadableGrant(g))}){Text("取消书架授权")}
                    if(g.create || g.rename){
                        val destInput=if(g.create) plan?.newSpace ?: d.pendingNewSpace else plan?.renameTo ?: d.pendingRenameTo
                        SmartInput(destInput,if(g.create)"新建空间名称" else "改名为"){w.destination(it)}
                    }
                    PrimaryButton("完成",Modifier.fillMaxWidth()){back()}
                }
                "设置"->AgentScroll{
                    YCard {
                        Text("保存方式与目标书架", style = MaterialTheme.typography.titleSmall)
                        Caption((if (g.mode == "确认") "保存前确认" else g.mode) + " · 存入「$dest」")
                        TextButton({ tab = "权限与空间" }, contentPadding = PaddingValues(0.dp)) { Text("调整保存方式与目标空间") }
                    }
                    SmartToggle("新附件优先使用 OCR",d.ocr){w.edit(d.copy(ocr=it))}
                    Caption(s.organizer.ocrLabel()+" · 在应用设置中更换 OCR 服务")
                    val models=s.aiBook.providers.flatMap {p->p.models.map {p.id+"|"+it}}
                    Caption("每批上下文字符上限 · 按模型能力选择")
                    SmartChoices(listOf("8000","16000","25000","48000","80000"),d.window.toString()){w.edit(d.copy(window=it.toInt()))}
                    Text("整理模型")
                    SmartChoices(listOf("跟随设置")+models,d.model.ifBlank {"跟随设置"}){w.edit(d.copy(model=if(it=="跟随设置")"" else it,effort=""))}
                    val levels=runCatching {s.organizer.model(d.model).target.let {t->chatLevels(t.kind,t.model).map {it.id}}}.getOrDefault(emptyList())
                    Text("思考程度")
                    SmartChoices(listOf("默认")+levels,d.effort.ifBlank {"默认"}){w.edit(d.copy(effort=if(it=="默认")"" else it))}
                    if(levels.isEmpty())Caption("当前模型没有可用档位，只发送默认参数")
                    SmartToggle("增加一次 AI 复核",d.review){w.edit(d.copy(review=it))}
                    if(d.review)SmartChoices(listOf("跟随设置")+models,d.reviewer.ifBlank {"跟随设置"}){w.edit(d.copy(reviewer=if(it=="跟随设置")"" else it))}
                    var advanced by remember {mutableStateOf(false)}
                    TextButton({advanced=!advanced}){Text("分阶段模型")}
                    if(advanced)listOf("工具规划","通读","合并目录","整理","局部修正").forEach {stage->
                        Caption(stage)
                        SmartChoices(listOf("继承")+models,d.stages[stage]?:"继承"){
                            w.edit(d.copy(stages=if(it=="继承")d.stages-stage else d.stages+(stage to it)))
                        }
                    }
                    SmartToggle("后台中断后自动续跑",d.resumeAllowed){w.edit(d.copy(resumeAllowed=it))}
                    Caption("仅在无未决请求且服务未变化时继续。后台恢复只生成草稿，可能产生后续费用。")
                    SmartToggle("处理结束通知",d.notify){
                        if(it && android.os.Build.VERSION.SDK_INT>=33)notification.launch("android.permission.POST_NOTIFICATIONS")
                        else w.edit(d.copy(notify=it))
                    }
                    Caption("回复缓存保留天数 · 每次打开和任务结束时按会话清理，保留原件和未完成任务")
                    SmartChoices(listOf("1","7","30","90"),d.retentionDays.toString()){w.edit(d.copy(retentionDays=it.toInt()))}
                    Caption("文本请求 "+d.calls+" 次 · 输入输出约 "+d.chars+" 字符 · OCR "+d.scans+" 页次。实际费用以服务商为准。")
                    TextButton({tab="权限与空间"}){Text("权限与空间")}
                    TextButton({tab="资料"}){Text("查看资料")}
                    TextButton({w.clearRequests();tab=""}){Text("仅清除模型回复缓存")}
                    TextButton({tab="清理附件"}){Text("清理附件与请求缓存")}
                    TextButton({tab="删除会话"}){Text("删除本次对话")}
                }
                "清理附件","删除会话","撤销入库"->AgentScroll{
                    if(tab=="删除会话")Text("未保存草稿 "+d.plan?.rows.orEmpty().size+" 篇 · 附件 "+d.pages.size+" 页")
                    if(tab=="撤销入库" && only.isNotEmpty())Text("仅撤销所选文章 · "+(articles.find {it.id==only}?.title?:"已选文章"))
                    Text(if(tab=="撤销入库")"新增文章移到回收站，已有文章恢复原分组与标题。已学习或变动的内容会跳过，新建空间保留。" else "本地删除不可恢复。已存入书架的文章不受影响。")
                    PrimaryButton("确认"+tab){
                        when(tab){"清理附件"->w.clearCache();"删除会话"->w.switch(delete=true);else->w.undo(item,only)}
                        tab=""
                    }
                }
                "从此处分支"->AgentScroll{
                    Text("复制当前附件与此前的要求，重新编辑这条消息。原会话和已保存文章保留，分支需要重新授权。")
                    PrimaryButton("创建分支"){w.fork(item.toInt());tab=""}
                }
                "历史"->{
                    val rows by w.history.collectAsState()
                    var query by remember {mutableStateOf("")}
                    SmartInput(query,"查找对话"){query=it}
                    SmartStrip{
                        TextButton({w.switch();tab=""},enabled=idle){Text("新对话")}
                        TextButton({w.edit(d.copy(pinned=!d.pinned));tab=""}){Text(if(d.pinned)"取消置顶" else "置顶当前")}
                        TextButton({input=d.name;tab="会话名称"}){Text("重命名")}
                    }
                    LazyColumn {items(rows.filter {it.name.contains(query,true)}){r->
                        TextButton({if(d.id!=r.id)w.switch(r.id);tab=""},enabled=idle){
                            Text((if(r.pinned)"★ " else "")+r.name+" · "+if(r.bytes<1024)"不足 1 KB" else ""+r.bytes/1024+" KB")
                        }
                    }}
                }
                "会话名称"->AgentScroll{
                    SmartInput(input,"会话名称"){input=it}
                    PrimaryButton("确定",enabled=input.isNotBlank()){w.edit(d.copy(name=input.take(60)));tab=""}
                }
                "草稿版本"->AgentScroll{
                    Caption("还原只影响未入库的草稿。已保存文章不会改变。")
                    d.past.reversed().forEach {v->
                        YCard{
                            Text("第 "+v.revision+" 版 · "+v.rows.size+" 篇")
                            Caption(v.rows.joinToString(" / "){it.title}.take(220))
                            TextButton({w.edit(d.revise(v).copy(focus=""));tab="整理结果"}){Text("恢复此版本")}
                        }
                    }
                }
                "整理结果"->if(plan!=null){
                    val unverified = plan.chosen.filter { it.issues.isNotEmpty() && !it.verified }
                    val accessError = runCatching { plan.checkAccess(g, false) }.exceptionOrNull()
                    val directWrite = unverified.isEmpty() && accessError == null && !plan.dangerous && plan.chosen.isNotEmpty()
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.clip(RoundedCornerShape(10.dp)).clickable { tab = "权限与空间" }.padding(vertical = 4.dp, horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("将存入 · $dest", style = MaterialTheme.typography.bodyMedium, color = c.text2)
                            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(16.dp), tint = c.text3)
                        }
                        Spacer(Modifier.weight(1f))
                        if (d.past.isNotEmpty()) TextButton({ w.edit(d.undoDraft()) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("撤销", style = MaterialTheme.typography.labelMedium) }
                        if (d.future.isNotEmpty()) TextButton({ w.edit(d.redoDraft()) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("重做", style = MaterialTheme.typography.labelMedium) }
                        if (d.past.isNotEmpty()) TextButton({ tab = "草稿版本" }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("版本", style = MaterialTheme.typography.labelMedium) }
                    }
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                        if (unverified.isNotEmpty()) item(key = "unverified-banner") {
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.amberSoft).padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Warning, null, Modifier.size(16.dp), tint = c.amber)
                                Spacer(Modifier.width(8.dp))
                                Text("有 ${unverified.size} 篇存在待核对项，请核对后写入", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = c.amber)
                            }
                        }
                        if (d.excluded.isNotEmpty()) item(key = "excluded-summary") {
                            var showExcluded by remember { mutableStateOf(false) }
                            YCard(padding = 14.dp) {
                                Row(Modifier.fillMaxWidth().clickable { showExcluded = !showExcluded }, verticalAlignment = Alignment.CenterVertically) {
                                    Text("已排除 ${d.excluded.size} 类无关内容（不写入正文）", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = c.text2)
                                    Text(if (showExcluded) "收起" else "展开查看", color = c.primary, style = MaterialTheme.typography.labelMedium)
                                }
                                if (showExcluded) {
                                    Spacer(Modifier.height(8.dp))
                                    HorizontalDivider(color = c.line.copy(alpha = 0.4f), thickness = 0.5.dp)
                                    Spacer(Modifier.height(8.dp))
                                    d.excluded.forEach { (reason, content) ->
                                        Caption("排除原因 · $reason")
                                        SelectionContainer { Text(content, style = MaterialTheme.typography.bodySmall, color = c.text2) }
                                        Spacer(Modifier.height(6.dp))
                                    }
                                }
                            }
                        }
                        itemsIndexed(plan.rows, key = { _, row -> row.key }) { position, r ->
                            var cardMenu by remember(r.key) { mutableStateOf(false) }
                            YCard(padding = 16.dp) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        (position + 1).toString().padStart(2, '0'),
                                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                        color = c.text3
                                    )
                                    if (r.locked) {
                                        Spacer(Modifier.width(8.dp))
                                        Pill("已锁定", Tone.OUTLINE)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Switch(
                                        checked = r.include,
                                        colors = ySwitchColors(),
                                        onCheckedChange = { yes -> w.edit(d.revise(plan.copy(rows = plan.rows.map { if (it.key == r.key) r.copy(include = yes) else it }))) }
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    r.title.ifBlank { "未命名文章" },
                                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium, fontSize = 19.sp, lineHeight = 25.sp),
                                    color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth().clickable { item = r.key; tab = "核对文章" }
                                )
                                val sourceMeta = listOf(r.group, r.sources.take(2).joinToString(" · ")).filter { it.isNotBlank() }.joinToString(" · ")
                                Spacer(Modifier.height(6.dp))
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (sourceMeta.isNotBlank()) {
                                        Text(sourceMeta, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    } else {
                                        Spacer(Modifier.weight(1f))
                                    }
                                    if (r.issues.isNotEmpty()) {
                                        Pill(if (r.verified) "已核对" else "需要核对", if (r.verified) Tone.SUCCESS else Tone.AMBER)
                                    }
                                    // 提示 notes 只在下方一行显示一次，不再额外重复成标签
                                }
                                if (r.issues.isNotEmpty() && !r.verified) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(r.issues.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = c.amber)
                                } else if (r.notes.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(r.notes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    r.paragraphs.firstOrNull().orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Serif, lineHeight = 22.sp),
                                    color = c.text2, maxLines = 3, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth().clickable { item = r.key; tab = "核对文章" }
                                )
                                Spacer(Modifier.height(10.dp))
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "查看 / 编辑",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                        color = c.primary,
                                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { item = r.key; tab = "核对文章" }.padding(vertical = 6.dp, horizontal = 2.dp)
                                    )
                                    Spacer(Modifier.weight(1f))
                                    Box {
                                        IconButton({ cardMenu = true }, Modifier.size(36.dp)) {
                                            Icon(Icons.Default.MoreVert, "更多文章操作", Modifier.size(18.dp), tint = c.text3)
                                        }
                                        DropdownMenu(cardMenu, { cardMenu = false }, containerColor = c.surface) {
                                            if (!r.locked && r.existing.isBlank()) {
                                                DropdownMenuItem({ Text("只改这篇") }, { cardMenu = false; w.edit(d.copy(focus = r.key)); tab = "" })
                                            }
                                            DropdownMenuItem({ Text(if (r.locked) "解锁" else "锁定") }, {
                                                cardMenu = false
                                                w.edit(d.revise(plan.copy(rows = plan.rows.map { if (it.key == r.key) r.copy(locked = !r.locked) else it })))
                                            })
                                        }
                                    }
                                }
                            }
                        }
                    }
                    PrimaryButton(
                        if (directWrite) "写入书架 · ${plan.chosen.size} 篇" else "核对并写入 · ${plan.chosen.size} 篇",
                        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp),
                        enabled = g.mode != "只读" && idle && (plan.chosen.isNotEmpty() || plan.removeId.isNotEmpty() || plan.renameTo.isNotBlank() || plan.newSpace.isNotBlank())
                    ) {
                        if (directWrite) {
                            w.commit(); tab = ""
                        } else {
                            tab = "确认写入"
                        }
                    }
                }
                "核对文章"->plan?.rows?.find {it.key==item}?.let {r->
                    var title by remember(r.key) { mutableStateOf(r.title) }
                    var group by remember(r.key) { mutableStateOf(r.group) }
                    var body by remember(r.key) { mutableStateOf(r.paragraphs.joinToString("\n")) }
                    var verified by remember(r.key) { mutableStateOf(r.verified) }
                    var editingBody by remember(r.key) { mutableStateOf(false) }
                    var showOriginal by remember(r.key) { mutableStateOf(false) }
                    val changed = body != r.paragraphs.joinToString("\n")
                    val issues = if (changed) (r.issues + AgentDocument.verify(r.original, body) + "手动修改正文").distinct() else r.issues
                    Column(Modifier.weight(1f).fillMaxWidth()) {
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            // 标题：大号衬线直接编辑，无灰框
                            Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                                Text("标题", style = MaterialTheme.typography.labelSmall, color = c.text3)
                                Spacer(Modifier.height(4.dp))
                                BasicTextField(
                                    value = title,
                                    onValueChange = { title = it },
                                    textStyle = MaterialTheme.typography.headlineSmall.copy(
                                        fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium,
                                        fontSize = 23.sp, lineHeight = 30.sp, color = c.text
                                    ),
                                    cursorBrush = SolidColor(c.primary),
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    decorationBox = { inner ->
                                        if (title.isEmpty()) Text("输入文章标题", style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Serif, color = c.text3))
                                        inner()
                                    }
                                )
                                HorizontalDivider(color = c.line.copy(alpha = 0.6f), thickness = 0.5.dp)
                            }
                            // 分组一行选择器
                            YCard(padding = 14.dp) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("分组", style = MaterialTheme.typography.bodyMedium, color = c.text2, modifier = Modifier.width(56.dp))
                                    BasicTextField(
                                        value = group,
                                        onValueChange = { group = it },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.text, fontWeight = FontWeight.Medium),
                                        cursorBrush = SolidColor(c.primary),
                                        modifier = Modifier.weight(1f),
                                        decorationBox = { inner ->
                                            if (group.isEmpty()) Text("未分组", style = MaterialTheme.typography.bodyMedium, color = c.text3)
                                            inner()
                                        }
                                    )
                                }
                                if (r.sources.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(r.sources.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = c.text3)
                                }
                            }
                            if (issues.isNotEmpty()) {
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radii.card)).background(c.amberSoft).padding(14.dp)) {
                                    Text(issues.joinToString("\n"), style = MaterialTheme.typography.bodySmall, color = c.amber)
                                    Spacer(Modifier.height(6.dp))
                                    SmartToggle("我已核对这些差异", verified) { verified = it }
                                }
                            }
                            // 正文：接近阅读页排版，点「编辑」进入编辑态
                            YCard(padding = 16.dp) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("正文", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = c.text2)
                                    if (r.existing.isEmpty()) {
                                        Text(
                                            if (editingBody) "完成编辑" else "编辑",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                            color = c.primary,
                                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { editingBody = !editingBody }.padding(horizontal = 6.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                if (editingBody && r.existing.isEmpty()) {
                                    BasicTextField(
                                        value = body,
                                        onValueChange = { body = it; verified = false },
                                        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif, fontSize = 16.5.sp, lineHeight = 26.sp, color = c.text),
                                        cursorBrush = SolidColor(c.primary),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp)
                                    )
                                } else {
                                    SelectionContainer {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            body.lines().filter { it.isNotBlank() }.forEach { para ->
                                                Text(para, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif, fontSize = 16.5.sp, lineHeight = 26.sp), color = c.text)
                                            }
                                        }
                                    }
                                }
                            }
                            // 题目 / 答案 / 解析 等附属内容：可折叠区块
                            r.extras.forEach { (label, value) ->
                                var expanded by remember(label) { mutableStateOf(false) }
                                val count = remember(value) { value.lines().count { it.isNotBlank() } }
                                YCard(padding = 14.dp) {
                                    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically) {
                                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium), color = c.text)
                                        Text("${count} 行", style = MaterialTheme.typography.bodySmall, color = c.text3)
                                        Spacer(Modifier.width(4.dp))
                                        Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp), tint = c.text3)
                                    }
                                    if (expanded) {
                                        Spacer(Modifier.height(10.dp))
                                        HorizontalDivider(color = c.line.copy(alpha = 0.4f), thickness = 0.5.dp)
                                        Spacer(Modifier.height(10.dp))
                                        SelectionContainer { Text(value, style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp), color = c.text2) }
                                    }
                                }
                            }
                            // 原文对照：可折叠区块，差异用柔和底色标出
                            val diff = remember(r.original, body) { AgentDocument.difference(r.original, body) }
                            YCard(padding = 14.dp) {
                                Row(Modifier.fillMaxWidth().clickable { showOriginal = !showOriginal }, verticalAlignment = Alignment.CenterVertically) {
                                    Text("原文对照", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium), color = c.text)
                                    Pill(diff.take(10), if (diff.contains("一致") || diff.contains("仅排版")) Tone.NEUTRAL else Tone.AMBER)
                                    Spacer(Modifier.width(4.dp))
                                    Icon(if (showOriginal) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp), tint = c.text3)
                                }
                                if (showOriginal) {
                                    Spacer(Modifier.height(10.dp))
                                    HorizontalDivider(color = c.line.copy(alpha = 0.4f), thickness = 0.5.dp)
                                    Spacer(Modifier.height(8.dp))
                                    Caption(diff)
                                    Spacer(Modifier.height(6.dp))
                                    val bodySet = remember(body) { body.lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet() }
                                    SelectionContainer {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            r.original.lines().filter { it.isNotBlank() }.forEach { origLine ->
                                                val differs = origLine.trim() !in bodySet
                                                Text(
                                                    origLine,
                                                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Serif, lineHeight = 23.sp),
                                                    color = c.text,
                                                    modifier = if (differs) Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(c.amberSoft).padding(horizontal = 8.dp, vertical = 4.dp) else Modifier
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (!r.locked && r.existing.isEmpty()) {
                                val idx = plan.rows.indexOf(r)
                                val next = plan.rows.getOrNull(idx + 1)
                                val parts = body.lines().filter { it.isNotBlank() }
                                if (parts.size > 1) {
                                    var splitOpen by remember(r.key) { mutableStateOf(false) }
                                    var at by remember { mutableStateOf("1") }
                                    YCard(padding = 14.dp) {
                                        Row(Modifier.fillMaxWidth().clickable { splitOpen = !splitOpen }, verticalAlignment = Alignment.CenterVertically) {
                                            Text("拆分或合并文章", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = c.text2)
                                            Icon(if (splitOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp), tint = c.text3)
                                        }
                                        if (splitOpen) {
                                            Spacer(Modifier.height(10.dp))
                                            SmartInput(at, "拆分位置 · 在第几段后拆开") { at = it }
                                            val cut = at.toIntOrNull() ?: 0
                                            TextButton({
                                                val (a, b) = AgentDocument.splitProposal(r, title, group, parts, cut)
                                                w.edit(d.revise(plan.copy(rows = plan.rows.take(idx) + listOf(a, b) + plan.rows.drop(idx + 1)))); back()
                                            }, enabled = cut in 1 until parts.size) { Text("拆成两篇，题解暂留首篇") }
                                            if (next != null && !next.locked && next.existing.isEmpty()) {
                                                TextButton({
                                                    val combined = r.copy(
                                                        title = title, group = group, paragraphs = parts + next.paragraphs,
                                                        original = r.original + "\n" + next.original, refs = r.refs + next.refs, sources = (r.sources + next.sources).distinct(),
                                                        extras = (r.extras.keys + next.extras.keys).associateWith { k -> listOfNotNull(r.extras[k], next.extras[k]).joinToString("\n") },
                                                        issues = r.issues + next.issues + "请核对合并处", verified = false
                                                    )
                                                    w.edit(d.revise(plan.copy(rows = plan.rows.take(idx) + combined + plan.rows.drop(idx + 2)))); back()
                                                }) { Text("与下一篇合并 · " + next.title) }
                                            }
                                        }
                                    }
                                } else if (next != null && !next.locked && next.existing.isEmpty()) {
                                    TextButton({
                                        val combined = r.copy(
                                            title = title, group = group, paragraphs = parts + next.paragraphs,
                                            original = r.original + "\n" + next.original, refs = r.refs + next.refs, sources = (r.sources + next.sources).distinct(),
                                            extras = (r.extras.keys + next.extras.keys).associateWith { k -> listOfNotNull(r.extras[k], next.extras[k]).joinToString("\n") },
                                            issues = r.issues + next.issues + "请核对合并处", verified = false
                                        )
                                        w.edit(d.revise(plan.copy(rows = plan.rows.take(idx) + combined + plan.rows.drop(idx + 2)))); back()
                                    }) { Text("与下一篇合并 · " + next.title) }
                                }
                            }
                        }
                        PrimaryButton("保存修改", Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), enabled = title.isNotBlank() && body.isNotBlank()) {
                            val row = r.copy(title = title, group = group, paragraphs = body.lines().filter { it.isNotBlank() }, verified = verified, issues = issues)
                            w.edit(d.revise(plan.copy(rows = plan.rows.map { if (it.key == item) row else it }))); back()
                        }
                    }
                }
                "敏感操作"->if(plan!=null)AgentScroll{
                    Text("再次确认以下操作",style=MaterialTheme.typography.titleLarge)
                    if(plan.removeId.isNotEmpty())Text("移除空间 · "+rooms.find {it.id==plan.removeId}?.name,color=c.danger)
                    plan.chosen.filter {it.action!="update"}.forEach {p->Text((if(p.action=="trash")"移入回收站 · " else "生成断句修复版本 · ")+p.title)}
                    Caption("目标 · "+rooms.find {it.id==plan.targetId}?.name.orEmpty()+plan.newSpace+" · 共 "+plan.chosen.size+" 篇")
                    PrimaryButton("确认执行本批操作",enabled=idle && item==plan.id){w.commit(item);tab=""}
                }
                "确认写入"->if(plan!=null){
                    val unverified = plan.chosen.filter { it.issues.isNotEmpty() && !it.verified }
                    val error = runCatching { plan.checkAccess(g, false) }.exceptionOrNull()
                    Column(Modifier.weight(1f).fillMaxWidth()) {
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            val targetName = rooms.find { it.id == plan.targetId }?.name ?: plan.newSpace.ifBlank { "默认书架" }
                            Text("目标书架 · $targetName", style = MaterialTheme.typography.titleMedium)
                            if(plan.removeId.isNotEmpty())Text("移除空间 · "+rooms.find {it.id==plan.removeId}?.name,color=c.danger)
                            if(plan.newSpace.isNotBlank())Text("新建空间 · "+plan.newSpace)
                            if(plan.renameTo.isNotBlank())Text("空间改名为 "+plan.renameTo)
                            if (unverified.isNotEmpty()) {
                                YCard {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Default.Warning, null, Modifier.size(16.dp), tint = c.amber)
                                        Text("以下 ${unverified.size} 篇需要核对后才能写入", style = MaterialTheme.typography.titleSmall, color = c.amber)
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    unverified.forEach { r ->
                                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text(r.title.ifBlank { "未命名文章" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                                Caption(r.issues.joinToString("；"))
                                            }
                                            TextButton({ item = r.key; tab = "核对文章" }) { Text("查看") }
                                        }
                                    }
                                }
                            }
                            plan.chosen.filterNot { it in unverified }.forEach { r ->
                                if(r.existing.isNotBlank()){
                                    val original=articles.find {it.id==r.existing}
                                    Caption("原位置 · "+rooms.find {it.id==original?.spaceId}?.name+" / "+original?.sourceInfo?.group.orEmpty()+" / "+original?.title)
                                    if(r.action=="trash")Text("移入回收站",color=c.danger)
                                    if(r.action=="repair")Text("修复断句 · 保留旧版本")
                                }
                                Text(r.title + if (r.group.isNotBlank()) " · ${r.group}" else "")
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (unverified.isNotEmpty()) {
                            SecondaryButton("全部标记已核对", Modifier.fillMaxWidth()) {
                                w.edit(d.revise(plan.copy(rows = plan.rows.map {
                                    if (it.include && it.issues.isNotEmpty()) it.copy(verified = true) else it
                                })))
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        if(error!=null && unverified.isEmpty())Text(error.message.orEmpty(),color=c.danger)
                        if (unverified.isNotEmpty()) Text("还有 ${unverified.size} 篇待核对，全部核对后才能写入。", Modifier.fillMaxWidth().padding(bottom = 6.dp), style = MaterialTheme.typography.bodyMedium, color = c.text2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        ConfirmWriteButton("确认写入书架", Modifier.fillMaxWidth().padding(bottom = 8.dp), enabled = error == null && idle) { if (plan.dangerous) { item = plan.id; tab = "敏感操作" } else { w.commit(); tab = "" } }
                    }
                }
            }
        }
    }
}

/** 进度卡状态文案：把内部阶段名换成用户能懂的说法，不显示请求次数。 */
internal fun friendlyBusy(busy: String): String {
    val b = busy.trim()
    if (b.isEmpty()) return "正在整理…"
    val stage = b.substringBefore(" · ").removeSuffix("·修正").trim()
    val retry = b.contains("重试")
    val text = when (stage) {
        "方案建议", "工具规划" -> "正在了解资料，准备整理方案"
        "通读" -> "正在通读资料，找出文章分界"
        "整理" -> "正在整理正文与题目"
        "复核" -> "正在对照原文核对"
        "局部修正" -> "正在按你的要求调整"
        "识别中" -> "正在识别图片文字" + b.substringAfter("识别中", "").replace(" · ", "，")
        "整理中" -> "正在准备整理"
        "写入中" -> "正在写入书架"
        "撤销中" -> "正在撤销"
        "切换中" -> "正在切换会话"
        "读取附件", "读取网页" -> "正在读取资料"
        "检查文件夹" -> "正在检查文件夹"
        "清理中" -> "正在清理"
        else -> if (b.contains("次请求")) "正在整理" else b.substringBefore(" · 第 ")
    }
    val base = if (text.endsWith("…")) text else "$text…"
    return if (retry && stage != "识别中") base.removeSuffix("…") + "，网络不太稳定，正在重试…" else base
}

/** 方案主按钮：浅蓝实心，浅色与深色、各状态下保持一致。 */
@Composable
private fun ProposalPrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalYejian.current
    val bg = if (c.isDark) c.hero else Color(0xFFD8EAFF)
    val fg = if (c.isDark) c.onHero else Color(0xFF0B3D78)
    Box(
        modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(999.dp)).background(bg)
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) fg else fg.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

/** 确认写入按钮：不可用时保留可读的文字与底色，并用说明文字指出还差什么。 */
@Composable
private fun ConfirmWriteButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalYejian.current
    val bg = if (enabled) c.hero else if (c.isDark) c.raised else Color(0xFFE9EDF2)
    val fg = if (enabled) c.onHero else c.text2
    val border = if (enabled) Color.Transparent else c.line
    Box(
        modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(999.dp)).background(bg).border(1.dp, border, RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = fg, style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}
