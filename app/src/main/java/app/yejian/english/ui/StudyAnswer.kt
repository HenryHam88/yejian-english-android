package app.yejian.english.ui

import androidx.compose.foundation.*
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
internal data class AnswerLine(val text: String, val title: Boolean, val marker: String = "", val inset: Boolean = false, val quote: Boolean = false, val table: List<List<String>> = emptyList())

private fun parseLine(line: String): AnswerLine? {
    val quote = line.trimStart().startsWith("> ")
    val s = line.trim().removePrefix("> ").trim()
    val h = heading.matchEntire(s)
    val b = boldTitle.matchEntire(s)
    val list = bullet.matchEntire(s)
    return when {
        s.isBlank() || s in listOf("---","***","___") -> null
        h != null -> AnswerLine(h.groupValues[1],true)
        b != null -> AnswerLine(b.groupValues[1].ifBlank { b.groupValues[2] },true)
        list != null -> AnswerLine(list.groupValues[2],false,list.groupValues[1].let { if (it.length == 1) "•" else it },line.startsWith("  "))
        else -> AnswerLine(s,false)
    }?.copy(quote = quote)
}

internal fun answerLines(raw: String): List<AnswerLine> = buildList {
    val lines = raw.lines()
    fun cells(s: String) = s.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }
    val dash = Regex(":?-{3,}:?")
    var i = 0
    while (i < lines.size) {
        val line = lines[i++]
        if ('|' in line && i < lines.size && '|' in lines[i]) {
            val header = cells(line)
            val divider = cells(lines[i])
            if (header.size == divider.size && divider.all { dash.matches(it) }) {
                i++
                val rows = mutableListOf(header)
                while (i < lines.size && '|' in lines[i] && cells(lines[i]).size == header.size)
                    rows.add(cells(lines[i++]))
                add(AnswerLine("",false,table=rows))
                continue
            }
        }
        parseLine(line)?.let { add(it) }
    }
}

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
                if (block.table.isNotEmpty()) {
                    Column(Modifier.horizontalScroll(rememberScrollState()).padding(vertical=8.dp)) {
                        block.table.forEachIndexed { row, cells ->
                            Row(Modifier.background(if (row == 0) c.bgAlt else c.surface)) {
                                cells.forEach { cell ->
                                    Text(richText(cell),Modifier.width(146.dp).padding(8.dp),
                                        fontWeight=if (row==0) FontWeight.Bold else FontWeight.Normal,color=c.text)
                                }
                            }
                        }
                    }
                } else Row(Modifier.fillMaxWidth().padding(start = if (block.inset) 18.dp else 0.dp,
                    top = when { i == 0 -> 0.dp; block.title -> 18.dp; else -> 6.dp })) {
                    if (block.quote) Text("▎",color=c.hero)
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
