package app.yejian.english.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.yejian.english.ui.theme.LocalYejian

/*
 * 按钮与控件原语（编辑式极简）：
 * 主按钮曜石实底；次按钮纯表面 + 细边框；幽灵按钮无底色，按压时浮现暖石底；危险按钮为克制的绯红。
 * 统一 12dp 圆角、15sp Medium 标签、≥48dp 触控高度、按压 0.97 缩放。
 */
enum class ButtonKind { PRIMARY, SECONDARY, GHOST, DESTRUCTIVE }

private val BtnShape = RoundedCornerShape(12.dp)
private val BtnLabel = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.1.sp, lineHeight = 20.sp)

@Composable
fun YButton(text: String, modifier: Modifier = Modifier, kind: ButtonKind = ButtonKind.PRIMARY, enabled: Boolean = true, icon: ImageVector? = null, compact: Boolean = false, onClick: () -> Unit) {
    val c = LocalYejian.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && enabled) 0.97f else 1f, spring(dampingRatio = 0.7f, stiffness = 900f), label = "press")
    val (bg, fg, border) = when (kind) {
        ButtonKind.PRIMARY -> Triple(if (pressed) c.primary.copy(alpha = 0.88f) else c.primary, c.onPrimary, Color.Transparent)
        ButtonKind.SECONDARY -> Triple(if (pressed) c.track else c.surface, c.text, c.line)
        ButtonKind.GHOST -> Triple(if (pressed) c.track else Color.Transparent, c.text, Color.Transparent)
        ButtonKind.DESTRUCTIVE -> Triple(if (pressed) c.danger.copy(alpha = 0.88f) else c.danger, Color.White, Color.Transparent)
    }
    Row(modifier.graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.38f }
        .heightIn(min = 48.dp).clip(BtnShape).background(bg).border(1.dp, border, BtnShape)
        .clickable(src, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = if (compact) 14.dp else 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) { Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp)); if (text.isNotEmpty()) Spacer(Modifier.width(6.dp)) }
        if (text.isNotEmpty()) Text(text, color = fg, style = BtnLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable fun SecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) =
    YButton(text, modifier, ButtonKind.SECONDARY, enabled, icon, onClick = onClick)
@Composable fun GhostButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) =
    YButton(text, modifier, ButtonKind.GHOST, enabled, icon, compact = true, onClick = onClick)
@Composable fun DestructiveButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) =
    YButton(text, modifier, ButtonKind.DESTRUCTIVE, enabled, icon, onClick = onClick)

/** 仅图标的动作按钮：48dp 触控区，按压时浮现圆形暖石底。 */
@Composable
fun IconActionButton(icon: ImageVector, contentDescription: String, modifier: Modifier = Modifier, tint: Color? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalYejian.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    Box(modifier.size(48.dp).clickable(src, indication = null, enabled = enabled, role = Role.Button, onClickLabel = contentDescription, onClick = onClick)
        .semantics { this.contentDescription = contentDescription }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(if (pressed) c.track else Color.Transparent), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = (tint ?: c.text).copy(alpha = if (enabled) 1f else 0.38f), modifier = Modifier.size(20.dp))
        }
    }
}

/** 胶囊筛选：未选为暖石底，选中为墨色实底；高度 36dp、外层触控区 48dp。 */
@Composable
fun YChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalYejian.current
    val bg by animateColorAsState(if (selected) c.primary else c.track, label = "chip")
    val fg by animateColorAsState(if (selected) c.onPrimary else c.text2, label = "chipFg")
    Box(modifier.heightIn(min = 48.dp).clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Tab, onClick = onClick).semantics { this.selected = selected },
        contentAlignment = Alignment.Center) {
        Text(label, Modifier.clip(RoundedCornerShape(999.dp)).background(if (selected) bg else c.surface).border(1.dp, if (selected) bg else c.line, RoundedCornerShape(999.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
            style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp), color = fg, maxLines = 1)
    }
}

