package app.yejian.english.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import app.yejian.english.AppState
import app.yejian.english.ai.config.*
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 任务级覆盖（点词/制卡/翻译精批/出题），参考 ai-flashcards「出题、解释、伴学各自选模型，可跟随」。 */
val AI_TASKS = listOf("lookup" to "点词补义", "cards" to "制卡", "critique" to "翻译精批", "practice" to "出题")

fun capIcon(cap: Capability) = when (cap) { Capability.TEXT -> Icons.Default.Edit; Capability.VISION -> Icons.Default.Face; Capability.OCR -> Icons.Default.Search; Capability.IMAGE -> Icons.Default.Star; Capability.WEB -> Icons.Default.Share }
fun modelNote(cap: Capability): String? = when (cap) { Capability.OCR -> "OCR 接口按协议不发送 model 字段；此处填写仅用于备注与模型列表选择"; Capability.WEB -> "联网检索接口按协议不发送 model 字段；如使用对话式联网，可在此记录模型名"; else -> null }
fun usesThinking(cap: Capability) = cap == Capability.TEXT || cap == Capability.VISION
fun capDesc(cap: Capability) = when (cap) { Capability.TEXT -> "点词补义、制卡、翻译批改、出题"; Capability.VISION -> "图片与版面理解"; Capability.OCR -> "扫描页 PDF/图片识别"; Capability.IMAGE -> "生成配图"; Capability.WEB -> "联网检索与来源" }
fun previewUrl(c: ServiceConfig): Pair<Boolean, String> = runCatching { true to Diagnostics.redact(UrlResolver.resolve(c).toString()) }.getOrElse { false to (it.message ?: "地址无效") }

suspend fun runCapabilityTest(tester: CapabilityTester, cfg: ServiceConfig, cancel: Cancellation?): TestOutcome = when (cfg.capability) {
    Capability.TEXT -> {
        val t = tester.testText(cfg, cancel)
        if (cfg.thinking == ThinkingMode.FOLLOW) t.copy(detail = t.detail + "；思考：跟随默认，" + ThinkingChoices.describe(cfg) + "（未单独验证思考）")
        else if (t.status == TestStatus.PASSED) { val th = tester.testThinking(cfg, cancel); t.copy(subItems = t.subItems + th.subItems.mapKeys { "思考·" + it.key }, status = if (th.status == TestStatus.PASSED) t.status else TestStatus.PARTIAL, detail = t.detail + "；思考：" + th.detail) } else t
    }
    Capability.VISION -> tester.testVision(cfg, TestAssets.redTrianglePngBase64, cancel)
    Capability.OCR -> tester.testOcr(cfg, TestAssets.ocrPdf(), cancel)
    Capability.IMAGE -> tester.testImage(cfg, cancel, pollDelayMs = 2000, maxPolls = 60)
    Capability.WEB -> tester.testWeb(cfg, cancel)
}

