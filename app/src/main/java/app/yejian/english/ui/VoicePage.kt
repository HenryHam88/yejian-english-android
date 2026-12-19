package app.yejian.english.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.ai.*
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.launch

/** 录音接口：生产用 PcmRecorder；测试注入替身。 */
interface VoiceRecorder {
    fun start(): Boolean
    fun stop(): ByteArray
    fun cancel() { stop() }
    val isRunning: Boolean
    val seconds: Float
    val limitReached: Boolean
    val error: String?
}
private class RealRecorder(private val r: PcmRecorder = PcmRecorder()) : VoiceRecorder {
    override fun start() = r.start()
    override fun stop() = r.stop()
    override fun cancel() = r.cancel()
    override val isRunning get() = r.isRunning
    override val seconds get() = r.seconds
    override val limitReached get() = r.limitReached
    override val error get() = r.error
}
var voiceRecorderFactory: () -> VoiceRecorder = { RealRecorder() }

private fun newId(prefix: String) = prefix + "_" + System.currentTimeMillis().toString(36) + (0..999).random()

/** v1.0.22 设置 → 语音：自己的朗读 / 识别服务列表（与「AI 模型」分开），音色、语速、缓存、试听 / 连接测试 / 录一句试试。 */
@Composable
fun VoicePage(state: AppState, onBack: () -> Unit) {
    val c = LocalYejian.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by state.ttsPrefs.collectAsState()
    var ver by remember { mutableIntStateOf(0) }
    val count = remember(ver) { state.ttsCache.count() }
    val bytes = remember(ver) { state.ttsCache.totalBytes() }
    var confirmClear by remember { mutableStateOf(false) }
    var ttsNote by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

    val ttsSel = prefs.ttsServices.firstOrNull { it.id == prefs.ttsServiceId }
    val service = when (prefs.service) { "system" -> "system"; "deepseek" -> "deepseek"; "openai" -> "openai"
        else -> if (ttsSel == null) "system" else if (ttsSel.deepseek) "deepseek" else "openai" }

    /** 识别选了 DeepSeek / OpenAI 兼容但还没有同类识别服务时，从朗读的同类服务复制一份（含密钥）作为独立识别服务。 */
    fun ensureAsr(kind: String) {
        val p = state.ttsPrefs.value
        if (p.asrServices.any { it.deepseek == (kind == "deepseek") }) return
        val src = p.ttsServices.firstOrNull { it.id == p.ttsServiceId && it.deepseek == (kind == "deepseek") } ?: p.ttsServices.firstOrNull { it.deepseek == (kind == "deepseek") } ?: return
        val v = src.copy(id = newId("va"), model = if (src.deepseek) "" else "whisper-1")
        state.setVoiceKey(v, state.voiceKey(src))
        state.setTtsPrefs(state.ttsPrefs.value.copy(asrServices = state.ttsPrefs.value.asrServices + v, asrServiceId = v.id))
    }
    fun pickKind(list: List<VoiceService>, kind: String, currentId: String): String? {
        list.firstOrNull { it.id == currentId && it.deepseek == (kind == "deepseek") }?.let { return it.id }
        // 优先用朗读正在用的那个同类服务
        ttsSel?.let { t -> list.firstOrNull { it.deepseek == (kind == "deepseek") && it.baseUrl == t.baseUrl }?.let { return it.id } }
        return list.firstOrNull { it.deepseek == (kind == "deepseek") }?.id
    }

    SubPage("语音", onBack, "朗读单词、例句和文章用的语音，以及语音识别。这里的服务单独保存，和「AI 模型」互不影响；可以用「从 AI 配置导入」复制一份过来。") {
        SettingsGroup("朗读") {
            Column(Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Default.PlayArrow, "朗读服务", size = 40.dp); Spacer(Modifier.width(11.dp))
                    Text("服务", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Pill("当前：" + when (service) { "system" -> "系统朗读"; "deepseek" -> "DeepSeek"; else -> "OpenAI 兼容" }, Tone.ACCENT)
                }
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    YChip("系统朗读", service == "system") { state.setTtsPrefs(prefs.copy(service = "system")) }
                    YChip("DeepSeek", service == "deepseek") { state.setTtsPrefs(prefs.copy(service = "deepseek", ttsServiceId = pickKind(prefs.ttsServices, "deepseek", prefs.ttsServiceId) ?: "")) }
                    YChip("OpenAI兼容自定义服务", service == "openai") { state.setTtsPrefs(prefs.copy(service = "openai", ttsServiceId = pickKind(prefs.ttsServices, "openai", prefs.ttsServiceId) ?: "")) }
                }
                if (service != "system") {
                    VoiceServiceList(state, forAsr = false, kind = service)
                    val sel = prefs.ttsServices.firstOrNull { it.id == prefs.ttsServiceId && it.deepseek == (service == "deepseek") }
                    if (sel != null) {
                        if (service == "openai") {
                            var v by remember(prefs.openAiVoice) { mutableStateOf(prefs.openAiVoice) }
                            OutlinedTextField(v, { v = it.take(40); state.setTtsPrefs(state.ttsPrefs.value.copy(openAiVoice = it.trim())) }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("音色") }, placeholder = { Text("alloy") }, shape = YFieldShape, colors = yFieldColors())
                        } else {
                            Text("音色", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
                            FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                TtsRequest.DEEPSEEK_VOICES.forEach { (id, label) -> YChip(label, prefs.deepseekVoice == id) { state.setTtsPrefs(state.ttsPrefs.value.copy(deepseekVoice = id)) } }
                            }
                        }
                    }
                } else Caption("用手机系统的朗读。")
            }
        }
        SettingsGroup("语速") {
            Column(Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Default.Refresh, "语速", size = 40.dp); Spacer(Modifier.width(11.dp))
                    Text("语速", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("%.1f×".format(prefs.speed), style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Serif), fontWeight = FontWeight.Bold, color = c.text) }
                Slider(prefs.speed, { state.setTtsPrefs(state.ttsPrefs.value.copy(speed = (it * 10).toInt() / 10f)) }, valueRange = 0.5f..2f, colors = ySliderColors())
                Caption("所有服务都按这个语速播放。")
            }
        }
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("试听一句", Modifier.weight(1f)) { state.speak("Hello! This is a short test of the voice.") }
            SecondaryButton(if (testing) "测试中…" else "连接测试", Modifier.weight(1f), enabled = !testing) {
                testing = true; ttsNote = null
                scope.launch { val r = state.testTts(); ttsNote = (if (r.ok) "连接成功：" else "连接失败：") + r.message; testing = false }
            }
        }
        ttsNote?.let { YResultNote(it.startsWith("连接成功"), it, Modifier.padding(top = 10.dp)) }
        SettingsGroup("语音缓存") {
            SettingsRow("已缓存", count.toString() + " 段 · 占用 " + app.yejian.english.ui.game.fmtBytes(bytes), Icons.Default.DateRange,
                trailing = { Pill(count.toString() + " 段", if (count > 0) Tone.ACCENT else Tone.NEUTRAL) })
            if (confirmClear) {
                Column(Modifier.padding(16.dp)) {
                    Caption("清空后，以后朗读会重新合成。")
                    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        YButton("确认清空", kind = ButtonKind.DESTRUCTIVE, compact = true) { state.ttsCache.clear(); ver++; confirmClear = false }
                        SecondaryButton("取消") { confirmClear = false }
                    }
                }
            } else Column(Modifier.padding(16.dp)) { SecondaryButton("清空语音缓存", Modifier.fillMaxWidth(), enabled = count > 0) { confirmClear = true } }
        }

        // ———————— 语音识别 ————————
        var asrNote by remember { mutableStateOf<String?>(null) }
        var recording by remember { mutableStateOf(false) }
        var recognizing by remember { mutableStateOf(false) }
        var recSec by remember { mutableIntStateOf(0) }
        val recorder = remember { voiceRecorderFactory() }
        var pendingStart by remember { mutableStateOf(false) }
        DisposableEffect(recorder, prefs.asrService, prefs.asrServiceId) {
            onDispose {
                pendingStart = false
                if (recording || recorder.isRunning) {
                    recording = false
                    recorder.cancel()
                }
            }
        }
        fun recognize(wav: ByteArray) {
            recognizing = true
            scope.launch {
                val r = state.asrTranscribe(wav)
                recognizing = false
                val head = if (recorder.limitReached) "已到上限（120 秒 / 8 MB），自动停止。" else ""
                asrNote = head + r.fold({ "识别结果：" + it.ifBlank { "（没有听清）" } }, { "识别失败：" + (it.message ?: "未知错误") })
            }
        }
        fun startRec() {
            asrNote = null
            if (prefs.asrService == "system") {
                recognizing = true
                systemRecognize(ctx) { r -> recognizing = false; asrNote = r.fold({ "识别结果：" + it.ifBlank { "（没有听清）" } }, { "识别失败：" + (it.message ?: "") }) }
            } else if (prefs.asrServices.none { it.id == prefs.asrServiceId }) {
                asrNote = "请先选择服务商"
            } else if (recorder.start()) { recording = true; recSec = 0 } else asrNote = recorder.error ?: "打不开麦克风"
        }
        val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok && pendingStart) startRec() else if (!ok) asrNote = "没有录音权限，无法识别"; pendingStart = false }
        fun tryStart() {
            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRec() else { pendingStart = true; perm.launch(Manifest.permission.RECORD_AUDIO) }
        }
        fun stopAndRecognize() {
            if (!recording) return
            recording = false
            val wav = recorder.stop()
            if (recorder.error != null || wav.size <= 44) {
                asrNote = recorder.error ?: "没有录到声音，请重试"
                return
            }
            if (recorder.limitReached) asrNote = "已到上限（120 秒 / 8 MB），自动停止。"
            recognize(wav)
        }
        LaunchedEffect(recording) { while (recording) { kotlinx.coroutines.delay(250); recSec = recorder.seconds.toInt(); if (!recorder.isRunning) stopAndRecognize() } }

        SettingsGroup("语音识别") {
            Column(Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Default.Search, "语音识别服务", size = 40.dp); Spacer(Modifier.width(11.dp))
                    Text("服务", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Pill("当前：" + when (prefs.asrService) { "system" -> "系统识别"; "deepseek" -> "DeepSeek"; else -> "OpenAI 兼容" }, Tone.ACCENT)
                }
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    YChip("系统识别", prefs.asrService == "system") { state.setTtsPrefs(prefs.copy(asrService = "system")) }
                    YChip("DeepSeek", prefs.asrService == "deepseek") { ensureAsr("deepseek"); val p = state.ttsPrefs.value; state.setTtsPrefs(p.copy(asrService = "deepseek", asrServiceId = pickKind(p.asrServices, "deepseek", p.asrServiceId) ?: "")) }
                    YChip("OpenAI兼容", prefs.asrService == "openai") { ensureAsr("openai"); val p = state.ttsPrefs.value; state.setTtsPrefs(p.copy(asrService = "openai", asrServiceId = pickKind(p.asrServices, "openai", p.asrServiceId) ?: "")) }
                }
                if (prefs.asrService != "system") {
                    VoiceServiceList(state, forAsr = true, kind = prefs.asrService)
                    Caption("录音格式：16kHz 单声道 16 位 WAV，最长 120 秒、最大 8 MB。", Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(999.dp))
                    .background(if (recording) c.clay else c.hero)
                    .clickable(enabled = !recognizing, role = Role.Button) { if (recording) stopAndRecognize() else tryStart() }
                    .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    if (recognizing) CircularProgressIndicator(Modifier.size(17.dp), color = c.onHero, strokeWidth = 2.dp)
                    else Box(Modifier.size(12.dp).clip(CircleShape).background(c.onHero))
                    Spacer(Modifier.width(9.dp))
                    Text(when { recording -> "停止并识别（" + recSec + " 秒）"; recognizing -> "识别中…"; else -> "录一句试试" },
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = c.onHero)
                }
                asrNote?.let { YResultNote(it.contains("识别结果") && !it.contains("识别失败"), it, Modifier.padding(top = 10.dp)) }
            }
        }
        Spacer(Modifier.height(32.dp))
    }
    DisposableEffect(Unit) { onDispose { state.stopSpeak() } }
}

