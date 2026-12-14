package app.yejian.english.ui

import androidx.activity.compose.BackHandler
import app.yejian.english.domain.vocab.ReadFilter
import app.yejian.english.domain.vocab.WordStatus
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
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

private val TABS = listOf("阅读", "闪卡", "翻译", "练习")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArticleScreen(state: AppState, article: Article, onBack: () -> Unit) {
    val c = LocalYejian.current
    var tab by rememberSaveable(article.id) { mutableIntStateOf(state.openTab.also { state.openTab = 0 }) }
    LaunchedEffect(article.id) { state.markOpened(article.id) }
    var showPrefs by rememberSaveable { mutableStateOf(false) }
    val readerList = rememberLazyListState()
    val savedFrac = state.readProgress.collectAsState().value[article.id] ?: 0f
    var restored by remember(article.id) { mutableStateOf(false) }
    // 恢复滚动位置：按已存进度跳到对应段（只恢复一次，不与用户滚动打架）
    LaunchedEffect(article.id, state.loaded.collectAsState().value) {
        if (!restored && state.loaded.value) { restored = true
            val n = article.current.paragraphs.size
            if (savedFrac > 0f && n > 1) readerList.scrollToItem((savedFrac * (n - 1)).toInt().coerceIn(0, n - 1)) } }
    val readFrac by remember(article.id) { derivedStateOf { val n = article.current.paragraphs.size
        // 短文（不可滚动/只有一段）不假报 100%，保持已存进度
        if (n <= 1 || (!readerList.canScrollForward && !readerList.canScrollBackward)) savedFrac
        else { val info = readerList.layoutInfo; val first = info.visibleItemsInfo.firstOrNull()
            if (first == null) savedFrac else ((first.index + if (first.size > 0) (-first.offset).toFloat() / first.size else 0f) / (n - 1)).coerceIn(0f, 1f) } } }
    LaunchedEffect(readFrac, restored) { if (restored && readFrac > 0f) state.setReadProgress(article.id, maxOf(readFrac, state.readProgress.value[article.id] ?: 0f)) }
    BackHandler { state.lookup.close(); onBack() }
    Scaffold(containerColor = c.bg, topBar = {
        Column {
            var moveMenu by remember { mutableStateOf(false) }
            val spaceNow by state.spaces.collectAsState()
            TopAppBar(title = { Column { Text(article.title, maxLines = 1, style = MaterialTheme.typography.titleMedium); if (!article.isDemo) Text(state.spaceName(article.spaceId), style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.padding(top = 1.dp).let { if (spaceNow.size > 1) it else it }) } },
                navigationIcon = { IconButton({ state.lookup.close(); onBack() }, Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                actions = { Box { IconButton({ moveMenu = true }, Modifier.size(48.dp)) { Icon(Icons.Default.MoreVert, "更多") }
                        DropdownMenu(moveMenu, { moveMenu = false }, containerColor = c.surface) {
                            DropdownMenuItem({ Text("阅读排版") }, { moveMenu = false; showPrefs = true },
                                leadingIcon = { Icon(Icons.Default.Settings, null) })
                            if (!article.isDemo) {
                                HorizontalDivider(color = c.line, thickness = 0.5.dp)
                                Text("移动到空间", style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                                spaceNow.forEach { sp -> DropdownMenuItem({ Text(sp.name + if (sp.id == article.spaceId) "  ✓" else "") }, { state.moveArticle(article.id, sp.id); moveMenu = false }, enabled = sp.id != article.spaceId) }
                                HorizontalDivider(color = c.line, thickness = 0.5.dp)
                                DropdownMenuItem({ Text(if (article.isPinned) "取消置顶" else "置顶") }, { state.toggleArticlePin(article.id); moveMenu = false })
                                app.yejian.english.domain.space.ReadingStatus.entries.filter { it.name != article.readingStatus }.forEach { st -> DropdownMenuItem({ Text("标记为" + st.zh) }, { state.setStatus(setOf(article.id), st); moveMenu = false }) }
                            } } } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bg))
            SecondaryTabRow(selectedTabIndex = tab, containerColor = c.bg, contentColor = c.text) {
                TABS.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, Modifier.heightIn(min = 48.dp), text = { Text(t) }) }
            }
            if (tab <= 1) WordLoadBar(state, article)
            if (tab == 0) ThinProgress(readFrac, height = 2.dp)
            if (article.isDemo) Caption("示例文章 · 不计入正式统计", Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        }
    }) { pad ->
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize().background(c.bg)) {
            val edge = edgePadding(maxWidth); val wide = maxWidth >= 600.dp
            key(tab, article.id) { when (tab) {
                0 -> ReaderTab(state, article, readerList, edge, wide)
                1 -> CardsTab(state, article, edge)
                2 -> TranslateTab(state, article, edge)
                else -> PracticeTab(state, article, edge)
            } }
        }
    }
    if (showPrefs) ModalBottomSheet({ showPrefs = false }, containerColor = c.surface, shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp)) {
            val p by state.prefs.collectAsState()
            Text("阅读排版", style = MaterialTheme.typography.titleMedium)
            Text("Reading slowly, sentence by sentence.", style = readingStyle(p, c), modifier = Modifier.padding(vertical = 10.dp))
            ReadingPrefsEditor(p) { state.setPrefs(it) }
            Spacer(Modifier.height(20.dp)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderTab(state: AppState, article: Article, list: androidx.compose.foundation.lazy.LazyListState, edge: androidx.compose.ui.unit.Dp, wide: Boolean) {
    val c = LocalYejian.current
    val prefs by state.prefs.collectAsState()
    val panel by state.lookup.panel.collectAsState()
    val scope = rememberCoroutineScope()
    val v = article.current
    var savedScroll by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val wv by state.wordsVersion.collectAsState(); val cv by state.cardsVersion.collectAsState(); val filter by state.readFilter.collectAsState()
    val cardLemmas = remember(wv, cv) { state.cardLemmas() }
    // 性能：分词 / 句段区间只依赖文章版本；词状态只依赖词汇与卡片版本（不随滚动、点词重算）
    val paraLayouts = remember(v) { v.paragraphs.associate { it.id to ParagraphLayout.of(it) } }
    val statuses = remember(paraLayouts, wv, cv, cardLemmas) { paraLayouts.mapValues { (_, pl) -> pl.statuses { w -> state.wordBook.effective(w, cardLemmas) } } }
    val style = remember(prefs, c) { readingStyle(prefs, c) }
    val sel = panel?.let { Triple(it.key.segmentId, it.local.start, it.local.end) }
    LaunchedEffect(panel != null) { if (panel != null) { kotlinx.coroutines.delay(700); state.warmTts() } }
    fun onTap(pi: Int, segId: String, sentence: String, tokenIdx: Int) {
        val local = state.wordLookup.lookupAt(sentence, tokenIdx) ?: return
        if (savedScroll == null) savedScroll = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        state.lookup.tap(segId, v.versionNo, sentence, local)
        state.record(EventType.LOOKUP, local.entry?.headword ?: local.surface, article.id, article.isDemo, null)
        // 防遮挡：底部半屏时把原句滚入上半屏可见区
        if (!wide) scope.launch { list.animateScrollToItem(pi) }
    }
    val onTapLatest by rememberUpdatedState<(Int, String, String, Int) -> Unit>(::onTap)
    fun close() { state.lookup.close(); savedScroll?.let { (i, o) -> scope.launch { list.scrollToItem(i, o) } }; savedScroll = null }
    LaunchedEffect(article.id) { state.prefetchSenses(article) }
    val trAll by state.translations.collectAsState(); val shownTr by state.showTranslation.collectAsState()
    val tk = state.translationKey(article); val tr = trAll[tk]; val showTr = tk in shownTr && tr != null
    Row(Modifier.fillMaxSize()) {
        // 「显示译文 / 一键语境义」固定在文章滚动区之外：随文章滚走时滑动中点不中，
        // 移出后任意滚动位置都能直接点，也不与正文点词手势竞争。
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Box(Modifier.padding(horizontal = edge).padding(top = 12.dp)) { TranslateBar(state, article) }
            LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = edge, vertical = 16.dp)) {
            itemsIndexed(v.paragraphs, key = { _, p -> p.id }, contentType = { _, _ -> "paragraph" }) { pi, p ->
                val pl = paraLayouts.getValue(p.id)
                val mySel = sel?.takeIf { s -> pl.hasSegment(s.first) }
                // 只在本段的词状态 / 筛选 / 配色 / 本段高亮变化时重建；滚动和点别的段不会重算
                val text = remember(pl, statuses, filter, c, mySel) { pl.annotated(statuses.getValue(p.id), filter, c, mySel) }
                var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                val zh = if (showTr) tr?.getOrNull(pi) else null
                Column(Modifier.padding(bottom = 20.dp)) {
                Text(text, style = style, onTextLayout = { layout = it },
                    modifier = Modifier.semantics { contentDescription = pl.text }.pointerInput(pl) {
                        detectTapGestures { pos ->
                            val off = layout?.getOffsetForPosition(pos) ?: return@detectTapGestures
                            val (seg, ti) = pl.hit(off) ?: return@detectTapGestures
                            onTapLatest(pi, seg.id, seg.text, ti)
                        }
                    })
                if (zh != null) Text(zh, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = androidx.compose.ui.unit.TextUnit(1.6f, androidx.compose.ui.unit.TextUnitType.Em)), color = c.text2,
                    modifier = Modifier.padding(top = 8.dp).fillMaxWidth().background(c.surface, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp))
                }
            }
            }
        }
        val pp = panel
        if (wide && pp != null) Surface(Modifier.width(320.dp).fillMaxHeight(), color = c.surface) { LookupPanelContent(state, article, pp, ::close) }
    }
    val pp = panel
    if (!wide && pp != null) ModalBottomSheet({ close() }, containerColor = c.surface, shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)) {
        LookupPanelContent(state, article, pp, ::close)
    }
}