// ———————————— 总览 ————————————
@Composable
fun AiServicesScreen(state: AppState, onBack: () -> Unit) {
    val c = LocalYejian.current
    val v by state.aiVersion.collectAsState()
    var detail by remember { mutableStateOf<Capability?>(null) }
    var testing by remember { mutableStateOf<ServiceConfig?>(null) }
    var batchConfirm by remember { mutableStateOf(false) }
    var batchProgress by remember { mutableStateOf<String?>(null) }
    val tester = remember { CapabilityTester(state.vault) }
    detail?.let { cap -> AiCapabilityScreen(state, cap) { detail = null }; return }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            Text("AI 服务", style = MaterialTheme.typography.titleMedium)
        }
        ModeHint("五项能力分别配置，可共用服务", "通用、思考、联网搜索、OCR、生图五项能力分别配置，可以共用同一服务。思考模式可按任务单独设置。密钥只存于本机 Keystore，不进入备份、日志与诊断。")
        Spacer(Modifier.height(12.dp))
        val enabled = remember(v) { Capability.entries.mapNotNull { state.aiCenter.resolve(it, null) } }
        OutlinedButton({ batchConfirm = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled.isNotEmpty() && batchProgress == null, shape = RoundedCornerShape(Radii.control)) {
            Icon(Icons.Default.CheckCircle, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
            Text(batchProgress ?: ("一键检测已启用项（" + enabled.size + "）"), color = c.text)
        }
        if (batchProgress != null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp), color = c.text, trackColor = c.line)
        Capability.entries.forEach { cap ->
            val cfg = remember(v) { state.aiCenter.resolve(cap, null) }
            val count = remember(v) { state.aiCenter.all().count { it.capability == cap } }
            Spacer(Modifier.height(12.dp))
            YCard(onClick = { detail = cap }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(capIcon(cap), null, tint = c.text, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) { Text(cap.zh, style = MaterialTheme.typography.titleMedium); Text(capDesc(cap), style = MaterialTheme.typography.bodySmall, color = c.text2) }
                    if (cfg != null) StatusBadge(state.aiCenter.status(cfg.id).status) else Pill("未配置", Tone.OUTLINE)
                }
                if (cfg != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Pill(cfg.name, Tone.NEUTRAL); if (cfg.model.isNotBlank()) Pill(cfg.model, Tone.NEUTRAL); if (count > 1) Pill(count.toString() + " 套配置", Tone.OUTLINE) }
                    val (ok, url) = previewUrl(cfg)
                    Text(url, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = if (ok) c.text2 else c.warn, maxLines = 2, modifier = Modifier.padding(top = 8.dp))
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton({ testing = cfg }, Modifier.heightIn(min = 48.dp)) { Text("测试", color = c.text) }
                        TextButton({ detail = cap }, Modifier.heightIn(min = 48.dp)) { Text("配置", color = c.text2) }
                    }
                } else Text("点此添加配置，可从 DeepSeek 官方 / OpenAI 兼容预设快速填好，或自定义服务地址。", style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 8.dp))
            }
        }
        Spacer(Modifier.height(32.dp))
    }
    testing?.let { cfg -> TestSheet(state, tester, cfg) { testing = null } }
    if (batchConfirm) {
        val list = Capability.entries.mapNotNull { state.aiCenter.resolve(it, null) }
        AlertDialog({ batchConfirm = false }, containerColor = c.surface, title = { Text("检测 " + list.size + " 项已启用能力？") },
            text = { Column { list.forEach { KeyValue(it.capability.zh, previewUrl(it).second) }; Spacer(Modifier.height(8.dp)); Text("每项发送一个小样本请求，可能产生少量费用；生图测试可能较慢。", style = MaterialTheme.typography.bodySmall, color = c.text2) } },
            confirmButton = { TextButton({ batchConfirm = false
                state.viewModelScope.launch { list.forEachIndexed { i, cfg -> batchProgress = "正在检测 " + (i + 1) + "/" + list.size + " · " + cfg.capability.zh
                    val out = runCapabilityTest(tester, cfg, null); state.aiCenter.recordTest(cfg.id, TestRecord(out.status, cfg.fingerprint, out.detail, out.subItems)); state.aiVersion.value++ }
                    batchProgress = null } }) { Text("开始检测", color = c.text) } },
            dismissButton = { TextButton({ batchConfirm = false }) { Text("取消", color = c.text2) } })
    }
}

