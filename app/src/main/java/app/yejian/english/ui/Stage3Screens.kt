package app.yejian.english.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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
    val scope = rememberCoroutineScope()
    var genError by remember { mutableStateOf<String?>(null) }
    var generating by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf(PracticeKind.READING) }
    var count by remember { mutableIntStateOf(3) }
    var diff by remember { mutableStateOf(Difficulty.MEDIUM) }
    var fullText by remember { mutableStateOf(true) }
    var session by remember(article.id) { mutableStateOf<PracticeSession<Any>?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val fake = isFakeBackend(state.practiceAi)
    val canPractice = AiGateBanner(state, "练习出题", fakeBackend = fake)
    if (article.isDemo) Caption("示例文练习不计入正式统计。")
    PracticeKind.entries.forEach { k ->
        Spacer(Modifier.height(8.dp))
        YCard(onClick = { kind = k; session = null; genError = null }, emphasized = kind == k, padding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(k.zh, style = MaterialTheme.typography.titleMedium)
                    Text(when (k) { PracticeKind.PARAPHRASE -> "用 AI 新例句考本文卡片的同一义项"; PracticeKind.ERROR_RETRY -> "针对翻译批改中的错因出新句再练"; PracticeKind.READING -> "主旨 / 细节 / 推断，答后回到原文证据" }, style = MaterialTheme.typography.bodySmall, color = LocalYejian.current.text2) }
                if (kind == k) Pill("已选", Tone.STRONG)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Text("题数", style = MaterialTheme.typography.labelSmall, color = LocalYejian.current.text2)
    // 题数与实际可出题数一致：换句/错因按素材数钳制可选档位
    val avail = when (kind) { PracticeKind.PARAPHRASE -> state.book.cards.values.count { c -> c.occurrences.any { it.articleId == article.id } }
        PracticeKind.ERROR_RETRY -> state.retryIssues.collectAsState().value.size; PracticeKind.READING -> 5 }
    val countOptions = listOf(1, 3, 5).filter { it <= maxOf(1, avail) }.ifEmpty { listOf(1) }
    if (count !in countOptions) count = countOptions.last()
    Segmented(countOptions.map { it to "$it 题" }, count, { count = it })
    if (kind != PracticeKind.READING) Caption("当前素材可出 $avail 题")
    Spacer(Modifier.height(8.dp)); Text("难度", style = MaterialTheme.typography.labelSmall, color = LocalYejian.current.text2)
    Segmented(listOf(Difficulty.EASY to "易", Difficulty.MEDIUM to "中", Difficulty.HARD to "难"), diff, { diff = it })
    // 范围只对阅读题有意义；只有 1 段时全文即选段，不给假选择
    if (kind == PracticeKind.READING && article.current.paragraphs.size > 1) {
        Spacer(Modifier.height(8.dp)); Text("范围", style = MaterialTheme.typography.labelSmall, color = LocalYejian.current.text2)
        Segmented(listOf(true to "全文（主旨+细节+推断）", false to "仅第 1 段（细节+推断）"), fullText, { fullText = it }) }
    else if (kind == PracticeKind.READING) { Spacer(Modifier.height(8.dp)); Caption("范围：全文（本文只有 1 段）") }
    val articleCards = state.book.cards.values.filter { card -> card.occurrences.any { it.articleId == article.id } }
    genError?.let { Warn(it) }
    PrimaryButton(if (generating) "正在出题…" else "练一下", Modifier.fillMaxWidth().padding(top = 8.dp), enabled = canPractice && !generating) {
      generating = true; genError = null
      scope.launch { runCatching {
        val covered = if (fullText || article.current.paragraphs.size <= 1) article.current.paragraphs.map { it.id }.toSet() else setOf(article.current.paragraphs.first().id)
        val s = PracticeSession<Any>(PracticeRequest(kind, covered.toList(), count, diff, startedByUser = true), state.suggestions) { q ->
            when (q) { is ReadingQuestion -> q.id; is ParaphraseQuestion -> q.id; is ErrorRetryQuestion -> q.id; else -> q.toString() } }
        // 难度真参与选题：易=细节/短句优先，难=推断主旨/长句优先（真 AI 接入后同时进出题请求）
        when (kind) {
            PracticeKind.READING -> state.practiceAi.reading(article, covered, count, diff).filter { PracticeValidator.reading(it, article, covered) is Validation.Ok }
                .sortedBy { q -> when (diff) { Difficulty.EASY -> if (q.type == ReadingType.DETAIL) 0 else 1
                    Difficulty.HARD -> if (q.type == ReadingType.DETAIL) 1 else 0; Difficulty.MEDIUM -> 0 } }.take(count).forEach(s::add)
            PracticeKind.PARAPHRASE -> articleCards.take(count).map { state.practiceAi.paraphrase(it) }
                .sortedBy { if (diff == Difficulty.HARD) -it.sentence.length else it.sentence.length }.take(count).forEach(s::add)
            PracticeKind.ERROR_RETRY -> state.retryIssues.value.take(count).map { (i, src, d) -> state.practiceAi.errorRetry(i, src, d) }.forEach(s::add)
        }
        session = s; tick++ }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; genError = "出题失败：" + (it.message ?: "请检查 AI 配置") }
        generating = false } }
    val s = session ?: return
    key(tick) {
        if (s.questions.isEmpty()) Caption(when (kind) { PracticeKind.PARAPHRASE -> "本文还没有已加入的卡片，先在「闪卡」加入。"; PracticeKind.ERROR_RETRY -> "还没有需要再练的错因：在「翻译」批改结果里点「按错因再练」。"; else -> "暂无可出的题目。" })
        if (kind == PracticeKind.READING) Caption(PracticeValidator.coverageLabel(article, s.request.scopeIds.toSet()) + " · 主旨题仅在全文练习中出现")
        if (fake || simulationOn(state)) Caption("出题：测试替身（非真实 AI），不计入正式统计", Modifier.padding(bottom = 4.dp))
        Caption("实际出题 ${s.questions.size} / ${s.request.count} 题" + if (s.questions.size < s.request.count) "（素材不足，已按实际题数）" else "")
        s.questions.toList().forEach { q -> QuestionCard(state, article, s, q, kind) { tick++ } }
    }
}

