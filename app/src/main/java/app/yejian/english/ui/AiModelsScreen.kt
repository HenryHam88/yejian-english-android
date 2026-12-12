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
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

/**
 * 「AI 模型」：与 ai-flashcards 的 AI 模型页同一流程——
 * 添加服务商（预设一键填地址）→ 填密钥 → 拉取 / 手动添加模型 → 给每个功能选模型（可跟随通用文本）→ 认识的模型才显示思考强度。
 */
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
            IconButton(onBack, Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            Text("AI 模型", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            HelpTooltipIcon("密钥只存在本机 Keystore，不进备份、不进日志。请求体只发标准字段（model、messages 等）；思考强度只在你选过档位、且模型支持时才会发送。", "关于 AI 模型")
        }
        Caption("先添加服务商、填写密钥，再点「拉取模型」。然后给通用文本、视觉、联网、生图各自选一个模型。视觉和联网可以跟随通用文本模型。文档解析（OCR）在 设置 → 文档解析 / OCR。")
        Spacer(Modifier.height(12.dp))
        providers.forEach { p ->
            ProviderCard(state, p, fetching.contains(p.id),
                onRename = { renaming = p }, onDelete = { deleting = p },
                onFetch = { fetching += p.id; state.viewModelScope.launch {
                    val (list, err) = ModelCatalog.fetchList(p.baseUrl, state.providerKey(p.id))
                    if (err == null) { book.applyFetched(p.id, list); state.saveAiBook(); toast = "已拉取 " + list.size + " 个模型" } else toast = err
                    fetching -= p.id } },
                onManual = { editing = p.id to null }, onManage = { managing = p.id })
            Spacer(Modifier.height(12.dp))
        }
        YButton("添加服务商", Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY, icon = Icons.Default.Add) { adding = true }
        toast?.let { Caption(it, Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(20.dp))

        AiUse.entries.forEach { u ->
            if (u == AiUse.WEB) { WebGroup(state, v, onPick = { picking = AiUse.WEB }, onChange = { state.saveAiBook() }); Spacer(Modifier.height(16.dp)); return@forEach }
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
        Spacer(Modifier.height(40.dp))
    }

    if (adding) PresetSheet({ adding = false }) { preset -> adding = false
        if (preset.kind == "custom") naming = preset else { book.addPreset(preset); state.saveAiBook() } }
    naming?.let { preset -> NameDialog("添加服务商", "", { naming = null }) { name -> naming = null; book.addPreset(preset, name = name); state.saveAiBook() } }
    renaming?.let { p -> NameDialog("重命名服务商", p.name, { renaming = null }) { name -> renaming = null; book.renameProvider(p.id, name); state.saveAiBook() } }
    deleting?.let { p -> AlertDialog({ deleting = null }, containerColor = c.surface, title = { Text("删除这个服务商？") },
        text = { Text("密钥会一起从本机去掉。正在用它的功能会改回跟随通用文本模型。") },
        confirmButton = { TextButton({ deleting = null; state.vault.remove(p.keyRef); book.removeProvider(p.id); state.saveAiBook() }, Modifier.heightIn(min = 48.dp)) { Text("删除", color = c.warn) } },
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
            Row(Modifier.weight(1f).clickable(onClick = onRename).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold); Spacer(Modifier.width(6.dp))
                Icon(Icons.Default.Edit, "重命名", Modifier.size(16.dp), tint = c.text2)
            }
            IconActionButton(Icons.Default.Delete, "删除服务商", tint = c.text2, onClick = onDelete)
        }
        if (p.kind == "custom" || p.baseUrl != preset.baseUrl || preset.baseUrl.isEmpty()) {
            SettingsTextField("接口地址", p.baseUrl, p.id, if (preset.baseUrl.isEmpty()) "https://…/v1" else preset.baseUrl) { state.setProviderBaseUrl(p.id, it) }
        } else Text(p.baseUrl, style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
        KeyField(if (preset.keyOptional) "API 密钥（可留空）" else "API 密钥", state.providerKey(p.id), if (preset.keyOptional) "本地服务通常不用填" else "sk-...", "key-" + p.id) { state.setProviderKey(p.id, it) }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            YButton(if (fetching) "正在拉取…" else "拉取模型", Modifier.weight(1f), kind = ButtonKind.SECONDARY, enabled = !fetching, icon = Icons.Default.Refresh, onClick = onFetch)
            YButton("手动添加", kind = ButtonKind.SECONDARY, icon = Icons.Default.Edit, compact = true, onClick = onManual)
        }
        if (p.models.isNotEmpty()) Row(Modifier.fillMaxWidth().clickable(onClick = onManage).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("已有 " + p.models.size + " 个模型", style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.weight(1f))
            Text("管理模型", style = MaterialTheme.typography.bodySmall, color = c.text, fontWeight = FontWeight.SemiBold)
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
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        trailingIcon = { IconButton({ obscure = !obscure }) { Icon(if (obscure) YIcons.Visibility else YIcons.VisibilityOff, if (obscure) "显示密钥" else "隐藏密钥", Modifier.size(20.dp), tint = c.text2) } })
}

/** 地址等文本设置：输入即保存（ai-flashcards settingsTextField）。 */
@Composable
fun SettingsTextField(label: String, value: String, key: Any, hint: String? = null, onChange: (String) -> Unit) {
    var text by remember(key) { mutableStateOf(value) }
    OutlinedTextField(text, { text = it; onChange(it) }, label = { Text(label) }, placeholder = hint?.let { h -> { Text(h) } }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
}

/** 测试行（ai-flashcards ConnTestRow）：整宽带边框按钮，结果直接显示在下方，不弹窗；失败时可复制脱敏诊断。 */
@Composable
fun ConnTestRow(label: String = "测试", resetKey: Any? = null, run: suspend () -> ConnResult) {
    val c = LocalYejian.current
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    var running by remember { mutableStateOf(false) }
    var result by remember(resetKey) { mutableStateOf<ConnResult?>(null) }
    var copied by remember(result) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        YButton(if (running) "正在测试…" else label, Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY, enabled = !running, icon = YIcons.NetworkCheck) {
            running = true; result = null
            scope.launch { val r = runCatching { run() }.getOrElse { ConnTest.network(it) }; result = r; running = false }
        }
        result?.let { r ->
            Row(Modifier.padding(start = 4.dp, top = 8.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
                Icon(if (r.ok) Icons.Default.CheckCircle else Icons.Default.Warning, null, Modifier.size(18.dp), tint = if (r.ok) c.text else c.warn)
                Spacer(Modifier.width(6.dp))
                Text(r.message, style = MaterialTheme.typography.bodySmall, color = if (r.ok) c.text else c.warn)
            }
            if (!r.ok) YButton(if (copied) "已复制" else "复制脱敏诊断", Modifier.padding(top = 8.dp), kind = ButtonKind.SECONDARY, compact = true) {
                clip.setText(AnnotatedString("页间 AI 测试诊断\n项目：" + label + "\n地址：" + Diagnostics.redact(r.target) + "\nHTTP：" + (r.httpCode?.toString() ?: "无") + "\n结果：" + r.message)); copied = true }
        }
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
    val spec = if (u == AiUse.IMAGE) null else Reasoning.of(r.kind, r.model)
    YCard {
        Text(u.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(u.intro, style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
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
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PresetSheet(onDismiss: () -> Unit, onPick: (ProviderPreset) -> Unit) {
    val c = LocalYejian.current
    ModalBottomSheet(onDismiss, containerColor = c.surface) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState())) {
            SheetTitle("添加服务商", "点一下就会填好接口地址，然后只要填写密钥、拉取模型。")
            ProviderPreset.all.forEach { p ->
                Row(Modifier.fillMaxWidth().clickable { onPick(p) }.heightIn(min = 56.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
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
    AlertDialog(onDismiss, containerColor = c.surface, title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, label = { Text("名称") }, placeholder = { Text("例如 火山引擎、公司接口") }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton({ onOk(name) }, Modifier.heightIn(min = 48.dp), enabled = name.isNotBlank()) { Text(if (initial.isEmpty()) "添加" else "保存", color = c.text) } },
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
    ModalBottomSheet(onDismiss, containerColor = c.surface) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            SheetTitle(p.name + " 的模型", "点一个模型可以起名字、测试能不能用，或者删掉。")
            if (p.models.size > 8) OutlinedTextField(q, { q = it }, placeholder = { Text("搜索模型") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                items(list) { m ->
                    Row(Modifier.fillMaxWidth().clickable { onEdit(m) }.heightIn(min = 52.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(p.labelOf(m), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            if (p.labelOf(m) != m) Text(m, style = MaterialTheme.typography.bodySmall, color = c.text2) }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2)
                    }
                    GroupDivider()
                }
            }
            if (list.isEmpty()) Caption("没有找到。", Modifier.padding(16.dp))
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
    AlertDialog(onDismiss, containerColor = c.surface, title = { Text(if (modelId == null) "添加模型" else "编辑模型") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(id, { id = it }, label = { Text("模型 ID") }, placeholder = { Text("例如 deepseek-flash") }, singleLine = true, enabled = modelId == null, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(nick, { nick = it }, label = { Text("昵称（可不填）") }, placeholder = { Text("例如 我的 DeepSeek") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (id.isNotBlank()) ConnTestRow("测试能不能用", resetKey = id) { state.testModel(providerId, id.trim()) }
            if (modelId != null) YButton("删除这个模型", Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY, icon = Icons.Default.Delete) { state.aiBook.removeModel(providerId, modelId); state.saveAiBook(); onDismiss() }
        } },
        confirmButton = { TextButton({ state.aiBook.addModel(providerId, id, nick); state.saveAiBook(); onDismiss() }, Modifier.heightIn(min = 48.dp), enabled = id.isNotBlank()) { Text(if (modelId == null) "添加" else "保存", color = c.text) } },
        dismissButton = { TextButton(onDismiss, Modifier.heightIn(min = 48.dp)) { Text("取消", color = c.text2) } })
}

/** 选一个已拉取（或手动添加）的模型，按服务商分组。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(state: AppState, u: AiUse, onDismiss: () -> Unit, onPick: (ModelChoice) -> Unit) {
    val c = LocalYejian.current
    val groups = state.aiBook.providers.filter { it.models.isNotEmpty() }
    ModalBottomSheet(onDismiss, containerColor = c.surface) {
        LazyColumn(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            item { SheetTitle("选择模型 · " + u.title, if (groups.isEmpty()) "请先在上面的服务商里拉取或手动添加模型。" else "只显示已经拉取或手动添加过的模型。") }
            if (u.canFollow) item { Row(Modifier.fillMaxWidth().clickable { onPick(ModelChoice()) }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("跟随通用文本模型", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }; GroupDivider() }
            groups.forEach { p ->
                item { Text(p.name, style = MaterialTheme.typography.labelMedium, color = c.text2, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)) }
                items(p.models) { m ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(ModelChoice(p.id, m)) }.heightIn(min = 52.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(p.labelOf(m), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            if (p.labelOf(m) != m) Text(m, style = MaterialTheme.typography.bodySmall, color = c.text2) }
                        val cur = state.aiBook.assignment(u)
                        if (cur.providerId == p.id && cur.modelId == m) Icon(Icons.Default.Check, "当前", tint = c.text)
                    }
                    GroupDivider()
                }
            }
        }
    }
}

/** 测试结果：成功只给「完成 / 重新测试」；失败才给「复制脱敏诊断」。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnTestSheet(title: String, run: suspend () -> ConnResult, onClose: () -> Unit) {
    val c = LocalYejian.current
    val clip = LocalClipboardManager.current
    var round by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<ConnResult?>(null) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(round) { result = null; copied = false; result = runCatching { run() }.getOrElse { ConnTest.network(it) } }
    ModalBottomSheet(onClose, containerColor = c.surface) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            SheetTitle(title)
            val r = result
            if (r == null) { Text("正在测试…", style = MaterialTheme.typography.bodyLarge); Spacer(Modifier.height(8.dp)); LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.text, trackColor = c.line) }
            else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (r.ok) Icons.Default.CheckCircle else Icons.Default.Warning, null, tint = if (r.ok) c.text else c.warn); Spacer(Modifier.width(8.dp))
                    Text(if (r.ok) "通过" else "没有通过", style = MaterialTheme.typography.titleMedium)
                }
                Text(r.message, style = MaterialTheme.typography.bodyMedium, color = c.text2, modifier = Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (r.ok) YButton("完成", Modifier.weight(1f), onClick = onClose)
                    else YButton(if (copied) "已复制" else "复制脱敏诊断", Modifier.weight(1f), kind = ButtonKind.SECONDARY) {
                        clip.setText(AnnotatedString("页间 AI 测试诊断\n项目：" + title + "\n地址：" + Diagnostics.redact(r.target) + "\nHTTP：" + (r.httpCode?.toString() ?: "无") + "\n结果：" + r.message)); copied = true }
                    YButton("重新测试", Modifier.weight(1f), kind = ButtonKind.GHOST) { round++ }
                }
            }
        }
    }
}

/** AI 联网：与 ai-flashcards 的 AI 联网块一致——总开关、深度 / 联网搜索两张模式卡、联网模型选择卡。 */
@Composable
private fun WebGroup(state: AppState, v: Int, onPick: () -> Unit, onChange: () -> Unit) {
    val c = LocalYejian.current
    val book = state.aiBook
    val on = remember(v) { book.data.webSearch }
    val mode = remember(v) { book.webMode }
    val r = remember(v) { book.resolved(AiUse.WEB) }
    val provider = book.providerById(r.providerId)
    val shown = provider?.labelOf(r.model) ?: r.model
    @Composable fun modeCard(m: String, title: String, sub: String, modifier: Modifier) {
        val sel = on && mode == m
        Column(modifier.heightIn(min = 64.dp).background(if (sel) c.text else c.surface, RoundedCornerShape(Radii.control)).border(1.dp, if (sel) c.text else c.line, RoundedCornerShape(Radii.control)).clickable(enabled = on) { book.setWebMode(m); onChange() }.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(title, fontWeight = FontWeight.Bold, color = if (sel) c.bg else c.text)
            Text(sub, style = MaterialTheme.typography.labelSmall, color = if (sel) c.bg else c.text2)
        }
    }
    SettingsGroup("AI 联网") {
        SettingsRow("AI 联网搜索", "AI 解释、伴学、笔记讲解、思维导图和主观题批改会在需要时上网查资料。出闪卡和出题不联网，只依据你的资料。", Icons.Default.Share,
            trailing = { Switch(on, { book.setWebSearch(it); onChange() }) })
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth().then(if (on) Modifier else Modifier.background(c.bg.copy(alpha = 0.5f))), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        modeCard("deep", "深度搜索", "更准，较慢", Modifier.weight(1f)); modeCard("normal", "联网搜索", "更快、更省", Modifier.weight(1f))
    }
    Caption("深度搜索：边思考边搜索、打开网页核对，回答更准，等得久一些，用的 Token 也更多。\n联网搜索：需要时搜索一下再回答，更快、更省。\n搜到的内容按模型 Token 计费。", Modifier.padding(top = 8.dp, start = 6.dp))
    Spacer(Modifier.height(12.dp))
    YCard {
        Text("联网", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("需要上网查资料时用的模型：可以选任何已添加的模型（例如 DeepSeek 的 deepseek-flash）。不选时跟随通用文本模型。", style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
        YCard(onClick = onPick, padding = 12.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (r.model.isEmpty()) "还没选联网模型" else if (r.follow) "跟随通用文本模型（" + shown + "）" else shown, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    if (!r.follow && provider != null && r.model.isNotEmpty()) Text(provider.name, style = MaterialTheme.typography.bodySmall, color = c.text2)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2)
            }
        }
    }
}
