package app.yejian.english.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.domain.srs.QueueKind
import app.yejian.english.domain.text.PasteImporter
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.ReadingPrefs

enum class Top(val zh: String) { TODAY("今天"), ARTICLES("文章"), VOCAB("词库"), SETTINGS("设置") }

@Composable
fun AppRoot(state: AppState) {
    var top by rememberSaveable { mutableStateOf(Top.TODAY) }
    var openArticle by rememberSaveable { mutableStateOf<String?>(null) }
    var importing by rememberSaveable { mutableStateOf(false) }
    val c = LocalYejian.current
    val art = openArticle?.let { id -> state.articles.collectAsState().value.firstOrNull { it.id == id } }
    if (art != null) { ArticleScreen(state, art) { openArticle = null }; return }
    if (importing) { ImportScreen(state, onCancel = { importing = false }) { importing = false; openArticle = it }; return }
    Scaffold(containerColor = c.bg, bottomBar = {
        NavigationBar(containerColor = c.bg, tonalElevation = 0.dp) {
            Top.entries.forEach { t ->
                val icon = when (t) { Top.TODAY -> Icons.Default.Home; Top.ARTICLES -> Icons.AutoMirrored.Filled.List; Top.VOCAB -> Icons.Default.Star; Top.SETTINGS -> Icons.Default.Settings }
                NavigationBarItem(selected = top == t, onClick = { top = t }, icon = { Icon(icon, null) }, label = { Text(t.zh) },
                    colors = NavigationBarItemDefaults.colors(indicatorColor = c.selection, selectedIconColor = c.text, selectedTextColor = c.text, unselectedIconColor = c.text2, unselectedTextColor = c.text2))
            }
        }
    }) { pad ->
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
            val edge = edgePadding(maxWidth)
            val wide = maxWidth >= 600.dp
            Box(Modifier.fillMaxSize().padding(horizontal = edge).let { if (wide) it.widthIn(max = 760.dp) else it }) {
                when (top) {
                    Top.TODAY -> TodayScreen(state, onImport = { importing = true }, onOpen = { openArticle = it })
                    Top.ARTICLES -> ArticlesScreen(state, onImport = { importing = true }, onOpen = { openArticle = it })
                    Top.VOCAB -> BanksScreen(state)
                    Top.SETTINGS -> SettingsScreen(state)
                }
            }
        }
    }
}

@Composable fun PageTitle(t: String) { Text(t, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 24.dp, bottom = 12.dp).semantics { heading() }) }