// ———————————— 测试面板：确认 → 进度 → 分项结果 ————————————
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TestSheet(state: AppState, tester: CapabilityTester, cfg: ServiceConfig, onClose: () -> Unit) {
    val c = LocalYejian.current
    val clip = LocalClipboardManager.current
    val plan = remember(cfg) { runCatching { tester.plan(cfg) }.getOrNull() }
    var phase by remember { mutableIntStateOf(0) } // 0 确认 1 进行 2 结果
    var out by remember { mutableStateOf<TestOutcome?>(null) }
    var ms by remember { mutableLongStateOf(0L) }
    var job by remember { mutableStateOf<Job?>(null) }
    val cancel = remember { Cancellation() }
    var copied by remember { mutableStateOf(false) }
    var choice by remember(cfg) { mutableStateOf(ThinkingChoices.of(cfg.thinking, cfg.effort)) }
    val runCfg = if (cfg.capability == Capability.TEXT) cfg.copy(thinking = choice.mode, effort = choice.effort) else cfg
    ModalBottomSheet({ cancel.cancel(); job?.cancel(); onClose() }, containerColor = c.surface, shape = RoundedCornerShape(topStart = Radii.sheet, topEnd = Radii.sheet)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState())) {
            SheetTitle("测试 " + cfg.capability.zh, cfg.name + (if (cfg.model.isNotBlank()) " · " + cfg.model else ""))
            if (plan == null) { Warn("地址无效，无法测试：" + previewUrl(cfg).second); return@Column }
            YCard(padding = 12.dp) { KeyValue("目标", Diagnostics.redact(plan.target)); KeyValue("样本", plan.sample); KeyValue("费用", plan.cost)
                if (cfg.capability == Capability.TEXT) KeyValue("思考", choice.label + " · " + ThinkingChoices.describe(runCfg)) }
            if (cfg.capability == Capability.TEXT && phase == 0) {
                Text("本次测试的思考档位（默认 = 已保存的设置）", style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.padding(top = 10.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThinkingChoices.all.forEach { ch -> FilterChip(ch.key == choice.key, { choice = ch }, { Text(ch.label) }, Modifier.heightIn(min = 48.dp)) }
                }
                if (runCfg.fingerprint != cfg.fingerprint) Text("与已保存档位不同：结果只显示，不覆盖配置的测试状态。", style = MaterialTheme.typography.labelSmall, color = c.text2)
            }
            Spacer(Modifier.height(14.dp))
            when (phase) {
                0 -> PrimaryButton("确认并开始测试", Modifier.fillMaxWidth()) { phase = 1
                    job = state.viewModelScope.launch { val t0 = System.currentTimeMillis()
                        val rc = runCfg
                        val o = runCapabilityTest(tester, rc, cancel); ms = System.currentTimeMillis() - t0; out = o
                        if (rc.fingerprint == cfg.fingerprint) state.aiCenter.recordTest(cfg.id, TestRecord(o.status, cfg.fingerprint, o.detail, o.subItems)); state.aiVersion.value++; phase = 2 } }
                1 -> { Text("正在测试…", style = MaterialTheme.typography.bodyLarge); Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.text, trackColor = c.line); Spacer(Modifier.height(8.dp)); SkeletonLines(3)
                    TextButton({ cancel.cancel(); job?.cancel(); phase = 2; out = TestOutcome(TestStatus.CANCELLED, "已取消，未计为失败") }, Modifier.heightIn(min = 48.dp)) { Text("取消测试", color = c.text2) } }
                else -> out?.let { o ->
                    Row(verticalAlignment = Alignment.CenterVertically) { StatusBadge(o.status); Spacer(Modifier.width(8.dp)); Text(if (ms > 0) "耗时 " + ms + " ms" else "", style = MaterialTheme.typography.bodySmall, color = c.text2) }
                    Spacer(Modifier.height(10.dp))
                    SettingsGroup("校验项") {
                        if (o.subItems.isEmpty()) SettingsRow(o.detail.ifBlank { o.status.zh })
                        o.subItems.entries.forEachIndexed { i, (k, s) -> if (i > 0) GroupDivider(); SettingsRow(k, trailing = { StatusBadge(s) }) }
                    }
                    if (o.detail.isNotBlank()) Text(o.detail, style = MaterialTheme.typography.bodyMedium, color = c.text2, modifier = Modifier.padding(top = 10.dp))
                    o.failure?.let { f -> Spacer(Modifier.height(10.dp)); YCard(padding = 12.dp) { Text("诊断：" + f.zh + (o.httpCode?.let { " · HTTP $it" } ?: ""), style = MaterialTheme.typography.bodyMedium); Text("下一步：" + f.advice, style = MaterialTheme.typography.bodySmall, color = c.text2) } }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuietButton(if (copied) "已复制" else "复制脱敏诊断", Modifier.weight(1f)) { clip.setText(AnnotatedString(Diagnostics.report(cfg, o.failure, o.httpCode, cfg.credentialRef?.let { state.vault.get(it) }) + "\n结果：" + o.status.zh + "  耗时：" + ms + "ms\n" + o.subItems.entries.joinToString("\n") { it.key + "：" + it.value.zh })); copied = true }
                        QuietButton("重新测试", Modifier.weight(1f)) { phase = 0; out = null; copied = false; cancel.cancelled = false }
                    }
                }
            }
        }
    }
}

