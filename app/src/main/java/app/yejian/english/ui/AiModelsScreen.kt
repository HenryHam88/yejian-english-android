package app.yejian.english.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import app.yejian.english.AppState
import app.yejian.english.ai.config.*
import app.yejian.english.ai.web.SearchKind as K
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

/**
 * 「AI 模型」：与 ai-flashcards 的 AI 模型页同一流程——
 * 添加服务商（预设一键填地址）→ 填密钥 → 拉取 / 手动添加模型 → 给每个功能选模型（可跟随通用文本）→ 认识的模型才显示思考强度。
 */
/** 奶油大圆角输入框（18dp）：奶油底、line 边框、聚焦深绿。同包各配置页共用。 */
val YFieldShape = RoundedCornerShape(18.dp)

@Composable
fun yFieldColors(): TextFieldColors {
    val c = LocalYejian.current
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = c.text, unfocusedTextColor = c.text, disabledTextColor = c.text2,
        focusedContainerColor = c.raised, unfocusedContainerColor = c.raised, disabledContainerColor = c.track,
        cursorColor = c.hero, focusedBorderColor = c.hero, unfocusedBorderColor = c.line, disabledBorderColor = c.line,
        focusedLabelColor = c.sage, unfocusedLabelColor = c.text2, disabledLabelColor = c.text2,
        focusedPlaceholderColor = c.text2.copy(alpha = 0.65f), unfocusedPlaceholderColor = c.text2.copy(alpha = 0.65f),
        focusedLeadingIconColor = c.sage, unfocusedLeadingIconColor = c.text2,
        focusedTrailingIconColor = c.text2, unfocusedTrailingIconColor = c.text2,
    )
}

