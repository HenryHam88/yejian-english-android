package app.yejian.english.ui.game

import androidx.compose.foundation.background
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

import androidx.compose.ui.text.font.FontWeight

@Composable
private fun DrawOption(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium,
            color = LocalYejian.current.text)
        Switch(value, change, colors = ySwitchColors())
    }
}

@Composable
private fun DrawMetric(label: String, value: Int, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value.toString(), color = LocalYejian.current.text, fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.titleMedium)
        Caption(label)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DrawDialog(state: AppState, label: String, total: Int, done: Int, pictured: Int, visible: Int,
               onDismiss: () -> Unit, preview: (DrawPrefs, Boolean) -> WordDraw.Result,
               onDraw: (DrawPrefs, WordDraw.Result) -> Unit) {
    val c = LocalYejian.current
    val prefs by state.game.drawPrefs.collectAsState()
    val presets = listOf(10, 20, 30, 50)
    var count by remember { mutableIntStateOf(prefs.lastCount) }
    var custom by remember { mutableStateOf(if (prefs.lastCount in presets) "" else prefs.lastCount.toString()) }
    var customMode by remember { mutableStateOf(prefs.lastCount !in presets) }
    var review by remember { mutableIntStateOf(prefs.reviewPct) }
    var images by remember { mutableStateOf(prefs.preferImages) }
    val n = if (customMode) custom.toIntOrNull() ?: 0 else count
    var exclude by remember { mutableStateOf(prefs.excludeSaved) }
    var repeatWords by remember { mutableStateOf(prefs.allowRepeat) }
    var confirm by remember { mutableStateOf(false) }
    val options = DrawPrefs(review, images, n, exclude, repeatWords)
    val exhausted = total > 0 && done == total && !repeatWords && review < 100
    var result by remember(options, exhausted) { mutableStateOf<WordDraw.Result?>(null) }
    LaunchedEffect(options, exhausted) {
        if (n > 0) result = withContext(Dispatchers.Default) { preview(options, exhausted) }
    }
    val ready = result
    val actual = ready?.picked?.size ?: 0
    if (confirm && ready != null) {
        AlertDialog(onDismissRequest = { confirm = false }, containerColor = c.surface,
            title = { Text("开始新一轮？") },
            text = { Text("当前来源的 $total 个词都已抽过。重新洗牌会重置这些词在其他来源中的已抽标记，保留已选、词单和拼写记录。") },
            confirmButton = { TextButton({ onDraw(options, ready) }) { Text("重新洗牌") } },
            dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
        return
    }
    AlertDialog(onDismissRequest = onDismiss, title = {
            Column {
                Text("随机抽", fontWeight = FontWeight.Bold)
                Caption(when {
                    n <= 0 -> "请输入抽取数量"
                    ready == null -> "正在计算可抽数量…"
                    actual == 0 -> "没有可抽的词，请检查已选、词单排除和复习比例"
                    else -> (if (exhausted) "重新洗牌后" else "本次") + "可抽 $actual / $n 个 · 复习 ${ready.review} · 新词 ${ready.fresh}" +
                        (if (ready.reused > 0) " · 重抽 ${ready.reused}" else "")
                })
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Caption(label)
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)
                    .background(c.track.copy(alpha = 0.5f), RoundedCornerShape(18.dp)).padding(vertical = 10.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        DrawMetric("去重总数", total, Modifier.weight(1f))
                        DrawMetric("本轮已抽", done, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth()) {
                        DrawMetric("剩余未抽", total - done, Modifier.weight(1f))
                        DrawMetric("已有配图", pictured, Modifier.weight(1f))
                    }
                }
                Caption("当前范围 $visible 个词，已勾选的词不会再抽。")
                Spacer(Modifier.height(10.dp))
                Text("抽多少个", style = MaterialTheme.typography.bodyLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = c.text)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { p -> YChip(p.toString(), !customMode && count == p) { customMode = false; count = p } }
                    YChip("自定义", customMode) { customMode = true }
                }
                if (customMode) OutlinedTextField(custom, { custom = it.filter { ch -> ch.isDigit() }.take(4) }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    singleLine = true, placeholder = { Text("输入个数") }, shape = RoundedCornerShape(16.dp), colors = yFieldColors(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Spacer(Modifier.height(12.dp))
                Text("复习占比", color = c.text, fontWeight = FontWeight.SemiBold)
                Caption("$review% 复习 · ${100 - review}% 新词")
                Slider(review.toFloat(), { review = (Math.round(it / 5f) * 5).coerceIn(0, 100) }, valueRange = 0f..100f, steps = 19, colors = ySliderColors())
                Caption("复习只抽到期词，可包含已抽词。两类各按比例抽取，不足时少抽。")
                Spacer(Modifier.height(6.dp))
                DrawOption("优先选已有配图的词", images) { images = it }
                DrawOption("排除已有词单中的词", exclude) { exclude = it }
                DrawOption("允许重复抽取", repeatWords) { repeatWords = it }
                Caption("重复抽取只用于补足新词，仍会优先选未抽过的词。")
            }
        },
        confirmButton = { YButton(if (exhausted) "新一轮" else "抽取", kind = ButtonKind.PRIMARY,
            compact = true, enabled = actual > 0) {
            if (exhausted) confirm = true else if (ready != null) onDraw(options, ready)
        } },
        dismissButton = { YButton("取消", kind = ButtonKind.SECONDARY, compact = true, onClick = onDismiss) },
        containerColor = c.surface, shape = RoundedCornerShape(28.dp))
}
