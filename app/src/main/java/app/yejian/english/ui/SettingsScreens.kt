package app.yejian.english.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.AppState
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.readingStyle

/** 千分位计数（请求次数等大数字用，真实数据格式化）。 */
private fun fmtCount(n: Int): String = "%,d".format(java.util.Locale.US, n)

/** 设置子页通用骨架：返回 + 标题 + 可滚动内容。 */
@Composable
fun SubPage(title: String, onBack: () -> Unit, help: String? = null, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconActionButton(Icons.AutoMirrored.Filled.ArrowBack, "返回设置", onClick = onBack)
        }
        Row(Modifier.padding(top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.headlineLarge.copy(fontSize = 28.sp, fontWeight = FontWeight.Bold), color = LocalYejian.current.text, modifier = Modifier.semantics { heading() })
            if (help != null) HelpTooltipIcon(help, title)
        }
        content()
        Spacer(Modifier.height(40.dp))
    }
}

/** 导航行：图标 + 标题 + 右侧淡色摘要 + 箭头。 */
@Composable
fun NavRow(
    label: String,
    summary: String? = null,
    icon: ImageVector? = null,
    summaryColor: androidx.compose.ui.graphics.Color? = null,
    labelColor: androidx.compose.ui.graphics.Color? = null,
    iconTint: androidx.compose.ui.graphics.Color? = null,
    onClick: () -> Unit
) {
    val c = LocalYejian.current
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = iconTint ?: c.primary, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
        }
        Text(label, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium, fontSize = 16.sp), color = labelColor ?: c.text, modifier = Modifier.weight(1f))
        if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium, color = summaryColor ?: c.text2, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp))
        Spacer(Modifier.width(4.dp))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text3, modifier = Modifier.size(18.dp))
    }
}

private enum class SettingsPage { MAIN, READING, REVIEW, DATA, DEV, AI, OCR, PROMPTS, STATS, VOICE, REQUESTS, DRAW, BACKUP }

