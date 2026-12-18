package app.yejian.english.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.yejian.english.*
import app.yejian.english.ui.theme.LocalYejian
import java.time.*
import java.time.format.DateTimeFormatter

private fun stamp(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))

@Composable
internal fun StudyWindow(state: AppState, initial: StudySource? = null, articleId: String? = null, close: () -> Unit) {
    val log = state.study
    val articles by state.articles.collectAsState()
    val c = LocalYejian.current
    var selected by rememberSaveable { mutableStateOf(initial?.let { kotlinx.serialization.json.Json.encodeToString(StudySource.serializer(),it) }) }
    val current = remember(selected) { selected?.let { kotlinx.serialization.json.Json.decodeFromString(StudySource.serializer(),it) } }
    var showIndex by rememberSaveable { mutableStateOf(initial == null) }
    var query by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<StudySource?>(null) }
    val fromList = initial == null
    val indexScroll = rememberLazyListState()
    fun back() {
        if (fromList && !showIndex) showIndex = true
        else if (!fromList && showIndex) showIndex = false
        else close()
    }
    val source = current?.takeUnless { showIndex }
    val article = articles.firstOrNull { it.id == source?.articleId }
    Dialog(::back,properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler { back() }
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().imePadding(),contentAlignment = Alignment.Center) {
            val wide = maxWidth >= 600.dp && maxHeight >= 480.dp
            val compact = maxHeight < 440.dp
            Surface(modifier = Modifier.padding(if (wide) 22.dp else 0.dp).widthIn(max = 700.dp).heightIn(max = 1040.dp).fillMaxSize(),
                color = c.surface,contentColor = c.text,shape = RoundedCornerShape(if (wide) 26.dp else 0.dp)) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp,vertical = if (compact) 0.dp else 6.dp),verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回") }
                        Column(Modifier.weight(1f)) {
                            Text(if (source == null) "AI 学习记录" else "AI 精读",fontWeight = FontWeight.Bold,fontSize = 18.sp)
                            if (!compact) Text(if (source == null) "保存在本机 · 可离线查看" else article?.title.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,color = c.text2,maxLines = 1,overflow = TextOverflow.Ellipsis)
                        }
                        if (source != null) {
                            IconButton({ showIndex = true }) { StudyClock() }
                            if (!log.threads[source].isNullOrEmpty()) IconButton({ deleting = source },enabled = source !in log.pending) { Icon(Icons.Default.Delete,"删除本句对话") }
                        } else TextButton(close) { Text("关闭") }
                    }
                    HorizontalDivider(color = c.line)
                    if (source == null) {
                        val titles = remember(articles) { articles.associateBy { it.id } }
                        val rows = log.threads.entries.filter { (s,turns) ->
                            val a = titles[s.articleId]
                            s.validIn(a) && (articleId == null || articleId == s.articleId) &&
                            (query.isBlank() || a!!.title.contains(query.trim(),true) || s.sentence.contains(query.trim(),true) ||
                                turns.any { it.question.contains(query.trim(),true) || it.answer.contains(query.trim(),true) })
                        }.sortedByDescending { it.value.last().time }
                        Column(Modifier.padding(horizontal = 18.dp)) {
                            Spacer(Modifier.height(12.dp))
                            ShelfSearchField(query,{ query = it }, "搜索文章、原句或问答")
                            if (rows.isEmpty()) Caption(if (query.isBlank()) "还没有精读记录。打开文章，点「逐句精读」后翻译或提问，回答就会保存在这里。" else "没有找到匹配的记录。",Modifier.padding(vertical = 24.dp))
                            LazyColumn(state = indexScroll) {
                                items(rows) { (s,turns) ->
                                    Column(Modifier.fillMaxWidth().clickable {
                                        selected = kotlinx.serialization.json.Json.encodeToString(StudySource.serializer(),s)
                                        showIndex = false
                                    }.padding(vertical = 16.dp)) {
                                        Text(titles[s.articleId]?.title.orEmpty(),maxLines=1,overflow=TextOverflow.Ellipsis,color=c.text2,style=MaterialTheme.typography.labelMedium)
                                        Text(s.sentence,Modifier.padding(vertical=6.dp),maxLines=2,overflow=TextOverflow.Ellipsis,fontSize=17.sp,fontWeight=FontWeight.Medium)
                                        Caption("${turns.size} 条回答  ·  " + stamp(turns.last().time) + if (s.version != titles[s.articleId]?.current?.versionNo) "  ·  旧版原句" else "")
                                    }
                                    HorizontalDivider(color=c.line)
                                }
                            }
                        }
                    } else if (source.validIn(article)) key(source) { Conversation(state,source,compact) }
                    else Caption("文章已移出书架。请先从回收站恢复。")
                }
            }
        }
        deleting?.let { s ->
            AlertDialog({ deleting = null },title = { Text("删除本句对话？") },
                text = { Text("本机保存的这句译文、提问和回答将一起删除。文章和闪卡会保留。") },
                confirmButton = { TextButton({ log.clear(s); deleting = null }) { Text("删除",color = c.danger) } },
                dismissButton = { TextButton({ deleting = null }) { Text("取消") } })
        }
    }
}

