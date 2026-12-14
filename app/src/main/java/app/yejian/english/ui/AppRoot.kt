package app.yejian.english.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
    var importTarget by rememberSaveable { mutableStateOf(app.yejian.english.domain.space.DEFAULT_SPACE_ID) }
    var openSpace by rememberSaveable { mutableStateOf<String?>(null) }
    var globalReview by rememberSaveable { mutableStateOf(false) }
    var wordBook by rememberSaveable { mutableStateOf(false) }
    val c = LocalYejian.current
    val goAi by state.goAiSettings.collectAsState()
    // 全局上报横幅与确认弹窗（S5/S6/中19/中23）：不论在哪个页面都可见
    GlobalAlerts(state)
    LaunchedEffect(goAi) { if (goAi) { state.lookup.close(); openArticle = null; importing = false; top = Top.SETTINGS; state.goAiSettings.value = false } }
    // 页面切换用 key 隔离组合 + 实底背景，旧页面状态/动画不残留叠加（重影修复）
    if (globalReview) { key("global-review") { Box(Modifier.fillMaxSize().background(c.bg).systemBarsPadding()) { GlobalStudyView(state, 20.dp) { globalReview = false } } }; return }
    if (wordBook) { key("word-book") { Box(Modifier.fillMaxSize().background(c.bg).systemBarsPadding().padding(horizontal = 20.dp)) { WordBookScreen(state) { wordBook = false } } }; return }
    val art = openArticle?.let { id -> state.articles.collectAsState().value.firstOrNull { it.id == id } }
    if (art != null) { key("article:" + art.id) { ArticleScreen(state, art) { openArticle = null } }; return }
    // 导入成功：直达文章工作区；返回时回到该文章所在空间
    if (importing) { key("import") { ImportScreen(state, importTarget, onCancel = { importing = false }) { id -> importing = false; top = Top.ARTICLES; openSpace = state.article(id)?.spaceId ?: importTarget; openArticle = id } }; return }
    val sp = openSpace
    if (top == Top.ARTICLES && sp != null) { key("space:" + sp) { SpaceDetailScreen(state, sp, onBack = { openSpace = null }, onImport = { t -> importTarget = t; importing = true }, onOpen = { openArticle = it }) }; return }
    val importInbox = { importTarget = app.yejian.english.domain.space.DEFAULT_SPACE_ID; importing = true }
    val settingsSub by state.settingsSubPage.collectAsState()
    Scaffold(containerColor = c.bg, bottomBar = {
        if (!(top == Top.SETTINGS && settingsSub)) NavigationBar(containerColor = c.bg, tonalElevation = 0.dp) {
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
            Box(Modifier.fillMaxSize().background(c.bg).padding(horizontal = edge).let { if (wide) it.widthIn(max = 760.dp) else it }) {
              key(top) {
                when (top) {
                    Top.TODAY -> TodayScreen(state, onImport = importInbox, onOpen = { openArticle = it }, onGlobalReview = { globalReview = true }, onWordBook = { wordBook = true })
                    Top.ARTICLES -> ShelfHome(state, onImport = importInbox, onOpenSpace = { openSpace = it }, onOpen = { openArticle = it })
                    Top.VOCAB -> BanksScreen(state, onGlobalReview = { globalReview = true }, onWordBook = { wordBook = true })
                    Top.SETTINGS -> SettingsScreen(state)
                }
              }
            }
        }
    }
}

@Composable fun PageTitle(t: String) { Text(t, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 24.dp, bottom = 12.dp).semantics { heading() }) }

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
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("字号", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text("${p.sizeSp} sp", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)) }
    Slider(p.sizeSp.toFloat(), { onChange(p.copy(sizeSp = it.toInt())) }, valueRange = 16f..32f, steps = 15)
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("行距", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text("%.2f 倍".format(p.lineHeight), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)) }
    Slider(p.lineHeight, { onChange(p.copy(lineHeight = (it * 20).toInt() / 20f)) }, valueRange = 1.3f..2.0f)
}

/** 全局提示：落盘失败、密钥解密失败、加载坏行报告、服务商主机变化确认（S5）。 */
@Composable
fun GlobalAlerts(state: AppState) {
    val c = LocalYejian.current
    val writeErr by state.writeError.collectAsState()
    val vaultErr by state.vaultError.collectAsState()
    val report by state.loadReport.collectAsState()
    val hostChange by state.pendingHostChange.collectAsState()
    val loadedNow by state.loaded.collectAsState()
    val showReport = loadedNow && report?.hasIssues == true
    if (writeErr == null && vaultErr == null && !showReport && hostChange == null) return
    Column(Modifier.fillMaxWidth().systemBarsPadding().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        writeErr?.let { msg ->
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().background(c.surface, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).border(1.dp, c.line, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text(msg, style = MaterialTheme.typography.bodySmall, color = c.warn, modifier = Modifier.weight(1f))
                TextButton({ state.writeError.value = null }, Modifier.heightIn(min = 48.dp)) { Text("知道了", color = c.text) }
            }
        }
        vaultErr?.let { msg ->
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().background(c.surface, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).border(1.dp, c.line, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text("密钥读取失败：" + msg + "。请到「设置 → AI 模型」重新填写密钥。", style = MaterialTheme.typography.bodySmall, color = c.warn, modifier = Modifier.weight(1f))
                TextButton({ state.vaultError.value = null }, Modifier.heightIn(min = 48.dp)) { Text("知道了", color = c.text) }
            }
        }
        if (loadedNow) report?.takeIf { it.hasIssues }?.let { r ->
            var dismissed by remember(r) { mutableStateOf(false) }
            if (!dismissed) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().background(c.surface, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).border(1.dp, c.line, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 6.dp)) {
                val errs = if (r.sectionErrors.isNotEmpty()) "（" + r.sectionErrors.keys.joinToString("、") + " 加载失败）" else ""
                val tail = "，其余数据正常。建议导出一份备份。"
                Text("加载时跳过了 " + r.skippedTotal + " 行损坏数据" + errs + tail,
                    style = MaterialTheme.typography.bodySmall, color = c.warn, modifier = Modifier.weight(1f))
                TextButton({ dismissed = true }, Modifier.heightIn(min = 48.dp)) { Text("知道了", color = c.text) }
            }
        }
    }
    hostChange?.let { hc ->
        val providerName = state.aiBook.providerById(hc.providerId)?.name ?: hc.providerId
        AlertDialog({ state.cancelHostChange() }, containerColor = c.surface,
            title = { Text("服务商地址主机已变化") },
            text = { Text("「" + providerName + "」的接口地址主机从 " + hc.oldHost + " 变为 " + hc.newHost +
                "。已保存的密钥目前不会发送到新主机。确认这是你自己的新地址后，密钥才会绑定到新主机；取消将恢复旧地址。") },
            confirmButton = { TextButton({ state.confirmHostChange() }) { Text("确认绑定新主机", color = c.text) } },
            dismissButton = { TextButton({ state.cancelHostChange() }) { Text("取消，恢复旧地址", color = c.text2) } })
    }
}
