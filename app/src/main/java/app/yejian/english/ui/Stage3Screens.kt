package app.yejian.english.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import app.yejian.english.AppState
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ai.config.*
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.practice.*
import app.yejian.english.domain.prompts.*
import app.yejian.english.domain.stats.*
import kotlinx.coroutines.launch
import java.time.LocalDate

// ———————————— A16–A18 练习 ————————————
@Composable
fun PracticeHub(state: AppState, article: Article) {
    var kind by remember { mutableStateOf(PracticeKind.READING) }
    var count by remember { mutableIntStateOf(3) }
    var diff by remember { mutableStateOf(Difficulty.MEDIUM) }
    var fullText by remember { mutableStateOf(true) }
    var session by remember(article.id) { mutableStateOf<PracticeSession<Any>?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PracticeKind.entries.forEach { k -> FilterChip(kind == k, { kind = k; session = null }, { Text(k.zh) }, Modifier.heightIn(min = 48.dp)) } }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(1, 3, 5).forEach { n -> FilterChip(count == n, { count = n }, { Text("$n 题") }, Modifier.heightIn(min = 48.dp)) }
        Difficulty.entries.forEach { d -> FilterChip(diff == d, { diff = d }, { Text(mapOf(Difficulty.EASY to "易", Difficulty.MEDIUM to "中", Difficulty.HARD to "难")[d]!!) }, Modifier.heightIn(min = 48.dp)) } }
    if (kind == PracticeKind.READING) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(fullText, { fullText = true }, { Text("全文") }, Modifier.heightIn(min = 48.dp))
        FilterChip(!fullText, { fullText = false }, { Text("仅第 1 段") }, Modifier.heightIn(min = 48.dp)) }
    val articleCards = state.book.cards.values.filter { card -> card.occurrences.any { it.articleId == article.id } }
    PrimaryButton("练一下", Modifier.fillMaxWidth().padding(top = 8.dp)) {
        val covered = if (fullText) article.current.paragraphs.map { it.id }.toSet() else setOf(article.current.paragraphs.first().id)
        val s = PracticeSession<Any>(PracticeRequest(kind, covered.toList(), count, diff, startedByUser = true), state.suggestions) { q ->
            when (q) { is ReadingQuestion -> q.id; is ParaphraseQuestion -> q.id; is ErrorRetryQuestion -> q.id; else -> q.toString() } }
        when (kind) {
            PracticeKind.READING -> state.practiceAi.reading(article, covered).filter { PracticeValidator.reading(it, article, covered) is Validation.Ok }.take(count).forEach(s::add)
            PracticeKind.PARAPHRASE -> articleCards.mapNotNull { state.practiceAi.paraphrase(it) }.take(count).forEach(s::add)
            PracticeKind.ERROR_RETRY -> state.retryIssues.value.take(count).map { (i, src, d) -> state.practiceAi.errorRetry(i, src, d) }.forEach(s::add)
        }
        session = s; tick++ }
    val s = session ?: return
    key(tick) {
        if (s.questions.isEmpty()) Caption(when (kind) { PracticeKind.PARAPHRASE -> "本文还没有已加入的卡片，先在「闪卡」加入。"; PracticeKind.ERROR_RETRY -> "还没有需要再练的错因：在「翻译」批改结果里点「按错因再练」。"; else -> "暂无可出的题目。" })
        if (kind == PracticeKind.READING) Caption(PracticeValidator.coverageLabel(article, s.request.scopeIds.toSet()) + " · 主旨题仅在全文练习中出现")
        Caption("出题：测试替身（非真实 AI）", Modifier.padding(bottom = 4.dp))
        s.questions.toList().forEach { q -> QuestionCard(state, article, s, q, kind) { tick++ } }
    }
}

