package app.yejian.english.ui.game

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import app.yejian.english.ai.CachedImage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.AppState
import app.yejian.english.domain.game.*
import app.yejian.english.game.GameScreen
import app.yejian.english.game.PlayRequest
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 「游戏」页：根据 state.game.screen 显示大厅或二级页（二级页隐藏底部导航）。 */
@Composable
fun GameTab(state: AppState) {
    val screen by state.game.screen.collectAsState()
    val pages = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    when (val s = screen) {
        GameScreen.Hub -> pages.SaveableStateProvider("hub") { GameHub(state) }
        is GameScreen.Plans -> PlanScreen(state,s.id)
        is GameScreen.Picker -> WordPickerScreen(state, s)
        is GameScreen.Setup -> FreeSetupScreen(state, s.words)
        is GameScreen.Map -> LevelMapScreen(state, s.listId)
        is GameScreen.Preview -> LevelPreview(state, s)
        GameScreen.Lists -> pages.SaveableStateProvider("lists") { ListsScreen(state) }
        GameScreen.Gallery -> GalleryScreen(state)
        GameScreen.History -> HistoryScreen(state)
        GameScreen.PackExport -> PackExportScreen(state)
        GameScreen.PackImport -> PackImportScreen(state)
        GameScreen.PackCompare -> PackCompareScreen(state)
        GameScreen.Recycle -> RecycleScreen(state)
    }
}

/** 奶油输入框配色（游戏各页共用）。 */
@Composable
internal fun yFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = LocalYejian.current.hero, unfocusedBorderColor = LocalYejian.current.line,
    focusedContainerColor = LocalYejian.current.surface, unfocusedContainerColor = LocalYejian.current.surface,
    focusedLabelColor = LocalYejian.current.sage, unfocusedLabelColor = LocalYejian.current.text2,
    cursorColor = LocalYejian.current.hero)

/** 分组行右侧：真实计数 + 箭头。 */
@Composable
private fun NavCount(text: String) {
    val c = LocalYejian.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp), color = c.text2, maxLines = 1)
        Spacer(Modifier.width(4.dp))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2.copy(alpha = 0.75f), modifier = Modifier.size(20.dp))
    }
}

