package app.yejian.english.ui.game

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.domain.game.ListProgress
import app.yejian.english.ui.DailyDynamicBackdrop
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.yejian.english.ui.theme.LocalYejian

/**
 * 关卡地图按设计稿分页：一页 5 关，节点位置依次是左上、右上、中间偏左、左下、右下。
 * 分页以当前关为基准错开 2 个，让当前关落在一页的中间节点；最前面不足一页时从左上开始排。
 */
internal const val MAP_PAGE = 5
private val SLOT_X = floatArrayOf(0.161f, 0.612f, 0.387f, 0.161f, 0.619f)
private val SLOT_Y = floatArrayOf(0.111f, 0.241f, 0.481f, 0.704f, 0.833f)
private const val SLOT_SHIFT = 2
/** 插画按原比例放大一点，让灯塔接近设计稿的大小，左侧空白被卡片边缘裁掉。 */
private const val ART_SCALE = 1.22f

internal class MapPaging(val anchor: Int) {
    private val lead = ((anchor - SLOT_SHIFT) % MAP_PAGE + MAP_PAGE) % MAP_PAGE
    fun page(pos: Int): Int = if (pos < lead) 0 else (pos - lead) / MAP_PAGE + if (lead > 0) 1 else 0
    fun slot(pos: Int): Int = if (pos < lead) pos else (pos - lead) % MAP_PAGE
    fun pages(count: Int): Int = if (count <= 0) 0 else page(count - 1) + 1
}

/** 一页上的一个节点：关卡下标与它在可见序列中的位置。 */
internal class MapEntry(val level: Int, val pos: Int)

