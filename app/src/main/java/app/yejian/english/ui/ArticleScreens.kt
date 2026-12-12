package app.yejian.english.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.animation.animateContentSize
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
    val readFrac by remember(article.id) { derivedStateOf { val n = article.current.paragraphs.size.coerceAtLeast(1); val info = readerList.layoutInfo
        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1; if (lastVisible < 0) 0f else ((lastVisible + 1).toFloat() / n).coerceIn(0f, 1f) } }
    LaunchedEffect(readFrac) { if (readFrac > 0f) state.setReadProgress(article.id, maxOf(readFrac, state.readProgress.value[article.id] ?: 0f)) }
    BackHandler { state.lookup.close(); onBack() }
    Scaffold(containerColor = c.bg, topBar = {
        Column {
            var moveMenu by remember { mutableStateOf(false) }
            val spaceNow by state.spaces.collectAsState()
            TopAppBar(title = { Column { Text(article.title, maxLines = 1, style = MaterialTheme.typography.titleMedium); if (!article.isDemo) Text(state.spaceName(article.spaceId), style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.padding(top = 1.dp).let { if (spaceNow.size > 1) it else it }) } },
                navigationIcon = { IconButton({ state.lookup.close(); onBack() }, Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                actions = { IconButton({ showPrefs = true }, Modifier.size(48.dp)) { Icon(Icons.Default.Settings, "阅读设置") }
                    if (!article.isDemo) Box { IconButton({ moveMenu = true }, Modifier.size(48.dp)) { Icon(Icons.Default.MoreVert, "更多：移动到空间") }
                        DropdownMenu(moveMenu, { moveMenu = false }, containerColor = c.surface) {
                            Text("移动到空间", style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                            spaceNow.forEach { s -> DropdownMenuItem({ Text(s.name + if (s.id == article.spaceId) "  ✓" else "") }, { state.moveArticle(article.id, s.id); moveMenu = false }, enabled = s.id != article.spaceId) } } } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bg))
            SecondaryTabRow(selectedTabIndex = tab, containerColor = c.bg, contentColor = c.text) {
                TABS.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, Modifier.heightIn(min = 48.dp), text = { Text(t) }) }
            }
            if (tab == 0) ThinProgress(readFrac, height = 2.dp)
            if (article.isDemo) Caption("示例文章 · 不计入正式统计", Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        }
    }) { pad ->
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
            val edge = edgePadding(maxWidth); val wide = maxWidth >= 600.dp
            when (tab) {
                0 -> ReaderTab(state, article, readerList, edge, wide)
                1 -> CardsTab(state, article, edge)
                2 -> TranslateTab(state, article, edge)
                else -> PracticeTab(state, article, edge)
            }
        }
    }
    if (showPrefs) ModalBottomSheet({ showPrefs = false }, containerColor = c.surface, shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)) {
        Column(Modifier.padding(20.dp)) { val p by state.prefs.collectAsState(); ReadingPrefsEditor(p) { state.setPrefs(it) }; Spacer(Modifier.height(24.dp)) }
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
    fun onTap(pi: Int, segId: String, sentence: String, tokenIdx: Int) {
        val local = state.wordLookup.lookupAt(sentence, tokenIdx) ?: return
        if (savedScroll == null) savedScroll = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        state.lookup.tap(segId, v.versionNo, sentence, local)
        state.record(EventType.LOOKUP, local.entry?.headword ?: local.surface, article.id, article.isDemo, null)
        // 防遮挡：底部半屏时把原句滚入上半屏可见区
        if (!wide) scope.launch { list.animateScrollToItem(pi) }
    }
    fun close() { state.lookup.close(); savedScroll?.let { (i, o) -> scope.launch { list.scrollToItem(i, o) } }; savedScroll = null }
    Row(Modifier.fillMaxSize()) {
        LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(horizontal = edge, vertical = 16.dp)) {
            itemsIndexed(v.paragraphs, key = { _, p -> p.id }) { pi, p ->
                val style = readingStyle(prefs, c)
                val ranges = mutableListOf<Triple<Int, Int, String>>()
                val text = buildAnnotatedString {
                    p.segments.forEachIndexed { i, s ->
                        if (i > 0) append(" ")
                        val st = length; append(s.text); ranges += Triple(st, length, s.id)
                        val pp = panel
                        if (pp != null && pp.key.segmentId == s.id) addStyle(SpanStyle(background = c.selection, textDecoration = TextDecoration.Underline), st + pp.local.start, st + pp.local.end)
                    }
                }
                var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                Text(text, style = style, onTextLayout = { layout = it },
                    modifier = Modifier.padding(bottom = 20.dp).semantics { contentDescription = text.text }.pointerInput(text) {
                        detectTapGestures { pos ->
                            val off = layout?.getOffsetForPosition(pos) ?: return@detectTapGestures
                            val r = ranges.firstOrNull { off >= it.first && off < it.second } ?: return@detectTapGestures
                            val seg = p.segments.first { it.id == r.third }
                            val local = off - r.first
                            val ti = Tokenizer.tokens(seg.text).indexOfFirst { local >= it.start && local < it.end }
                            if (ti >= 0) onTap(pi, seg.id, seg.text, ti)
                        }
                    })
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
    var picked by remember(p.requestId) { mutableStateOf<String?>(null) }
    Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState())) {
        val e = p.local.entry
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (p.local.isPhrase && e != null) "${p.local.surface} → ${e.headword}" else (e?.headword ?: p.local.surface), style = MaterialTheme.typography.headlineSmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif), modifier = Modifier.weight(1f))
            IconButton({ state.speak(e?.headword ?: p.local.surface) }, Modifier.size(48.dp)) { Icon(Icons.Default.PlayArrow, "发音") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            if (e != null) Pill(e.pos, Tone.NEUTRAL)
            if (p.local.isPhrase) Pill("短语优先", Tone.ACCENT)
            e?.let { state.banks.examTags(it.headword) }?.forEach { Pill(it + " · 演示", Tone.OUTLINE) }
        }
        YCard(padding = 12.dp) {
            Text("本地词典", style = MaterialTheme.typography.labelSmall, color = c.text2)
            if (e != null) e.senses.forEachIndexed { i, s -> Text((i + 1).toString() + ". " + s.zh, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp)) }
            else Caption("本地词典暂无此词")
            Text("来源：" + p.local.sourceLabel, style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.padding(top = 6.dp))
        }
        if (p.local.alternatives.isNotEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            p.local.alternatives.forEach { alt -> AssistChip({ state.lookup.tap(p.key.segmentId, p.key.versionNo, p.sentence, alt) }, { Text("改查 " + (alt.entry?.headword ?: alt.surface)) }, Modifier.heightIn(min = 48.dp)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)) { Text("本句语境义", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.width(8.dp)); Pill("AI", Tone.STRONG) }
        when (val a = p.ai) {
            AiSenseState.NeedsConsent -> {
                Caption("将把本句发送给 AI 服务「${state.senseAi.serviceId}」（本地测试替身）以补充语境义。")
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietButton("允许本次") { state.lookup.answerConsent(ConsentDecision.ALLOW_ONCE) }
                    QuietButton("记住此服务") { state.lookup.answerConsent(ConsentDecision.REMEMBER_SERVICE) }
                }
                TextButton({ state.lookup.answerConsent(ConsentDecision.LOCAL_ONLY) }, Modifier.heightIn(min = 48.dp)) { Text("仅本地", color = c.text2) }
            }
            AiSenseState.LocalOnly -> Caption("已设为仅本地，可在设置中撤销")
            AiSenseState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.text2); Spacer(Modifier.width(8.dp)); Caption("补充中…（本地释义已可用）") }
            is AiSenseState.Ready -> { Text(a.result.contextMeaningZh, style = MaterialTheme.typography.bodyLarge); Caption(a.result.evidence + if (a.fromCache) " · 缓存" else "") }
            is AiSenseState.Failed -> Warn(a.message)
            AiSenseState.Idle -> {}
        }
        val binding = e?.let { SenseBinder.bind(it, (p.ai as? AiSenseState.Ready)?.result, picked) }
        if (e != null && binding != null) {
            Spacer(Modifier.height(12.dp))
            if (binding.needsConfirm) Warn("义项待确认：请选择本句对应的义项") else Caption("将收为：${binding.point.headword} · ${binding.point.pos} · ${binding.senseZh}")
            if (e.senses.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                e.senses.forEach { s -> FilterChip(binding.point.senseId == s.id, { picked = s.id }, { Text(s.zh) }, Modifier.heightIn(min = 48.dp)) }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(if (added) "已收入" else if (binding?.needsConfirm == true) "收进本文（待确认义项）" else "收进本文", enabled = !added && e != null) {
                val b = binding ?: return@PrimaryButton
                val cand = Candidate(b.point, b.senseZh,
                    listOf(Occurrence(article.id, app.yejian.english.domain.article.SpanAnchor(p.key.segmentId, p.local.start, p.local.end, p.key.versionNo), p.local.surface)), b.needsConfirm)
                val plan = state.book.plan(listOf(cand), CardMode.RECOGNIZE)
                state.commitCards("lookup:${p.key}", plan, CardMode.RECOGNIZE, article.isDemo); added = true
            }
            QuietButton("关闭", onClick = onClose)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun CardsTab(state: AppState, article: Article, edge: androidx.compose.ui.unit.Dp) {
    val c = LocalYejian.current
    val ver by state.cardsVersion.collectAsState()
    var studying by rememberSaveable(article.id) { mutableStateOf(false) }
    val articleCardIds = remember(ver) { state.book.cards.values.filter { card -> card.occurrences.any { it.articleId == article.id } }.map { it.id }.toSet() }
    if (studying) { StudyView(state, article, articleCardIds, edge) { studying = false }; return }
    val base = remember(article.current.versionNo) { state.candidateGen.generate(article.id, article.current) }
    var ranked by remember(article.current.versionNo) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(article.current.versionNo) {
        // 异步 AI 重点排序：不阻塞主线程；离线时降级为本地完整清单
        ranked = if (!state.online) emptyList() else runCatching { state.rankAi.rank(base.map { it.point.key }, article.current.fullText) }.getOrDefault(emptyList())
    }
    val cands = remember(base, ranked) { state.candidateGen.overlayAi(base, ranked.orEmpty()) }
    val sel = remember(base) { SelectionState(cands) }
    sel.all = cands
    if (ranked == null && sel.showAiOnly && base.isNotEmpty()) sel.showAiOnly = false
    var tick by remember { mutableIntStateOf(0) }
    var lastBatch by remember { mutableStateOf<Pair<String, BatchResult>?>(null) }
    var confirm by remember { mutableStateOf<DedupPlan?>(null) }
    var hideOld by rememberSaveable(article.id) { mutableStateOf(false) }
    tick.let { }
    LazyColumn(contentPadding = PaddingValues(horizontal = edge, vertical = 12.dp)) {
        item {
            Text("本文卡片 ${articleCardIds.size} 张", style = MaterialTheme.typography.titleMedium)
            if (articleCardIds.isNotEmpty()) PrimaryButton("开始学习", Modifier.fillMaxWidth().padding(vertical = 8.dp)) { studying = true }
            SectionTitle("候选词（完整清单 ${cands.size} 项）")
            if (ranked == null) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = c.text2); Spacer(Modifier.width(8.dp)); Caption("AI 重点排序中…可先从全部中勾选") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Segmented(listOf(true to "AI 重点", false to "全部"), sel.showAiOnly, { sel.showAiOnly = it; tick++ }, Modifier.weight(1f))
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) { Text("排除已有卡片的旧项", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)); Switch(hideOld, { hideOld = it; tick++ }) }
            val hidden = sel.hiddenSelectedCount(); if (hidden > 0) Row(Modifier.padding(top = 6.dp)) { Pill("另有 $hidden 项已选但被隐藏", Tone.ACCENT) }
            Row {
            }
        }
        val vis = sel.visible().filter { cand -> !hideOld || state.book.cards.values.none { it.point.headword == cand.point.headword && !it.excluded } }
        itemsIndexed(vis, key = { _, it -> it.point.key + tick }) { _, cand ->
            val checked = cand.point.key in sel.selected
            Row(Modifier.fillMaxWidth().clickable { sel.toggle(cand.point.key); tick++ }.heightIn(min = 56.dp).padding(vertical = 8.dp).semantics(mergeDescendants = true) { stateDescription = if (checked) "已选" else "未选" }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked, { sel.toggle(cand.point.key); tick++ }, colors = CheckboxDefaults.colors(checkedColor = c.primary, checkmarkColor = c.onPrimary))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(cand.point.headword, style = MaterialTheme.typography.titleMedium)
                        if (cand.aiFocus) Pill("AI 重点", Tone.STRONG)
                        if (cand.ambiguous) Pill("待判断", Tone.WARN)
                        val existing = state.book.cards.values.firstOrNull { it.point.headword == cand.point.headword }
                        if (existing != null) Pill(if (existing.point.senseId == cand.point.senseId) "复用" else "熟词新义", Tone.ACCENT)
                    }
                    Caption(cand.senseZh + " · 出现 ${cand.occurrences.size} 次")
                }
            }
            Hairline()
        }
        item {
            Spacer(Modifier.height(12.dp))
            if (sel.selected.isNotEmpty()) { val pv = remember(tick, sel.selected.size) { state.book.plan(cands.filter { it.point.key in sel.selected }, CardMode.RECOGNIZE).preview }; Row(Modifier.padding(bottom = 8.dp)) { Pill("确认前预览：" + pv, Tone.ACCENT) } }
            PrimaryButton("制卡（已选 ${sel.selected.size}）", Modifier.fillMaxWidth(), enabled = sel.selected.isNotEmpty()) {
                confirm = state.book.plan(cands.filter { it.point.key in sel.selected }, CardMode.RECOGNIZE)
            }
            lastBatch?.let { (id, r) ->
                Row(verticalAlignment = Alignment.CenterVertically) { Caption("本批新建 ${r.created.size} · 复用 ${r.reusedLinks.size}"); TextButton({ state.undoBatch(id, r); lastBatch = null }) { Text("撤销本批", color = c.text) } }
            }
            if (!state.online) Caption("离线：候选来自本地词典，AI 重点排序不可用")
        }
    }
    confirm?.let { plan ->
        AlertDialog({ confirm = null }, containerColor = c.surface,
            title = { Text("确认制卡") }, text = { Column { Text(plan.preview); if (plan.pendingCount > 0) Caption("待判断项需在原文中确认义项后再制卡") } },
            confirmButton = { TextButton({ val id = "batch:" + article.id + ":" + sel.selected.sorted().joinToString(","); lastBatch = id to state.commitCards(id, plan, CardMode.RECOGNIZE, article.isDemo); confirm = null }) { Text("确认", color = c.text) } },
            dismissButton = { TextButton({ confirm = null }) { Text("取消", color = c.text2) } })
    }
}