@Composable
fun LookupPanelContent(state: AppState, article: Article, p: LookupPanel, onClose: () -> Unit) {
    val c = LocalYejian.current
    var added by remember(p.requestId) { mutableStateOf(false) }
    val cv2 by state.cardsVersion.collectAsState()
    val alreadyCard = remember(cv2, p.requestId) { val e0 = p.local.entry
        e0 != null && state.book.cards.values.any { it.point.headword == e0.headword && !it.excluded } }
    var picked by remember(p.requestId) { mutableStateOf<String?>(null) }
    var commitMsg by remember(p.requestId) { mutableStateOf<String?>(null) }
    Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState())) {
        val e = p.local.entry
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (p.local.isPhrase && e != null) "${p.local.surface} → ${e.headword}" else (e?.headword ?: p.local.surface), style = MaterialTheme.typography.headlineSmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif), modifier = Modifier.weight(1f))
            IconButton({ state.speak(e?.headword ?: p.local.surface) }, Modifier.size(48.dp)) { Icon(Icons.Default.PlayArrow, "发音") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            // 中34：全部词性都显示，不只第一词性
            p.local.allEntries.map { it.pos }.filter { it.isNotBlank() }.distinct().forEach { Pill(it, Tone.NEUTRAL) }
            if (p.local.isPhrase) Pill("短语优先", Tone.ACCENT)
            val bv by state.banksVersion.collectAsState()
            val tags = remember(e?.headword, bv) { e?.let { state.banks.examTags(it.headword) }.orEmpty() }
            tags.forEach { Pill(it, Tone.OUTLINE) }
        }
        WordMarkRow(state, e?.headword ?: p.local.surface)
        YCard(padding = 12.dp) {
            Text("本地词典", style = MaterialTheme.typography.labelSmall, color = c.text2)
            if (e != null) p.local.allSenses.forEachIndexed { i, (pos, sense) ->
                Text((i + 1).toString() + ". " + (if (pos.isNotBlank()) pos + " " else "") + sense.zh, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp)) }
            else Caption(state.dictError.collectAsState().value?.let { "词典加载失败：$it（可重启应用重试）" }
                ?: when (val ds = state.dict.loadState) {
                    is app.yejian.english.domain.dict.DictLoadState.Failed -> "词典加载失败：" + ds.message + "（仅精修词条可用，可重启应用重试）"
                    is app.yejian.english.domain.dict.DictLoadState.Loading -> "词典正在加载，稍等一下会自动显示…"
                    is app.yejian.english.domain.dict.DictLoadState.Ready -> "ECDICT 没有收录这个词，可以看下面的 AI 语境义"
                })
            Text("来源：" + p.local.sourceLabel, style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.padding(top = 6.dp))
        }
        if (p.local.alternatives.isNotEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            p.local.alternatives.forEach { alt -> AssistChip({ state.lookup.tap(p.key.segmentId, p.key.versionNo, p.sentence, alt) }, { Text("改查 " + (alt.entry?.headword ?: alt.surface)) }, Modifier.heightIn(min = 48.dp)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)) { Text("本句语境义", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.width(8.dp)); Pill("AI", Tone.STRONG) }
        when (val a = p.ai) {
            AiSenseState.NotConfigured -> {
                Caption("还没配置 AI 模型，配好后点词会自动给出本句语境义。")
                YButton("去设置 AI 模型", Modifier.fillMaxWidth().padding(top = 8.dp), kind = ButtonKind.SECONDARY) { state.lookup.close(); state.goAiSettings.value = true }
            }
            AiSenseState.Manual -> YButton("AI 翻译", Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY) { state.lookup.requestAi() }
            AiSenseState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.text2); Spacer(Modifier.width(8.dp)); Caption("AI 正在看这句话…") }
            is AiSenseState.Ready -> { Text(a.result.contextMeaningZh, style = MaterialTheme.typography.bodyLarge); if (a.result.evidence.isNotBlank()) Caption(a.result.evidence)
                // 中10：联网状态如实显示（真用了才说联网参考，失败给原因）
                when {
                    a.result.webUsed && state.lastWeb != null -> Caption("联网参考：" + state.lastWeb!!.service + " · " +
                        state.lastWeb!!.sources.take(3).joinToString("、"))
                    state.lastWebError != null -> Warn("联网增强未成功：" + state.lastWebError + "（上面是未联网结果）")
                } }
            is AiSenseState.Failed -> { Warn(a.message); YButton("重试", Modifier.fillMaxWidth().padding(top = 6.dp), kind = ButtonKind.SECONDARY) { state.lookup.requestAi() } }
            AiSenseState.Idle -> {}
        }
        // 中34：义项选择跨全部词性；选中哪条就按那个词性建卡
        val bindEntry = p.local.allEntries.firstOrNull { en -> en.senses.any { it.id == picked } }
            ?: p.local.allEntries.firstOrNull { en -> en.senses.any { it.id == (p.ai as? AiSenseState.Ready)?.result?.senseId } }
            ?: e
        val binding = bindEntry?.let { SenseBinder.bind(it, (p.ai as? AiSenseState.Ready)?.result, picked) }
        if (e != null && binding != null) {
            Spacer(Modifier.height(12.dp))
            if (binding.needsConfirm) Warn("义项待确认：请选择本句对应的义项") else Caption("将收为：${binding.point.headword} · ${binding.point.pos} · ${binding.senseZh}")
            if (p.local.allSenses.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                p.local.allSenses.forEach { (pos, sense) -> FilterChip(binding.point.senseId == sense.id, { picked = sense.id },
                    { Text((if (pos.isNotBlank()) pos + " " else "") + sense.zh) }, Modifier.heightIn(min = 48.dp)) }
            }
        }
        commitMsg?.let { Caption(it, Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(if (added || alreadyCard) "已收入 ✓" else if (binding?.needsConfirm == true) "收进本文（待确认义项）" else "收进本文", enabled = !added && !alreadyCard && e != null) {
                val b = binding ?: return@PrimaryButton
                val cand = Candidate(b.point, b.senseZh,
                    listOf(Occurrence(article.id, app.yejian.english.domain.article.SpanAnchor(p.key.segmentId, p.local.start, p.local.end, p.key.versionNo), p.local.surface)), b.needsConfirm)
                val plan = state.book.plan(listOf(cand), CardMode.RECOGNIZE)
                val r = state.commitCards("lookup:${p.key}", plan, CardMode.RECOGNIZE, article.isDemo)
                commitMsg = "制卡：" + r.summary + if (r.pendingCount > 0) "（待确认义项已保存，可在「闪卡」页确认）" else ""
                added = r.created.isNotEmpty() || r.reusedLinks.isNotEmpty()
            }
            QuietButton("关闭", onClick = onClose)
        }
        Spacer(Modifier.height(24.dp))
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
    val cacheStatus = remember(k, sb, wv, av) { state.senseCacheStatus(article) }
    var hint by remember { mutableStateOf(false) }
    val conc = remember(av) { state.aiBook.concurrencyFor(app.yejian.english.ai.config.AiUse.TEXT) }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                busy != null -> YButton("取消翻译 " + busy.first + "/" + busy.second, Modifier.weight(1f), kind = ButtonKind.SECONDARY) { state.cancelTranslateArticle(article) }
                tr != null && doneCount >= n -> YButton(if (k in shown) "隐藏译文" else "显示译文", Modifier.weight(1f), kind = ButtonKind.SECONDARY) { state.toggleTranslation(article) }
                else -> YButton(if (doneCount > 0) "继续翻译" else "AI 译文", Modifier.weight(1f), kind = ButtonKind.SECONDARY) { hint = !state.translateArticle(article) }
            }
            if (sb?.running == true) YButton("停止", Modifier.weight(1f), kind = ButtonKind.SECONDARY) { state.stopSenseBatch(article) }
            else YButton("一键语境义", Modifier.weight(1f), kind = ButtonKind.SECONDARY) { hint = !state.startSenseBatch(article) }
        }
        if (busy != null) Caption("正在翻译 " + busy.first + "/" + busy.second + " 段（并发 " + conc + "）…", Modifier.padding(top = 6.dp))
        if (sb?.running == true) {
            Caption("正在解析语境义 " + sb.done + "/" + sb.total + "（并发 " + sb.concurrency + "）…", Modifier.padding(top = 6.dp))
            LinearProgressIndicator({ if (sb.total == 0) 1f else sb.done.toFloat() / sb.total }, Modifier.fillMaxWidth().padding(top = 4.dp), color = c.text, trackColor = c.line)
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
    val articleCardIds = remember(ver) { state.book.cards.values.filter { card -> card.occurrences.any { it.articleId == article.id } }.map { it.id }.toSet() }
    if (studying) { StudyView(state, article, articleCardIds, edge) { studying = false }; return }
    // 词典加载完成后重新生成（v1.0.7 的 bug：只在词典没加载时算了一次，只剩 hope）
    val base = remember(article.current.versionNo, ready) { state.candidateGen.generate(article.id, article.current) }
    var ranked by remember(article.current.versionNo, ready) { mutableStateOf<List<String>?>(null) }
    var rankTick by remember { mutableIntStateOf(0) }
    var rankError by remember(article.current.versionNo, ready) { mutableStateOf<String?>(null) }
    LaunchedEffect(article.current.versionNo, ready, rankTick) {
        // 中11：未配置/失败与「没挑出重点」区分，不崩、不伪装
        rankError = null
        ranked = if (!state.online) emptyList() else runCatching { state.rankFocus(base, article.current.fullText) }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; rankError = it.message ?: "AI 重点排序失败" }
            .getOrDefault(emptyList())
    }
    val cands = remember(base, ranked) { state.candidateGen.overlayAi(base, ranked.orEmpty()) }
    // 默认显示全部候选（整篇文章的词）；「AI 重点」只是筛选
    val sel = remember(base) { SelectionState(cands).also { it.showAiOnly = false } }
    sel.all = cands
    var tick by remember { mutableIntStateOf(0) }
    var lastBatch by remember { mutableStateOf<Pair<String, BatchResult>?>(null) }
    var confirm by remember { mutableStateOf<DedupPlan?>(null) }
    var hideOld by rememberSaveable(article.id) { mutableStateOf(false) }
    var expanded by rememberSaveable(article.id) { mutableStateOf(setOf(0)) }
    tick.let { }
    val rf = state.readFilter.value; val lem = remember(ver, tick) { state.cardLemmas() }
    val vis = sel.visible().filter { cand -> !hideOld || state.book.cards.values.none { it.point.headword == cand.point.headword && !it.excluded } }
        .filter { cand -> val ws = state.wordBook.effective(cand.point.headword, lem)
            when (rf) { ReadFilter.ALL -> true; ReadFilter.HIDE_FAMILIAR -> ws != WordStatus.KNOWN; ReadFilter.MARKED_ONLY -> ws == WordStatus.MARKED_UNKNOWN } }
    val groups = ParagraphGroups.of(article.current, vis)
    fun isNewWord(cand: Candidate) = state.wordBook.effective(cand.point.headword, lem) != WordStatus.KNOWN &&
        state.book.cards.values.none { it.point.headword == cand.point.headword && state.learnState(it.point) == app.yejian.english.domain.vocab.LearnState.MASTERED }
    LazyColumn(contentPadding = PaddingValues(horizontal = edge, vertical = 12.dp)) {
        item {
            LabelWithHelp("本文卡片 ${articleCardIds.size} 张", "同一考点（词 + 词性 + 义项）在所有文章中只建一张卡，新文章里再遇到会自动「复用」并追加出处；复习进度全局共享。")
            if (articleCardIds.isNotEmpty()) PrimaryButton("开始学习（${articleCardIds.size} 张）", Modifier.fillMaxWidth().padding(vertical = 8.dp)) { studying = true }
            SectionTitle("候选词（共 ${cands.size} 项）")
            if (!ready) Caption("词典加载中，加载完成后会自动补全释义…")
            if (ranked == null) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = c.text2); Spacer(Modifier.width(8.dp)); Caption("AI 正在挑重点…") }
            Segmented(listOf(true to "AI 重点", false to "全部"), sel.showAiOnly, { sel.showAiOnly = it; tick++ }, Modifier.fillMaxWidth())
            rankError?.let { Warn("AI 重点排序失败：" + it + "。可切到「全部」看整篇的词，或重试。") }
            if (sel.showAiOnly && ranked != null && cands.none { it.aiFocus } && rankError == null) {
                Caption(if (state.aiConfigured()) "AI 这次没挑出重点，切到「全部」看整篇的词" else "配置 AI 模型后，AI 会从整篇里挑出重点词", Modifier.padding(top = 6.dp))
                if (state.aiConfigured()) TextButton({ ranked = null; rankTick++ }) { Text("重试 AI 重点排序", color = c.text) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                YButton("全选整篇", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true) { sel.selectAll(vis); tick++ }
                YButton("仅选生词", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true) { sel.selectOnly(vis, ::isNewWord); tick++ }
                YButton("清空", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true) { sel.clear(); tick++ }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) { Text("排除已有卡片的旧项", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)); Switch(hideOld, { hideOld = it }) }
            val hidden = sel.hiddenSelectedCount(); if (hidden > 0) Row(Modifier.padding(bottom = 6.dp)) { Pill("另有 $hidden 项已选但被隐藏", Tone.ACCENT) }
            PrimaryButton("制卡（已选 ${sel.selected.size}）", Modifier.fillMaxWidth().padding(bottom = 12.dp), enabled = sel.selected.isNotEmpty()) {
                confirm = state.book.plan(cands.filter { it.point.key in sel.selected }, CardMode.RECOGNIZE)
            }
            // 中4：待确认义项可见、可确认转正/放弃（已持久化，重启不消失）
            val pendingSenses = remember(ver, tick) { state.book.pendingList() }
            if (pendingSenses.isNotEmpty()) {
                SectionTitle("待确认义项（${pendingSenses.size}）")
                Caption("这些词的本句义项还没定，确认后才建卡；不确认也不会消失。")
                pendingSenses.forEach { ps ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(ps.point.headword + " · " + ps.point.pos, style = MaterialTheme.typography.titleMedium)
                        if (ps.senseZh.isNotBlank()) Caption(ps.senseZh)
                        val senses = remember(ps.id, ready) { state.dict.lookup(ps.point.headword).flatMap { en -> en.senses.map { en.pos to it } } }
                        if (senses.isEmpty()) Caption("词典里没查到可选义项，可先放弃或等词典加载完成")
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            senses.forEach { (pos, sense) -> FilterChip(false, { state.resolvePendingSense(ps.id, sense.id, sense.zh); tick++ },
                                { Text("确认：" + (if (pos.isNotBlank()) pos + " " else "") + sense.zh) }, Modifier.heightIn(min = 48.dp)) }
                            TextButton({ state.discardPendingSense(ps.id); tick++ }, Modifier.heightIn(min = 48.dp)) { Text("放弃", color = c.text2) }
                        }
                    }
                    Hairline()
                }
            }
            lastBatch?.let { (id, r) ->
                Row(verticalAlignment = Alignment.CenterVertically) { Caption("本批制卡：" + r.summary, Modifier.weight(1f)); TextButton({ state.undoBatch(id, r); lastBatch = null }) { Text("撤销本批", color = c.text) } }
            }
        }
        groups.forEach { g ->
            val open = g.index in expanded
            val selN = g.candidates.count { it.point.key in sel.selected }
            item(key = "pg-" + g.paragraphId + "-" + tick) {
                Surface(color = c.surface, shape = RoundedCornerShape(14.dp), border = androidx.compose.foundation.BorderStroke(1.dp, c.line), modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    Column {
                        Row(Modifier.fillMaxWidth().clickable { expanded = if (open) expanded - g.index else expanded + g.index }.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("第 ${g.index + 1} 段", style = MaterialTheme.typography.titleSmall)
                                Text(g.preview, style = MaterialTheme.typography.bodySmall, color = c.text2, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                Text("${g.candidates.size} 词 · 已选 $selN", style = MaterialTheme.typography.labelSmall, color = if (selN > 0) c.text else c.text2, modifier = Modifier.padding(top = 2.dp))
                            }
                            YButton(if (selN == g.candidates.size) "取消本段" else "全选本段", kind = ButtonKind.SECONDARY, compact = true) { sel.toggleGroup(g.candidates); tick++ }
                            Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, if (open) "收起" else "展开", tint = c.text2, modifier = Modifier.padding(start = 4.dp).size(28.dp))
                        }
                        if (open) {
                            HorizontalDivider(color = c.line, thickness = 0.5.dp)
                            g.candidates.forEach { cand ->
                                val checked = cand.point.key in sel.selected
                                Row(Modifier.fillMaxWidth().clickable { sel.toggle(cand.point.key); tick++ }.heightIn(min = 56.dp).padding(end = 8.dp, top = 4.dp, bottom = 4.dp).semantics(mergeDescendants = true) { stateDescription = if (checked) "已选" else "未选" }, verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked, { sel.toggle(cand.point.key); tick++ }, colors = CheckboxDefaults.colors(checkedColor = c.primary, checkmarkColor = c.onPrimary))
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(cand.point.headword, style = MaterialTheme.typography.titleMedium)
                                            if (cand.aiFocus) Pill("AI 重点", Tone.STRONG)
                                            val existing = state.book.cards.values.firstOrNull { it.point.headword == cand.point.headword }
                                            if (existing != null) Pill(if (existing.point.senseId == cand.point.senseId) "已有卡" else "熟词新义", Tone.ACCENT)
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
            if (groups.isEmpty()) Caption(if (cands.isEmpty()) "这篇文章没有可制卡的词" else "当前筛选下没有候选词")
            if (!state.online) Caption("离线：候选来自本地词典，AI 重点排序不可用")
            Spacer(Modifier.height(24.dp))
        }
    }
    confirm?.let { plan ->
        AlertDialog({ confirm = null }, containerColor = c.surface,
            title = { Text("确认制卡") }, text = { Column { Text(plan.preview); if (plan.pendingCount > 0) Caption("待判断项需在原文中确认义项后再制卡") } },
            confirmButton = { TextButton({ val id = "batch:" + article.id + ":" + sel.selected.sorted().joinToString(",").hashCode(); lastBatch = id to state.commitCards(id, plan, CardMode.RECOGNIZE, article.isDemo); confirm = null; sel.clear(); tick++ }) { Text("制卡", color = c.text) } },
            dismissButton = { TextButton({ confirm = null }) { Text("取消", color = c.text2) } })
    }
}

@Composable
fun StudyView(state: AppState, article: Article, articleCardIds: Set<String>, edge: androidx.compose.ui.unit.Dp, onExit: () -> Unit) =
    StudyCore(state, article, articleCardIds, edge, global = false, onExit = onExit)

/** S8 全局复习：全部卡片（含词库制卡 bank:*、拼写卡），到期 + 新卡都有入口。 */
@Composable
fun GlobalStudyView(state: AppState, edge: androidx.compose.ui.unit.Dp, onExit: () -> Unit) {
    val ver by state.cardsVersion.collectAsState(); ver.let { }
    val ids = remember(ver) { state.book.cards.values.filter { !it.isDemo && !it.excluded }.map { it.id }.toSet() }
    StudyCore(state, null, ids, edge, global = true, onExit = onExit)
}

@Composable
private fun StudyCore(state: AppState, article: Article?, scopeCardIds: Set<String>, edge: androidx.compose.ui.unit.Dp, global: Boolean, onExit: () -> Unit) {
    val c = LocalYejian.current
    var kindIdx by rememberSaveable(global, article?.id) { mutableIntStateOf(if (global) 0 else 1) }
    val kind = QueueKind.entries[kindIdx]
    val now = System.currentTimeMillis()
    // 队列可变：AGAIN 的卡回队尾本组再练（中33/33）；评分防连点：同一位置只评一次
    var queue by remember(kindIdx, global, article?.id, scopeCardIds.size) { mutableStateOf(
        when {
            global && kind == QueueKind.ARTICLE_NEW -> scopeCardIds.filter { state.scheduler.state(it).isNew }
            global && kind == QueueKind.ARTICLE_DUE -> scopeCardIds.filter { id -> state.book.cards[id]?.occurrences?.any { it.articleId.startsWith("bank:") } == true }
                .sortedBy { if (state.scheduler.state(it).isNew) 1 else 0 }
            global && kind == QueueKind.FREE_PRACTICE -> scopeCardIds.toList()
            global -> state.scheduler.queue(QueueKind.DUE_TODAY, scopeCardIds, emptySet(), now, app.yejian.english.domain.events.StudyDay.endOfDayMillis(now))
            else -> state.scheduler.queue(kind, state.book.cards.keys.toList(), scopeCardIds, now, app.yejian.english.domain.events.StudyDay.endOfDayMillis(now))
        }) }
    var idx by remember(kindIdx, global, article?.id) { mutableIntStateOf(0) }
    var flipped by remember(kindIdx, idx) { mutableStateOf(false) }
    var done by remember(kindIdx, global, article?.id) { mutableIntStateOf(0) }
    var ratedAt by remember(kindIdx, global, article?.id) { mutableIntStateOf(-1) }
    Column(Modifier.fillMaxSize().padding(horizontal = edge).verticalScroll(rememberScrollState()).imePadding()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp).horizontalScroll(rememberScrollState())) {
            (if (global) listOf("全部到期", "全部新卡", "词库卡", "自由练习") else listOf("今天到期", "本文新卡", "本文到期", "自由练习")).forEachIndexed { i, l ->
                FilterChip(kindIdx == i, { kindIdx = i }, { Text(l) }, Modifier.heightIn(min = 48.dp)) }
        }
        if (global) Caption("全局复习包含词库制卡与拼写卡；示例卡不计入。")
        if (kind == QueueKind.FREE_PRACTICE) Caption("自由练习不改变排期，也不能撤销真实评分")
        val id = queue.getOrNull(idx)
        val card = id?.let { state.book.cards[it] }
        if (card == null) {
            SectionTitle(if (queue.isEmpty()) "这一组没有卡片" else "这一组完成了")
            Caption(if (queue.isEmpty()) "到期/新卡为空时可切到「自由练习」或先去制卡。" else "本次完成 $done 张")
            if (done > 0) SuggestionSummary(state, article)
            QuietButton(if (global) "返回" else "返回候选") { onExit() }
            return@Column
        }
        Caption("${idx + 1} / ${queue.size}" + if (card.occurrences.any { it.articleId.startsWith("bank:") }) " · 词库卡" else "")
        val occ = card.occurrences.firstOrNull { it.articleId == article?.id } ?: card.occurrences.firstOrNull()
        val seg = occ?.let { state.article(it.articleId)?.current?.segment(it.anchor.segmentId) }
        val faces = remember(card.id, state.dictReady.collectAsState().value) { app.yejian.english.domain.cards.CardFaceBuilder.build(
            if (occ != null) card.copy(occurrences = listOf(occ) + (card.occurrences - occ)) else card, seg?.text, state.dict, state.dict.full, state.banks.examTags(card.point.headword)) }
        val isSpell = card.mode == CardMode.SPELL
        if (isSpell) SpellCardView(state, card, faces, flipped) { flipped = true }
        else FlashcardView(state, faces, flipped) { flipped = !flipped }
        if (!flipped) {
            if (!isSpell) PrimaryButton("翻面（或点卡片）", Modifier.fillMaxWidth()) { flipped = true }
        } else {
            val preview = state.scheduler.fsrs.preview(state.scheduler.state(card.id), now)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Rating.entries.forEach { r ->
                    val days = ((preview[r]!!.due!! - now) / 86_400_000L)
                    QuietButton(r.zh + "\n" + (if (days < 1) "<1天" else "${days}天"), Modifier.weight(1f), enabled = ratedAt != idx) {
                        if (ratedAt == idx) return@QuietButton // 防连点误评下一张
                        ratedAt = idx
                        state.rate(card.id, r, if (global && kind == QueueKind.ARTICLE_DUE) QueueKind.DUE_TODAY else kind, article?.id ?: occ?.articleId?.takeIf { !it.startsWith("bank:") }, article?.isDemo ?: card.isDemo, helped = false)
                        if (r == Rating.AGAIN) {
                            state.suggestions.offer(PracticeSuggestion("again:${card.id}", "「${card.point.headword}」本次忘了", 3, 2, 0))
                            if (kind != QueueKind.FREE_PRACTICE) queue = queue + card.id // 本组回队尾再练一次
                        }
                        done++; idx++
                    }
                }
            }
        }
        if (idx > 0 && kind != QueueKind.FREE_PRACTICE) TextButton({ state.undoRate(); idx--; done = (done - 1).coerceAtLeast(0); ratedAt = -1 }, Modifier.heightIn(min = 48.dp)) { Text("撤销上一张（恢复排期）", color = c.text2) }
    }
}

