package app.yejian.english.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import app.yejian.english.BackdropPhoto
import app.yejian.english.DailyBackdropStore

internal val LocalDailyBackdrop = staticCompositionLocalOf<DailyBackdropStore?> { null }
internal val LocalBackdropPreview = staticCompositionLocalOf<(BackdropPhoto) -> Unit> { {} }

internal data class DailySlotPhoto(
    val photo: BackdropPhoto,
    val bitmap: ImageBitmap?,
    val fallbackRes: Int,
)

@Composable
internal fun rememberDailySlot(
    store: DailyBackdropStore,
    slot: Int = 0,
    thumbnail: Boolean = false,
): DailySlotPhoto {
    val state by store.state.collectAsState()
    LaunchedEffect(store) { store.refreshIfNeeded() }
    val photo = remember(state, slot) { state.photoForSlot(slot) }
    val immediate = if (!thumbnail && slot == 0 && state.bitmap != null) state.bitmap
        else store.cachedBitmap(photo, thumbnail)
    val loaded by produceState<Pair<String, ImageBitmap?>?>(initialValue = null, store, photo, thumbnail) {
        value = photo.id to (immediate ?: store.loadBitmap(photo, thumbnail))
    }
    val bitmap = immediate ?: loaded?.takeIf { it.first == photo.id }?.second
    return DailySlotPhoto(photo, bitmap, state.fallbackForSlot(slot).localRes)
}

@Composable
internal fun rememberAsyncBackdropBitmap(store: DailyBackdropStore, photo: BackdropPhoto, thumbnail: Boolean): ImageBitmap? {
    val cached = store.cachedBitmap(photo, thumbnail)
    val loaded by produceState<Pair<BackdropPhoto, ImageBitmap?>?>(null, store, photo, thumbnail) {
        value = photo to (cached ?: store.loadBitmap(photo, thumbnail))
    }
    return cached ?: loaded?.takeIf { it.first == photo }?.second
}

/** 单指点击保持原有动作，长按打开图片预览。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.backdropClicks(photo: BackdropPhoto?, onClick: () -> Unit): Modifier {
    val preview = LocalBackdropPreview.current
    if (photo == null) return this.combinedClickable(onClick = onClick)
    return this.combinedClickable(
        onClick = onClick,
        onLongClick = { preview(photo) },
        onLongClickLabel = "预览配图",
    )
}

internal fun Modifier.backdropLongPress(photo: BackdropPhoto?, preview: (BackdropPhoto) -> Unit): Modifier {
    if (photo == null) return this
    return this
        .pointerInput(photo) {
            detectTapGestures(onLongPress = { preview(photo) })
        }
        .semantics {
            customActions = listOf(CustomAccessibilityAction("预览配图") { preview(photo); true })
        }
}

@Composable
internal fun DailySlotBackdrop(
    store: DailyBackdropStore?,
    slot: Int,
    @DrawableRes defaultFallback: Int,
    modifier: Modifier = Modifier,
    thumbnail: Boolean = false,
    scrimBrush: Brush? = null,
    imageAlpha: Float = 1f,
    enableMotion: Boolean = !thumbnail,
) {
    if (store == null) {
        DailyDynamicBackdrop(
            bitmap = null,
            fallbackRes = defaultFallback,
            modifier = modifier,
            scrimBrush = scrimBrush,
            imageAlpha = imageAlpha,
            enableMotion = enableMotion && !thumbnail,
            fadeMillis = if (thumbnail) 300 else 700,
        )
        return
    }
    val selected = rememberDailySlot(store, slot, thumbnail)
    DailyDynamicBackdrop(
        bitmap = selected.bitmap,
        fallbackRes = selected.fallbackRes,
        modifier = modifier,
        scrimBrush = scrimBrush,
        imageAlpha = imageAlpha,
        enableMotion = enableMotion && !thumbnail,
        fadeMillis = if (thumbnail) 300 else 700,
        asyncFallback = true,
    )
}

private data class BackdropSource(
    val bitmap: ImageBitmap?,
    @DrawableRes val fallbackRes: Int,
)

/** 每日轮换动态摄影背景，图片位移和缩放只作用于绘制图层。 */
@Composable
fun DailyDynamicBackdrop(
    bitmap: ImageBitmap?,
    @DrawableRes fallbackRes: Int,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    scrimBrush: Brush? = null,
    imageAlpha: Float = 1f,
    enableMotion: Boolean = true,
    fadeMillis: Int = 700,
    asyncFallback: Boolean = false,
) {
    val imageModifier = if (enableMotion) {
        val transition = rememberInfiniteTransition(label = "dailyKenBurns")
        val scale = transition.animateFloat(
            initialValue = 1.03f,
            targetValue = 1.11f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 22_000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "kenBurnsScale",
        )
        val drift = transition.animateFloat(
            initialValue = -10f,
            targetValue = 10f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 26_000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "kenBurnsDriftX",
        )
        Modifier.graphicsLayer {
            val s = scale.value
            scaleX = s
            scaleY = s
            // Keep the image covering the card even on narrow surfaces.
            val maxShift = (size.width * (s - 1f) / 2f).coerceAtLeast(0f)
            translationX = (drift.value * density).coerceIn(-maxShift, maxShift)
        }
    } else Modifier
    val c = app.yejian.english.ui.theme.LocalYejian.current

    Box(modifier = modifier.clipToBounds()) {
        Crossfade(
            targetState = BackdropSource(bitmap, fallbackRes),
            animationSpec = tween(durationMillis = fadeMillis),
            modifier = Modifier.fillMaxSize(),
            label = "dailyBackdropFade",
        ) { target ->
            val motionModifier = Modifier.fillMaxSize().then(imageModifier)
            if (target.bitmap != null) {
                Image(
                    bitmap = target.bitmap,
                    contentDescription = contentDescription,
                    modifier = motionModifier,
                    contentScale = ContentScale.Crop,
                    alpha = imageAlpha,
                )
            } else if (asyncFallback) {
                Box(Modifier.fillMaxSize().background(c.sageSoft))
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

internal fun backdropMapPress(photo: BackdropPhoto?, preview: (BackdropPhoto) -> Unit): Modifier =
    Modifier.backdropLongPress(photo, preview)
