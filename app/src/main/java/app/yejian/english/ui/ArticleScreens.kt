package app.yejian.english.ui

import androidx.activity.compose.BackHandler
import app.yejian.english.domain.vocab.ReadFilter
import app.yejian.english.domain.vocab.WordStatus
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.AppState
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.cards.*
import app.yejian.english.domain.dict.Tokenizer
import app.yejian.english.domain.events.EventType
import app.yejian.english.domain.lookup.*
import app.yejian.english.domain.srs.*
import app.yejian.english.domain.suggestion.PracticeSuggestion
import app.yejian.english.domain.translation.*
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.readingStyle
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive

private val TABS = listOf("阅读", "闪卡", "翻译", "练习")

/** 底部抽屉拖拽把手（奶油底上的暖米小胶囊）。 */
@Composable
private fun SheetHandle() {
    Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 2.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(44.dp).height(5.dp).clip(CircleShape).background(LocalYejian.current.line))
    }
}

/** 奶油输入框配色（翻译/练习共用本文件内）。 */
@Composable
private fun creamFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = LocalYejian.current.hero, unfocusedBorderColor = LocalYejian.current.line,
    focusedContainerColor = LocalYejian.current.surface, unfocusedContainerColor = LocalYejian.current.surface,
    focusedLabelColor = LocalYejian.current.sage, unfocusedLabelColor = LocalYejian.current.text2,
    cursorColor = LocalYejian.current.hero)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArticleScreen(state: AppState, article: Article, onBack: () -> Unit) {
    val c = LocalYejian.current
    var tab by rememberSaveable(article.id) { mutableIntStateOf(state.openTab.also { state.openTab = 0 }) }

    // v1.0.22：离开文章时停止朗读
    DisposableEffect(Unit) { onDispose { state.stopSpeak() } }
    var showPrefs by rememberSaveable { mutableStateOf(false) }
    var toolsOpen by rememberSaveable(article.id) { mutableStateOf(false) }
    val readerKey = state.translationKey(article)
    val saved = remember(readerKey) { state.readerPositions[readerKey] }
    val readerList = key(readerKey) { rememberLazyListState(saved?.first?.coerceIn(0,article.current.paragraphs.size) ?: 0, saved?.second?.coerceAtLeast(0) ?: 0) }
    val readFrac = state.readProgress.collectAsState().value[article.id] ?: 0f
    var focus by rememberSaveable(readerKey) { mutableStateOf(false) }
    val dispatcher = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    BackHandler { if (focus) focus = false else { state.lookup.close(); onBack() } }
    Scaffold(containerColor = c.bg, topBar = {
        if (focus) Row(Modifier.fillMaxWidth().statusBarsPadding(), horizontalArrangement = Arrangement.End) {
            TextButton({ focus = false }) { Text("退出沉浸") }
        } else Column {
            var moveMenu by remember { mutableStateOf(false) }
            val spaceNow by state.spaces.collectAsState()
            TopAppBar(
                title = {
                    val scrolled by remember(readerList) { derivedStateOf { readerList.firstVisibleItemIndex > 0 || readerList.firstVisibleItemScrollOffset > 40 } }
                    AnimatedVisibility(visible = tab != 0 || !scrolled, enter = fadeIn(tween(180)), exit = fadeOut(tween(180))) {
                        Text(article.title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium, fontSize = 17.sp), color = c.text)
                    }
                },
                navigationIcon = { IconActionButton(Icons.AutoMirrored.Filled.ArrowBack, "返回") { if (dispatcher != null) dispatcher.onBackPressed() else onBack() } },
                actions = {
                    TextButton({ showPrefs = true }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("Aa", style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium, fontSize = 17.sp), color = c.text)
                    }
                    Box {
                        IconActionButton(Icons.Default.MoreVert, "更多学习工具与操作") { moveMenu = true }
                        DropdownMenu(moveMenu, { moveMenu = false }, containerColor = c.surface, shape = RoundedCornerShape(20.dp)) {
                            Text("学习模式", style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                            TABS.forEachIndexed { i, label ->
                                DropdownMenuItem({ Text(label + if (tab == i) "  ✓" else "") }, { tab = i; moveMenu = false })
                            }
                            HorizontalDivider(color = c.line, thickness = 0.5.dp)
                            DropdownMenuItem({ Text(if (toolsOpen) "收起阅读工具与筛选" else "展开阅读工具与筛选") }, { toolsOpen = !toolsOpen; moveMenu = false })
                            DropdownMenuItem({ Text("沉浸阅读") }, { focus = true; moveMenu = false })
                            if (!article.isDemo) {
                                HorizontalDivider(color = c.line, thickness = 0.5.dp)
                                Text("移动到空间（当前：" + state.spaceName(article.spaceId) + "）", style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                                spaceNow.forEach { s -> DropdownMenuItem({ Text(s.name + if (s.id == article.spaceId) "  ✓" else "") }, { state.moveArticle(article.id, s.id); moveMenu = false }, enabled = s.id != article.spaceId) }
                                HorizontalDivider(color = c.line, thickness = 0.5.dp)
                                DropdownMenuItem({ Text(if (article.isPinned) "取消置顶" else "置顶") }, { state.toggleArticlePin(article.id); moveMenu = false })
                                app.yejian.english.domain.space.ReadingStatus.entries.filter { it.name != article.readingStatus }.forEach { st -> DropdownMenuItem({ Text("标记为" + st.zh) }, { state.setStatus(setOf(article.id), st); moveMenu = false }) }
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bg)
            )
            if (tab != 0 || toolsOpen) {
                Segmented(TABS.mapIndexed { i, t -> i to t }, tab, { tab = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
                if (tab <= 1) WordLoadBar(state, article)
                if (tab == 0) ThinProgress(readFrac, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), height = 4.dp, color = c.gold, trackColor = c.track)
            } else {
                HorizontalDivider(color = c.line.copy(alpha = 0.6f), thickness = 0.5.dp)
            }
            if (article.isDemo) Caption("示例文章 · 不计入正式统计", Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        }
    }) { pad ->
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
            val edge = edgePadding(maxWidth); val wide = maxWidth >= 600.dp
            when (tab) {
                0 -> ReaderTab(state, article, readerList, edge, wide, toolsOpen) { focus = true }
                1 -> CardsTab(state, article, edge)
                2 -> TranslateTab(state, article, edge)
                else -> PracticeTab(state, article, edge)
            }
        }
    }
    if (showPrefs) ModalBottomSheet({ showPrefs = false }, containerColor = c.surface, shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp), dragHandle = { SheetHandle() }) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) { val p by state.prefs.collectAsState(); ReadingPrefsEditor(p) { state.setPrefs(it) }; Spacer(Modifier.height(24.dp)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderTab(state: AppState, article: Article, list: androidx.compose.foundation.lazy.LazyListState, edge: androidx.compose.ui.unit.Dp, wide: Boolean, toolsOpen: Boolean = false, immerse: () -> Unit = {}) {
    val c = LocalYejian.current
    val prefs by state.prefs.collectAsState()
    val panel by state.lookup.panel.collectAsState()
    val scope = rememberCoroutineScope()
    val v = article.current
    val version = state.translationKey(article)
    var overview by rememberSaveable(version) { mutableStateOf(state.overview.value && version !in state.readerPositions && (state.readProgress.value[article.id] ?: 0f) == 0f) }
    var historyOpen by rememberSaveable(version) { mutableStateOf(false) }
    if (historyOpen) StudyWindow(state, articleId = article.id, jump = {
        historyOpen = false
        state.studyJump.value = it
    }) { historyOpen = false }
    val jump by state.studyJump.collectAsState()
    LaunchedEffect(jump, overview) {
        val target = jump ?: return@LaunchedEffect
        if (target.articleId != article.id) return@LaunchedEffect
        if (overview) { overview = false; return@LaunchedEffect }
        val pos = v.paragraphs.indexOfFirst { p -> p.segments.any { it.id == target.segment } }
        if (pos >= 0) list.scrollToItem(pos + 1)
        state.studyJump.value = null
    }
    var deep by rememberSaveable(version) { mutableIntStateOf(-1) }
    if (overview) {
        Overview(state, article) { overview = false }
        return
    }
    LaunchedEffect(version) { state.markOpened(article.id) }
    v.paragraphs.getOrNull(deep)?.let { paragraph ->
        SentenceReader(state, article, paragraph) { deep = -1 }
    }
    var savedScroll by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val wv by state.wordsVersion.collectAsState(); val cv by state.cardsVersion.collectAsState(); val filter by state.readFilter.collectAsState()
    val cardLemmas = remember(wv, cv) { state.cardLemmas() }
    // 性能：分词 / 句段区间只依赖文章版本；词状态只依赖词汇与卡片版本（不随滚动、点词重算）
    val paraLayouts = remember(v) { v.paragraphs.associate { it.id to ParagraphLayout.of(it) } }
    val statuses = remember(paraLayouts, wv, cv, cardLemmas) { paraLayouts.mapValues { (_, pl) -> pl.statuses { w -> state.wordBook.effective(w, cardLemmas) } } }
    val style = remember(prefs, c) { readingStyle(prefs, c) }
    val sel = panel?.let { Triple(it.key.segmentId, it.local.start, it.local.end) }
    LaunchedEffect(panel != null) { if (panel != null) { kotlinx.coroutines.delay(700); state.warmTts() } }
    val density = LocalDensity.current
    fun onTap(pi: Int, segId: String, sentence: String, tokenIdx: Int, tapYInText: Float) {
        val local = state.wordLookup.lookupAt(sentence, tokenIdx) ?: return
        state.lookup.tap(segId, v.versionNo, sentence, local)
        state.record(EventType.LOOKUP, local.entry?.headword ?: local.surface, article.id, article.isDemo, null)
        // 防遮挡：只有点中的词落在下半屏（会被底部查词面板盖住）时，才向下滚动把它移到上方约 32% 处；
        // 绝不向上回滚，也不滚动时不记录位置，关闭面板时就不会跳回。
        if (wide) return
        val info = list.layoutInfo
        val paraId = v.paragraphs.getOrNull(pi)?.id ?: return
        val item = info.visibleItemsInfo.firstOrNull { it.key == paraId } ?: return
        val viewportHeight = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
        if (viewportHeight <= 0f) return
        // 段落顶部有 10.dp 内边距，tapYInText 为所点行的底部
        val tappedY = item.offset - info.viewportStartOffset + with(density) { 10.dp.toPx() } + tapYInText
        if (tappedY <= viewportHeight * 0.45f) return
        val delta = tappedY - viewportHeight * 0.32f
        if (delta <= 0f) return
        if (savedScroll == null) savedScroll = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        scope.launch { list.animateScrollBy(delta) }
    }
    val onTapLatest by rememberUpdatedState<(Int, String, String, Int, Float) -> Unit>(::onTap)
    fun close() { state.lookup.close(); savedScroll?.let { (i, o) -> scope.launch { list.scrollToItem(i, o) } }; savedScroll = null }
    fun savePosition() {
        val (i, offset) = savedScroll ?: (list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
        state.rememberReading(state.translationKey(article), i, offset)
    }
    DisposableEffect(list, v) { onDispose { savePosition() } }
    LaunchedEffect(list, v) {
        snapshotFlow { list.isScrollInProgress to (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) }
            .collect { (scrolling, last) ->
                if (!scrolling && last >= 0 && savedScroll == null) {
                    savePosition()
                    val fraction = last.coerceAtMost(v.paragraphs.size).toFloat() / v.paragraphs.size.coerceAtLeast(1)
                    if (fraction > (state.readProgress.value[article.id] ?: 0f)) state.setReadProgress(article.id, fraction)
                }
            }
    }
    LaunchedEffect(version) { state.prefetchSenses(article) }
    val trAll by state.translations.collectAsState(); val shownTr by state.showTranslation.collectAsState()
    val tk = state.translationKey(article); val tr = trAll[tk]; val showTr = tk in shownTr && tr != null
    Row(Modifier.fillMaxSize()) {
        LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(horizontal = edge, vertical = 16.dp)) {
            if (toolsOpen) item(key = "translate-bar", contentType = "translate-bar") { Column {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton({ historyOpen = true }) { Text("AI 学习记录") }
                    TextButton({ overview = true }) { Text("文章概览") }
                    TextButton(immerse) { Text("沉浸阅读") }
                    HelpButton(state)
                }
                SourcePanel(article)
                TranslateBar(state, article)
            } }
            itemsIndexed(v.paragraphs, key = { _, p -> p.id }, contentType = { _, _ -> "paragraph" }) { pi, p ->
                val pl = paraLayouts.getValue(p.id)
                val mySel = sel?.takeIf { s -> pl.hasSegment(s.first) }
                // 只在本段的词状态 / 筛选 / 配色 / 本段高亮变化时重建；滚动和点别的段不会重算
                val text = remember(pl, statuses, filter, c, mySel) { pl.annotated(statuses.getValue(p.id), filter, c, mySel) }
                var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                val zh = if (showTr) tr?.getOrNull(pi) else null
                val activePara = mySel != null
                // 选中段落只加底色和左侧竖线（竖线画在内边距里），内边距与文字宽度保持不变，避免点词时重新折行
                val accent = c.primary
                Row(
                    Modifier.fillMaxWidth()
                        .then(if (activePara) Modifier.clip(RoundedCornerShape(12.dp)).background(c.sageSoft.copy(alpha = 0.5f)).drawBehind {
                            val barW = 3.dp.toPx(); val barH = 26.dp.toPx()
                            val x = if (layoutDirection == LayoutDirection.Ltr) 0.5.dp.toPx() else size.width - 0.5.dp.toPx() - barW
                            drawRoundRect(accent, topLeft = Offset(x, 14.dp.toPx()), size = Size(barW, barH), cornerRadius = CornerRadius(barW / 2f))
                        } else Modifier)
                        .padding(horizontal = 4.dp, vertical = 10.dp)
                ) {
                Column(Modifier.weight(1f)) {
                Text(text, style = style, onTextLayout = { layout = it },
                    modifier = Modifier.semantics { contentDescription = pl.text }.pointerInput(pl) {
                        detectTapGestures { pos ->
                            val off = layout?.getOffsetForPosition(pos) ?: return@detectTapGestures
                            val (seg, ti) = pl.hit(off) ?: return@detectTapGestures
                            val tapY = layout?.let { lr -> lr.getLineBottom(lr.getLineForOffset(off)) } ?: pos.y
                            onTapLatest(pi, seg.id, seg.text, ti, tapY)
                        }
                    })
                var reveal by remember(zh) { mutableStateOf(true) }
                if (toolsOpen || zh != null) Row {
                    if (toolsOpen && p.segments.isNotEmpty()) TextButton({ deep = pi }) { Text("逐句精读") }
                    if (zh != null) TextButton({ reveal = !reveal }) { Text(if (reveal) "收起译文" else "查看译文") }
                }
                if (zh != null && reveal) Text(zh, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = androidx.compose.ui.unit.TextUnit(1.6f, androidx.compose.ui.unit.TextUnitType.Em)), color = c.text2,
                    modifier = Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.sageSoft).padding(horizontal = 14.dp, vertical = 12.dp))
                }
                }
            }
            item(key = "summary") {
                val pendingFixes = article.corrections.filter { it.key.versionNo == v.versionNo && !it.fixed }.distinctBy { it.key }.size
                val statsLine = buildString {
                    append("${v.segments.size} 句 · ${articleCardCount(state, article)} 张闪卡")
                    if (pendingFixes > 0) append(" · 待改 ${pendingFixes} 处")
                }
                val completed = article.readingStatus == "COMPLETED"
                Column(Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 44.dp)) {
                    HorizontalDivider(color = c.line.copy(alpha = 0.45f), thickness = 0.5.dp)
                    Spacer(Modifier.height(16.dp))
                    Text(statsLine, style = MaterialTheme.typography.bodySmall, color = c.text2)
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!article.isDemo) {
                            AnimatedContent(completed, label = "read-done") { isDone ->
                                if (!isDone) {
                                    YButton("标记为已完成", kind = ButtonKind.SECONDARY, compact = true) {
                                        state.setStatus(setOf(article.id), app.yejian.english.domain.space.ReadingStatus.COMPLETED)
                                    }
                                } else {
                                    Row(
                                        Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(Radii.pill))
                                            .background(c.successSoft).padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.Check, null, Modifier.size(16.dp), tint = c.success)
                                        Spacer(Modifier.width(6.dp))
                                        Text("已读完", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = c.success)
                                    }
                                }
                            }
                        }
                        TextButton({ scope.launch { list.scrollToItem(0) } }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("回到开头", color = c.text2)
                        }
                    }
                }
            }
        }
        val pp = panel
        if (wide && pp != null) Surface(Modifier.width(320.dp).fillMaxHeight(), color = c.surface, border = BorderStroke(1.dp, c.line.copy(alpha = 0.7f))) { LookupPanelContent(state, article, pp, ::close) }
    }
    val pp = panel
    if (!wide && pp != null) ModalBottomSheet({ close() }, containerColor = c.surface, shape = RoundedCornerShape(topStart = Radii.sheet, topEnd = Radii.sheet), dragHandle = { SheetHandle() }) {
        LookupPanelContent(state, article, pp, ::close)
    }
}