@Composable
fun QuestionCard(state: AppState, article: Article, s: PracticeSession<Any>, q: Any, kind: PracticeKind, onChange: () -> Unit) {
    val c = LocalYejian.current
    var input by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<Int?>(null) }
    var result by remember { mutableStateOf<Boolean?>(null) }
    val qid = when (q) { is ReadingQuestion -> q.id; is ParaphraseQuestion -> q.id; is ErrorRetryQuestion -> q.id; else -> "" }
    fun submit(ok: Boolean, rt: ReadingType? = null) { result = ok
        val a = s.answer(qid, when (kind) { PracticeKind.READING -> AttemptKind.READING; PracticeKind.PARAPHRASE -> AttemptKind.NEW_SENTENCE; else -> AttemptKind.ERROR_RETEST }, ok,
            readingType = rt, full = if (rt != null) s.request.scopeIds.size == article.current.paragraphs.size else null, now = System.currentTimeMillis())
        if (!article.isDemo && !isFakeBackend(state.practiceAi) && !simulationOn(state)) state.addAttempt(a.copy(articleId = article.id)) }
    Spacer(Modifier.height(10.dp))
    YCard {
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
        TextButton({ s.reportProblem(qid, "用户报错")?.let { v -> if (!article.isDemo && !isFakeBackend(state.practiceAi)) state.addAttempt(v.copy(articleId = article.id)) }; onChange() }) { Text("题目有问题，换一题（不计错）", color = c.text2) }
    }
}