/** 游戏二级页骨架：返回 + 标题；内容自己决定是否滚动。 */
@Composable
fun GameSubPage(title: String, onBack: () -> Unit, help: String? = null, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconActionButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", modifier = Modifier.offset(x = (-12).dp), onClick = onBack)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Medium), color = LocalYejian.current.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).semantics { heading() })
            if (help != null) HelpTooltipIcon(help, title)
        }
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
fun GameHub(state: AppState) {
    val c = LocalYejian.current
    val lists by state.game.lists.collectAsState()
    val hist by state.game.history.collectAsState()
    val session by state.game.session.collectAsState()
    val prefs by state.game.prefs.collectAsState()
    val progress by state.game.progress.collectAsState()
    state.game.spellVersion.collectAsState().value
    state.aiVersion.collectAsState().value
    val imgOk = state.gameImageConfigured()
    val totalStars = progress.values.sumOf { it.totalStars }
    val dailyState by state.dailyBackdrop.state.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("游戏", style = MaterialTheme.typography.headlineLarge.copy(fontSize = 32.sp, fontWeight = FontWeight.Medium), color = c.text,
                modifier = Modifier.weight(1f).semantics { heading() })
            HelpButton(state)
            val pill = RoundedCornerShape(999.dp)
            Row(Modifier.shadow(4.dp, pill, ambientColor = c.brown.copy(alpha = 0.18f), spotColor = c.brown.copy(alpha = 0.22f))
                .clip(pill).background(c.surface).border(1.dp, c.line.copy(alpha = 0.65f), pill)
                .semantics { contentDescription = "总星数 " + totalStars }
                .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Star, null, tint = c.gold, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(totalStars.toString(), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = c.text)
            }
        }
        session?.let { snap ->
            YCard(Modifier.padding(bottom = 12.dp), emphasized = true) {
                Text("有一局没玩完", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = c.text)
                Caption(snap.meta.title + (if (snap.meta.mode == SessionMeta.MODE_CAMPAIGN) " · 第 " + (snap.meta.levelIndex + 1) + " 关" else "") + " · 得分 " + snap.score + " · 还剩 " + (snap.queue.size + snap.cards.size) + " 词")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("继续", Modifier.weight(1f)) { state.game.playing.value = PlayRequest(snap.words, snap.settings, snap.meta, resume = snap) }
                    SecondaryButton("放弃这局", Modifier.weight(1f)) { state.game.clearSession() }
                }
            }
        }
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.sageSoft)
            .backdropClicks(dailyState.photoForSlot(2), onClick = { state.game.go(GameScreen.Plans()) })) {
            DailySlotBackdrop(
                store = state.dailyBackdrop,
                slot = 2,
                defaultFallback = app.yejian.english.R.drawable.paper_coast,
                modifier = Modifier.matchParentSize(),
                imageAlpha = if (c.isDark) 0.30f else 0.92f,
                scrimBrush = Brush.horizontalGradient(
                    0.0f to c.sageSoft.copy(alpha = if (c.isDark) 0.92f else 0.88f),
                    0.58f to c.sageSoft.copy(alpha = if (c.isDark) 0.72f else 0.50f),
                    1.0f to c.sageSoft.copy(alpha = if (c.isDark) 0.40f else 0.16f),
                ),
            )
            Text("长期闯关 · 我的计划", Modifier.fillMaxWidth(.72f).padding(horizontal=20.dp, vertical=36.dp),
                color=c.text, style=MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold))
        }
        Spacer(Modifier.height(12.dp))
        val latest = lists.firstOrNull()
        val heroShape = RoundedCornerShape(28.dp)
        Box(Modifier.fillMaxWidth()
            .clip(heroShape).background(c.hero)
            .backdropClicks(dailyState.photoForSlot(1), onClick = { if (lists.isEmpty()) state.game.go(GameScreen.Picker("list")) else if (lists.size == 1) state.game.go(GameScreen.Map(lists[0].id)) else state.game.go(GameScreen.Lists) })) {
            DailySlotBackdrop(
                store = state.dailyBackdrop,
                slot = 1,
                defaultFallback = app.yejian.english.R.drawable.paper_coast,
                modifier = Modifier.matchParentSize(),
                scrimBrush = Brush.verticalGradient(
                    0.0f to c.hero.copy(alpha = if (c.isDark) 0.84f else 0.76f),
                    0.5f to c.hero.copy(alpha = if (c.isDark) 0.80f else 0.72f),
                    1.0f to c.hero.copy(alpha = if (c.isDark) 0.92f else 0.86f),
                ),
            )
            Column(Modifier.fillMaxWidth().padding(22.dp)) {
                Text("词单闯关", style = MaterialTheme.typography.headlineSmall.copy(fontSize = 25.sp, fontWeight = FontWeight.Medium), color = c.onHero)
                Spacer(Modifier.height(8.dp))
                Text("词单按每关 10 个词分关，过一关解锁下一关，按正确率拿 1–3 星。越往后越快、提示越少、图片卡越多。",
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp), color = c.heroMuted)
                Spacer(Modifier.height(16.dp))
                if (latest == null) SecondaryButton("先选词，建一个词单", Modifier.fillMaxWidth()) { state.game.go(GameScreen.Picker("list")) }
                else {
                    val m = state.game.masteredIn(latest); val p = progress[latest.id] ?: ListProgress(latest.id)
                    val levelCount = latest.levelCount; val cur = p.current(levelCount)
                    if (levelCount > 0) {
                        val show = minOf(levelCount, 10)
                        val start = (cur - show / 2).coerceIn(0, (levelCount - show).coerceAtLeast(0))
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val slot = maxWidth / show
                        val wrap = minOf(36.dp, slot * 0.94f)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            for (idx in start until start + show) {
                                if (idx > start) Box(Modifier.weight(1f).height(2.dp).clip(CircleShape)
                                    .background(if ((p.stars[idx - 1] ?: 0) > 0) c.gold.copy(alpha = 0.75f) else c.onHero.copy(alpha = 0.25f)))
                                val passed = (p.stars[idx] ?: 0) > 0; val isCur = idx == cur
                                Box(Modifier.size(wrap).clip(CircleShape)
                                    .background(if (isCur) c.onHero.copy(alpha = 0.22f) else Color.Transparent)
                                    .semantics { contentDescription = "第 " + (idx + 1) + " 关" + (if (passed) "，已过关" else if (isCur) "，当前关" else if (p.unlocked(idx)) "" else "，未解锁") },
                                    contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(if (isCur) wrap - 5.dp else wrap - 7.dp).clip(CircleShape)
                                        .background(if (isCur) c.onHero else if (passed) c.gold else c.onHero.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center) {
                                        if (passed && !isCur) Icon(Icons.Default.Check, null, tint = c.hero, modifier = Modifier.size(15.dp))
                                        else Text((idx + 1).toString(), fontSize = if (idx + 1 >= 10) 11.sp else 12.5.sp,
                                            fontWeight = FontWeight.Bold, color = if (isCur) c.hero else c.heroMuted, maxLines = 1)
                                    }
                                }
                            }
                        }
                        }
                        Spacer(Modifier.height(14.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(buildAnnotatedString {
                            withStyle(SpanStyle(color = c.onHero, fontWeight = FontWeight.Bold)) { append(latest.name) }
                            withStyle(SpanStyle(color = c.heroMuted)) { append(" · 已掌握 " + m + "/" + latest.words.size) }
                        }, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(12.dp))
                        Text("第 " + (cur + 1) + " / " + levelCount + " 关",
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = c.onHero, maxLines = 1)
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        YCard(onClick = { state.game.go(GameScreen.Picker("free")) }, padding = 20.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(c.primary.copy(alpha = if (c.isDark) 0.22f else 0.12f))
                        .border(1.dp, c.primary.copy(alpha = if (c.isDark) 0.32f else 0.18f), RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.PlayArrow, null, tint = c.primary, modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text("自由模式", style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold), color = c.text)
                    Spacer(Modifier.height(4.dp))
                    Text("自己选词、选速度和规则：轻松 / 标准 / 挑战，或者全部自定义，也可以玩无尽模式。",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp), color = c.text2)
                }
                Spacer(Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2.copy(alpha = 0.75f), modifier = Modifier.size(20.dp))
            }
        }
        SettingsGroup {
            SettingsRow("我的词单", icon = Icons.AutoMirrored.Filled.List, onClick = { state.game.go(GameScreen.Lists) },
                trailing = { NavCount(lists.size.toString() + " 个") })
            GroupDivider()
            SettingsRow("单词配图", icon = Icons.Default.Star, onClick = { state.game.go(GameScreen.Gallery) },
                trailing = { NavCount(state.gameImageCache.count.toString() + " 张") })
            GroupDivider()
            SettingsRow("历史", icon = Icons.Default.DateRange, onClick = { state.game.go(GameScreen.History) },
                trailing = { NavCount(hist.size.toString() + " 局") })
        }
        CampaignPreviewSettings(state)
        SettingsGroup("图片卡") {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                if (imgOk) Text(buildAnnotatedString {
                        append("生图模型 ")
                        withStyle(SpanStyle(color = c.text, fontWeight = FontWeight.Bold)) { append(state.gameImageLabel()) }
                        append("。画好的图永久缓存，同一个词不再花 Token。")
                    }, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp, lineHeight = 21.sp), color = c.text2)
                else { Caption("还没配置生图模型，现在只出中文卡。"); Spacer(Modifier.height(8.dp))
                    SecondaryButton("去设置", Modifier.fillMaxWidth()) { state.goAiSettings.value = true } }
            }
            GroupDivider()
            SettingsRow("没有具体形象的词也出图", "默认只给能画出来的词出图；打开后全部出图（else、along 这类虚词始终不出图）", trailing = { Switch(prefs.forceImages, { v -> state.game.updatePrefs { it.copy(forceImages = v) } }, colors = ySwitchColors()) })
            GroupDivider()
            SettingsRow("抽象词也配图", "freedom、reason、truth 这类抽象词用象征画面出图；关掉后抽象词一律用中文卡", trailing = { Switch(prefs.abstractImages, { v -> state.game.updatePrefs { it.copy(abstractImages = v) } }, colors = ySwitchColors()) })
        }
        SettingsGroup("红心") { StartLivesPicker(prefs.startLives) { v -> state.game.updatePrefs { it.copy(startLives = v) } } }
        SettingsGroup("音效与震动") {
            SettingsRow("音效", "拼对、拼错、升关、通关", trailing = { Switch(prefs.sound, { v -> state.game.updatePrefs { it.copy(sound = v) } }, colors = ySwitchColors()) })
            GroupDivider()
            SettingsRow("震动", "拼错、漏掉时短震一下", trailing = { Switch(prefs.haptics, { v -> state.game.updatePrefs { it.copy(haptics = v) } }, colors = ySwitchColors()) })
        }
        Spacer(Modifier.height(36.dp))
    }
}

// ———————————— 选词 ————————————

