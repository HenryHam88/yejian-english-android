package app.yejian.english.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
/** 奶油输入框配色（练习答题区）。 */
@Composable
private fun practiceFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = LocalYejian.current.hero, unfocusedBorderColor = LocalYejian.current.line,
    focusedContainerColor = LocalYejian.current.surface, unfocusedContainerColor = LocalYejian.current.surface,
    focusedLabelColor = LocalYejian.current.sage, unfocusedLabelColor = LocalYejian.current.text2,
    cursorColor = LocalYejian.current.hero)

internal class AnswerState {
    val input=mutableStateOf("")
    val picked=mutableStateOf<Int?>(null)
    val result=mutableStateOf<Boolean?>(null)
    val show=mutableStateOf(false)
}

internal class PracticePage(initial:PracticeKind) {
    val kind=mutableStateOf(initial)
    val count=mutableIntStateOf(3)
    val diff=mutableStateOf(Difficulty.MEDIUM)
    val fullText=mutableStateOf(true)
    val session=mutableStateOf<PracticeSession<Any>?>(null)
    val answers=mutableMapOf<Any,AnswerState>()
    var scroll=0
}

internal fun practicePage(state: AppState,article:Article):PracticePage {
    val id=state.translationKey(article)
    val requested=if(state.openRetry) PracticeKind.ERROR_RETRY else PracticeKind.entries.firstOrNull { it.name==state.practiceKind }
    state.openRetry=false
    state.practiceKind=null
    if(requested!=null && state.practicePages[id]?.kind?.value!=requested) state.practicePages.remove(id)
    return state.practicePages.getOrPut(id) { PracticePage(requested ?: PracticeKind.READING) }
}