/** 中3 拼写卡真考拼写：挖空原句 + 输入框判分，判分后才翻面显示答案。 */
@Composable
private fun SpellCardView(state: AppState, card: StoredCard, f: app.yejian.english.domain.cards.CardFaces, flipped: Boolean, onReveal: () -> Unit) {
    val c = LocalYejian.current
    var input by remember(card.id) { mutableStateOf("") }
    var judged by remember(card.id) { mutableStateOf<Boolean?>(null) }
    YCard(padding = 22.dp) {
        Pill("拼写卡", Tone.ACCENT)
        Text(f.front.cloze, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 12.dp))
        if (f.back.definitions.isNotEmpty()) Caption("提示：" + f.back.definitions.first().second)
        OutlinedTextField(input, { input = it; judged = null }, label = { Text("拼写这个词") }, singleLine = true,
            enabled = judged == null, modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Ascii, autoCorrectEnabled = false))
        when (judged) {
            null -> PrimaryButton("判分", Modifier.fillMaxWidth().padding(top = 10.dp), enabled = input.isNotBlank()) {
                val ok = input.trim().equals(card.point.headword, ignoreCase = true)
                judged = ok; onReveal()
            }
            true -> Text("拼对了 ✓ ${card.point.headword}", color = c.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 10.dp))
            false -> Text("不对，正确拼写：${card.point.headword}（你写的是 ${input.trim()}）", color = c.warn, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 10.dp))
        }
        if (flipped) {
            Spacer(Modifier.height(10.dp)); Hairline(); Spacer(Modifier.height(10.dp))
            if (f.front.phonetic.isNotBlank()) Caption(f.front.phonetic)
            f.back.definitions.forEach { (pos, zh) -> Text((if (pos.isNotBlank()) "$pos. " else "") + zh, style = MaterialTheme.typography.bodyLarge) }
            if (f.back.contextZh.isNotBlank()) Caption("本句语境义：" + f.back.contextZh)
        }
    }
}

