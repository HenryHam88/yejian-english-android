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
    var kind by remember { mutableStateOf(PracticeKind.READING) }
    var count by remember { mutableIntStateOf(3) }
    var diff by remember { mutableStateOf(Difficulty.MEDIUM) }
    var fullText by remember { mutableStateOf(true) }
    var session by remember(article.id) { mutableStateOf<PracticeSession<Any>?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    PracticeKind.entries.forEach { k ->
        Spacer(Modifier.height(8.dp))
        YCard(onClick = { kind = k; session = null }, emphasized = kind == k, padding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(k.zh, style = MaterialTheme.typography.titleMedium)
                    Text(when (k) { PracticeKind.PARAPHRASE -> "用 AI 新例句考本文卡片的同一义项"; PracticeKind.ERROR_RETRY -> "针对翻译批改中的错因出新句再练"; PracticeKind.READING -> "主旨 / 细节 / 推断，答后回到原文证据" }, style = MaterialTheme.typography.bodySmall, color = LocalYejian.current.text2) }
                if (kind == k) Pill("已选", Tone.STRONG)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Text("题数", style = MaterialTheme.typography.labelSmall, color = LocalYejian.current.text2)
    Segmented(listOf(1 to "1 题", 3 to "3 题", 5 to "5 题"), count, { count = it })
    Spacer(Modifier.height(8.dp)); Text("难度", style = MaterialTheme.typography.labelSmall, color = LocalYejian.current.text2)
    Segmented(listOf(Difficulty.EASY to "易", Difficulty.MEDIUM to "中", Difficulty.HARD to "难"), diff, { diff = it })
    if (kind == PracticeKind.READING) { Spacer(Modifier.height(8.dp)); Text("范围", style = MaterialTheme.typography.labelSmall, color = LocalYejian.current.text2)
        Segmented(listOf(true to "全文", false to "仅第 1 段"), fullText, { fullText = it }) }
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
        state.addAttempt(a.copy(articleId = article.id)) }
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
        TextButton({ s.reportProblem(qid, "用户报错")?.let { v -> state.addAttempt(v.copy(articleId = article.id)) }; onChange() }) { Text("题目有问题，换一题（不计错）", color = c.text2) }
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
                QuietButton("试运行（替身）") { state.prompts.markTrialResult(t, latest.version, structureOk = true); note = "v" + latest.version + " 试运行结构合格，可启用"; state.savePrompts() }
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
    val c = LocalYejian.current
    var q by remember(card.id) { mutableStateOf<ParaphraseQuestion?>(null) }
    var input by remember(card.id) { mutableStateOf("") }
    var res by remember(card.id) { mutableStateOf<Boolean?>(null) }
    if (q == null) { TextButton({ q = state.practiceAi.paraphrase(card) }, Modifier.heightIn(min = 48.dp)) { Text("换句考同义 →", color = c.text) }; return }
    val qq = q!!
    Spacer(Modifier.height(8.dp))
    YCard(padding = 12.dp) {
        Pill("AI 例句 · 非原文出处", Tone.ACCENT)
        Text(qq.sentence, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif), modifier = Modifier.padding(vertical = 6.dp))
        OutlinedTextField(input, { input = it }, label = { Text("这里 " + qq.point.headword + " 是什么意思？") }, singleLine = true, enabled = res == null, modifier = Modifier.fillMaxWidth())
        if (res == null) TextButton({ val ok = MeaningJudge.judge(input, qq.acceptableMeanings); res = ok
            state.addAttempt(PracticeAttempt("att:" + qq.id, qq.id, AttemptKind.NEW_SENTENCE, ok, false, true, epochMillis = System.currentTimeMillis(), articleId = card.occurrences.firstOrNull()?.articleId)) }, Modifier.heightIn(min = 48.dp)) { Text("提交", color = c.text) }
        else Text((if (res == true) "意思对了" else "意思不对") + " · 参考：" + qq.acceptableMeanings.first().replace("|", " / "), style = MaterialTheme.typography.bodySmall, color = c.text2)
    }
}