@Composable
fun WordPickerScreen(state: AppState, s: GameScreen.Picker) {
    val c = LocalYejian.current
    val editing = state.game.list(s.listId)
    val articles by state.articles.collectAsState()
    val lastOpened by state.lastOpened.collectAsState()
    val banks = remember { state.gameBanks() }
    var articleSel by remember(s) { mutableStateOf(s.selectedArticle ?: s.articleId ?: lastOpened?.takeIf { id -> articles.any { it.id == id } } ?: articles.firstOrNull { !it.isDemo }?.id ?: articles.firstOrNull()?.id) }
    var sources by remember(s) { mutableStateOf(s.sources ?: if (editing != null) emptySet() else if (s.articleId != null || (articleSel != null && s.purpose == "free")) setOf("article") else setOf("notebook")) }
    val picker = remember(s) { s.selection ?: WordPicker(editing?.words.orEmpty()).also { p ->
        editing?.words?.forEach { p.selected += it.key }
        s.selection = p
    } }
    val wordScroll = androidx.compose.foundation.lazy.rememberLazyListState(s.scrollIndex,s.scrollOffset)
    var tick by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<String?>(null) }
    var drawOpen by remember { mutableStateOf(false) }
    var drawNote by remember { mutableStateOf<String?>(null) }
    val drawVer by state.game.drawVersion.collectAsState()
    val shared = remember(drawVer) { WordDraw.shared(state.game.decks()) }
    val lists by state.game.lists.collectAsState()
    val saved = remember(lists) { lists.flatMap { it.words }.mapTo(hashSetOf(), WordDraw::id) }
    val pictures = remember(s, drawVer) { state.gameImageCache.all() }
    val imageKeys = remember(pictures) { pictures.mapTo(hashSetOf()) { it.key } }
    val provisional = remember(pictures) { pictures.filter { it.provisional }.mapTo(hashSetOf()) { GameText.norm(it.word) } }
    fun pictured(w: GameWord) = w.key in imageKeys || WordDraw.id(w) in provisional
    var undo by remember(s) { mutableStateOf(s.lastDraw) }
    SideEffect { s.sources = sources; s.selectedArticle = articleSel; s.lastDraw = undo }
    DisposableEffect(s) { onDispose {
        s.scrollIndex = wordScroll.firstVisibleItemIndex
        s.scrollOffset = wordScroll.firstVisibleItemScrollOffset
    } }
    LaunchedEffect(sources, articleSel) {
        loading = true
        val parts = ArrayList<List<GameWord>>()
        editing?.let { parts += it.words }
        if ("article" in sources) articleSel?.let { parts += state.gameWordsFromArticle(it) }
        if ("notebook" in sources) parts += state.gameWordsNotebook()
        sources.filter { it.startsWith("bank:") }.forEach { parts += state.gameWordsExam(it.removePrefix("bank:")) }
        val merged = withContext(Dispatchers.Default) { state.fillGameMeanings(WordPool.merge(*parts.toTypedArray()), listOfNotNull(articleSel.takeIf { "article" in sources })) }
        picker.setAll(merged)
        drawNote = null
        loading = false; tick++
    }
    fun toggleSrc(k: String) { sources = if (k in sources) sources - k else sources + k }
    fun srcLabel(k: String) = when (k) { "article" -> "文章生词"; "notebook" -> "生词本"; else -> banks.firstOrNull { "bank:" + it.first == k }?.second ?: k }
    val srcLabel = (sources.sorted().map { srcLabel(it) } + listOfNotNull(editing?.name)).joinToString(" + ").ifBlank { "词单" }
    val currentWords = picker.all.also { tick }
    val allIds = remember(currentWords) { picker.all.mapTo(hashSetOf(), WordDraw::id) }
    val done = remember(allIds, shared) { allIds.count { it in shared.drawn } }
    val back = { state.game.leavePicker() }
    GameSubPage(if (editing != null) "编辑词单" else if (s.purpose == "list") "新建词单 · 选词" else "自由模式 · 选词", back,
        "来源可以多选：文章里还没掌握的词和这篇的闪卡词、生词本（标了不懂 / 学习中的词和全部闪卡词）、考试词表（只出还没掌握的词）。") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            YChip("文章生词", "article" in sources) { toggleSrc("article") }
            YChip("生词本", "notebook" in sources) { toggleSrc("notebook") }
            banks.forEach { (id, name) -> YChip(name, "bank:$id" in sources) { toggleSrc("bank:$id") } }
        }
        if ("article" in sources && articles.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            articles.sortedByDescending { it.id == articleSel }.take(10).forEach { a -> YChip(a.title.take(14), a.id == articleSel) { articleSel = a.id } }
        }
        OutlinedTextField(picker.query.also { tick }, { picker.query = it; tick++ }, Modifier.fillMaxWidth().padding(top = 4.dp), singleLine = true,
            placeholder = { Text("搜索单词或释义") }, shape = RoundedCornerShape(16.dp), colors = yFieldColors())
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            YButton("全选", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true) { picker.selectAllVisible(); tick++ }
            YButton("清空", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true) { picker.clear(); tick++ }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            YButton("只选生词", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true) { picker.onlyNew(); tick++ }
            YButton("随机抽", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true, enabled = !loading && picker.all.isNotEmpty()) { drawOpen = true }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Caption(drawNote ?: "本轮已抽 $done / ${allIds.size} · 按拼写去重", Modifier.weight(1f))
            undo?.let { (before, added) ->
                TextButton(onClick = {
                    state.game.saveDeck(before)
                    picker.selected.removeAll(added)
                    undo = null
                    drawNote = null
                    tick++
                }) { Text("撤销上次抽取", color = c.text, fontWeight = FontWeight.SemiBold) }
            }
        }
        val vis = remember(tick) { picker.visible() }
        Caption((if (loading) "加载中… · " else "") + "已选 " + picker.count.also { tick } + " / 共 " + picker.all.size + " 个义项", Modifier.padding(vertical = 6.dp))
        LazyColumn(Modifier.weight(1f), state = wordScroll, verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 8.dp)) {
            items(vis, key = { it.key }) { w ->
                val on = picker.isSelected(w.key).also { tick }
                val rowShape = RoundedCornerShape(20.dp)
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(rowShape)
                    .background(if (on) c.goldSoft.copy(alpha = 0.55f) else c.surface)
                    .border(1.dp, if (on) c.gold.copy(alpha = 0.55f) else c.line.copy(alpha = 0.65f), rowShape)
                    .clickable { picker.toggle(w.key); tick++ }.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(on, { picker.toggle(w.key); tick++ }, colors = CheckboxDefaults.colors(checkedColor = c.hero, checkmarkColor = c.onHero, uncheckedColor = c.line))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(w.word, fontFamily = FontFamily.Serif, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1)
                            if (w.pos.isNotBlank()) Text("  " + w.pos.take(8), color = c.text2, fontSize = 12.sp, maxLines = 1)
                        }
                        Text(if (GameMeanings.missing(w.zh)) "暂无释义" else w.zh, color = c.text2, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val id = WordDraw.id(w)
                    Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 8.dp).widthIn(max = 114.dp)) {
                        Caption(if (id in shared.drawn) "已抽" else "未抽")
                        val tags = listOfNotNull(
                            if (id in saved) "已入词单" else null,
                            if (pictured(w)) "有图" else null,
                            if (state.game.spell.isMastered(w.key)) "已掌握" else if (w.isNew) "生词" else null)
                        if (tags.isNotEmpty()) Text(tags.joinToString(" · "), textAlign = androidx.compose.ui.text.style.TextAlign.End, color = c.text2, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val n = picker.count.also { tick }
            if (s.purpose == "free") {
                SecondaryButton("存为词单", Modifier.weight(1f), enabled = n > 0) { naming = "" }
                PrimaryButton("下一步（" + n + "）", Modifier.weight(1f), enabled = n > 0) { state.game.go(GameScreen.Setup(picker.selectedWords())) }
            } else PrimaryButton("保存词单（" + n + " 个词）", Modifier.fillMaxWidth(), enabled = n > 0) { naming = editing?.name ?: "" }
        }
    }
    if (drawOpen) {
        val pool = remember(tick) { picker.visible() }
        val picturedCount = remember(picker.all, pictures) {
            picker.all.filter { pictured(it) }.mapTo(hashSetOf(), WordDraw::id).size
        }
        val visibleCount = remember(pool) { pool.mapTo(hashSetOf(), WordDraw::id).size }
        val selected = remember(tick) { picker.selected.toSet() }
        val stats = remember { state.game.spell.stats.toMap() }
        val now = remember { System.currentTimeMillis() }
        DrawDialog(state, srcLabel, allIds.size, done, picturedCount, visibleCount,
            onDismiss = { drawOpen = false },
            preview = { options, restart ->
                val deck = WordDraw.extend(shared, allIds, now)
                WordDraw.draw(if (restart) WordDraw.restart(deck, allIds, now) else deck,
                    pool, selected, options.lastCount, options.reviewPct, options.preferImages,
                    stats, { pictured(it) }, now, if (options.excludeSaved) saved else emptySet(),
                    options.allowRepeat)
            }) { options, result ->
            if (drawOpen && result.picked.isNotEmpty()) {
                drawOpen = false
                state.game.setDrawPrefs(options)
                val added = result.picked.mapTo(hashSetOf()) { it.key }
                undo = shared to added
                state.game.saveDeck(result.deck)
                picker.selected.addAll(added)
                tick++
                val short = options.lastCount - added.size
                drawNote = "复习 ${result.review} · 新词 ${result.fresh}" +
                    (if (result.reused > 0) " · 重抽 ${result.reused}" else "") +
                    (if (short > 0) " · 少抽 $short 个" else "")
            }
        }
    }
    naming?.let { init -> NameDialog(if (editing != null) "词单名称" else "给词单起个名字", init.ifBlank { defaultListName(state, sources, articleSel) }, onDismiss = { naming = null }) { name ->
        val l = state.game.saveList(name, picker.selectedWords(), editing?.levelSize ?: 10, id = editing?.id); naming = null
        if (s.purpose != "free") state.game.go(GameScreen.Map(l.id)) } }
}

