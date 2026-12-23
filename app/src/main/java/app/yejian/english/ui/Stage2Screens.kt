package app.yejian.english.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.AppState
import app.yejian.english.ai.ocr.OcrPurpose
import app.yejian.english.ai.ocr.OcrUpload
import app.yejian.english.domain.article.SpanAnchor
import app.yejian.english.domain.backup.*
import app.yejian.english.domain.cards.*
import app.yejian.english.domain.importer.*
import app.yejian.english.domain.vocab.*
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 千分位计数（词条数等大数字用，真实数据格式化）。 */
private fun fmtCount(n: Int): String = "%,d".format(java.util.Locale.US, n)

/** 输入框：奶油底 + 大圆角边框 + 深绿聚焦（新视觉统一）。 */
@Composable
private fun bankFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = LocalYejian.current.surface, unfocusedContainerColor = LocalYejian.current.surface,
    focusedBorderColor = LocalYejian.current.hero, unfocusedBorderColor = LocalYejian.current.line.copy(alpha = 0.7f),
    focusedTextColor = LocalYejian.current.text, unfocusedTextColor = LocalYejian.current.text,
    cursorColor = LocalYejian.current.hero,
    focusedLabelColor = LocalYejian.current.hero, unfocusedLabelColor = LocalYejian.current.text2,
    focusedPlaceholderColor = LocalYejian.current.text2, unfocusedPlaceholderColor = LocalYejian.current.text2,
)

/** 勾选框：深绿选中 + 奶油勾。 */
@Composable
private fun yCheckboxColors() = CheckboxDefaults.colors(
    checkedColor = LocalYejian.current.hero, checkmarkColor = LocalYejian.current.onHero,
    uncheckedColor = LocalYejian.current.text2,
)

/** 筛选芯片：选中深绿实底奶油字，未选奶油底。 */
@Composable
private fun yChipColors() = FilterChipDefaults.filterChipColors(
    containerColor = LocalYejian.current.surface, labelColor = LocalYejian.current.text2,
    selectedContainerColor = LocalYejian.current.hero, selectedLabelColor = LocalYejian.current.onHero,
)

/** 词库行首徽章：莫兰迪实色圆角矩形 + 奶油衬线字（考试词库按设计图定色，其余按名称稳定取色）。 */
@Composable
private fun BankBadge(bank: WordBank) {
    val c = LocalYejian.current
    val key = (bank.id + " " + bank.name).uppercase()
    val (label, color) = when {
        "TEM-8" in key || "专业八级" in key -> "TEM-8" to c.plum
        "TEM-4" in key || "专业四级" in key -> "TEM-4" to c.brown
        "CET-6" in key || "CET6" in key || "六级" in key -> "CET-6" to c.sage
        "CET-4" in key || "CET4" in key || "四级" in key -> "CET-4" to c.hero
        "考研" in key -> "考研" to c.clay
        "IELTS" in key || "雅思" in key -> "IELTS" to c.slate
        "TOEFL" in key || "托福" in key -> "TOEFL" to c.brown
        "GRE" in key -> "GRE" to c.slate
        bank.status == BankStatus.PERSONAL -> "自建" to c.sage
        else -> bank.name.replace(" ", "").take(4) to
            listOf(c.hero, c.sage, c.brown, c.plum, c.clay, c.slate)[(bank.name.hashCode() and Int.MAX_VALUE) % 6]
    }
    Box(Modifier.width(84.dp).height(52.dp).clip(RoundedCornerShape(16.dp)).background(color), contentAlignment = Alignment.Center) {
        Text(label, color = if (c.isDark && color != c.hero) Color(0xFF2A2118) else c.onHero, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 15.sp), maxLines = 1)
    }
}

/** 词库分组卡行：徽章 + 名称 + 副行 + 右箭头。 */
@Composable
private fun BankRow(index: Int, bank: WordBank, subtitle: String, onClick: () -> Unit) {
    val c = LocalYejian.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text((index+1).toString().padStart(2, '0'), fontFamily = FontFamily.Serif, fontSize = 24.sp,
            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, color = c.primary)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(listOf("CET-4 ", "CET-6 ", "TEM-4 ", "TEM-8 ", "IELTS ").fold(bank.name) { n, pre -> n.removePrefix(pre) }, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 17.sp), color = c.text)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = c.text2)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2.copy(alpha = 0.75f), modifier = Modifier.size(20.dp))
    }
}

