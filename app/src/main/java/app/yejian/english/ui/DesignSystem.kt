package app.yejian.english.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.ai.config.TestStatus
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.YejianColors
import kotlin.math.abs

/*
 * 统一组件库（v1.0.23 新视觉）：奶油大圆角卡（26dp）+ 柔和阴影、分组卡行首彩色图标底、
 * 分组标题带横线、深绿胶囊徽章、金/鼠尾草进度条、衬线统计数字、空状态、骨架屏。
 * 组件 API 与旧版保持一致，只换视觉；页面逻辑不感知。
 */

object Radii { val card = 26.dp; val pill = 999.dp; val control = 18.dp; val sheet = 30.dp }

/** 按种子稳定取一组莫兰迪浅底色（图标底/徽章轮换用）。 */
fun YejianColors.softTint(seed: String): Color {
    val palette = listOf(sageSoft, claySoft, goldSoft, plumSoft, slateSoft, roseSoft)
    return palette[abs(seed.hashCode()) % palette.size]
}

/** 与 softTint 对应的深色前景（图标/文字）。 */
fun YejianColors.softInk(seed: String): Color {
    val palette = listOf(sage, clay, gold, plum, slate, warn)
    return palette[abs(seed.hashCode()) % palette.size]
}

/** 行首彩色图标底：浅色圆角方块 + 深色图标（设计图设置/游戏分组行同款）。 */
@Composable
fun IconBadge(icon: ImageVector, seed: String, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    val c = LocalYejian.current
    Box(modifier.size(size).clip(RoundedCornerShape(14.dp)).background(c.softTint(seed)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = if (c.isDark) c.text else c.softInk(seed), modifier = Modifier.size(22.dp))
    }
}

/** 分组小标题 + 横线（设计图「学习 ─────」同款）。 */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, description: String? = null) {
    val c = LocalYejian.current
    Row(modifier.fillMaxWidth().padding(top = 22.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, letterSpacing = 1.sp), color = c.text2)
        if (description != null) HelpTooltipIcon(description, title, Modifier.offset(x = (-6).dp))
        Spacer(Modifier.width(12.dp))
        HorizontalDivider(Modifier.weight(1f), thickness = 1.dp, color = c.line.copy(alpha = 0.8f))
    }
}

@Composable
fun YCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, padding: Dp = 18.dp, emphasized: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalYejian.current
    val shape = RoundedCornerShape(Radii.card)
    Column(modifier.fillMaxWidth()
        .shadow(if (c.isDark) 2.dp else 6.dp, shape, ambientColor = Color(0xFF8A7A5C).copy(alpha = 0.18f), spotColor = Color(0xFF8A7A5C).copy(alpha = 0.22f))
        .clip(shape).background(if (emphasized) c.raised else c.surface, shape)
        .border(BorderStroke(1.dp, if (emphasized) c.gold.copy(alpha = 0.55f) else c.line.copy(alpha = 0.65f)), shape)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }.animateContentSize().padding(padding), content = content)
}

/** 分组标题 + 大圆角奶油卡容器。 */
@Composable
fun SettingsGroup(title: String? = null, description: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalYejian.current
    Column(modifier.fillMaxWidth()) {
        if (title != null) SectionHeader(title, description = description)
        else if (description != null) Row(Modifier.padding(start = 4.dp).heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
            HelpTooltipIcon(description, title, Modifier.offset(x = (-6).dp))
        } else Spacer(Modifier.height(14.dp))
        val shape = RoundedCornerShape(Radii.card)
        Column(Modifier.fillMaxWidth()
            .shadow(if (c.isDark) 2.dp else 6.dp, shape, ambientColor = Color(0xFF8A7A5C).copy(alpha = 0.18f), spotColor = Color(0xFF8A7A5C).copy(alpha = 0.22f))
            .clip(shape).background(c.surface).border(1.dp, c.line.copy(alpha = 0.65f), shape), content = content)
    }
}

@Composable fun GroupDivider() { HorizontalDivider(Modifier.padding(start = 18.dp, end = 18.dp), thickness = 1.dp, color = LocalYejian.current.line.copy(alpha = 0.55f)) }

@Composable
fun SettingsRow(label: String, description: String? = null, icon: ImageVector? = null, onClick: (() -> Unit)? = null, trailing: @Composable (() -> Unit)? = null) {
    val c = LocalYejian.current
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { IconBadge(icon, label + icon.name); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.5.sp), color = c.text)
            if (description != null) Text(description, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 19.sp), color = c.text2)
        }
        if (trailing != null) { Spacer(Modifier.width(12.dp)); trailing() }
        else if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2.copy(alpha = 0.75f), modifier = Modifier.size(20.dp))
    }
}

enum class Tone { NEUTRAL, STRONG, ACCENT, WARN, OUTLINE }

