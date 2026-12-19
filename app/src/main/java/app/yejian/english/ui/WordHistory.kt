package app.yejian.english.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.yejian.english.AppState
import app.yejian.english.domain.cards.Occurrence
import app.yejian.english.domain.cards.StoredCard
import app.yejian.english.domain.game.GameText
import app.yejian.english.domain.space.SpaceScope

@Composable
internal fun WordHistory(state: AppState, close: () -> Unit) {
    val space by state.selectedSpace.collectAsState()
    val articles by state.articles.collectAsState()
    val version by state.cardsVersion.collectAsState()
    val spelling by state.game.spellVersion.collectAsState()
    val scope = remember(articles, space) { SpaceScope.articleIds(articles, space) }
    var q by rememberSaveable { mutableStateOf("") }
    var source by remember { mutableStateOf<Occurrence?>(null) }
    var practice by rememberSaveable { mutableStateOf<String?>(null) }
    val byWord = remember(scope,version) {
        SpaceScope.cardsIn(state.book.cards.values.filterNot { it.isDemo || it.excluded }, scope)
            .groupBy { it.point.headword.lowercase() }.toSortedMap()
    }
    val matches = remember(byWord, q) {
        byWord.filter { (word, cards) -> word.contains(q.trim(),true) || cards.any { it.senseZh.contains(q.trim(),true) } }.keys.toList()
    }
    val listState = key(q) { androidx.compose.foundation.lazy.rememberLazyListState() }
    Dialog({ if (practice != null) practice = null else close() }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Column(Modifier.padding(18.dp)) {
                val id = practice
                if (id != null) {
                    StudyView(state, null, emptySet(), 0.dp, listOf(id), scope, true) { practice = null }
                } else {
                    Row {
                        Text("我的卡片", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                        TextButton(close) { Text("关闭") }
                    }
                    ShelfSearchField(q, { q = it }, "搜英文或中文释义")
                    Caption("${state.spaceName(space)} · ${matches.size} 个词 · 按义项分别记录")
                    key(q, spelling) {
                        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(matches, key = { it }) { word ->
                                YCard {
                                    Text(word, style = MaterialTheme.typography.titleLarge)
                                    byWord.getValue(word).forEach { card ->
                                        SenseRow(state, card, scope, { source = it }) { practice = card.id }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    source?.let { o ->
        val a = state.article(o.articleId)
        val v = a?.versions?.find { it.versionNo == o.anchor.versionNo }
        val p = v?.paragraphs?.firstOrNull { para -> para.segments.any { it.id == o.anchor.segmentId } }
        Dialog({ source = null }) {
            YCard {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(a?.title.orEmpty(), style = MaterialTheme.typography.titleMedium)
                    Caption("原文版本 ${o.anchor.versionNo} · 不改变阅读位置")
                    if (p == null || state.resolveOccurrence(o) == null) Caption("原文不可用")
                    else p.segments.forEach { seg ->
                        if (seg.id == o.anchor.segmentId) Text(seg.text, Modifier.padding(vertical = 8.dp))
                        else Caption(seg.text)
                    }
                    TextButton({ source = null }) { Text("返回词义") }
                }
            }
        }
    }
}

@Composable
private fun SenseRow(state: AppState, card: StoredCard, scope: Set<String>?, open: (Occurrence) -> Unit, practice: () -> Unit) {
    val s = state.scheduler.state(card.id)
    val spell = state.game.spell.get(GameText.key(card.point.headword, card.senseZh))
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    Text(card.point.pos + "  " + card.senseZh)
    val due = s.due?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString() }
    Caption("阅读复习 ${s.reps} 次 · " + (due?.let { "下次 $it" } ?: "新卡"))
    Caption("拼写 · 正确 ${spell?.correct ?: 0} 次，错误 ${spell?.wrong ?: 0} 次")
    var log by rememberSaveable(card.id) { mutableStateOf(false) }
    Row {
        TextButton(practice) { Text("自由练习") }
        TextButton({ log=true }) { Text("单卡日志") }
    }
    if (log) ReviewHome(state,card.id) { log=false }
    val origins = card.occurrences.filter { (scope == null || it.articleId in scope) && state.resolveOccurrence(it) != null }
    if (origins.isEmpty()) Caption("暂无可查看的原句")
    origins.forEach { o ->
        TextButton({ open(o) }) { Text("查看原句 · " + state.article(o.articleId)?.title.orEmpty()) }
    }
}