@Composable
fun PracticeHub(state: AppState, article: Article) {
    val page=practicePage(state,article)
    var kind by page.kind
    var count by page.count
    var diff by page.diff
    var fullText by page.fullText
    var session by page.session
    var tick by remember { mutableIntStateOf(0) }
    PracticeKind.entries.forEach { k ->
        Spacer(Modifier.height(10.dp))
        YCard(onClick = { if(kind!=k) { kind = k; session = null; page.answers.clear() } }, emphasized = kind == k, padding = 16.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(when (k) { PracticeKind.PARAPHRASE -> Icons.Default.Create; PracticeKind.ERROR_RETRY -> Icons.Default.Refresh; PracticeKind.READING -> Icons.Default.Edit }, k.zh)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) { Text(k.zh, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = LocalYejian.current.text)
                    Text(when (k) { PracticeKind.PARAPHRASE -> "用本地示例练习本文卡片的义项"; PracticeKind.ERROR_RETRY -> "重译原句，自查上次的错误"; PracticeKind.READING -> "主旨 / 细节 / 推断，答后回到原文证据" }, style = MaterialTheme.typography.bodySmall, color = LocalYejian.current.text2) }
                if (kind == k) Pill("已选", Tone.STRONG)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    if (kind == PracticeKind.ERROR_RETRY) {
        val entries = article.corrections.filter { it.retry && it.key.versionNo == article.current.versionNo }
        val item = entries.firstOrNull()
        if (item == null) { Caption("可在「翻译 → 错题本」选取要再练的原句。"); return }
        key(item) {
            val answer=page.answers.getOrPut(item.key) { AnswerState() }
            var draft by answer.input
            var show by answer.show
            Caption("还剩 ${entries.distinctBy { it.key }.size} 题 · 离线自查，不改变正式批改结果")
            Text(item.source)
            OutlinedTextField(draft, { draft = it }, label = { Text("重新翻译这段原文") }, modifier = Modifier.fillMaxWidth())
            if (!show) TextButton({ show = true }, enabled = draft.isNotBlank()) { Text("对照上次译文") }
            else {
                Caption("上次 · " + item.draft)
                entries.filter { it.key == item.key }.forEach { Caption(it.issue.sourceSpan + " · " + it.issue.hint) }
                TextButton({ state.editCorrections(item.key) { list -> list.map { if (it.key == item.key) it.copy(retry = false) else it } } }) { Text("已自查，移出再练") }
                TextButton({ show = false; draft = "" }) { Text("再试一次") }
                RetryExamplePanel(state, item)
            }
        }
        return
    }
    Text("题数", style = MaterialTheme.typography.labelLarge, color = LocalYejian.current.text, modifier = Modifier.padding(bottom = 6.dp))
    Segmented(listOf(1 to "1 题", 3 to "3 题", 5 to "5 题"), count, { count = it })
    Spacer(Modifier.height(8.dp)); Text("难度", style = MaterialTheme.typography.labelLarge, color = LocalYejian.current.text, modifier = Modifier.padding(bottom = 6.dp))
    Segmented(listOf(Difficulty.EASY to "易", Difficulty.MEDIUM to "中", Difficulty.HARD to "难"), diff, { diff = it })
    if (kind == PracticeKind.READING) { Spacer(Modifier.height(8.dp)); Text("范围", style = MaterialTheme.typography.labelLarge, color = LocalYejian.current.text, modifier = Modifier.padding(bottom = 6.dp))
        Segmented(listOf(true to "全文", false to "仅第 1 段"), fullText, { fullText = it }) }
    val articleCards = state.book.cards.values.filter { card -> !card.excluded && card.isDemo == article.isDemo && card.occurrences.any { it.articleId == article.id } }
    PrimaryButton("练一下", Modifier.fillMaxWidth().padding(top = 8.dp)) {
        val covered = if (fullText) article.current.paragraphs.map { it.id }.toSet() else setOf(article.current.paragraphs.first().id)
        val s = PracticeSession<Any>(PracticeRequest(kind, covered.toList(), count, diff, startedByUser = true), state.suggestions) { q ->
            when (q) { is ReadingQuestion -> q.id; is ParaphraseQuestion -> q.id; is ErrorRetryQuestion -> q.id; else -> q.toString() } }
        when (kind) {
            PracticeKind.READING -> state.practiceAi.reading(article, covered).filter { PracticeValidator.reading(it, article, covered) is Validation.Ok }.take(count).forEach(s::add)
            PracticeKind.PARAPHRASE -> articleCards.mapNotNull { state.practiceAi.paraphrase(it) }.take(count).forEach(s::add)
            PracticeKind.ERROR_RETRY -> Unit
        }
        page.answers.clear(); session = s; tick++ }
    val s = session ?: return
    val questions = remember(s,tick) { s.questions.toList() }
    key(s) {
        if (s.questions.isEmpty()) YCard(Modifier.padding(top = 10.dp), padding = 16.dp) { Caption(when (kind) { PracticeKind.PARAPHRASE -> "本文还没有已加入的卡片，先在「闪卡」加入。"; PracticeKind.ERROR_RETRY -> "还没有需要再练的错因：在「翻译」批改结果里点「按错因再练」。"; else -> "暂无可出的题目。" }) }
        if (kind == PracticeKind.READING) Caption(PracticeValidator.coverageLabel(article, s.request.scopeIds.toSet()) + " · 主旨题仅在全文练习中出现")
        Caption("本地示例练习，不调用在线模型", Modifier.padding(bottom = 4.dp))
        questions.forEach { q -> key(q) { QuestionCard(state, article, s, q, kind) { tick++ } } }
    }
}

@Composable
private fun QuestionCard(state: AppState, article: Article, s: PracticeSession<Any>, q: Any, kind: PracticeKind, onChange: () -> Unit) {
    val c = LocalYejian.current
    val answer=practicePage(state,article).answers.getOrPut(q) { AnswerState() }
    var input by answer.input
    var picked by answer.picked
    var result by answer.result
    val qid = when (q) { is ReadingQuestion -> q.id; is ParaphraseQuestion -> q.id; is ErrorRetryQuestion -> q.id; else -> "" }
    fun submit(ok: Boolean, rt: ReadingType? = null) { result = ok
        val a = s.answer(qid, when (kind) { PracticeKind.READING -> AttemptKind.READING; PracticeKind.PARAPHRASE -> AttemptKind.NEW_SENTENCE; else -> AttemptKind.ERROR_RETEST }, ok,
            readingType = rt, full = if (rt != null) s.request.scopeIds.size == article.current.paragraphs.size else null, now = System.currentTimeMillis())
        if (!article.isDemo) state.addAttempt(a.copy(articleId = article.id)) }
    Spacer(Modifier.height(10.dp))
    YCard {
        when (q) {
            is ReadingQuestion -> {
                Pill(q.type.zh + "题", Tone.ACCENT); Text(q.stem, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, lineHeight = 26.sp), color = c.text, modifier = Modifier.padding(vertical = 10.dp))
                q.options.forEachIndexed { i, o ->
                    val optBg = when { result == null -> c.bgAlt.copy(alpha = 0.45f); i == q.answer -> c.sageSoft; i == picked -> c.roseSoft; else -> c.bgAlt.copy(alpha = 0.45f) }
                    val optBorder = when { result == null -> c.line.copy(alpha = 0.7f); i == q.answer -> c.sage.copy(alpha = 0.55f); i == picked -> c.warn.copy(alpha = 0.5f); else -> c.line.copy(alpha = 0.7f) }
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).heightIn(min = 52.dp).clip(RoundedCornerShape(18.dp)).background(optBg).border(1.dp, optBorder, RoundedCornerShape(18.dp))
                        .clickable(enabled = result == null) { picked = i; submit(i == q.answer, q.type) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("ABC"[i] + ". " + o + when { result == null -> ""; i == q.answer -> "  ✓"; i == picked -> "  ✗"; else -> "" }, style = MaterialTheme.typography.bodyLarge, color = c.text) } }
                if (s.explanationVisible(q.id)) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.sageSoft).padding(16.dp)) {
                        picked?.let { p -> q.distractorReasons[p]?.let { Caption("你选的选项错在：$it") } }
                        Caption(q.explanation)
                        q.evidenceSegmentIds.forEach { id -> article.current.segments.firstOrNull { it.id == id }?.let { Text("原文依据：" + it.text, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Serif), color = c.text2, modifier = Modifier.padding(top = 6.dp)) } }
                    }
                }
            }
            is ParaphraseQuestion -> {
                Pill("本地例句（非原文出处）· 考查：" + q.point.headword, Tone.ACCENT)
                Text(q.sentence, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif, fontSize = 18.sp, lineHeight = 27.sp), color = c.text, modifier = Modifier.padding(vertical = 10.dp))
                OutlinedTextField(input, { input = it }, label = { Text("用中文说出这句里 " + q.point.headword + " 的意思") }, shape = RoundedCornerShape(20.dp), colors = practiceFieldColors(), modifier = Modifier.fillMaxWidth(), enabled = result == null)
                if (result == null) PrimaryButton("提交", Modifier.fillMaxWidth().padding(top = 10.dp)) { submit(MeaningJudge.judge(input, q.acceptableMeanings)) }
                else Text((if (result == true) "意思对了" else "意思不对") + " · 参考：" + q.acceptableMeanings.first().replace("|", " / "), style = MaterialTheme.typography.bodyMedium, color = c.text,
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(18.dp)).background(if (result == true) c.sageSoft else c.roseSoft).padding(14.dp))
            }
            is ErrorRetryQuestion -> {
                Pill("错因：" + q.errorType.name, Tone.WARN)
                Caption("原句：" + q.originalSource.take(60), Modifier.padding(top = 6.dp))
                Text(q.sentence, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif, fontSize = 18.sp, lineHeight = 27.sp), color = c.text, modifier = Modifier.padding(vertical = 10.dp))
                OutlinedTextField(input, { input = it }, label = { Text("翻译这句") }, shape = RoundedCornerShape(20.dp), colors = practiceFieldColors(), modifier = Modifier.fillMaxWidth(), enabled = result == null)
                if (result == null) PrimaryButton("提交", Modifier.fillMaxWidth().padding(top = 10.dp)) { submit(MeaningJudge.judge(input, q.keyChecks)) }
                else Text((if (result == true) "这次避开了同类错误" else "还是同类问题：" + q.hintCode) + " · 你原来的译文：" + q.oldDraft.take(40), style = MaterialTheme.typography.bodyMedium, color = c.text,
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(18.dp)).background(if (result == true) c.sageSoft else c.roseSoft).padding(14.dp))
            }
        }
        if (result == false) Caption("答错后可在今天页查看加练建议。")
        TextButton({ s.reportProblem(qid, "用户报错")?.let { v -> if (!article.isDemo) state.addAttempt(v.copy(articleId = article.id)) }; onChange() }) { Text("题目有问题，移除本题（不计错）", color = c.text2) }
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
    val cardVersion by state.cardsVersion.collectAsState()
    val attempts by state.practiceAttempts.collectAsState()
    val eng = remember(range, custom, selSp, arts, cardVersion, attempts) { StatsEngine(app.yejian.english.domain.space.SpaceScope.statsIn(state.statEvents(), app.yejian.english.domain.space.SpaceScope.articleIds(arts, selSp))) }
    if (picking) CustomRangeDialog(custom, { custom = it; range = StatRange.CUSTOM; picking = false }) { picking = false }   // 只读：不建卡、不发起付费任务
    val c = LocalYejian.current
    Column(Modifier.verticalScroll(rememberScrollState())) {
        TextButton(onBack) { Text("← 返回", color = c.hero, fontWeight = FontWeight.SemiBold) }
        Row(verticalAlignment = Alignment.CenterVertically) { Text("学习小结", style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold, fontSize = 32.sp), color = c.text, modifier = Modifier.weight(1f).padding(vertical = 12.dp)); SpaceFilterPill(state) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatRange.entries.forEach { r -> YChip(if (r == StatRange.CUSTOM && range == r) custom.first.toString().substring(5) + " – " + custom.second.toString().substring(5) else r.zh, range == r) { drill = null; if (r == StatRange.CUSTOM) picking = true else range = r } } }
        Caption("$from 至 $to · 示例、已撤销与报错作废记录不计入", Modifier.padding(top = 4.dp))
        val due = eng.due(from, to)
        SectionHeader("复习")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(due.dueCards.toString(), "到期已评", Modifier.weight(1f), dot = c.sage)
            StatTile(due.completedCards.toString(), "初学及复习", Modifier.weight(1f), dot = c.gold)
            StatTile(due.relearnCount.toString(), "重学", Modifier.weight(1f), dot = c.clay)
        }
        val metrics = listOf(eng.firstRecall(from, to), eng.newSentence(from, to), eng.errorRetest(from, to), eng.firstDraft(from, to, "SENTENCE"), eng.revisionFix(from, to, "SENTENCE"),
            eng.firstDraft(from, to, "PARAGRAPH"), eng.revisionFix(from, to, "PARAGRAPH"),
            eng.reading(from, to, "DETAIL", true), eng.reading(from, to, "INFERENCE", true), eng.reading(from, to, "MAIN", true), eng.reading(from, to, "DETAIL", false))
        SectionHeader("正确率")
        val barColors = listOf(c.sage, c.gold, c.clay)
        YCard(padding = 8.dp) {
            metrics.forEachIndexed { mi, m ->
                Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(18.dp)).clickable(enabled = m.denominator > 0) { drill = m }.padding(horizontal = 10.dp, vertical = 10.dp).semantics { contentDescription = m.accessibleText }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(barColors[mi % barColors.size]))
                        Spacer(Modifier.width(10.dp))
                        Text(m.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f))
                        Text(m.display, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold), color = c.text2)
                    }
                    if (m.denominator > 0) ThinProgress(m.numerator.toFloat() / m.denominator, Modifier.padding(top = 8.dp), height = 5.dp, color = barColors[mi % barColors.size], trackColor = c.track)
                }
                if (mi < metrics.lastIndex) GroupDivider()
            }
        }
        drill?.let { m -> SectionHeader("依据：" + m.name); YCard(padding = 16.dp) { m.evidence.take(30).forEach { Caption(it, Modifier.padding(vertical = 2.dp)) } } }
        Spacer(Modifier.height(32.dp))
    }
}

