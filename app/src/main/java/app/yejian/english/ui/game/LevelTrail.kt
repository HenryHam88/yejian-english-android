package app.yejian.english.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import app.yejian.english.domain.game.ListProgress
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
    onClick: (Int) -> Unit,
) {
    val c = LocalYejian.current
    val coast = painterResource(app.yejian.english.R.drawable.paper_coast_map)
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(0.99f)) {
        val w = maxWidth
        val h = maxHeight
        val node = (w * 0.143f).coerceIn(44.dp, 60.dp)
        val artH = w * (coast.intrinsicSize.height / coast.intrinsicSize.width)
        Image(
            coast, null,
            Modifier.align(Alignment.BottomEnd).width(w * ART_SCALE).height(artH * ART_SCALE)
                .graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                    blendMode = BlendMode.Multiply
                    alpha = if (c.isDark) .32f else 1f
                },
            contentScale = ContentScale.FillBounds,
        )
        val bg = c.sageSoft
        Canvas(Modifier.fillMaxSize()) {
            val line = c.text2.copy(alpha = if (c.isDark) .85f else .75f)
            val stroke = Stroke(
                width = 1.6.dp.toPx(), cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx())),
            )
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
                        drawPath(path, line, style = stroke)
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
                    drawPath(path, line, style = stroke)
                }
            }
        }
        entries.forEach { e ->
            val s = paging.slot(e.pos)
            val stars = progress.stars[e.level] ?: 0
            val isCur = e.level == cur
            val ok = unlocked(e.level)
            Column(
                Modifier.offset(x = w * SLOT_X[s] - node / 2, y = h * SLOT_Y[s] - node / 2),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(node).clip(CircleShape)
                        .background(if (isCur) c.primary else if (ok) c.bg else c.track)
                        .border(1.5.dp, if (isCur) c.primary else if (ok) c.text else c.line, CircleShape)
                        .then(if (ok) Modifier.clickable { onClick(e.level) } else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        (e.level + 1).toString(), fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.Medium, fontSize = if (e.level >= 999) 15.sp else 22.sp,
                        color = if (isCur) c.onPrimary else if (ok) c.text else c.text2,
                    )
                }
                if (stars > 0) {
                    Spacer(Modifier.height(2.dp))
                    Text("★".repeat(stars), color = c.text, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}
