package app.yejian.english.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.ui.theme.LocalYejian

private val emphasis = Regex("""\*\*(.+?)\*\*|\*([^*]+)\*|\x60([^\x60]+)\x60""")
private val trailingConfirmLine = Regex(
    """^(?:可以)?(?:点击下方|请回复|请确认|是否需要|需要为|确认后我将|回复确认|如果.*请).*?(?:按方案开始整理|确认|译文|调整的地方|继续|开始生成草稿).*$"""
)

internal fun cleanAgentReply(raw: String): String {
    val lines = raw.trim().lines().toMutableList()
    while (lines.isNotEmpty()) {
        val last = lines.last().trim()
        if (last.isEmpty() || trailingConfirmLine.matches(last)) lines.removeAt(lines.lastIndex)
        else break
    }
    return lines.joinToString("\n").trim().ifEmpty { raw.trim() }
}

private fun inlineText(value: String) = buildAnnotatedString {
    var at = 0
    for (m in emphasis.findAll(value)) {
        append(value.substring(at, m.range.first))
        val style = when {
            m.groups[1] != null -> SpanStyle(fontWeight = FontWeight.SemiBold)
            m.groups[2] != null -> SpanStyle(fontStyle = FontStyle.Italic)
            else -> SpanStyle(fontFamily = FontFamily.Monospace)
        }
        withStyle(style) { append(m.groupValues.drop(1).first { it.isNotEmpty() }) }
        at = m.range.last + 1
    }
    append(value.drop(at))
}

@Composable
internal fun AgentMessage(value: String, collapsible: Boolean = false) {
    val c = LocalYejian.current
    val cleaned = remember(value, collapsible) { if (collapsible) cleanAgentReply(value) else value }
    var expanded by remember(cleaned) { mutableStateOf(false) }

    // 方案回复：保留结论与分篇列表，过长的解释段落默认折叠为「查看说明」
    val allLines = remember(cleaned) { cleaned.lines() }
    val splitIndex = remember(cleaned, collapsible) {
        if (!collapsible || cleaned.length <= 340 || allLines.size <= 5) -1
        else {
            val idx = allLines.indexOfFirst { it.trim().startsWith("建议方案") || it.trim().startsWith("整理方案") }
            if (idx in 1 until allLines.lastIndex) idx + 2 else 4
        }
    }
    val hasCollapsed = splitIndex > 0 && splitIndex < allLines.size
    val shownLines = if (!hasCollapsed || expanded) allLines else allLines.take(splitIndex)
    val bodyStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.5.sp, lineHeight = 23.sp)

    Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        val scroll = rememberScrollState()
        for (line in shownLines) when {
            line.isBlank() -> Spacer(Modifier.height(2.dp))
            line.startsWith("#") -> Text(
                inlineText(line.trimStart('#', ' ')),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = c.text
            )
            line.trim() == "---" -> HorizontalDivider(color = c.line.copy(alpha = 0.5f), thickness = 0.5.dp)
            line.startsWith(">") -> Caption("▏ " + line.drop(1).trim())
            line.startsWith("|") -> if (line.any { it.isLetterOrDigit() }) Row(Modifier.horizontalScroll(scroll)) {
                line.trim('|').split('|').forEach { Text(inlineText(it.trim()), Modifier.width(124.dp).padding(4.dp), style = bodyStyle, color = c.text) }
            }
            else -> Text(inlineText(line.replaceFirst(Regex("""^[-*] """), "• ")), style = bodyStyle, color = c.text)
        }
        if (hasCollapsed) {
            Text(
                if (expanded) "收起说明" else "查看说明",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = c.primary,
                modifier = Modifier
                    .clickable { expanded = !expanded }
                    .padding(top = 4.dp, bottom = 2.dp)
            )
        }
    }
}