@Composable
fun LookupPanelContent(state: AppState, article: Article, p: LookupPanel, onClose: () -> Unit) {
    val c = LocalYejian.current
    // v1.0.22：关闭查词浮层时停止朗读
    DisposableEffect(Unit) { onDispose { state.stopSpeak() } }

    var picked by remember(p.requestId) { mutableStateOf<String?>(null) }
    var moreOpen by remember(p.requestId) { mutableStateOf(false) }
    val e = p.local.entry
    val word = e?.headword ?: p.local.surface
    val known = remember(p.requestId, state.cardsVersion.collectAsState().value) {
        state.book.cards.values.filter { !it.excluded && it.isDemo == article.isDemo && it.point.headword.equals(word, true) }
    }
    val phonetic = remember(word, e?.phonetic) {
        val raw = e?.phonetic?.takeIf { it.isNotBlank() } ?: state.dict.lookup(word).firstOrNull { it.phonetic.isNotBlank() }?.phonetic.orEmpty()
        raw.trim().trim('/').let { if (it.isBlank()) "" else "/$it/" }
    }
    val wv by state.wordsVersion.collectAsState()
    val bookmarked = remember(word, wv) { state.wordBook.explicit(word) == WordStatus.MARKED_UNKNOWN }
    val binding = e?.let { SenseBinder.bind(it, (p.ai as? AiSenseState.Ready)?.result, picked) }
    val occurrence = Occurrence(article.id, app.yejian.english.domain.article.SpanAnchor(p.key.segmentId, p.local.start, p.local.end, p.key.versionNo), p.local.surface)
    val added = known.any { it.mode == CardMode.RECOGNIZE && it.point == binding?.point && occurrence in it.occurrences }

    Column(Modifier.navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp).verticalScroll(rememberScrollState())) {
        // 词头 + 喇叭发音 + 右侧书签
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (p.local.isPhrase && e != null && !p.local.surface.equals(e.headword, ignoreCase = true)) "${p.local.surface} → ${e.headword}" else word,
                style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium, fontSize = 29.sp),
                color = c.text,
                modifier = Modifier.weight(1f, fill = false)
            )
            IconButton({ state.speak(word) }, Modifier.size(40.dp)) {
                Icon(androidx.compose.ui.res.painterResource(app.yejian.english.R.drawable.paper_speaker), "发音", Modifier.size(20.dp), tint = c.text2)
            }
            Spacer(Modifier.weight(1f))
            IconButton({
                state.markWord(word, if (bookmarked) WordStatus.UNKNOWN else WordStatus.MARKED_UNKNOWN)
            }, Modifier.size(40.dp)) {
                Icon(
                    androidx.compose.ui.res.painterResource(if (bookmarked) app.yejian.english.R.drawable.paper_bookmark_filled else app.yejian.english.R.drawable.paper_bookmark),
                    if (bookmarked) "取消标记不懂" else "标记不懂",
                    Modifier.size(20.dp),
                    tint = if (bookmarked) c.primary else c.text2
                )
            }
        }
        if (phonetic.isNotEmpty()) {
            Text(
                phonetic,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                color = c.text2,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(c.bgAlt)
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
        if (e != null && e.senses.isNotEmpty()) {
            val firstSense = e.senses.first()
            Text(buildAnnotatedString {
                if (e.pos.isNotBlank()) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Serif, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, color = c.text)) {
                        append(e.pos.trimEnd('.') + ". ")
                    }
                }
                append(firstSense.zh)
            }, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp), color = c.text)
        } else {
            Caption(if (!state.dict.ready) "词典正在加载，稍等一下会自动显示…" else "本地词典未收录此词，可展开查看 AI 语境义")
        }
        if (p.ai is AiSenseState.Ready) {
            val ready = p.ai as AiSenseState.Ready
            Text(ready.result.contextMeaningZh, style = MaterialTheme.typography.bodyMedium, color = c.primary, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = {
                    val b = binding ?: return@TextButton
                    if (b.needsConfirm) { moreOpen = true; return@TextButton }
                    val cand = Candidate(b.point, b.senseZh, listOf(occurrence), false)
                    val plan = state.book.plan(listOf(cand), CardMode.RECOGNIZE, article.isDemo)
                    state.commitCards("lookup:" + java.util.UUID.randomUUID(), plan, CardMode.RECOGNIZE, article.isDemo)
                },
                enabled = !added && binding != null,
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 6.dp)
            ) {
                Text(
                    when {
                        added -> "✓ 已加入闪卡"
                        binding?.needsConfirm == true -> "+ 选择义项并加入闪卡"
                        else -> "+ 加入闪卡"
                    },
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = if (added) c.text2 else c.primary
                )
            }
            Spacer(Modifier.weight(1f))
            TextButton({ moreOpen = !moreOpen }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(if (moreOpen) "收起详情" else "更多释义与工具", style = MaterialTheme.typography.bodySmall, color = c.text2)
            }
        }
        if (moreOpen) {
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = c.line.copy(alpha = 0.6f))
            app.yejian.english.ui.game.AddHardWord(state, app.yejian.english.domain.game.GameWord(word, e?.senses?.firstOrNull()?.zh.orEmpty()))
            if (known.isNotEmpty()) {
                Caption("已收录 ${known.size} 张卡")
                known.forEach { card ->
                    Text(card.senseZh + " · 稳定度 " + state.scheduler.state(card.id).stability.toInt() + " 天", style = MaterialTheme.typography.bodySmall)
                    card.occurrences.forEach { o -> state.resolveOccurrence(o)?.let { Caption("${state.article(o.articleId)?.title.orEmpty()} · $it") } }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp).horizontalScroll(rememberScrollState())) {
                if (e != null && e.pos.isNotBlank()) Pill(e.pos, Tone.NEUTRAL)
                if (p.local.isPhrase) Pill("短语优先", Tone.ACCENT)
                val bv by state.banksVersion.collectAsState()
                val tags = remember(e?.headword, bv) { e?.let { state.banks.examTags(it.headword) }.orEmpty() }
                tags.forEach { Pill(it, Tone.OUTLINE) }
            }
            WordMarkRow(state, word)
            if (e != null && e.senses.size > 1) {
                Spacer(Modifier.height(6.dp))
                e.senses.forEachIndexed { i, s ->
                    Text("${i + 1}. ${s.zh}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 3.dp))
                }
                Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    e.senses.forEach { s -> YChip(s.zh, binding?.point?.senseId == s.id) { picked = s.id } }
                }
            }
            Text("来源：" + p.local.sourceLabel, style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.padding(top = 6.dp))
            if (p.local.alternatives.isNotEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                p.local.alternatives.forEach { alt -> YChip("改查 " + (alt.entry?.headword ?: alt.surface), false) { state.lookup.tap(p.key.segmentId, p.key.versionNo, p.sentence, alt) } }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)) {
                Text("本句语境义", style = MaterialTheme.typography.titleSmall, color = c.text)
                Spacer(Modifier.width(8.dp)); Pill("AI", Tone.STRONG)
            }
            when (val a = p.ai) {
                AiSenseState.NotConfigured -> {
                    Caption("还没配置 AI 模型，配好后点词会自动给出本句语境义。")
                    YButton("去设置 AI 模型", Modifier.fillMaxWidth().padding(top = 8.dp), kind = ButtonKind.SECONDARY) { state.lookup.close(); state.goAiSettings.value = true }
                }
                AiSenseState.Manual -> YButton("AI 翻译", Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY) { state.lookup.requestAi() }
                AiSenseState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.text2); Spacer(Modifier.width(8.dp)); Caption("AI 正在看这句话…") }
                is AiSenseState.Ready -> Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.sageSoft).padding(14.dp)) { Text(a.result.contextMeaningZh, style = MaterialTheme.typography.bodyLarge, color = c.text); if (a.result.evidence.isNotBlank()) Caption(a.result.evidence, Modifier.padding(top = 6.dp)) }
                is AiSenseState.Failed -> { Warn(a.message); YButton("重试", Modifier.fillMaxWidth().padding(top = 6.dp), kind = ButtonKind.SECONDARY) { state.lookup.requestAi() } }
                AiSenseState.Idle -> {}
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