@Composable
fun SuggestionSummary(state: AppState, article: Article? = null) {
    var tick by remember { mutableIntStateOf(0) }
    val list = remember(tick) { state.suggestions.summary() }
    val pendingSession by state.pendingPracticeSession.collectAsState()
    val pendingSuggestion by state.pendingPracticeSuggestion.collectAsState()
    val genLoading by state.suggestionPracticeLoading.collectAsState()
    val genError by state.suggestionPracticeError.collectAsState()
    if (list.isNotEmpty()) {
        SectionTitle("加练建议（确认后才执行）")
        list.forEach { s ->
            Text(s.reason, style = MaterialTheme.typography.bodyLarge)
            Caption("${s.questionCount} 题 · 约 ${s.estMinutes} 分钟 · 新增长期卡 ${s.newLongTermCards} 张")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // 中2：确认后 AppState 真生成练习会话（pendingPracticeSession），下方直接作答
                QuietButton("确认加练", enabled = !genLoading) { state.suggestions.confirm(s.id); tick++ }
                TextButton({ state.suggestions.dismiss(s.id); tick++ }) { Text("不用了", color = LocalYejian.current.text2) }
            }
        }
    }
    if (genLoading) Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = LocalYejian.current.text2)
        Spacer(Modifier.width(8.dp)); Caption("正在生成加练题目…") }
    genError?.let { Warn("生成加练失败：" + it) }
    val session = pendingSession
    if (session != null && pendingSuggestion != null) {
        val host = article ?: pendingSuggestion!!.articleId?.let { state.article(it) }
            ?: state.lastOpened.value?.let { state.article(it) }
            ?: state.articles.value.firstOrNull { !it.isDemo }
        SectionTitle("加练：" + pendingSuggestion!!.reason)
        if (host == null) Caption("还没有关联文章，无法记作答；先导入一篇文章再加练。")
        else {
            if (session.isDemo) Caption("示例/替身加练，不计入正式统计。")
            Caption("实际出题 ${session.questions.size} / ${pendingSuggestion!!.questionCount} 题")
            var qTick by remember(session) { mutableIntStateOf(0) }
            key(qTick) { session.questions.toList().forEach { q ->
                val kind = when (q) {
                    is app.yejian.english.domain.practice.ReadingQuestion -> app.yejian.english.domain.practice.PracticeKind.READING
                    is app.yejian.english.domain.practice.ErrorRetryQuestion -> app.yejian.english.domain.practice.PracticeKind.ERROR_RETRY
                    else -> app.yejian.english.domain.practice.PracticeKind.PARAPHRASE }
                QuestionCard(state, host, session, q, kind) { qTick++ } } }
        }
        TextButton({ state.pendingPracticeSession.value = null; state.pendingPracticeSuggestion.value = null },
            Modifier.heightIn(min = 48.dp)) { Text("结束加练", color = LocalYejian.current.text2) }
    }
}

