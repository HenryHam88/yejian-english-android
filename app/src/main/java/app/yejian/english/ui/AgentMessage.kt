package app.yejian.english.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.dp

private val emphasis=Regex("""\*\*(.+?)\*\*|\*([^*]+)\*|`([^`]+)`""")
private fun inlineText(value:String)=buildAnnotatedString {
    var at=0
    for(m in emphasis.findAll(value)){
        append(value.substring(at,m.range.first))
        val style=when {m.groups[1]!=null->SpanStyle(fontWeight=FontWeight.Bold)
            m.groups[2]!=null->SpanStyle(fontStyle=FontStyle.Italic)
            else->SpanStyle(fontFamily=FontFamily.Monospace)}
        withStyle(style){append(m.groupValues.drop(1).first {it.isNotEmpty()})}
        at=m.range.last+1
    }
    append(value.drop(at))
}
@Composable internal fun AgentMessage(value:String){
    var full by remember(value){mutableStateOf(false)}
    val lines=(if(full)value else value.take(750)).lines()
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
        val scroll=rememberScrollState()
        for(line in lines)when {
            line.startsWith("#")->Text(inlineText(line.trimStart('#',' ')),style=MaterialTheme.typography.titleMedium)
            line.trim()=="---"->HorizontalDivider()
            line.startsWith(">")->Caption("▏ "+line.drop(1).trim())
            line.startsWith("|")->if(line.any {it.isLetterOrDigit()})Row(Modifier.horizontalScroll(scroll)){
                line.trim('|').split('|').forEach {Text(inlineText(it.trim()),Modifier.width(124.dp).padding(4.dp))}
            }
            else->Text(inlineText(line.replaceFirst(Regex("""^[-*] """),"• ")))
        }
        if(value.length>750)TextButton({full=!full}){Text(if(full)"收起" else "展开全文")}
    }
}
