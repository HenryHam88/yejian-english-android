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
fun TodayScreen(state: AppState, onImport: () -> Unit, onOpen: (String) -> Unit) {
    var stats by remember { mutableStateOf(false) }
    if (stats) { StatsScreen(state) { stats = false }; return }
    val articles by state.articles.collectAsState()
    val v by state.cardsVersion.collectAsState()
    val real = articles.filter { !it.isDemo }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        PageTitle("今天")
        if (real.isEmpty()) {
            Text("从一篇文章开始。", style = MaterialTheme.typography.bodyLarge)
            Caption("粘贴一篇你想读懂的英文，读、记、译、练都围绕它展开。")
            Spacer(Modifier.height(20.dp))
            PrimaryButton("导入第一篇", Modifier.fillMaxWidth(), onClick = onImport)
            Spacer(Modifier.height(12.dp))
            QuietButton("先体验示例短文", Modifier.fillMaxWidth()) { onOpen(state.openDemo().id) }
            Caption("示例内容不计入正式学习统计。", Modifier.padding(top = 8.dp))
        } else {
            val now = System.currentTimeMillis()
            val due = remember(v) { state.scheduler.queue(QueueKind.DUE_TODAY, state.book.cards.values.filter { !it.isDemo }.map { it.id }, emptySet(), now, now + 86_400_000L).size }
            Text("今日到期 $due 张", style = MaterialTheme.typography.titleMedium)
            Caption("正式复习 ${state.events.formalReviewCount()} 次 · 首次独立答对 ${state.events.firstIndependentCorrect()} 项")
            QuietButton("学习小结", Modifier.fillMaxWidth()) { stats = true }
            SectionTitle("继续阅读")
            real.take(3).forEach { a -> ArticleRow(a.title, "${a.current.segments.size} 句 · 第 ${a.current.versionNo} 版") { onOpen(a.id) } }
            Spacer(Modifier.height(16.dp)); QuietButton("导入新文章", Modifier.fillMaxWidth(), onClick = onImport)
        }
    }
}

@Composable fun ArticleRow(title: String, sub: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium); Caption(sub)
    }
    Hairline()
}

@Composable
fun ArticlesScreen(state: AppState, onImport: () -> Unit, onOpen: (String) -> Unit) {
    val articles by state.articles.collectAsState()
    LazyColumn {
        item { Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { PageTitle("文章"); Spacer(Modifier.weight(1f)); IconButton(onImport, Modifier.size(48.dp)) { Icon(Icons.Default.Add, "导入文章") } } }
        if (articles.isEmpty()) item { Caption("还没有文章。点右上角 + 粘贴导入。") }
        items(articles, key = { it.id }) { a -> ArticleRow(a.title + if (a.isDemo) "（示例）" else "", "${a.current.paragraphs.size} 段 · ${a.current.segments.size} 句") { onOpen(a.id) } }
    }
}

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
            Text("粘贴导入", style = MaterialTheme.typography.titleMedium)
        }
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
fun SettingsScreen(state: AppState) {
    var sub by remember { mutableStateOf(0) }
    if (sub == 1) { AiServicesScreen(state) { sub = 0 }; return }
    if (sub == 2) { PromptsScreen(state) { sub = 0 }; return }
    val prefs by state.prefs.collectAsState()
    val ret by state.retention.collectAsState()
    val dark by state.dark.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        PageTitle("设置")
        SectionTitle("外观")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf<Pair<String, Boolean?>>("跟随系统" to null, "浅色" to false, "深色" to true).forEach { (l, v) ->
                FilterChip(dark == v, { state.setDark(v) }, { Text(l) }, Modifier.heightIn(min = 48.dp)) }
        }
        SectionTitle("阅读")
        ReadingPrefsEditor(prefs) { state.setPrefs(it) }
        SectionTitle("复习")
        Text("目标保留率 ${(ret * 100).toInt()}%", style = MaterialTheme.typography.bodyLarge)
        Slider(ret.toFloat(), { state.setRetention((it * 100).toInt() / 100.0) }, valueRange = 0.8f..0.97f)
        SectionTitle("AI 服务")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { QuietButton("服务配置（五项能力）") { sub = 1 }; QuietButton("提示词") { sub = 2 } }
        Caption("未配置真实服务时使用本地测试替身（模拟正常/慢响应/乱序/泄题/断网）。")
        Caption("补义授权：" + when { state.consent.isLocalOnly -> "仅本地"; state.consent.remembered != null -> "已记住 ${state.consent.remembered}"; else -> "每次询问" } + " ($tick)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton("撤销授权") { state.consent.revoke(); tick++ }
            QuietButton(if (state.online) "模拟断网" else "恢复联网") { state.online = !state.online; tick++ }
        }
        Text("替身模式", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            app.yejian.english.ai.fake.FakeMode.entries.forEach { m -> FilterChip(state.senseAi.mode == m, { state.senseAi.mode = m; state.translationAi.mode = m; tick++ }, { Text(m.name) }, Modifier.heightIn(min = 48.dp)) }
        }
        BackupSection(state)
        SectionTitle("词典")
        Caption(state.dict.sourceLabel)
        Spacer(Modifier.height(32.dp))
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
