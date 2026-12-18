package app.yejian.english.ui

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.yejian.english.*
import app.yejian.english.domain.article.Article
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

@Composable
internal fun Overview(state: AppState, article: Article, close: () -> Unit) {
    BackHandler { close() }
    val v = article.current
    val counts = remember(v) { v.segments.map { it.text.split(Regex("\\s+")).size } }
    val n = counts.sum()
    Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState())) {
        SectionTitle("读前概览")
        Text("约 $n 词 · ${v.paragraphs.size} 段 · ${counts.size} 句")
        Caption("按每分钟 120 词估算，约 ${(n+119)/120} 分钟。含 ${counts.count { it >= 25 }} 个长句（25 词以上）。")
        val load = remember(v) { state.articleLoad(article) }
        Caption("不同词形 ${load.total} 个，熟悉约 ${load.familiar} 个。熟悉度按词形估算，不代表已掌握所有词义。")
        v.segments.firstOrNull()?.let { Text(it.text, Modifier.padding(vertical = 16.dp)) }
        val on by state.overview.collectAsState()
        YChip("新文章先看概览", on) { state.preferOverview(!on) }
        PrimaryButton("进入正文", Modifier.fillMaxWidth()) { close() }
    }
}

@Composable
internal fun SentenceReader(state: AppState, article: Article, paragraph: app.yejian.english.domain.article.Paragraph, close: () -> Unit) {
    val lines = paragraph.segments.map { it.text }
    if (lines.isEmpty()) return
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var index by rememberSaveable { mutableIntStateOf(0) }
    val line = lines[index]
    var speed by rememberSaveable { mutableFloatStateOf(1f) }
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var engine by remember { mutableStateOf<TextToSpeech?>(null) }
    var token by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var ttsNote by remember { mutableStateOf("正在准备系统语音…") }
    fun stop() { token++; playing = false; engine?.stop() }
    fun play() {
        val t = engine ?: return
        t.setSpeechRate(speed)
        playing = t.speak(lines[index], TextToSpeech.QUEUE_FLUSH, null, (++token).toString()) == TextToSpeech.SUCCESS
        ttsNote = if (playing) "" else "朗读失败，请检查系统英文语音包。"
    }
    DisposableEffect(context) {
        state.stopSpeak()
        var t: TextToSpeech? = null
        t = TextToSpeech(context) { status -> scope.launch {
            val speaker = t ?: return@launch
            val voice = if (status == TextToSpeech.SUCCESS) speaker.voices.orEmpty().firstOrNull {
                it.locale.language == "en" && !it.isNetworkConnectionRequired
            } else null
            if (voice != null && speaker.setVoice(voice) == TextToSpeech.SUCCESS) {
                engine = speaker
                ttsNote = ""
            } else ttsNote = "未找到离线英文语音，请在系统设置中安装。"
        } }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onError(id: String?) { scope.launch {
                if (id == token.toString()) { playing = false; ttsNote = "系统朗读出错，可重试。" }
            } }
            override fun onDone(id: String?) { scope.launch {
                if (id != token.toString() || !playing) return@launch
                when {
                    mode == 1 -> play()
                    mode == 2 && index < lines.lastIndex -> { index++; play() }
                    else -> stop()
                }
            } }
        })
        onDispose { stop(); t.shutdown() }
    }
    val source = StudySource(article.id,article.current.versionNo,paragraph.segments[index].id,line)
    val log = state.study
    val turns = log.threads[source].orEmpty()
    val translation = turns.firstOrNull { it.translation }
    var ask by rememberSaveable { mutableStateOf(false) }
    if (ask) {
        StudyWindow(state, remember(source) { log.latest(source) }, article.id, jump = {
            state.studyJump.value = it
            ask = false
            close()
        }) { ask = false }
        return
    }
    Dialog(close) {
        YCard {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Caption("逐句精读 · ${index+1} / ${lines.size}")
                Text(line, Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.titleLarge)
                Row {
                    TextButton({ stop(); index-- }, enabled = index > 0) { Text("上一句") }
                    TextButton({ if (playing) stop() else play() }, enabled = engine != null) { Text(if (playing) "停止" else "朗读") }
                    TextButton({ stop(); index++ }, enabled = index < lines.lastIndex) { Text("下一句") }
                }
                if (ttsNote.isNotBlank()) Caption(ttsNote)
                Row {
                    TextButton({ mode = (mode+1)%3 }) { Text(listOf("单句","循环","连读")[mode]) }
                    TextButton({ speed = when(speed) { 1f -> 1.25f; 1.25f -> 0.75f; else -> 1f } }) { Text("$speed 倍速") }
                }
                translation?.let { StudyAnswer(it.answer) }
                if (source in log.pending) Caption("正在请求 AI，返回后可查看")
                if (translation == null) {
                    Caption("翻译会发送本句，可能收费。查看历史免费。")
                    TextButton({
                        stop()
                        if (state.gameTextConfigured() && state.online) log.send(source, TRANSLATE,false,true)
                        else log.errors[source] = "请检查网络和通用文本模型设置。"
                    },enabled = source !in log.pending) { Text("翻译本句") }
                }
                log.errors[source]?.let { Caption(it) }
                PrimaryButton(if (turns.isEmpty()) "问 AI · 句意与语法" else "继续对话 · ${turns.size} 条回答",Modifier.fillMaxWidth()) { stop(); ask = true }
                QuietButton("返回原文") { close() }
            }
        }
    }
}
