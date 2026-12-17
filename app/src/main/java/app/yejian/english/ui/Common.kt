package app.yejian.english.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.Spacing

/** 主按钮：深鼠尾草绿胶囊、奶油白字、按压微缩放。 */
@Composable fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    YButton(text, modifier, ButtonKind.PRIMARY, enabled, onClick = onClick)
/** 次按钮（历史名称）：纯表面 + 1dp 细边框，等同 SecondaryButton。 */
@Composable fun QuietButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    YButton(text, modifier, ButtonKind.SECONDARY, enabled, onClick = onClick)
@Composable fun Hairline() { HorizontalDivider(thickness = 0.5.dp, color = LocalYejian.current.line) }
@Composable fun Caption(text: String, modifier: Modifier = Modifier) { Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = LocalYejian.current.text2) }
@Composable fun SectionTitle(text: String) { Text(text, style = MaterialTheme.typography.titleMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = LocalYejian.current.text, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp)) }

@Composable fun Warn(text: String) {
    val c = LocalYejian.current
    Row(Modifier.padding(vertical = 4.dp)) {
        Icon(androidx.compose.material.icons.Icons.Default.Warning, contentDescription = "提示", tint = c.warn, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp)); Text(text, style = MaterialTheme.typography.bodyMedium, color = c.warn)
    }
}
@Composable fun edgePadding(width: androidx.compose.ui.unit.Dp) = if (width < 360.dp) Spacing.edgeNarrow else Spacing.edge