/** 某一类（DeepSeek / OpenAI 兼容）的服务列表：选择、编辑地址 / 密钥 / 模型、添加、从 AI 配置导入、删除。 */
@Composable
private fun VoiceServiceList(state: AppState, forAsr: Boolean, kind: String) {
    val c = LocalYejian.current
    val prefs by state.ttsPrefs.collectAsState()
    val all = if (forAsr) prefs.asrServices else prefs.ttsServices
    val selId = if (forAsr) prefs.asrServiceId else prefs.ttsServiceId
    val list = all.filter { it.deepseek == (kind == "deepseek") }
    fun save(newAll: List<VoiceService>, newSel: String) {
        val p = state.ttsPrefs.value
        state.setTtsPrefs(if (forAsr) p.copy(asrServices = newAll, asrServiceId = newSel) else p.copy(ttsServices = newAll, ttsServiceId = newSel))
    }
    Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("服务商", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (list.isNotEmpty()) Pill("已添加 " + list.size + " 个", Tone.NEUTRAL)
    }
    if (list.isEmpty()) Caption("还没有" + (if (kind == "deepseek") " DeepSeek " else " OpenAI 兼容的 ") + "服务，点下面「添加」或「从 AI 配置导入」。", Modifier.padding(top = 4.dp))
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        list.forEach { v -> YChip(v.name, v.id == selId) { save(all, v.id) } }
    }
    val sel = list.firstOrNull { it.id == selId }
    if (sel != null) {
        var url by remember(sel.id) { mutableStateOf(sel.baseUrl) }
        var key by remember(sel.id) { mutableStateOf("") }
        var model by remember(sel.id) { mutableStateOf(sel.model) }
        var keySet by remember(sel.id, sel.baseUrl) { mutableStateOf(state.voiceKey(sel).isNotBlank()) }
        OutlinedTextField(url, { url = it.take(200); save(all.map { v -> if (v.id == sel.id) v.copy(baseUrl = it.trim()) else v }, selId) }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("接口地址") }, shape = YFieldShape, colors = yFieldColors())
        OutlinedTextField(key, { key = it.take(300); state.setVoiceKey(sel, it); keySet = it.isNotBlank() }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
            label = { Text(if (keySet) "密钥（已保存，输入可替换）" else "密钥") }, visualTransformation = PasswordVisualTransformation(), shape = YFieldShape, colors = yFieldColors())
        if (!sel.deepseek) OutlinedTextField(model, { model = it.take(60); save(all.map { v -> if (v.id == sel.id) v.copy(model = it.trim()) else v }, selId) }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
            label = { Text("模型") }, placeholder = { Text(if (forAsr) "whisper-1" else "tts-1") }, shape = YFieldShape, colors = yFieldColors())
        if (forAsr) {
            var note by remember(sel.id) { mutableStateOf<String?>(null) }
            var busy by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            SecondaryButton(if (busy) "测试中…" else "识别连接测试", Modifier.padding(top = 8.dp), enabled = !busy) {
                busy = true; note = null
                scope.launch {
                    val r = state.asrTranscribe(pcmToWav(ByteArray(16000), 16000))
                    note = r.fold({ "连接成功：服务已响应" }, { "连接失败：" + (it.message ?: "") }); busy = false
                }
            }
            note?.let { YResultNote(it.startsWith("连接成功"), it, Modifier.padding(top = 8.dp)) }
        }
    }
    var importOpen by remember { mutableStateOf(false) }
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SecondaryButton("添加" + (if (kind == "deepseek") " DeepSeek" else "自定义服务")) {
            val v = VoiceService(newId(if (forAsr) "va" else "vt"), kind, if (kind == "deepseek") "DeepSeek" else "自定义服务", if (kind == "deepseek") "https://api.deepseek.com" else "", if (kind == "deepseek") "" else if (forAsr) "whisper-1" else "tts-1")
            save(all + v, v.id)
        }
        SecondaryButton("从 AI 配置导入") { importOpen = !importOpen }
        if (sel != null) YButton("删除", kind = ButtonKind.DESTRUCTIVE, compact = true) { state.setVoiceKey(sel, ""); save(all.filter { it.id != sel.id }, "") }
    }
    if (importOpen) {
        val src = state.aiBook.providers.filter { TtsRequest.isDeepSeek(it.kind, it.baseUrl) == (kind == "deepseek") }
        Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(20.dp)).background(c.raised).border(1.dp, c.line, RoundedCornerShape(20.dp)).padding(14.dp)) {
        Caption("选一个「AI 模型」里的服务商，复制它的地址和密钥作为独立的一份：", Modifier.padding(top = 6.dp))
        if (src.isEmpty()) Caption("「AI 模型」里没有这类服务商。")
        FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            src.forEach { p -> YChip(p.name, false) {
                val v = VoiceService(newId(if (forAsr) "va" else "vt"), kind, p.name, p.baseUrl, if (kind == "deepseek") "" else if (forAsr) "whisper-1" else "tts-1")
                state.setVoiceKey(v, state.providerKey(p.id))
                save(all + v, v.id); importOpen = false
            } }
        }
        }
    }
}