@Composable
private fun QuestionCard(state: AppState, article: Article, s: PracticeSession<Any>, q: Any, kind: PracticeKind, onChange: () -> Unit) {
    val c = LocalYejian.current
    var input by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<Int?>(null) }
    var result by remember { mutableStateOf<Boolean?>(null) }
    val qid = when (q) { is ReadingQuestion -> q.id; is ParaphraseQuestion -> q.id; is ErrorRetryQuestion -> q.id; else -> "" }
    fun submit(ok: Boolean, rt: ReadingType? = null) { result = ok
        val a = s.answer(qid, when (kind) { PracticeKind.READING -> AttemptKind.READING; PracticeKind.PARAPHRASE -> AttemptKind.NEW_SENTENCE; else -> AttemptKind.ERROR_RETEST }, ok,
            readingType = rt, full = if (rt != null) s.request.scopeIds.size == article.current.paragraphs.size else null, now = System.currentTimeMillis())
        state.addAttempt(a) }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        when (q) {
            is ReadingQuestion -> {
                Caption(q.type.zh + "题"); Text(q.stem, style = MaterialTheme.typography.titleMedium)
                q.options.forEachIndexed { i, o -> Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = result == null) { picked = i; submit(i == q.answer, q.type) }.padding(vertical = 8.dp)) {
                    Text("ABC"[i] + ". " + o + when { result == null -> ""; i == q.answer -> "  ✓"; i == picked -> "  ✗"; else -> "" }, style = MaterialTheme.typography.bodyLarge) } }
                if (s.explanationVisible(q.id)) {
                    picked?.let { p -> q.distractorReasons[p]?.let { Caption("你选的选项错在：$it") } }
                    Caption(q.explanation)
                    q.evidenceSegmentIds.forEach { id -> article.current.segments.firstOrNull { it.id == id }?.let { Text("原文依据：" + it.text, style = MaterialTheme.typography.bodyMedium, color = c.text2) } }
                }
            }
            is ParaphraseQuestion -> {
                Caption("AI 例句（非原文出处）· 考查：" + q.point.headword)
                Text(q.sentence, style = MaterialTheme.typography.bodyLarge)
                OutlinedTextField(input, { input = it }, label = { Text("用中文说出这句里 " + q.point.headword + " 的意思") }, modifier = Modifier.fillMaxWidth(), enabled = result == null)
                if (result == null) QuietButton("提交") { submit(MeaningJudge.judge(input, q.acceptableMeanings)) }
                else Caption((if (result == true) "意思对了" else "意思不对") + " · 参考：" + q.acceptableMeanings.first().replace("|", " / "))
            }
            is ErrorRetryQuestion -> {
                Caption("错因：" + q.errorType.name + " · 原句：" + q.originalSource.take(60))
                Text(q.sentence, style = MaterialTheme.typography.bodyLarge)
                OutlinedTextField(input, { input = it }, label = { Text("翻译这句") }, modifier = Modifier.fillMaxWidth(), enabled = result == null)
                if (result == null) QuietButton("提交") { submit(MeaningJudge.judge(input, q.keyChecks)) }
                else Caption((if (result == true) "这次避开了同类错误" else "还是同类问题：" + q.hintCode) + " · 你原来的译文：" + q.oldDraft.take(40))
            }
        }
        if (result == false) Caption("答错只生成加练建议，需在下方确认后才执行。")
        TextButton({ s.reportProblem(qid, "用户报错")?.let { v -> state.addAttempt(v) }; onChange() }) { Text("题目有问题，换一题（不计错）", color = c.text2) }
    }
    Hairline()
}

