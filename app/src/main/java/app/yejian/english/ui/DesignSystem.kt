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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.ai.config.TestStatus
import app.yejian.english.ui.theme.LocalYejian

/*
 * 统一组件库（参考 HAM 设置原语 SettingsCard/Row/Section/SegmentedControl 与 ai-flashcards 的 GlassButton/ConnTestRow）：
 * 圆角 14dp + 1dp 细边框卡片、分组设置卡（行间低对比分隔线）、胶囊徽章、分段控制器、细进度条、空状态、骨架屏。
 */

object Radii { val card = 14.dp; val pill = 999.dp; val control = 10.dp; val sheet = 20.dp }

@Composable
fun YCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, padding: Dp = 16.dp, emphasized: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalYejian.current
    val shape = RoundedCornerShape(Radii.card)
    Column(modifier.fillMaxWidth().clip(shape).background(if (emphasized) c.surface else c.surface, shape)
        .border(BorderStroke(1.dp, if (emphasized) c.text.copy(alpha = 0.55f) else c.line), shape)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }.animateContentSize().padding(padding), content = content)
}

/** 分组标题 + 卡片容器（HAM SettingsSection + SettingsCard）。 */
@Composable
fun SettingsGroup(title: String? = null, description: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalYejian.current
    Column(modifier.fillMaxWidth().padding(top = 20.dp)) {
        if (title != null) Text(title, style = MaterialTheme.typography.labelLarge, color = c.text2, modifier = Modifier.padding(start = 4.dp, bottom = 2.dp))
        if (description != null) Text(description, style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        if (description == null && title != null) Spacer(Modifier.height(6.dp))
        val shape = RoundedCornerShape(Radii.card)
        Column(Modifier.fillMaxWidth().clip(shape).background(c.surface).border(1.dp, c.line, shape), content = content)
    }
}

@Composable fun GroupDivider() { HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = LocalYejian.current.line) }

@Composable
fun SettingsRow(label: String, description: String? = null, icon: ImageVector? = null, onClick: (() -> Unit)? = null, trailing: @Composable (() -> Unit)? = null) {
    val c = LocalYejian.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, tint = c.text2, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = c.text)
            if (description != null) Text(description, style = MaterialTheme.typography.bodySmall, color = c.text2)
        }
        if (trailing != null) { Spacer(Modifier.width(12.dp)); trailing() }
        else if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2)
    }
}

enum class Tone { NEUTRAL, STRONG, ACCENT, WARN, OUTLINE }

@Composable
fun Pill(text: String, tone: Tone = Tone.NEUTRAL, modifier: Modifier = Modifier) {
    val c = LocalYejian.current
    val (bg, fg, border) = when (tone) {
        Tone.NEUTRAL -> Triple(c.bgAlt, c.text2, c.line)
        Tone.STRONG -> Triple(c.primary, c.onPrimary, c.primary)
        Tone.ACCENT -> Triple(c.selection, c.text, c.selection)
        Tone.WARN -> Triple(Color.Transparent, c.warn, c.warn.copy(alpha = 0.6f))
        Tone.OUTLINE -> Triple(Color.Transparent, c.text2, c.line)
    }
    Text(text, modifier.clip(RoundedCornerShape(Radii.pill)).background(bg).border(1.dp, border, RoundedCornerShape(Radii.pill)).padding(horizontal = 9.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = fg, maxLines = 1)
}

@Composable
fun StatusBadge(s: TestStatus) = Pill((when (s) { TestStatus.PASSED -> "✓ "; TestStatus.FAILED -> "✕ "; TestStatus.NEEDS_RETEST -> "↻ "; else -> "" }) + s.zh,
    when (s) { TestStatus.PASSED -> Tone.STRONG; TestStatus.FAILED -> Tone.WARN; TestStatus.PARTIAL, TestStatus.UNVERIFIED, TestStatus.NEEDS_RETEST -> Tone.ACCENT; else -> Tone.OUTLINE })

/** 分段控制器（HAM SettingsSegmentedControl：底色轨道 + 选中项浮起）。 */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalYejian.current
    Row(modifier.clip(RoundedCornerShape(Radii.control)).background(c.bgAlt).border(1.dp, c.line, RoundedCornerShape(Radii.control)).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEach { (v, label) ->
            val sel = v == selected
            Box(Modifier.weight(1f).heightIn(min = 42.dp).clip(RoundedCornerShape(8.dp)).background(if (sel) c.surface else Color.Transparent)
                .let { if (sel) it.border(1.dp, c.line, RoundedCornerShape(8.dp)) else it }
                .clickable { onSelect(v) }.semantics { role = Role.Tab; this.selected = sel }, contentAlignment = Alignment.Center) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = if (sel) c.text else c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun ThinProgress(fraction: Float, modifier: Modifier = Modifier, height: Dp = 3.dp) {
    val c = LocalYejian.current
    val f by animateFloatAsState(fraction.coerceIn(0f, 1f), label = "p")
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(c.line).semantics { contentDescription = "进度 " + (fraction * 100).toInt() + "%" }) {
        Box(Modifier.fillMaxWidth(f).fillMaxHeight().clip(CircleShape).background(c.text))
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, desc: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val c = LocalYejian.current
    Column(modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(c.bgAlt).border(1.dp, c.line, CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, tint = c.text2) }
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
        repeat(lines) { i -> Box(Modifier.fillMaxWidth(if (i == lines - 1) 0.6f else 1f).height(12.dp).alpha(a).clip(RoundedCornerShape(6.dp)).background(c.line)) }
    }
}

@Composable
fun StatTile(value: String, label: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val c = LocalYejian.current
    val shape = RoundedCornerShape(Radii.card)
    Column(modifier.clip(shape).background(c.surface).border(1.dp, c.line, shape).let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .heightIn(min = 72.dp).padding(horizontal = 14.dp, vertical = 12.dp).semantics(mergeDescendants = true) {}) {
        Text(value, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = c.text2, maxLines = 1)
    }
}

@Composable
fun SheetTitle(title: String, sub: String? = null) {
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp, fontWeight = FontWeight.SemiBold))
        if (sub != null) Text(sub, style = MaterialTheme.typography.bodyMedium, color = LocalYejian.current.text2)
    }
}

@Composable
fun KeyValue(k: String, v: String) {
    val c = LocalYejian.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(k, style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.width(76.dp))
        Text(v, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), color = c.text, modifier = Modifier.weight(1f))
    }
}