private fun defaultListName(state: AppState, sources: Set<String>, articleId: String?): String = when {
    "article" in sources && articleId != null -> state.article(articleId)?.title?.take(12) ?: "文章生词"
    "notebook" in sources -> "生词本"
    else -> state.gameBanks().firstOrNull { "bank:" + it.first in sources }?.second ?: "我的词单"
}

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var t by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { OutlinedTextField(t, { t = it.take(20) }, singleLine = true, shape = RoundedCornerShape(16.dp), colors = yFieldColors()) },
        confirmButton = { YButton("保存", kind = ButtonKind.PRIMARY, compact = true, enabled = t.isNotBlank()) { onOk(t) } },
        dismissButton = { YButton("取消", kind = ButtonKind.SECONDARY, compact = true, onClick = onDismiss) },
        containerColor = LocalYejian.current.surface, shape = RoundedCornerShape(28.dp))
}

// ———————————— 出图检测提示 / 预生成 ————————————

/** 「以下 N 个词没有具体形象，无法出图」：逐词列出原因，让用户选改用中文卡还是从本局移除。 */
@Composable
fun DepictNotice(items: List<DepictVerdict>, modelNote: String?, onUseZh: () -> Unit, onRemove: () -> Unit, onBack: () -> Unit, hideWords: Boolean = false) {
    val c = LocalYejian.current
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(c.bg).padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(48.dp))
        Text("有些词画不出来", style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), color = c.text)
        Spacer(Modifier.height(6.dp))
        Caption(if (hideWords) "${items.size} 个词无法配图，已隐藏单词。" else "以下 " + items.size + " 个词没有具体形象，无法出图：")
        Spacer(Modifier.height(12.dp))
        if (!hideWords) YCard(Modifier.fillMaxWidth()) {
            items.forEachIndexed { i, v ->
                if (i > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp), thickness = 1.dp, color = c.line.copy(alpha = 0.55f))
                Row(verticalAlignment = Alignment.Top) {
                    Text(v.word, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = c.text, modifier = Modifier.widthIn(min = 72.dp, max = 140.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        if (v.zh.isNotBlank()) Text(v.zh, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("（" + v.reason + "）", color = c.text2, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        if (!hideWords && modelNote != null) Caption(modelNote, Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(20.dp))
        PrimaryButton("这些词改用中文卡", Modifier.fillMaxWidth(), onClick = onUseZh)
        Spacer(Modifier.height(8.dp))
        SecondaryButton("从本局移除这些词", Modifier.fillMaxWidth(), onClick = onRemove)
        Spacer(Modifier.height(8.dp))
        SecondaryButton("返回", Modifier.fillMaxWidth(), onClick = onBack)
        Spacer(Modifier.height(32.dp))
    }
}

/** 预生成图片：后台「检测 + 画图」（离开页面也继续）。检测每批一出结果就马上开始画这一批能画的词。
 * 进度分两行：「检测 x/y」「已画 x/y」，各带进度条。进行中按钮是「停止」（两段一起停）。 */
@Composable
fun ImagePrepPanel(state: AppState, words: List<GameWord>, hideWords: Boolean = false, confirmCost:Boolean=false) {
    var confirm by remember(words){mutableStateOf(false)}
    val c = LocalYejian.current
    var ticket by remember(words) { mutableStateOf(state.tasks.find("预生成",words)) }
    val st = ticket?.state?.collectAsState()?.value ?: app.yejian.english.ai.GameImagePipeline.State()
    val imgOk = state.gameImageConfigured()
    val zhOf = remember(words, st.words) { zhLookup(words + st.words) }
    // 「已有图」按补完释义后的词算（和预生成用的同一套 key），不然会少算、让人以为还要再画
    val missing by produceState(-1, words, st.drawDone, st.running) { value = withContext(Dispatchers.IO) { state.game.images.missing(state.fillGameMeanings(words)).size } }
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("生成这几关的缺图？")},
        text={Text("共 ${words.size} 词，缺图 $missing 张。预计最多 $missing 次初始生图请求，检测、重试可能另计费。跟随当前模型及并发设置。")},
        confirmButton={TextButton({
            confirm=false
            ticket=state.tasks.enqueue(state.game.prep,words,state.game.prefs.value.forceImages,state.game.prefs.value.abstractImages,"预生成")
        },enabled=missing>0 && !st.running){Text("确认生成")}},
        dismissButton={TextButton({confirm=false}){Text("取消")}})
    SettingsGroup("图片卡", "提前把这批词的图画好，开局就不用等。") {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            if (!imgOk) { Caption("还没配置生图模型，这一批只出中文卡。"); Spacer(Modifier.height(8.dp))
                SecondaryButton("去设置生图模型", Modifier.fillMaxWidth()) { state.goAiSettings.value = true }; return@Column }
            Caption(if (missing < 0) "正在统计已有图…" else "已有图 " + (words.size - missing) + " / " + words.size + " 个词")
            if (st.stage != app.yejian.english.ai.GameImagePipeline.Stage.IDLE) {
                PrepProgressLines(st)
            }
            val nd = st.notDepictable
            if (hideWords) {
                if (nd.isNotEmpty()) Caption("${nd.size} 个词将使用中文卡")
                if (st.checkError != null) Caption("图片检测异常")
                if (st.failures.isNotEmpty()) Caption("${st.failures.size} 个词配图失败")
            } else {
                if (nd.isNotEmpty()) Caption("以下 " + nd.size + " 个词没有具体形象，不出图（用中文卡）：" + nd.take(12).joinToString("、") { it.word + zhOf(it.word, it.key).let { z -> if (z.isBlank()) "" else " " + z } + "（" + it.reason + "）" } + (if (nd.size > 12) "…" else ""), Modifier.padding(top = 8.dp))
                st.checkError?.let { Caption("检测：" + it, Modifier.padding(top = 6.dp)) }
                if (st.failures.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("没画成 " + st.failures.size + " 个：", color = c.warn, style = MaterialTheme.typography.bodyMedium)
                    st.failures.take(8).forEach { f -> Caption(f.word + zhOf(f.word, f.key).let { z -> if (z.isBlank()) "" else " " + z } + " — " + f.reason) }
                    if (st.failures.size > 8) Caption("…还有 " + (st.failures.size - 8) + " 个")
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (st.running) SecondaryButton("停止", Modifier.weight(1f)) { ticket?.cancel() }
                else SecondaryButton(if (missing == 0 && st.stage == app.yejian.english.ai.GameImagePipeline.Stage.DONE) "都画好了" else if (missing < 0) "预生成图片" else "预生成图片（" + missing + "）", Modifier.weight(1f), enabled = if(confirmCost) missing>0 else missing != 0 || st.stage == app.yejian.english.ai.GameImagePipeline.Stage.IDLE) {
                    if(confirmCost) confirm=true else ticket = state.tasks.enqueue(state.game.prep,words,state.game.prefs.value.forceImages,state.game.prefs.value.abstractImages,"预生成")
                }
            }
        }
    }
}

/** 单词 → 中文释义（按 key 或单词找）。 */
fun zhLookup(words: List<GameWord>): (String, String) -> String {
    val byKey = HashMap<String, String>(); val byWord = HashMap<String, String>()
    words.forEach { w -> if (!GameMeanings.missing(w.zh)) { byKey[w.key] = GameText.sense(w.zh); byWord.putIfAbsent(GameText.norm(w.word), GameText.sense(w.zh)) } }
    return { word, key -> byKey[key] ?: byWord[GameText.norm(word)] ?: "" }
}

/** 「检测 x/y」「已画 x/y」两行进度。 */
@Composable
fun PrepProgressLines(st: app.yejian.english.ai.GameImagePipeline.State) {
    val c = LocalYejian.current
    val stopped = st.stage == app.yejian.english.ai.GameImagePipeline.Stage.STOPPED
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(st.checkLabel, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f))
        if (st.checking) Caption("后台进行中") else if (stopped) Caption("已停止")
    }
    ThinProgress(if (st.checkTotal == 0) 0f else st.checkDone.toFloat() / st.checkTotal, Modifier.fillMaxWidth().padding(top = 6.dp), height = 5.dp, color = c.gold)
    if (st.drawTotal > 0 || !st.checking) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(st.drawLabel, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f))
            if (st.stage == app.yejian.english.ai.GameImagePipeline.Stage.DRAW) Caption("后台进行中")
        }
        ThinProgress(if (st.drawTotal == 0) 0f else st.drawDone.toFloat() / st.drawTotal, Modifier.fillMaxWidth().padding(top = 6.dp), height = 5.dp, color = c.gold)
    }
    if (!st.counts.isEmpty) DrawCountsLine(st.counts, Modifier.padding(top = 8.dp))
}