// ———————————— A41–A43 学习小结 ————————————
@Composable
fun StatsScreen(state: AppState, onBack: () -> Unit) {
    var range by remember { mutableStateOf(StatRange.WEEK) }
    var drill by remember { mutableStateOf<Metric?>(null) }
    val today = LocalDate.now()
    var custom by remember { mutableStateOf(today.minusDays(13) to today) }
    var picking by remember { mutableStateOf(false) }
    val (from, to) = Ranges.of(range, today, custom)
    val selSp by state.selectedSpace.collectAsState()
    val arts by state.articles.collectAsState()
    val eng = remember(range, custom, selSp, arts) { StatsEngine(app.yejian.english.domain.space.SpaceScope.statsIn(state.statEvents(), app.yejian.english.domain.space.SpaceScope.articleIds(arts, selSp))) }
    if (picking) CustomRangeDialog(custom, { custom = it; range = StatRange.CUSTOM; picking = false }) { picking = false }   // 只读：不建卡、不发起付费任务
    Column(Modifier.verticalScroll(rememberScrollState())) {
        TextButton(onBack) { Text("← 返回", color = LocalYejian.current.text) }
        Row(verticalAlignment = Alignment.CenterVertically) { Text("学习小结", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f).padding(vertical = 12.dp)); SpaceFilterPill(state) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatRange.entries.forEach { r -> FilterChip(range == r, { drill = null; if (r == StatRange.CUSTOM) picking = true else range = r }, { Text(if (r == StatRange.CUSTOM && range == r) custom.first.toString().substring(5) + " – " + custom.second.toString().substring(5) else r.zh) }, Modifier.heightIn(min = 48.dp)) } }
        Caption(when (range) {
            StatRange.TODAY -> "仅今天（$today）"
            StatRange.WEEK -> "最近 7 天（含今天）：$from 至 $to"
            StatRange.MONTH -> "最近 30 天（含今天）：$from 至 $to"
            StatRange.CUSTOM -> "自选日期：$from 至 $to"
        } + " · 示例、已撤销与报错作废记录不计入")
        // 中32：到期数用 FSRS 真到期集合（当前空间范围），不再拿区间内复习过的卡冒充
        val due = eng.due(from, to, state.dueCardIdsNow(app.yejian.english.domain.space.SpaceScope.articleIds(arts, selSp)))
        SectionTitle("复习")
        Text("现在到期 " + due.dueCards + " 张 · 其中已复习 " + due.completedCards + " 张 · 重学 " + due.relearnCount + " 次",
            style = MaterialTheme.typography.bodyLarge)
        Caption("到期按 FSRS 排期算（现在到点未复习的卡）；完成只数这些到期卡里已复习的。")
        val metrics = listOf(
            eng.firstRecall(from, to), eng.newSentence(from, to), eng.errorRetest(from, to),
            eng.firstDraft(from, to, "SENTENCE"), eng.firstDraft(from, to, "PARAGRAPH"),
            eng.revisionFix(from, to, "SENTENCE"), eng.revisionFix(from, to, "PARAGRAPH"),
            eng.reading(from, to, "MAIN", true), eng.reading(from, to, "DETAIL", true), eng.reading(from, to, "INFERENCE", true),
            eng.reading(from, to, "DETAIL", false), eng.reading(from, to, "INFERENCE", false))
        val withData = metrics.filter { it.denominator > 0 }
        val noData = metrics.filter { it.denominator == 0 }
        SectionTitle("正确率")
        if (withData.isEmpty()) Caption("这个时间范围还没有可统计的作答。完成一次复习、翻译批改或练习后，这里会显示正确率。")
        withData.forEach { m -> Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { drill = m }.padding(vertical = 8.dp).semantics { contentDescription = m.accessibleText }) {
            Text(m.name, style = MaterialTheme.typography.bodyLarge); Caption(m.display) }; Hairline() }
        if (noData.isNotEmpty()) {
            var showNoData by remember(range, custom, selSp) { mutableStateOf(false) }
            TextButton({ showNoData = !showNoData }, Modifier.heightIn(min = 48.dp)) {
                Text((if (showNoData) "收起" else "展开") + "暂无记录的项目（" + noData.size + " 项）", color = LocalYejian.current.text2) }
            if (showNoData) noData.forEach { m ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(m.name, style = MaterialTheme.typography.bodyMedium, color = LocalYejian.current.text2, modifier = Modifier.weight(1f))
                    Caption("暂无记录") }
                Hairline() }
        }
        drill?.let { m -> SectionTitle("依据：" + m.name); m.evidence.take(30).forEach { Caption(it) } }
        Spacer(Modifier.height(32.dp))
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
            ModeHint("内置模板始终可恢复", "自定义模板只允许白名单变量，按纯文本替换，并始终保留防泄题约束；内置模板随时可以一键恢复。")
            PromptTask.entries.groupBy { it.group }.forEach { (g, ts) -> SectionTitle(g)
                ts.forEach { x -> Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { task = x }.padding(vertical = 8.dp)) {
                    Text(x.zh, style = MaterialTheme.typography.bodyLarge); Caption("当前 v" + state.prompts.active(x).version + if (state.prompts.active(x).builtin) "（内置）" else "（自定义）") }; Hairline() } }
        } else key(tick) {
            PageTitle(t.zh)
            var tf by remember(t) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(state.prompts.active(t).text)) }
            val text = tf.text
            var note by remember { mutableStateOf<String?>(null) }
            var style by remember { mutableStateOf(state.prompts.active(t).basic.style) }
            SectionTitle("基础")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Style.entries.forEach { s -> FilterChip(style == s, { style = s }, { Text(s.zh) }, Modifier.heightIn(min = 48.dp)) } }
            SectionTitle("高级")
            ModeHint("点变量插入到光标处", "只能使用白名单变量，如 {sentence}、{word}；发送前按纯文本替换，不会执行任何脚本。")
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                t.vars.forEach { vn -> AssistChip({ val ins = "{{" + vn + "}}"; val st = tf.selection.start; val en = tf.selection.end
                    tf = androidx.compose.ui.text.input.TextFieldValue(tf.text.substring(0, st) + ins + tf.text.substring(en), androidx.compose.ui.text.TextRange(st + ins.length)) }, { Text("{{" + vn + "}}", fontFamily = FontFamily.Monospace) }, Modifier.heightIn(min = 48.dp)) } }
            OutlinedTextField(tf, { tf = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp), textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
            when (val chk = TemplateEngine.check(t, text)) { TemplateCheck.Ok -> Caption("校验通过"); is TemplateCheck.UnknownVars -> Warn("未知变量：" + chk.vars.joinToString()); is TemplateCheck.Invalid -> Warn(chk.reason) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton("保存为新版本") { val (nv, chk) = state.prompts.saveDraft(t, text, BasicOptions(style = style)); note = if (nv != null) "已保存 v" + nv.version + "（待试运行）" else "未保存：" + chk; state.savePrompts(); }
                QuietButton("恢复内置") { state.prompts.restoreBuiltin(t); state.savePrompts(); tick++ } }
            val latest = state.prompts.versions(t).maxBy { it.version }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton("预览 v" + latest.version) { note = runCatching { state.prompts.preview(t, latest.version, t.vars.associateWith { "‹" + it + " 示例›" }) }.getOrElse { "预览失败：" + it.message } }
                QuietButton("试运行（真渲染校验）") {
                    // 中1：走 AppState.trialRunPrompt 真渲染+结构校验，ok 才可启用
                    val r = state.trialRunPrompt(t, latest.version, t.vars.associateWith { "‹" + it + " 示例›" })
                    note = if (r.ok) "v" + latest.version + " 试运行通过：模板渲染成功、变量全部替换，可启用\n" + (r.rendered?.take(300) ?: "")
                           else "v" + latest.version + " 试运行不合格：" + r.problems.joinToString("；")
                }
                QuietButton("启用") { note = if (state.prompts.activate(t, latest.version)) "已启用 v" + latest.version + "（缓存按版本隔离）" else "需先试运行通过"; state.savePrompts() } }
            note?.let { Caption(it) }
            val diff = remember(text, t, tick) { TemplateEngine.diff(state.prompts.active(t).text, text) }
            if (diff.isNotEmpty()) { SectionTitle("与当前生效版本的差异")
                YCard(padding = 12.dp) { diff.take(40).forEach { l -> Text(l, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = if (l.startsWith("-")) c.warn else c.text) } } }
            SectionTitle("版本历史（只追加，不改写）")
            state.prompts.versions(t).sortedByDescending { it.version }.forEach { pv -> Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Caption("v" + pv.version + (if (pv.builtin) " 内置" else "") + (if (pv.validated) " · 已验证" else " · 未试运行") + (if (state.prompts.active(t).version == pv.version) " · 当前" else ""), Modifier.weight(1f))
                TextButton({ if (state.prompts.activate(t, pv.version)) { state.savePrompts(); tick++ } }) { Text("回滚到此", color = c.text2) } }; Hairline() }
            Spacer(Modifier.height(32.dp))
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomRangeDialog(init: Pair<LocalDate, LocalDate>, onPick: (Pair<LocalDate, LocalDate>) -> Unit, onDismiss: () -> Unit) {
    val c = LocalYejian.current
    val zone = java.time.ZoneOffset.UTC
    val st = rememberDateRangePickerState(initialSelectedStartDateMillis = init.first.atStartOfDay(zone).toInstant().toEpochMilli(), initialSelectedEndDateMillis = init.second.atStartOfDay(zone).toInstant().toEpochMilli())
    DatePickerDialog(onDismiss, confirmButton = { TextButton({ val a = st.selectedStartDateMillis; val b = st.selectedEndDateMillis ?: a
        if (a != null && b != null) onPick(java.time.Instant.ofEpochMilli(a).atZone(zone).toLocalDate() to java.time.Instant.ofEpochMilli(b).atZone(zone).toLocalDate()) }, enabled = st.selectedStartDateMillis != null) { Text("确定", color = c.text) } },
        dismissButton = { TextButton(onDismiss) { Text("取消", color = c.text2) } }) {
        DateRangePicker(st, Modifier.weight(1f), title = { Text("自选起止日期", Modifier.padding(start = 24.dp, top = 16.dp)) })
    }
}