/** 返回词库：奶油胶囊块（文案原样）。 */
@Composable
private fun BackToBanks(onBack: () -> Unit) {
    val c = LocalYejian.current
    val shape = RoundedCornerShape(Radii.pill)
    Row(Modifier.padding(top = 14.dp, bottom = 6.dp).wrapContentWidth().clip(shape).background(c.surface)
        .border(1.dp, c.line.copy(alpha = 0.7f), shape).clickable(onClick = onBack)
        .heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("← 返回词库", color = c.text, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
    }
}

/** PDF / Word 导入：本地解析 → 选页 → （可选）仅选中扫描页送 OCR → 对照校对后填入正文框。 */
@Composable
fun DocumentImportSection(state: AppState, mode: ImportMode, onText: (title: String, paragraphs: List<String>) -> Unit) {
    val c = LocalYejian.current
    val scope = rememberCoroutineScope()
    var bytes by remember { mutableStateOf<ByteArray?>(null) }
    var name by remember { mutableStateOf("") }
    var pages by remember { mutableStateOf<List<SourcePage>>(emptyList()) }
    var selected by remember { mutableStateOf(setOf<Int>()) }
    var msg by remember { mutableStateOf<String?>(null) }
    var plan by remember { mutableStateOf<OcrPlan?>(null) }
    var proof by remember { mutableStateOf<ProofreadSession?>(null) }
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true; msg = null; pages = emptyList(); proof = null
            runCatching { withContext(Dispatchers.IO) {
                val b = state.docReader.readBytes(uri); val n = state.docReader.displayName(uri); bytes = b; name = n
                if (n.lowercase().endsWith(".pdf")) { pages = state.docReader.pdfPages(b); selected = pages.filter { it.kind != PageKind.TEXT }.map { it.userPage }.toSet(); null }
                else DocxParser.parse(b, n)
            } }.onSuccess { r ->
                when (r) {
                    is DocParseResult.Ok -> onText(name.substringBeforeLast('.'), DocxParser.toParagraphs(r.blocks))
                    is DocParseResult.NeedsCloud -> msg = r.reason + "。" + r.disclosure
                    is DocParseResult.Failed -> msg = r.reason
                    null -> { val issues = PageQuality.checkOrder(pages); if (issues.isNotEmpty()) msg = issues.joinToString("；") }
                }
            }.onFailure { msg = "解析失败：${it.message}（未生成文章）" }
            busy = false
        }
    }
    Spacer(Modifier.height(12.dp))
    QuietButton(if (mode == ImportMode.PDF) "选择 PDF 文件" else "选择 Word 文件", Modifier.fillMaxWidth()) { picker.launch(if (mode == ImportMode.PDF) arrayOf("application/pdf") else arrayOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/msword")) }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp), color = c.sage, trackColor = c.track)
    msg?.let { Warn(it) }
    if (pages.isNotEmpty()) {
        SectionTitle("$name · ${pages.size} 页")
        ModeHint("勾选需要识别的页面", "文字层页在本机提取；扫描/混合页只有勾选并确认后才会单独发送识别。")
        pages.forEach { p ->
            val kind = when (p.kind) { PageKind.TEXT -> "文字层"; PageKind.SCANNED -> "扫描页"; PageKind.MIXED -> "混合页"; PageKind.EMPTY -> "空白" }
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(Radii.control)).background(c.surface)
                .border(1.dp, c.line.copy(alpha = 0.65f), RoundedCornerShape(Radii.control))
                .clickable { selected = if (p.userPage in selected) selected - p.userPage else selected + p.userPage }
                .heightIn(min = 52.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(p.userPage in selected, { selected = if (p.userPage in selected) selected - p.userPage else selected + p.userPage }, colors = yCheckboxColors())
                Text("第 ${p.userPage} 页 · $kind", style = MaterialTheme.typography.bodyLarge); Spacer(Modifier.width(8.dp))
                Caption("质量 ${(PageQuality.score(p.text) * 100).toInt()}%")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton("识别选中扫描页") { plan = OcrPlanner.plan(pages, selected, state.ocr.serviceName, state.ocr.endpoint, canExtractPages = true); if (plan == null) msg = "未选中扫描/混合页" }
            PrimaryButton("仅用文字层") { onText(name.substringBeforeLast('.'), OcrPlanner.merge(pages.filter { it.userPage in selected || it.kind == PageKind.TEXT }, emptyMap()).map { it.second }.filter { it.isNotBlank() }) }
        }
    }
    proof?.let { s ->
        SectionTitle("对照校对")
        YCard(padding = 16.dp) {
            s.pages.values.forEach { p -> Caption("第 ${p.userPage} 页 · " + when (p.status) { PageStatus.OK -> "已识别"; PageStatus.FAILED -> "失败"; PageStatus.EDITED -> "已人工修改"; PageStatus.PENDING -> "未处理" }) }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton("去页眉页脚") { s.removeHeadersFooters(); proof = s }
            if (s.failedPages().isNotEmpty()) QuietButton("只重试失败页") { plan = OcrPlanner.plan(pages, s.failedPages().toSet(), state.ocr.serviceName, state.ocr.endpoint, true) }
            PrimaryButton("填入正文") { val text = OcrPlanner.merge(pages, s.pages.mapValues { it.value.effective }).map { it.second }; onText(name.substringBeforeLast('.'), text.flatMap { it.split(Regex("\\n\\s*\\n")) }.filter { it.isNotBlank() }) }
        }
    }
    plan?.let { pl ->
        AlertDialog({ plan = null }, containerColor = c.surface, shape = RoundedCornerShape(Radii.card), title = { Text("发送前确认", fontWeight = FontWeight.SemiBold) }, text = { Text(pl.disclosure.message) },
            confirmButton = { TextButton({ plan = null; scope.launch {
                busy = true
                val b = bytes ?: return@launch
                val imgs = withContext(Dispatchers.IO) { pl.pages.map { p -> runCatching { state.docReader.renderPage(b, p) }.getOrDefault(ByteArray(0)) } }
                val r = runCatching { app.yejian.english.ai.ocr.OcrBatch.recognizePages(state.ocr, pl.pages.zip(imgs).filter { it.second.isNotEmpty() }, "image/png", OcrPurpose.TEXT, state.aiBook.ocrConcurrency) }.getOrNull()
                val s = proof ?: ProofreadSession(pl.pages.map { ProofPage(it, pages.first { p -> p.userPage == it }.text, "", PageStatus.PENDING) })
                s.applyRetry(pl.pages.associateWith { p -> r?.pages?.firstOrNull { it.userPage == p }?.text })
                proof = s; busy = false; if (r == null) msg = "识别失败（未上传成功的页可只重试）"
            } }) { Text("确认发送", color = c.hero, fontWeight = FontWeight.SemiBold) } },
            dismissButton = { TextButton({ plan = null }) { Text("取消", color = c.text2) } })
    }
}

/** 词库：内置开源考试词表 + 个人词库；浏览、检索、按状态筛选、勾选制卡；自导词表。 */
@Composable
fun BanksScreen(state: AppState) {
    var history by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    if (history) WordHistory(state) { history = false }
    val c = LocalYejian.current
    val ver by state.banksVersion.collectAsState()
    val cardsVer by state.cardsVersion.collectAsState()
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var importing by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var bq by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val draft by state.wordImportDraft.collectAsState()
    val homeScroll = rememberScrollState()
    val scroll = if (!importing && open == null) homeScroll else key(open,importing) { rememberScrollState() }
    Column(Modifier.verticalScroll(scroll)) {
        if (importing) { WordListImport(state, draft, { state.wordImportDraft.value = it }) { importing = false }; return@Column }
        val bank = open?.let { state.banks.banks[it] }
        if (bank != null) { BankDetail(state, bank, cardsVer + ver) { open = null }; return@Column }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 18.dp, bottom = 14.dp)) {
            Text("词库", style = MaterialTheme.typography.headlineLarge.copy(fontSize = 34.sp, fontWeight = FontWeight.Bold), color = c.text, modifier = Modifier.weight(1f).semantics { heading() })
            SpaceFilterPill(state); Spacer(Modifier.width(8.dp))
            FilledTonalButton({ importing = true }, Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(Radii.pill), colors = ButtonDefaults.filledTonalButtonColors(containerColor = c.hero, contentColor = c.onHero)) { Text("导入词表", fontWeight = FontWeight.SemiBold) }
        }
        val selSp by state.selectedSpace.collectAsState()
        val arts by state.articles.collectAsState()
        val scope = remember(selSp, arts) { app.yejian.english.domain.space.SpaceScope.articleIds(arts, selSp) }
        val scoped = remember(scope, cardsVer) {
            app.yejian.english.domain.space.SpaceScope.cardsIn(state.book.cards.values.filter { !it.isDemo }, scope)
        }
        val today = reviewNow(state)
        val due = remember(scope, cardsVer, today) { state.dueQueue(scope, today).size }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(c.sageSoft).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(fmtCount(due), style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 46.sp, lineHeight = 54.sp, fontFamily = FontFamily.Serif,
                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic), color = c.primary)
                Text("张待复习", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                ReviewEntry(state)
            }
            PaperArt(app.yejian.english.R.drawable.paper_cards, Modifier.fillMaxWidth(.37f).aspectRatio(1f), small = true)
        }
        TextButton({ history = true }) { Text("我的卡片 ${fmtCount(scoped.size)} 张 · 查看义项与原句") }
        Caption("${fmtCount(state.banks.banks.size)} 个词库 · ${fmtCount(state.banks.banks.values.sumOf { it.entries.size })} 词条 · 入库不等于掌握")
        OutlinedTextField(bq, { bq = it }, Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 56.dp),
            placeholder = { Text("检索词库名称") }, singleLine = true, shape = RoundedCornerShape(28.dp), colors = bankFieldColors(),
            leadingIcon = { Icon(Icons.Default.Search, null, tint = c.text2, modifier = Modifier.size(22.dp)) })
        val match = { b: WordBank -> bq.isBlank() || b.name.contains(bq, true) }
        SettingsGroup("考试词库", if (state.dictReady.collectAsState().value) "已内置完整开源词表（CET-4/6、TEM-4/8、考研、雅思、托福、GRE 等），释义来自 ECDICT" else "正在加载内置词表…") {
            val exam = state.banks.banks.values.filter { it.status != BankStatus.PERSONAL && match(it) }
            if (exam.isEmpty()) Caption("没有匹配的词库", Modifier.padding(18.dp))
            exam.forEachIndexed { i, b -> if (i > 0) GroupDivider()
                BankRow(i, b, fmtCount(b.entries.size) + " 词 · " + (if (b.status == BankStatus.BUNDLED) "已内置" else b.status.zh) + " · " + b.source) { open = b.id } }
        }
        val personal = state.banks.banks.values.filter { it.status == BankStatus.PERSONAL && match(it) }
        SettingsGroup("自建词库") {
            if (personal.isEmpty()) SettingsRow("还没有自建词库", "支持粘贴 / TXT / CSV / TSV / xlsx / PDF / Word，导入前预览列映射与冲突", Icons.Default.Add, onClick = { importing = true })
            personal.forEachIndexed { i, b -> if (i > 0) GroupDivider()
                BankRow(i, b, fmtCount(b.entries.size) + " 词 · " + b.status.zh + if (b.source.isNotBlank()) " · " + b.source else "") { open = b.id } }
        }
        Spacer(Modifier.height(32.dp))
    }
}