/** 结果提示条：成功 sageSoft、失败 roseSoft（真实结果文案原样传入）。 */
@Composable
fun YResultNote(ok: Boolean, text: String, modifier: Modifier = Modifier) {
    val c = LocalYejian.current
    val shape = RoundedCornerShape(18.dp)
    Row(modifier.fillMaxWidth().clip(shape).background(if (ok) c.sageSoft else c.roseSoft)
        .border(1.dp, (if (ok) c.sage else c.warn).copy(alpha = 0.45f), shape).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top) {
        Icon(if (ok) Icons.Default.CheckCircle else Icons.Default.Warning, null, Modifier.size(17.dp).padding(top = 1.dp), tint = connColor(ok))
        Spacer(Modifier.width(7.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = c.text)
    }
}

@Composable
fun AiModelsScreen(state: AppState, onBack: () -> Unit) {
    val c = LocalYejian.current
    val v by state.aiVersion.collectAsState()
    val book = state.aiBook
    var adding by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<ProviderPreset?>(null) }
    var renaming by remember { mutableStateOf<AiProvider?>(null) }
    var deleting by remember { mutableStateOf<AiProvider?>(null) }
    var managing by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Pair<String, String?>?>(null) } // providerId, modelId(null=新增)
    var picking by remember { mutableStateOf<AiUse?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    val fetching = remember { mutableStateListOf<String>() }
    val providers = remember(v) { book.providers }
    BackHandler(onBack = onBack)

    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconActionButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onClick = onBack)
            Text("AI 模型", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            HelpTooltipIcon("密钥只存在本机 Keystore，不进备份、不进日志。请求体只发标准字段（model、messages 等）；思考强度只在你选过档位、且模型支持时才会发送。", "关于 AI 模型")
        }
        Caption("先添加服务商、填写密钥，再点「拉取模型」。然后给通用文本、视觉、生图各自选一个模型。视觉可以跟随通用文本模型；联网在下方「AI 联网」里设置搜索服务。文档解析（OCR）在 设置 → 文档解析 / OCR。")
        SectionHeader("服务商")
        if (providers.isEmpty()) YCard { EmptyState(Icons.Default.Build, "还没有服务商", "点下面「添加服务商」，选一个预设填好地址，再填写密钥拉取模型。") }
        providers.forEach { p ->
            ProviderCard(state, p, fetching.contains(p.id),
                onRename = { renaming = p }, onDelete = { deleting = p },
                onFetch = { fetching += p.id; state.viewModelScope.launch {
                    val res = ModelCatalog.fetchModels(p.baseUrl, state.providerKey(p.id), p.kind)
                    if (res.success) { book.applyFetched(p.id, res.models); state.saveAiBook() }
                    state.providerFetch[p.id] = res.result; toast = null
                    fetching -= p.id } },
                onManual = { editing = p.id to null }, onManage = { managing = p.id })
            Spacer(Modifier.height(12.dp))
        }
        YButton("添加服务商", Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY, icon = Icons.Default.Add) { adding = true }
        toast?.let { YResultNote(true, it, Modifier.padding(top = 10.dp)) }
        SectionHeader("各功能用的模型")
        AiUse.visible.forEach { u ->
            if (u == AiUse.TTS) { VoiceSummaryRow(state); return@forEach }
            UseRow(state, u, v, onPick = { picking = u })
            if (u == AiUse.TEXT) {
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("deepseek-flash", "deepseek-v4-pro").forEach { m -> YChip(m, book.resolved(AiUse.TEXT).model == m && book.providerById(book.resolved(AiUse.TEXT).providerId)?.isDeepSeek == true) {
                        val p = book.providers.firstOrNull { it.isDeepSeek } ?: book.addPreset(ProviderPreset.of("deepseek"))
                        book.addModel(p.id, m, p.modelNames[m].orEmpty()); book.setAssignment(AiUse.TEXT, ModelChoice(p.id, m)); state.saveAiBook(); toast = "通用文本模型已切换为 " + m } }
                }
                Caption("日常用 deepseek-flash 更省；难题可以切到 deepseek-v4-pro。", Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.height(16.dp))
        }
        WebGroup(state, v, onChange = { state.saveAiBook() })
        SearchServicesSection(state)
        Spacer(Modifier.height(16.dp))
        Spacer(Modifier.height(40.dp))
    }

    if (adding) PresetSheet({ adding = false }) { preset -> adding = false
        if (preset.kind == "custom") naming = preset else { book.addPreset(preset); state.saveAiBook() } }
    naming?.let { preset -> NameDialog("添加服务商", "", { naming = null }) { name -> naming = null; book.addPreset(preset, name = name); state.saveAiBook() } }
    renaming?.let { p -> NameDialog("重命名服务商", p.name, { renaming = null }) { name -> renaming = null; book.renameProvider(p.id, name); state.saveAiBook() } }
    deleting?.let { p -> AlertDialog({ deleting = null }, containerColor = c.surface, shape = RoundedCornerShape(28.dp), titleContentColor = c.text, textContentColor = c.text2, title = { Text("删除这个服务商？") },
        text = { Text("密钥会一起从本机去掉。正在用它的功能会改回跟随通用文本模型。") },
        confirmButton = { TextButton({ deleting = null; state.vault.remove(p.keyRef); book.removeProvider(p.id); state.saveAiBook() }, Modifier.heightIn(min = 48.dp)) { Text("删除", color = c.danger, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton({ deleting = null }, Modifier.heightIn(min = 48.dp)) { Text("取消", color = c.text2) } }) }
    managing?.let { pid -> ModelListSheet(state, pid, v, { managing = null }, onEdit = { m -> editing = pid to m }, onAdd = { editing = pid to null }) }
    editing?.let { (pid, m) -> ModelEditDialog(state, pid, m, { editing = null }) }
    picking?.let { u -> ModelPickerSheet(state, u, { picking = null }) { choice -> picking = null; book.setAssignment(u, choice); state.saveAiBook() } }
}

@Composable
private fun ProviderCard(state: AppState, p: AiProvider, fetching: Boolean, onRename: () -> Unit, onDelete: () -> Unit, onFetch: () -> Unit, onManual: () -> Unit, onManage: () -> Unit) {
    val c = LocalYejian.current
    val preset = ProviderPreset.of(p.kind)
    YCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Default.Build, p.name); Spacer(Modifier.width(12.dp))
            Row(Modifier.weight(1f).clickable(onClick = onRename).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold); Spacer(Modifier.width(6.dp))
                Icon(Icons.Default.Edit, "重命名", Modifier.size(16.dp), tint = c.text2)
            }
            Pill(when { state.providerKey(p.id).isNotBlank() -> "已填密钥"; preset.keyOptional -> "密钥可留空"; else -> "未填密钥" },
                when { state.providerKey(p.id).isNotBlank() -> Tone.STRONG; preset.keyOptional -> Tone.ACCENT; else -> Tone.WARN })
            IconActionButton(Icons.Default.Delete, "删除服务商", tint = c.text2, onClick = onDelete)
        }
        Spacer(Modifier.height(10.dp))
        state.providerTests[p.id]?.let { Box(Modifier.padding(bottom = 8.dp)) { ConnPill(it) } }
        if (p.kind == "custom" || p.baseUrl != preset.baseUrl || preset.baseUrl.isEmpty()) {
            SettingsTextField("接口地址", p.baseUrl, p.id, if (preset.baseUrl.isEmpty()) "https://…/v1" else preset.baseUrl) { state.setProviderBaseUrl(p.id, it) }
        } else Text(p.baseUrl, style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
        KeyField(if (preset.keyOptional) "API 密钥（可留空）" else "API 密钥", state.providerKey(p.id), if (preset.keyOptional) "本地服务通常不用填" else "sk-...", "key-" + p.id) { state.setProviderKey(p.id, it) }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            YButton(if (fetching) "正在拉取…" else "拉取模型", Modifier.weight(1f), kind = ButtonKind.SECONDARY, enabled = !fetching, icon = Icons.Default.Refresh, onClick = onFetch)
            YButton("手动添加", kind = ButtonKind.SECONDARY, icon = Icons.Default.Edit, compact = true, onClick = onManual)
        }
        state.providerFetch[p.id]?.let { f -> YResultNote(f.ok, f.message + (f.latencyMs?.let { " · " + it + " ms" } ?: ""), Modifier.padding(top = 10.dp)) }
        Spacer(Modifier.height(8.dp))
        ConnTestRow("测试连接", state.providerTests[p.id], { r -> if (r == null) state.providerTests.remove(p.id) else state.providerTests[p.id] = r }) { state.testProvider(p.id) }
        if (p.models.isNotEmpty()) Row(Modifier.fillMaxWidth().clickable(onClick = onManage).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("已有 " + p.models.size + " 个模型", style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.weight(1f))
            Pill(p.models.size.toString() + " 个", Tone.ACCENT); Spacer(Modifier.width(8.dp))
            Text("管理模型", style = MaterialTheme.typography.bodySmall, color = c.sage, fontWeight = FontWeight.SemiBold)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = c.text)
        }
    }
}

/** 密钥输入（与 ai-flashcards KeyField 一致）：已保存的密钥以圆点显示，右侧眼睛切换明文；输入即保存，清空即删除。 */
@Composable
fun KeyField(label: String, saved: String, hint: String, key: Any, onSave: (String) -> Unit) {
    val c = LocalYejian.current
    var text by remember(key) { mutableStateOf(saved) }
    var obscure by remember(key) { mutableStateOf(true) }
    OutlinedTextField(text, { text = it; onSave(it) }, label = { Text(label) }, placeholder = { Text(hint) }, singleLine = true,
        visualTransformation = if (obscure) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp), shape = YFieldShape, colors = yFieldColors(),
        trailingIcon = { IconButton({ obscure = !obscure }) { Icon(if (obscure) YIcons.Visibility else YIcons.VisibilityOff, if (obscure) "显示密钥" else "隐藏密钥", Modifier.size(20.dp), tint = c.text2) } })
}

/** 地址等文本设置：输入即保存（ai-flashcards settingsTextField）。 */
@Composable
fun SettingsTextField(label: String, value: String, key: Any, hint: String? = null, onChange: (String) -> Unit) {
    var text by remember(key) { mutableStateOf(value) }
    OutlinedTextField(text, { text = it; onChange(it) }, label = { Text(label) }, placeholder = hint?.let { h -> { Text(h) } }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), shape = YFieldShape, colors = yFieldColors())
}

