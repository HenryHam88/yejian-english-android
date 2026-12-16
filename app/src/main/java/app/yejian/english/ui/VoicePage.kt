package app.yejian.english.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.ai.*
import app.yejian.english.ai.config.AiUse
import app.yejian.english.ai.config.ModelChoice
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** v1.0.21 设置 → 语音：朗读（TTS）和识别（ASR）的服务、音色、语速、缓存、试听 / 连接测试 / 录一句试试。 */
@Composable
fun VoicePage(state: AppState, onBack: () -> Unit) {
    val c = LocalYejian.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by state.ttsPrefs.collectAsState()
    state.aiVersion.collectAsState().value
    val providers = state.aiBook.providers
    var ver by remember { mutableIntStateOf(0) }
    val count = remember(ver) { state.ttsCache.count() }
    val bytes = remember(ver) { state.ttsCache.totalBytes() }
    var confirmClear by remember { mutableStateOf(false) }
    var ttsNote by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

    val assigned = state.aiBook.resolved(AiUse.TTS)
    // 旧数据迁移：没选过服务时，跟随「AI 模型」里原来的语音选择；配置过就继续用它
    val service = when (prefs.service) { "system" -> "system"; "deepseek" -> "deepseek"; "openai" -> "openai"
        else -> if (assigned.providerId == null) "system" else if (TtsRequest.isDeepSeek(assigned.kind, assigned.baseUrl)) "deepseek" else "openai" }
    val current = providers.firstOrNull { it.id == assigned.providerId }

    SubPage("语音", onBack, "朗读单词、例句和文章用的语音，以及语音识别。服务商和密钥沿用「AI 模型」里添加的。") {
        SettingsGroup("朗读") {
            Column(Modifier.padding(16.dp)) {
                Text("服务", style = MaterialTheme.typography.bodyLarge)
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    YChip("系统朗读", service == "system") { state.setTtsPrefs(prefs.copy(service = "system")) }
                    YChip("DeepSeek", service == "deepseek") { state.setTtsPrefs(prefs.copy(service = "deepseek")) }
                    YChip("OpenAI兼容自定义服务", service == "openai") { state.setTtsPrefs(prefs.copy(service = "openai")) }
                }
                if (service != "system") {
                    val list = providers.filter { TtsRequest.isDeepSeek(it.kind, it.baseUrl) == (service == "deepseek") }
                    Text("服务商", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 14.dp))
                    if (list.isEmpty()) Caption("还没有" + (if (service == "deepseek") " DeepSeek " else " OpenAI 兼容的 ") + "服务商，请先在「设置 → AI 模型」里添加（含密钥）。")
                    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.forEach { p -> YChip(p.name, current?.id == p.id) {
                            val model = if (TtsRequest.isDeepSeek(p.kind, p.baseUrl)) p.models.firstOrNull { it.contains("tts") } ?: "tts" else p.models.firstOrNull { it.contains("tts") } ?: "tts-1"
                            state.aiBook.setAssignment(AiUse.TTS, ModelChoice(p.id, model)); state.saveAiBook(); state.aiVersion.value++
                        } }
                    }
                    if (current != null && current.id in list.map { it.id }) {
                        Caption(current.baseUrl, Modifier.padding(top = 6.dp))
                        if (service == "openai") {
                            var m by remember(assigned.model) { mutableStateOf(assigned.model) }
                            OutlinedTextField(m, { m = it.take(60); state.aiBook.setAssignment(AiUse.TTS, ModelChoice(current.id, it.trim())); state.saveAiBook() }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("模型") }, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                            var v by remember(prefs.openAiVoice) { mutableStateOf(prefs.openAiVoice) }
                            OutlinedTextField(v, { v = it.take(40); state.setTtsPrefs(prefs.copy(openAiVoice = it.trim())) }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("音色") }, placeholder = { Text("alloy") }, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                        } else {
                            Text("音色", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
                            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TtsRequest.DEEPSEEK_VOICES.forEach { (id, label) -> YChip(label, prefs.deepseekVoice == id) { state.setTtsPrefs(prefs.copy(deepseekVoice = id)) } }
                            }
                        }
                    }
                } else Caption("用手机系统的朗读。")
            }
        }
        SettingsGroup("语速") {
            Column(Modifier.padding(16.dp)) {
                Row { Text("语速", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f)); Text("%.1f×".format(prefs.speed), color = c.text2) }
                Slider(prefs.speed, { state.setTtsPrefs(prefs.copy(speed = (it * 10).toInt() / 10f)) }, valueRange = 0.5f..2f, colors = SliderDefaults.colors(thumbColor = c.text, activeTrackColor = c.text, inactiveTrackColor = c.line))
                Caption("所有服务都按这个语速播放。")
            }
        }
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("试听一句", Modifier.weight(1f)) { state.speak("Hello! This is a short test of the voice.") }
            SecondaryButton(if (testing) "测试中…" else "连接测试", Modifier.weight(1f), enabled = !testing) {
                testing = true; ttsNote = null
                scope.launch { val r = state.testTts(); ttsNote = (if (r.ok) "连接成功：" else "连接失败：") + r.message; testing = false }
            }
        }
        ttsNote?.let { Caption(it, Modifier.padding(top = 6.dp)) }
        SettingsGroup("语音缓存") {
            SettingsRow("已缓存", count.toString() + " 段 · 占用 " + app.yejian.english.ui.game.fmtBytes(bytes))
            if (confirmClear) {
                Column(Modifier.padding(16.dp)) {
                    Caption("清空后，以后朗读会重新合成。")
                    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SecondaryButton("确认清空") { state.ttsCache.clear(); ver++; confirmClear = false }
                        SecondaryButton("取消") { confirmClear = false }
                    }
                }
            } else Column(Modifier.padding(16.dp)) { SecondaryButton("清空语音缓存", Modifier.fillMaxWidth(), enabled = count > 0) { confirmClear = true } }
        }

        // ———————— 语音识别 ————————
        var asrNote by remember { mutableStateOf<String?>(null) }
        var recording by remember { mutableStateOf(false) }
        var recognizing by remember { mutableStateOf(false) }
        val recorder = remember { PcmRecorder() }
        var pendingStart by remember { mutableStateOf(false) }
        fun startRec() {
            asrNote = null
            if (prefs.asrService == "system") {
                recognizing = true
                systemRecognize(ctx) { r -> recognizing = false; asrNote = r.fold({ "识别结果：" + it.ifBlank { "（没有听清）" } }, { "识别失败：" + (it.message ?: "") }) }
            } else if (recorder.start()) { recording = true } else asrNote = recorder.error ?: "打不开麦克风"
        }
        val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok && pendingStart) startRec() else if (!ok) asrNote = "没有录音权限，无法识别"; pendingStart = false }
        fun tryStart() {
            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRec() else { pendingStart = true; perm.launch(Manifest.permission.RECORD_AUDIO) }
        }
        fun stopAndRecognize() {
            recording = false
            val wav = recorder.stop()
            if (recorder.limitReached) asrNote = "已到上限（120 秒 / 8 MB），自动停止。"
            recognizing = true
            scope.launch {
                val r = state.asrTranscribe(wav)
                recognizing = false
                asrNote = r.fold({ "识别结果：" + it.ifBlank { "（没有听清）" } }, { "识别失败：" + (it.message ?: "未知错误") })
            }
        }
        LaunchedEffect(recording) { while (recording) { kotlinx.coroutines.delay(250); if (!recorder.isRunning) { stopAndRecognize() } } }

        SettingsGroup("语音识别") {
            Column(Modifier.padding(16.dp)) {
                Text("服务", style = MaterialTheme.typography.bodyLarge)
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    YChip("系统识别", prefs.asrService == "system") { state.setTtsPrefs(prefs.copy(asrService = "system")) }
                    YChip("DeepSeek", prefs.asrService == "deepseek") { state.setTtsPrefs(prefs.copy(asrService = "deepseek")) }
                    YChip("OpenAI兼容", prefs.asrService == "openai") { state.setTtsPrefs(prefs.copy(asrService = "openai")) }
                }
                if (prefs.asrService != "system") {
                    val list = providers.filter { TtsRequest.isDeepSeek(it.kind, it.baseUrl) == (prefs.asrService == "deepseek") }
                    if (list.isEmpty()) Caption("还没有可用的服务商，请先在「设置 → AI 模型」里添加（含密钥）。", Modifier.padding(top = 8.dp))
                    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.forEach { p -> YChip(p.name, prefs.asrProviderId == p.id) { state.setTtsPrefs(prefs.copy(asrProviderId = p.id)) } }
                    }
                    if (prefs.asrService == "openai") {
                        var m by remember(prefs.asrModel) { mutableStateOf(prefs.asrModel) }
                        OutlinedTextField(m, { m = it.take(60); state.setTtsPrefs(prefs.copy(asrModel = it.trim())) }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("模型") }, placeholder = { Text("whisper-1") }, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                    }
                    Caption("录音格式：16kHz 单声道 16 位 WAV，最长 120 秒、最大 8 MB。", Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.height(10.dp))
                SecondaryButton(when { recording -> "停止并识别（" + recorder.seconds.toInt() + " 秒）"; recognizing -> "识别中…"; else -> "录一句试试" }, Modifier.fillMaxWidth(), enabled = !recognizing) {
                    if (recording) stopAndRecognize() else tryStart()
                }
                asrNote?.let { Caption(it, Modifier.padding(top = 6.dp)) }
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}