/** 这次实际发出的生图请求：请求 / 成功 / 失败 / 重试 / 可能已扣费（和服务商后台对账用）。 */
@Composable
fun DrawCountsLine(n: app.yejian.english.ai.GameImageService.DrawCounts, modifier: Modifier = Modifier, title: String = "本次生图请求") {
    val c = LocalYejian.current
    Column(modifier.fillMaxWidth()) {
        Caption(title)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("请求" to n.requests, "成功" to n.ok, "失败" to n.failed, "重试" to n.retries).forEach { (k, v) ->
                Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(c.track.copy(alpha = 0.55f)).border(1.dp, c.line.copy(alpha = 0.65f), RoundedCornerShape(16.dp)).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(v.toString(), style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold), color = c.text)
                    Text(k, style = MaterialTheme.typography.labelSmall, color = c.text2)
                }
            }
        }
        if (n.charged > 0) Text("可能已扣费 " + n.charged + " 张：超时或下载失败，没有自动重画", color = c.warn, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
        else Caption("可能已扣费 0", Modifier.padding(top = 4.dp))
    }
}

// ———————————— 自由模式设置 ————————————

@Composable
fun FreeSetupScreen(state: AppState, words: List<GameWord>) {
    val prefs by state.game.prefs.collectAsState()
    val custom by state.game.customPresets.collectAsState()
    var presetId by remember { mutableStateOf(prefs.freePresetId) }
    var s by remember { mutableStateOf(prefs.freeSettings) }
    var naming by remember { mutableStateOf(false) }
    var confirmDel by remember { mutableStateOf<GamePreset?>(null) }
    val all = GamePresets.builtins + custom
    GameSubPage("自由模式", { state.game.leaveSetup() }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Caption(words.size.toString() + " 个词 · " + summary(s))
            Text("预设", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = LocalYejian.current.text, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                all.forEach { p -> YChip(p.name, p.id == presetId) { presetId = p.id; s = p.settings } }
                YChip("自定义", presetId == "custom") { presetId = "custom" }
            }
            val cur = all.firstOrNull { it.id == presetId }
            if (cur != null && !cur.builtin) Row(Modifier.padding(top = 6.dp)) {
                YButton("删除预设「" + cur.name + "」", kind = ButtonKind.SECONDARY, compact = true) { confirmDel = cur } }
            GameSettingsEditor(s, words.size) { n -> s = n.sanitized(); if (cur == null || n != cur.settings) presetId = "custom" }
            Spacer(Modifier.height(12.dp))
            SecondaryButton("把当前设置存为我的预设", Modifier.fillMaxWidth()) { naming = true }
            ImagePrepPanel(state, if (s.perRound in 1 until words.size) Rounds.batch(words, s.perRound, prefs.freeCursor).first else words)
            Spacer(Modifier.height(16.dp))
        }
        PrimaryButton("开始", Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            val (batch, next) = if (s.perRound in 1 until words.size) Rounds.batch(words, s.perRound, prefs.freeCursor) else words to 0
            state.game.updatePrefs { it.copy(freePresetId = presetId, freeSettings = s, freeCursor = next) }
            state.game.playing.value = PlayRequest(batch, s, SessionMeta(SessionMeta.MODE_FREE, "自由模式", null, 0, System.currentTimeMillis(), next), pool = words)
        }
    }
    if (naming) NameDialog("预设名称", "我的预设", { naming = false }) { n -> val p = state.game.saveCustomPreset(n, s); presetId = p.id; naming = false }
    confirmDel?.let { p -> AlertDialog(onDismissRequest = { confirmDel = null }, title = { Text("删除预设「" + p.name + "」？") },
        confirmButton = { YButton("删除", kind = ButtonKind.DESTRUCTIVE, compact = true) { state.game.deleteCustomPreset(p.id); presetId = "standard"; s = GamePresets.STANDARD.settings; confirmDel = null } },
        dismissButton = { YButton("取消", kind = ButtonKind.SECONDARY, compact = true) { confirmDel = null } }, containerColor = LocalYejian.current.surface, shape = RoundedCornerShape(28.dp)) }
}

fun summary(s: GameSettings): String = buildString {
    append(when (s.levelRule) { LevelRule.EVERY_N -> "每答对 " + s.levelEvery + " 个升一关"; LevelRule.FIXED -> "共 " + s.fixedLevels + " 关"; LevelRule.ENDLESS -> "无尽" })
    append(" · "); append(if (s.noLose) "不会输" else s.lives.toString() + " 条命")
    append(" · 下落 " + fmt1(s.fallSec) + " 秒")
    if (s.timer == TimerMode.COUNTDOWN) append(" · 限时 " + fmtDuration(s.countdownSec * 1000L))
}

private fun fmt1(f: Float): String = if (f == f.toInt().toFloat()) f.toInt().toString() else ((f * 10).toInt() / 10f).toString()

@Composable
internal fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, text: String, onChange: (Float) -> Unit) {
    val c = LocalYejian.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f))
            Text(text, color = c.text, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(c.track).padding(horizontal = 10.dp, vertical = 3.dp))
        }
        // 不用 steps（刻度点太密很乱）；取整在 onChange 里做
        Slider(value.coerceIn(range.start, range.endInclusive), { v -> onChange(if (steps > 0) Math.round(v).toFloat() else v) }, valueRange = range,
            colors = ySliderColors())
    }
}

@Composable
internal fun SwitchRow(label: String, desc: String?, on: Boolean, onChange: (Boolean) -> Unit) =
    SettingsRow(label, desc, onClick = { onChange(!on) }, trailing = { Switch(on, onChange, colors = ySwitchColors()) })