/** 阅读页顶部：「AI 译文」（全文逐段翻译）+「一键语境义」（全篇生词的本句语境义），都按通用文本模型的并发数并发、结果缓存。 */
@Composable
fun TranslateBar(state: AppState, article: Article) {
    val c = LocalYejian.current
    val trAll by state.translations.collectAsState(); val busyAll by state.translating.collectAsState(); val shown by state.showTranslation.collectAsState(); val errs by state.translateError.collectAsState()
    val senseAll by state.senseBatch.collectAsState(); val av by state.aiVersion.collectAsState(); val wv by state.wordsVersion.collectAsState()
    val k = state.translationKey(article); val tr = trAll[k]; val busy = busyAll[k]; val n = article.current.paragraphs.size
    val sb = senseAll[k]
    val doneCount = tr?.count { !it.isNullOrBlank() } ?: 0
    val cacheStatus = if (sb?.running == true) 0 to 0 else remember(k, wv, av) { state.senseCacheStatus(article) }
    var hint by remember { mutableStateOf(false) }
    val conc = remember(av) { state.aiBook.concurrencyFor(app.yejian.english.ai.config.AiUse.TEXT) }
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp).shadow(if (c.isDark) 1.dp else 4.dp, RoundedCornerShape(26.dp), ambientColor = c.clay.copy(alpha = 0.16f), spotColor = c.clay.copy(alpha = 0.2f)).clip(RoundedCornerShape(26.dp)).background(c.surface).border(1.dp, c.line.copy(alpha = 0.65f), RoundedCornerShape(26.dp)).padding(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                busy != null -> YButton("翻译中 " + busy.first + "/" + busy.second, Modifier.weight(1f), kind = ButtonKind.SECONDARY, enabled = false) {}
                tr != null && doneCount >= n -> YButton(if (k in shown) "隐藏译文" else "显示译文", Modifier.weight(1f), kind = ButtonKind.SECONDARY) { state.toggleTranslation(article) }
                else -> YButton(if (doneCount > 0) "继续翻译" else "AI 译文", Modifier.weight(1f), kind = ButtonKind.SECONDARY) { hint = !state.translateArticle(article) }
            }
            if (sb?.running == true) YButton("停止", Modifier.weight(1f), kind = ButtonKind.SECONDARY) { state.stopSenseBatch(article) }
            else YButton("一键语境义", Modifier.weight(1f), kind = ButtonKind.SECONDARY) { hint = !state.startSenseBatch(article) }
        }
        if (busy != null) Caption("正在翻译 " + busy.first + "/" + busy.second + " 段（并发 " + conc + "）…", Modifier.padding(top = 6.dp))
        if (sb?.running == true) {
            Caption("正在解析语境义 " + sb.done + "/" + sb.total + "（并发 " + sb.concurrency + "）…", Modifier.padding(top = 6.dp))
            ThinProgress(if (sb.total == 0) 1f else sb.done.toFloat() / sb.total, Modifier.padding(top = 6.dp), height = 5.dp, color = c.gold, trackColor = c.track)
        } else if (cacheStatus.first > 0) Caption("已缓存 " + cacheStatus.first + "/" + cacheStatus.second + " 词的本句语境义，点词秒出", Modifier.padding(top = 6.dp))
        if (hint && !state.aiConfigured()) {
            Caption("还没配置 AI 模型：到「设置 → AI 模型」添加服务商并选好通用文本模型，就能一键翻译全文、一键解析语境义。", Modifier.padding(top = 6.dp))
            YButton("去设置 AI 模型", Modifier.fillMaxWidth().padding(top = 6.dp), kind = ButtonKind.SECONDARY) { state.goAiSettings.value = true }
        }
        errs[k]?.let { Warn(it) }
        sb?.error?.takeIf { sb.running.not() }?.let { Warn(it) }
        if (tr != null && doneCount >= n && busy == null) Caption("译文已缓存，再次打开不重复消耗 Token", Modifier.padding(top = 4.dp))
    }
}

