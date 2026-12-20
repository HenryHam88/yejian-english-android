package app.yejian.english.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.AppState
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.srs.QueueKind
import app.yejian.english.domain.space.*
import app.yejian.english.domain.stats.StatsEngine
import app.yejian.english.ui.theme.LocalYejian
import java.time.LocalDate
import java.time.LocalTime

/** 通用列表行（词库等处复用）：卡片化 + 右侧箭头。 */
@Composable fun ArticleRow(title: String, sub: String, onClick: () -> Unit) {
    val c = LocalYejian.current
    Spacer(Modifier.height(8.dp))
    YCard(onClick = onClick, padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.AutoMirrored.Filled.List, title); Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(sub, style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 2.dp)) }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2)
        }
    }
}

private fun greeting(): String = when (LocalTime.now().hour) { in 5..10 -> "早上好"; in 11..13 -> "中午好"; in 14..17 -> "下午好"; else -> "晚上好" }
private fun dateLine(): String { val d = LocalDate.now(); return d.monthValue.toString() + "月" + d.dayOfMonth + "日 · 周" + "一二三四五六日"[d.dayOfWeek.value - 1] }

fun articleCardCount(state: AppState, a: Article) = state.book.cards.values.count { card -> card.occurrences.any { it.articleId == a.id } }