// ———————————— A41–A43 学习小结 ————————————
@Composable
fun StatsScreen(state: AppState, onBack: () -> Unit) {
    var range by remember { mutableStateOf(StatRange.WEEK) }
    var drill by remember { mutableStateOf<Metric?>(null) }
    val today = LocalDate.now()
    val (from, to) = Ranges.of(range, today, today.minusDays(13) to today)
    val eng = remember(range) { StatsEngine(state.statEvents()) }   // 只读：不建卡、不发起付费任务
    Column(Modifier.verticalScroll(rememberScrollState())) {
        TextButton(onBack) { Text("← 返回", color = LocalYejian.current.text) }
        PageTitle("学习小结")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatRange.entries.forEach { r -> FilterChip(range == r, { range = r; drill = null }, { Text(r.zh + if (r == StatRange.CUSTOM) "(近14天)" else "") }, Modifier.heightIn(min = 48.dp)) } }
        Caption("$from 至 $to · 示例、已撤销与报错作废记录不计入")
        val due = eng.due(from, to)
        SectionTitle("复习"); Text("到期 " + due.dueCards + " · 完成 " + due.completedCards + " · 重学 " + due.relearnCount, style = MaterialTheme.typography.bodyLarge)
        val metrics = listOf(eng.firstRecall(from, to), eng.newSentence(from, to), eng.errorRetest(from, to), eng.firstDraft(from, to, "SENTENCE"), eng.revisionFix(from, to, "SENTENCE"),
            eng.reading(from, to, "DETAIL", true), eng.reading(from, to, "INFERENCE", true), eng.reading(from, to, "MAIN", true), eng.reading(from, to, "DETAIL", false))
        SectionTitle("正确率")
        metrics.forEach { m -> Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = m.denominator > 0) { drill = m }.padding(vertical = 8.dp).semantics { contentDescription = m.accessibleText }) {
            Text(m.name, style = MaterialTheme.typography.bodyLarge); Caption(m.display) }; Hairline() }
        drill?.let { m -> SectionTitle("依据：" + m.name); m.evidence.take(30).forEach { Caption(it) } }
        Spacer(Modifier.height(32.dp))
    }
}