@Composable
internal fun ChipRow(label: String, content: @Composable RowScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = LocalYejian.current.text)
        Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

/** 自由模式的全部规则。 */
@Composable
fun GameSettingsEditor(s: GameSettings, poolSize: Int, onChange: (GameSettings) -> Unit) {
    SettingsGroup("关卡") {
        ChipRow("升关方式") {
            YChip("答对 N 个升关", s.levelRule == LevelRule.EVERY_N) { onChange(s.copy(levelRule = LevelRule.EVERY_N)) }
            YChip("固定关数", s.levelRule == LevelRule.FIXED) { onChange(s.copy(levelRule = LevelRule.FIXED)) }
            YChip("无尽", s.levelRule == LevelRule.ENDLESS) { onChange(s.copy(levelRule = LevelRule.ENDLESS)) }
        }
        if (s.levelRule == LevelRule.EVERY_N) SliderRow("每关词数", s.levelEvery.toFloat(), 3f..30f, 26, s.levelEvery.toString() + " 个") { onChange(s.copy(levelEvery = it.toInt())) }
        if (s.levelRule == LevelRule.FIXED) SliderRow("关数", s.fixedLevels.toFloat(), 1f..10f, 8, s.fixedLevels.toString() + " 关") { onChange(s.copy(fixedLevels = it.toInt())) }
        SliderRow("每局词数", s.perRound.toFloat(), 0f..maxOf(10, poolSize).toFloat().coerceAtMost(100f), 0, if (s.perRound == 0 || s.perRound >= poolSize) "全部（" + poolSize + "）" else s.perRound.toString() + " 个") { onChange(s.copy(perRound = it.toInt())) }
        ChipRow("出词顺序") {
            listOf(WordOrder.RANDOM to "随机", WordOrder.LIST to "按词单", WordOrder.NEW_FIRST to "生词优先", WordOrder.SHORT_FIRST to "先短后长").forEach { (o, l) -> YChip(l, s.order == o) { onChange(s.copy(order = o)) } }
        }
    }
    SettingsGroup("速度") {
        SliderRow("下落时间", s.fallSec, 4f..30f, 0, fmt1(s.fallSec) + " 秒") { onChange(s.copy(fallSec = (it * 2).toInt() / 2f)) }
        SliderRow("出卡间隔", s.spawnSec, 1f..10f, 0, fmt1(s.spawnSec) + " 秒") { onChange(s.copy(spawnSec = (it * 2).toInt() / 2f)) }
        SliderRow("同屏最多", s.maxOnScreen.toFloat(), 1f..6f, 4, s.maxOnScreen.toString() + " 张") { onChange(s.copy(maxOnScreen = it.toInt())) }
        SwitchRow("逐关加速", "每升一关下落快 " + s.accelPct + "%", s.accelerate) { onChange(s.copy(accelerate = it)) }
        if (s.accelerate) SliderRow("最快下落", s.minFallSec, 2f..15f, 0, fmt1(s.minFallSec) + " 秒") { onChange(s.copy(minFallSec = (it * 2).toInt() / 2f)) }
    }
    SettingsGroup("生命与时间") {
        SwitchRow("不会输", "漏掉只扣分不扣命，适合慢慢练", s.noLose) { onChange(s.copy(noLose = it)) }
        if (!s.noLose) SliderRow("生命", s.lives.toFloat(), 1f..10f, 8, s.lives.toString() + " 条") { onChange(s.copy(lives = it.toInt())) }
        ChipRow("计时") {
            YChip("不计时", s.timer == TimerMode.NONE) { onChange(s.copy(timer = TimerMode.NONE)) }
            YChip("整局倒计时", s.timer == TimerMode.COUNTDOWN) { onChange(s.copy(timer = TimerMode.COUNTDOWN)) }
        }
        if (s.timer == TimerMode.COUNTDOWN) SliderRow("时长", s.countdownSec.toFloat(), 30f..600f, 0, fmtDuration(s.countdownSec * 1000L)) { onChange(s.copy(countdownSec = (it / 30).toInt() * 30)) }
        SliderRow("错词重出", s.repeatWrong.toFloat(), 0f..3f, 2, if (s.repeatWrong == 0) "不重出" else s.repeatWrong.toString() + " 次") { onChange(s.copy(repeatWrong = it.toInt())) }
    }
    SettingsGroup("卡片与提示") {
        SliderRow("图片卡占比", s.imagePct.toFloat(), 0f..100f, 9, s.imagePct.toString() + "%") { onChange(s.copy(imagePct = (it / 10).toInt() * 10)) }
        SwitchRow("中文卡显示词性", null, s.zhShowPos) { onChange(s.copy(zhShowPos = it)) }
        SwitchRow("中文卡显示例句（挖空）", null, s.zhShowExample) { onChange(s.copy(zhShowExample = it)) }
        SwitchRow("提示字母数", "卡片上显示 _ _ _ _", s.hintLetters) { onChange(s.copy(hintLetters = it)) }
        SwitchRow("提示首字母", null, s.hintFirst) { onChange(s.copy(hintFirst = it)) }
        SwitchRow("读音按钮", null, s.hintSpeak) { onChange(s.copy(hintSpeak = it)) }
        SwitchRow("花分买提示", "扣 " + s.buyHintCost + " 分，显示下一个字母", s.buyHint) { onChange(s.copy(buyHint = it)) }
    }
    SettingsGroup("计分") {
        SliderRow("答对得分", s.pointsCorrect.toFloat(), 5f..50f, 8, s.pointsCorrect.toString() + " 分") { onChange(s.copy(pointsCorrect = (it / 5).toInt() * 5)) }
        SliderRow("拼错扣分", s.penaltyWrong.toFloat(), 0f..30f, 0, s.penaltyWrong.toString() + " 分") { onChange(s.copy(penaltyWrong = it.toInt())) }
        SwitchRow("连击加分", null, s.comboBonus) { onChange(s.copy(comboBonus = it)) }
    }
}

// ———————————— 关卡地图 ————————————