/** 卡片背面的「换句考同义」快捷入口：AI 例句明确标注、按意思判对、答错只记录不改排期。 */
@Composable
fun ParaphraseQuick(state: AppState, card: app.yejian.english.domain.cards.StoredCard) {
    val scope = rememberCoroutineScope()
    val c = LocalYejian.current
    var q by remember(card.id) { mutableStateOf<ParaphraseQuestion?>(null) }
    var input by remember(card.id) { mutableStateOf("") }
    var res by remember(card.id) { mutableStateOf<Boolean?>(null) }
    var err by remember(card.id) { mutableStateOf<String?>(null) }
    if (q == null) { val can = AiGateBanner(state, "换句考同义", fakeBackend = isFakeBackend(state.practiceAi))
        err?.let { Warn(it) }
        TextButton({ scope.launch { err = null; runCatching { q = state.practiceAi.paraphrase(card) }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; err = "出题失败：" + (it.message ?: "请检查 AI 配置") } } },
            Modifier.heightIn(min = 48.dp), enabled = can) { Text("换句考同义 →", color = if (can) c.text else c.text2.copy(alpha = 0.4f)) }; return }
    val qq = q!!
    Spacer(Modifier.height(8.dp))
    YCard(padding = 12.dp) {
        Pill(if (isFakeBackend(state.practiceAi)) "测试替身例句 · 非原文出处" else "AI 例句 · 非原文出处", Tone.ACCENT)
        Text(qq.sentence, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif), modifier = Modifier.padding(vertical = 6.dp))
        OutlinedTextField(input, { input = it }, label = { Text("这里 " + qq.point.headword + " 是什么意思？") }, singleLine = true, enabled = res == null, modifier = Modifier.fillMaxWidth())
        if (res == null) TextButton({ val ok = MeaningJudge.judge(input, qq.acceptableMeanings); res = ok
            if (!isFakeBackend(state.practiceAi) && !simulationOn(state)) state.addAttempt(PracticeAttempt("att:" + qq.id, qq.id, AttemptKind.NEW_SENTENCE, ok, false, true, epochMillis = System.currentTimeMillis(), articleId = card.occurrences.firstOrNull()?.articleId)) }, Modifier.heightIn(min = 48.dp)) { Text("提交", color = c.text) }
        else Text((if (res == true) "意思对了" else "意思不对") + " · 参考：" + qq.acceptableMeanings.first().replace("|", " / "), style = MaterialTheme.typography.bodySmall, color = c.text2)
    }
}