// ———————————— 单项能力：多配置 / 预设 / 地址预览 / 模型拉取 / 密钥 / 思考 / 任务覆盖 ————————————
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiCapabilityScreen(state: AppState, cap: Capability, onBack: () -> Unit) {
    val c = LocalYejian.current
    val v by state.aiVersion.collectAsState()
    val configs = remember(v) { state.aiCenter.all().filter { it.capability == cap } }
    fun blank() = ServicePresets.apply(ServicePresets.all[0], ServiceConfig("cfg-" + cap.name.lowercase() + "-" + System.currentTimeMillis(), cap, cap.zh + "服务", ""))
    var currentId by remember { mutableStateOf(state.aiCenter.resolve(cap, null)?.id ?: configs.firstOrNull()?.id) }
    val saved = configs.firstOrNull { it.id == currentId }
    var e by remember(currentId, v) { mutableStateOf(saved ?: blank()) }
    var keyInput by remember(currentId) { mutableStateOf("") }
    var models by remember(currentId) { mutableStateOf<List<String>>(emptyList()) }
    var fetching by remember { mutableStateOf(false) }
    var fetchMsg by remember(currentId) { mutableStateOf<String?>(null) }
    var modelMenu by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    val ocrSimple = cap == Capability.OCR && !e.advanced
    var testing by remember { mutableStateOf<ServiceConfig?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var confirmShared by remember { mutableStateOf(false) }
    val tester = remember { CapabilityTester(state.vault) }
    val isNew = saved == null
    val dirty = saved != e || keyInput.isNotBlank()
    fun doSave() {
        val bad = runCatching { UrlResolver.resolve(e) }.exceptionOrNull()
        if (bad != null) { toast = "未保存：" + bad.message; return }
        var cfg = e
        if (keyInput.isNotBlank()) { val ref = cfg.credentialRef ?: ("cred:" + cfg.id); state.vault.put(ref, keyInput.trim(), UrlResolver.hostKey(cfg)); cfg = cfg.copy(credentialRef = ref); keyInput = "" }
        val changedKey = saved != null && saved.fingerprint != cfg.fingerprint
        state.saveAiConfig(cfg); currentId = cfg.id
        toast = if (changedKey) "已保存 · 关键字段已变，旧测试结果标为「需重测」" else "已保存"
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            Icon(capIcon(cap), null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
            Text(cap.zh, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (saved != null) StatusBadge(state.aiCenter.status(saved.id).status)
        }
        // 多套配置切换
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            configs.forEach { cf -> FilterChip(cf.id == currentId, { currentId = cf.id }, { Text(cf.name + if (state.aiCenter.capabilityDefaultOf(cap) == cf.id) " · 默认" else "") }, Modifier.heightIn(min = 48.dp)) }
            AssistChip({ currentId = null; e = blank() }, { Text("新建配置") }, Modifier.heightIn(min = 48.dp), leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(16.dp)) })
        }
        val affected = if (saved != null) state.aiCenter.affectedTasks(saved.id) else emptySet()
        if (affected.size > 1) Warn("共用配置：" + affected.joinToString("、") + " 都在使用它。修改会同时影响这些任务；如只想改一处，请先「复制为新配置」。")
        Spacer(Modifier.height(8.dp))
        Segmented(listOf(false to "基础", true to "高级"), e.advanced, { e = e.copy(advanced = it) })

        if (ocrSimple) SettingsGroup("DeepSeek 官方 OCR", "只需粘贴 API Key。地址已按官方文档预填，其余无需配置；需要自定义地址时切到「高级」。") {
            Column(Modifier.padding(16.dp)) {
                KeyValue("接口", "POST " + app.yejian.english.ai.ocr.OcrEndpoint.normalize(runCatching { UrlResolver.resolve(e).toString() }.getOrDefault(e.baseUrl)))
                KeyValue("上传", "multipart：file + purpose（不发送模型名或提示词）")
                KeyValue("计费", "按页计费（官方价约 $0.225 / 1000 页），由 DeepSeek 账户扣费")
                KeyValue("限制", "单文件 ≤100 MiB、≤1000 页，单次最长 180 秒")
            }
        }
        if (!ocrSimple) SettingsGroup("预设模板", "点一下即填好地址与路径，之后只需填密钥、拉取模型") {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ServicePresets.all.forEach { p -> AssistChip({ e = ServicePresets.apply(p, e) }, { Column(Modifier.padding(vertical = 6.dp)) { Text(p.zh); Text(p.note, style = MaterialTheme.typography.labelSmall, color = c.text2, maxLines = 1) } }, Modifier.heightIn(min = 56.dp)) }
            }
        }
        if (!ocrSimple) SettingsGroup("连接") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(e.name, { e = e.copy(name = it) }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(e.baseUrl, { e = e.copy(baseUrl = it) }, label = { Text(if (e.mode == EndpointMode.FULL_ENDPOINT) "完整 Endpoint（原样请求）" else "Base URL（含端口与路径前缀）") },
                    placeholder = { Text("https://api.example.com/v1") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                if (e.advanced) {
                    Segmented(listOf(EndpointMode.BASE_PLUS_PATH to "地址 + 路径", EndpointMode.FULL_ENDPOINT to "完整 Endpoint"), e.mode, { e = e.copy(mode = it) })
                    if (e.mode == EndpointMode.BASE_PLUS_PATH) OutlinedTextField(e.path, { e = e.copy(path = it) }, label = { Text("接口路径") }, placeholder = { Text("chat/completions") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                val (ok, url) = previewUrl(e)
                Column(Modifier.fillMaxWidth().background(c.bgAlt, RoundedCornerShape(Radii.control)).padding(12.dp)) {
                    Text("实际请求地址（已脱敏）", style = MaterialTheme.typography.labelSmall, color = c.text2)
                    Text(url, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = if (ok) c.text else c.warn)
                    if (ok && url.startsWith("http://")) Text("仅允许本机回环地址使用 HTTP", style = MaterialTheme.typography.labelSmall, color = c.warn)
                }
            }
        }
        SettingsGroup("密钥") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val chk = runCatching { state.vault.checkFor(e) }.getOrNull()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Lock, null, Modifier.size(16.dp), tint = c.text2)
                    when (chk) { is CredentialCheck.Ok -> Pill("Keystore 已保存 · " + Masking.mask(chk.secret), Tone.ACCENT); is CredentialCheck.NeedsRebind -> Pill("需重新绑定", Tone.WARN); else -> Pill("未设置", Tone.OUTLINE) }
                }
                if (chk is CredentialCheck.NeedsRebind) Text("主机或端口已从 " + chk.from + " 改为 " + chk.to + "，为防止密钥发往新地址，请重新输入。", style = MaterialTheme.typography.bodySmall, color = c.warn)
                OutlinedTextField(keyInput, { keyInput = it }, label = { Text("API Key（留空则不修改）") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                val refs = remember(v) { state.aiCenter.all().filter { it.id != e.id && it.credentialRef != null }.distinctBy { it.credentialRef } }
                if (refs.isNotEmpty()) {
                    Text("复用其它能力的密钥（同主机端口才可直接使用）", style = MaterialTheme.typography.labelSmall, color = c.text2)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        refs.forEach { r -> FilterChip(e.credentialRef == r.credentialRef, { e = e.copy(credentialRef = r.credentialRef) }, { Text(r.capability.zh + " · " + Masking.mask(r.credentialRef?.let { state.vault.get(it) })) }, Modifier.heightIn(min = 48.dp)) }
                    }
                }
            }
        }
        if (cap != Capability.OCR) SettingsGroup("模型", modelNote(cap)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val added = ModelList.all(e)
                if (added.isNotEmpty()) {
                    Text("已添加的模型 · 点一下切换，× 移除", style = MaterialTheme.typography.labelSmall, color = c.text2)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        added.forEach { m -> Row(Modifier.fillMaxWidth().clickable { e = ModelList.switchTo(e, m); if (saved != null) doSave() }.heightIn(min = 48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(m == e.model, { e = ModelList.switchTo(e, m); if (saved != null) doSave() })
                            Text(m, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            if (m == e.model) Pill("使用中", Tone.ACCENT)
                            IconButton({ e = ModelList.remove(e, m); if (saved != null) doSave() }, Modifier.size(48.dp)) { Icon(Icons.Default.Close, "移除 " + m, Modifier.size(18.dp), tint = c.text2) }
                        } }
                    }
                }
                Box {
                    OutlinedTextField(e.model, { e = e.copy(model = it) }, label = { Text("模型名（可手动输入）") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        trailingIcon = { if (models.isNotEmpty()) IconButton({ modelMenu = true }) { Icon(Icons.Default.KeyboardArrowDown, "选择模型") } })
                    DropdownMenu(modelMenu, { modelMenu = false }, containerColor = c.surface) { models.forEach { m -> DropdownMenuItem({ Text(m, fontFamily = FontFamily.Monospace) }, { e = e.copy(model = m); modelMenu = false }) } }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietButton(if (fetching) "正在拉取…" else "拉取模型列表", enabled = !fetching) {
                        fetching = true; fetchMsg = null
                        state.viewModelScope.launch {
                            val probe = if (keyInput.isNotBlank()) { val tmp = InMemoryVault(); runCatching { tmp.put("probe", keyInput.trim(), UrlResolver.hostKey(e)) }; e.copy(credentialRef = "probe") to tmp } else e to state.vault
                            when (val r = ModelCatalog.fetch(probe.first, probe.second)) { is ModelCatalog.Result.Ok -> { models = r.models; fetchMsg = "拉取到 " + r.models.size + " 个模型，可多选添加"; picker = true }; is ModelCatalog.Result.Fail -> fetchMsg = r.message + (r.kind?.let { " · " + it.advice } ?: "") }
                            fetching = false }
                    }
                    QuietButton("加入列表", enabled = e.model.isNotBlank() && e.model !in e.addedModels) { e = ModelList.add(e, e.model); if (saved != null) doSave() }
                }
                if (fetching) SkeletonLines(2)
                fetchMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.text2) }
            }
        }
        if (cap != Capability.OCR) SettingsGroup("思考模式", if (usesThinking(cap)) "跟随：不发送任何思考参数；关闭/开启按服务端约定映射，测试会区分被拒绝 / 未证实 / 已证实" else "此能力的接口不使用思考参数：这里的选择仅作记录，不会随请求发送") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val cur = ThinkingChoices.of(e.thinking, e.effort)
                Text("跟随默认 · 关闭 · 开启（低 / 中 / 高 / 最高）", style = MaterialTheme.typography.labelSmall, color = c.text2)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThinkingChoices.all.forEach { ch -> FilterChip(ch.key == cur.key, { e = e.copy(thinking = ch.mode, effort = ch.effort) }, { Text(ch.label) }, Modifier.heightIn(min = 48.dp)) }
                }
                Text(ThinkingChoices.describe(e), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = c.text2)
            }
        }
        SettingsGroup("状态") {
            SettingsRow("启用此配置", trailing = { Switch(e.enabled, { e = e.copy(enabled = it) }) })
            if (saved != null) { GroupDivider(); SettingsRow("设为" + cap.zh + "默认", if (state.aiCenter.capabilityDefaultOf(cap) == saved.id) "当前默认" else "未设置任务覆盖时使用", onClick = { state.setCapabilityDefault(cap, saved.id) }) }
        }
        if (cap == Capability.TEXT) TaskOverrides(state, configs)
        else SettingsGroup("任务级覆盖", "此能力暂无单独的学习任务；如需为本能力指定其它配置，可在上方切换或复制配置。") { SettingsRow("使用本能力默认配置", "同一套配置结构：多套配置 + 默认") }
        toast?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 12.dp)) }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(if (isNew) "保存配置" else "保存修改", Modifier.weight(1f), enabled = dirty) { if (affected.size > 1 && !isNew) confirmShared = true else doSave() }
            QuietButton("测试", Modifier.weight(1f), enabled = saved != null && !dirty) { testing = saved }
        }
        if (dirty && saved != null) Text("先保存再测试：测试使用已保存的配置与 Keystore 密钥。", style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.padding(top = 4.dp))
        if (saved != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            TextButton({ val n = state.aiCenter.copyAddress(saved.id, saved.id + "-c" + (System.currentTimeMillis() % 10000), cap); state.saveAiConfig(n); currentId = n.id }, Modifier.heightIn(min = 48.dp)) { Text("复制为新配置", color = c.text) }
            TextButton({ state.removeAiConfig(saved.id); currentId = null }, Modifier.heightIn(min = 48.dp)) { Text("删除", color = c.warn) }
        }
        Spacer(Modifier.height(40.dp))
    }
    testing?.let { cfg -> TestSheet(state, tester, cfg) { testing = null } }
    if (picker) ModelPicker(models, ModelList.all(e), { picker = false }) { sel -> picker = false; e = ModelList.applySelection(e, sel)
        fetchMsg = "已添加 " + sel.size + " 个模型" + if (saved == null) "，点「保存配置」生效" else ""; if (saved != null) doSave() }
    if (confirmShared) AlertDialog({ confirmShared = false }, containerColor = c.surface, title = { Text("修改共用配置？") },
        text = { Text("以下任务会一起受影响：" + (saved?.let { state.aiCenter.affectedTasks(it.id).joinToString("、") } ?: "")) },
        confirmButton = { TextButton({ confirmShared = false; doSave() }) { Text("仍然修改", color = c.text) } },
        dismissButton = { TextButton({ confirmShared = false }) { Text("取消", color = c.text2) } })
}

