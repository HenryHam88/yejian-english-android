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
import kotlinx.coroutines.isActive

/**
 * 开发用帧率浮层：每 0.5 秒刷新一次文字（不每帧重组）。
 * 掉帧 = 两帧间隔超过屏幕刷新周期 1.5 倍时少掉的帧数（按设备实际刷新率算，60/90/120Hz 都对）。
 */
@Composable
fun FpsOverlay(modifier: Modifier = Modifier) {
    val view = LocalView.current
    var text by remember { mutableStateOf("FPS …") }
    LaunchedEffect(Unit) {
        val hz = (view.display?.refreshRate ?: 60f).coerceIn(30f, 240f)
        val period = 1e9 / hz
        var last = -1L; var winStart = -1L; var frames = 0; var dropped = 0; var totalDropped = 0
        while (isActive) {
            withFrameNanos { t ->
                if (last >= 0) { val d = t - last; frames++; if (d > period * 1.5) { val n = (d / period).toInt() - 1; dropped += n; totalDropped += n } }
                if (winStart < 0) winStart = t
                last = t
                if (t - winStart >= 500_000_000L) {
                    val fps = frames * 1e9 / (t - winStart)
                    text = "FPS " + fps.toInt() + "/" + hz.toInt() + " · 掉帧 " + dropped + " · 累计 " + totalDropped
                    frames = 0; dropped = 0; winStart = t
                }
            }
        }
    }
    val shape = RoundedCornerShape(8.dp)
    Text(text, modifier.clip(shape).background(Color(0xCC131312)).border(1.dp, Color(0xFF2E2D2A), shape).padding(horizontal = 8.dp, vertical = 3.dp),
        color = Color(0xFFEDEBE6), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
}