/** 成功用绿色、失败用红色（暖色调里压低饱和度）。 */
@Composable
fun connColor(ok: Boolean): androidx.compose.ui.graphics.Color {
    val c = LocalYejian.current
    return if (ok) c.sage else c.danger
}

/** 状态胶囊（服务商标题旁）：「连接正常 · 320ms」/「连接失败 · 401」。 */
@Composable
fun ConnPill(r: ConnResult) {
    Pill(r.pill, if (r.ok) Tone.STRONG else Tone.WARN)
}

/** ham 式结果横幅：成功显示模型与用时；失败显示归一化分类（含状态码）、说明、脱敏详情和「复制脱敏诊断」。 */
@Composable
fun ConnResultBanner(r: ConnResult, project: String) {
    val c = LocalYejian.current
    val clip = LocalClipboardManager.current
    val col = connColor(r.ok)
    var copied by remember(r) { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().padding(top = 10.dp).clip(shape).background(if (r.ok) c.sageSoft else c.roseSoft).border(1.dp, col.copy(alpha = 0.45f), shape).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (r.ok) Icons.Default.CheckCircle else Icons.Default.Warning, null, Modifier.size(18.dp), tint = col)
            Spacer(Modifier.width(6.dp))
            Text(if (r.ok) "连接正常" else "测试失败 · " + r.errorLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = col)
        }
        if (r.ok) { Text(r.headline, style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.padding(top = 4.dp)); if (!r.message.startsWith("可以用")) Text(r.message, style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 2.dp)) }
        else {
            Text(r.message + (r.latencyMs?.let { " · " + it + " ms" } ?: ""), style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.padding(top = 4.dp))
            r.detail?.takeIf { d -> !r.message.contains(d) }?.let { d -> Text("详情：" + d, style = MaterialTheme.typography.bodySmall, color = c.text2, maxLines = 4, modifier = Modifier.padding(top = 4.dp)) }
            YButton(if (copied) "已复制" else "复制脱敏诊断", Modifier.padding(top = 8.dp), kind = ButtonKind.SECONDARY, compact = true) {
                clip.setText(AnnotatedString(listOf("页间 AI 测试诊断", "项目：" + project, "模型：" + (r.model ?: "无"), "地址：" + Diagnostics.redact(r.target),
                    "分类：" + (r.errorType?.name ?: "无"), "HTTP：" + (r.httpCode?.toString() ?: "无"), "用时：" + (r.latencyMs?.let { "$it ms" } ?: "无"),
                    "结果：" + Diagnostics.redact(r.message), "详情：" + Diagnostics.redact(r.detail ?: "无")).joinToString("\n"))); copied = true }
        }
    }
}

/** 测试行：带边框按钮（网络图标，测试中转圈），结果横幅直接显示在下方，不弹窗。 */
@Composable
fun ConnTestRow(label: String = "测试连接", resetKey: Any? = null, compact: Boolean = false, run: suspend () -> ConnResult) {
    var res by remember(resetKey) { mutableStateOf<ConnResult?>(null) }
    ConnTestRow(label, res, { res = it }, compact, run)
}

@Composable
fun ConnTestRow(label: String, result: ConnResult?, onResult: (ConnResult?) -> Unit, compact: Boolean = false, run: suspend () -> ConnResult) {
    val c = LocalYejian.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape).background(if (running) c.hero.copy(alpha = 0.72f) else c.hero).border(1.dp, c.hero, shape)
            .clickable(enabled = !running) { running = true; onResult(null)
                scope.launch { val r = runCatching { run() }.getOrElse { ConnTest.network(it) }; onResult(r); running = false } }
            .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (running) CircularProgressIndicator(Modifier.size(16.dp), color = c.onHero, strokeWidth = 2.dp)
            else Icon(YIcons.NetworkCheck, null, Modifier.size(18.dp), tint = c.onHero)
            Spacer(Modifier.width(8.dp))
            Text(if (running) "正在测试…" else label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = c.onHero)
        }
        if (running && label == "测试生图") Text("生图较慢，最多等 3 分钟", style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 6.dp).align(Alignment.CenterHorizontally))
        result?.let { ConnResultBanner(it, label) }
    }
}