@Composable
fun TranslateTab(state: AppState, article: Article, edge: androidx.compose.ui.unit.Dp) {
    val c = LocalYejian.current
    val scope = rememberCoroutineScope()
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var para by rememberSaveable(article.id) { mutableStateOf(false) }
    var unit by rememberSaveable(article.id, para) { mutableIntStateOf(0) }
    val v = article.current
    val sentUnits = v.segments.map { it.id to it.text }
    val paraUnits = v.paragraphs.map { p -> p.id to p.segments.joinToString(" ") { it.text } }
    val units = if (para) paraUnits else sentUnits
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = edge).verticalScroll(rememberScrollState())) {
        if (units.isEmpty()) { SectionTitle("翻译"); Caption("这篇文章没有可翻译的句子，先导入有正文的文章。"); return@Column }
        val clampedUnit = unit.coerceIn(0, units.size - 1)
        LaunchedEffect(clampedUnit, units.size) { if (unit != clampedUnit) unit = clampedUnit }
        val (uid, source) = units[clampedUnit]
        val key = DraftKey(article.id, v.versionNo, if (para) Granularity.PARAGRAPH else Granularity.SENTENCE, uid)
        val loaded by state.loaded.collectAsState()
        var text by remember(key) { mutableStateOf(state.drafts.get(key)) }
        var dirty by remember(key) { mutableStateOf(false) }
        // 冷启动草稿未加载完时不显空框、不覆盖真草稿；加载完成后回填
        LaunchedEffect(loaded, key) { if (loaded && !dirty) text = state.drafts.get(key) }
        // 草稿防抖串行写：停笔 400ms 写一次，旧写被取消不会后落盘覆盖
        LaunchedEffect(text, key, loaded) { if (loaded && dirty) { kotlinx.coroutines.delay(400); state.saveDraft(key, text) } }
        val session = remember(key) { TranslationSession(source) }
        var round by remember(key) { mutableIntStateOf(0) }
        var cmp by remember(key) { mutableStateOf<RoundComparison?>(null) }
        var err by remember(key) { mutableStateOf<String?>(null) }
        var busy by remember(key) { mutableStateOf(false) }
        var job by remember(key) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        var disputedIds by remember(key) { mutableStateOf(setOf<String>()) }
        var tick by remember { mutableIntStateOf(0) }
        val alreadyDone = remember(key) { key in state.drafts.completed }
        var completedNow by remember(key) { mutableStateOf(alreadyDone) }
        // 切句/离页取消进行中的批改，避免结果落到别的句子
        DisposableEffect(key) { onDispose { job?.cancel() } }
        val fake = isFakeBackend(state.translationAi)
        val canSubmit = AiGateBanner(state, "翻译批改", fakeBackend = fake)
        if (article.isDemo) Caption("示例文章：翻译练习不计入正式统计。")
        // 逐句/逐段分开计数（分母不随模式跳变），完成时互填（段完成→句完成；段内句全完成→段完成）
        fun doneCount(g: Granularity, ids: List<String>) = ids.count { DraftKey(article.id, v.versionNo, g, it) in state.drafts.completed }
        tick.let { }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
            Segmented(listOf(false to "逐句", true to "逐段"), para, { para = it }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("逐句完成 ${doneCount(Granularity.SENTENCE, sentUnits.map { it.first })} / ${sentUnits.size}", Tone.NEUTRAL)
            Pill("逐段完成 ${doneCount(Granularity.PARAGRAPH, paraUnits.map { it.first })} / ${paraUnits.size}", Tone.NEUTRAL)
            if (completedNow) Pill("本${if (para) "段" else "句"}已完成 ✓", Tone.STRONG)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ unit = (clampedUnit - 1).coerceAtLeast(0) }, enabled = clampedUnit > 0 && !busy) {
                Text("上一" + if (para) "段" else "句", color = if (clampedUnit > 0) c.text else c.text2.copy(alpha = 0.35f)) }
            Caption("${clampedUnit + 1} / ${units.size}"); Spacer(Modifier.weight(1f))
            TextButton({ unit = (clampedUnit + 1).coerceAtMost(units.size - 1) }, enabled = clampedUnit < units.size - 1 && !busy) {
                Text("下一" + if (para) "段" else "句", color = if (clampedUnit < units.size - 1) c.text else c.text2.copy(alpha = 0.35f)) }
        }
        YCard {
            Text("原文", style = MaterialTheme.typography.labelSmall, color = c.text2)
            Text(source, style = readingStyle(state.prefs.collectAsState().value, c))
        }
        Spacer(Modifier.height(12.dp))
        val locked = completedNow || busy || !loaded
        OutlinedTextField(text, { text = it; dirty = true }, label = { Text(if (round == 0) "你的初译" else "改译") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp), enabled = !locked)
        Caption(when { !loaded -> "正在加载草稿…"; completedNow -> "已完成，输入已锁定（切走再回来不会重复提交）"; else -> "草稿自动保存" })
        err?.let { Warn(it) }
        Spacer(Modifier.height(8.dp))
        fun validate(draft: String, isRevision: Boolean): String? {
            val d = draft.trim()
            if (d.isBlank()) return "译文不能为空，先写下你的翻译。"
            if (d.length < 2 || (source.split(Regex("\\s+")).size >= 6 && d.length < 4)) return "译文太短，看起来还没译完。"
            val norm = { s: String -> s.lowercase().replace(Regex("[^a-z0-9\\u4e00-\\u9fff]"), "") }
            if (norm(d) == norm(source)) return "这和原文一模一样，请用中文译出来。"
            val latin = d.count { it in 'a'..'z' || it in 'A'..'Z' }
            if (latin > 0 && latin.toDouble() / d.length > 0.8 && d.length > 20) return "译文几乎全是英文，像是照抄了原文，请用中文翻译。"
            if (isRevision && session.first?.overall == Verdict.SUBSTANTIVE_ERROR && d == session.firstDraft?.trim())
                return "改译和初译完全一样，请针对上面的提示修改后再提交。"
            return null
        }
        fun markCompleted() {
            completedNow = true; keyboard?.hide()
            if (!fake && !simulationOn(state)) {
                state.markDone(key)
                // 互填：段完成则段内句完成；句完成且段内全完成则段完成
                if (para) v.paragraphs.firstOrNull { it.id == uid }?.segments?.forEach { state.markDone(DraftKey(article.id, v.versionNo, Granularity.SENTENCE, it.id)) }
                else v.paragraphs.firstOrNull { p -> p.segments.any { it.id == uid } }?.let { p ->
                    if (p.segments.all { DraftKey(article.id, v.versionNo, Granularity.SENTENCE, it.id) in state.drafts.completed })
                        state.markDone(DraftKey(article.id, v.versionNo, Granularity.PARAGRAPH, p.id)) }
            } else state.markDone(key) // 替身模式只记本地进度，不记正式事件（见下方 record 守卫）
            tick++
        }
        if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.text2); Spacer(Modifier.width(8.dp)); Caption("正在批改…")
            TextButton({ job?.cancel(); busy = false }) { Text("取消", color = c.text2) }
        }
        when {
            completedNow && cmp == null -> {
                SectionTitle("本${if (para) "段" else "句"}已完成 ✓")
                Caption("完成标记已保存。想再练可以切到下一${if (para) "段" else "句"}，本句不会重复记事件。")
                if (clampedUnit < units.size - 1) PrimaryButton("下一${if (para) "段" else "句"}", Modifier.fillMaxWidth()) { unit = clampedUnit + 1 }
            }
            round == 0 -> PrimaryButton("提交初译", Modifier.fillMaxWidth(), enabled = canSubmit && !busy && loaded && text.isNotBlank()) {
                val bad = validate(text, false); if (bad != null) { err = bad; return@PrimaryButton }
                if (!state.online) { err = "离线：草稿已保存，联网后再提交"; return@PrimaryButton }
                busy = true; err = null
                job = scope.launch {
                    runCatching { state.translationAi.critique(source, text, 1) }.onSuccess { raw ->
                        val vc = CritiqueValidator.validate(raw, source, text); session.submitFirst(text, vc); round = 1
                        // 假批改/模拟/示例/已完成过：不记正式事件，避免污染统计（S3 UI 侧）
                        if (!fake && !simulationOn(state) && !article.isDemo && !alreadyDone)
                            state.recordTranslation(true, uid, article.id, article.isDemo, vc.overall == Verdict.CORRECT,
                                if (para) "PARAGRAPH" else "SENTENCE", label = source.take(40))
                    }.onFailure { if (it !is kotlinx.coroutines.CancellationException) err = "批改失败：" + (it.message ?: "") + "（草稿已保存，可重试）" }
                    busy = false
                }
            }
            else -> {
                val f = session.first
                if (f != null && cmp == null) {
                    SectionTitle(when (f.overall) { Verdict.CORRECT -> "意思准确，直接通过"; Verdict.POLISH_OPTIONAL -> "意思没错，可选润色"; else -> "有实质误译，请改译" })
                    if (f.rejected > 0) YCard(padding = 12.dp) { Row(verticalAlignment = Alignment.CenterVertically) { Pill("防泄题", Tone.STRONG); Spacer(Modifier.width(8.dp)); Text("已拦截 ${f.rejected} 条可能含答案的模型反馈", style = MaterialTheme.typography.bodySmall) } }
                    ModeHint("防剧透：先改再看参考", "第一轮只标出错误的位置与类型，不给参考译文；你改译后才显示参考译文对照，避免直接抄答案。")
                    f.issues.forEach { iss -> IssueRow(iss, iss.id in disputedIds) { session.dispute(iss.id); disputedIds = disputedIds + iss.id } }
                    val retryable = f.issues.filter { it.verdict == Verdict.SUBSTANTIVE_ERROR && it.id !in disputedIds }
                    if (retryable.isNotEmpty()) QuietButton("按错因再练（到「练习」页开始）", Modifier.fillMaxWidth()) {
                        val existing = state.retryIssues.value.map { it.first.id to it.second }.toSet()
                        state.addRetryIssues(retryable.filter { (it.id to source) !in existing }.map { Triple(it, source, text) }) }
                    PrimaryButton(if (f.overall == Verdict.CORRECT) "完成并查看参考" else "提交改译", Modifier.fillMaxWidth().padding(top = 8.dp),
                        enabled = canSubmit && !busy && text.isNotBlank()) {
                        val bad = validate(text, true); if (bad != null) { err = bad; return@PrimaryButton }
                        if (!state.online) { err = "离线：草稿已保存，联网后再提交"; return@PrimaryButton }
                        busy = true; err = null
                        job = scope.launch { runCatching {
                            val raw = state.translationAi.critique(source, text, 2)
                            val vc2 = CritiqueValidator.validate(raw, source, text)
                            val r = session.submitRevision(text, vc2, state.translationAi.reference(source))
                            cmp = r
                            if (!fake && !simulationOn(state) && !article.isDemo)
                                state.recordTranslation(false, uid, article.id, article.isDemo,
                                    vc2.issues.none { it.verdict == Verdict.SUBSTANTIVE_ERROR && it.id !in disputedIds },
                                    if (para) "PARAGRAPH" else "SENTENCE", label = source.take(40))
                            // 完成数与批改结论一致：仍有未质疑的实质错误不算完成，可改后重试
                            val remaining = vc2.issues.count { it.verdict == Verdict.SUBSTANTIVE_ERROR && it.id !in disputedIds }
                            if (remaining == 0) markCompleted() else err = "还有 $remaining 处实质错误未改对，修改后可再次提交改译。"
                        }.onFailure { if (it !is kotlinx.coroutines.CancellationException) err = "批改失败：" + (it.message ?: "") + "（可重试）" }
                            busy = false }
                    }
                }
                cmp?.let { r ->
                    SectionTitle("两稿对照")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        YCard(Modifier.weight(1f), padding = 12.dp) { Pill("初译", Tone.OUTLINE); Text(r.firstDraft, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp)) }
                        YCard(Modifier.weight(1f), padding = 12.dp, emphasized = true) { Pill("改译", Tone.STRONG); Text(r.revised, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp)) }
                    }
                    val remaining = r.remaining.count { it.verdict == Verdict.SUBSTANTIVE_ERROR && it.id !in disputedIds }
                    Caption("改对 ${r.fixed.size} 处 · 剩余实质错误 $remaining 处" + if (completedNow) " · 已完成 ✓" else " · 未完成，可修改后重试")
                    r.remaining.forEach { iss -> IssueRow(iss, iss.id in disputedIds) { session.dispute(iss.id); disputedIds = disputedIds + iss.id } }
                    if (!completedNow) PrimaryButton("修改后再次提交改译", Modifier.fillMaxWidth().padding(top = 8.dp), enabled = canSubmit && !busy && text.isNotBlank()) {
                        val bad = validate(text, true); if (bad != null) { err = bad; return@PrimaryButton }
                        busy = true; err = null
                        job = scope.launch { runCatching {
                            val raw = state.translationAi.critique(source, text, 2)
                            val vc2 = CritiqueValidator.validate(raw, source, text)
                            cmp = session.submitRevision(text, vc2, state.translationAi.reference(source))
                            if (!fake && !simulationOn(state) && !article.isDemo)
                                state.recordTranslation(false, uid, article.id, article.isDemo,
                                    vc2.issues.none { it.verdict == Verdict.SUBSTANTIVE_ERROR && it.id !in disputedIds },
                                    if (para) "PARAGRAPH" else "SENTENCE", label = source.take(40))
                            val rem = vc2.issues.count { it.verdict == Verdict.SUBSTANTIVE_ERROR && it.id !in disputedIds }
                            if (rem == 0) { err = null; markCompleted() } else err = "还有 $rem 处实质错误未改对，修改后可再次提交改译。"
                        }.onFailure { if (it !is kotlinx.coroutines.CancellationException) err = "批改失败：" + (it.message ?: "") + "（可重试）" }
                            busy = false }
                    }
                    Spacer(Modifier.height(12.dp)); YCard { Text("参考译文", style = MaterialTheme.typography.labelSmall, color = c.text2); Text(r.reference, style = MaterialTheme.typography.bodyLarge) }
                    if (completedNow && clampedUnit < units.size - 1) PrimaryButton("下一${if (para) "段" else "句"}", Modifier.fillMaxWidth().padding(top = 12.dp)) { unit = clampedUnit + 1 }
                }
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
fun IssueRow(iss: Issue, disputed: Boolean, onDispute: () -> Unit) {
    val c = LocalYejian.current
    Column(Modifier.padding(vertical = 8.dp)) {
        Text("原文「${iss.sourceSpan}」" + if (iss.draftSpan.isNotEmpty()) " ↔ 译文「${iss.draftSpan}」" else " · 未译出", style = MaterialTheme.typography.bodyLarge)
        if (iss.verdict == Verdict.SUBSTANTIVE_ERROR) Warn(iss.hint) else Caption(iss.hint)
        TextButton(onDispute, enabled = !disputed) { Text(if (disputed) "已质疑，不计错、不进再练" else "质疑批改", color = if (disputed) c.text2.copy(alpha = 0.5f) else c.text2) }
    }
    Hairline()
}