@Composable
internal fun MapPage(
    page: Int,
    paging: MapPaging,
    entries: List<MapEntry>,
    progress: ListProgress,
    cur: Int,
    unlocked: (Int) -> Boolean,
    prev: MapEntry?,
    next: MapEntry?,
    lastPage: Boolean,
    activeColor: Color = LocalYejian.current.primary,
    activeLabel: String? = null,
    onClick: (Int) -> Unit,
) {
    val c = LocalYejian.current
    val animatedActive by animateColorAsState(activeColor, tween(240), label = "activeNodeColor")
    val pulseTransition = rememberInfiniteTransition(label = "curNodePulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.38f,
        animationSpec = infiniteRepeatable(
            animation = tween(1450, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulseScale",
    )
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1450, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulseAlpha",
    )

    val backdropStore = app.yejian.english.ui.LocalDailyBackdrop.current
    val openBackdropPreview = app.yejian.english.ui.LocalBackdropPreview.current
    val mapSlot = 3 + Math.floorMod(page, 4)
    val mapPhoto = if (backdropStore != null) {
        val photos by backdropStore.state.collectAsState()
        photos.photoForSlot(mapSlot)
    } else null
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(0.99f)) {
        val w = maxWidth
        val h = maxHeight
        val node = (w * 0.148f).coerceIn(46.dp, 62.dp)
        app.yejian.english.ui.DailySlotBackdrop(
            store = backdropStore,
            slot = mapSlot,
            defaultFallback = app.yejian.english.R.drawable.paper_coast_map,
            modifier = Modifier.fillMaxSize().then(
                app.yejian.english.ui.backdropMapPress(mapPhoto, openBackdropPreview)
            ),
            imageAlpha = if (c.isDark) 0.22f else 0.36f,
            scrimBrush = Brush.verticalGradient(
                0.0f to c.sageSoft.copy(alpha = if (c.isDark) 0.80f else 0.66f),
                0.55f to c.sageSoft.copy(alpha = if (c.isDark) 0.64f else 0.42f),
                1.0f to c.sageSoft.copy(alpha = if (c.isDark) 0.50f else 0.24f),
            ),
        )
        Canvas(Modifier.fillMaxSize()) {
            val upcomingLine = c.text2.copy(alpha = if (c.isDark) .55f else .45f)
            val doneLine = animatedActive.copy(alpha = if (c.isDark) .85f else .75f)
            val dashed = Stroke(
                width = 2.dp.toPx(), cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 6.dp.toPx())),
            )
            val solid = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            val r = node.toPx() / 2f
            fun at(e: MapEntry): Offset {
                val s = paging.slot(e.pos)
                return Offset(SLOT_X[s] * size.width, (SLOT_Y[s] + (paging.page(e.pos) - page)) * size.height)
            }
            clipRect {
                entries.forEachIndexed { k, e ->
                    val before = if (k > 0) entries[k - 1] else prev
                    if (before != null) {
                        val a = at(before)
                        val b = at(e)
                        val path = Path().apply {
                            moveTo(a.x, a.y + r)
                            val my = (a.y + b.y) / 2f
                            cubicTo(a.x, my, b.x, my, b.x, b.y - r)
                        }
                        val cleared = (progress.stars[before.level] ?: 0) > 0 && e.level <= cur
                        drawPath(path, if (cleared) doneLine else upcomingLine, style = if (cleared) solid else dashed)
                    }
                }
                val last = entries.lastOrNull()
                if (last != null && next != null) {
                    val a = at(last)
                    val b = at(next)
                    val path = Path().apply {
                        moveTo(a.x, a.y + r)
                        val my = (a.y + b.y) / 2f
                        cubicTo(a.x, my, b.x, my, b.x, b.y - r)
                    }
                    val cleared = (progress.stars[last.level] ?: 0) > 0 && next.level <= cur
                    drawPath(path, if (cleared) doneLine else upcomingLine, style = if (cleared) solid else dashed)
                }
            }
        }
        entries.forEach { e ->
            val s = paging.slot(e.pos)
            val stars = progress.stars[e.level] ?: 0
            val isCur = e.level == cur
            val ok = unlocked(e.level)
            val curSize = if (isCur) node + 8.dp else node
            val interaction = remember(e.level) { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val scale by animateFloatAsState(
                targetValue = if (pressed && ok) 0.92f else 1f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                label = "nodeScale",
            )
            val lipOffset by animateFloatAsState(
                targetValue = if (pressed && ok) 2.5f else 0f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
                label = "nodeOffset",
            )
            val lipColor = when {
                isCur -> animatedActive.copy(alpha = 0.45f)
                stars > 0 -> c.gold.copy(alpha = 0.35f)
                ok -> c.line
                else -> c.line.copy(alpha = 0.5f)
            }
            Box(
                Modifier.offset(
                    x = w * SLOT_X[s] - curSize / 2,
                    y = h * SLOT_Y[s] - curSize / 2,
                ),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(contentAlignment = Alignment.Center) {
                        // Breathing pulse halo for active level node
                        if (isCur) {
                            Box(
                                Modifier
                                    .size(curSize)
                                    .graphicsLayer {
                                        scaleX = pulseScale
                                        scaleY = pulseScale
                                        alpha = pulseAlpha
                                    }
                                    .border(2.5.dp, animatedActive, CircleShape)
                            )
                        }
                        // Tactile 3D bottom lip
                        Box(
                            Modifier
                                .offset(y = 3.5.dp)
                                .size(curSize)
                                .clip(CircleShape)
                                .background(lipColor)
                        )
                        // Main level node circle
                        Box(
                            Modifier
                                .size(curSize)
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    translationY = lipOffset.dp.toPx()
                                }
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isCur -> animatedActive
                                        ok -> c.surface
                                        else -> c.track
                                    }
                                )
                                .border(
                                    width = if (isCur) 2.5.dp else if (stars > 0) 2.dp else 1.5.dp,
                                    color = when {
                                        isCur -> c.surface
                                        stars > 0 -> c.gold
                                        ok -> c.text.copy(alpha = 0.65f)
                                        else -> c.line
                                    },
                                    shape = CircleShape,
                                )
                                .then(
                                    if (ok) Modifier.clickable(
                                        interactionSource = interaction,
                                        indication = null,
                                    ) { onClick(e.level) } else Modifier
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                (e.level + 1).toString(),
                                fontFamily = FontFamily.Serif,
                                fontStyle = FontStyle.Italic,
                                fontWeight = if (isCur) FontWeight.Bold else FontWeight.Medium,
                                fontSize = if (e.level >= 999) 15.sp else if (isCur) 24.sp else 21.sp,
                                color = if (isCur) c.onPrimary else if (ok) c.text else c.text3,
                            )
                        }
                    }
                    if (isCur && !activeLabel.isNullOrBlank()) {
                        Spacer(Modifier.height(5.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(c.hero)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                activeLabel,
                                color = c.onHero,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    } else if (stars > 0) {
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                            repeat(3) { idx ->
                                Text(
                                    "★",
                                    color = if (idx < stars) c.gold else c.line,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