@Composable
private fun ColumnScope.Conversation(state: AppState, source: StudySource, compact: Boolean) {
    val c = LocalYejian.current
    val log = state.study
    val turns = log.threads[source].orEmpty()
    val pending = log.pending[source]
    val draft = log.drafts[source].orEmpty()
    val list = rememberLazyListState()
    var context by rememberSaveable { mutableStateOf(true) }
    val model = state.aiBook.resolved(app.yejian.english.ai.config.AiUse.TEXT).model
    val hasContext = turns.any { !it.translation }
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf("") }
    fun send(q: String) {
        if (pending != null || q.isBlank()) return
        if (!state.gameTextConfigured()) { log.errors[source] = "请在设置中配置通用文本模型。"; return }
        if (!state.online) { log.errors[source] = "当前离线，已保留你的问题。"; return }
        log.send(source,q,context)
    }
    LaunchedEffect(turns.size, pending) {
        if (pending != null) list.scrollToItem(turns.size+1)
        else if (turns.size > 1) list.scrollToItem(turns.size)
        else list.scrollToItem(0)
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=list,contentPadding=PaddingValues(horizontal=20.dp,vertical=18.dp)) {
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.bgAlt).padding(16.dp)) {
                Text("原句",style=MaterialTheme.typography.labelMedium,color=c.text2)
                SelectionContainer { Text(source.sentence,Modifier.padding(top=6.dp),fontFamily=FontFamily.Serif,fontSize=19.sp,lineHeight=29.sp) }
            }
            if (turns.isEmpty() && pending == null) {
                SectionTitle("想先了解什么？")
                listOf("讲解整句" to ANALYZE,"找出主谓宾" to "请找出句子主干，逐项解释。","举个相似的例子" to "请仿照这个句式举例并说明用法。").forEach { (label,q) ->
                    TextButton({ send(q) }) { Text(label) }
                }
                Caption("点击上方问题直接发送，也可以在下方输入。")
            }
        }
        items(turns,key={it.id}) { turn ->
            UserQuestion(turn.question)
            Row(verticalAlignment=Alignment.CenterVertically, modifier=Modifier.padding(top=12.dp,bottom=4.dp)) {
                Text("页间 AI",fontWeight=FontWeight.Bold,color=c.text2,fontSize=14.sp)
                Spacer(Modifier.width(10.dp))
                Text(stamp(turn.time),style=MaterialTheme.typography.labelSmall,color=c.text2)
                Spacer(Modifier.weight(1f))
                TextButton({ clipboard.setText(AnnotatedString(turn.answer)); copied = turn.id }) { Text(if (copied == turn.id) "已复制" else "复制") }
            }
            StudyAnswer(turn.answer)
        }
        if (pending != null) item {
            UserQuestion(pending)
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=12.dp))
            Caption("正在处理，返回后可以从原句查看。")
        }
    }
    HorizontalDivider(color=c.line)
    Column(Modifier.padding(horizontal=14.dp,vertical=6.dp)) {
        log.errors[source]?.let { Text(it,color=c.danger,style=MaterialTheme.typography.bodySmall) }
        if (!compact) Row(verticalAlignment = Alignment.CenterVertically) {
            if (hasContext) Checkbox(context,{context=it},enabled=pending == null)
            Text(if (hasContext) "附带本句最近 3 轮问答" else "原句与问题将发送给 AI",style=MaterialTheme.typography.bodySmall,color=c.text2)
        }
        Row(verticalAlignment=Alignment.Bottom) {
            OutlinedTextField(draft,{ log.drafts[source]=it },Modifier.weight(1f),enabled=pending==null,shape=RoundedCornerShape(22.dp),
                placeholder={Text(if (turns.isEmpty()) "问问这句话…" else "继续追问…")},maxLines=if (compact) 1 else 4,colors=yFieldColors())
            Spacer(Modifier.width(8.dp))
            FilledIconButton({send(draft)},Modifier.padding(bottom=4.dp).size(48.dp),enabled=draft.isNotBlank() && pending==null,
                colors=IconButtonDefaults.filledIconButtonColors(containerColor=c.hero,contentColor=c.onHero)) {
                Icon(Icons.Default.Send,"发送问题")
            }
        }
        if (!compact) Text((model.ifBlank { "通用文本模型" })+" · 可能收费 · 对话保存到本机",style=MaterialTheme.typography.labelSmall,
            color=c.text2,modifier=Modifier.padding(top=6.dp),maxLines=2,overflow=TextOverflow.Ellipsis)
    }
}

@Composable
private fun UserQuestion(question: String) {
    val c = LocalYejian.current
    Row(Modifier.fillMaxWidth().padding(start=32.dp,top=22.dp),horizontalArrangement=Arrangement.End) {
        Text(question,Modifier.clip(RoundedCornerShape(20.dp,20.dp,5.dp,20.dp)).background(c.sageSoft).padding(horizontal=16.dp,vertical=11.dp),
            color=c.text,style=MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun StudyClock() {
    val ink = LocalYejian.current.text
    Canvas(Modifier.size(22.dp).semantics { contentDescription = "AI 学习记录" }) {
        val radius = size.minDimension * 0.41f
        val stroke = 1.8.dp.toPx()
        drawCircle(ink,radius,style=androidx.compose.ui.graphics.drawscope.Stroke(stroke))
        drawLine(ink,center,center.copy(y=center.y-radius*0.66f),stroke)
        drawLine(ink,center,center.copy(x=center.x+radius*0.46f,y=center.y+radius*0.29f),stroke)
    }
}