@Composable
private fun TaskOverrides(state: AppState, configs: List<ServiceConfig>) {
    val c = LocalYejian.current
    val v by state.aiVersion.collectAsState()
    SettingsGroup("任务级覆盖", "优先级：本次指定 → 任务覆盖 → 能力默认。未覆盖时跟随能力默认。") {
        AI_TASKS.forEachIndexed { i, (task, zh) ->
            if (i > 0) GroupDivider()
            var menu by remember { mutableStateOf(false) }
            val cur = remember(v) { state.aiCenter.taskDefaultOf(task)?.let { id -> configs.firstOrNull { it.id == id } } }
            val think = remember(v) { state.taskThinking[task] ?: ThinkingMode.FOLLOW }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(zh, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Box { TextButton({ menu = true }, Modifier.heightIn(min = 48.dp)) { Text(cur?.let { it.name + (if (it.model.isNotBlank()) " · " + it.model else "") } ?: "跟随默认", color = c.text) }
                        DropdownMenu(menu, { menu = false }, containerColor = c.surface) {
                            DropdownMenuItem({ Text("跟随能力默认") }, { state.setTaskOverride(task, null); menu = false })
                            configs.forEach { cf -> DropdownMenuItem({ Text(cf.name + (if (cf.model.isNotBlank()) " · " + cf.model else "")) }, { state.setTaskOverride(task, cf.id); menu = false }) }
                        } }
                }
                val cur2 = ThinkingChoices.of(think, state.taskEffort[task])
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ThinkingChoices.all.forEach { ch -> FilterChip(ch.key == cur2.key, { state.setTaskThinkingChoice(task, ch) }, { Text(if (ch.key == "follow") "思考跟随" else ch.label) }, Modifier.heightIn(min = 48.dp)) }
                }
            }
        }
    }
}


