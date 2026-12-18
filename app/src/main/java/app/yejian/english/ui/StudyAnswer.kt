package app.yejian.english.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.ui.theme.LocalYejian

private val heading = Regex("""^#{1,6}\s+(.+?)(?:\s+#+)?$""")
private val boldTitle = Regex("""^(?:\*\*([^*]+)\*\*|__([^_]+)__)[：:]?$""")
private val bullet = Regex("""^([-*+•]|\d+[.)、])\s+(.+)$""")
private val emphasis = Regex("""\*\*(.+?)\*\*|__(.+?)__|`([^`]+)`""")
internal data class AnswerLine(val text: String, val title: Boolean, val marker: String = "", val inset: Boolean = false)

internal fun answerLines(raw: String) = raw.lineSequence().mapNotNull { line ->
    val s = line.trim().removePrefix("> ").trim()
    val h = heading.matchEntire(s)
    val b = boldTitle.matchEntire(s)
    val list = bullet.matchEntire(s)
    when {
        s.isBlank() || s in listOf("---","***","___") -> null
        h != null -> AnswerLine(h.groupValues[1],true)
        b != null -> AnswerLine(b.groupValues[1].ifBlank { b.groupValues[2] },true)
        list != null -> AnswerLine(list.groupValues[2],false,list.groupValues[1].let { if (it.length == 1) "•" else it },line.startsWith("  "))
        else -> AnswerLine(s,false)
    }
}.toList()

internal fun richText(raw: String) = buildAnnotatedString {
    var at = 0
    emphasis.findAll(raw).forEach { m ->
        append(raw.substring(at,m.range.first))
        val code = m.groupValues[3]
        if (code.isNotEmpty()) withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(code) }
        else withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(m.groupValues[1].ifEmpty { m.groupValues[2] }) }
        at = m.range.last + 1
    }
    append(raw.substring(at))
}

@Composable
internal fun StudyAnswer(raw: String) {
    val c = LocalYejian.current
    val blocks = remember(raw) { answerLines(raw) }
    SelectionContainer {
        Column(Modifier.fillMaxWidth()) {
            blocks.forEachIndexed { i, block ->
                Row(Modifier.fillMaxWidth().padding(start = if (block.inset) 18.dp else 0.dp,
                    top = when { i == 0 -> 0.dp; block.title -> 18.dp; else -> 6.dp })) {
                    if (block.marker.isNotEmpty()) Text(block.marker,Modifier.widthIn(min = 18.dp).padding(end = 5.dp),
                        color = c.text2, fontSize = 16.sp, lineHeight = 26.sp)
                    Text(remember(block.text) { richText(block.text) },Modifier.weight(1f),color = c.text,
                        style = if (block.title) MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 28.sp)
                        else MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp,lineHeight = 26.sp))
                }
            }
        }
    }
}