// ———————————— 设置（Apple 设置式导航行） ————————————
@Composable
fun SettingsScreen(state: AppState) {
    val c = LocalYejian.current
    var page by rememberSaveable { mutableStateOf(SettingsPage.MAIN) }
    val mainScroll = rememberScrollState()
    var voiceFromAi by rememberSaveable { mutableStateOf(false) }
    val back = {
        page = if (page == SettingsPage.VOICE && voiceFromAi) SettingsPage.AI else SettingsPage.MAIN
        voiceFromAi = false
    }
    LaunchedEffect(page) { state.settingsSubPage.value = page != SettingsPage.MAIN }
    val goAi by state.goAiSettings.collectAsState()
    LaunchedEffect(goAi) { if (goAi) { page = SettingsPage.AI; state.goAiSettings.value = false } }
    val goVoice by state.goVoiceSettings.collectAsState()
    LaunchedEffect(goVoice) { if (goVoice) { voiceFromAi = page == SettingsPage.AI; page = SettingsPage.VOICE; state.goVoiceSettings.value = false } }
    when (page) {
        SettingsPage.AI -> { AiModelsScreen(state, back); return }
        SettingsPage.OCR -> { OcrSettingsScreen(state, back); return }
        SettingsPage.PROMPTS -> { BackHandler(onBack = back); PromptsScreen(state, back); return }
        SettingsPage.STATS -> { StatsScreen(state, back); BackHandler(onBack = back); return }
        SettingsPage.VOICE -> { VoicePage(state, back); BackHandler(onBack = back); return }
        SettingsPage.REQUESTS -> { RequestStatsPage(back); return }
        SettingsPage.DRAW -> { DrawMemoryPage(state, back); return }
        SettingsPage.BACKUP -> { ConfigBackupPage(state, back); return }
        SettingsPage.READING -> { ReadingSettingsPage(state, back); return }
        SettingsPage.REVIEW -> { ReviewSettingsPage(state, back); return }
        SettingsPage.DATA -> { SubPage("数据与备份", back, "数据只保存在本机。备份文件用你的口令加密（AES-GCM），不包含 API Key、令牌、服务连接配置、调试日志与缓存。") { BackupSection(state) }; return }
        SettingsPage.DEV -> { DevSettingsPage(state, back); return }
        SettingsPage.MAIN -> {}
    }
    val prefs by state.prefs.collectAsState()
    val ret by state.retention.collectAsState()
    val dark by state.dark.collectAsState()
    val av by state.aiVersion.collectAsState()
    val last by state.lastExport.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    Column(Modifier.verticalScroll(mainScroll)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { PageTitle("设置") }; HelpButton(state) }
        SectionHeader("外观主题", Modifier.padding(top = 0.dp))
        Segmented(listOf<Pair<Boolean?, String>>(null to "跟随系统", false to "浅色", true to "深色"), dark, { state.setDark(it) })
        SettingsGroup("配图") {
            FavoriteBackdropsSettingsRow(state.dailyBackdrop)
        }
        SettingsGroup("学习") {
            NavRow("阅读排版", (if (prefs.serif) "衬线" else "无衬线") + " · " + prefs.sizeSp + "sp", Icons.Default.Edit) { page = SettingsPage.READING }
            GroupDivider()
            NavRow("复习策略", "目标保留率 " + (ret * 100).toInt() + "%", Icons.Default.Refresh) { page = SettingsPage.REVIEW }
            GroupDivider()
            NavRow("学习小结", "今天 / 7 天 / 30 天", Icons.Default.DateRange) { page = SettingsPage.STATS }
        }
        app.yejian.english.ui.game.CampaignPreviewSettings(state)
        val configured = remember(av) { app.yejian.english.ai.config.AiUse.visible.count { state.aiBook.resolved(it).model.isNotEmpty() } }
        SettingsGroup("AI") {
            NavRow("AI 模型", if (configured > 0) "已配置 $configured 个" else "未配置", Icons.Default.Build, summaryColor = if (configured > 0) c.text2 else c.amber) { page = SettingsPage.AI }
            GroupDivider()
            NavRow("文档解析 / OCR", when (state.aiBook.ocrProvider) { app.yejian.english.ai.config.OcrProvider.deepseek -> "DeepSeek OCR"; app.yejian.english.ai.config.OcrProvider.kimi -> "Kimi"; app.yejian.english.ai.config.OcrProvider.local -> "本地提取" }, Icons.Default.Search) { page = SettingsPage.OCR }
            GroupDivider()
            NavRow("提示词", null, Icons.Default.Create) { page = SettingsPage.PROMPTS }
            GroupDivider()
            val reqs by app.yejian.english.ai.RequestStats.counters.collectAsState()
            NavRow("请求统计", "今天 " + fmtCount(reqs.sumOf { it.todayOn(app.yejian.english.ai.RequestStats.today()) }) + " 次", Icons.Default.Info) { page = SettingsPage.REQUESTS }
            GroupDivider()
            val autoOn by state.autoSense.collectAsState()
            SettingsRow("点词自动查本句语境义", if (autoOn) "配置了 AI 模型时，点词立即给出本句里的意思" else "关闭：点词只显示词典，需要时点「AI 翻译」", trailing = { Switch(autoOn, { state.setAutoSense(it) }, colors = ySwitchColors()) })
        }
        SettingsGroup("数据") {
            NavRow("随机抽记忆", "可清零重新洗牌", Icons.Default.Refresh) { page = SettingsPage.DRAW }
            GroupDivider()
            NavRow("语音", "朗读与识别：服务、音色、语速、缓存", Icons.Default.PlayArrow) { page = SettingsPage.VOICE }
            GroupDivider()
            NavRow("配置备份", "导出 / 导入全部 AI 配置", Icons.Default.Share) { page = SettingsPage.BACKUP }
            GroupDivider()
            NavRow("数据与备份", "上次备份：" + (last?.substringBefore(" ·") ?: "从未"), Icons.Default.Lock) { page = SettingsPage.DATA }
            GroupDivider()
            NavRow("开发与测试", if (!state.online || state.senseAi.mode != app.yejian.english.ai.fake.FakeMode.entries.first()) "已开启模拟" else "正常", Icons.Default.Settings) { page = SettingsPage.DEV }
        }
        SettingsGroup("关于") {
            SettingsRow("词典", "内置 ECDICT 词典（5.9 万词 + 4.8 万词组）及 11 套考纲词表", Icons.Default.Info); GroupDivider(); SettingsRow("页间 · 从一篇文章学英语", "v" + app.yejian.english.BuildConfig.VERSION_NAME, Icons.Default.Star)
        }
        var confirmClearCache by remember { mutableStateOf(false) }
        var cacheCleared by remember { mutableStateOf(false) }
        SettingsGroup("危险操作") {
            NavRow("清除模型请求统计", if (cacheCleared) "已清除" else null, Icons.Default.Delete, labelColor = c.danger, iconTint = c.danger) {
                confirmClearCache = true
            }
        }
        if (confirmClearCache) {
            AlertDialog(
                onDismissRequest = { confirmClearCache = false },
                shape = RoundedCornerShape(Radii.card),
                containerColor = c.surface,
                title = { Text("清除本地统计与缓存？", fontWeight = FontWeight.SemiBold) },
                text = { Text("将清零模型请求统计，不影响已保存的文章、闪卡和学习记录。") },
                confirmButton = {
                    YButton("确认清除", kind = ButtonKind.DESTRUCTIVE, compact = true) {
                        app.yejian.english.ai.RequestStats.clear()
                        cacheCleared = true
                        confirmClearCache = false
                    }
                },
                dismissButton = { YButton("取消", kind = ButtonKind.SECONDARY, compact = true) { confirmClearCache = false } }
            )
        }
        Spacer(Modifier.height(104.dp))
    }
}

