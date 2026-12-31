package app.yejian.english.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

private data class BackdropSource(
    val bitmap: ImageBitmap?,
    @DrawableRes val fallbackRes: Int,
)

/**
 * 每日轮换动态摄影背景：
 * - 支持联网每日精选摄影（ImageBitmap）与离线内置静物摄影（@DrawableRes）无缝切换；
 * - 700ms 柔和平滑 Crossfade；
 * - GPU 层级轻柔 Ken Burns 慢推拉呼吸动态（graphicsLayer，零逐帧重组）。
 */
@Composable
fun DailyDynamicBackdrop(
    bitmap: ImageBitmap?,
    @DrawableRes fallbackRes: Int,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    scrimBrush: Brush? = null,
    imageAlpha: Float = 1f,
    enableMotion: Boolean = true,
) {
    val transition = rememberInfiniteTransition(label = "dailyKenBurns")
    val scale by transition.animateFloat(
        initialValue = 1.03f,
        targetValue = 1.11f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 22_000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "kenBurnsScale",
    )
    val driftDp by transition.animateFloat(
        initialValue = -10f,
        targetValue = 10f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 26_000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "kenBurnsDriftX",
    )
    val driftPx = with(LocalDensity.current) { driftDp.dp.toPx() }

    Box(modifier = modifier.clipToBounds()) {
        Crossfade(
            targetState = BackdropSource(bitmap, fallbackRes),
            animationSpec = tween(durationMillis = 700),
            modifier = Modifier.fillMaxSize(),
            label = "dailyBackdropFade",
        ) { target ->
            val motionModifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (enableMotion) {
                        scaleX = scale
                        scaleY = scale
                        translationX = driftPx
                    }
                }
            if (target.bitmap != null) {
                Image(
                    bitmap = target.bitmap,
                    contentDescription = contentDescription,
                    modifier = motionModifier,
                    contentScale = ContentScale.Crop,
                    alpha = imageAlpha,
                )
            } else {
                Image(
                    painter = painterResource(target.fallbackRes),
                    contentDescription = contentDescription,
                    modifier = motionModifier,
                    contentScale = ContentScale.Crop,
                    alpha = imageAlpha,
                )
            }
        }
        if (scrimBrush != null) {
            Box(Modifier.fillMaxSize().background(scrimBrush))
        }
    }
}
