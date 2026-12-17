package app.yejian.english.ui.game

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.domain.game.*
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian

/** 「随机抽」对话框：个数（10/20/30/50 或自定义）、复习占比、优先已有配图、各来源的抽牌进度。 */
@Composable
fun DrawDialog(state: AppState, sourceLabels: List<Pair<String, String>>, poolSize: Int, sourceSize: Int, onDismiss: () -> Unit,
               onDraw: (count: Int, reviewPct: Int, preferImages: Boolean) -> Unit) {
    val c = LocalYejian.current
    val prefs by state.game.drawPrefs.collectAsState()
    val ver by state.game.drawVersion.collectAsState()
    val presets = listOf(10, 20, 30, 50)
    var count by remember { mutableIntStateOf(prefs.lastCount) }
    var custom by remember { mutableStateOf(if (prefs.lastCount in presets) "" else prefs.lastCount.toString()) }
    var customMode by remember { mutableStateOf(prefs.lastCount !in presets) }
    var review by remember { mutableIntStateOf(prefs.reviewPct) }
    var images by remember { mutableStateOf(prefs.preferImages) }
    val n = if (customMode) custom.toIntOrNull() ?: 0 else count
    AlertDialog(onDismissRequest = onDismiss, title = { Text("随机抽", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Caption("从当前来源（搜索后的 " + poolSize + " 个词）里抽，抽到的词加进已选。")
                Spacer(Modifier.height(10.dp))
                Text("抽多少个", style = MaterialTheme.typography.bodyLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = c.text)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { p -> YChip(p.toString(), !customMode && count == p) { customMode = false; count = p } }
                    YChip("自定义", customMode) { customMode = true }
                }
                if (customMode) OutlinedTextField(custom, { custom = it.filter { ch -> ch.isDigit() }.take(4) }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    singleLine = true, placeholder = { Text("输入个数") }, shape = RoundedCornerShape(16.dp), colors = yFieldColors(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("复习占比", style = MaterialTheme.typography.bodyLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f))
                    Text(review.toString() + "% 复习 · " + (100 - review) + "% 新词", color = c.text, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                        modifier = Modifier.background(c.track, RoundedCornerShape(999.dp)).padding(horizontal = 10.dp, vertical = 3.dp))
                }
                Slider(review.toFloat(), { review = (Math.round(it / 5f) * 5).coerceIn(0, 100) }, valueRange = 0f..100f, steps = 19, colors = ySliderColors())
                Caption("复习：拼错过或还没掌握的词；连续拼对的词过一段时间再出现。复习词不够就用新词补。")
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("优先选已有配图的词", style = MaterialTheme.typography.bodyLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f))
                    Switch(images, { images = it }, colors = ySwitchColors())
                }
                Spacer(Modifier.height(8.dp))
                Column(Modifier.fillMaxWidth().background(c.track.copy(alpha = 0.5f), RoundedCornerShape(20.dp)).border(1.dp, c.line.copy(alpha = 0.65f), RoundedCornerShape(20.dp)).padding(14.dp)) {
                    sourceLabels.forEach { (key, label) ->
                        val d = ver.let { state.game.deck(key) }
                        val (done, total0) = WordDraw.progress(d); val total = if (total0 > 0) total0 else sourceSize
                        Caption(label + " 已抽 " + done + "/" + total + (if (d != null && d.cycle > 0) " · 第 " + (d.cycle + 1) + " 轮" else ""))
                    }
                    Caption("每个来源按洗好的顺序抽，抽完一整轮才重新洗牌，不会重复。", Modifier.padding(top = 4.dp))
                }
            }
        },
        confirmButton = { YButton("抽取", kind = ButtonKind.PRIMARY, compact = true, enabled = n > 0) { onDraw(n, review, images) } },
        dismissButton = { YButton("取消", kind = ButtonKind.SECONDARY, compact = true, onClick = onDismiss) },
        containerColor = c.surface, shape = RoundedCornerShape(28.dp))
}