@Composable
fun Pill(text: String, tone: Tone = Tone.NEUTRAL, modifier: Modifier = Modifier) {
    val c = LocalYejian.current
    val (bg, fg, border) = when (tone) {
        Tone.NEUTRAL -> Triple(c.track, c.text2, c.line.copy(alpha = 0.6f))
        Tone.STRONG -> Triple(c.hero, c.onHero, c.hero)
        Tone.ACCENT -> Triple(c.goldSoft, c.text, c.gold.copy(alpha = 0.5f))
        Tone.WARN -> Triple(c.roseSoft, c.warn, c.warn.copy(alpha = 0.45f))
        Tone.OUTLINE -> Triple(c.surface.copy(alpha = 0.7f), c.text2, c.line)
    }
    Text(text, modifier.clip(RoundedCornerShape(Radii.pill)).background(bg).border(1.dp, border, RoundedCornerShape(Radii.pill)).padding(horizontal = 11.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = fg, maxLines = 1)
}

@Composable
fun StatusBadge(s: TestStatus) = Pill((when (s) { TestStatus.PASSED -> "✓ "; TestStatus.FAILED -> "✕ "; TestStatus.NEEDS_RETEST -> "↻ "; else -> "" }) + s.zh,
    when (s) { TestStatus.PASSED -> Tone.STRONG; TestStatus.FAILED -> Tone.WARN; TestStatus.PARTIAL, TestStatus.UNVERIFIED, TestStatus.NEEDS_RETEST -> Tone.ACCENT; else -> Tone.OUTLINE })

/** 分段控制器（奶油轨道 + 深绿选中胶囊，见 Controls.SegmentedControl）。 */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) = SegmentedControl(options, selected, onSelect, modifier)

@Composable
fun ThinProgress(fraction: Float, modifier: Modifier = Modifier, height: Dp = 5.dp, color: Color? = null, trackColor: Color? = null) {
    val c = LocalYejian.current
    val f by animateFloatAsState(fraction.coerceIn(0f, 1f), label = "p")
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(trackColor ?: c.line.copy(alpha = 0.65f))
        .semantics { contentDescription = "进度 " + (fraction * 100).toInt() + "%" }) {
        Box(Modifier.fillMaxWidth(f).fillMaxHeight().clip(CircleShape).background(color ?: c.sage))
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, desc: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val c = LocalYejian.current
    Column(modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        IconBadge(icon, title, size = 60.dp)
        Spacer(Modifier.height(14.dp)); Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp)); Text(desc, style = MaterialTheme.typography.bodyMedium, color = c.text2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(16.dp)); action() }
    }
}

@Composable
fun SkeletonLines(lines: Int = 3, modifier: Modifier = Modifier) {
    val c = LocalYejian.current
    val a by rememberInfiniteTransition(label = "sk").animateFloat(0.35f, 0.8f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Column(modifier.semantics { contentDescription = "加载中" }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(lines) { i -> Box(Modifier.fillMaxWidth(if (i == lines - 1) 0.6f else 1f).height(12.dp).alpha(a).clip(RoundedCornerShape(6.dp)).background(c.track)) }
    }
}

@Composable
fun StatTile(value: String, label: String, modifier: Modifier = Modifier, dot: Color? = null, onClick: (() -> Unit)? = null) {
    val c = LocalYejian.current
    val shape = RoundedCornerShape(Radii.card)
    Column(modifier
        .shadow(if (c.isDark) 2.dp else 5.dp, shape, ambientColor = Color(0xFF8A7A5C).copy(alpha = 0.16f), spotColor = Color(0xFF8A7A5C).copy(alpha = 0.2f))
        .clip(shape).background(c.surface).border(1.dp, c.line.copy(alpha = 0.65f), shape)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .heightIn(min = 84.dp).padding(horizontal = 16.dp, vertical = 14.dp).semantics(mergeDescendants = true) {}) {
        Text(value, style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Serif, fontSize = 27.sp, fontWeight = FontWeight.Bold), color = c.text, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dot != null) { Box(Modifier.size(7.dp).clip(CircleShape).background(dot)); Spacer(Modifier.width(6.dp)) }
            Text(label, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = c.text2, maxLines = 1)
        }
    }
}

@Composable
fun SheetTitle(title: String, sub: String? = null) {
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold))
        if (sub != null) Text(sub, style = MaterialTheme.typography.bodyMedium, color = LocalYejian.current.text2)
    }
}

@Composable
fun KeyValue(k: String, v: String) {
    val c = LocalYejian.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(k, style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.width(76.dp))
        Text(v, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = c.text, modifier = Modifier.weight(1f))
    }
}

/** 开关配色：鼠尾草绿开启态、奶油滑块（设计图同款）。供各页 Switch(colors = ySwitchColors())。 */
@Composable
fun ySwitchColors(): SwitchColors {
    val c = LocalYejian.current
    return SwitchDefaults.colors(
        checkedTrackColor = c.sage, checkedThumbColor = Color(0xFFFBF8F1), checkedBorderColor = c.sage,
        uncheckedTrackColor = c.track, uncheckedThumbColor = c.raised, uncheckedBorderColor = c.line,
        disabledCheckedTrackColor = c.sage.copy(alpha = 0.4f), disabledUncheckedTrackColor = c.track.copy(alpha = 0.5f),
    )
}

/** 滑杆配色：鼠尾草绿。 */
@Composable
fun ySliderColors(): SliderColors {
    val c = LocalYejian.current
    return SliderDefaults.colors(thumbColor = c.hero, activeTrackColor = c.sage, inactiveTrackColor = c.track,
        activeTickColor = c.onHero, inactiveTickColor = c.line)
}
