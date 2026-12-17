package app.yejian.english.ui.game

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.isActive

/**
 * 开发用帧率浮层：每 0.5 秒刷新一次文字（不每帧重组）。
 * v1.0.19 加「最长」：这 0.5 秒里最长的一帧（毫秒），括号里是开着浮层以来最长的一帧。卡顿时这个数字会跳到几十毫秒。
 * 掉帧 = 两帧间隔超过屏幕刷新周期 1.5 倍时少掉的帧数（按设备实际刷新率算，60/90/120Hz 都对）。
 */
@Composable
fun FpsOverlay(modifier: Modifier = Modifier, preview: String? = null) {
    val view = LocalView.current
    var text by remember { mutableStateOf(preview ?: "FPS …") }
    if (preview == null) LaunchedEffect(Unit) {
        var hz = view.display?.refreshRate ?: 60f
        var period = 1e9 / hz
        var last = -1L; var winStart = -1L; var frames = 0; var dropped = 0; var totalDropped = 0; var longest = 0L; var longestAll = 0L
        while (isActive) {
            withFrameNanos { t ->
                if (last >= 0) { val d = t - last; frames++; if (d > longest) longest = d; if (d > longestAll) longestAll = d; if (d > period * 1.5) { val n = (d / period).toInt() - 1; dropped += n; totalDropped += n } }
                if (winStart < 0) winStart = t
                last = t
                if (t - winStart >= 500_000_000L) {
                    val fps = frames * 1e9 / (t - winStart)
                    text = fpsLabel(fps.toInt(), hz.toInt(), dropped, totalDropped, longest / 1e6, longestAll / 1e6)
                    // 动态刷新率可能在浮层打开后变化，每个统计窗口重新采样。
                    hz = view.display?.refreshRate?.takeIf { it > 0f } ?: hz
                    period = 1e9 / hz
                    frames = 0; dropped = 0; longest = 0L; winStart = t
                }
            }
        }
    }
    val c = LocalYejian.current
    val shape = RoundedCornerShape(999.dp)
    Text(text, modifier.clip(shape).background(Color(0xFF2A2118).copy(alpha = 0.82f)).border(1.dp, c.onHero.copy(alpha = 0.18f), shape).padding(horizontal = 10.dp, vertical = 4.dp),
        color = c.onHero, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
}

/** 浮层文字：FPS 实际/刷新率 · 掉帧 · 累计 · 最长一帧（毫秒，括号里是累计最长）。 */
fun fpsLabel(fps: Int, hz: Int, dropped: Int, totalDropped: Int, longestMs: Double, longestAllMs: Double): String =
    "FPS " + fps + "/" + hz + " · 掉帧 " + dropped + " · 累计 " + totalDropped + "\n最长 " + longestMs.toInt() + "ms（累计 " + longestAllMs.toInt() + "ms）"