@Composable
fun LevelMapScreen(state: AppState, listId: String) {
    val lists by state.game.lists.collectAsState()
    val progressAll by state.game.progress.collectAsState()
    state.game.spellVersion.collectAsState().value
    val l = lists.firstOrNull { it.id == listId }
    if (l == null) { LaunchedEffect(Unit) { state.game.go(GameScreen.Hub) }; return }
    val c = LocalYejian.current
    val p = progressAll[l.id] ?: ListProgress(l.id)
    val cur = p.current(l.levelCount)
    var resize by remember(listId) { mutableStateOf<Int?>(null) }
    resize?.let { size ->
        AlertDialog(onDismissRequest = { resize = null }, title = { Text("改为每关 ${size} 个词？") },
            text = { Text("重新分关后，内容变化的关卡会清除星星、成绩和暂停存档。单词拼写记录保留。") },
            confirmButton = { TextButton({ state.game.setLevelSize(l.id,size); resize = null }) { Text("重新分关") } },
            dismissButton = { TextButton({ resize = null }) { Text("取消") } })
    }
    GameSubPage(l.name, { state.game.leaveMap() }, "每关 " + l.levelSize + " 个词。通关且正确率 ≥ 60% 一星、≥ 75% 两星、≥ 90% 三星；拿到星就解锁下一关。") {
        var showSettings by remember { mutableStateOf(false) }
        val m = state.game.masteredIn(l)
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Caption(l.words.size.toString() + " 词 · " + l.levelCount + " 关 · 每关 " + l.levelSize + " 词 · 已掌握 " + m, Modifier.weight(1f))
            IconButton({ showSettings = !showSettings }, Modifier.size(36.dp)) {
                Icon(androidx.compose.ui.res.painterResource(app.yejian.english.R.drawable.paper_sliders), "难度与词数", Modifier.size(18.dp), tint = if (showSettings) c.primary else c.text2)
            }
        }
        if (showSettings) {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clip(RoundedCornerShape(999.dp)).background(c.goldSoft).border(1.dp, c.gold.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Star, null, tint = c.gold, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(p.totalStars.toString() + "/" + (l.levelCount * 3), color = c.text, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                }
                Spacer(Modifier.weight(1f))
                TextButton({ state.game.go(GameScreen.Picker("list", listId = l.id)) }) { Text("编辑词单") }
                TextButton({ state.game.go(GameScreen.Setup(l.words)) }) { Text("自由练") }
            }
            CampaignControls(state, cur)
            ChipRowPlain("每关词数") { listOf(5, 10, 15, 20).forEach { n -> YChip(n.toString(), l.levelSize == n) { if (n != l.levelSize) { if (l.id in progressAll || state.game.session.value?.meta?.listId == l.id) resize = n else state.game.setLevelSize(l.id,n) } } } }
        }
        val paging = MapPaging(cur.coerceIn(0, (l.levelCount - 1).coerceAtLeast(0)))
        val pages = paging.pages(l.levelCount)
        val mapScroll = remember(listId) { androidx.compose.foundation.lazy.LazyListState(paging.page(cur.coerceIn(0, (l.levelCount - 1).coerceAtLeast(0)))) }
        Box(Modifier.weight(1f, fill = false).fillMaxWidth().aspectRatio(0.99f).clip(RoundedCornerShape(26.dp)).background(c.sageSoft)) {
            LazyColumn(Modifier.fillMaxSize(), state = mapScroll) {
                items(pages) { pg ->
                    val positions = (0 until l.levelCount).filter { paging.page(it) == pg }
                    val entries = positions.map { MapEntry(it, it) }
                    val firstPos = positions.firstOrNull() ?: 0
                    MapPage(
                        page = pg, paging = paging, entries = entries, progress = p, cur = cur,
                        unlocked = { i -> p.unlocked(i) },
                        prev = if (firstPos > 0) MapEntry(firstPos - 1, firstPos - 1) else null,
                        next = positions.lastOrNull()?.let { lp -> if (lp + 1 < l.levelCount) MapEntry(lp + 1, lp + 1) else null },
                        lastPage = pg == pages - 1,
                    ) { enterLevel(state, l, it) }
                }
                item {
                    PictureWindow(state,l.id+l.updatedAt,l.levelCount,cur,hide=state.game.prefs.collectAsState().value.entry==EntryMode.DIRECT){ a,b->
                        (a until a+b).flatMap { Rounds.level(l.words,l.levelSize,it) }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        PrimaryButton(if ((p.stars[cur] ?: 0) > 0) "再玩第 " + (cur + 1) + " 关 →" else "继续第 " + (cur + 1) + " 关 →", Modifier.fillMaxWidth()) { enterLevel(state, l, cur) }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { state.game.go(GameScreen.Preview(l.id, cur)) }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text("关卡详情", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium), color = c.text)
            }
            Box(Modifier.width(1.dp).height(18.dp).background(c.line))
            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { showSettings = !showSettings }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text(if (showSettings) "收起设置" else "难度与词单", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium), color = c.text)
            }
        }
    }
}

@Composable
private fun ChipRowPlain(label: String, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = LocalYejian.current.text2, modifier = Modifier.padding(end = 10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

private val BIAS = floatArrayOf(-0.55f, 0.1f, 0.6f, 0.1f)

/** 关卡地图上的一个节点：之字形排布，虚线连到上一关；已过关显示星，当前关描边强调，未解锁显示锁。 */
@Composable
internal fun LevelNode(i:Int, wordCount:Int, p:ListProgress, cur:Int,
    unlocked:Boolean=p.unlocked(i), position:Int=i, connect:Boolean=i>0,
    showLockedNumber:Boolean=false, onClick:()->Unit) {
    val c = LocalYejian.current
    val stars = p.stars[i] ?: 0
    val isCur = i == cur
    val node = 58.dp; val rowH = 104.dp
    val lineColor = c.text2.copy(alpha = .78f)
    BoxWithConstraints(Modifier.fillMaxWidth().height(rowH)) {
        val wPx = constraints.maxWidth.toFloat()
        Canvas(Modifier.fillMaxSize()) {
            if (connect) {
                val n = node.toPx(); val h = size.height
                fun cx(b: Float) = (b + 1f) / 2f * (wPx - n) + n / 2f
                val x0 = cx(BIAS[(position - 1) % 4]); val x1 = cx(BIAS[position % 4])
                val y0 = -h + n + 25.dp.toPx(); val y1 = 0f
                val route = androidx.compose.ui.graphics.Path().apply {
                    moveTo(x0, y0)
                    cubicTo(x0, (y0+y1)/2, x1, (y0+y1)/2, x1, y1)
                }
                drawPath(route, lineColor, style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = 1.5.dp.toPx(), cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx()))))
            }
        }
        Column(Modifier.align(androidx.compose.ui.BiasAlignment(BIAS[position % 4], -1f)), horizontalAlignment = Alignment.CenterHorizontally) {
            val shape = CircleShape
            Box(Modifier.size(node)
                .clip(shape).background(if (isCur) c.primary else if (unlocked) c.bg else c.track)
                .border(1.5.dp, if (isCur) c.primary else if (unlocked) c.text else c.line, shape)
                .then(if (unlocked) Modifier.clickable(onClick = onClick) else Modifier), contentAlignment = Alignment.Center) {
                if (!unlocked) Icon(Icons.Default.Lock, "未解锁", tint = c.text2, modifier = Modifier.size(20.dp))
                else Text((i + 1).toString(), fontFamily = FontFamily.Serif, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, fontWeight = FontWeight.Medium, fontSize = if(i>=999) 16.sp else 21.sp, color = if (isCur) c.onPrimary else c.text)
            }
            Spacer(Modifier.height(3.dp))
            Text(if (stars > 0) "★".repeat(stars) + "☆".repeat(3 - stars) else if (isCur) "当前" else if (unlocked) "☆☆☆" else if(showLockedNumber) "第 ${i+1} 关" else "$wordCount 词",
                color = if (stars > 0) c.text else c.text2, fontSize = 12.sp, maxLines = 1)
        }
    }
}

// ———————————— 我的词单 ————————————