// ———————————— A21–A26 AI 服务 ————————————
@Composable
fun AiServicesScreen(state: AppState, onBack: () -> Unit) {
    val c = LocalYejian.current
    val v by state.aiVersion.collectAsState()
    var editing by remember { mutableStateOf<ServiceConfig?>(null) }
    var keyInput by remember { mutableStateOf("") }
    var confirmTest by remember { mutableStateOf<TestPlan?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    val clip = LocalClipboardManager.current
    val tester = remember { CapabilityTester(state.vault) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        TextButton(onBack) { Text("← 返回", color = c.text) }
        PageTitle("AI 服务")
        Caption("密钥仅保存在本机 Android Keystore，界面只显示掩码，不进入备份、日志或诊断。默认要求 HTTPS。")
        Capability.entries.forEach { cap ->
            SectionTitle(cap.zh)
            val list = remember(v) { state.aiCenter.all().filter { it.capability == cap } }
            if (list.isEmpty()) Caption("未配置")
            list.forEach { cfg ->
                val st = state.aiCenter.status(cfg.id)
                Column(Modifier.fillMaxWidth().clickable { editing = cfg; keyInput = "" }.padding(vertical = 8.dp)) {
                    Text(cfg.name + (if (!cfg.enabled) "（已停用）" else ""), style = MaterialTheme.typography.bodyLarge)
                    Caption(runCatching { UrlResolver.resolve(cfg).toString() }.getOrElse { "地址无效：" + it.message } + " · " + cfg.model + " · 密钥 " + Masking.mask(cfg.credentialRef?.let { state.vault.get(it) }) + " · " + st.status.zh)
                }
                Hairline()
            }
            QuietButton("添加" + cap.zh + "配置") { editing = ServiceConfig("cfg-" + cap.name.lowercase() + "-" + System.currentTimeMillis(), cap, cap.zh + "服务", "https://"); keyInput = "" }
        }
        msg?.let { Caption(it, Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(32.dp))
    }
    editing?.let { e0 ->
        var e by remember(e0.id) { mutableStateOf(e0) }
        val affected = state.aiCenter.affectedTasks(e.id)
        AlertDialog({ editing = null }, containerColor = c.surface, title = { Text(e.capability.zh + "配置") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            if (affected.size > 1) Warn("这条配置被共用：" + affected.joinToString("、") + "。修改会影响它们，可先「复制为新配置」。")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(!e.advanced, { e = e.copy(advanced = false) }, { Text("基础") }); FilterChip(e.advanced, { e = e.copy(advanced = true) }, { Text("高级") }) }
            OutlinedTextField(e.name, { e = e.copy(name = it) }, label = { Text("名称") }, singleLine = true)
            OutlinedTextField(e.baseUrl, { e = e.copy(baseUrl = it) }, label = { Text("服务地址（含端口与路径前缀）") }, singleLine = true)
            OutlinedTextField(e.model, { e = e.copy(model = it) }, label = { Text("模型") }, singleLine = true)
            OutlinedTextField(keyInput, { keyInput = it }, label = { Text("密钥（" + Masking.mask(e.credentialRef?.let { state.vault.get(it) }) + "）") }, singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
            if (e.advanced) {
                OutlinedTextField(e.path, { e = e.copy(path = it) }, label = { Text("接口路径") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { EndpointMode.entries.forEach { m -> FilterChip(e.mode == m, { e = e.copy(mode = m) }, { Text(if (m == EndpointMode.FULL_ENDPOINT) "完整端点" else "地址+路径") }) } }
                if (e.capability == Capability.TEXT) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { ThinkingMode.entries.forEach { m -> FilterChip(e.thinking == m, { e = e.copy(thinking = m) }, { Text(mapOf(ThinkingMode.FOLLOW to "思考:跟随", ThinkingMode.OFF to "关", ThinkingMode.ON to "开")[m]!!) }) } }
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Switch(e.enabled, { e = e.copy(enabled = it) }); Text(" 启用") }
            val chk = runCatching { state.vault.checkFor(e) }.getOrNull()
            if (chk is CredentialCheck.NeedsRebind) Warn("主机或端口已从 " + chk.from + " 改为 " + chk.to + "：请重新输入密钥绑定。")
        } }, confirmButton = { Column {
            TextButton({
                val bad = runCatching { UrlResolver.resolve(e) }.exceptionOrNull()
                if (bad != null) msg = "未保存：" + bad.message else {
                    var cfg = e
                    if (keyInput.isNotBlank()) { val ref = cfg.credentialRef ?: ("cred:" + cfg.id); state.vault.put(ref, keyInput, UrlResolver.hostKey(cfg)); cfg = cfg.copy(credentialRef = ref) }
                    state.saveAiConfig(cfg); editing = null; msg = "已保存。关键字段变化会把旧测试结果标为「需重测」。" } }) { Text("保存", color = c.text) }
            TextButton({ confirmTest = runCatching { tester.plan(e) }.getOrNull(); if (confirmTest == null) msg = "地址无效，无法测试" }) { Text("测试…", color = c.text) }
            TextButton({ state.saveAiConfig(e); val n = state.aiCenter.copyAddress(e.id, e.id + "-copy", e.capability); state.saveAiConfig(n); editing = null }) { Text("复制为新配置", color = c.text) }
            TextButton({ clip.setText(AnnotatedString(Diagnostics.report(e, null, null, e.credentialRef?.let { state.vault.get(it) }))); msg = "已复制脱敏诊断" }) { Text("复制诊断（已脱敏）", color = c.text2) }
        } }, dismissButton = { TextButton({ editing = null }) { Text("取消", color = c.text2) } })
    }
    confirmTest?.let { p ->
        AlertDialog({ confirmTest = null }, containerColor = c.surface, title = { Text("确认发起测试？") },
            text = { Text("目标：" + p.target + "\n样例：" + p.sample + "\n费用：" + p.cost) },
            confirmButton = { TextButton({ confirmTest = null; val cfg = p.config
                state.viewModelScope.launch {
                    val out = when (cfg.capability) {
                        Capability.TEXT -> tester.testText(cfg); Capability.VISION -> tester.testVision(cfg, TestAssets.redTrianglePngBase64)
                        Capability.OCR -> tester.testOcr(cfg, TestAssets.ocrPdf()); Capability.IMAGE -> tester.testImage(cfg, pollDelayMs = 2000, maxPolls = 60); Capability.WEB -> tester.testWeb(cfg) }
                    state.aiCenter.recordTest(cfg.id, TestRecord(out.status, cfg.fingerprint, out.detail, out.subItems)); state.aiVersion.value++
                    msg = cfg.name + "：" + out.status.zh + " · " + out.detail + (out.failure?.let { " · 建议：" + it.advice } ?: "") } }) { Text("开始测试", color = c.text) } },
            dismissButton = { TextButton({ confirmTest = null }) { Text("取消", color = c.text2) } })
    }
}

// ———————————— A38–A40 提示词 ————————————
@Composable
fun PromptsScreen(state: AppState, onBack: () -> Unit) {
    val c = LocalYejian.current
    var task by remember { mutableStateOf<PromptTask?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        TextButton({ if (task != null) task = null else onBack() }) { Text("← 返回", color = c.text) }
        val t = task
        if (t == null) {
            PageTitle("提示词")
            Caption("内置模板始终可恢复；自定义模板只允许白名单变量，按纯文本替换，并保留防泄题约束。")
            PromptTask.entries.groupBy { it.group }.forEach { (g, ts) -> SectionTitle(g)
                ts.forEach { x -> Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { task = x }.padding(vertical = 8.dp)) {
                    Text(x.zh, style = MaterialTheme.typography.bodyLarge); Caption("当前 v" + state.prompts.active(x).version + if (state.prompts.active(x).builtin) "（内置）" else "（自定义）") }; Hairline() } }
        } else key(tick) {
            PageTitle(t.zh)
            var text by remember(t) { mutableStateOf(state.prompts.active(t).text) }
            var note by remember { mutableStateOf<String?>(null) }
            var style by remember { mutableStateOf(state.prompts.active(t).basic.style) }
            SectionTitle("基础")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Style.entries.forEach { s -> FilterChip(style == s, { style = s }, { Text(s.zh) }, Modifier.heightIn(min = 48.dp)) } }
            SectionTitle("高级")
            Caption("可用变量：" + t.vars.joinToString(" ") { "{{" + it + "}}" })
            OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp), textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
            when (val chk = TemplateEngine.check(t, text)) { TemplateCheck.Ok -> Caption("校验通过"); is TemplateCheck.UnknownVars -> Warn("未知变量：" + chk.vars.joinToString()); is TemplateCheck.Invalid -> Warn(chk.reason) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton("保存为新版本") { val (nv, chk) = state.prompts.saveDraft(t, text, BasicOptions(style = style)); note = if (nv != null) "已保存 v" + nv.version + "（待试运行）" else "未保存：" + chk; state.savePrompts(); }
                QuietButton("恢复内置") { state.prompts.restoreBuiltin(t); state.savePrompts(); tick++ } }
            val latest = state.prompts.versions(t).maxBy { it.version }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton("预览 v" + latest.version) { note = runCatching { state.prompts.preview(t, latest.version, t.vars.associateWith { "‹" + it + " 示例›" }) }.getOrElse { "预览失败：" + it.message } }
                QuietButton("试运行（替身）") { state.prompts.markTrialResult(t, latest.version, structureOk = true); note = "v" + latest.version + " 试运行结构合格，可启用"; state.savePrompts() }
                QuietButton("启用") { note = if (state.prompts.activate(t, latest.version)) "已启用 v" + latest.version + "（缓存按版本隔离）" else "需先试运行通过"; state.savePrompts() } }
            note?.let { Caption(it) }
            SectionTitle("版本历史（只追加，不改写）")
            state.prompts.versions(t).sortedByDescending { it.version }.forEach { pv -> Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Caption("v" + pv.version + (if (pv.builtin) " 内置" else "") + (if (pv.validated) " · 已验证" else " · 未试运行") + (if (state.prompts.active(t).version == pv.version) " · 当前" else ""), Modifier.weight(1f))
                TextButton({ if (state.prompts.activate(t, pv.version)) { state.savePrompts(); tick++ } }) { Text("回滚到此", color = c.text2) } }; Hairline() }
            Spacer(Modifier.height(32.dp))
        }
    }
}