// ———————————— 今天 ————————————
@Composable
fun TodayScreen(state: AppState, onImport: () -> Unit, onOpen: (String) -> Unit) {
    val c = LocalYejian.current
    var studyHistory by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    if (studyHistory) StudyWindow(state, jump = {
        studyHistory = false
        state.openTab = 0
        state.studyJump.value = it
        onOpen(it.articleId)
    }) { studyHistory = false }
    var stats by remember { mutableStateOf(false) }
    if (stats) { StatsScreen(state) { stats = false }; return }
    val articles by state.articles.collectAsState()
    val v by state.cardsVersion.collectAsState()
    val progress by state.readProgress.collectAsState()
    val last by state.lastOpened.collectAsState()

    var sugTick by remember { mutableIntStateOf(0) }
    val selSp by state.selectedSpace.collectAsState()
    val allReal = SpaceScope.articlesIn(articles, selSp).filterNot { it.isDemo }
    val real = allReal.filterNot { it.archived }
    val tasks = allReal.flatMap { a -> a.corrections.filter { it.key.versionNo == a.current.versionNo } }
    val retry = tasks.filterNot { it.fixed }.distinctBy { it.key }
    val practice = tasks.filter { it.retry }.distinctBy { it.key }
    fun openCorrection(again: Boolean) {
        val next = (if (again) practice else retry).firstOrNull() ?: return
        state.openRetry = again
        state.targetDraft = if (again) null else next.key
        state.openTab = if (again) 3 else 2
        onOpen(next.key.articleId)
    }
    val scopeIds = remember(selSp, articles) { SpaceScope.articleIds(articles, selSp) }
    var free by androidx.compose.runtime.saveable.rememberSaveable(selSp) { mutableStateOf(false) }
    var reviewing by androidx.compose.runtime.saveable.rememberSaveable(selSp) { mutableStateOf<List<String>?>(null) }
    val newIds = remember(v,scopeIds) {
        SpaceScope.cardsIn(state.book.cards.values.filter { !it.isDemo && !it.excluded },scopeIds)
            .filter { state.scheduler.state(it.id).isNew }.map { it.id }
    }
    val requested=state.tasks.review
    LaunchedEffect(requested) {
        if(requested.isNotEmpty()) {
            val available=requested.filter { state.book.cards[it]?.excluded==false && state.scheduler.state(it).isNew }
            if(available.isNotEmpty()) { free=false; reviewing=available }
            state.tasks.review=emptyList()
        }
    }
    val today = reviewNow(state)
    val dueIds = remember(v, scopeIds, today) { state.dueQueue(scopeIds, today) }
    reviewing?.let { queue ->
        StudyView(state, null, emptySet(), 0.dp, queue, scopeIds, free) { reviewing = null; free = false }
        return
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) { Text(dateLine(), style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp), color = c.text2, modifier = Modifier.weight(1f)); IconButton({ studyHistory = true }) { StudyClock() }; HelpButton(state); SpaceFilterPill(state) }
        Spacer(Modifier.height(10.dp))
        Text(greeting(), style = MaterialTheme.typography.headlineLarge.copy(fontSize = 34.sp, fontWeight = FontWeight.Bold), color = c.text, modifier = Modifier.semantics { heading() })
        TextButton({ state.tasks.show=true }) {
            val count=state.tasks.items.count { it.status=="进行中" || it.status=="等待确认" }
            Text(if(count>0) "任务中心 · $count 项待处理" else "任务中心")
        }
        Text("把今天读完，就是实实在在的进步。", style = MaterialTheme.typography.bodyLarge, color = c.text2, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(20.dp))
        ReviewEntry(state,"到期 ${dueIds.size} 张 · 新卡 ${newIds.size} 张 · 学习日志")
        Spacer(Modifier.height(12.dp))
        if (real.isEmpty() && dueIds.isNotEmpty()) PrimaryButton("到期复习 · " + dueIds.size + " 张", Modifier.fillMaxWidth()) { reviewing = dueIds }
        if (real.isEmpty() && retry.isNotEmpty()) QuietButton("待改译文 · ${retry.size}") { openCorrection(false) }
        if (real.isEmpty() && practice.isNotEmpty()) QuietButton("待再练 · ${practice.size}") { openCorrection(true) }
        if (real.isEmpty() && articles.any { !it.isDemo }) {
            YCard { EmptyState(Icons.Default.Search, if (allReal.isEmpty()) "这个空间还没有文章" else "这里的文章都已归档", "切换到「全部空间」，或点「导入新文章」存入当前空间。") }
            Spacer(Modifier.height(14.dp)); YButton("导入新文章", Modifier.fillMaxWidth(), kind = ButtonKind.PRIMARY, icon = Icons.Default.Add, onClick = onImport)
            Spacer(Modifier.height(32.dp))
            return@Column
        }
        if (real.isEmpty()) {
            YCard {
                EmptyState(Icons.Default.Edit, "从一篇文章开始", "粘贴一篇你想读懂的英文，或导入 PDF / Word。读、记、译、练都围绕它展开。") {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryButton("导入第一篇", Modifier.fillMaxWidth(), onClick = onImport)
                        QuietButton("先体验示例短文", Modifier.fillMaxWidth()) { onOpen(state.openDemo().id) }
                        Text("示例内容不计入正式学习统计。", style = MaterialTheme.typography.bodySmall, color = c.text2)
                    }
                }
            }
            Spacer(Modifier.height(32.dp))
            return@Column
        }
        val cont = real.firstOrNull { it.id == last && it.status != ReadingStatus.COMPLETED } ?: real.firstOrNull { it.status != ReadingStatus.COMPLETED } ?: real.first()
        val p = progress[cont.id] ?: 0f
        val heroShape = RoundedCornerShape(28.dp)
        Box(Modifier.fillMaxWidth().shadow(10.dp, heroShape).clip(heroShape).background(c.hero).clickable { state.openTab = 0; onOpen(cont.id) }) {
            // 纯视觉装饰：右上半透明大圆（token alpha，无硬编码色）
            Box(Modifier.align(Alignment.TopEnd).offset(x = 56.dp, y = (-72).dp).size(190.dp).clip(RoundedCornerShape(999.dp)).background(c.onHero.copy(alpha = 0.07f)))
            Box(Modifier.align(Alignment.TopEnd).offset(x = 96.dp, y = (-96).dp).size(190.dp).clip(RoundedCornerShape(999.dp)).border(1.dp, c.onHero.copy(alpha = 0.10f), RoundedCornerShape(999.dp)))
            Column(Modifier.fillMaxWidth().padding(22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (cont.status == ReadingStatus.COMPLETED) "回顾已完成文章" else if (cont.lastOpenedAt == 0L) "开始阅读" else "继续上次", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = Color(0xFF2E4238),
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFFF3E7C8)).padding(horizontal = 14.dp, vertical = 7.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("已读 " + (p * 100).toInt() + "%", style = MaterialTheme.typography.bodyMedium, color = c.heroMuted)
                }
                Spacer(Modifier.height(18.dp))
                Text(cont.title, style = MaterialTheme.typography.headlineMedium.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 29.sp, lineHeight = 36.sp), color = c.onHero, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(cont.current.segments.firstOrNull()?.text ?: "", style = MaterialTheme.typography.bodyLarge.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, lineHeight = 25.sp), color = c.heroMuted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
                Spacer(Modifier.height(20.dp)); ThinProgress(p, height = 5.dp, color = c.gold, trackColor = c.onHero.copy(alpha = 0.25f))
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(Triple("阅读", 0, Icons.AutoMirrored.Filled.List), Triple("闪卡", 1, Icons.Default.Star), Triple("翻译", 2, Icons.Default.Edit), Triple("练习", 3, Icons.Default.CheckCircle)).forEach { (l, t, icon) ->
                        val sel = t == 0
                        Column(Modifier.weight(1f).heightIn(min = 64.dp).clip(RoundedCornerShape(20.dp))
                            .background(if (sel) Color(0xFFFBF6EA) else Color.Transparent)
                            .border(1.dp, if (sel) Color.Transparent else c.onHero.copy(alpha = 0.28f), RoundedCornerShape(20.dp))
                            .clickable { state.openTab = t; onOpen(cont.id) }.padding(vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(icon, null, tint = if (sel) Color(0xFF2E4238) else c.onHero, modifier = Modifier.size(21.dp))
                            Text(l, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = if (sel) Color(0xFF2E4238) else c.onHero, modifier = Modifier.padding(top = 5.dp))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        val now = System.currentTimeMillis()
        val due = dueIds.size
        val sugs = remember(sugTick, v, real) { state.suggestions.summary().filter { s ->
            val id = s.id.substringAfter(":")
            if (s.id.startsWith("again:")) state.book.cards[id]?.occurrences?.any { o -> real.any { it.id == o.articleId } } == true
            else state.practiceAttempts.value.any { attempt -> attempt.questionId == id && real.any { it.id == attempt.articleId } }
        } }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(due.toString(), "到期复习", Modifier.weight(1f), dot = c.sage, onClick = if (dueIds.isEmpty()) null else ({ reviewing = dueIds }))
            StatTile(retry.size.toString(), "待改译文", Modifier.weight(1f), dot = c.clay, onClick = if (retry.isEmpty()) null else ({ openCorrection(false) }))
            StatTile(practice.size.toString(), "待再练", Modifier.weight(1f), dot = c.gold, onClick = if (practice.isEmpty()) null else ({ openCorrection(true) }))
        }
        val minutes by state.studyMinutes.collectAsState()
        var plan by remember(selSp) { mutableStateOf(false) }
        TextButton({ plan = !plan }) { Text(if (plan) "收起计划" else "安排今天的学习时间") }
        if (plan) YCard {
            Segmented(listOf(5 to "5 分钟", 15 to "15 分钟", 30 to "30 分钟"), minutes, state::chooseMinutes)
            val cards = dueIds.take(minutes * 2)
            val changes = retry.take((minutes - (cards.size + 3) / 4) / 2)
            val available = minutes - (cards.size + 3) / 4 - changes.size * 2
            val repeats = minOf(available / 2, practice.size)
            val reading = available - 2 * repeats
            Caption("按剩余任务估算 · 复习 ${cards.size} 张，改译 ${changes.size} 处，再练 $repeats 题，阅读 $reading 分钟")
            QuietButton("开始下一项") {
                when {
                    cards.isNotEmpty() -> reviewing = cards
                    changes.isNotEmpty() -> openCorrection(false)
                    repeats > 0 -> openCorrection(true)
                    else -> onOpen(cont.id)
                }
            }
        }
        if (sugs.isNotEmpty()) SettingsGroup("加练建议 · 确认后才执行", "答错或忘记时只会生成建议，不会自动建卡或发起请求") {
            sugs.forEachIndexed { i, s -> if (i > 0) GroupDivider()
                var open by remember(s.id) { mutableStateOf(false) }
                Column(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(s.reason, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                    Text(s.questionCount.toString() + " 题 · 约 " + s.estMinutes + " 分钟 · 新增长期卡 " + s.newLongTermCards, style = MaterialTheme.typography.bodySmall, color = c.text2)
                    if (open) Text("依据：" + s.id.substringBefore(":") + " 记录 · " + s.id.substringAfter(":"), style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        QuietButton("开始加练") {
                            val id = s.id.substringAfter(":")
                            if (s.id.startsWith("again:")) {
                                free = true
                                reviewing = listOf(id)
                            } else {
                                val attempt = state.practiceAttempts.value.lastOrNull { it.questionId == id }
                                attempt?.articleId?.let { aid ->
                                    state.openTab = 3
                                    state.practiceKind = if (attempt.kind.name == "NEW_SENTENCE") "PARAPHRASE" else "READING"
                                    onOpen(aid)
                                }
                            }
                            state.suggestions.dismiss(s.id); sugTick++
                        }
                        TextButton({ state.suggestions.dismiss(s.id); sugTick++ }, Modifier.heightIn(min = 48.dp)) { Text("跳过", color = c.text2) }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        val week = remember(v, scopeIds, LocalDate.now()) { val t = LocalDate.now(); StatsEngine(SpaceScope.statsIn(state.statEvents(), scopeIds)).firstRecall(t.minusDays(6), t) }
        YCard(onClick = { stats = true }, padding = 18.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Default.DateRange, "本周学习小结", size = 52.dp); Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) { Text("本周学习小结", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 18.sp), color = c.text); Text("首次回忆 · " + week.display, style = MaterialTheme.typography.bodyMedium, color = c.text2, modifier = Modifier.padding(top = 3.dp)) }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2)
            }
        }
        Spacer(Modifier.height(14.dp))
        YButton("导入新文章", Modifier.fillMaxWidth(), kind = ButtonKind.PRIMARY, icon = Icons.Default.Add, onClick = onImport)
        Spacer(Modifier.height(32.dp))
    }
}