@Composable
fun ImportScreen(state: AppState, onCancel: () -> Unit, onDone: (String) -> Unit) {
    var raw by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var undoClean by rememberSaveable { mutableStateOf(false) }
    val c = LocalYejian.current
    val draft = remember(raw, title, undoClean) { PasteImporter.prepare(raw, title)?.let { if (undoClean) it.undoCleaning() else it } }
    Column(Modifier.fillMaxSize().background(c.bg).systemBarsPadding().imePadding().padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            IconButton(onCancel, Modifier.size(48.dp)) { Icon(Icons.Default.Close, "取消导入") }
            Text("导入文章", style = MaterialTheme.typography.titleMedium)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            val step = if (draft == null) 1 else 2
            listOf("① 选择来源", "② 预览与校对", "③ 确认入库").forEachIndexed { i, l -> Pill(l, if (i + 1 <= step) Tone.STRONG else Tone.OUTLINE) }
        }
        Caption("粘贴英文，或选择 PDF（文字层直接提取，扫描页走 OCR）/ Word；文件导入会先进入对照校对。", Modifier.padding(top = 6.dp))
        DocumentImportSection(state) { t, paras -> if (title.isBlank()) title = t; raw = paras.joinToString("\n\n") }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(title, { title = it }, label = { Text("标题（可改）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(raw, { raw = it }, label = { Text("英文正文") }, modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp))
        if (draft != null) {
            Caption("${draft.paragraphs.size} 段 · 标题：${draft.title}", Modifier.padding(top = 8.dp))
            if (draft.cleanedChanges > 0 || undoClean) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Caption(if (undoClean) "已撤销空格清理" else "已清理 ${draft.cleanedChanges} 处异常空格")
                TextButton({ undoClean = !undoClean }) { Text(if (undoClean) "重新清理" else "撤销", color = c.text) }
            }
        } else if (raw.isNotEmpty()) Warn("内容为空白，不会入库")
        Spacer(Modifier.height(16.dp))
        var dup by remember { mutableStateOf<String?>(null) }
        PrimaryButton("导入并开始阅读", Modifier.fillMaxWidth(), enabled = draft != null) { draft?.let { d ->
            val existing = state.articles.value.associate { it.id to app.yejian.english.domain.importer.DuplicateDetector.fingerprint(it.current.paragraphs.map { p -> p.segments.joinToString(" ") { s -> s.text } }) }
            val hit = app.yejian.english.domain.importer.DuplicateDetector.find(existing, app.yejian.english.domain.text.PasteImporter.splitParagraphs(d.paragraphs.joinToString("\n\n")).flatMap { listOf(it) })
            if (hit != null) dup = hit else onDone(state.importArticle(d).id) } }
        dup?.let { id -> AlertDialog({ dup = null }, containerColor = c.surface, title = { Text("这篇文章已导入过") }, text = { Text("继续阅读已有文章、更新为其新版本，或另存为新文章？") },
            confirmButton = { Column {
                TextButton({ dup = null; onDone(id) }) { Text("继续已有", color = c.text) }
                TextButton({ dup = null; val a = state.article(id)!!; val nv = app.yejian.english.domain.article.ArticleFactory.create(a.id, a.title, draft!!.paragraphs, a.isDemo, a.createdAt).current.copy(versionNo = a.current.versionNo + 1)
                    state.updateArticle(a.copy(versions = a.versions + nv)); onDone(id) }) { Text("更新为新版本", color = c.text) }
                TextButton({ dup = null; onDone(state.importArticle(draft!!).id) }) { Text("另存为新文章", color = c.text) } } },
            dismissButton = { TextButton({ dup = null }) { Text("取消", color = c.text2) } }) }
    }
}

@Composable
fun VocabScreen(state: AppState) {
    val v by state.cardsVersion.collectAsState()
    val cards = remember(v) { state.book.cards.values.toList() }
    LazyColumn {
        item { PageTitle("词库"); Caption("我的卡片 ${cards.size} 张 · 考试词库（CET-4/6、TEM-4/8）待接入授权数据"); Spacer(Modifier.height(8.dp)) }
        items(cards, key = { it.id }) { card ->
            val s = state.scheduler.state(card.id)
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Text(card.point.headword + "  ·  " + card.point.pos, style = MaterialTheme.typography.titleMedium)
                Caption(card.senseZh + " · " + (if (card.mode.name == "SPELL") "拼写" else "理解") + " · " + (if (s.isNew) "新卡" else "已学 ${s.reps} 次") + " · 出处 ${card.occurrences.size}")
            }
            Hairline()
        }
    }
}

@Composable
fun ReadingPrefsEditor(p: ReadingPrefs, onChange: (ReadingPrefs) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(p.serif, { onChange(p.copy(serif = true)) }, { Text("衬线") }, Modifier.heightIn(min = 48.dp))
        FilterChip(!p.serif, { onChange(p.copy(serif = false)) }, { Text("无衬线") }, Modifier.heightIn(min = 48.dp))
    }
    Text("字号 ${p.sizeSp}sp", style = MaterialTheme.typography.bodyMedium)
    Slider(p.sizeSp.toFloat(), { onChange(p.copy(sizeSp = it.toInt())) }, valueRange = 16f..32f, steps = 15)
    Text("行距 ${"%.2f".format(p.lineHeight)}", style = MaterialTheme.typography.bodyMedium)
    Slider(p.lineHeight, { onChange(p.copy(lineHeight = (it * 20).toInt() / 20f)) }, valueRange = 1.3f..2.0f)
}