@Composable
private fun ReadingSettingsPage(state: AppState, onBack: () -> Unit) {
    val c = LocalYejian.current
    val p by state.prefs.collectAsState()
    SubPage("阅读排版", onBack, "英文正文默认衬线 21sp、行高 1.65，适合长时间阅读。修改即时生效，并应用到所有文章。") {
        Spacer(Modifier.height(12.dp))
        YCard(padding = 18.dp) {
            Text("预览", style = MaterialTheme.typography.labelSmall, color = c.text2)
            Spacer(Modifier.height(6.dp))
            Text("Reading slowly is not a weakness. Each sentence you truly understand becomes a place you can return to.", style = readingStyle(p, c))
        }
        SettingsGroup("读前预习") {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("打开新文章先看概览", Modifier.weight(1f))
                Switch(state.overview.collectAsState().value, state::preferOverview)
            }
        }
        SettingsGroup("字体") { Box(Modifier.padding(12.dp)) { SegmentedControl(listOf(true to "衬线", false to "无衬线"), p.serif, { state.setPrefs(p.copy(serif = it)) }) } }
        SettingsGroup("字号与行距") {
            Column(Modifier.padding(16.dp)) {
                Row { Text("字号", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f)); Text(p.sizeSp.toString() + "sp", color = c.hero, fontWeight = FontWeight.SemiBold) }
                Slider(p.sizeSp.toFloat(), { state.setPrefs(p.copy(sizeSp = it.toInt())) }, valueRange = 16f..32f, steps = 15, colors = ySliderColors())
                Row { Text("行距", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f)); Text("%.2f".format(p.lineHeight), color = c.hero, fontWeight = FontWeight.SemiBold) }
                Slider(p.lineHeight, { state.setPrefs(p.copy(lineHeight = (it * 20).toInt() / 20f)) }, valueRange = 1.3f..2.0f, colors = ySliderColors())
            }
        }
    }
}

@Composable
private fun ReviewSettingsPage(state: AppState, onBack: () -> Unit) {
    val c = LocalYejian.current
    val ret by state.retention.collectAsState()
    SubPage("复习策略", onBack, "复习由本机 FSRS 算法调度：根据每张卡的记忆稳定度预测遗忘时间，在你快要忘记时安排复习。目标保留率越高，复习越频繁、记得越牢；一般建议 85%–92%。") {
        SettingsGroup("目标保留率") {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("希望记住的比例", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text((ret * 100).toInt().toString() + "%", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = c.hero) }
                Slider(ret.toFloat(), { state.setRetention((it * 100).toInt() / 100.0) }, valueRange = 0.8f..0.97f, colors = ySliderColors())
                Row { Text("复习更少", style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.weight(1f)); Text("记得更牢", style = MaterialTheme.typography.labelSmall, color = c.text2) }
            }
        }
    }
}

@Composable
private fun DevSettingsPage(state: AppState, onBack: () -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    SubPage("开发与测试", onBack, "未配置真实 AI 服务时，应用使用本地测试替身。这里可以模拟断网、慢速或异常响应，用来检查各页面的降级表现。") {
        SettingsGroup("性能") {
            val gp by state.game.prefs.collectAsState()
            SettingsRow("帧率浮层", "屏幕右上角显示实时帧率、掉帧数和最长一帧的毫秒数（检查拼写游戏是否流畅）", Icons.Default.Info, trailing = { Switch(gp.fpsOverlay, { v -> state.game.updatePrefs { it.copy(fpsOverlay = v) } }, colors = ySwitchColors()) })
        }
        SettingsGroup("网络") { SettingsRow("模拟断网", "开启后所有 AI 请求按离线处理" + if (tick < 0) "" else "", Icons.Default.Warning, trailing = { Switch(!state.online, { state.online = !it; tick++ }, colors = ySwitchColors()) }) }
        SettingsGroup("测试替身响应") {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                app.yejian.english.ai.fake.FakeMode.entries.forEach { m -> YChip(m.name, state.senseAi.mode == m) { state.senseAi.mode = m; state.translationAi.mode = m; tick++ } }
            }
        }
    }
}

