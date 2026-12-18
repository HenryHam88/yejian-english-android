package app.yejian.english.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.yejian.english.AppState
import app.yejian.english.domain.game.*
import app.yejian.english.ui.game.GamePlayScreen

@Composable
internal fun ReviewGame(state: AppState, ids: List<String>, close: () -> Unit) {
    val choices = remember(ids) {
        ids.mapNotNull { id -> state.book.cards[id]?.takeUnless { it.isDemo || it.excluded }?.let { card ->
            GameWord(card.point.headword, card.senseZh, card.point.pos,
                card.occurrences.firstNotNullOfOrNull(state::resolveOccurrence).orEmpty())
        } }.filter { it.zh.isNotBlank() && it.answer.matches(Regex("[a-z][a-z '-]*")) }.distinctBy { it.key }
    }
    var selected by remember { mutableStateOf(choices) }
    var started by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<GameResult?>(null) }
    if (started && result == null) {
        Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
            key(round) {
                val engine = remember { GameEngine(selected, GamePresets.campaign(1, selected.size)
                    .copy(noLose = true, imagePct = 0, repeatWrong = 0), System.nanoTime()) }
                val meta = remember { SessionMeta("review", "闪卡加练", startedAt = System.currentTimeMillis()) }
                GamePlayScreen(state, engine, remember { arrayOfNulls<android.graphics.Bitmap>(selected.size) }, meta, autoRun = true,
                    onFinished = { r -> if (result == null) { result = r; state.game.recordResult(meta, r) } },
                    onQuitSave = close, onRestart = { round++ })
            }
        }
    } else Dialog(close) {
        YCard {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SectionTitle("闪卡加练")
                val r = result
                if (r == null) {
                    Caption("只练勾选的义项，单独记录拼写成绩。不会改动复习时间或闯关存档。")
                    if (choices.isEmpty()) Caption("本轮没有可拼写的正式卡片。")
                    choices.forEach { w ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Checkbox(w in selected, { selected = if (it) selected + w else selected - w })
                            Text(w.word + " · " + w.zh, Modifier.weight(1f))
                        }
                    }
                    if (selected.isNotEmpty()) PrimaryButton("开始拼写 · ${selected.size} 词") { started = true }
                } else {
                    Text("拼对 ${r.correct} 次 · 漏掉 ${r.missed} 次")
                    r.wrongWords.forEach { Caption(it.word + " · " + it.zh) }
                    QuietButton("再来一次") { round++; result = null }
                }
                QuietButton("返回闪卡") { close() }
            }
        }
    }
}