@Composable
fun BankDetail(state: AppState, bank: WordBank, tick: Int, onBack: () -> Unit) {
    val c = LocalYejian.current
    var q by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<LearnState?>(null) }
    var sel by remember { mutableStateOf(setOf<String>()) }
    var info by remember(state.cardFailures.collectAsState().value) { mutableStateOf<String?>(null) }
    val list = remember(q, filter, tick, info) { state.banks.search(bank.id, q, filter) { state.learnState(it) } }
    var shown by remember(q, filter, bank.id) { mutableStateOf(200) }
    val src = app.yejian.english.domain.strategy.LearnSource.BankSrc(bank.id)
    val modes = state.policy.decide(TestPoint("_", "", null), listOf(src), emptySet()).modes
    androidx.activity.compose.BackHandler(onBack = onBack)
    BackToBanks(onBack)
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text((index+1).toString().padStart(2, '0'), fontFamily = FontFamily.Serif, fontSize = 24.sp,
            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, color = c.primary)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(bank.name, style = MaterialTheme.typography.headlineLarge.copy(fontSize = 28.sp, fontWeight = FontWeight.Bold), color = c.text, modifier = Modifier.semantics { heading() })
            Caption("${bank.status.zh} · 来源：${bank.source} · 版本 ${bank.version}")
        }
    }
    SectionHeader("本库学习策略")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(modes == setOf(CardMode.RECOGNIZE), { state.setBankModes(bank.id, setOf(CardMode.RECOGNIZE)) }, { Text("仅理解") }, Modifier.heightIn(min = 48.dp), colors = yChipColors(), shape = RoundedCornerShape(Radii.pill))
        FilterChip(CardMode.SPELL in modes, { state.setBankModes(bank.id, setOf(CardMode.RECOGNIZE, CardMode.SPELL)) }, { Text("理解 + 拼写") }, Modifier.heightIn(min = 48.dp), colors = yChipColors(), shape = RoundedCornerShape(Radii.pill))
    }
    OutlinedTextField(q, { q = it }, label = { Text("检索") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        shape = RoundedCornerShape(Radii.control), colors = bankFieldColors(),
        leadingIcon = { Icon(Icons.Default.Search, null, tint = c.text2, modifier = Modifier.size(22.dp)) })
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(filter == null, { filter = null }, { Text("全部") }, Modifier.heightIn(min = 48.dp), colors = yChipColors(), shape = RoundedCornerShape(Radii.pill))
        listOf(LearnState.NOT_IN_CARDS to "未制卡", LearnState.NEW to "新卡", LearnState.LEARNING to "学习中", LearnState.MASTERED to "已掌握").forEach { (s, l) ->
            FilterChip(filter == s, { filter = s }, { Text(l) }, Modifier.heightIn(min = 48.dp), colors = yChipColors(), shape = RoundedCornerShape(Radii.pill)) }
    }
    Caption("共 " + fmtCount(list.size) + " 词" + if (list.size > shown) "，先显示前 " + fmtCount(shown) + " 个" else "", Modifier.padding(bottom = 8.dp))
    YCard(padding = 6.dp) {
        if (list.isEmpty()) Caption("没有匹配的词", Modifier.padding(12.dp))
        list.take(shown).forEachIndexed { i, e ->
            val k = e.point.key
            if (i > 0) GroupDivider()
            Row(Modifier.fillMaxWidth().clickable { sel = if (k in sel) sel - k else sel + k }.heightIn(min = 56.dp).padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(k in sel, { sel = if (k in sel) sel - k else sel + k }, colors = yCheckboxColors())
                Column(Modifier.weight(1f)) {
                    app.yejian.english.ui.game.AddHardWord(state,app.yejian.english.domain.game.GameWord(e.headword,e.zh,e.pos,e.example))
                    Text(e.headword + "  " + e.pos, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                    Caption(e.zh + " · " + when (state.learnState(e.point)) { LearnState.NOT_IN_CARDS -> "未制卡"; LearnState.NEW -> "新卡"; LearnState.LEARNING -> "学习中"; LearnState.MASTERED -> "已掌握" } + (if (e.aiFilled.isNotEmpty()) " · AI 补全" else "") + (if (e.needsReview.isNotEmpty()) " · 待核对" else "")) }
            }
        }
    }
    if (list.size > shown) TextButton({ shown += 300 }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("显示更多（还有 " + fmtCount(list.size - shown) + " 个）", color = c.hero, fontWeight = FontWeight.SemiBold) }
    Spacer(Modifier.height(12.dp))
    val savingCards by state.savingCards.collectAsState()
    if (savingCards > 0) Caption("正在保存闪卡…")
    PrimaryButton("勾选制卡（${sel.size}）", Modifier.fillMaxWidth(), enabled = sel.isNotEmpty() && savingCards == 0) {
        val chosen = bank.entries.filter { it.point.key in sel }
        val hints = mutableListOf<String>()
        val grouped = linkedMapOf<CardMode,MutableList<Candidate>>()
        chosen.forEach { e ->
            val existing = state.book.cards.values.filter { !it.isDemo && !it.excluded && it.point == e.point }.map { it.mode }.toSet()
            val d = state.policy.decide(e.point, listOf(src), existing)
            state.policy.excludeOldPrompt(d)?.takeIf { existing.isNotEmpty() }?.let { hints += e.headword + "：" + it }
            d.modes.forEach { m ->
                val cand = Candidate(e.point, e.zh, listOf(Occurrence("bank:" + bank.id, SpanAnchor("bank", 0, 0, 0), e.headword)), false)
                grouped.getOrPut(m) { mutableListOf() }.add(cand)
            }
        }
        val submitted = sel
        info = null
        state.commitBankCards(grouped) { created, reused ->
            info = "新建 $created · 复用 $reused · 可在全部空间的闪卡复习查看" + if (hints.isNotEmpty()) "\n" + hints.joinToString("\n") else ""
            sel = sel - submitted
        }
    }
    info?.let { Spacer(Modifier.height(10.dp)); YCard(padding = 16.dp) { Caption(it) } }
    Spacer(Modifier.height(32.dp))
}

