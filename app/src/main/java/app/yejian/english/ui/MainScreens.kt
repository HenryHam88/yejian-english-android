package app.yejian.english.ui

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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    YCard(onClick = onClick, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(sub, style = MaterialTheme.typography.bodySmall, color = c.text2) }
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
    var stats by remember { mutableStateOf(false) }
    if (stats) { StatsScreen(state) { stats = false }; return }
    val articles by state.articles.collectAsState()
    val v by state.cardsVersion.collectAsState()
    val progress by state.readProgress.collectAsState()
    val last by state.lastOpened.collectAsState()
    val retry by state.retryIssues.collectAsState()
    var sugTick by remember { mutableIntStateOf(0) }
    val selSp by state.selectedSpace.collectAsState()
    val real = SpaceScope.articlesIn(articles, selSp).filter { !it.isDemo }
    val scopeIds = remember(selSp, articles) { SpaceScope.articleIds(articles, selSp) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) { Text(dateLine(), style = MaterialTheme.typography.bodyMedium, color = c.text2, modifier = Modifier.weight(1f)); SpaceFilterPill(state) }
        Text(greeting(), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 28.sp), modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(16.dp))
        if (real.isEmpty() && articles.any { !it.isDemo }) {
            YCard { EmptyState(Icons.Default.Search, "这个空间还没有文章", "切换到「全部空间」，或点「导入新文章」存入当前空间。") }
            Spacer(Modifier.height(12.dp)); QuietButton("导入新文章", Modifier.fillMaxWidth(), onClick = onImport)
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
            return@Column
        }
        val cont = real.firstOrNull { it.id == last } ?: real.first()
        val p = progress[cont.id] ?: 0f
        YCard(emphasized = true, onClick = { state.openTab = 0; onOpen(cont.id) }) {
            Row(verticalAlignment = Alignment.CenterVertically) { Pill("继续上次", Tone.STRONG); Spacer(Modifier.width(8.dp)); Text("已读 " + (p * 100).toInt() + "%", style = MaterialTheme.typography.bodySmall, color = c.text2) }
            Spacer(Modifier.height(10.dp))
            Text(cont.title, style = MaterialTheme.typography.titleLarge.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontWeight = FontWeight.SemiBold), maxLines = 2)
            Text(cont.current.segments.firstOrNull()?.text ?: "", style = MaterialTheme.typography.bodyMedium, color = c.text2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(12.dp)); ThinProgress(p)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("阅读" to 0, "闪卡" to 1, "翻译" to 2, "练习" to 3).forEach { (l, t) -> TextButton({ state.openTab = t; onOpen(cont.id) }, Modifier.heightIn(min = 48.dp)) { Text(l, color = if (t == 0) c.text else c.text2) } }
            }
        }
        Spacer(Modifier.height(12.dp))
        val now = System.currentTimeMillis()
        val due = remember(v, selSp) { state.scheduler.queue(QueueKind.DUE_TODAY, SpaceScope.cardsIn(state.book.cards.values.filter { !it.isDemo }, scopeIds).map { it.id }, emptySet(), now, now + 86_400_000L).size }
        val sugs = remember(sugTick, v) { state.suggestions.summary() }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(due.toString(), "到期复习", Modifier.weight(1f)) { state.openTab = 1; onOpen(cont.id) }
            StatTile(retry.size.toString(), "待改译文", Modifier.weight(1f)) { state.openTab = 2; onOpen(cont.id) }
            StatTile(sugs.size.toString(), "待再练", Modifier.weight(1f)) { state.openTab = 3; onOpen(cont.id) }
        }
        if (sugs.isNotEmpty()) SettingsGroup("加练建议 · 确认后才执行", "答错或忘记时只会生成建议，不会自动建卡或发起请求") {
            sugs.forEachIndexed { i, s -> if (i > 0) GroupDivider()
                var open by remember(s.id) { mutableStateOf(false) }
                Column(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(s.reason, style = MaterialTheme.typography.bodyLarge)
                    Text(s.questionCount.toString() + " 题 · 约 " + s.estMinutes + " 分钟 · 新增长期卡 " + s.newLongTermCards, style = MaterialTheme.typography.bodySmall, color = c.text2)
                    if (open) Text("依据：" + s.id.substringBefore(":") + " 记录 · " + s.id.substringAfter(":"), style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        QuietButton("接受") { state.suggestions.confirm(s.id); sugTick++ }
                        TextButton({ state.suggestions.dismiss(s.id); sugTick++ }, Modifier.heightIn(min = 48.dp)) { Text("跳过", color = c.text2) }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        val week = remember(v, selSp) { val t = LocalDate.now(); StatsEngine(SpaceScope.statsIn(state.statEvents(), scopeIds)).firstRecall(t.minusDays(6), t) }
        YCard(onClick = { stats = true }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("本周学习小结", style = MaterialTheme.typography.titleMedium); Text("首次回忆 · " + week.display, style = MaterialTheme.typography.bodySmall, color = c.text2) }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2)
            }
        }
        Spacer(Modifier.height(12.dp))
        QuietButton("导入新文章", Modifier.fillMaxWidth(), onClick = onImport)
        Spacer(Modifier.height(32.dp))
    }
}