/** 拉取到的模型：可搜索、多选（已添加的预先勾选），一次添加多个。 */
@Composable
fun ModelPicker(all: List<String>, already: List<String>, onDismiss: () -> Unit, onConfirm: (List<String>) -> Unit) {
    val c = LocalYejian.current
    var q by remember { mutableStateOf("") }
    var sel by remember { mutableStateOf(already.toSet()) }
    val shown = remember(q, all) { (already.filter { it !in all } + all).filter { q.isBlank() || it.contains(q.trim(), true) } }
    AlertDialog(onDismiss, containerColor = c.surface, title = { Text("选择要添加的模型") },
        text = { Column {
            OutlinedTextField(q, { q = it }, placeholder = { Text("搜索模型") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("已选 " + sel.size + " · 共 " + all.size, style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.weight(1f))
                TextButton({ sel = sel + shown }, Modifier.heightIn(min = 48.dp)) { Text("全选可见", color = c.text) }
                TextButton({ sel = sel - shown.toSet() }, Modifier.heightIn(min = 48.dp)) { Text("清空", color = c.text2) }
            }
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(shown.size) { i -> val m = shown[i]
                    Row(Modifier.fillMaxWidth().clickable { sel = if (m in sel) sel - m else sel + m }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(m in sel, { sel = if (m in sel) sel - m else sel + m })
                        Text(m, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                    } }
            }
        } },
        confirmButton = { TextButton({ onConfirm((already + all).distinct().filter { it in sel }) }, Modifier.heightIn(min = 48.dp)) { Text("添加所选（" + sel.size + "）", color = c.text) } },
        dismissButton = { TextButton(onDismiss, Modifier.heightIn(min = 48.dp)) { Text("取消", color = c.text2) } })
}