@Composable
fun CardsTab(state: AppState, article: Article, edge: androidx.compose.ui.unit.Dp) {
    val c = LocalYejian.current
    val ver by state.cardsVersion.collectAsState()
    val ready by state.dictReady.collectAsState()
    var studying by rememberSaveable(article.id) { mutableStateOf(false) }
    val articleCardIds = remember(ver,article.id) { state.book.cards.values.filter { card -> !card.excluded && card.occurrences.any { it.articleId == article.id } }.map { it.id }.toSet() }
    var batchQueue by rememberSaveable(article.id) { mutableStateOf<List<String>?>(null) }
    if (studying) {
        StudyView(state, article, articleCardIds, edge, supplied=batchQueue, scopeIds=setOf(article.id)) {
            studying = false
            batchQueue = null
        }
        return
    }
    // 词典加载完成后重新生成（v1.0.7 的 bug：只在词典没加载时算了一次，只剩 hope）
    val base = remember(article.id,article.current.versionNo,ready,ver) {
        val hints = state.book.cards.values.filter { !it.excluded && it.mode == CardMode.RECOGNIZE && it.isDemo == article.isDemo }
            .flatMap { card -> card.occurrences.filter { it.articleId == article.id && it.anchor.versionNo == article.current.versionNo }
                .mapNotNull { o -> card.point.senseId?.let { "${o.anchor.segmentId}:${o.anchor.start}" to it } } }
            .groupBy({it.first},{it.second}).mapNotNull { (k,v) -> v.distinct().singleOrNull()?.let { k to it } }.toMap()
        state.candidateGen.generate(article.id,article.current,hints)
    }
    var ranked by remember(article.current.versionNo, ready) { mutableStateOf<List<String>?>(null) }
    var regen by remember(article.current.versionNo, ready) { mutableIntStateOf(0) }
    val focusKey = remember(base) { state.focusKey(article.id, article.current.versionNo, base, article.current.fullText) }
    LaunchedEffect(article.current.versionNo, ready, regen) {
        // 异步 AI 重点排序：不阻塞主线程；离线时降级为本地完整清单。按文章缓存：文章没改就不再请求（「重新生成」才再问）
        if (regen > 0) ranked = null
        ranked = if (!state.online) emptyList() else state.rankFocus(base, article.current.fullText, focusKey, refresh = regen > 0)
    }
    val cands = remember(base, ranked) { state.candidateGen.overlayAi(base, ranked.orEmpty()) }
    // 默认显示全部候选（整篇文章的词）；「AI 重点」只是筛选
    val sel = rememberSaveable(article.id, article.current.versionNo,
        saver = androidx.compose.runtime.saveable.listSaver<SelectionState,String>(
            save = { listOf(it.showAiOnly.toString()) + it.selected },
            restore = { saved -> SelectionState(cands).apply { showAiOnly = saved.first().toBoolean(); selected.addAll(saved.drop(1)) } }
        )) { SelectionState(cands).also { it.showAiOnly = false } }
    sel.all = cands
    var tick by remember { mutableIntStateOf(0) }
    var lastBatch by remember(state.cardFailures.collectAsState().value) { mutableStateOf<Pair<String, BatchResult>?>(null) }
    var confirm by remember { mutableStateOf<DedupPlan?>(null) }
    var hideOld by rememberSaveable(article.id) { mutableStateOf(false) }
    var expanded by rememberSaveable(article.id) { mutableStateOf(setOf(0)) }
    val selection = remember(sel,tick,cands,ready) {
        if (ready) sel.selected.retainAll(cands.mapTo(hashSetOf()) { it.point.key })
        sel.selected.toSet()
    }
    var search by rememberSaveable(article.id) { mutableStateOf("") }
    val needle = search.trim()
    var foldedMatches by remember(needle) { mutableStateOf(emptySet<Int>()) }
    var rf by rememberSaveable(article.id) { mutableStateOf(ReadFilter.ALL) }
    val lem = remember(ver) { state.cardLemmas() }
    val existing = remember(ver) { state.book.cards.values.filter { !it.excluded && it.isDemo == article.isDemo && it.mode == CardMode.RECOGNIZE }.map { it.point }.toSet() }
    val headwords = remember(existing) { existing.mapTo(hashSetOf()) { it.headword } }
    val vis = sel.visible().filter { cand -> !hideOld || cand.point !in existing }
        .filter { cand -> val ws = state.wordBook.effective(cand.point.headword, lem)
            when (rf) { ReadFilter.ALL -> true; ReadFilter.HIDE_FAMILIAR -> ws != WordStatus.KNOWN || (cand.point.headword in headwords && cand.point !in existing); ReadFilter.MARKED_ONLY -> ws == WordStatus.MARKED_UNKNOWN } }
        .filter { needle.isEmpty() || it.point.headword.contains(needle,true) || it.senseZh.contains(needle) }
    val groups = remember(article.current,vis) { ParagraphGroups.of(article.current, vis) }
    fun isNewWord(cand: Candidate): Boolean {
        val newSense = cand.point.headword in headwords && cand.point !in existing
        return newSense || state.wordBook.effective(cand.point.headword, lem) != WordStatus.KNOWN
    }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f),contentPadding = PaddingValues(horizontal = edge, vertical = 12.dp)) {
            item {
                if (!article.isDemo) ReviewEntry(state)
                LabelWithHelp("本文卡片 ${articleCardIds.size} 张", "同一考点（词 + 词性 + 义项）在所有文章中只建一张卡，新文章里再遇到会自动「复用」并追加出处；复习进度全局共享。")
                if (articleCardIds.isNotEmpty()) PrimaryButton("开始学习（${articleCardIds.size} 张）", Modifier.fillMaxWidth().padding(vertical = 8.dp)) { studying = true }
                SectionTitle("候选词 · ${vis.size} / ${cands.size}")
                ShelfSearchField(search,{ search = it },"搜索英文或中文释义",Modifier.padding(bottom=8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    YChip("不限掌握程度",rf==ReadFilter.ALL) { rf=ReadFilter.ALL }
                    YChip("只看不懂",rf==ReadFilter.MARKED_ONLY) { rf=ReadFilter.MARKED_ONLY }
                    YChip("隐藏熟词",rf==ReadFilter.HIDE_FAMILIAR) { rf=ReadFilter.HIDE_FAMILIAR }
                }
                if (!ready) Caption("词典加载中，加载完成后会自动补全释义…")
                if (ranked == null) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = c.text2); Spacer(Modifier.width(8.dp)); Caption("AI 正在挑重点…") }
                Segmented(listOf(true to "AI 重点", false to "全部"), sel.showAiOnly, { sel.showAiOnly = it; tick++ }, Modifier.fillMaxWidth())
                if (sel.showAiOnly && state.online && state.aiConfigured()) Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Caption("按文章缓存，不重复请求", Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    YButton("重新生成", kind = ButtonKind.SECONDARY, compact = true, enabled = ranked != null) { regen++ }
                }
                if (sel.showAiOnly && ranked != null && cands.none { it.aiFocus }) Caption(if (state.aiConfigured()) "AI 这次没挑出重点，切到「全部」看整篇的词" else "配置 AI 模型后，AI 会从整篇里挑出重点词", Modifier.padding(top = 6.dp))
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YButton("全选当前", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true) { sel.selectAll(vis); tick++ }
                    YButton("仅选生词", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true) { sel.selectOnly(vis, ::isNewWord); tick++ }
                    YButton("清空", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true) { sel.clear(); tick++ }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) { Text("隐藏已有的相同义项", style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f)); Switch(hideOld, { hideOld = it }, colors = ySwitchColors()) }
            }
            groups.forEach { g ->
                val open = if (needle.isEmpty()) g.index in expanded else g.index !in foldedMatches
                val selN = g.candidates.count { it.point.key in selection }
                item(key = "pg-" + g.paragraphId) {
                    Surface(color = c.surface, shape = RoundedCornerShape(26.dp), border = BorderStroke(1.dp, c.line.copy(alpha = 0.65f)), shadowElevation = if (c.isDark) 1.dp else 4.dp, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                        Column(Modifier.animateContentSize()) {
                            Row(Modifier.fillMaxWidth().clickable {
                                if (needle.isEmpty()) expanded = if (open) expanded - g.index else expanded + g.index
                                else foldedMatches = if (open) foldedMatches + g.index else foldedMatches - g.index
                            }.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("第 ${g.index + 1} 段", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = c.text)
                                    Text(g.preview, style = MaterialTheme.typography.bodySmall, color = c.text2, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    Text("${g.candidates.size} 词 · 已选 $selN", style = MaterialTheme.typography.labelSmall, color = if (selN > 0) c.sage else c.text2, modifier = Modifier.padding(top = 2.dp))
                                }
                                YButton(if (selN == g.candidates.size) "取消本段" else "全选本段", kind = ButtonKind.SECONDARY, compact = true) { sel.toggleGroup(g.candidates); tick++ }
                                Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, if (open) "收起" else "展开", tint = c.text2, modifier = Modifier.padding(start = 4.dp).size(28.dp))
                            }
                            if (open) {
                                HorizontalDivider(color = c.line, thickness = 0.5.dp)
                                g.candidates.forEach { cand ->
                                    val checked = cand.point.key in selection
                                    Row(Modifier.fillMaxWidth().clickable { sel.toggle(cand.point.key); tick++ }.heightIn(min = 56.dp).padding(end = 8.dp, top = 4.dp, bottom = 4.dp).semantics(mergeDescendants = true) { stateDescription = if (checked) "已选" else "未选" }, verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked, { sel.toggle(cand.point.key); tick++ }, colors = CheckboxDefaults.colors(checkedColor = c.hero, checkmarkColor = c.onHero, uncheckedColor = c.line))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text(cand.point.headword, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold), color = c.text)
                                                if (cand.aiFocus) Pill("AI 重点", Tone.STRONG)
                                                if (cand.point.headword in headwords) Pill(if (cand.point in existing) "已有卡" else "熟词新义", Tone.ACCENT)
                                            }
                                            Text(cand.senseZh, style = MaterialTheme.typography.bodySmall, color = c.text2, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                        }
                                        WordMarkChips(state, cand.point.headword) { tick++ }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                if (groups.isEmpty()) YCard { Caption(if (cands.isEmpty()) "这篇文章没有可制卡的词" else "当前筛选下没有候选词") }
                if (!state.online) Caption("离线：候选来自本地词典，AI 重点排序不可用")
                Spacer(Modifier.height(24.dp))
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal=edge,vertical=4.dp)) {
            val visibleKeys = vis.mapTo(hashSetOf()) { it.point.key }
            val hidden = selection.count { it !in visibleKeys }
            if (hidden > 0) Row(verticalAlignment=Alignment.CenterVertically) {
                Caption("含 $hidden 项隐藏选择",Modifier.weight(1f))
                TextButton({ sel.selected.retainAll(visibleKeys); tick++ }) { Text("取消隐藏项") }
            }
            if (state.savingCards.collectAsState().value > 0) Caption("正在保存闪卡…")
            else if (selection.isNotEmpty()) PrimaryButton("制卡（已选 ${selection.size}）", Modifier.fillMaxWidth().padding(bottom = 12.dp), enabled = sel.selected.isNotEmpty()) {
                confirm = state.book.plan(cands.filter { it.point.key in sel.selected }, CardMode.RECOGNIZE, article.isDemo)
            }
            else lastBatch?.let { (id, r) ->
                Row(verticalAlignment = Alignment.CenterVertically) { Caption("新建 ${r.created.size} 张 · 新增 ${r.reusedLinks.size} 处出处", Modifier.weight(1f)); TextButton({ state.undoBatch(id, r); lastBatch = null }) { Text("撤销本批", color = c.text) } }
                if (r.created.isNotEmpty()) PrimaryButton("学习本批新卡 · ${r.created.size} 张",Modifier.fillMaxWidth()) {
                    batchQueue = r.created
                    studying = true
                }
            }
        }
    }
    confirm?.let { initial ->
        CardConfirmation(state,initial,article.isDemo,{ confirm = null }) { plan ->
            val id = "batch:" + java.util.UUID.randomUUID()
            val submitted=sel.selected.toSet()
            lastBatch = id to state.commitCards(id,plan,CardMode.RECOGNIZE,article.isDemo) {
                sel.selected.removeAll(submitted)
                tick++
            }
            confirm = null
        }
    }
}

