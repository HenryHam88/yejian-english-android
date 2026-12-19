package app.yejian.english.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.yejian.english.AppState
import app.yejian.english.domain.cards.CardMode
import app.yejian.english.domain.events.*
import app.yejian.english.domain.space.SpaceScope
import app.yejian.english.domain.srs.Rating
import app.yejian.english.ui.theme.LocalYejian
import java.time.*
import java.time.format.DateTimeFormatter

internal fun reviewTime(time: Long): String = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

internal fun LearningEvent.reviewLabel(): String {
    if (type == EventType.CARD_CREATED) return "制卡"
    val label = Rating.entries.find { it.name == rating }?.zh
        ?: when (correct) { false -> "未记住"; true -> "记住了"; null -> "已评分" }
    return (if (firstIndependent) "初学" else "复习") + " · " + label
}

@Composable
internal fun reviewNow(state: AppState): Long {
    val time by state.reviewClock.collectAsState()
    LaunchedEffect(state) {
        while (true) {
            state.refreshReviewTime()
            kotlinx.coroutines.delay(15000)
        }
    }
    return time
}

@Composable
internal fun ReviewEntry(state: AppState, summary: String = "新卡、到期和学习日志") {
    var open by rememberSaveable { mutableStateOf(false) }
    YCard(onClick={ open=true },padding=14.dp) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("闪卡复习",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                Caption(summary)
            }
            Text("进入 ›", color=LocalYejian.current.sage)
        }
    }
    if (open) ReviewHome(state) { open=false }
}

@Composable
internal fun ReviewHome(state: AppState, only: String? = null, close: () -> Unit) {
    val c = LocalYejian.current
    val space by state.selectedSpace.collectAsState()
    val articles by state.articles.collectAsState()
    val version by state.cardsVersion.collectAsState()
    val scope = remember(space,articles) { SpaceScope.articleIds(articles,space) }
    val cards = remember(version,scope,only) {
        SpaceScope.cardsIn(state.book.cards.values.filterNot { it.isDemo || it.excluded },scope)
            .filter { only == null || it.id == only }.associateBy { it.id }
    }
    val events = remember(cards,version,scope) {
        state.events.cardHistory(cards.keys).filter { scope == null || it.articleId in scope }
    }
    val now = reviewNow(state)
    val start = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val today = remember(events,start) { events.filter { it.type == EventType.CARD_REVIEW && it.epochMillis >= start } }
    val due = remember(cards,version,now) { state.dueQueue(scope,now).filter { it in cards } }
    val fresh = remember(cards,version) { cards.keys.filter { state.scheduler.state(it).isNew } }
    val next = remember(cards,version,due) {
        val skip = due.toSet()
        cards.keys.filterNot { it in skip }.mapNotNull { state.scheduler.state(it).due }.minOrNull()
    }
    var list by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var browse by rememberSaveable { mutableStateOf(false) }
    var upcoming by rememberSaveable { mutableStateOf(false) }
    val logScroll = key(search,upcoming) { androidx.compose.foundation.lazy.rememberLazyListState() }
    val rows = remember(search,events,cards) { events.filter { e ->
        val card = cards.getValue(e.itemKey)
        card.point.headword.contains(search.trim(),true) || card.senseZh.contains(search.trim())
    } }
    Dialog({ if (list == null) close() else list=null },properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize().systemBarsPadding().imePadding(),color=c.bg,contentColor=c.text) {
            Column(Modifier.fillMaxSize().padding(horizontal=16.dp)) {
                val queue = list
                if (queue != null) {
                    StudyView(state,null,emptySet(),0.dp,queue,scope,false) { list=null; state.refreshReviewTime() }
                } else {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(if (only == null) "闪卡复习" else "单卡日志",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                        TextButton(close) { Text("关闭") }
                    }
                    LazyColumn(Modifier.fillMaxSize(),state=logScroll,verticalArrangement=Arrangement.spacedBy(10.dp),contentPadding=PaddingValues(bottom=24.dp)) {
                        item {
                            YCard(padding=16.dp) {
                                if (only == null) Caption(state.spaceName(space) + " · 共 ${cards.size} 张")
                                else Text(cards[only]?.point?.headword.orEmpty(),style=MaterialTheme.typography.titleLarge)
                                Text("今天学了 ${today.distinctBy { it.itemKey }.size} 张 · 评分 ${today.size} 次",
                                    style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(vertical=6.dp))
                                if (due.isNotEmpty()) PrimaryButton("复习到期卡 · ${due.size} 张",Modifier.fillMaxWidth()) { list=due }
                                else Caption("当前没有到期卡片")
                                if (next != null) Caption("下次复习 " + reviewTime(next))
                                if (fresh.isNotEmpty()) TextButton({ list=fresh }) { Text("学习新卡 · ${fresh.size} 张") }
                                if (cards.isEmpty()) Caption("在文章的「闪卡」里选择单词并制卡，或从词库添加。")
                                if (only == null && scope != null) {
                            Caption("日志只统计当前空间的评分。游戏错词和词库卡可在全部空间查看。")
                            TextButton({ state.selectSpace(app.yejian.english.domain.space.ALL_SPACES) }) { Text("切换到全部空间") }
                        }
                        if (only == null && cards.isNotEmpty()) TextButton({ browse=true }) { Text("查卡片和原句") }
                            }
                        }
                        item {
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                YChip("学习日志",!upcoming) { upcoming=false }
                                YChip("复习安排",upcoming) { upcoming=true }
                            }
                            if (only == null) ShelfSearchField(search,{search=it},"搜索单词或释义")
                        }
                        if (upcoming) {
                            val scheduled = cards.values.filter { it.point.headword.contains(search.trim(),true) || it.senseZh.contains(search.trim()) }
                                .sortedBy { state.scheduler.state(it.id).due ?: Long.MAX_VALUE }
                            items(scheduled,key={ "due-"+it.id }) { card ->
                                val s = state.scheduler.state(card.id)
                                Text(card.point.headword + " · " + card.senseZh,style=MaterialTheme.typography.titleMedium)
                                Caption(s.due?.let { reviewTime(it) } ?: "新卡 · 首次评分后安排复习")
                                HorizontalDivider(color=c.line)
                            }
                        } else {
                            if (rows.isEmpty()) item { Caption(if (search.isBlank()) "还没有正式学习记录。自由练习不计入排期。" else "没有匹配的记录") }
                            items(rows,key={it.eventId}) { event ->
                                val card = cards.getValue(event.itemKey)
                                val origin = event.articleId?.let { state.article(it)?.title }
                                Caption(reviewTime(event.epochMillis) + " · " + event.reviewLabel())
                                Text(card.point.headword + " · " + card.senseZh,style=MaterialTheme.typography.titleMedium)
                                Caption((if (card.mode == CardMode.SPELL) "拼写卡" else "认词卡") + (origin?.let { " · $it" } ?: ""))
                                event.nextDue?.let { Caption("当次安排 " + reviewTime(it)) }
                                HorizontalDivider(color=c.line)
                            }
                        }
                    }
                }
            }
        }
    }
    if (browse) WordHistory(state) { browse=false }
}