@Composable
fun WordListImport(state: AppState, onDone: () -> Unit) = WordListImport(state,"",{},onDone)

@Composable
private fun WordListImport(state: AppState, initialText: String, onDraft: (String) -> Unit, onDone: () -> Unit) {
    val c = LocalYejian.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(initialText) }
    var preview by remember { mutableStateOf<ParsePreview?>(null) }
    val batch by state.bankBatch.collectAsState()
    val saving by state.bankSaving.collectAsState()
    val error by state.bankError.collectAsState()
    LaunchedEffect(batch?.id,initialText) {
        if (batch != null && initialText.isEmpty()) { preview = null; text = "" }
    }
    if (saving) Caption("正在保存词库…")
    error?.let { Warn(it) }
    var msg by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch { runCatching { withContext(Dispatchers.IO) {
            val b = state.docReader.readBytes(uri); val n = state.docReader.displayName(uri).lowercase()
            when {
                n.endsWith(".xlsx") -> WordListParser.preview(XlsxReader.rows(b), "xlsx", state.banks.banks["mine"]?.entries.orEmpty())
                n.endsWith(".docx") -> (DocxParser.parse(b, n) as? DocParseResult.Ok)?.let { r -> val (rows, d) = WordListParser.rowsFromText(r.blocks.joinToString("\n") { it.text }); WordListParser.preview(rows, d, state.banks.banks["mine"]?.entries.orEmpty()) }
                n.endsWith(".pdf") -> { val (rows, d) = WordListParser.rowsFromText(state.docReader.pdfPages(b).joinToString("\n") { it.text }); WordListParser.preview(rows, d, state.banks.banks["mine"]?.entries.orEmpty()) }
                else -> { val (t, enc) = TextDecoding.decode(b); val (rows, d) = WordListParser.rowsFromText(t); WordListParser.preview(rows, d, state.banks.banks["mine"]?.entries.orEmpty(), encoding = enc) }
            } } }.onSuccess { preview = it; if (it == null) msg = "无法解析该文件" }.onFailure { msg = "解析失败：${it.message}" } }
    }
    val leave = { if (preview != null) preview = null else onDone() }
    androidx.activity.compose.BackHandler(onBack = leave)
    BackToBanks(leave)
    PageTitle("导入词表")
    ModeHint("粘贴或选择词表文件", "支持粘贴、TXT、CSV/TSV、Excel(.xlsx)、PDF/Word。规则可解析的内容在本机处理，不发送 AI。")
    OutlinedTextField(text, { text = it; onDraft(it); preview = null }, enabled = !saving, label = { Text("粘贴词表（每行一词）") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 140.dp), shape = RoundedCornerShape(Radii.control), colors = bankFieldColors())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        QuietButton("解析粘贴内容", enabled = text.isNotBlank() && !saving) { val (rows, d) = WordListParser.rowsFromText(text); preview = WordListParser.preview(rows, d, state.banks.banks["mine"]?.entries.orEmpty()) }
        QuietButton("选择文件", enabled = !saving) { picker.launch(arrayOf("*/*")) }
    }
    msg?.let { Warn(it) }
    preview?.let { p ->
        SectionTitle("预览：" + p.summary)
        Caption("分隔符 ${p.delimiter} · 表头 ${if (p.hasHeader) "有" else "无"} · 列 " + p.columns.joinToString("/") { it.name } + if (p.encoding.isNotEmpty()) " · 编码 ${p.encoding}" else "")
        if (p.suggestAi) Warn("格式混排较多，可“让 AI 识别”（将发送所选行到已配置的通用 AI 服务；阶段 2 尚未接入真实服务）")
        YCard(padding = 16.dp) {
            p.rows.take(60).forEach { r -> Caption("第 ${r.line} 行 · ${r.outcome.name} · ${r.entry?.headword ?: r.raw}" + if (r.reason.isNotEmpty()) "（${r.reason}）" else "", Modifier.padding(vertical = 2.dp)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            PrimaryButton("确认入库（我的词库）", enabled = !saving) { state.saveImport(p) }
            QuietButton("取消") { preview = null }
        }
    }
    batch?.let { b ->
        Spacer(Modifier.height(12.dp))
        YCard(padding = 16.dp) {
            Caption("已入库：新增 ${fmtCount(b.added.size)} · 合并 ${fmtCount(b.merged.size)} · 失败 ${fmtCount(b.failedLines.size)}")
            if (b.failedLines.isNotEmpty()) { Caption("失败清单（可复制后修正再导入，仅重试这些行）："); Text(state.bankImporter.errorReport(b), style = MaterialTheme.typography.bodyMedium, color = c.text) }
            TextButton({ state.saveImport(null) }, Modifier.heightIn(min = 48.dp)) { Text("撤销本批导入", color = c.hero, fontWeight = FontWeight.SemiBold) }
        }
    }
    Spacer(Modifier.height(32.dp))
}

/** 设置 → 数据与备份。 */
@Composable
fun BackupSection(state: AppState) {
    val c = LocalYejian.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val articles by state.articles.collectAsState()
    val v by state.cardsVersion.collectAsState()
    val last by state.lastExport.collectAsState()
    var pw by remember { mutableStateOf("") }; var pw2 by remember { mutableStateOf("") }
    val attachments = false
    var mode by remember { mutableStateOf<String?>(null) } // export / restore
    var msg by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<RestorePreview?>(null) }
    var manager by remember { mutableStateOf<RestoreManager?>(null) }
    var validating by remember { mutableStateOf(false) }
    var confirmUndo by remember { mutableStateOf(false) }
    val canUndo by state.canUndoRestore.collectAsState()
    val result by state.restoreMessage.collectAsState()
    result?.let { Caption(it) }
    SettingsGroup("本机数据") {
        SettingsRow("文章", fmtCount(articles.count { !it.isDemo }) + " 篇", Icons.Default.List, trailing = {}); GroupDivider()
        SettingsRow("卡片", fmtCount(state.book.cards.size) + " 张 · 复习 " + fmtCount(state.events.formalReviewCount()) + " 次" + if (v < 0) "" else "", Icons.Default.Star, trailing = {}); GroupDivider()
        SettingsRow("词库 / 词汇标记", fmtCount(state.banks.banks.size) + " 个词库 · " + fmtCount(state.wordBook.size) + " 个标记", Icons.Default.Search, trailing = {}); GroupDivider()
        SettingsRow("上次导出并校验", last ?: "从未", Icons.Default.CheckCircle, trailing = {})
    }
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Warn("请定期导出加密备份")
        HelpTooltipIcon("数据只保存在本机：卸载应用可能删除数据，单机保存也无法防止设备丢失。备份不包含 API Key、令牌、服务连接配置、调试日志与缓存；口令遗忘将无法解密。", "为什么要备份")
    }
    val creator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        if (uri == null) { msg = "已取消，旧备份未改动"; return@rememberLauncherForActivityResult }
        scope.launch {
            try { state.game.flushNow() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { msg = "游戏进度未保存，已停止导出，请检查存储空间。"; return@launch }
            val rep = withContext(Dispatchers.IO) {
            val target = object : BackupTarget {
                override val freeBytes = Long.MAX_VALUE
                override fun write(bytes: ByteArray) { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) } }
                override fun readBack() = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            }
            BackupExporter(state.backupCodec).export({ state.localStore.snapshot() }, pw.toCharArray(), pw2.toCharArray(), target, System.currentTimeMillis(), attachments)
        }
            msg = if (rep.ok) "导出成功并已回读校验（${rep.bytes} 字节，SHA-256 ${rep.sha256!!.take(12)}…）" else "导出失败：${rep.error}"
            if (rep.ok) state.markExported(java.time.LocalDateTime.now().toString().take(16).replace('T', ' ') + " · 已校验")
            pw = ""; pw2 = ""; mode = null }
    }
    var restoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            preview = null; restoreBytes = null; mode = null; pw = ""; pw2 = ""
            try {
                restoreBytes = withContext(Dispatchers.IO) { state.docReader.readBytes(uri) }
                mode = "restore"
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { msg = "无法读取备份，请检查文件和读取权限后重试。" }
        } }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PrimaryButton("导出加密备份", enabled = !validating) { mode = "export"; msg = null; state.restoreMessage.value = null }
        QuietButton("从备份恢复", enabled = !validating) { opener.launch(arrayOf("*/*")); msg = null; state.restoreMessage.value = null }
    }
    msg?.let { Spacer(Modifier.height(10.dp)); YCard(padding = 16.dp) { Caption(it) } }
    if (mode == "export") {
        Caption("备份保存文章正文和学习数据，不包含原始文件、OCR 对照页或配图。请另行保存原文件。")
        OutlinedTextField(pw, { pw = it }, label = { Text("备份口令（至少 8 位）") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(Radii.control), colors = bankFieldColors())
        OutlinedTextField(pw2, { pw2 = it }, label = { Text("再次输入口令") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(Radii.control), colors = bankFieldColors())
        Warn("口令遗忘将无法找回，备份也无法解密。")
        PrimaryButton("选择保存位置并导出", enabled = pw.length >= 8 && pw == pw2) { creator.launch("yejian-backup.yjbk") }
    }
    if (mode == "restore" && restoreBytes != null) {
        OutlinedTextField(pw, { pw = it }, label = { Text("备份口令") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(Radii.control), colors = bankFieldColors())
        PrimaryButton(if (validating) "正在校验…" else "校验备份", enabled = !validating) {
            val bytes = restoreBytes ?: return@PrimaryButton
            val candidate = RestoreManager(state.backupCodec,state.localStore)
            val password = pw.toCharArray()
            validating = true
            msg = null
            scope.launch {
                try {
                    preview = withContext(Dispatchers.IO) { candidate.stage(bytes,password) }
                    manager = candidate
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { msg = "校验失败，请检查口令、文件和剩余空间。" }
                finally { password.fill(' '); validating = false }
            }
        }
    }
    preview?.let { p ->
        AlertDialog({ preview = null }, containerColor = c.surface, shape = RoundedCornerShape(Radii.card), title = { Text("整库恢复（不合并）", fontWeight = FontWeight.SemiBold) }, text = { Column {
            Text("本机：文章 ${p.local.articles} · 卡片 ${p.local.cards} · 事件 ${p.local.events}")
            Text("备份：文章 ${p.backup.articles} · 卡片 ${p.backup.cards} · 事件 ${p.backup.events}")
            p.warnings.forEach { Caption(it) }
            Warn("将先为本机生成可回退快照，再用备份整体替换本机数据。") } },
            confirmButton = { TextButton({
                manager?.let { state.applyRestore(it) }
                preview = null; manager = null; restoreBytes = null; mode = null; pw = "" }) { Text("确认恢复", color = c.hero, fontWeight = FontWeight.SemiBold) } },
            dismissButton = { TextButton({ preview = null }) { Text("取消", color = c.text2) } })
    }
    if (canUndo) {
        Caption("本次运行期间可回退，退出应用或进程结束后快照会失效。")
        TextButton({ confirmUndo = true }) { Text("回退上一次恢复", color = c.text2) }
    }
    if (confirmUndo) AlertDialog(onDismissRequest = { confirmUndo=false },
        title = { Text("回退到恢复前？") },
        text = { Text("回退将覆盖恢复后新增的学习记录。") },
        confirmButton = { TextButton({ confirmUndo=false; state.applyRestore() }) { Text("确认回退") } },
        dismissButton = { TextButton({ confirmUndo=false }) { Text("取消") } })
}