@Composable
fun StudyView(state: AppState, article: Article?, articleCardIds: Set<String>, edge: androidx.compose.ui.unit.Dp, supplied: List<String>? = null, scopeIds: Set<String>? = null, freeOnly: Boolean = false, onExit: () -> Unit) {
    val c = LocalYejian.current
    // v1.0.22：离开闪卡学习时停止朗读
    DisposableEffect(Unit) { onDispose { state.stopSpeak() } }
    var kindIdx by rememberSaveable {
        mutableIntStateOf(when {
            supplied != null -> 0
            articleCardIds.any { state.scheduler.state(it).isNew } -> 1
            state.scheduler.queue(QueueKind.ARTICLE_DUE,articleCardIds,articleCardIds,System.currentTimeMillis(),state.endOfToday(System.currentTimeMillis())).isNotEmpty() -> 2
            else -> 3
        })
    }
    val kind = if (freeOnly) QueueKind.FREE_PRACTICE else QueueKind.entries[kindIdx]
    val now = System.currentTimeMillis()
    val queue = rememberSaveable(kindIdx) { supplied ?: if (kind == QueueKind.DUE_TODAY && article?.isDemo != true) state.dueQueue(state.scopeArticleIds(), now) else state.scheduler.queue(if (kind == QueueKind.DUE_TODAY) QueueKind.ARTICLE_DUE else kind, articleCardIds, articleCardIds, now, state.endOfToday(now)) }
    var idx by rememberSaveable(kindIdx) { mutableIntStateOf(0) }
    var flipped by rememberSaveable(kindIdx, idx) { mutableStateOf(false) }
    var done by rememberSaveable(kindIdx) { mutableIntStateOf(0) }
    val reviewScope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var writeError by remember(kindIdx) { mutableStateOf("") }
    var undoIds by rememberSaveable(kindIdx) { mutableStateOf(listOf<String>()) }
    val history = remember(kindIdx) {
        mutableStateListOf<ReviewRecord>().apply { addAll(undoIds.mapNotNull(state::reviewById)) }
    }
    var showLog by rememberSaveable { mutableStateOf(false) }
    if (showLog) ReviewHome(state) { showLog=false }
    var missed by rememberSaveable(kindIdx) { mutableStateOf(listOf<String>()) }
    var cloze by rememberSaveable { mutableStateOf(false) }
    var picture by rememberSaveable { mutableStateOf(false) }
    var drill by rememberSaveable(kindIdx) { mutableStateOf(false) }
    var spelling by remember(kindIdx) { mutableStateOf(false) }
    if (drill) {
        StudyView(state, article, emptySet(), edge, missed, scopeIds, true) { drill = false }
        return
    }
    if (spelling) ReviewGame(state, missed) { spelling = false }
    BackHandler(onBack = onExit)
    @Composable fun undoButton() {
        val free = kind == QueueKind.FREE_PRACTICE
        if (idx > 0 && (free || history.isNotEmpty())) TextButton({
            if (saving || idx == 0) return@TextButton
            saving = true
            reviewScope.launch {
                try {
                    writeError = ""
                    if (!free && history.lastOrNull()?.let { state.undoRate(it) } != true) {
                        writeError = "撤销失败，排期未改变。请检查存储空间后重试。"
                        return@launch
                    }
                    if (!free) { history.removeAt(history.lastIndex); undoIds = history.mapNotNull(state::reviewId) }
                    idx--; done = (done - 1).coerceAtLeast(0); flipped = false
                    missed = missed - queue[idx]
                    if (!free) state.suggestions.dismiss("again:" + queue[idx])
                } finally { saving = false }
            }
        }) { Text(if (free) "返回上一张" else "撤销上一张") }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = edge)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp).horizontalScroll(rememberScrollState())) {
            if (supplied != null) QuietButton(if (freeOnly) "返回" else if (article != null) "返回候选" else "返回") { onExit() } else listOf("今天到期", "本文新卡", "本文到期", "自由练习").forEachIndexed { i, l -> if (i != 0 || article?.isDemo != true) YChip(l, kindIdx == i) { if (!saving) kindIdx = i } }
        }
        if (writeError.isNotBlank()) Warn(writeError)
        if (kind == QueueKind.FREE_PRACTICE) Caption("自由练习不改变排期")
        val id = queue.getOrNull(idx)
        val card = id?.let { state.book.cards[it] }
        if (card == null) {
            val accuracy = if (done > 0) ((done - missed.size).coerceAtLeast(0) * 100 / done) else 100
            val animScale = remember { Animatable(0.94f) }
            val animAlpha = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                animAlpha.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
                animScale.animateTo(1f, tween(240, easing = FastOutSlowInEasing))
            }
            Column(Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                        .graphicsLayer { alpha = animAlpha.value; scaleX = animScale.value; scaleY = animScale.value },
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Spacer(Modifier.height(12.dp))
                    YCard(padding = 24.dp) {
                        if (queue.isEmpty()) {
                            Text("当前没有待学卡片", style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                            Spacer(Modifier.height(6.dp))
                            Text("休息一下，或去读一篇新文章。", style = MaterialTheme.typography.bodyMedium, color = c.text2)
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.size(28.dp).clip(CircleShape).background(c.successSoft), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Check, null, Modifier.size(16.dp), tint = c.success)
                                }
                                Text("这一组完成了", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                            }
                            Spacer(Modifier.height(20.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Bottom) {
                                Column {
                                    Text("$done", style = MaterialTheme.typography.displayMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = c.text)
                                    Text("本次复习词数", style = MaterialTheme.typography.bodySmall, color = c.text2)
                                }
                                Column {
                                    Text("${accuracy}%", style = MaterialTheme.typography.displayMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = c.primary)
                                    Text("正确率", style = MaterialTheme.typography.bodySmall, color = c.text2)
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                            HorizontalDivider(color = c.line.copy(alpha = 0.45f), thickness = 0.5.dp)
                            Spacer(Modifier.height(12.dp))
                            Text("记住 ${(done - missed.size).coerceAtLeast(0)} 张 · 忘记 ${missed.size} 张", style = MaterialTheme.typography.bodyMedium, color = c.text2)
                            if (kind != QueueKind.FREE_PRACTICE && done > 0) {
                                val next = queue.take(idx).mapNotNull { state.scheduler.state(it).due }.minOrNull()
                                if (next != null) Text("本组下次复习 · " + reviewTime(next), style = MaterialTheme.typography.bodySmall, color = c.text3, modifier = Modifier.padding(top = 4.dp))
                                if (article?.isDemo != true) {
                                    TextButton({ showLog = true }, contentPadding = PaddingValues(0.dp)) { Text("查看学习日志") }
                                } else Caption("示例不计入正式学习日志")
                            }
                        }
                    }
                    if (missed.isNotEmpty() && !freeOnly) {
                        YCard(padding = 16.dp) {
                            Text("本轮忘记 ${missed.size} 张", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium), color = c.text)
                            Caption("加练不改变复习排期", Modifier.padding(top = 2.dp))
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                YButton("只练忘记的卡片", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true) { drill = true }
                                YButton("拼写加练", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true) { spelling = true }
                            }
                        }
                    }
                    undoButton()
                }
                PrimaryButton(if (supplied == null) "返回候选" else "完成", Modifier.fillMaxWidth().padding(vertical = 10.dp)) { onExit() }
            }
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Caption("第 ${idx + 1} / ${queue.size} 张")
            Spacer(Modifier.width(12.dp))
            ThinProgress(if (queue.isEmpty()) 0f else idx.toFloat() / queue.size, Modifier.weight(1f), height = 5.dp, color = c.gold, trackColor = c.track)
            Spacer(Modifier.width(8.dp))
            undoButton()
        }
        val sources = card.occurrences.filter { state.article(it.articleId) != null }
        val scope = if (supplied != null) scopeIds else if (kind == QueueKind.DUE_TODAY) state.scopeArticleIds() else setOfNotNull(article?.id)
        val occ = sources.filter { scope == null || it.articleId in scope }.sortedByDescending { it.articleId == article?.id }
            .firstOrNull { state.resolveOccurrence(it) != null }
        val seg = occ?.let(state::resolveOccurrence)
        val faces = remember(card.id, seg, state.dictReady.collectAsState().value) { CardFaceBuilder.build(
            card.copy(occurrences = listOfNotNull(occ) + sources.filter { it != occ }), seg, state.dict, state.dict.full, state.banks.examTags(card.point.headword)) }
        val scroll = rememberScrollState()
        LaunchedEffect(kindIdx,idx,flipped) { scroll.scrollTo(0) }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (card.mode != CardMode.SPELL) YChip("原句挖空", cloze) { cloze = !cloze }
                YChip("背面配图", picture) { picture = !picture }
            }
            var spellingDraft by rememberSaveable(card.id) { mutableStateOf("") }
            if (card.mode == CardMode.SPELL && !flipped) {
                YCard {
                    Caption("拼写卡 · 根据释义回想英文")
                    Text(card.senseZh,style=MaterialTheme.typography.titleLarge)
                    OutlinedTextField(spellingDraft,{ spellingDraft=it },Modifier.fillMaxWidth(),singleLine=true,label={Text("试着拼写，也可以先默想")})
                }
            } else if (cloze && !flipped && seg != null && faces.front.cloze != seg) {
                YCard(onClick = { flipped = true }) {
                    Text(faces.front.cloze, style = MaterialTheme.typography.titleLarge)
                    Caption("想一想，空格里应该填什么？")
                }
            } else {
                if (cloze && !flipped && seg == null) Caption("这张卡没有可核对的原句，已切换到单词。")
                if (card.mode == CardMode.SPELL && spellingDraft.isNotBlank()) {
                    Caption(if (spellingDraft.trim().equals(card.point.headword,true)) "拼写正确" else "你的拼写：$spellingDraft")
                }
                FlashcardView(state, faces, flipped, card.senseZh) { flipped = !flipped }
            }
            if (flipped) {
                if (picture) {
                    val w = app.yejian.english.domain.game.GameWord(card.point.headword, card.senseZh, card.point.pos)
                    val bytes by produceState<ByteArray?>(null, w.key) {
                        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            state.gameImageCache.find(w)?.let { state.gameImageCache.bytes(it) }
                        }
                    }
                    if (bytes != null) app.yejian.english.ui.game.BytesThumb(w.key, 112.dp) { bytes }
                    else Caption("仅显示本机已有配图")
                }
                val stats = state.scheduler.state(card.id)
                Caption("已复习 ${stats.reps} 次 · 遗忘 ${stats.lapses} 次")
                var expanded by remember(card.id) { mutableStateOf(false) }
                TextButton({ expanded = !expanded }) { Text(if (expanded) "收起出处" else "查看出处 · ${sources.size}") }
                if (expanded) sources.forEach { o ->
                    Caption(state.article(o.articleId)?.title.orEmpty())
                    Text(state.resolveOccurrence(o) ?: "原句不可用")
                }
            }
        }
        HorizontalDivider(color=c.line)
        Spacer(Modifier.height(8.dp))
        if (!flipped) PrimaryButton("查看答案", Modifier.fillMaxWidth()) { flipped = true }
        else {
            val preview = state.scheduler.fsrs.preview(state.scheduler.state(card.id), now)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Rating.entries.forEachIndexed { ri, r ->
                    val days = ((preview[r]!!.due!! - now) / 86_400_000L)
                    val dayLabel = if (kind == QueueKind.FREE_PRACTICE) "不排期" else if (days < 1) "${((preview[r]!!.due!! - now) / 60000L).coerceAtLeast(1)}分钟" else "${days}天"
                    val (soft, ink) = when (ri) { 0 -> c.dangerSoft to c.danger; 1 -> c.amberSoft to c.amber; 2 -> c.sageSoft to c.primary; else -> c.successSoft to c.success }
                    Column(Modifier.weight(1f).heightIn(min = 58.dp).clip(RoundedCornerShape(16.dp)).background(soft)
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                            if (saving || queue.getOrNull(idx) != card.id) return@clickable
                            saving = true
                            reviewScope.launch {
                                try {
                                    writeError = ""
                                    if (kind != QueueKind.FREE_PRACTICE) {
                                        val rec = state.rate(card.id, r, kind, occ?.articleId, card.isDemo, helped = false)
                                        if (rec == null) {
                                            writeError = "评分未保存，请检查设备空间后重试。"
                                            return@launch
                                        }
                                        if (history.size >= app.yejian.english.domain.srs.ReviewScheduler.UNDO_LIMIT) history.removeAt(0)
                                        history.add(rec)
                                undoIds = history.mapNotNull(state::reviewId)
                                    }
                                    if (r == Rating.AGAIN) missed = missed + card.id
                                    if (!card.isDemo && kind != QueueKind.FREE_PRACTICE && r == Rating.AGAIN) state.suggestions.offer(PracticeSuggestion("again:${card.id}", "「${card.point.headword}」本次忘了", 1, 1, 0))
                                    done++; idx++
                                } finally { saving = false }
                            }
                        }.semantics { contentDescription = r.zh + " " + dayLabel }.padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text(r.zh, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = c.text)
                        Text(dayLabel, style = MaterialTheme.typography.labelSmall, color = ink)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun TranslateTab(state: AppState, article: Article, edge: androidx.compose.ui.unit.Dp) {
    val c = LocalYejian.current
    val target = remember(article.id) { state.targetDraft?.takeIf { it.articleId == article.id && it.versionNo == article.current.versionNo }.also { state.targetDraft = null } }
    var para by rememberSaveable(article.id) { mutableStateOf(target?.granularity == Granularity.PARAGRAPH) }
    var unit by rememberSaveable(article.id) { mutableIntStateOf(
        (if (para) article.current.paragraphs.map { it.id } else article.current.segments.map { it.id }).indexOf(target?.unitId.orEmpty()).coerceAtLeast(0)
    ) }
    var notebook by rememberSaveable(article.id) { mutableStateOf(false) }
    BackHandler(enabled = notebook) { notebook = false }
    val v = article.current
    val units = if (para) v.paragraphs.map { p -> p.id to p.segments.joinToString(" ") { it.text } } else v.segments.map { it.id to it.text }
    if (units.isEmpty()) { Caption("暂无可翻译的正文"); return }
    val (uid, source) = units[unit.coerceIn(0, units.size - 1)]
    val key = DraftKey(article.id, v.versionNo, if (para) Granularity.PARAGRAPH else Granularity.SENTENCE, uid)
    var text by rememberSaveable(key.toString()) { mutableStateOf(state.drafts.get(key)) }
    val gradeState = state.tasks.grades.getOrPut(key) { app.yejian.english.GradeState(source) }
    val session = gradeState.session
    var round by gradeState.round
    var cmp by gradeState.cmp
    var err by gradeState.err
    var tick by remember { mutableIntStateOf(0) }
    val av by state.aiVersion.collectAsState()
    val configured = remember(av) { state.translateCheckConfigured() }
    val simulated = state.translateCheckSimulated()
    var busy by gradeState.busy
    var noModel by remember(key) { mutableStateOf(false) }
    var retry by remember(key) { mutableStateOf<(() -> Unit)?>(null) }
    var gradedBy by gradeState.gradedBy
    // 上下文：前后各一句（逐段时为前后各一段），只帮模型理解，不参与批改
    val context = remember(key) { listOfNotNull(units.getOrNull(unit - 1)?.second?.let { "Before: " + it }, units.getOrNull(unit + 1)?.second?.let { "After: " + it }).joinToString("\n") }
    fun labelOf(g: app.yejian.english.ai.TranslationChecker.Graded) =
        if (g.simulated) "【模拟】本地测试替身结果，不是真实 AI 批改" else "批改模型：" + g.model + if (g.cached) " · 已缓存" else ""
    fun grade(roundNo: Int) {
        if (busy) return
        if (!state.online) { err = "离线：联网后再提交批改"; retry = null; return }
        val work=state.tasks.begin("翻译批改 · "+article.title,state.translationKey(article),key)
        val job=state.tasks.launch {
            var success=false
            busy = true; err = null; retry = null; noModel = false
            val draft = text
            try {
                val g = state.translationChecker.critique(key, source, draft, roundNo, context)
                fun valid() = state.article(key.articleId)?.current?.versionNo==key.versionNo && state.drafts.get(key)==draft
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if(!valid()) return@launch
                val vc = CritiqueValidator.validate(g.raw, source, draft)
                if (roundNo == 1) {
                    session.submitFirst(draft, vc); round = 1
                    if (!g.simulated) state.recordTranslation(key,false,vc.overall != Verdict.SUBSTANTIVE_ERROR)
                } else {
                    val ref = state.translationChecker.reference(key, source, context)
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if(!valid()) return@launch
                    cmp = session.submitRevision(draft, vc, ref); state.markDone(key)
                    if (!g.simulated && session.first?.overall == Verdict.SUBSTANTIVE_ERROR)
                        state.recordTranslation(key,true,vc.overall != Verdict.SUBSTANTIVE_ERROR)
                }
                if (!g.simulated && !article.isDemo) state.editCorrections(key) { it.graded(key, source, draft, vc) }
                gradedBy = labelOf(g)
                success=true
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: app.yejian.english.ai.NoTranslateModelException) { noModel = true }
            catch (e: Throwable) { err = "批改失败：" + (e.message ?: e.javaClass.simpleName) + "（草稿已保存）"; retry = { grade(roundNo) } }
            finally {
                busy = false
                state.tasks.finish(work, if(success) "已完成，可查看批改" else "批改未完成，原文或草稿可能已变化",success)
            }
        }
        gradeState.job=job
        work.cancel={ job.cancel() }
        job.start()
    }
    Column(Modifier.fillMaxSize().padding(horizontal = edge).verticalScroll(rememberScrollState()).imePadding()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
            Segmented(listOf(false to "逐句", true to "逐段"), para, { para = it; unit = 0 }, Modifier.weight(1f))
            val (d, t) = state.drafts.completed.count { it.articleId == article.id && it.versionNo == v.versionNo && it.granularity == key.granularity } to units.size; Pill("完成 $d / $t", Tone.ACCENT)
        }
        if (!article.isDemo) TextButton({ notebook = !notebook }) {
            Text(if (notebook) "收起错题本" else "错题本 · ${article.corrections.count { !it.fixed && it.key.versionNo == v.versionNo }} 个待改问题")
        }
        if (notebook) {
            if (article.corrections.isEmpty()) Caption("真实批改中的实质错误会收在这里，润色建议和模拟批改不计入。")
            article.corrections.forEach { item ->
                val k = item.key
                val isPara = k.granularity == Granularity.PARAGRAPH
                val at = if (isPara) v.paragraphs.indexOfFirst { it.id == k.unitId } else v.segments.indexOfFirst { it.id == k.unitId }
                YCard {
                    Caption(if (item.fixed) "已改正" else "待改译")
                    Text(item.source)
                    Caption("当时的译文 · ${item.draft}")
                    Caption(item.issue.hint)
                    if (k.versionNo != v.versionNo || at < 0) Caption("旧版原句，仅供回看")
                    else {
                        TextButton({ para = isPara; unit = at; notebook = false }) { Text("回到这" + if (isPara) "段" else "句") }
                        TextButton({ state.editCorrections(k) { list -> list.map { if (it == item) it.copy(retry = !it.retry) else it } } }) {
                            Text(if (item.retry) "取消再练" else "加入再练")
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ unit = (unit - 1).coerceAtLeast(0) }, enabled = unit > 0) { Text("上一" + if (para) "段" else "句", color = if (unit > 0) c.hero else c.text2, fontWeight = FontWeight.SemiBold) }
            Caption("${unit + 1} / ${units.size}"); Spacer(Modifier.weight(1f))
            TextButton({ unit = (unit + 1).coerceAtMost(units.size - 1) }, enabled = unit < units.size - 1) { Text("下一" + if (para) "段" else "句", color = if (unit < units.size - 1) c.hero else c.text2, fontWeight = FontWeight.SemiBold) }
        }
        YCard {
            Pill("原文", Tone.STRONG)
            Text(source, style = readingStyle(state.prefs.collectAsState().value, c), modifier = Modifier.padding(top = 10.dp))
        }
        Spacer(Modifier.height(12.dp))
        val draftFailures by state.draftFailures.collectAsState()
        if (key in draftFailures) TextButton({ state.saveDraft(key,text) }) {
            Text("草稿未保存，检查存储空间后点此重试",color=c.warn)
        }
        OutlinedTextField(text, { text = it; state.saveDraft(key, it) }, label = { Text(if (round == 0) "你的初译" else "改译") }, readOnly = busy, shape = RoundedCornerShape(22.dp), colors = creamFieldColors(), modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp))
        Caption("草稿自动保存")
        if (noModel || (!configured && !simulated)) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text("还没配置翻译批改模型", style = MaterialTheme.typography.bodyMedium, color = c.text2, modifier = Modifier.weight(1f))
            YButton("去设置", kind = ButtonKind.SECONDARY, compact = true) { state.goAiSettings.value = true }
        }
        err?.let { Warn(it) }
        retry?.let { r -> YButton("重试", Modifier.fillMaxWidth().padding(top = 4.dp), kind = ButtonKind.SECONDARY, enabled = !busy) { r() } }
        Spacer(Modifier.height(8.dp))
        val canGrade = configured || simulated
        when (round) {
            0 -> YButton(if (busy) "批改中…" else "提交初译", Modifier.fillMaxWidth(), enabled = text.isNotBlank() && !busy && canGrade, loading = busy) { grade(1) }
            else -> {
                val f = session.first
                if (f != null && cmp == null) {
                    SectionTitle(when (f.overall) { Verdict.CORRECT -> "意思准确，直接通过"; Verdict.POLISH_OPTIONAL -> "意思没错，可选润色"; else -> "有实质误译，请改译" })
                    gradedBy?.let { Caption(it) }
                    if (f.rejected > 0) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(20.dp)).background(c.goldSoft).border(1.dp, c.gold.copy(alpha = 0.45f), RoundedCornerShape(20.dp)).padding(14.dp)) { Pill("防泄题", Tone.STRONG); Spacer(Modifier.width(8.dp)); Text("已拦截 ${f.rejected} 条可能含答案的模型反馈", style = MaterialTheme.typography.bodySmall, color = c.text) }
                    if (round == 1) ModeHint("防剧透：先改再看参考", "第一轮只标出错误的位置与类型，不给参考译文；你改译后才显示参考译文对照，避免直接抄答案。")
                    f.issues.forEach { iss -> IssueRow(iss, session, tick) {
                        if (!simulated) state.editCorrections(key) { list -> list.filterNot { it.key == key && it.issue == iss } }
                        tick++
                    } }
                    val pending = article.corrections.filter { it.key == key && !it.fixed }
                    if (pending.isNotEmpty() && !simulated) {
                        Caption("已存入错题本，可以从「今天」继续修改。")
                        QuietButton(if (pending.all { it.retry }) "已加入再练 · 点击取消" else "加入再练", Modifier.fillMaxWidth()) {
                            state.editCorrections(key) { list -> list.map { if (it in pending) it.copy(retry = !pending.all { p -> p.retry }) else it } }
                        }
                    }
                    YButton(if (busy) "批改中…" else if (f.overall == Verdict.CORRECT) "完成并查看参考" else "提交改译", Modifier.fillMaxWidth().padding(top = 8.dp),
                        enabled = text.isNotBlank() && !busy && canGrade, loading = busy) { grade(2) }
                }
                cmp?.let { r ->
                    SectionTitle("两稿对照")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        YCard(Modifier.weight(1f), padding = 12.dp) { Pill("初译", Tone.OUTLINE); Text(r.firstDraft, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp)) }
                        YCard(Modifier.weight(1f), padding = 12.dp, emphasized = true) { Pill("改译", Tone.STRONG); Text(r.revised, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp)) }
                    }
                    Caption("改对 ${r.fixed.size} 处 · 剩余 ${r.remaining.size} 处 · 计错 ${session.countedErrors(session.second!!)}")
                    r.remaining.forEach { iss -> IssueRow(iss, session, tick) {
                        if (!simulated) state.editCorrections(key) { list -> list.filterNot { it.key == key && it.issue == iss } }
                        tick++
                    } }
                    Spacer(Modifier.height(12.dp)); Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(c.sageSoft).border(1.dp, c.sage.copy(alpha = 0.35f), RoundedCornerShape(26.dp)).padding(18.dp)) { Pill("参考译文", Tone.STRONG); Text(r.reference, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp), color = c.text, modifier = Modifier.padding(top = 10.dp)) }
                }
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
fun IssueRow(iss: Issue, session: TranslationSession, tick: Int, onChange: () -> Unit) {
    val c = LocalYejian.current
    var disputed by remember(session, iss) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(22.dp))
        .background(if (iss.verdict == Verdict.SUBSTANTIVE_ERROR) c.roseSoft else c.claySoft)
        .border(1.dp, (if (iss.verdict == Verdict.SUBSTANTIVE_ERROR) c.warn else c.clay).copy(alpha = 0.35f), RoundedCornerShape(22.dp))
        .padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text("原文「${iss.sourceSpan}」" + if (iss.draftSpan.isNotEmpty()) " ↔ 译文「${iss.draftSpan}」" else if (iss.errorType == ErrorType.OMISSION) " · 未译出" else "", style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text)
        if (iss.verdict == Verdict.SUBSTANTIVE_ERROR) Warn(iss.hint) else Caption(iss.hint)
        TextButton({ session.dispute(iss.id); disputed = true; onChange() }, enabled = !disputed) { Text(if (disputed) "已质疑，不计错" else "质疑批改", color = c.text2) }
    }
}

