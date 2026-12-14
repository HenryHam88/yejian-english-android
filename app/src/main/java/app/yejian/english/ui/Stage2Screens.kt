package app.yejian.english.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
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
    // 导入结束/离页清理 OCR 渲染临时文件（中22/轻微）
    DisposableEffect(Unit) { onDispose { state.docReader.clearTempCache() } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true; msg = null; pages = emptyList(); proof = null
            runCatching { withContext(Dispatchers.IO) {
                val b = state.docReader.readBytes(uri); val n = state.docReader.displayName(uri); bytes = b; name = n
                state.stageAttachment(n, b) // 原件留存（中16）：入库时落 attachments 目录，备份打包
                if (n.lowercase().endsWith(".pdf")) { pages = state.docReader.pdfPages(b); selected = pages.filter { it.kind == PageKind.SCANNED || it.kind == PageKind.MIXED }.map { it.userPage }.toSet(); null }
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
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp), color = c.text2)
    msg?.let { Warn(it) }
    if (pages.isNotEmpty()) {
        SectionTitle("$name · ${pages.size} 页")
        ModeHint("勾选需要识别的页面", "文字层页在本机提取；扫描/混合页只有勾选并确认后才会单独发送识别。")
        pages.forEach { p ->
            val kind = when (p.kind) { PageKind.TEXT -> "文字层"; PageKind.SCANNED -> "扫描页"; PageKind.MIXED -> "混合页"; PageKind.EMPTY -> "空白" }
            Row(Modifier.fillMaxWidth().clickable(enabled = p.kind != PageKind.EMPTY) { selected = if (p.userPage in selected) selected - p.userPage else selected + p.userPage }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(p.userPage in selected, { selected = if (p.userPage in selected) selected - p.userPage else selected + p.userPage }, enabled = p.kind != PageKind.EMPTY)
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
        if (isFakeBackend(state.ocr)) Warn("当前为模拟 OCR（未配置密钥）：下面是模拟文本，不是真实识别结果；填入正文后请勿当作正式文章，或先去配置 OCR 密钥再识别。")
        var proofTick by remember(s) { mutableIntStateOf(0) }
        var proofMsg by remember(s) { mutableStateOf<String?>(null) }
        proofTick.let { }
        s.pages.values.forEach { p ->
            Caption("第 ${p.userPage} 页 · " + when (p.status) { PageStatus.OK -> "已识别"; PageStatus.FAILED -> "失败"; PageStatus.EDITED -> "已人工修改"; PageStatus.PENDING -> "未处理" })
            var editText by remember(p.userPage, p.effective) { mutableStateOf(p.effective) }
            OutlinedTextField(editText, { editText = it }, label = { Text("第 ${p.userPage} 页识别文本（可编辑）") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton("保存本页修改", enabled = editText != p.effective) { s.edit(p.userPage, editText); proofMsg = "第 ${p.userPage} 页已保存人工修改"; proofTick++ }
                if (p.original.isNotBlank()) Caption("原文文字层：" + p.original.take(80))
            }
        }
        proofMsg?.let { Caption(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton("去页眉页脚") { val before = s.pages.values.sumOf { it.effective.lines().size }
                s.removeHeadersFooters(); val after = s.pages.values.sumOf { it.effective.lines().size }
                proofMsg = if (after < before) "已去除页眉页脚共 ${before - after} 行" else "未发现重复的页眉页脚（需至少 2 页有相同首/末行）"; proofTick++ }
            if (s.failedPages().isNotEmpty()) QuietButton("只重试失败页") { plan = OcrPlanner.plan(pages, s.failedPages().toSet(), state.ocr.serviceName, state.ocr.endpoint, true) }
            PrimaryButton("填入正文") { val text = OcrPlanner.merge(pages, s.pages.mapValues { it.value.effective }).map { it.second }
                val t = name.substringBeforeLast('.')
                onText(if (isFakeBackend(state.ocr)) "【模拟OCR】$t" else t, text.flatMap { it.split(Regex("\\n\\s*\\n")) }.filter { it.isNotBlank() }) }
        }
    }
    plan?.let { pl ->
        val fakeOcr = isFakeBackend(state.ocr)
        AlertDialog({ plan = null }, containerColor = c.surface, title = { Text(if (fakeOcr) "模拟识别确认" else "发送前确认") },
            text = { Text(if (fakeOcr) "尚未配置 OCR 密钥：不会发送任何页面、不会收费，只在本机生成模拟文本供你预览流程。模拟文本填入正文时会标注【模拟OCR】，请勿当作正式文章入库。去「设置 → 文档解析 / OCR」填密钥后可真实识别。"
                           else pl.disclosure.message + "（按每批 ${state.aiBook.data.ocrBatchPages} 页分批发送）") },
            confirmButton = { TextButton({ plan = null; scope.launch {
                busy = true
                val b = bytes ?: return@launch
                val imgs = withContext(Dispatchers.IO) { pl.pages.map { p -> runCatching { state.docReader.renderPage(b, p) }.getOrDefault(ByteArray(0)) } }
                // 每批页数真生效：按 ocrBatchPages 分批识别
                val pairs = pl.pages.zip(imgs).filter { it.second.isNotEmpty() }
                val batchSize = state.aiBook.data.ocrBatchPages.coerceAtLeast(1)
                var r: app.yejian.english.ai.ocr.OcrResult? = null
                for (chunk in pairs.chunked(batchSize)) {
                    val part = runCatching { app.yejian.english.ai.ocr.OcrBatch.recognizePages(state.ocr, chunk, "image/png", OcrPurpose.TEXT, state.aiBook.ocrConcurrency) }.getOrNull()
                    if (part != null) r = if (r == null) part else r.copy(pages = r.pages + part.pages)
                }
                val s = proof ?: ProofreadSession(pl.pages.map { ProofPage(it, pages.first { p -> p.userPage == it }.text, "", PageStatus.PENDING) })
                s.applyRetry(pl.pages.associateWith { p -> r?.pages?.firstOrNull { it.userPage == p }?.text })
                proof = s; busy = false; state.docReader.clearTempCache(); if (r == null) msg = "识别失败（未上传成功的页可只重试）"
            } }) { Text("确认发送", color = c.text) } },
            dismissButton = { TextButton({ plan = null }) { Text("取消", color = c.text2) } })
    }
}

/** 词库：内置开源考试词表 + 个人词库；浏览、检索、按状态筛选、勾选制卡；自导词表。 */
@Composable
fun BanksScreen(state: AppState, onGlobalReview: () -> Unit = {}, onWordBook: () -> Unit = {}) {
    val c = LocalYejian.current
    val ver by state.banksVersion.collectAsState()
    val cardsVer by state.cardsVersion.collectAsState()
    var open by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    Column(Modifier.imePadding().verticalScroll(scroll)) {
        if (importing) { WordListImport(state) { importing = false }; return@Column }
        val bank = open?.let { state.banks.banks[it] }
        if (bank != null) { BankDetail(state, bank, cardsVer + ver) { open = null }; return@Column }
        var bq by remember { mutableStateOf("") }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp)) {
            Text("词库", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            SpaceFilterPill(state); Spacer(Modifier.width(8.dp))
            FilledTonalButton({ importing = true }, Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(Radii.control), colors = ButtonDefaults.filledTonalButtonColors(containerColor = c.primary, contentColor = c.onPrimary)) { Text("导入词表") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val selSp by state.selectedSpace.collectAsState(); val arts by state.articles.collectAsState()
            val scoped = remember(selSp, arts, cardsVer) { app.yejian.english.domain.space.SpaceScope.cardsIn(state.book.cards.values.filter { !it.isDemo }, app.yejian.english.domain.space.SpaceScope.articleIds(arts, selSp)) }
            StatTile(scoped.size.toString(), if (selSp == app.yejian.english.domain.space.ALL_SPACES) "我的卡片" else "本空间卡片", Modifier.weight(1f), sub = "张已制卡")
            StatTile(state.banks.banks.values.sumOf { it.entries.size }.toString(), "词库词条", Modifier.weight(1f), sub = "内置 + 自建词条")
            StatTile(state.banks.banks.size.toString(), "词库", Modifier.weight(1f), sub = "套考试/自建词表")
        }
        Caption("入库 ≠ 制卡 ≠ 掌握。", Modifier.padding(top = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
            PrimaryButton("全局复习", Modifier.weight(1f), onClick = onGlobalReview)
            QuietButton("生词本", Modifier.weight(1f), onClick = onWordBook)
        }
        Caption("全局复习含词库制卡的新卡与到期卡、拼写卡。")
        OutlinedTextField(bq, { bq = it }, Modifier.fillMaxWidth().padding(top = 8.dp), placeholder = { Text("检索词库名称") }, singleLine = true, shape = RoundedCornerShape(Radii.card))
        val match = { b: WordBank -> bq.isBlank() || b.name.contains(bq, true) }
        SettingsGroup("考试词库", if (state.dictReady.collectAsState().value) "已内置完整开源词表（CET-4/6、TEM-4/8、考研、雅思、托福、GRE 等），释义来自 ECDICT" else "正在加载内置词表…") {
            state.banks.banks.values.filter { it.status != BankStatus.PERSONAL && match(it) }.forEachIndexed { i, b -> if (i > 0) GroupDivider()
                SettingsRow(b.name, b.entries.size.toString() + " 词 · " + (if (b.status == BankStatus.BUNDLED) "已内置" else b.status.zh) + " · " + b.source, onClick = { open = b.id }) }
        }
        val personal = state.banks.banks.values.filter { it.status == BankStatus.PERSONAL && match(it) }
        SettingsGroup("自建词库") {
            if (personal.isEmpty()) SettingsRow("还没有自建词库", "支持粘贴 / TXT / CSV / TSV / xlsx / PDF / Word，导入前预览列映射与冲突", onClick = { importing = true })
            personal.forEachIndexed { i, b -> if (i > 0) GroupDivider(); SettingsRow(b.name, b.entries.size.toString() + " 词", onClick = { open = b.id }) }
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
    var info by remember { mutableStateOf<String?>(null) }
    val list = remember(q, filter, tick, info) { state.banks.search(bank.id, q, filter) { state.learnState(it) } }
    var shown by remember(q, filter, bank.id) { mutableStateOf(200) }
    val src = app.yejian.english.domain.strategy.LearnSource.BankSrc(bank.id)
    val modes = state.policy.decide(TestPoint("_", "", null), listOf(src), emptySet()).modes
    TextButton(onBack, Modifier.heightIn(min = 48.dp)) { Text("← 返回词库", color = c.text) }
    Text(bank.name, style = MaterialTheme.typography.headlineSmall)
    Caption("${bank.status.zh} · 来源：${bank.source} · 版本 ${bank.version}")
    SectionTitle("本库学习策略")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(modes == setOf(CardMode.RECOGNIZE), { state.setBankModes(bank.id, setOf(CardMode.RECOGNIZE)) }, { Text("仅理解") }, Modifier.heightIn(min = 48.dp))
        FilterChip(CardMode.SPELL in modes, { state.setBankModes(bank.id, setOf(CardMode.RECOGNIZE, CardMode.SPELL)) }, { Text("理解 + 拼写") }, Modifier.heightIn(min = 48.dp))
    }
    OutlinedTextField(q, { q = it }, label = { Text("检索") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(filter == null, { filter = null }, { Text("全部") }, Modifier.heightIn(min = 48.dp))
        listOf(LearnState.NOT_IN_CARDS to "未制卡", LearnState.NEW to "新卡", LearnState.LEARNING to "学习中", LearnState.MASTERED to "已掌握").forEach { (s, l) ->
            FilterChip(filter == s, { filter = s }, { Text(l) }, Modifier.heightIn(min = 48.dp)) }
    }
    Caption("共 " + list.size + " 词" + if (list.size > shown) "，先显示前 " + shown + " 个" else "")
    list.take(shown).forEach { e ->
        val k = e.point.key
        Row(Modifier.fillMaxWidth().clickable { sel = if (k in sel) sel - k else sel + k }.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(k in sel, { sel = if (k in sel) sel - k else sel + k })
            Column(Modifier.weight(1f)) { Text(e.headword + "  " + e.pos, style = MaterialTheme.typography.titleMedium)
                Caption(e.zh + " · " + when (state.learnState(e.point)) { LearnState.NOT_IN_CARDS -> "未制卡"; LearnState.NEW -> "新卡"; LearnState.LEARNING -> "学习中"; LearnState.MASTERED -> "已掌握" } + (if (e.aiFilled.isNotEmpty()) " · AI 补全" else "") + (if (e.needsReview.isNotEmpty()) " · 待核对" else "")) }
        }
        Hairline()
    }
    if (list.size > shown) TextButton({ shown += 300 }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("显示更多（还有 " + (list.size - shown) + " 个）", color = c.text) }
    Spacer(Modifier.height(12.dp))
    PrimaryButton("勾选制卡（${sel.size}）", Modifier.fillMaxWidth(), enabled = sel.isNotEmpty()) {
        val chosen = bank.entries.filter { it.point.key in sel }
        var created = 0; var reused = 0; var pendingN = 0; var failedN = 0; val hints = mutableListOf<String>()
        chosen.forEach { e ->
            val existing = state.book.cards.values.filter { it.point == e.point }.map { it.mode }.toSet()
            val d = state.policy.decide(e.point, listOf(src), existing)
            state.policy.excludeOldPrompt(d)?.takeIf { existing.isNotEmpty() }?.let { hints += e.headword + "：" + it }
            d.modes.forEach { m ->
                val cand = Candidate(e.point, e.zh, listOf(Occurrence("bank:" + bank.id, SpanAnchor("bank", 0, 0, 0), e.headword)), false)
                val r = state.commitCards("bank:${bank.id}:${e.point.key}:$m", state.book.plan(listOf(cand), m), m, false)
                created += r.created.size; reused += r.reusedLinks.size; pendingN += r.pendingCount; failedN += r.failed.size
            }
        }
        info = "新建 $created · 复用 $reused · 待确认 $pendingN · 失败 $failedN" + if (hints.isNotEmpty()) "\n" + hints.joinToString("\n") else ""; sel = emptySet()
    }
    info?.let { Caption(it) }
    Spacer(Modifier.height(32.dp))
}

@Composable
fun WordListImport(state: AppState, onDone: () -> Unit) {
    val c = LocalYejian.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<ParsePreview?>(null) }
    var batch by remember { mutableStateOf<ImportBatch?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch { runCatching { withContext(Dispatchers.IO) {
            val b = state.docReader.readBytes(uri); val n = state.docReader.displayName(uri).lowercase()
            when {
                n.endsWith(".xlsx") -> WordListParser.preview(xlsxAllSheetsRows(b), "xlsx（全部工作表合并）", state.banks.banks["mine"]?.entries.orEmpty())
                n.endsWith(".docx") -> (DocxParser.parse(b, n) as? DocParseResult.Ok)?.let { r -> val (rows, d) = WordListParser.rowsFromText(r.blocks.joinToString("\n") { it.text }); WordListParser.preview(rows, d, state.banks.banks["mine"]?.entries.orEmpty()) }
                n.endsWith(".pdf") -> { val (rows, d) = WordListParser.rowsFromText(state.docReader.pdfPages(b).joinToString("\n") { it.text }); WordListParser.preview(rows, d, state.banks.banks["mine"]?.entries.orEmpty()) }
                else -> { val (t, enc) = TextDecoding.decode(b); val (rows, d) = WordListParser.rowsFromText(t); WordListParser.preview(rows, d, state.banks.banks["mine"]?.entries.orEmpty(), encoding = enc) }
            } } }.onSuccess { preview = it; if (it == null) msg = "无法解析该文件" }.onFailure { msg = "解析失败：${it.message}" } }
    }
    TextButton(onDone, Modifier.heightIn(min = 48.dp)) { Text("← 返回词库", color = c.text) }
    PageTitle("导入词表")
    ModeHint("粘贴或选择词表文件", "支持粘贴、TXT、CSV/TSV、Excel(.xlsx)、PDF/Word。规则可解析的内容在本机处理，不发送 AI。")
    OutlinedTextField(text, { text = it }, label = { Text("粘贴词表（每行一词）") }, modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        QuietButton("解析粘贴内容", enabled = text.isNotBlank()) { val (rows, d) = WordListParser.rowsFromText(text); preview = WordListParser.preview(rows, d, state.banks.banks["mine"]?.entries.orEmpty()) }
        QuietButton("选择文件") { picker.launch(arrayOf("*/*")) }
    }
    msg?.let { Warn(it) }
    preview?.let { p ->
        SectionTitle("预览：" + p.summary)
        Caption("分隔符 ${p.delimiter} · 表头 ${if (p.hasHeader) "有" else "无"} · 列 " + p.columns.joinToString("/") { it.name } + if (p.encoding.isNotEmpty()) " · 编码 ${p.encoding}" else "")
        if (p.suggestAi) Warn("格式混排较多，可“让 AI 识别”（将发送所选行到已配置的通用 AI 服务；阶段 2 尚未接入真实服务）")
        val outcomeZh = mapOf(RowOutcome.NEW to "新增", RowOutcome.MERGE to "合并", RowOutcome.CONFLICT to "冲突", RowOutcome.SKIP to "跳过", RowOutcome.FAIL to "失败")
        p.rows.take(60).forEach { r -> Caption("第 ${r.line} 行 · ${outcomeZh[r.outcome]} · ${r.entry?.headword ?: r.raw}" + if (r.reason.isNotEmpty()) "（${r.reason}）" else "") }
        // 同词不同义去重提示：文件内/与已有同词同词性但释义不同
        val diffSense = p.rows.filter { it.outcome == RowOutcome.CONFLICT }
        if (diffSense.isNotEmpty()) Warn("有 ${diffSense.size} 条同词不同义冲突（${diffSense.take(5).joinToString("、") { it.entry?.headword.orEmpty() }}），请选择保留策略，不会静默丢弃。")
        var conflictChoice by remember(p) { mutableStateOf(ConflictChoice.KEEP_OLD) }
        if (diffSense.isNotEmpty()) {
            Text("冲突保留策略", style = MaterialTheme.typography.labelSmall, color = c.text2)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ConflictChoice.KEEP_OLD to "保留旧义", ConflictChoice.USE_NEW to "用新义覆盖", ConflictChoice.KEEP_BOTH to "两义都留").forEach { (ch, l) ->
                    FilterChip(conflictChoice == ch, { conflictChoice = ch }, { Text(l) }, Modifier.heightIn(min = 48.dp)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            PrimaryButton("确认入库（我的词库）") {
                val conflicts = diffSense.associate { it.line to conflictChoice }
                batch = state.bankImporter.commit("wl:" + System.currentTimeMillis(), "mine", p, conflicts)
                state.savePersonalBank("mine"); preview = null }
            QuietButton("取消") { preview = null }
        }
    }
    batch?.let { b ->
        Caption("已入库：新增 ${b.added.size} · 合并 ${b.merged.size} · 失败 ${b.failedLines.size}")
        if (b.failedLines.isNotEmpty()) { Caption("失败清单（可复制后修正再导入，仅重试这些行）："); Text(state.bankImporter.errorReport(b), style = MaterialTheme.typography.bodyMedium) }
        TextButton({ state.bankImporter.undo(b.id); state.savePersonalBank("mine"); batch = null }, Modifier.heightIn(min = 48.dp)) { Text("撤销本批新增", color = c.text) }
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
    var attachments by remember { mutableStateOf(true) } // 原件已留存（中16）：默认含附件，可改精简备份
    var rollbackTick by remember { mutableIntStateOf(0) }
    var mode by remember { mutableStateOf<String?>(null) } // export / restore
    var msg by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<RestorePreview?>(null) }
    val manager = remember { RestoreManager(state.backupCodec, state.localStore) }
    SettingsGroup("本机数据") {
        SettingsRow("文章", articles.count { !it.isDemo }.toString() + " 篇", trailing = {}); GroupDivider()
        SettingsRow("卡片", state.book.cards.size.toString() + " 张 · 复习 " + state.events.formalReviewCount() + " 次" + if (v < 0) "" else "", trailing = {}); GroupDivider()
        SettingsRow("词库 / 词汇标记", state.banks.banks.size.toString() + " 个词库 · " + state.wordBook.size + " 个标记", trailing = {}); GroupDivider()
        SettingsRow("上次导出并校验", last ?: "从未", trailing = {})
    }
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Warn("请定期导出加密备份")
        HelpTooltipIcon("数据只保存在本机：卸载应用可能删除数据，单机保存也无法防止设备丢失。备份不包含 API Key、令牌、服务连接配置、调试日志与缓存；口令遗忘将无法解密。", "为什么要备份")
    }
    val creator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        if (uri == null) { msg = "已取消，旧备份未改动"; return@rememberLauncherForActivityResult }
        scope.launch { val rep = withContext(Dispatchers.IO) {
            val target = object : BackupTarget {
                // 中20：真实可用空间（本机数据目录），不再 MAX_VALUE 假检查
                override val freeBytes: Long get() = state.localStore.freeBytes
                override fun write(bytes: ByteArray) { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) } }
                override fun readBack() = ctx.contentResolver.openInputStream(uri)!!.use { app.yejian.english.data.ImportLimits.readLimited(it, app.yejian.english.domain.backup.BackupLimits.MAX_BACKUP_BYTES, "备份文件") }
            }
            BackupExporter(state.backupCodec).export({ state.localStore.snapshot() }, pw.toCharArray(), pw2.toCharArray(), target, System.currentTimeMillis(), attachments, wipePasswords = true)
        }
            msg = if (rep.ok) "导出成功并已回读校验（${rep.bytes} 字节，SHA-256 ${rep.sha256!!.take(12)}…）"
                  else "导出失败：${rep.error}" + if (!rep.oldBackupPreserved) "（旧备份可能已被截断，请重新导出）" else ""
            if (rep.ok) state.markExported(java.time.LocalDateTime.now().toString().take(16).replace('T', ' ') + " · 已校验")
            pw = ""; pw2 = ""; mode = null }
    }
    var restoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch { restoreBytes = withContext(Dispatchers.IO) { state.docReader.readBytes(uri) }; mode = "restore" } }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PrimaryButton("导出加密备份") { mode = "export"; msg = null }
        QuietButton("从备份恢复") { opener.launch(arrayOf("*/*")); msg = null }
    }
    msg?.let { Caption(it) }
    if (mode == "export") {
        Caption("备份包含文章、卡片、复习记录与词库；不包含 API Key。导入 PDF/Word 时留存的原始文件可随备份一起打包（旧文章未留存原件的只有正文，预览时会如实说明）。")
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("包含附件原件", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(attachments, { attachments = it }) }
        OutlinedTextField(pw, { pw = it }, label = { Text("备份口令（至少 8 位）") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(pw2, { pw2 = it }, label = { Text("再次输入口令") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        Warn("口令遗忘将无法找回，备份也无法解密。")
        PrimaryButton("选择保存位置并导出", enabled = pw.length >= 8 && pw == pw2) { creator.launch("yejian-backup.yjbk") }
    }
    if (mode == "restore" && restoreBytes != null) {
        OutlinedTextField(pw, { pw = it }, label = { Text("备份口令") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        PrimaryButton("校验备份") { scope.launch { runCatching { withContext(Dispatchers.IO) { manager.stage(restoreBytes!!, pw.toCharArray()) } }
            .onSuccess { preview = it }.onFailure { msg = "校验失败：${it.message}" } } }
    }
    preview?.let { p ->
        AlertDialog({ preview = null }, containerColor = c.surface, title = { Text("整库恢复（不合并）") }, text = { Column {
            Text("本机：文章 ${p.local.articles} · 卡片 ${p.local.cards} · 事件 ${p.local.events}")
            Text("备份：文章 ${p.backup.articles} · 卡片 ${p.backup.cards} · 事件 ${p.backup.events}")
            if (p.attachmentNote.isNotBlank()) Caption(p.attachmentNote)
            if (p.droppedKeys.isNotEmpty()) Caption("备份中 ${p.droppedKeys.size} 项不允许恢复的配置将被丢弃：${p.droppedKeys.take(5).joinToString("、")}")
            p.warnings.forEach { Caption(it) }
            Caption("本机 AI 服务配置与密钥保留，不会被备份改动，也不会被清除。")
            Warn("将先为本机生成可回退快照，再用备份整体替换本机数据（不合并）。") } },
            confirmButton = { TextButton({ preview = null; scope.launch {
                val out = withContext(Dispatchers.IO) { manager.commit(confirmedOverwrite = true) }
                if (out.ok) { state.loadAll(); rollbackTick++
                    msg = "恢复完成：文章 ${out.counts!!.articles} · 卡片 ${out.counts.cards}。本机 AI 配置已保留，无需重新配置。" +
                        if (out.warnings.isNotEmpty()) " " + out.warnings.joinToString("；") else "" }
                else msg = out.error
                mode = null; pw = "" } }) { Text("确认恢复", color = c.text) } },
            dismissButton = { TextButton({ preview = null }) { Text("取消", color = c.text2) } })
    }
    // 中21：回退快照持久化在文件里；只有真有快照时才显示按钮
    if (remember(rollbackTick) { manager.hasRollback() })
        TextButton({ scope.launch { val ok = withContext(Dispatchers.IO) { manager.undoLastRestore() }; if (ok) { state.loadAll(); rollbackTick++ }; msg = if (ok) "已回退上一次恢复（AI 配置保留）" else "没有可回退的恢复" } }, Modifier.heightIn(min = 48.dp)) { Text("回退上一次恢复", color = c.text2) }
}


/** xlsx 多 sheet 合并读（UI 侧）：解析全部 xl/worksheets/sheet*.xml，共享字符串同 domain 规则。 */
fun xlsxAllSheetsRows(bytes: ByteArray): List<List<String>> {
    // 中22：限量解压（条目数/单条/总量上限），防 zip 炸弹
    val files = app.yejian.english.data.ImportLimits.readZipEntriesLimited(bytes,
        wanted = { it == "xl/sharedStrings.xml" || it.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) })
        .mapValues { it.value.toString(Charsets.UTF_8) }
    fun unesc(t: String) = t.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
    val shared = Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(files["xl/sharedStrings.xml"].orEmpty())
        .map { si -> Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).findAll(si.groupValues[1]).joinToString("") { it.groupValues[1] }.let(::unesc) }.toList()
    val sheets = files.keys.filter { it.startsWith("xl/worksheets/") }
        .sortedBy { it.removePrefix("xl/worksheets/sheet").removeSuffix(".xml").toIntOrNull() ?: 0 }
    if (sheets.size <= 1) return XlsxReader.rows(bytes)
    return sheets.flatMap { name ->
        Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(files[name].orEmpty()).map { row ->
            val cells = sortedMapOf<Int, String>()
            Regex("<c r=\"([A-Z]+)\\d+\"([^>]*?)(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL).findAll(row.groupValues[1]).forEach { c ->
                val col = (c.groupValues[1].fold(0) { a, ch -> a * 26 + (ch - 'A' + 1) } - 1).coerceAtMost(64)
                val attrs = c.groupValues[2]; val inner = c.groupValues[3]
                val v = Regex("<v>(.*?)</v>").find(inner)?.groupValues?.get(1)
                cells[col] = when {
                    attrs.contains("t=\"s\"") -> v?.toIntOrNull()?.let { shared.getOrNull(it) }
                    attrs.contains("t=\"inlineStr\"") -> Regex("<t[^>]*>(.*?)</t>").find(inner)?.groupValues?.get(1)?.let(::unesc)
                    else -> v
                }.orEmpty()
            }
            val max = cells.keys.maxOrNull() ?: -1
            (0..max).map { cells[it].orEmpty() }
        }.toList()
    }
}