/** 设置 → 请求统计：按模型数真实发出的 AI 请求（今天 / 累计），和服务商后台对账用。 */
@Composable
fun RequestStatsPage(onBack: () -> Unit) {
    val c = LocalYejian.current
    val list by app.yejian.english.ai.RequestStats.counters.collectAsState()
    val d = app.yejian.english.ai.RequestStats.today()
    var confirm by remember { mutableStateOf(false) }
    SubPage("请求统计", onBack, "App 每真实发出一次 AI 请求（包括自动重试）就记一次，按模型分开记，可以和服务商后台的用量对账。只记次数，不记内容。") {
        val sorted = app.yejian.english.ai.RequestStats.sorted(list, d)
        SettingsGroup("合计") {
            Row(Modifier.fillMaxWidth().padding(18.dp)) {
                Column(Modifier.weight(1f)) { Text(fmtCount(sorted.sumOf { it.todayOn(d) }), style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Serif, fontSize = 30.sp, fontWeight = FontWeight.Bold), color = c.text); Caption("今天") }
                Column(Modifier.weight(1f)) { Text(fmtCount(sorted.sumOf { it.total }), style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Serif, fontSize = 30.sp, fontWeight = FontWeight.Bold), color = c.text); Caption("累计") }
            }
        }
        SettingsGroup("按模型") {
            if (sorted.isEmpty()) EmptyState(Icons.Default.Info, "还没有发出过 AI 请求", "发出 AI 请求后，这里会按模型记次数。")
            sorted.forEachIndexed { i, x ->
                if (i > 0) GroupDivider()
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Default.Info, x.model); Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(x.model, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Caption(x.host)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text("今天 " + fmtCount(x.todayOn(d)), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                        Caption("累计 " + fmtCount(x.total))
                    }
                }
            }
        }
        Caption("「今天」按手机上的日期算；同一个模型在不同服务商下分开记。图片链接的下载不算请求。", Modifier.padding(top = 10.dp))
        Spacer(Modifier.height(12.dp))
        YButton("清零", Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY, enabled = sorted.isNotEmpty()) { confirm = true }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, shape = RoundedCornerShape(Radii.card), title = { Text("清零请求统计？", fontWeight = FontWeight.SemiBold) },
        text = { Text("今天和累计的次数都会清零，只影响这里的统计。") },
        confirmButton = { YButton("清零", kind = ButtonKind.DESTRUCTIVE, compact = true) { app.yejian.english.ai.RequestStats.clear(); confirm = false } },
        dismissButton = { YButton("取消", kind = ButtonKind.SECONDARY, compact = true) { confirm = false } }, containerColor = c.surface)
}

/** 设置 → 随机抽记忆：显示共享进度，可全部清零重新洗牌。只存在本机。 */
@Composable
fun DrawMemoryPage(state: AppState, onBack: () -> Unit) {
    val c = LocalYejian.current
    val ver by state.game.drawVersion.collectAsState()
    val prefs by state.game.drawPrefs.collectAsState()
    val decks = remember(ver) { listOf(app.yejian.english.domain.game.WordDraw.shared(state.game.decks())).filter { it.order.isNotEmpty() } }
    var confirm by remember { mutableStateOf<Pair<String?, String>?>(null) }
    SubPage("随机抽记忆", onBack, "单选和多选词库共享已抽记录。总数按曾参与抽取的来源去重计算。清零会同时重置所有来源，保留词单和拼写记录。") {
        SettingsGroup("当前偏好") {
            SettingsRow("复习占比", prefs.reviewPct.toString() + "% 复习 · " + (100 - prefs.reviewPct) + "% 新词（在「随机抽」里调整）", Icons.Default.Refresh)
            GroupDivider()
            SettingsRow("优先选已有配图的词", if (prefs.preferImages) "开" else "关", Icons.Default.Star)
        }
        SettingsGroup("全局进度") {
            if (decks.isEmpty()) EmptyState(Icons.Default.Search, "还没有抽过词", "在选词页用「随机抽」后，这里会显示共享进度。")
            decks.forEachIndexed { i, d ->
                if (i > 0) GroupDivider()
                val (done, total) = app.yejian.english.domain.game.WordDraw.progress(d)
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.label.ifBlank { d.source }, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Caption("已抽 " + fmtCount(done) + "/" + fmtCount(total) + (if (d.cycle > 0) " · 第 " + (d.cycle + 1) + " 轮" else ""))
                        Spacer(Modifier.height(8.dp))
                        ThinProgress(if (total > 0) done.toFloat() / total else 0f)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        YButton("全部清零重新洗牌", Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY, enabled = decks.isNotEmpty()) { confirm = null to "全部来源" }
    }
    confirm?.let { (src, label) -> AlertDialog(onDismissRequest = { confirm = null }, shape = RoundedCornerShape(Radii.card), title = { Text("清零重新洗牌？", fontWeight = FontWeight.SemiBold) },
        text = { Text(label + "的抽牌记录会清零，下次「随机抽」时重新洗牌。已保存的词单不受影响。") },
        confirmButton = { YButton("清零", kind = ButtonKind.DESTRUCTIVE, compact = true) { state.game.resetDraw(src); confirm = null } },
        dismissButton = { YButton("取消", kind = ButtonKind.SECONDARY, compact = true) { confirm = null } }, containerColor = c.surface) }
}
