package app.yejian.english.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.readingStyle

/** 设置子页通用骨架：返回 + 标题 + 可滚动内容。 */
@Composable
fun SubPage(title: String, onBack: () -> Unit, help: String? = null, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconActionButton(Icons.AutoMirrored.Filled.ArrowBack, "返回设置", modifier = Modifier.offset(x = (-12).dp), onClick = onBack)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            if (help != null) HelpTooltipIcon(help, title)
        }
        content()
        Spacer(Modifier.height(40.dp))
    }
}

/** 导航行：图标 + 标题 + 右侧淡色摘要 + 箭头。 */
@Composable
fun NavRow(label: String, summary: String? = null, icon: ImageVector? = null, onClick: () -> Unit) {
    val c = LocalYejian.current
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onClick).padding(start = 16.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, tint = c.text2, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(14.dp)) }
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (summary != null) Text(summary, style = MaterialTheme.typography.bodyMedium, color = c.text2, maxLines = 1)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2.copy(alpha = 0.7f))
    }
}

private enum class SettingsPage { MAIN, READING, REVIEW, DATA, DEV, AI, OCR, PROMPTS, STATS }

// ———————————— 设置（Apple 设置式导航行） ————————————
@Composable
fun SettingsScreen(state: AppState) {
    val c = LocalYejian.current
    var page by rememberSaveable { mutableStateOf(SettingsPage.MAIN) }
    val back = { page = SettingsPage.MAIN }
    LaunchedEffect(page) { state.settingsSubPage.value = page != SettingsPage.MAIN }
    val goAi by state.goAiSettings.collectAsState()
    LaunchedEffect(goAi) { if (goAi) { page = SettingsPage.AI; state.goAiSettings.value = false } }
    when (page) {
        SettingsPage.AI -> { key(page) { Box(Modifier.fillMaxSize().background(c.bg)) { AiModelsScreen(state, back) } }; return }
        SettingsPage.OCR -> { key(page) { Box(Modifier.fillMaxSize().background(c.bg)) { OcrSettingsScreen(state, back) } }; return }
        SettingsPage.PROMPTS -> { key(page) { Box(Modifier.fillMaxSize().background(c.bg)) { PromptsScreen(state, back) } }; BackHandler(onBack = back); return }
        SettingsPage.STATS -> { key(page) { Box(Modifier.fillMaxSize().background(c.bg)) { StatsScreen(state, back) } }; BackHandler(onBack = back); return }
        SettingsPage.READING -> { key(page) { Box(Modifier.fillMaxSize().background(c.bg)) { ReadingSettingsPage(state, back) } }; return }
        SettingsPage.REVIEW -> { key(page) { Box(Modifier.fillMaxSize().background(c.bg)) { ReviewSettingsPage(state, back) } }; return }
        SettingsPage.DATA -> { key(page) { Box(Modifier.fillMaxSize().background(c.bg)) { SubPage("数据与备份", back, "数据只保存在本机。备份文件用你的口令加密（AES-GCM），不包含 API Key、令牌、服务连接配置、调试日志与缓存。") { BackupSection(state) } } }; return }
        SettingsPage.DEV -> { key(page) { Box(Modifier.fillMaxSize().background(c.bg)) { DevSettingsPage(state, back) } }; return }
        SettingsPage.MAIN -> {}
    }
    val prefs by state.prefs.collectAsState()
    val ret by state.retention.collectAsState()
    val dark by state.dark.collectAsState()
    val av by state.aiVersion.collectAsState()
    val last by state.lastExport.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    var devUnlocked by rememberSaveable { mutableStateOf(false) }
    var versionTaps by remember { mutableIntStateOf(0) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val versionName = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "未知" }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("设置", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 20.dp).semantics { heading() })
        SettingsGroup("外观主题") {
            Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) { SegmentedControl(listOf<Pair<Boolean?, String>>(null to "跟随系统", false to "浅色", true to "深色"), dark, { state.setDark(it) }) }
        }
        SettingsGroup("学习") {
            NavRow("阅读排版", (if (prefs.serif) "衬线" else "无衬线") + " · " + prefs.sizeSp + "sp", Icons.Default.Edit) { page = SettingsPage.READING }
            GroupDivider()
            NavRow("复习策略", "目标保留率 " + (ret * 100).toInt() + "%", Icons.Default.Refresh) { page = SettingsPage.REVIEW }
            GroupDivider()
            NavRow("学习小结", "今天 / 7 天 / 30 天", Icons.Default.DateRange) { page = SettingsPage.STATS }
        }
        val configured = remember(av) { app.yejian.english.ai.config.AiUse.visible.count { state.aiBook.resolved(it).model.isNotEmpty() } }
        SettingsGroup("AI") {
            NavRow("AI 模型", "已配置 " + configured + "/" + app.yejian.english.ai.config.AiUse.visible.size, Icons.Default.Build) { page = SettingsPage.AI }
            GroupDivider()
            NavRow("文档解析 / OCR", when (state.aiBook.ocrProvider) { app.yejian.english.ai.config.OcrProvider.deepseek -> "DeepSeek OCR"; app.yejian.english.ai.config.OcrProvider.kimi -> "Kimi"; app.yejian.english.ai.config.OcrProvider.local -> "本地提取" }, Icons.Default.Search) { page = SettingsPage.OCR }
            GroupDivider()
            NavRow("提示词", "自定义模板 · 试运行后启用", Icons.Default.Create) { page = SettingsPage.PROMPTS }
            GroupDivider()
            val autoOn by state.autoSense.collectAsState()
            SettingsRow("点词自动查本句语境义", if (autoOn) "配置了 AI 模型时，点词立即给出本句里的意思" else "关闭：点词只显示词典，需要时点「AI 翻译」", Icons.Default.Lock, trailing = { Switch(autoOn, { state.setAutoSense(it) }) })
        }
        SettingsGroup("数据") {
            NavRow("数据与备份", "上次备份：" + (last?.substringBefore(" ·") ?: "从未"), Icons.Default.Lock) { page = SettingsPage.DATA }
            // 开发页隐藏入口：模拟已开启时常驻显示；否则连点版本号 5 次解锁
            if (devUnlocked || simulationOn(state) || !state.online) {
                GroupDivider()
                NavRow("开发与测试", if (!state.online || simulationOn(state)) "已开启模拟" else "正常", Icons.Default.Settings) { page = SettingsPage.DEV }
            }
        }
        SettingsGroup("关于") {
            SettingsRow("词典", "内置 ECDICT 词典（5.9 万词 + 4.8 万词组）及 11 套考纲词表", Icons.Default.Info); GroupDivider()
            SettingsRow("页间 · 从一篇文章学英语", "v$versionName", Icons.Default.Star, onClick = {
                if (++versionTaps >= 5) { devUnlocked = true; versionTaps = 0 } })
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun ReadingSettingsPage(state: AppState, onBack: () -> Unit) {
    val c = LocalYejian.current
    val p by state.prefs.collectAsState()
    SubPage("阅读排版", onBack, "英文正文默认衬线 21sp、行高 1.65，适合长时间阅读。修改即时生效，并应用到所有文章。") {
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(14.dp)).padding(18.dp)) {
            Text("预览", style = MaterialTheme.typography.labelSmall, color = c.text2)
            Spacer(Modifier.height(6.dp))
            Text("Reading slowly is not a weakness. Each sentence you truly understand becomes a place you can return to.", style = readingStyle(p, c))
        }
        SettingsGroup("字体") { Box(Modifier.padding(12.dp)) { SegmentedControl(listOf(true to "衬线", false to "无衬线"), p.serif, { state.setPrefs(p.copy(serif = it)) }) } }
        SettingsGroup("字号与行距") {
            Column(Modifier.padding(16.dp)) {
                Row { Text("字号", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f)); Text(p.sizeSp.toString() + "sp", color = c.text2) }
                Slider(p.sizeSp.toFloat(), { state.setPrefs(p.copy(sizeSp = it.toInt())) }, valueRange = 16f..32f, steps = 15, colors = SliderDefaults.colors(thumbColor = c.text, activeTrackColor = c.text, inactiveTrackColor = c.line))
                Row { Text("行距", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f)); Text("%.2f".format(p.lineHeight), color = c.text2) }
                Slider(p.lineHeight, { state.setPrefs(p.copy(lineHeight = (it * 20).toInt() / 20f)) }, valueRange = 1.3f..2.0f, colors = SliderDefaults.colors(thumbColor = c.text, activeTrackColor = c.text, inactiveTrackColor = c.line))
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
                    Text((ret * 100).toInt().toString() + "%", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)) }
                Slider(ret.toFloat(), { state.setRetention((it * 100).toInt() / 100.0) }, valueRange = 0.8f..0.97f, colors = SliderDefaults.colors(thumbColor = c.text, activeTrackColor = c.text, inactiveTrackColor = c.line))
                Row { Text("复习更少", style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.weight(1f)); Text("记得更牢", style = MaterialTheme.typography.labelSmall, color = c.text2) }
            }
        }
    }
}

