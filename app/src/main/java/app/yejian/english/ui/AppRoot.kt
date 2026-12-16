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

enum class Top(val zh: String) { TODAY("今天"), ARTICLES("文章"), VOCAB("词库"), GAME("游戏"), SETTINGS("设置") }

@Composable
fun AppRoot(state: AppState) {
    val gp by state.game.prefs.collectAsState()
    Box(Modifier.fillMaxSize()) {
        AppRootContent(state)
        if (gp.fpsOverlay) app.yejian.english.ui.game.FpsOverlay(Modifier.align(androidx.compose.ui.Alignment.TopEnd).statusBarsPadding().padding(top = 4.dp, end = 8.dp))
    }
}

@Composable
private fun AppRootContent(state: AppState) {
    var top by rememberSaveable { mutableStateOf(Top.TODAY) }
    var openArticle by rememberSaveable { mutableStateOf<String?>(null) }
    var importing by rememberSaveable { mutableStateOf(false) }
    var importTarget by rememberSaveable { mutableStateOf(app.yejian.english.domain.space.DEFAULT_SPACE_ID) }
    var openSpace by rememberSaveable { mutableStateOf<String?>(null) }
    val c = LocalYejian.current
    val goAi by state.goAiSettings.collectAsState()
    LaunchedEffect(goAi) { if (goAi) { state.lookup.close(); openArticle = null; importing = false; top = Top.SETTINGS } }
    // 文章「练习」里点了拼写游戏：切到游戏页，直接进选词（这篇文章的生词）
    val gReq by state.game.request.collectAsState()
    LaunchedEffect(gReq) { gReq?.let { r -> state.lookup.close(); openArticle = null; importing = false; top = Top.GAME
        state.game.go(app.yejian.english.game.GameScreen.Picker("free", r.articleId)); state.game.request.value = null } }
    // 正在玩：全屏（隐藏底部导航），按系统栏 + 输入法留出空间，键盘弹出时游戏区跟着缩
    val playing by state.game.playing.collectAsState()
    playing?.let { req ->
        Box(Modifier.fillMaxSize().background(c.bg).windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime))) {
            app.yejian.english.ui.game.GamePlayRoute(state, req) { state.game.playing.value = null }
        }
        return
    }
    val art = openArticle?.let { id -> state.articles.collectAsState().value.firstOrNull { it.id == id } }
    if (art != null) { ArticleScreen(state, art) { openArticle = null }; return }
    // 导入成功：直达文章工作区；返回时回到该文章所在空间
    if (importing) { ImportScreen(state, importTarget, onCancel = { importing = false }) { id -> importing = false; top = Top.ARTICLES; openSpace = state.article(id)?.spaceId ?: importTarget; openArticle = id }; return }
    val sp = openSpace
    if (top == Top.ARTICLES && sp != null) { SpaceDetailScreen(state, sp, onBack = { openSpace = null }, onImport = { t -> importTarget = t; importing = true }, onOpen = { openArticle = it }); return }
    val importInbox = { importTarget = app.yejian.english.domain.space.DEFAULT_SPACE_ID; importing = true }
    val settingsSub by state.settingsSubPage.collectAsState()
    val gameSub by state.game.subPage.collectAsState()
    Scaffold(containerColor = c.bg, bottomBar = {
        if (!(top == Top.SETTINGS && settingsSub) && !(top == Top.GAME && gameSub)) NavigationBar(containerColor = c.bg, tonalElevation = 0.dp) {
            Top.entries.forEach { t ->
                val icon = when (t) { Top.TODAY -> Icons.Default.Home; Top.ARTICLES -> Icons.AutoMirrored.Filled.List; Top.VOCAB -> Icons.Default.Star; Top.GAME -> Icons.Default.PlayArrow; Top.SETTINGS -> Icons.Default.Settings }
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
                    Top.TODAY -> TodayScreen(state, onImport = importInbox, onOpen = { openArticle = it })
                    Top.ARTICLES -> ShelfHome(state, onImport = importInbox, onOpenSpace = { openSpace = it }, onOpen = { openArticle = it })
                    Top.VOCAB -> BanksScreen(state)
                    Top.GAME -> app.yejian.english.ui.game.GameTab(state)
                    Top.SETTINGS -> SettingsScreen(state)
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
    Text("字号 ${p.sizeSp}sp", style = MaterialTheme.typography.bodyMedium)
    Slider(p.sizeSp.toFloat(), { onChange(p.copy(sizeSp = it.toInt())) }, valueRange = 16f..32f, steps = 15)
    Text("行距 ${"%.2f".format(p.lineHeight)}", style = MaterialTheme.typography.bodyMedium)
    Slider(p.lineHeight, { onChange(p.copy(lineHeight = (it * 20).toInt() / 20f)) }, valueRange = 1.3f..2.0f)
}