@Composable
fun PracticeTab(state: AppState, article: Article, edge: androidx.compose.ui.unit.Dp) {
    val page=practicePage(state,article)
    val scroll=remember(page) { androidx.compose.foundation.ScrollState(page.scroll) }
    DisposableEffect(page,scroll) { onDispose { page.scroll=scroll.value } }
    Column(Modifier.fillMaxSize().padding(horizontal = edge).verticalScroll(scroll)) {
        SectionTitle("练习")
        ModeHint("自由练习，不改变排期", "自由练习不改变 FSRS 排期。每种题型都由你点「练一下」开始，答题前不显示解析，避免提前看到答案。")
        PracticeHub(state, article)
        Spacer(Modifier.height(12.dp))
        YCard(Modifier.fillMaxWidth(), emphasized = true) {
            Text("拼写游戏", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = LocalYejian.current.text)
            Caption("把这篇的生词做成下落的卡片：看中文或图片，在落到底线前拼出单词。")
            Spacer(Modifier.height(10.dp))
            SecondaryButton("开始拼写游戏", Modifier.fillMaxWidth()) { state.game.request.value = app.yejian.english.game.GameRequest(article.id) }
        }
        Caption("加练建议可在「今天」查看。")
    }
}


/** 文章的轻负担概览 + 阅读筛选（全部 / 隐藏熟词 / 只看标记不懂）。 */
@Composable
fun WordLoadBar(state: AppState, article: Article) {
    val c = LocalYejian.current
    val wv by state.wordsVersion.collectAsState(); val cv by state.cardsVersion.collectAsState(); val filter by state.readFilter.collectAsState()
    val load = remember(wv, cv, article.current.versionNo, article.id) { state.articleLoad(article) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill("去重 ${load.total} 词 · 熟悉约 ${load.familiar} · 需关注 ${load.remaining}", Tone.ACCENT)
            HelpTooltipIcon("按词形估算。你标记认识的词、已收录义项均稳定超过 21 天的词和基础功能词计为熟悉。新语境仍可能有其他含义。标记「不懂」的词会被高亮，方便集中攻克。", "轻负担阅读")
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ReadFilter.entries.forEach { f -> YChip(f.zh + if (f == ReadFilter.MARKED_ONLY) " " + load.markedUnknown else "", filter == f) { state.setReadFilter(f) } }
        }
    }
}