@Composable
fun StudyView(state: AppState, article: Article, articleCardIds: Set<String>, edge: androidx.compose.ui.unit.Dp, onExit: () -> Unit) {
    val c = LocalYejian.current
    var kindIdx by rememberSaveable { mutableIntStateOf(1) }
    val kind = QueueKind.entries[kindIdx]
    val now = System.currentTimeMillis()
    val queue = rememberSaveable(kindIdx) { state.scheduler.queue(kind, state.book.cards.keys.toList(), articleCardIds, now, now + 86_400_000L) }
    var idx by rememberSaveable(kindIdx) { mutableIntStateOf(0) }
    var flipped by rememberSaveable(kindIdx, idx) { mutableStateOf(false) }
    var done by rememberSaveable(kindIdx) { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(horizontal = edge).verticalScroll(rememberScrollState())) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            listOf("今天到期", "本文新卡", "本文到期", "自由练习").forEachIndexed { i, l -> FilterChip(kindIdx == i, { kindIdx = i }, { Text(l) }, Modifier.heightIn(min = 48.dp)) }
        }
        if (kind == QueueKind.FREE_PRACTICE) Caption("自由练习不改变排期")
        val id = queue.getOrNull(idx)
        val card = id?.let { state.book.cards[it] }
        if (card == null) {
            SectionTitle("这一组完成了")
            Caption("本次完成 $done 张")
            if (done > 0) SuggestionSummary(state)
            QuietButton("返回候选") { onExit() }
            return@Column
        }
        Caption("${idx + 1} / ${queue.size}")
        val occ = card.occurrences.firstOrNull { it.articleId == article.id } ?: card.occurrences.first()
        val seg = state.article(occ.articleId)?.current?.segment(occ.anchor.segmentId)
        Surface(color = c.surface, shape = RoundedCornerShape(20.dp), border = androidx.compose.foundation.BorderStroke(1.dp, c.line), shadowElevation = 1.dp, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).animateContentSize()) {
            Column(Modifier.padding(22.dp)) {
                val sentence = seg?.text ?: occ.surface
                val hl = buildAnnotatedString {
                    append(sentence)
                    val s = occ.anchor.start; val e = occ.anchor.end
                    if (seg != null && e <= sentence.length) addStyle(SpanStyle(background = c.selection, textDecoration = TextDecoration.Underline), s, e)
                }
                // 正面：仅原句高亮 + 单一问题；读屏描述不含答案
                Text(hl, style = readingStyle(state.prefs.collectAsState().value, c))
                Spacer(Modifier.height(12.dp))
                Text("划线部分在这句里是什么意思？", style = MaterialTheme.typography.bodyLarge)
                if (flipped) {
                    Hairline(); Spacer(Modifier.height(8.dp))
                    Text(card.senseZh, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    Caption("依据：" + card.point.headword + " · " + card.point.pos + " · 出处 ${card.occurrences.size} 处")
                    ParaphraseQuick(state, card)
                }
            }
        }
        if (!flipped) PrimaryButton("翻面", Modifier.fillMaxWidth()) { flipped = true }
        else {
            val preview = state.scheduler.fsrs.preview(state.scheduler.state(card.id), now)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Rating.entries.forEach { r ->
                    val days = ((preview[r]!!.due!! - now) / 86_400_000L)
                    QuietButton(r.zh + "\n" + (if (days < 1) "<1天" else "${days}天"), Modifier.weight(1f)) {
                        state.rate(card.id, r, kind, article.id, article.isDemo, helped = false)
                        if (r == Rating.AGAIN) state.suggestions.offer(PracticeSuggestion("again:${card.id}", "「${card.point.headword}」本次忘了", 3, 2, 0))
                        done++; idx++
                    }
                }
            }
        }
        if (idx > 0) TextButton({ state.undoRate(); idx--; done = (done - 1).coerceAtLeast(0) }, Modifier.heightIn(min = 48.dp)) { Text("撤销上一张（恢复排期）", color = c.text2) }
    }
}