/** 中2 加练真入口：按建议来源真出题（忘卡→换句考同义；错因→错因再练；答错题→错因/换句），在下方直接作答。 */
@Composable
fun ExtraPracticeRunner(state: AppState, article: Article?, suggestion: app.yejian.english.domain.suggestion.PracticeSuggestion, onClose: () -> Unit) {
    val c = LocalYejian.current
    var tick by remember(suggestion.id) { mutableIntStateOf(0) }
    val fake = isFakeBackend(state.practiceAi)
    val can = AiGateBanner(state, "加练出题", fakeBackend = fake)
    SectionTitle("加练：${suggestion.reason}")
    if (!can) { Caption("配置 AI 后重新点「确认加练」即可出题。"); return }
    val loadedQuestions by produceState<Pair<List<Any>, String?>?>(null, suggestion.id) {
        val out = mutableListOf<Any>(); var err: String? = null
        val cardId = suggestion.id.removePrefix("again:").takeIf { suggestion.id.startsWith("again:") }
        val card = cardId?.let { state.book.cards[it] }
        if (card != null) runCatching { out += state.practiceAi.paraphrase(card) }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; err = it.message }
        if (out.isEmpty()) runCatching {
            state.retryIssues.value.take(suggestion.questionCount).forEach { (i, src, d) -> out += state.practiceAi.errorRetry(i, src, d) }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; err = it.message }
        if (out.isEmpty() && article != null) state.book.cards.values.filter { cd -> cd.occurrences.any { it.articleId == article.id } }
            .take(suggestion.questionCount).forEach { cd -> runCatching { out += state.practiceAi.paraphrase(cd) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; err = it.message } }
        value = out to err
    }
    if (loadedQuestions == null) { Caption("正在出题…"); return }
    val (questions, genErr) = loadedQuestions!!
    if (questions.isEmpty()) {
        if (genErr != null) Warn("出题失败：" + genErr) else Caption("暂时没有可出的加练题（先制卡或在翻译批改里积累错因）。")
        QuietButton("关闭", onClick = onClose); return }
    Caption("实际出题 ${questions.size} / ${suggestion.questionCount} 题")
    val hostArticle = article ?: questions.filterIsInstance<ParaphraseQuestion>().firstOrNull()
        ?.let { q -> state.book.cards[q.originCardId]?.occurrences?.firstOrNull()?.articleId?.let { state.article(it) } }
    if (hostArticle == null) { Caption("这批题没有关联文章，无法记作答；请从文章内进入加练。"); QuietButton("关闭", onClick = onClose); return }
    val session = remember(suggestion.id) { PracticeSession<Any>(
        PracticeRequest(if (questions.first() is ErrorRetryQuestion) PracticeKind.ERROR_RETRY else PracticeKind.PARAPHRASE,
            emptyList(), questions.size, Difficulty.MEDIUM, startedByUser = true), state.suggestions) { q ->
            when (q) { is ReadingQuestion -> q.id; is ParaphraseQuestion -> q.id; is ErrorRetryQuestion -> q.id; else -> q.toString() } }
        .also { s -> questions.forEach(s::add) } }
    key(tick) { session.questions.toList().forEach { q ->
        QuestionCard(state, hostArticle, session, q, if (q is ErrorRetryQuestion) PracticeKind.ERROR_RETRY else PracticeKind.PARAPHRASE) { tick++ } } }
    TextButton(onClose, Modifier.heightIn(min = 48.dp)) { Text("结束加练", color = c.text2) }
}