@Composable
private fun UseRow(state: AppState, u: AiUse, v: Int, onPick: () -> Unit) {
    val c = LocalYejian.current
    val book = state.aiBook
    val r = remember(v) { book.resolved(u) }
    val provider = book.providerById(r.providerId)
    val shown = provider?.labelOf(r.model) ?: r.model
    val label = if (r.follow) "跟随通用文本模型（" + shown.ifEmpty { "未选" } + "）" else if (r.model.isEmpty()) "还没选模型" else shown
    val spec = if (u == AiUse.IMAGE || u == AiUse.TTS) null else Reasoning.of(r.kind, r.model)
    YCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(when (u) { AiUse.TEXT -> Icons.Default.Edit; AiUse.TRANSLATE_CHECK -> Icons.Default.CheckCircle; AiUse.VISION -> Icons.Default.Search; AiUse.IMAGE -> Icons.Default.Star; else -> Icons.Default.Share }, u.title)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(u.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(u.intro, style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 2.dp))
            }
            Pill(if (r.model.isNotEmpty()) "已选模型" else "未选模型", if (r.model.isNotEmpty()) Tone.STRONG else Tone.ACCENT)
        }
        Spacer(Modifier.height(12.dp))
        YCard(onClick = onPick, padding = 12.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    if (!r.follow && provider != null && r.model.isNotEmpty()) Text(provider.name, style = MaterialTheme.typography.bodySmall, color = c.text2)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2)
            }
        }
        if (!r.follow && provider != null && spec != null) {
            Text("思考强度", style = MaterialTheme.typography.labelMedium, color = c.text2, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
            val stored = book.reasoningOf(u)
            val current = if (stored != null && spec.levels.any { it.id == stored }) stored else spec.defaultId
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                spec.levels.forEach { l -> YChip(l.label, current == l.id) { book.setReasoning(u, provider.id, r.model, l.id); state.saveAiBook() } }
            }
        }
        if (r.follow && spec != null) Caption("思考强度跟随通用文本模型的设置。", Modifier.padding(top = 8.dp))
        if (provider != null && r.model.isNotEmpty()) {
            var open by remember { mutableStateOf(false) }
            val n = book.concurrencyOf(provider.id, r.model)
            Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(Radii.control)).background(c.raised).border(1.dp, c.line, RoundedCornerShape(Radii.control)).clickable { open = !open }.heightIn(min = 52.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("并发", style = MaterialTheme.typography.bodyMedium, color = c.text2); Spacer(Modifier.width(10.dp))
                Text(n.toString(), style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif), fontWeight = FontWeight.Bold, color = c.text)
                Text(if (r.follow) "  与通用文本模型共用" else "  1–1000", style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.weight(1f))
                Text(if (open) "收起" else "调整", style = MaterialTheme.typography.bodyMedium, color = c.sage, fontWeight = FontWeight.SemiBold)
            }
            if (open) Box(Modifier.padding(top = 8.dp)) { ConcurrencyEditor(n) { book.setConcurrency(provider.id, r.model, it); state.saveAiBook() } }
        }
        if (u == AiUse.TTS && provider != null) TtsVoicePicker(state, r.kind, r.baseUrl)
        UseTest(state, u, r.model)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PresetSheet(onDismiss: () -> Unit, onPick: (ProviderPreset) -> Unit) {
    val c = LocalYejian.current
    ModalBottomSheet(onDismiss, containerColor = c.surface, shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState())) {
            SheetTitle("添加服务商", "点一下就会填好接口地址，然后只要填写密钥、拉取模型。")
            ProviderPreset.all.forEach { p ->
                Row(Modifier.fillMaxWidth().clickable { onPick(p) }.heightIn(min = 60.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Default.Build, p.name, size = 40.dp); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) { Text(p.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        Text(if (p.kind == "custom") "自己填写接口地址" else p.baseUrl, style = MaterialTheme.typography.bodySmall, color = c.text2) }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2)
                }
                GroupDivider()
            }
        }
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    val c = LocalYejian.current
    var name by remember { mutableStateOf(initial) }
    AlertDialog(onDismiss, containerColor = c.surface, shape = RoundedCornerShape(28.dp), titleContentColor = c.text, textContentColor = c.text2, title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, label = { Text("名称") }, placeholder = { Text("例如 火山引擎、公司接口") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = YFieldShape, colors = yFieldColors()) },
        confirmButton = { TextButton({ onOk(name) }, Modifier.heightIn(min = 48.dp), enabled = name.isNotBlank()) { Text(if (initial.isEmpty()) "添加" else "保存", color = c.sage, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton(onDismiss, Modifier.heightIn(min = 48.dp)) { Text("取消", color = c.text2) } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelListSheet(state: AppState, providerId: String, v: Int, onDismiss: () -> Unit, onEdit: (String) -> Unit, onAdd: () -> Unit) {
    val c = LocalYejian.current
    val p = remember(v) { state.aiBook.providerById(providerId) } ?: return
    var q by remember { mutableStateOf("") }
    val key = q.trim().lowercase()
    val list = p.models.filter { key.isEmpty() || it.lowercase().contains(key) || p.labelOf(it).lowercase().contains(key) }
    ModalBottomSheet(onDismiss, containerColor = c.surface, shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            SheetTitle(p.name + " 的模型", "点一个模型可以起名字、测试能不能用，或者删掉。")
            if (p.models.size > 8) OutlinedTextField(q, { q = it }, placeholder = { Text("搜索模型") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), shape = YFieldShape, colors = yFieldColors())
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                items(list) { m ->
                    Row(Modifier.fillMaxWidth().clickable { onEdit(m) }.heightIn(min = 56.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(Icons.Default.Star, m, size = 38.dp); Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) { Text(p.labelOf(m), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            if (p.labelOf(m) != m) Text(m, style = MaterialTheme.typography.bodySmall, color = c.text2) }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2)
                    }
                    GroupDivider()
                }
            }
            if (list.isEmpty()) EmptyState(Icons.Default.Search, "没有找到。", "换个关键词试试，或点下面「添加模型」手动添加。")
            Spacer(Modifier.height(8.dp))
            YButton("添加模型", Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY, icon = Icons.Default.Add, onClick = onAdd)
        }
    }
}

@Composable
private fun ModelEditDialog(state: AppState, providerId: String, modelId: String?, onDismiss: () -> Unit) {
    val c = LocalYejian.current
    val p = state.aiBook.providerById(providerId) ?: return
    var id by remember { mutableStateOf(modelId.orEmpty()) }
    var nick by remember { mutableStateOf(modelId?.let { p.modelNames[it] }.orEmpty()) }
    AlertDialog(onDismiss, containerColor = c.surface, shape = RoundedCornerShape(28.dp), titleContentColor = c.text, textContentColor = c.text2, title = { Text(if (modelId == null) "添加模型" else "编辑模型") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(id, { id = it }, label = { Text("模型 ID") }, placeholder = { Text("例如 deepseek-flash") }, singleLine = true, enabled = modelId == null, modifier = Modifier.fillMaxWidth(), shape = YFieldShape, colors = yFieldColors())
            OutlinedTextField(nick, { nick = it }, label = { Text("昵称（可不填）") }, placeholder = { Text("例如 我的 DeepSeek") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = YFieldShape, colors = yFieldColors())
            if (id.isNotBlank()) ConnTestRow("测试能不能用", resetKey = id) { state.testModel(providerId, id.trim()) }
            if (id.isNotBlank()) { var cc by remember(id) { mutableStateOf(state.aiBook.concurrencyOf(providerId, id.trim())) }
                ConcurrencyEditor(cc) { cc = it; state.aiBook.setConcurrency(providerId, id.trim(), it); state.saveAiBook() } }
            if (modelId != null) YButton("删除这个模型", Modifier.fillMaxWidth(), kind = ButtonKind.DESTRUCTIVE, icon = Icons.Default.Delete) { state.aiBook.removeModel(providerId, modelId); state.saveAiBook(); onDismiss() }
        } },
        confirmButton = { TextButton({ state.aiBook.addModel(providerId, id, nick); state.saveAiBook(); onDismiss() }, Modifier.heightIn(min = 48.dp), enabled = id.isNotBlank()) { Text(if (modelId == null) "添加" else "保存", color = c.sage, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton(onDismiss, Modifier.heightIn(min = 48.dp)) { Text("取消", color = c.text2) } })
}

/** 选一个已拉取（或手动添加）的模型，按服务商分组。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(state: AppState, u: AiUse, onDismiss: () -> Unit, onPick: (ModelChoice) -> Unit) {
    val c = LocalYejian.current
    val groups = state.aiBook.providers.filter { it.models.isNotEmpty() }
    ModalBottomSheet(onDismiss, containerColor = c.surface, shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)) {
        LazyColumn(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            item { SheetTitle("选择模型 · " + u.title, if (groups.isEmpty()) "请先在上面的服务商里拉取或手动添加模型。" else "只显示已经拉取或手动添加过的模型。") }
            if (u.canFollow) item { Row(Modifier.fillMaxWidth().clickable { onPick(ModelChoice()) }.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Default.Refresh, "跟随通用文本模型", size = 38.dp); Spacer(Modifier.width(11.dp))
                Text("跟随通用文本模型", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }; GroupDivider() }
            groups.forEach { p ->
                item { SectionHeader(p.name) }
                items(p.models) { m ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(ModelChoice(p.id, m)) }.heightIn(min = 56.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(Icons.Default.Star, m, size = 38.dp); Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) { Text(p.labelOf(m), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            if (p.labelOf(m) != m) Text(m, style = MaterialTheme.typography.bodySmall, color = c.text2) }
                        val cur = state.aiBook.assignment(u)
                        if (cur.providerId == p.id && cur.modelId == m) Pill("当前", Tone.STRONG)
                    }
                    GroupDivider()
                }
            }
        }
    }
}


/** AI 联网：与 ai-flashcards 的 AI 联网块一致——总开关、深度 / 联网搜索两张模式卡、联网模型选择卡。 */
@Composable
private fun WebGroup(state: AppState, v: Int, onChange: () -> Unit) {
    val c = LocalYejian.current
    val book = state.aiBook
    val on = remember(v) { book.data.webSearch }
    val mode = remember(v) { book.webMode }
    @Composable fun modeCard(m: String, title: String, sub: String, modifier: Modifier) {
        val sel = on && mode == m
        Column(modifier.heightIn(min = 68.dp).clip(RoundedCornerShape(22.dp)).background(if (sel) c.hero else c.surface).border(1.dp, if (sel) c.hero else c.line, RoundedCornerShape(22.dp)).clickable(enabled = on) { book.setWebMode(m); onChange() }.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(title, fontWeight = FontWeight.Bold, color = if (sel) c.onHero else c.text)
            Text(sub, style = MaterialTheme.typography.labelSmall, color = if (sel) c.heroMuted else c.text2)
        }
    }
    SettingsGroup("AI 联网") {
        SettingsRow("AI 联网搜索", "点词补义、AI 伴读和讲解会在需要时上网查资料；离线查词和复习不联网。", Icons.Default.Share,
            trailing = { Switch(on, { book.setWebSearch(it); onChange() }, colors = ySwitchColors()) })
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        modeCard("deep", "深度搜索", "更准，较慢", Modifier.weight(1f)); modeCard("normal", "联网搜索", "更快、更省", Modifier.weight(1f))
    }
    Caption("深度搜索：边思考边搜索、打开网页核对，回答更准，等得久一些，用的 Token 也更多。\n联网搜索：需要时搜索一下再回答，更快、更省。\n搜到的内容按模型 Token 计费。", Modifier.padding(top = 8.dp, start = 6.dp))
}

/** 用途卡片里的「测试连接」：直接测这个用途实际会用的模型（生图走 images/generations），结果显示在卡片里。 */
@Composable
private fun UseTest(state: AppState, u: AiUse, model: String) {
    if (model.isEmpty()) return
    val shown = state.useTests[u.name]?.takeIf { it.model == null || it.model == model }
    Spacer(Modifier.height(10.dp))
    ConnTestRow(if (u == AiUse.IMAGE) "测试生图" else if (u == AiUse.TTS) "测试语音" else "测试连接", shown, { r -> if (r == null) state.useTests.remove(u.name) else state.useTests[u.name] = r }, compact = true) {
        state.testUse(u, if (u == AiUse.VISION) TestAssets.redTrianglePngBase64 else null)
    }
}


/** 搜索服务链 + 网页读取（ham「设置 → 联网搜索」同款）：启停、上移 / 下移、删除、密钥、自定义接口映射、联网模型、直接测试。 */
@Composable
private fun SearchServicesSection(state: AppState) {
    val c = LocalYejian.current
    var v by remember { mutableIntStateOf(0) }
    val list = remember(v) { state.aiBook.data.searchServices }
    var adding by remember { mutableStateOf(false) }
    val fetchRes by state.fetchTest.collectAsState()
    fun save(l: List<app.yejian.english.ai.web.SearchService>) { state.setSearchServices(l); v++ }
    fun upd(id: String, f: (app.yejian.english.ai.web.SearchService) -> app.yejian.english.ai.web.SearchService) { state.updateSearchService(id, f); v++ }
    SectionHeader("搜索服务")
    Caption("从上到下依次尝试；某个服务失败、被限流或没有结果时自动换下一个。用开关停用，用箭头调整顺序。", Modifier.padding(start = 4.dp, top = 2.dp, bottom = 4.dp))
    val chain = remember(v, state.aiVersion.collectAsState().value) { state.searchChain().map { it.first.label } }
    if (chain.isEmpty()) YResultNote(false, "当前没有可用的搜索服务：联网时只能读取网页链接。请填写密钥并启用至少一个服务。", Modifier.padding(bottom = 10.dp))
    else YResultNote(true, "当前搜索顺序：" + chain.joinToString(" → "), Modifier.padding(bottom = 10.dp))
    list.forEachIndexed { i, svc -> SearchServiceCard(state, svc, i, list.size,
        onMove = { d -> save(list.toMutableList().also { l -> l.add(i + d, l.removeAt(i)) }) },
        onDelete = { state.setSearchKey(svc.id, ""); save(list.filter { it.id != svc.id }) },
        onUpdate = { f -> upd(svc.id, f) }); Spacer(Modifier.height(10.dp)) }
    YButton("添加搜索服务", Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY, icon = Icons.Default.Add) { adding = true }
    Spacer(Modifier.height(12.dp))
    YCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Default.Share, "网页读取", size = 40.dp); Spacer(Modifier.width(11.dp))
            Text("网页读取", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        fetchRes?.let { Box(Modifier.padding(top = 4.dp)) { ConnPill(it) } }
        Text("在本机直接抓取网页正文，不另外收费；需要脚本渲染或抓取失败的网页，有 DeepSeek 搜索服务时会改用它的抓取接口。出于安全考虑，不会抓取本机或局域网地址。点词补义的深度搜索和「导入文章 → 网页链接」都用它。", style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
        ConnTestRow("测试网页抓取", fetchRes, { state.fetchTest.value = it }) { state.testFetch() }
    }
    if (adding) AddSearchSheet({ adding = false }) { k ->
        val id = k.name + if (list.any { it.id == k.name }) "-" + (list.count { it.kind == k.name } + 1) else ""
        val textP = state.aiBook.resolved(AiUse.TEXT)
        save(list + app.yejian.english.ai.web.SearchService(id, k.name, custom = if (k == app.yejian.english.ai.web.SearchKind.custom) app.yejian.english.ai.web.CustomApi() else null,
            providerId = if (k == app.yejian.english.ai.web.SearchKind.model) textP.providerId.orEmpty() else ""))
        adding = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchServiceCard(state: AppState, svc: app.yejian.english.ai.web.SearchService, i: Int, n: Int, onMove: (Int) -> Unit, onDelete: () -> Unit,
                              onUpdate: ((app.yejian.english.ai.web.SearchService) -> app.yejian.english.ai.web.SearchService) -> Unit) {
    val c = LocalYejian.current
    var mapping by remember { mutableStateOf(false) }
    YCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Default.Search, svc.label, size = 40.dp); Spacer(Modifier.width(11.dp))
            Text(svc.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (i > 0) IconActionButton(Icons.Default.KeyboardArrowUp, "上移", tint = c.text2) { onMove(-1) }
            if (i < n - 1) IconActionButton(Icons.Default.KeyboardArrowDown, "下移", tint = c.text2) { onMove(1) }
            IconActionButton(Icons.Default.Delete, "删除", tint = c.text2, onClick = onDelete)
            Switch(svc.enabled, { on -> onUpdate { it.copy(enabled = on) } }, colors = ySwitchColors())
        }
        state.searchTests[svc.id]?.let { Box(Modifier.padding(bottom = 6.dp)) { ConnPill(it) } }
        Text(svc.k.desc, style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
        if (svc.k == K.custom || svc.k == K.model) SettingsTextField("名称（可选）", svc.name, "name-" + svc.id, "多个同类服务时用来区分") { t -> onUpdate { it.copy(name = t) } }
        when (svc.k) {
            K.model -> {
                Text("模型来源", style = MaterialTheme.typography.labelMedium, color = c.text2, modifier = Modifier.padding(bottom = 6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YChip("已添加的服务商", svc.providerId.isNotEmpty()) { onUpdate { it.copy(providerId = state.aiBook.providers.firstOrNull()?.id.orEmpty().ifEmpty { "_" }) } }
                    YChip("自定义地址", svc.providerId.isEmpty()) { onUpdate { it.copy(providerId = "", modelId = "") } }
                }
                Spacer(Modifier.height(8.dp))
                if (svc.providerId.isNotEmpty()) {
                    Text("模型（密钥沿用该服务商的）", style = MaterialTheme.typography.labelMedium, color = c.text2, modifier = Modifier.padding(bottom = 6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.aiBook.providers.forEach { p -> p.models.forEach { m -> YChip(p.name + " · " + p.labelOf(m), svc.providerId == p.id && svc.modelId == m) { onUpdate { it.copy(providerId = p.id, modelId = m) } } } }
                    }
                    if (state.aiBook.providers.all { it.models.isEmpty() }) Caption("先在上方添加服务商并拉取模型。")
                } else {
                    SettingsTextField("接口地址", svc.baseUrl, "base-" + svc.id, "例如 https://api.perplexity.ai") { t -> onUpdate { it.copy(baseUrl = t.trim()) } }
                    Caption("到 /v1 为止即可（会自动拼上 /chat/completions；也可直接粘贴完整地址）。", Modifier.padding(bottom = 6.dp))
                    KeyField("API 密钥", state.searchKey(svc.id), "粘贴密钥", "skey-" + svc.id) { state.setSearchKey(svc.id, it) }
                    PullRow("拉取模型", "点「拉取」读取 /models 模型列表后选择，也可以直接填写模型名。") { state.pullSearchModels(svc.id) }
                    if (svc.availModels.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                        svc.availModels.forEach { m -> YChip(m, svc.modelId == m) { onUpdate { it.copy(modelId = m) } } } }
                    SettingsTextField("模型", svc.modelId, "mid-" + svc.id + svc.modelId.hashCode(), "例如 sonar / qwen-plus") { t -> onUpdate { it.copy(modelId = t.trim()) } }
                }
                Spacer(Modifier.height(8.dp))
                SettingsTextField("额外请求参数（JSON，可选）", svc.extraBody, "extra-" + svc.id + svc.extraBody.length / 1000, "{\"enable_search\":true}") { t -> onUpdate { it.copy(extraBody = t) } }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YChip("填入通义千问", svc.extraBody.contains("enable_search")) { onUpdate { it.copy(extraBody = "{\"enable_search\":true}") } }
                    YChip("填入 Perplexity", svc.extraBody.contains("search_context_size")) { onUpdate { it.copy(extraBody = "{\"web_search_options\":{\"search_context_size\":\"low\"}}") } }
                }
            }
            K.custom -> {
                val cfg = svc.custom ?: app.yejian.english.ai.web.CustomApi()
                fun setCfg(f: (app.yejian.english.ai.web.CustomApi) -> app.yejian.english.ai.web.CustomApi) = onUpdate { it.copy(custom = f(it.custom ?: app.yejian.english.ai.web.CustomApi())) }
                SettingsTextField("接口地址", svc.baseUrl, "base-" + svc.id, "例如 https://api.example.com/v1/search") { t -> onUpdate { it.copy(baseUrl = t.trim()) } }
                Text("密钥放在", style = MaterialTheme.typography.labelMedium, color = c.text2, modifier = Modifier.padding(bottom = 6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("none" to "不需要密钥", "bearer" to "请求头 Authorization: Bearer", "header" to "自定义请求头", "query" to "查询参数").forEach { (k, l) -> YChip(l, cfg.keyIn == k) { setCfg { it.copy(keyIn = k) } } }
                }
                if (cfg.keyIn != "none") KeyField("API 密钥", state.searchKey(svc.id), "粘贴密钥", "skey-" + svc.id) { state.setSearchKey(svc.id, it) }
                if (cfg.keyIn == "header" || cfg.keyIn == "query") SettingsTextField(if (cfg.keyIn == "header") "请求头名称" else "参数名", cfg.keyName, "kn-" + svc.id, if (cfg.keyIn == "header") "X-API-KEY" else "api_key") { t -> setCfg { it.copy(keyName = t) } }
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).heightIn(min = 52.dp).clip(RoundedCornerShape(Radii.control)).background(c.raised).border(1.dp, c.line, RoundedCornerShape(Radii.control)).clickable { mapping = !mapping }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Settings, null, Modifier.size(18.dp), tint = c.text2); Spacer(Modifier.width(8.dp))
                    Text("请求与结果映射", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Icon(if (mapping) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, tint = c.text2)
                }
                if (mapping) {
                    Text("请求方式", style = MaterialTheme.typography.labelMedium, color = c.text2, modifier = Modifier.padding(bottom = 6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("GET", "POST").forEach { m -> YChip(m, cfg.method.uppercase() == m) { setCfg { it.copy(method = m) } } } }
                    Spacer(Modifier.height(8.dp))
                    if (cfg.method.uppercase() == "GET") {
                        SettingsTextField("查询词参数名", cfg.queryParam, "qp-" + svc.id, "q") { t -> setCfg { it.copy(queryParam = t) } }
                        SettingsTextField("数量参数名（可选）", cfg.countParam, "cp-" + svc.id, "例如 count / num") { t -> setCfg { it.copy(countParam = t) } }
                    } else SettingsTextField("请求体模板（JSON）", cfg.bodyTemplate, "bt-" + svc.id, "{\"q\":\"{query}\",\"num\":{count}}") { t -> setCfg { it.copy(bodyTemplate = t) } }
                    OutlinedTextField(cfg.headers, { t -> setCfg { it.copy(headers = t) } }, label = { Text("额外请求头（可选）") }, placeholder = { Text("每行一个，格式「名称: 值」。") }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), shape = YFieldShape, colors = yFieldColors())
                    Caption("结果映射：用 JSON 路径指出返回内容里各字段的位置，如 data.items[0].title。根本身是数组时「结果数组」填 $。字段可用 | 写备选，如 snippet|description。", Modifier.padding(bottom = 6.dp))
                    SettingsTextField("结果数组", cfg.results, "mr-" + svc.id, "results") { t -> setCfg { it.copy(results = t) } }
                    SettingsTextField("标题", cfg.title, "mt-" + svc.id, "title") { t -> setCfg { it.copy(title = t) } }
                    SettingsTextField("网址", cfg.url, "mu-" + svc.id, "url") { t -> setCfg { it.copy(url = t) } }
                    SettingsTextField("摘要（可选）", cfg.snippet, "ms-" + svc.id, "snippet|description") { t -> setCfg { it.copy(snippet = t) } }
                    SettingsTextField("正文片段（可选）", cfg.content, "mc-" + svc.id, "content") { t -> setCfg { it.copy(content = t) } }
                }
            }
            else -> {
                val keyLabel = when { svc.k == K.deepseek -> "API 密钥（留空用服务商密钥）"; !svc.k.needsKey -> "API 密钥（可选）"; else -> "API 密钥" }
                KeyField(keyLabel, state.searchKey(svc.id), "在 " + svc.k.site + " 获取", "skey-" + svc.id) { state.setSearchKey(svc.id, it) }
                if (svc.k.hasCx) SettingsTextField("搜索引擎 ID（cx）", svc.cx, "cx-" + svc.id, "例如 0123456789abcdef0") { t -> onUpdate { it.copy(cx = t.trim()) } }
                if (svc.k.hasBase) SettingsTextField(if (svc.k == K.searxng) "站点地址" else "接口地址（可留空，默认官方）", svc.baseUrl, "base-" + svc.id,
                    if (svc.k == K.searxng) "例如 https://searx.example.com" else app.yejian.english.ai.web.WebTools.DEFAULT_DEEPSEEK_TOOLS_BASE) { t -> onUpdate { it.copy(baseUrl = t.trim()) } }
                if (svc.k == K.searxng) {
                    PullRow("拉取引擎与分类", "点「拉取」从站点读取可用的引擎与分类，勾选要使用的；都不勾选时使用站点默认。") { state.pullSearxng(svc.id) }
                    if (svc.availCategories.isNotEmpty()) { Text("分类（已选 " + svc.categories.size + "）", style = MaterialTheme.typography.labelMedium, color = c.text2, modifier = Modifier.padding(bottom = 6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                            svc.availCategories.forEach { x -> YChip(x, x in svc.categories) { onUpdate { it.copy(categories = if (x in it.categories) it.categories - x else it.categories + x) } } } } }
                    if (svc.availEngines.isNotEmpty()) { Text("引擎（已选 " + svc.engines.size + "）", style = MaterialTheme.typography.labelMedium, color = c.text2, modifier = Modifier.padding(bottom = 6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                            svc.availEngines.forEach { x -> YChip(x, x in svc.engines) { onUpdate { it.copy(engines = if (x in it.engines) it.engines - x else it.engines + x) } } } } }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        ConnTestRow(if (svc.k == K.deepseek) "测试搜索和抓取" else "测试搜索", state.searchTests[svc.id], { r -> if (r == null) state.searchTests.remove(svc.id) else state.searchTests[svc.id] = r }) { state.testSearch(svc.id) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddSearchSheet(onDismiss: () -> Unit, onPick: (app.yejian.english.ai.web.SearchKind) -> Unit) {
    val c = LocalYejian.current
    ModalBottomSheet(onDismiss, containerColor = c.surface, shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
            SheetTitle("添加搜索服务")
            app.yejian.english.ai.web.SearchKind.entries.forEach { k -> Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable { onPick(k) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Default.Search, k.label, size = 40.dp); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) { Text(k.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold); Text(k.desc, style = MaterialTheme.typography.bodySmall, color = c.text2) }
                Icon(Icons.Default.Add, null, tint = c.sage) }; GroupDivider() }
        }
    }
}


/** 「拉取」行：带边框按钮 + 转圈 + 结果一句话（ham SearXNG / 联网模型的「拉取」）。 */
@Composable
private fun PullRow(label: String, hint: String, run: suspend () -> String) {
    val c = LocalYejian.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    Caption(hint, Modifier.padding(bottom = 6.dp))
    YButton(if (busy) "正在读取…" else label, Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY, enabled = !busy, icon = Icons.Default.Refresh) {
        busy = true; msg = null; scope.launch { msg = run(); busy = false } }
    msg?.let { m -> YResultNote(!m.startsWith("拉取失败"), m, Modifier.padding(top = 8.dp, bottom = 8.dp)) } ?: Spacer(Modifier.height(8.dp))
}


/** 并发数编辑：数字输入（夹到 1–1000）+ 常用档位 + 说明。每个模型单独一份。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConcurrencyEditor(value: Int, title: String = "并发数（1–1000）", onChange: (Int) -> Unit) {
    val c = LocalYejian.current
    var text by remember(value) { mutableStateOf(value.toString()) }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(value.toString(), style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Serif), fontWeight = FontWeight.Bold, color = c.text)
            Spacer(Modifier.width(10.dp))
            OutlinedTextField(text, { s -> text = s.filter { it.isDigit() }.take(5); app.yejian.english.ai.Concurrency.parse(text)?.let { if (it != value) onChange(it) } },
                Modifier.width(104.dp), singleLine = true, shape = YFieldShape, colors = yFieldColors(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                textStyle = MaterialTheme.typography.bodyLarge.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Serif))
        }
        Slider(value.coerceIn(1, 1000).toFloat(), { val n = it.toInt().coerceIn(1, 1000); text = n.toString(); if (n != value) onChange(n) },
            valueRange = 1f..1000f, colors = ySliderColors(), modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        FlowRow(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            app.yejian.english.ai.Concurrency.PRESETS.forEach { n -> YChip(n.toString(), value == n) { text = n.toString(); onChange(n) } }
        }
        Text(app.yejian.english.ai.Concurrency.HINT, style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 6.dp))
    }
}

/** 「语音」用途：DeepSeek 选 stella / tide；其他服务商填音色名（模型在上面选）。 */
@Composable
private fun TtsVoicePicker(state: AppState, kind: String, baseUrl: String) {
    val c = LocalYejian.current
    val prefs by state.ttsPrefs.collectAsState()
    if (app.yejian.english.ai.TtsRequest.isDeepSeek(kind, baseUrl)) {
        Text("音色", style = MaterialTheme.typography.labelMedium, color = c.text2, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            app.yejian.english.ai.TtsRequest.DEEPSEEK_VOICES.forEach { (id, label) -> YChip(label, prefs.deepseekVoice == id) { state.setTtsPrefs(prefs.copy(deepseekVoice = id)) } }
        }
        Caption("DeepSeek 语音不支持调语速。", Modifier.padding(top = 6.dp))
    } else {
        Text("音色", style = MaterialTheme.typography.labelMedium, color = c.text2, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
        var v by remember(prefs.openAiVoice) { mutableStateOf(prefs.openAiVoice) }
        OutlinedTextField(v, { v = it.take(40); state.setTtsPrefs(prefs.copy(openAiVoice = it.trim())) }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("alloy") }, shape = YFieldShape, colors = yFieldColors())
        Caption("OpenAI 兼容接口 /audio/speech，模型和音色都可以改。", Modifier.padding(top = 6.dp))
    }
}


/** v1.0.22：语音只在「设置 → 语音」里设置；这里只显示当前选择并跳转过去。 */
@Composable
private fun VoiceSummaryRow(state: AppState) {
    val prefs by state.ttsPrefs.collectAsState()
    val sel = prefs.ttsServices.firstOrNull { it.id == prefs.ttsServiceId }
    val summary = if (prefs.service == "system" || sel == null) "系统朗读" else sel.name + (if (sel.deepseek) " · " + (if (prefs.deepseekVoice == "tide") "Tide" else "Stella") else " · " + sel.model)
    Spacer(Modifier.height(12.dp))
    SettingsGroup("语音") {
        SettingsRow("朗读与识别", summary + " · 在「设置 → 语音」里设置", Icons.Default.PlayArrow, onClick = { state.goVoiceSettings.value = true })
    }
}