/** 查词面板中的一键标记：认识 / 已掌握、标记不懂（再点一次取消）。 */
@Composable
fun WordMarkRow(state: AppState, word: String) {
    val wv by state.wordsVersion.collectAsState()
    val cur = remember(wv, word) { state.wordBook.explicit(word) }
    Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        YButton(if (cur == WordStatus.KNOWN) "✓ 已掌握" else "认识 / 已掌握", kind = if (cur == WordStatus.KNOWN) ButtonKind.PRIMARY else ButtonKind.SECONDARY, compact = true) {
            state.markWord(word, if (cur == WordStatus.KNOWN) WordStatus.UNKNOWN else WordStatus.KNOWN) }
        YButton(if (cur == WordStatus.MARKED_UNKNOWN) "✓ 已标记不懂" else "标记不懂", kind = if (cur == WordStatus.MARKED_UNKNOWN) ButtonKind.PRIMARY else ButtonKind.SECONDARY, compact = true) {
            state.markWord(word, if (cur == WordStatus.MARKED_UNKNOWN) WordStatus.UNKNOWN else WordStatus.MARKED_UNKNOWN) }
    }
}

/** 候选词行尾的紧凑标记。 */
@Composable
fun WordMarkChips(state: AppState, word: String, onChange: () -> Unit) {
    val wv by state.wordsVersion.collectAsState()
    val cur = remember(wv, word) { state.wordBook.explicit(word) }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        YChip("认识", cur == WordStatus.KNOWN) { state.markWord(word, if (cur == WordStatus.KNOWN) WordStatus.UNKNOWN else WordStatus.KNOWN); onChange() }
        YChip("不懂", cur == WordStatus.MARKED_UNKNOWN) { state.markWord(word, if (cur == WordStatus.MARKED_UNKNOWN) WordStatus.UNKNOWN else WordStatus.MARKED_UNKNOWN); onChange() }
    }
}