// ———————————— A38–A40 提示词 ————————————
// v1.0.19：提示词页移到 PromptsScreens.kt（自定义提示词）



@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomRangeDialog(init: Pair<LocalDate, LocalDate>, onPick: (Pair<LocalDate, LocalDate>) -> Unit, onDismiss: () -> Unit) {
    val c = LocalYejian.current
    val zone = java.time.ZoneOffset.UTC
    val st = rememberDateRangePickerState(initialSelectedStartDateMillis = init.first.atStartOfDay(zone).toInstant().toEpochMilli(), initialSelectedEndDateMillis = init.second.atStartOfDay(zone).toInstant().toEpochMilli())
    DatePickerDialog(onDismiss, shape = RoundedCornerShape(30.dp), colors = DatePickerDefaults.colors(containerColor = c.surface),
        confirmButton = { TextButton({ val a = st.selectedStartDateMillis; val b = st.selectedEndDateMillis ?: a
        if (a != null && b != null) onPick(java.time.Instant.ofEpochMilli(a).atZone(zone).toLocalDate() to java.time.Instant.ofEpochMilli(b).atZone(zone).toLocalDate()) }, enabled = st.selectedStartDateMillis != null) { Text("确定", color = c.hero, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onDismiss) { Text("取消", color = c.text2) } }) {
        DateRangePicker(st, Modifier.weight(1f), title = { Text("自选起止日期", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = c.text, modifier = Modifier.padding(start = 24.dp, top = 20.dp)) },
            colors = DatePickerDefaults.colors(containerColor = c.surface, selectedDayContainerColor = c.hero, selectedDayContentColor = c.onHero,
                dayInSelectionRangeContainerColor = c.sageSoft, todayDateBorderColor = c.gold, todayContentColor = c.text))
    }
}

/** 卡片背面的「换句考同义」快捷入口：AI 例句明确标注、按意思判对、答错只记录不改排期。 */
@Composable
fun ParaphraseQuick(state: AppState, card: app.yejian.english.domain.cards.StoredCard) {
    val c = LocalYejian.current
    var q by remember(card.id) { mutableStateOf<ParaphraseQuestion?>(null) }
    var input by remember(card.id) { mutableStateOf("") }
    var res by remember(card.id) { mutableStateOf<Boolean?>(null) }
    if (q == null) { TextButton({ q = state.practiceAi.paraphrase(card) }, Modifier.heightIn(min = 48.dp)) { Text("换句考同义 →", color = c.hero, fontWeight = FontWeight.SemiBold) }; return }
    val qq = q!!
    Spacer(Modifier.height(8.dp))
    YCard(padding = 16.dp) {
        Pill("本地练习例句 · 非原文出处", Tone.ACCENT)
        Text(qq.sentence, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif, fontSize = 18.sp, lineHeight = 27.sp), color = c.text, modifier = Modifier.padding(vertical = 10.dp))
        OutlinedTextField(input, { input = it }, label = { Text("这里 " + qq.point.headword + " 是什么意思？") }, singleLine = true, enabled = res == null, shape = RoundedCornerShape(20.dp), colors = practiceFieldColors(), modifier = Modifier.fillMaxWidth())
        if (res == null) TextButton({ val ok = MeaningJudge.judge(input, qq.acceptableMeanings); res = ok
            if (!card.isDemo) state.addAttempt(PracticeAttempt("att:" + java.util.UUID.randomUUID(), qq.id, AttemptKind.NEW_SENTENCE, ok, false, true, epochMillis = System.currentTimeMillis(), articleId = card.occurrences.firstOrNull()?.articleId)) }, Modifier.heightIn(min = 48.dp)) { Text("提交", color = c.hero, fontWeight = FontWeight.Bold) }
        else Text((if (res == true) "意思对了" else "意思不对") + " · 参考：" + qq.acceptableMeanings.first().replace("|", " / "), style = MaterialTheme.typography.bodyMedium, color = c.text,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(18.dp)).background(if (res == true) c.sageSoft else c.roseSoft).padding(14.dp))
    }
}