/** 分段控件：暖石轨道 + 滑动的浮起选中块。 */
@Composable
fun <T> SegmentedControl(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalYejian.current
    val track = RoundedCornerShape(12.dp); val thumb = RoundedCornerShape(9.dp)
    BoxWithConstraints(modifier.clip(track).background(c.track).padding(3.dp)) {
        val n = options.size.coerceAtLeast(1)
        val idx = options.indexOfFirst { it.first == selected }
        if (maxWidth != Dp.Infinity && idx >= 0) {
            val w = maxWidth / n
            val x by animateDpAsState(w * idx, spring(dampingRatio = 0.85f, stiffness = 520f), label = "seg")
            Box(Modifier.offset(x = x).width(w).height(48.dp).shadow(1.5.dp, thumb, clip = false).clip(thumb).background(c.raised).border(0.5.dp, c.line, thumb))
        }
        Row(Modifier.fillMaxWidth()) {
            options.forEach { (v, label) ->
                val sel = v == selected
                val fg by animateColorAsState(if (sel) c.text else c.text2, label = "segFg")
                Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(thumb).clickable(remember { MutableInteractionSource() }, indication = null) { onSelect(v) }
                    .semantics { role = Role.Tab; this.selected = sel }, contentAlignment = Alignment.Center) {
                    Text(label, style = TextStyle(fontSize = 14.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium, lineHeight = 20.sp), color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * 小问号说明：低调的圆形「?」（48dp 触控区），点按在旁边浮出说明卡；点外部或 × 关闭。
 * 用它代替常驻的大段说明文字，让页面留白、说明一触即达。
 */
@Composable
fun HelpTooltipIcon(text: String, title: String? = null, modifier: Modifier = Modifier) {
    val c = LocalYejian.current
    var open by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    Box(modifier.size(48.dp).clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = "查看说明") { open = !open }
        .semantics { contentDescription = "说明" + (title?.let { "：$it" } ?: "") }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(18.dp).clip(CircleShape).background(if (open) c.track else Color.Transparent).border(1.dp, c.text2.copy(alpha = 0.45f), CircleShape), contentAlignment = Alignment.Center) {
            Text("?", style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, lineHeight = 12.sp), color = c.text2)
        }
        // 定位：优先锚点下方，下方空间不足（会压住下方按钮/超出屏幕）时翻到上方；
        // 非 focusable + dismissOnClickOutside：点外部既关弹窗又穿透到下层按钮，不吞第一下点击。
        if (open) Popup(popupPositionProvider = remember(density) { FlipPopupPositionProvider(with(density) { 52.dp.roundToPx() }) },
            onDismissRequest = { open = false },
            properties = PopupProperties(focusable = false, dismissOnBackPress = true, dismissOnClickOutside = true)) {
            val shape = RoundedCornerShape(12.dp)
            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).widthIn(max = 288.dp)
                .shadow(14.dp, shape, ambientColor = Color.Black.copy(alpha = 0.10f), spotColor = Color.Black.copy(alpha = 0.18f))
                .clip(shape).background(c.surface).border(0.5.dp, c.line, shape).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title ?: "说明", style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp), color = c.text, modifier = Modifier.weight(1f))
                    IconActionButton(Icons.Default.Close, "关闭说明", tint = c.text2) { open = false }
                }
                Text(text, style = TextStyle(fontSize = 13.5.sp, lineHeight = 20.sp), color = c.text2, modifier = Modifier.padding(end = 10.dp))
            }
        }
    }
}

/** 标题 + 小问号（用于把常驻说明收进问号）。 */
@Composable
fun LabelWithHelp(label: String, help: String?, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleMedium) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = style)
        if (help != null) HelpTooltipIcon(help, label, Modifier.offset(x = (-6).dp))
    }
}


/** 说明弹窗定位：下方放得下放下方，否则翻到锚点上方；水平夹在窗口内。 */
private class FlipPopupPositionProvider(private val gapPx: Int) : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize): IntOffset {
        val belowY = anchorBounds.top + gapPx
        val aboveY = anchorBounds.top - popupContentSize.height - 4
        val y = when {
            belowY + popupContentSize.height <= windowSize.height -> belowY
            aboveY >= 0 -> aboveY
            else -> (windowSize.height - popupContentSize.height).coerceAtLeast(0)
        }
        val x = (anchorBounds.left + anchorBounds.width / 2 - popupContentSize.width / 2)
            .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        return IntOffset(x, y)
    }
}