@Composable
fun SuggestionSummary(state: AppState) {
    var tick by remember { mutableIntStateOf(0) }
    val list = remember(tick) { state.suggestions.summary() }
    if (list.isEmpty()) return
    SectionTitle("加练建议（确认后才执行）")
    list.forEach { s ->
        Text(s.reason, style = MaterialTheme.typography.bodyLarge)
        Caption("${s.questionCount} 题 · 约 ${s.estMinutes} 分钟 · 新增长期卡 ${s.newLongTermCards} 张")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton("确认加练") { state.suggestions.confirm(s.id); tick++ }
            TextButton({ state.suggestions.dismiss(s.id); tick++ }) { Text("不用了", color = LocalYejian.current.text2) }
        }
    }
}

@Composable
fun TranslateTab(state: AppState, article: Article, edge: androidx.compose.ui.unit.Dp) {
    val c = LocalYejian.current
    val scope = rememberCoroutineScope()
    var para by rememberSaveable(article.id) { mutableStateOf(false) }
    var unit by rememberSaveable(article.id, para) { mutableIntStateOf(0) }
    val v = article.current
    val units = if (para) v.paragraphs.map { p -> p.id to p.segments.joinToString(" ") { it.text } } else v.segments.map { it.id to it.text }
    val (uid, source) = units[unit.coerceIn(0, units.size - 1)]
    val key = DraftKey(article.id, v.versionNo, if (para) Granularity.PARAGRAPH else Granularity.SENTENCE, uid)
    var text by rememberSaveable(key.toString()) { mutableStateOf(state.drafts.get(key)) }
    val session = remember(key) { TranslationSession(source) }
    var round by remember(key) { mutableIntStateOf(0) }
    var cmp by remember(key) { mutableStateOf<RoundComparison?>(null) }
    var err by remember(key) { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(horizontal = edge).verticalScroll(rememberScrollState()).imePadding()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
            Segmented(listOf(false to "逐句", true to "逐段"), para, { para = it }, Modifier.weight(1f))
            val (d, t) = state.drafts.progress(article.id, key.granularity, units.size); Pill("完成 $d / $t", Tone.NEUTRAL)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ unit = (unit - 1).coerceAtLeast(0) }, enabled = unit > 0) { Text("上一" + if (para) "段" else "句", color = c.text) }
            Caption("${unit + 1} / ${units.size}"); Spacer(Modifier.weight(1f))
            TextButton({ unit = (unit + 1).coerceAtMost(units.size - 1) }, enabled = unit < units.size - 1) { Text("下一" + if (para) "段" else "句", color = c.text) }
        }
        YCard {
            Text("原文", style = MaterialTheme.typography.labelSmall, color = c.text2)
            Text(source, style = readingStyle(state.prefs.collectAsState().value, c))
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(text, { text = it; state.saveDraft(key, it) }, label = { Text(if (round == 0) "你的初译" else "改译") }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp))
        Caption("草稿自动保存")
        err?.let { Warn(it) }
        Spacer(Modifier.height(8.dp))
        when (round) {
            0 -> PrimaryButton("提交初译", Modifier.fillMaxWidth(), enabled = text.isNotBlank()) {
                scope.launch {
                    if (!state.online) { err = "离线：草稿已保存，联网后再提交"; return@launch }
                    runCatching { state.translationAi.critique(source, text, 1) }.onSuccess { raw ->
                        val vc = CritiqueValidator.validate(raw, source, text); session.submitFirst(text, vc); round = 1; err = null
                        state.record(EventType.TRANSLATION_SUBMIT, uid, article.id, article.isDemo, vc.overall == Verdict.CORRECT, first = true)
                    }.onFailure { err = "批改失败：" + (it.message ?: "") + "（草稿已保存）" }
                }
            }
            else -> {
                val f = session.first
                if (f != null && cmp == null) {
                    SectionTitle(when (f.overall) { Verdict.CORRECT -> "意思准确，直接通过"; Verdict.POLISH_OPTIONAL -> "意思没错，可选润色"; else -> "有实质误译，请改译" })
                    if (f.rejected > 0) YCard(padding = 12.dp) { Row(verticalAlignment = Alignment.CenterVertically) { Pill("防泄题", Tone.STRONG); Spacer(Modifier.width(8.dp)); Text("已拦截 ${f.rejected} 条可能含答案的模型反馈", style = MaterialTheme.typography.bodySmall) } }
                    if (round == 1) Text("第一轮只给错误位置与类型提示，不给参考译文；改译后再对照。", style = MaterialTheme.typography.bodySmall, color = c.text2)
                    f.issues.forEach { iss -> IssueRow(iss, session, tick) { tick++ } }
                if (f.issues.any { it.verdict == Verdict.SUBSTANTIVE_ERROR }) QuietButton("按错因再练（到「练习」页开始）", Modifier.fillMaxWidth()) {
                    state.retryIssues.value = state.retryIssues.value + f.issues.filter { it.verdict == Verdict.SUBSTANTIVE_ERROR && !it.disputed }.map { Triple(it, source, text) } }
                    PrimaryButton(if (f.overall == Verdict.CORRECT) "完成并查看参考" else "提交改译", Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        scope.launch { runCatching {
                            val raw = state.translationAi.critique(source, text, 2)
                            cmp = session.submitRevision(text, CritiqueValidator.validate(raw, source, text), state.translationAi.reference(source))
                            state.markDone(key)
                        }.onFailure { err = "批改失败：" + (it.message ?: "") } }
                    }
                }
                cmp?.let { r ->
                    SectionTitle("两稿对照")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        YCard(Modifier.weight(1f), padding = 12.dp) { Pill("初译", Tone.OUTLINE); Text(r.firstDraft, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp)) }
                        YCard(Modifier.weight(1f), padding = 12.dp, emphasized = true) { Pill("改译", Tone.STRONG); Text(r.revised, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp)) }
                    }
                    Caption("改对 ${r.fixed.size} 处 · 剩余 ${r.remaining.size} 处 · 计错 ${session.countedErrors(session.second!!)}")
                    r.remaining.forEach { iss -> IssueRow(iss, session, tick) { tick++ } }
                    Spacer(Modifier.height(12.dp)); YCard { Text("参考译文", style = MaterialTheme.typography.labelSmall, color = c.text2); Text(r.reference, style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
fun IssueRow(iss: Issue, session: TranslationSession, tick: Int, onChange: () -> Unit) {
    val c = LocalYejian.current
    var disputed by remember(iss.id, tick) { mutableStateOf(false) }
    Column(Modifier.padding(vertical = 8.dp)) {
        Text("原文「${iss.sourceSpan}」" + if (iss.draftSpan.isNotEmpty()) " ↔ 译文「${iss.draftSpan}」" else " · 未译出", style = MaterialTheme.typography.bodyLarge)
        if (iss.verdict == Verdict.SUBSTANTIVE_ERROR) Warn(iss.hint) else Caption(iss.hint)
        TextButton({ session.dispute(iss.id); disputed = true; onChange() }, enabled = !disputed) { Text(if (disputed) "已质疑，不计错" else "质疑批改", color = c.text2) }
    }
    Hairline()
}

@Composable
fun PracticeTab(state: AppState, article: Article, edge: androidx.compose.ui.unit.Dp) {
    Column(Modifier.fillMaxSize().padding(horizontal = edge).verticalScroll(rememberScrollState())) {
        SectionTitle("练习")
        Caption("自由练习不改变排期。下列题型都由你点「练一下」开始，答题前不显示解析。")
        PracticeHub(state, article)
        SuggestionSummary(state)
    }
}
