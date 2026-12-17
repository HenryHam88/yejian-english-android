package app.yejian.english.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.AppState
import app.yejian.english.ai.config.AiConfigBackup
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 导出结果（文件名 + 写入了几个 Key）。 */
data class ExportDone(val fileName: String, val keyCount: Int)
/** 导入结果。 */
data class ImportDone(val providers: Int, val keysImported: Int, val keysKept: Int, val failedKeys: List<String>)

private val PLATFORM_LABELS = mapOf("windows" to "Windows", "macos" to "macOS", "linux" to "Linux", "android" to "安卓", "server" to "自托管服务器")
private const val APP_NAME = "页间"

internal fun backupFileName(date: java.time.LocalDate = java.time.LocalDate.now()): String =
    APP_NAME + "-AI配置-" + date.toString().replace("-", "") + ".json"

private fun formatTime(iso: String): String = runCatching {
    java.time.Instant.parse(iso).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("yyyy/M/d HH:mm:ss"))
}.getOrDefault(iso)

/** 设置 → 数据 → 配置备份。照 ham 的「配置备份」：导出全部 AI 配置 / 导入配置。 */
@Composable
fun ConfigBackupPage(state: AppState, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportOpen by remember { mutableStateOf(false) }
    var exportBusy by remember { mutableStateOf(false) }
    var exportError by remember { mutableStateOf<String?>(null) }
    var exportDone by remember { mutableStateOf<ExportDone?>(null) }
    var pendingText by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var pickError by remember { mutableStateOf<String?>(null) }
    var plan by remember { mutableStateOf<Triple<String, AiConfigBackup.Plan, AiConfigBackup.Preview>?>(null) }
    var importBusy by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }
    var importDone by remember { mutableStateOf<ImportDone?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val fileName = remember { backupFileName() }

    val creator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        val p = pendingText; pendingText = null
        if (uri == null || p == null) { exportBusy = false; if (p != null) note = "已取消导出"; return@rememberLauncherForActivityResult }
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(p.first.toByteArray()) } } }
            exportBusy = false
            r.onSuccess { exportDone = ExportDone(uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: fileName, p.second) }
                .onFailure { exportError = "保存失败：" + (it.message ?: it.javaClass.simpleName) }
        }
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) { note = "已取消导入"; return@rememberLauncherForActivityResult }
        pickError = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching {
                val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                if (bytes.size > 20 * 1024 * 1024) throw AiConfigBackup.BackupError("corrupt", "文件太大，不是有效的 AI 配置备份")
                val pl = AiConfigBackup.parse(String(bytes))
                Triple(uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "备份文件", pl, AiConfigBackup.preview(pl, state.aiSnapshot()))
            } }
            r.onSuccess { importError = null; importDone = null; plan = it }.onFailure { pickError = it.message ?: "无法读取这个文件" }
        }
    }

    SubPage("配置备份", onBack, "把全部 AI 配置（模型服务商与 Key、各功能用的模型、并发数、联网搜索、文档解析 / OCR、提示词）导出成一个文件，换手机时一键导入。不包含文章、生词、卡片、游戏记录等学习数据。") {
        Caption("把全部 AI 配置（模型服务商与 Key、各功能用的模型、并发数、联网搜索、OCR、提示词）导出成一个文件，换手机时一键导入。不包含学习数据。", Modifier.padding(top = 4.dp, bottom = 4.dp))
        SettingsGroup("导出与导入") {
            SettingsRow("导出全部 AI 配置", "生成 " + APP_NAME + "-AI配置-日期.json；API Key 默认用密码加密。", Icons.Default.Share, onClick = { exportError = null; exportDone = null; exportOpen = true })
            GroupDivider()
            SettingsRow("导入配置", "选择备份文件，预览后选择合并或全部替换；导入前自动备份现有配置。", Icons.Default.Lock, onClick = { opener.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*")) })
        }
        pickError?.let { Spacer(Modifier.height(10.dp)); ErrorNote(it) }
        note?.let { YResultNote(true, it, Modifier.padding(top = 10.dp)) }
    }

    if (exportOpen) ExportConfigDialog(AiConfigBackup.summary(state.aiSnapshot()), busy = exportBusy, error = exportError, done = exportDone,
        onDismiss = { if (!exportBusy) exportOpen = false },
        onExport = { pw ->
            exportError = null; exportBusy = true
            scope.launch {
                val r = withContext(Dispatchers.Default) { runCatching { AiConfigBackup.build(state.aiSnapshot(), pw, app.yejian.english.BuildConfig.VERSION_NAME) } }
                r.onSuccess { b -> pendingText = b.text to b.keyCount; creator.launch(fileName) }.onFailure { exportBusy = false; exportError = it.message }
            }
        })
    plan?.let { (name, pl, pv) ->
        ImportConfigDialog(name, pv, busy = importBusy, error = importError, done = importDone,
            onDismiss = { if (!importBusy) { plan = null; importDone = null; importError = null } },
            onImport = { replace, pw ->
                importError = null; importBusy = true
                scope.launch {
                    val r = withContext(Dispatchers.Default) { runCatching { AiConfigBackup.apply(pl, state.aiSnapshot(), replace, pw) } }
                    r.mapCatching { a -> state.applyAiImport(a); a }
                        .onSuccess { a -> importDone = ImportDone(a.providers, a.keysImported, a.keysKept, a.failedKeys) }
                        .onFailure { importError = it.message }
                    importBusy = false
                }
            })
    }
}

@Composable
private fun ErrorNote(message: String) {
    val c = LocalYejian.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.roseSoft).border(1.dp, c.warn.copy(alpha = 0.45f), RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Icon(Icons.Default.Warning, null, tint = c.warn, modifier = Modifier.size(17.dp).padding(top = 2.dp)); Spacer(Modifier.width(8.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = c.text)
    }
}

@Composable
private fun CheckLine(text: String, detail: String? = null) {
    val c = LocalYejian.current
    Row(Modifier.padding(vertical = 2.dp)) {
        Icon(Icons.Default.Check, null, tint = c.sage, modifier = Modifier.size(16.dp).padding(top = 3.dp)); Spacer(Modifier.width(6.dp))
        Text(text + (detail?.let { "（" + it + "）" } ?: ""), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SecretField(label: String, value: String, placeholder: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, placeholder = { Text(placeholder) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), shape = YFieldShape, colors = yFieldColors())
}

@Composable
private fun DialogButtons(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), content = content)

/** 导出对话框（ham ExportDialog）。onExport(null) = 不导出 API Key。 */
@Composable
fun ExportConfigDialog(summary: AiConfigBackup.Summary, busy: Boolean, error: String?, done: ExportDone?, onDismiss: () -> Unit, inline: Boolean = false, onExport: (String?) -> Unit) {
    val c = LocalYejian.current
    val min = AiConfigBackup.MIN_PASSWORD
    var skipKeys by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val mismatch = !skipKeys && confirm.isNotEmpty() && password != confirm
    val tooShort = !skipKeys && password.isNotEmpty() && password.length < min
    val canExport = !busy && (skipKeys || (password.length >= min && password == confirm))
    YDialog(inline, onDismiss,
        title = { Text(if (done != null) "导出完成" else "导出全部 AI 配置") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Caption(if (done != null) "备份文件已保存。请妥善保管，换手机时在「配置备份 → 导入配置」里选择它即可。" else "把模型服务商、各功能用的模型、并发数、联网搜索、文档解析与提示词导出为一个 .json 文件。不包含学习数据。")
            Spacer(Modifier.height(10.dp))
            if (done != null) {
                Row(verticalAlignment = Alignment.CenterVertically) { IconBadge(Icons.Default.Check, done.fileName, size = 38.dp); Spacer(Modifier.width(10.dp))
                    Text(done.fileName, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                Spacer(Modifier.height(6.dp))
                Caption(if (done.keyCount > 0) done.keyCount.toString() + " 个 API Key 已用你设置的密码加密保存。" else "文件里没有 API Key。")
            } else {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.raised).border(1.dp, c.line, RoundedCornerShape(20.dp)).padding(14.dp)) {
                    Text("将导出 " + summary.providers + " 个模型服务商" + (if (summary.keys > 0) "、" + summary.keys + " 个 API Key" else "") + "：", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    summary.sections.forEach { CheckLine(it.label) }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().clickable { skipKeys = !skipKeys }, verticalAlignment = Alignment.Top) {
                    Checkbox(skipKeys, { skipKeys = it }, colors = CheckboxDefaults.colors(checkedColor = c.hero, checkmarkColor = c.onHero, uncheckedColor = c.line))
                    Column(Modifier.padding(top = 12.dp)) {
                        Text("不导出 API Key", style = MaterialTheme.typography.bodyLarge)
                        Caption("只导出地址、模型和设置；导入后需要重新填写 Key，不需要密码。")
                    }
                }
                if (!skipKeys) {
                    Spacer(Modifier.height(8.dp))
                    SecretField("设置密码", password, "用于加密 API Key") { password = it }
                    Caption("至少 " + min + " 位。导入时需要输入这个密码，忘记后无法找回 Key。", Modifier.padding(top = 4.dp, bottom = 6.dp))
                    SecretField("再次输入密码", confirm, "确认密码") { confirm = it }
                    if (mismatch || tooShort) Text(if (mismatch) "两次输入的密码不一致" else "密码至少 " + min + " 位", color = c.warn, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                    Row(Modifier.padding(top = 6.dp)) { Icon(Icons.Default.Lock, null, tint = c.text2, modifier = Modifier.size(13.dp).padding(top = 3.dp)); Spacer(Modifier.width(4.dp))
                        Text("API Key 用 AES-256-GCM 加密后写入文件，文件里不会出现明文 Key。", style = MaterialTheme.typography.bodySmall, color = c.text2) }
                }
                (localError ?: error)?.let { Spacer(Modifier.height(8.dp)); ErrorNote(it) }
            }
        } },
        confirmButton = { DialogButtons {
            if (done != null) YButton("完成", kind = ButtonKind.PRIMARY, compact = true, onClick = onDismiss)
            else {
                YButton("取消", kind = ButtonKind.SECONDARY, compact = true, enabled = !busy, onClick = onDismiss)
                YButton(if (busy) "正在导出…" else "选择保存位置并导出", kind = ButtonKind.PRIMARY, compact = true, enabled = canExport, loading = busy) {
                    localError = null
                    if (!skipKeys && password.length < min) { localError = "请设置至少 " + min + " 位的密码，用来加密 API Key"; return@YButton }
                    if (!skipKeys && password != confirm) { localError = "两次输入的密码不一致"; return@YButton }
                    onExport(if (skipKeys) null else password)
                }
            }
        } })
}

/** 导入对话框（ham ImportDialog）：预览 → 合并 / 全部替换 → 密码 → 导入。 */
@Composable
fun ImportConfigDialog(fileName: String, p: AiConfigBackup.Preview, busy: Boolean, error: String?, done: ImportDone?, onDismiss: () -> Unit, inline: Boolean = false, onImport: (replace: Boolean, password: String?) -> Unit) {
    val c = LocalYejian.current
    var replace by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val newCount = p.providers.count { !it.overwrite }; val overCount = p.providers.size - newCount
    YDialog(inline, onDismiss,
        title = { Text(if (done != null) "导入完成" else "导入 AI 配置") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Caption(if (done != null) "配置已写入，原来的配置已自动备份。"
                else fileName + " · 来自 " + (PLATFORM_LABELS[p.platform] ?: p.platform.ifBlank { "未知设备" }) + " · " + p.source + " " + p.appVersion.ifBlank { "未知版本" } + " · " + formatTime(p.createdAt))
            Spacer(Modifier.height(10.dp))
            if (done != null) {
                Row(verticalAlignment = Alignment.Top) { IconBadge(Icons.Default.Check, "导入完成", size = 38.dp); Spacer(Modifier.width(10.dp))
                    Text("已导入，现在共有 " + done.providers + " 个模型服务商" + (if (done.keysImported > 0) "；" + done.keysImported + " 个 API Key 已用本机 Keystore 重新加密" else "") +
                        (if (done.keysKept > 0) "；" + done.keysKept + " 个 Key 沿用本机原有的" else "") + "。", style = MaterialTheme.typography.bodyMedium) }
                if (done.failedKeys.isNotEmpty()) { Spacer(Modifier.height(8.dp)); ErrorNote("有 " + done.failedKeys.size + " 个 Key 没能导入，请到对应设置里重新填写：" + done.failedKeys.joinToString("、")) }
            } else {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.raised).border(1.dp, c.line, RoundedCornerShape(20.dp)).padding(14.dp)) {
                    Text("将导入的内容", style = MaterialTheme.typography.bodyMedium, color = c.text2)
                    Spacer(Modifier.height(4.dp))
                    p.sections.forEach { CheckLine(it.label, it.detail) }
                    Row(Modifier.padding(vertical = 2.dp)) { Icon(Icons.Default.Lock, null, tint = c.text2, modifier = Modifier.size(15.dp).padding(top = 3.dp)); Spacer(Modifier.width(6.dp))
                        Text(if (p.keysMode == "omitted" || p.keyCount == 0) "备份里没有 API Key（导入后沿用本机已有的 Key，没有的需要重新填写）" else p.keyCount.toString() + " 个 API Key（已加密，需要密码）", style = MaterialTheme.typography.bodyMedium) }
                }
                if (p.providers.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("模型服务商  ·  新增 " + newCount + " 个 · 覆盖同名 " + overCount + " 个", style = MaterialTheme.typography.bodyMedium, color = c.text2)
                    Spacer(Modifier.height(4.dp))
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.raised).border(1.dp, c.line, RoundedCornerShape(20.dp))) {
                        p.providers.forEachIndexed { i, x ->
                            if (i > 0) GroupDivider()
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconBadge(Icons.Default.Share, x.name, size = 38.dp); Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(x.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(x.kind + (if (x.baseUrl.isNotBlank()) " · " + x.baseUrl else "") + " · " + x.models + " 个模型" + (if (x.hasKey) " · 含 Key" else ""),
                                        style = MaterialTheme.typography.bodySmall, color = c.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(Modifier.width(8.dp))
                                Pill(if (!x.overwrite) "新增" else if (replace) "替换" else "覆盖",
                                    if (!x.overwrite) Tone.STRONG else if (replace) Tone.WARN else Tone.ACCENT)
                            }
                        }
                    }
                }
                if (p.notes.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("不会导入的部分", style = MaterialTheme.typography.bodyMedium, color = c.text2)
                    p.notes.forEach { Text("· " + it, style = MaterialTheme.typography.bodySmall, color = c.text2) }
                }
                Spacer(Modifier.height(12.dp))
                Text("导入方式", style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(6.dp))
                SegmentedControl(listOf(false to "合并", true to "全部替换"), replace, { replace = it }, Modifier.fillMaxWidth())
                Caption(if (!replace) "同名（或同 ID）的服务商会被覆盖，本机其他服务商和设置都保留。" else "用备份完全替换本机的 AI 配置：不在备份里的服务商、搜索服务等会被移除。", Modifier.padding(top = 4.dp))
                if (p.needsPassword) {
                    Spacer(Modifier.height(10.dp))
                    SecretField("备份密码", password, "输入密码") { password = it }
                    Caption("导出时设置的密码，用来解开备份里的 API Key。", Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.height(8.dp))
                Caption("导入前会自动备份本机现有配置；导入失败时现有配置不会有任何改动。")
                (localError ?: error)?.let { Spacer(Modifier.height(8.dp)); ErrorNote(it) }
            }
        } },
        confirmButton = { DialogButtons {
            if (done != null) YButton("完成", kind = ButtonKind.PRIMARY, compact = true, onClick = onDismiss)
            else {
                YButton("取消", kind = ButtonKind.SECONDARY, compact = true, enabled = !busy, onClick = onDismiss)
                YButton(if (busy) "正在导入…" else if (!replace) "合并导入" else "全部替换", kind = if (replace) ButtonKind.DESTRUCTIVE else ButtonKind.PRIMARY, compact = true,
                    enabled = !busy && (!p.needsPassword || password.isNotEmpty()), loading = busy) {
                    localError = null
                    if (p.needsPassword && password.isEmpty()) { localError = "请输入导出时设置的密码"; return@YButton }
                    onImport(replace, if (p.needsPassword) password else null)
                }
            }
        } })
}

/**
 * 对话框外壳：平时就是 AlertDialog；inline = true 时在当前页面里画同样的卡片（截图用——Robolectric 里对话框窗口一直不空闲，没法截图）。
 */
@Composable
internal fun YDialog(inline: Boolean, onDismiss: () -> Unit, title: @Composable () -> Unit, text: @Composable () -> Unit, confirmButton: @Composable () -> Unit) {
    val c = LocalYejian.current
    if (!inline) { AlertDialog(onDismissRequest = onDismiss, containerColor = c.surface, shape = RoundedCornerShape(28.dp),
        titleContentColor = c.text, textContentColor = c.text2, title = title, text = text, confirmButton = confirmButton); return }
    Box(Modifier.fillMaxSize().background(c.brown.copy(alpha = 0.38f)).padding(24.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surface).border(1.dp, c.line.copy(alpha = 0.7f), RoundedCornerShape(28.dp)).padding(24.dp)) {
            ProvideTextStyle(MaterialTheme.typography.headlineSmall) { title() }
            Spacer(Modifier.height(16.dp))
            Box(Modifier.weight(1f, fill = false)) { ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() } }
            Spacer(Modifier.height(24.dp))
            confirmButton()
        }
    }
}