@Composable
fun ListsScreen(state: AppState) {
    val c = LocalYejian.current
    val lists by state.game.lists.collectAsState()
    val progress by state.game.progress.collectAsState()
    state.game.spellVersion.collectAsState().value
    var renaming by remember { mutableStateOf<SavedList?>(null) }
    var deleting by remember { mutableStateOf<SavedList?>(null) }
    GameSubPage("我的词单", { state.game.go(GameScreen.Hub) }) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (lists.isEmpty()) item { EmptyState(Icons.AutoMirrored.Filled.List, "还没有词单", "从文章生词、生词本或考试词表里挑词，存成词单，就能按关闯。") }
            items(lists, key = { it.id }) { l ->
                val p = progress[l.id] ?: ListProgress(l.id); val m = state.game.masteredIn(l)
                YCard(onClick = { state.game.go(GameScreen.Map(l.id)) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(Icons.AutoMirrored.Filled.List, l.name, size = 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(l.name, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Default.Star, null, tint = c.gold, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(p.totalStars.toString(), color = c.text, fontWeight = FontWeight.Bold)
                    }
                    Caption(l.words.size.toString() + " 个词 · " + l.levelCount + " 关 · 已掌握 " + m)
                    ThinProgress(if (l.words.isEmpty()) 0f else m.toFloat() / l.words.size, Modifier.fillMaxWidth().padding(vertical = 8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        YButton("编辑", kind = ButtonKind.SECONDARY, compact = true) { state.game.go(GameScreen.Picker("list", listId = l.id)) }
                        YButton("改名", kind = ButtonKind.SECONDARY, compact = true) { renaming = l }
                        YButton("删除", kind = ButtonKind.SECONDARY, compact = true) { deleting = l }
                    }
                }
            }
        }
        PrimaryButton("新建词单", Modifier.fillMaxWidth().padding(vertical = 10.dp)) { state.game.go(GameScreen.Picker("list")) }
    }
    renaming?.let { l -> NameDialog("改名", l.name, { renaming = null }) { n -> state.game.renameList(l.id, n); renaming = null } }
    deleting?.let { l -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("删除词单「" + l.name + "」？") },
        text = { Text("闯关进度和本词单的暂停存档一起删除；单词的拼写记录和配图保留。") },
        confirmButton = { YButton("删除", kind = ButtonKind.DESTRUCTIVE, compact = true) { state.game.deleteList(l.id); deleting = null } },
        dismissButton = { YButton("取消", kind = ButtonKind.SECONDARY, compact = true) { deleting = null } }, containerColor = c.surface, shape = RoundedCornerShape(28.dp)) }
}

// ———————————— 单词配图 ————————————

fun fmtBytes(b: Long): String = when { b < 1024 -> b.toString() + " B"; b < 1024 * 1024 -> (b / 1024).toString() + " KB"; else -> ((b * 10 / (1024 * 1024)) / 10.0).toString() + " MB" }

@Composable
fun CachedThumb(state: AppState, im: CachedImage, big: Boolean = false, longPress: (() -> Unit)? = null, onClick: () -> Unit) {
    val c = LocalYejian.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { (if (big) 220.dp else 96.dp).roundToPx() }
    val bmp by produceState<ImageBitmap?>(null, im.key, im.at) { value = withContext(Dispatchers.IO) { state.gameImageCache.bytes(im.key)?.let { app.yejian.english.data.GameImageCodec.decodeForCard(it, px) } } }
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.then(if (big) Modifier.fillMaxWidth() else Modifier)
        .shadow(5.dp, shape, ambientColor = c.brown.copy(alpha = 0.16f), spotColor = c.brown.copy(alpha = 0.2f))
        .clip(shape).background(c.surface).border(1.dp, c.line.copy(alpha = 0.65f), shape).combinedClickable(onLongClick = longPress, onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(c.track.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
            bmp?.let { Image(it, im.word, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
        if (!big) {
            Text(im.word, fontFamily = FontFamily.Serif, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            val sense = GameText.sense(im.zh)
            if (sense.isNotBlank()) Text(sense, fontSize = 11.5.sp, color = c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp, bottom = 2.dp))
        }
    }
}

// ———————————— 历史 ————————————

@Composable
fun HistoryScreen(state: AppState) {
    val c = LocalYejian.current
    val hist by state.game.history.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    val fmt = remember { java.text.SimpleDateFormat("M月d日 HH:mm", java.util.Locale.CHINA) }
    GameSubPage("历史", { state.game.go(GameScreen.Hub) }) {
        val all = hist.reversed()
        if (all.isNotEmpty()) {
            val best = all.maxOf { it.score }; val acc = all.map { it.accuracy }.average()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(all.size.toString(), "局数", Modifier.weight(1f)); StatTile(best.toString(), "最高分", Modifier.weight(1f))
                StatTile((acc * 100).toInt().toString() + "%", "平均正确率", Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 8.dp)) {
            if (all.isEmpty()) item { EmptyState(Icons.Default.DateRange, "还没有玩过。", "玩完一局后，这里会留下分数、正确率和星数。") }
            items(all, key = { it.id }) { h ->
                val rowShape = RoundedCornerShape(20.dp)
                Row(Modifier.fillMaxWidth().clip(rowShape).background(c.surface).border(1.dp, c.line.copy(alpha = 0.65f), rowShape)
                    .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(h.title + (if (h.mode == SessionMeta.MODE_CAMPAIGN) " · 第 " + h.level + " 关" else ""), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if(h.wrongWords.isNotEmpty() && state.game.plans.collectAsState().value.isNotEmpty()) {
                            var expanded by remember { mutableStateOf(false) }
                            TextButton({expanded=!expanded}){Text(if(expanded)"收起错词" else "选择错词加入计划")}
                            if(expanded) h.wrongWords.distinct().forEach { word->
                                Text(word)
                                AddHardWord(state,GameWord(word,""))
                            }
                        }
                        Caption(fmt.format(java.util.Date(h.at)) + " · 正确率 " + (h.accuracy * 100).toInt() + "% · " + fmtDuration(h.durationMs) + (if (h.wrongWords.isNotEmpty()) " · 错 " + h.wrongWords.size else ""))
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(h.score.toString(), fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = c.text)
                        Text("★".repeat(h.stars) + "☆".repeat((3 - h.stars).coerceAtLeast(0)), color = c.gold, fontSize = 11.sp)
                    }
                }
            }
        }
        if (all.isNotEmpty()) SecondaryButton("清空历史", Modifier.fillMaxWidth().padding(vertical = 10.dp)) { confirm = true }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("清空历史？") }, text = { Text("只清空对局记录；拼写掌握和闯关进度保留。") },
        confirmButton = { YButton("清空", kind = ButtonKind.DESTRUCTIVE, compact = true) { state.game.clearHistory(); confirm = false } },
        dismissButton = { YButton("取消", kind = ButtonKind.SECONDARY, compact = true) { confirm = false } }, containerColor = c.surface, shape = RoundedCornerShape(28.dp))
}

/** v1.0.19 开局红心：按模式默认 / 1 / 3 / 5 / 10 / 无限 / 自定义（1–99）。只影响新开的局。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun StartLivesPicker(value: Int, onChange: (Int) -> Unit) {
    val custom = value > 0 && value !in StartLives.CHOICES
    var editing by remember { mutableStateOf(custom) }
    var text by remember(value) { mutableStateOf(if (value > 0) value.toString() else "") }
    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text("开局红心", style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = LocalYejian.current.text)
        Caption("每局开始时有几颗心；漏掉一个词扣一颗。「按模式默认」就是以前的规则（闯关 3 颗，自由模式按预设）。选「无限」顶栏显示 ∞，不会因为扣心结束。")
        Spacer(Modifier.height(8.dp))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            YChip("按模式默认", value == StartLives.DEFAULT && !editing) { editing = false; onChange(StartLives.DEFAULT) }
            StartLives.CHOICES.forEach { n -> YChip(n.toString(), value == n && !editing) { editing = false; onChange(n) } }
            YChip("无限", value == StartLives.INFINITE && !editing) { editing = false; onChange(StartLives.INFINITE) }
            YChip(if (custom) "自定义 " + value else "自定义", editing || custom) { editing = true }
        }
        if (editing) {
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(text, { t -> val d = t.filter { it.isDigit() }.take(2); text = d; d.toIntOrNull()?.takeIf { it in 1..99 }?.let(onChange) },
                Modifier.fillMaxWidth(), singleLine = true, label = { Text("红心数（1–99）") }, shape = RoundedCornerShape(16.dp), colors = yFieldColors(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
        }
    }
}