@Composable
fun PracticeTab(state: AppState, article: Article, edge: androidx.compose.ui.unit.Dp) {
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = edge).verticalScroll(rememberScrollState())) {
        SectionTitle("练习")
        ModeHint("自由练习，不改变排期", "自由练习不改变 FSRS 排期。每种题型都由你点「练一下」开始，答题前不显示解析，避免提前看到答案。")
        if (article.isDemo) Warn("示例文章练习：不计入正式统计。")
        PracticeHub(state, article)
        SuggestionSummary(state, article)
    }
}


/** 文章的轻负担概览 + 阅读筛选（全部 / 隐藏熟词 / 只看标记不懂）。 */
@Composable
fun WordLoadBar(state: AppState, article: Article) {
    val wv by state.wordsVersion.collectAsState(); val cv by state.cardsVersion.collectAsState(); val filter by state.readFilter.collectAsState()
    val load = remember(wv, cv, article.current.versionNo, article.id) { state.articleLoad(article) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Pill(load.label, Tone.ACCENT)
        HelpTooltipIcon("熟词跨文章共享：你标记「认识」的词、复习已掌握（FSRS 稳定度超过 21 天）的卡片词，以及基础功能词，都算已掌握，在之后的每篇文章里自动减负。标记「不懂」的词会被高亮，方便集中攻克。", "轻负担阅读")
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ReadFilter.entries.forEach { f -> YChip(f.zh + if (f == ReadFilter.MARKED_ONLY && load.markedUnknown > 0) " " + load.markedUnknown else "", filter == f) { state.setReadFilter(f) } }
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
fun FlashcardView(state: AppState, f: app.yejian.english.domain.cards.CardFaces, flipped: Boolean, onFlip: () -> Unit) {
    val c = LocalYejian.current
    Surface(color = c.surface, shape = RoundedCornerShape(20.dp), border = androidx.compose.foundation.BorderStroke(1.dp, c.line), shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).clickable(onClickLabel = if (flipped) "翻回正面" else "翻面") { onFlip() }) {
        Column(Modifier.padding(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(f.front.word, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
                    if (f.front.phonetic.isNotBlank()) Text(f.front.phonetic, style = MaterialTheme.typography.bodyMedium, color = c.text2)
                }
                IconButton({ state.speak(f.front.word) }, Modifier.size(48.dp)) { Icon(Icons.Default.PlayArrow, "发音") }
            }
            Spacer(Modifier.height(12.dp))
            val hl = buildAnnotatedString {
                append(f.front.sentence)
                if (f.front.hlStart >= 0) addStyle(SpanStyle(background = c.selection, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), f.front.hlStart, f.front.hlEnd)
            }
            Text(hl, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = androidx.compose.ui.unit.TextUnit(1.55f, androidx.compose.ui.unit.TextUnitType.Em)))
            if (!flipped) Text("•  点击翻面  •", style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.fillMaxWidth().padding(top = 14.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            else {
                Spacer(Modifier.height(12.dp)); Hairline(); Spacer(Modifier.height(10.dp))
                f.back.definitions.forEach { (pos, zh) -> Row(Modifier.padding(vertical = 2.dp)) {
                    if (pos.isNotBlank()) Text(pos + ".", style = MaterialTheme.typography.bodyMedium, color = c.text2, modifier = Modifier.width(44.dp))
                    Text(zh, style = MaterialTheme.typography.bodyLarge) } }
                if (f.back.tags.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { f.back.tags.forEach { Pill(it, Tone.OUTLINE) } }
                if (f.back.contextZh.isNotBlank()) { Text("本句语境义", style = MaterialTheme.typography.labelMedium, color = c.text2, modifier = Modifier.padding(top = 12.dp)); Text(f.back.contextZh, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                if (f.back.note.isNotBlank()) Caption(f.back.note, Modifier.padding(top = 4.dp))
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
                    ReadFilter.ALL -> if (marked) SpanStyle(background = c.selection) else null
                    ReadFilter.HIDE_FAMILIAR -> if (ws == WordStatus.KNOWN) SpanStyle(color = c.text.copy(alpha = 0.30f)) else if (marked) SpanStyle(background = c.selection) else null
                    ReadFilter.MARKED_ONLY -> if (marked) SpanStyle(background = c.selection, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) else SpanStyle(color = c.text.copy(alpha = 0.42f))
                }
                if (styleT != null) addStyle(styleT, s.start + t.start, s.start + t.end)
            }
            if (sel != null && sel.first == s.segment.id) addStyle(SpanStyle(background = c.selection, textDecoration = TextDecoration.Underline), s.start + sel.second, s.start + sel.third)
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
