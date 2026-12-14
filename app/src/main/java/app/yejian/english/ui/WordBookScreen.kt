package app.yejian.english.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.domain.vocab.WordStatus
import app.yejian.english.ui.theme.LocalYejian

/** 中6 生词本列表页：标记落盘的词（不懂/已掌握）可列出、筛选、改标记。 */
@Composable
fun WordBookScreen(state: AppState, onBack: () -> Unit) {
    val c = LocalYejian.current
    val wv by state.wordsVersion.collectAsState()
    var filter by remember { mutableStateOf<WordStatus?>(WordStatus.MARKED_UNKNOWN) }
    var q by remember { mutableStateOf("") }
    val all = remember(wv) { state.wordBook.all().filter { it.status != WordStatus.UNKNOWN.name } }
    val shown = all.filter { (filter == null || it.status == filter!!.name) && (q.isBlank() || it.lemma.contains(q.trim(), true)) }
    Column(Modifier.fillMaxSize()) {
        TextButton(onBack, Modifier.heightIn(min = 48.dp)) { Text("← 返回", color = c.text) }
        PageTitle("生词本")
        Caption("共 ${all.size} 个标记词 · 不懂 ${all.count { it.status == WordStatus.MARKED_UNKNOWN.name }} · 已掌握 ${all.count { it.status == WordStatus.KNOWN.name }}")
        OutlinedTextField(q, { q = it }, label = { Text("搜索生词") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(filter == null, { filter = null }, { Text("全部") }, Modifier.heightIn(min = 48.dp))
            FilterChip(filter == WordStatus.MARKED_UNKNOWN, { filter = WordStatus.MARKED_UNKNOWN }, { Text("不懂") }, Modifier.heightIn(min = 48.dp))
            FilterChip(filter == WordStatus.KNOWN, { filter = WordStatus.KNOWN }, { Text("已掌握") }, Modifier.heightIn(min = 48.dp))
        }
        if (shown.isEmpty()) Caption(if (all.isEmpty()) "还没有标记的词：在阅读页点词后选「标记不懂」或「认识/已掌握」。" else "当前筛选下没有词。")
        LazyColumn(Modifier.weight(1f)) {
            items(shown, key = { it.lemma }) { m ->
                val st = WordStatus.parse(m.status)
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.lemma, style = MaterialTheme.typography.titleMedium)
                        val gloss = remember(m.lemma, state.dictReady.collectAsState().value) {
                            state.dict.lookup(m.lemma).firstOrNull()?.senses?.firstOrNull()?.zh.orEmpty() }
                        Caption((if (st == WordStatus.MARKED_UNKNOWN) "不懂" else "已掌握") + if (gloss.isNotBlank()) " · $gloss" else "")
                    }
                    YChip("不懂", st == WordStatus.MARKED_UNKNOWN) { state.markWord(m.lemma, if (st == WordStatus.MARKED_UNKNOWN) WordStatus.UNKNOWN else WordStatus.MARKED_UNKNOWN) }
                    YChip("认识", st == WordStatus.KNOWN) { state.markWord(m.lemma, if (st == WordStatus.KNOWN) WordStatus.UNKNOWN else WordStatus.KNOWN) }
                }
                Hairline()
            }
        }
    }
}