/** 一张闪卡：正面 词 + 音标 + 发音 + 原句高亮；点击翻面，背面 ECDICT 释义 + 标签 + 本句语境义（参考 ai-flashcards 复习页）。 */
@Composable
fun FlashcardView(state: AppState, f: app.yejian.english.domain.cards.CardFaces, flipped: Boolean, gloss: String = "", onFlip: () -> Unit) {
    val c = LocalYejian.current
    val glow = androidx.compose.ui.graphics.Brush.radialGradient(
        colors = listOf(
            c.primary.copy(alpha = if (c.isDark) 0.16f else 0.08f),
            c.gold.copy(alpha = if (c.isDark) 0.07f else 0.04f),
            androidx.compose.ui.graphics.Color.Transparent
        )
    )
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(glow)) {
    Surface(color = c.surface.copy(alpha = if (c.isDark) 0.96f else 0.98f), shape = RoundedCornerShape(28.dp), border = BorderStroke(0.5.dp, c.line.copy(alpha = if (c.isDark) 0.55f else 0.50f)), shadowElevation = if (c.isDark) 3.dp else 6.dp,
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).animateContentSize().clickable(onClickLabel = if (flipped) "翻回正面" else "翻面") { onFlip() }) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(f.front.word, style = MaterialTheme.typography.headlineLarge.copy(fontSize = when { f.front.word.length > 16 -> 22.sp; f.front.word.length > 11 -> 28.sp; else -> 36.sp }, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp), color = c.text, textAlign = TextAlign.Center)
                    if (f.front.phonetic.isNotBlank()) Text(
                        f.front.phonetic,
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.text2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(999.dp)).background(c.bgAlt).padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
                IconActionButton(Icons.Default.PlayArrow, "发音") { state.speak(f.front.word) }
            }
            Spacer(Modifier.height(12.dp))
            val main = f.back.contextZh.ifBlank { gloss.takeUnless { it == CandidateGenerator.UNKNOWN_GLOSS }.orEmpty() }
                .ifBlank { f.back.definitions.firstOrNull()?.second.orEmpty() }
            if (flipped && main.isNotBlank()) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.sageSoft).padding(16.dp)) {
                    Text("本卡释义",style=MaterialTheme.typography.labelMedium,color=c.sage)
                    Text(main,Modifier.padding(top=4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        style=MaterialTheme.typography.titleLarge,color=c.text)
                }
            }
            if (f.front.hlStart >= 0) {
                val hl = buildAnnotatedString {
                    append(f.front.sentence)
                    addStyle(SpanStyle(background=c.selection,fontWeight=FontWeight.SemiBold),f.front.hlStart,f.front.hlEnd)
                }
                Text(hl,Modifier.fillMaxWidth().padding(top=12.dp),color=c.text,
                    style=MaterialTheme.typography.bodyLarge.copy(fontFamily=FontFamily.Serif,fontSize=18.sp,lineHeight=28.sp))
            }
            if (!flipped) Caption("先回想词义，再点卡片查看答案",Modifier.padding(top=16.dp))
            else {
                val extra = f.back.definitions.filter { it.second != main }
                var showExtra by remember(f.front.word,main) { mutableStateOf(false) }
                if (extra.isNotEmpty()) {
                    TextButton({ showExtra = !showExtra }) { Text(if (showExtra) "收起词典释义" else "更多词典释义 · ${extra.size}") }
                    if (showExtra) extra.forEach { (pos,zh) ->
                        Text(listOf(pos,zh).filter { it.isNotBlank() }.joinToString("  "),Modifier.padding(vertical=4.dp),color=c.text)
                    }
                }
                if (f.back.tags.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { f.back.tags.forEach { Pill(it, Tone.OUTLINE) } }
                if (f.back.note.isNotBlank()) Caption(f.back.note, Modifier.padding(top = 4.dp))
            }
        }
    }
    }
}


/** 一段的预计算排版数据：整段文本、句段区间与词元（只依赖文章版本，滚动 / 点词时不重算）。 */
class ParagraphLayout private constructor(val text: String, private val segs: List<Seg>) {
    class Seg(val segment: app.yejian.english.domain.article.Segment, val start: Int, val end: Int, val tokens: List<app.yejian.english.domain.dict.Token>)
    private val segIds = segs.mapTo(HashSet()) { it.segment.id }
    fun hasSegment(id: String) = id in segIds
    val tokenCount: Int get() = segs.sumOf { it.tokens.size }
    /** 每个词元的有效状态（按段内顺序）。 */
    fun statuses(of: (String) -> WordStatus): List<WordStatus> = segs.flatMap { s -> s.tokens.map { of(it.text) } }
    /** 点击位置 → (句段, 句内词序号)。 */
    fun hit(off: Int): Pair<app.yejian.english.domain.article.Segment, Int>? {
        val s = segs.firstOrNull { off >= it.start && off < it.end } ?: return null
        val local = off - s.start
        val ti = s.tokens.indexOfFirst { local >= it.start && local < it.end }
        return if (ti >= 0) s.segment to ti else null
    }
    /** 与旧版逐词 buildAnnotatedString 完全相同的样式：熟词淡出 / 不懂高亮 / 只看不懂 + 当前查词下划线高亮。 */
    fun annotated(st: List<WordStatus>, filter: ReadFilter, c: app.yejian.english.ui.theme.YejianColors, sel: Triple<String, Int, Int>?): AnnotatedString = buildAnnotatedString {
        append(text)
        var k = 0
        for (s in segs) {
            for (t in s.tokens) {
                val ws = st.getOrElse(k++) { WordStatus.UNKNOWN }
                val marked = ws == WordStatus.MARKED_UNKNOWN
                val styleT = when (filter) {
                    ReadFilter.ALL -> if (marked) SpanStyle(background = c.goldSoft, textDecoration = TextDecoration.Underline) else null
                    ReadFilter.HIDE_FAMILIAR -> if (ws == WordStatus.KNOWN) SpanStyle(color = c.text.copy(alpha = 0.30f)) else if (marked) SpanStyle(background = c.goldSoft, textDecoration = TextDecoration.Underline) else null
                    ReadFilter.MARKED_ONLY -> if (marked) SpanStyle(background = c.goldSoft, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline) else SpanStyle(color = c.text.copy(alpha = 0.42f))
                }
                if (styleT != null) addStyle(styleT, s.start + t.start, s.start + t.end)
            }
            if (sel != null && sel.first == s.segment.id) addStyle(SpanStyle(background = c.selection, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline), s.start + sel.second, s.start + sel.third)
        }
    }
    companion object {
        fun of(p: app.yejian.english.domain.article.Paragraph): ParagraphLayout {
            val sb = StringBuilder(); val segs = ArrayList<Seg>(p.segments.size)
            p.segments.forEachIndexed { i, s -> if (i > 0) sb.append(' '); val st = sb.length; sb.append(s.text); segs += Seg(s, st, sb.length, Tokenizer.tokens(s.text)) }
            return ParagraphLayout(sb.toString(), segs)
        }
    }
}