@Composable
private fun DevSettingsPage(state: AppState, onBack: () -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    SubPage("开发与测试", onBack, "未配置真实 AI 服务时，应用使用本地测试替身。这里可以模拟断网、慢速或异常响应，用来检查各页面的降级表现。") {
        SettingsGroup("网络") { SettingsRow("模拟断网", "开启后界面按离线处理（不检测真实网络）" + if (tick < 0) "" else "", trailing = { Switch(!state.online, { state.online = !it; tick++ }) }) }
        Warn("模拟模式下翻译/练习等结果由本地替身生成，界面会明示且不计正式统计。")
        SettingsGroup("测试替身响应") {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                app.yejian.english.ai.fake.FakeMode.entries.forEach { m ->
                    val zh = when (m) { app.yejian.english.ai.fake.FakeMode.NORMAL -> "正常（不用替身）"
                        app.yejian.english.ai.fake.FakeMode.SLOW -> "慢速响应"; app.yejian.english.ai.fake.FakeMode.OUT_OF_ORDER -> "乱序返回"
                        app.yejian.english.ai.fake.FakeMode.LEAKY -> "泄题反馈"; app.yejian.english.ai.fake.FakeMode.OFFLINE -> "模拟离线" }
                    YChip(zh, state.senseAi.mode == m) { state.senseAi.mode = m; state.translationAi.mode = m; tick++ } }
            }
        }
    }
}
