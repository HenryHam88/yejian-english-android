package app.yejian.english.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Brush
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
private fun dateLine(): String { val d = LocalDate.now(); return d.monthValue.toString() + "月" + d.dayOfMonth + "日 星期" + "一二三四五六日"[d.dayOfWeek.value - 1] }

fun articleCardCount(state: AppState, a: Article) = state.book.cards.values.count { card -> card.occurrences.any { it.articleId == a.id } }

// ———————————— 今天 ————————————
@Composable
fun TodayScreen(state: AppState, onImport: () -> Unit, onOpen: (String) -> Unit, onPlans: (() -> Unit)? = null) {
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
    val dailyPhoto by state.dailyBackdrop.state.collectAsState()
    val previewDailyPhoto = LocalBackdropPreview.current
    LaunchedEffect(Unit) { state.dailyBackdrop.refreshIfNeeded() }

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
    var openReviewHome by androidx.compose.runtime.saveable.rememberSaveable(selSp) { mutableStateOf(false) }
    if (openReviewHome) {
        ReviewHome(state) { openReviewHome = false }
        return
    }
    var moreOpen by androidx.compose.runtime.saveable.rememberSaveable(selSp) { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(androidx.compose.ui.res.painterResource(app.yejian.english.R.drawable.paper_mark),
                null, Modifier.size(28.dp), tint = c.primary)
            Text("页间", Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium))
            SpaceFilterPill(state)
            IconButton(onImport) { Icon(Icons.Default.Add, "导入文章") }
        }
        if (real.isEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(dateLine(), Modifier.weight(1f), color = c.text2, style = MaterialTheme.typography.bodyMedium)
                IconButton({ studyHistory = true }) { StudyClock() }
                HelpButton(state)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(greeting(), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineLarge, color = c.text)
                TextButton({ state.tasks.show = true }) {
                    val count = state.tasks.items.count { it.status == "进行中" || it.status == "等待确认" }
                    Text(if (count > 0) "任务中心 · $count" else "任务中心")
                }
            }
            Spacer(Modifier.height(12.dp))
            ReviewEntry(state, "到期 ${dueIds.size} 张 · 新卡 ${newIds.size} 张 · 学习日志")
            Spacer(Modifier.height(12.dp))
            if (dueIds.isNotEmpty()) PrimaryButton("到期复习 · " + dueIds.size + " 张", Modifier.fillMaxWidth()) { reviewing = dueIds }
            if (retry.isNotEmpty()) QuietButton("待改译文 · ${retry.size}") { openCorrection(false) }
            if (practice.isNotEmpty()) QuietButton("待再练 · ${practice.size}") { openCorrection(true) }
            if (articles.any { !it.isDemo }) {
                YCard { EmptyState(Icons.Default.Search, if (allReal.isEmpty()) "这个空间还没有文章" else "这里的文章都已归档", "切换到「全部空间」，或点「导入新文章」存入当前空间。") }
                Spacer(Modifier.height(14.dp)); YButton("导入新文章", Modifier.fillMaxWidth(), kind = ButtonKind.PRIMARY, icon = Icons.Default.Add, onClick = onImport)
                Spacer(Modifier.height(32.dp))
                return@Column
            }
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
        HorizontalDivider(color = c.line.copy(alpha = 0.55f), thickness = 0.5.dp)
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(dateLine(), Modifier.weight(1f), color = c.text2, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(10.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = c.hero,
            shadowElevation = if (c.isDark) 4.dp else 8.dp,
        ) {
            Box(Modifier.fillMaxWidth()) {
                DailyDynamicBackdrop(
                    bitmap = dailyPhoto.bitmap,
                    fallbackRes = dailyFallbackCover(dailyPhoto.fallbackIndex),
                    modifier = Modifier.matchParentSize(),
                    scrimBrush = Brush.verticalGradient(
                        0.0f to c.hero.copy(alpha = if (c.isDark) 0.78f else 0.68f),
                        0.45f to c.hero.copy(alpha = if (c.isDark) 0.58f else 0.44f),
                        1.0f to c.hero.copy(alpha = if (c.isDark) 0.90f else 0.84f),
                    ),
                )
                Column(
                    Modifier.fillMaxWidth()
                        .clickable { state.openTab = 0; onOpen(cont.id) }
                        .padding(20.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "今日继续阅读",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp),
                            color = c.gold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(c.hero.copy(alpha = 0.45f))
                                .border(0.5.dp, c.onHero.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "已读 " + (p * 100).toInt() + "%",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                            color = c.onHero.copy(alpha = 0.92f)
                        )
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(c.hero.copy(alpha = 0.36f))
                                .border(0.5.dp, c.onHero.copy(alpha = 0.24f), CircleShape)
                                .clickable { dailyPhoto.current?.let(previewDailyPhoto) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.FavoriteBorder,
                                "预览配图",
                                Modifier.size(16.dp),
                                tint = c.onHero.copy(alpha = 0.90f)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(c.hero.copy(alpha = 0.36f))
                                .border(0.5.dp, c.onHero.copy(alpha = 0.24f), CircleShape)
                                .clickable { state.dailyBackdrop.nextPhoto() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                "换一张",
                                Modifier.size(16.dp),
                                tint = c.onHero.copy(alpha = if (dailyPhoto.loading) 0.45f else 0.90f)
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        IconButton({ state.revise(setOf(cont.id)) { it.copy(favorite = !it.favorite) } }, Modifier.size(34.dp)) {
                            Icon(
                                androidx.compose.ui.res.painterResource(if (cont.favorite) app.yejian.english.R.drawable.paper_bookmark_filled else app.yejian.english.R.drawable.paper_bookmark),
                                if (cont.favorite) "取消收藏" else "收藏文章",
                                Modifier.size(19.dp),
                                tint = if (cont.favorite) c.gold else c.onHero.copy(alpha = 0.90f)
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        cont.title,
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 24.sp,
                            lineHeight = 31.sp
                        ),
                        color = c.onHero,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(64.dp))
                    ThinProgress(p, height = 4.dp, color = c.gold, trackColor = c.onHero.copy(alpha = 0.26f))
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            dailyPhoto.title,
                            style = MaterialTheme.typography.labelSmall,
                            color = c.onHero.copy(alpha = 0.86f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                                .padding(end = 12.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(onClickLabel = "预览配图") { dailyPhoto.current?.let(previewDailyPhoto) }
                                .background(c.hero.copy(alpha = 0.30f))
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    Text(
                        when {
                            cont.status == ReadingStatus.COMPLETED -> "回顾文章 →"
                            p >= 0.99f -> "再读一遍 →"
                            else -> "继续阅读 →"
                        },
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = c.hero,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(c.onHero)
                            .padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("今日学习", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium, fontSize = 20.sp), color = c.text)
            val taskCount = state.tasks.items.count { it.status == "进行中" || it.status == "等待确认" }
            Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { state.tasks.show = true }.padding(vertical = 4.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (taskCount > 0) "任务中心 · $taskCount" else "任务中心", style = MaterialTheme.typography.bodySmall, color = c.text2)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = c.text3)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            YCard(Modifier.weight(1f), onClick = { openReviewHome = true }, padding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(androidx.compose.ui.res.painterResource(app.yejian.english.R.drawable.paper_layers), null, Modifier.size(18.dp), tint = c.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("闪卡复习", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = c.text)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = c.text3)
                }
                Spacer(Modifier.height(10.dp))
                if (dueIds.isEmpty()) {
                    Text("今天没有待复习", style = MaterialTheme.typography.bodySmall, color = c.text2)
                } else {
                    Text("${dueIds.size} 张待复习", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = c.primary)
                }
            }
            if (onPlans != null) {
                val plans by state.game.plans.collectAsState()
                val activePlan = plans.values.firstOrNull()
                val rightLabel = if (activePlan != null && activePlan.levels.isNotEmpty()) {
                    "第 ${activePlan.current().coerceAtMost(activePlan.levels.lastIndex) + 1} 关"
                } else if (plans.isEmpty()) "尚未开始" else "${plans.size} 个计划"
                YCard(Modifier.weight(1f), onClick = onPlans, padding = 14.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(androidx.compose.ui.res.painterResource(app.yejian.english.R.drawable.paper_flag), null, Modifier.size(18.dp), tint = c.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("长期闯关", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = c.text)
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = c.text3)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(rightLabel, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = c.text)
                }
            }
        }
        val activeSession by state.sessions.current.collectAsState()
        val hasPendingImport = activeSession.pendingPages().isNotEmpty() || activeSession.plan != null || activeSession.pending.isNotBlank()
        if (hasPendingImport) {
            Spacer(Modifier.height(12.dp))
            YCard(onClick = onImport, padding = 14.dp, emphasized = true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("继续上次的 AI 导入", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                        val desc = when {
                            activeSession.plan != null -> "已有 ${activeSession.plan!!.rows.size} 篇整理结果待写入"
                            activeSession.pendingPages().isNotEmpty() -> "${activeSession.pendingPages().size} 份资料等待整理"
                            else -> "有一项未完成的整理任务"
                        }
                        Text(desc, style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 2.dp))
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = c.primary)
                }
            }
        } else {
            val recent = real.filter { it.id != cont.id }.take(2)
            if (recent.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Text("最近文章", style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium), color = c.text2)
                Spacer(Modifier.height(8.dp))
                YCard(padding = 0.dp) {
                    recent.forEachIndexed { idx, a ->
                        if (idx > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp, color = c.line.copy(alpha = 0.45f))
                        Row(
                            Modifier.fillMaxWidth().clickable { state.openTab = 0; onOpen(a.id) }.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(a.title, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontWeight = FontWeight.Medium),
                                    color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val pct = ((progress[a.id] ?: 0f) * 100).toInt()
                                Text(if (pct > 0) "已读 $pct%" else a.status.zh, style = MaterialTheme.typography.bodySmall, color = c.text3, modifier = Modifier.padding(top = 2.dp))
                            }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = c.text3)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { moreOpen = !moreOpen }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Text(if (moreOpen) "收起更多学习数据与工具" else "更多学习数据与工具", style = MaterialTheme.typography.bodySmall, color = c.text2)
            Icon(if (moreOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp), tint = c.text2)
        }
        if (moreOpen) {
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("阅读", "闪卡", "翻译", "练习").forEachIndexed { tab, label ->
                    TextButton({ state.openTab = tab; onOpen(cont.id) }, Modifier.weight(1f)) { Text(label) }
                }
            }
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
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ studyHistory = true }) { Text("AI 学习记录") }
                HelpButton(state)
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
                        Text(s.reason, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = c.text)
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
            Spacer(Modifier.height(10.dp))
            val week = remember(v, scopeIds, LocalDate.now()) { val t = LocalDate.now(); StatsEngine(SpaceScope.statsIn(state.statEvents(), scopeIds)).firstRecall(t.minusDays(6), t) }
            YCard(onClick = { stats = true }, padding = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Default.DateRange, "本周学习小结", size = 48.dp); Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) { Text("本周学习小结", style = MaterialTheme.typography.titleMedium, color = c.text); Text("首次回忆 · " + week.display, style = MaterialTheme.typography.bodyMedium, color = c.text2, modifier = Modifier.padding(top = 2.dp)) }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2)
                }
            }
            Spacer(Modifier.height(12.dp))
            YButton("导入新文章", Modifier.fillMaxWidth(), kind = ButtonKind.PRIMARY, icon = Icons.Default.Add, onClick = onImport)
        }
        Spacer(Modifier.height(96.dp))
    }
}
