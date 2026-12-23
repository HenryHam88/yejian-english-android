package app.yejian.english.ui.game

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.yejian.english.domain.game.*
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian

private fun paging0(visible: List<Int>, current: Int): Int {
    val anchor = visible.indexOf(current).let { if (it >= 0) it else visible.indexOfFirst { i -> i >= current } }.let { if (it < 0) 0 else it }
    return MapPaging(anchor).page(anchor)
}

internal class PlanRouteState {
    var inPreview = false
    var map by mutableStateOf(true)
    var showTools by mutableStateOf(false)
    var query by mutableStateOf("")
    var filter by mutableStateOf("全部")
    var locate by mutableIntStateOf(0)
    val scroll = LazyListState()
    var positioned = false
    fun reset() {
        query = ""
        filter = "全部"
        locate++
    }
}

@Composable
internal fun ColumnScope.PlanMap(
    p: StudyPlan,
    state: PlanRouteState,
    enter: (Int) -> Unit,
    details: (Int) -> Unit,
    review: () -> Unit,
    openHardWords: (() -> Unit)? = null,
    openDashboard: (() -> Unit)? = null,
) {
    val colors = LocalYejian.current
    if (p.levels.isEmpty()) {
        Caption("先在计划首页导入单词，关卡路线会在这里显示。")
        return
    }
    val next = p.current()
    val current = next.coerceAtMost(p.levels.lastIndex)
    val query = state.query.trim()
    val filter = state.filter
    val map = state.map
    val all = query.isEmpty() && filter == "全部"
    val visible = remember(p, query, filter) {
        p.levels.indices.filter { i ->
            val match = if (query.isEmpty()) true else if (query.all(Char::isDigit)) i + 1 == query.toIntOrNull() else p.levels[i].any { k ->
                if (query.startsWith("#")) p.words[k]?.let { x ->
                    (x.mergedNumber.takeIf { it > 0 } ?: x.number) == query.drop(1).toIntOrNull()
                } == true else k.contains(query, true) || p.words[k]?.w?.zh?.contains(query) == true
            }
            match && when (filter) {
                "未满星" -> (p.progress.stars[i] ?: 0) < 3
                "易错" -> (p.progress.failures[i] ?: 0) > 0 || (p.progress.bestAccuracy[i] ?: 1f) < 0.8f
                else -> true
            }
        }
    }
    val scroll = state.scroll
    val every = p.rules.every
    val ready = p.nextStageEnd()
    val passed = p.clearedOrder().size
    var note by remember { mutableStateOf("") }
    val height = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    val contextRows = when { height < 620 -> 0; height < 760 -> 1; else -> 2 }
    LaunchedEffect(query, filter, state.locate, next) {
        if (!state.positioned && visible.isNotEmpty()) {
            if (map) scroll.scrollToItem(if (all) paging0(visible, current) else 0) else scroll.scrollToItem(if (all) (current - contextRows).coerceAtLeast(0) else 0)
        }
        state.positioned = true
    }
    fun locate() {
        note = ""
        state.positioned = false
        state.reset()
    }
    if (state.showTools) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            YChip("路线图", map) { state.map = true }
            Spacer(Modifier.width(6.dp))
            YChip("列表", !map) { state.map = false }
            Spacer(Modifier.weight(1f))
            TextButton({ details(current) }) { Text("关卡详情") }
            TextButton({ locate() }) { Text("定位当前") }
        }
        PlanInput(state.query, "关号、#序号或单词") {
            if (it.trim() != query) state.positioned = false
            state.query = it
            note = ""
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("全部", "未满星", "易错").forEach { f ->
                YChip(f, filter == f) { if (f != filter) { state.positioned = false; state.filter = f; note = "" } }
            }
            if (ready != null) TextButton(review) { Text("待复习 ${p.stageCount()} 轮") }
        }
        val first = visible.getOrNull(scroll.firstVisibleItemIndex) ?: visible.firstOrNull()
        if (first != null) {
            val start = first / 50 * 50
            Caption("第 ${start / 50 + 1} 章 · ${start + 1}～${minOf(start + 50, p.levels.size)} 关　" +
                if (all) "已过 $passed / ${p.levels.size}" else "匹配 ${visible.size} 关")
        } else Caption("没有匹配的关卡，点「定位当前」清除筛选。")
    }
    if (note.isNotEmpty()) Caption(note)
    val anchor = visible.indexOf(current).let { if (it >= 0) it else visible.indexOfFirst { i -> i >= current } }.let { if (it < 0) 0 else it }
    val paging = MapPaging(anchor)
    Box(Modifier.weight(1f, fill = false).fillMaxWidth().then(if (map) Modifier.aspectRatio(0.99f) else Modifier).clip(RoundedCornerShape(26.dp)).background(if (map) colors.sageSoft else colors.bg)) {
        if (!map) LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(vertical = 12.dp, horizontal = 8.dp)) {
            itemsIndexed(visible, key = { _, i -> i }) { pos, i ->
                val ok = p.rules.skip || p.progress.unlocked(i)
                val number = i + 1
                if (pos > 0 && visible[pos - 1] / 50 != i / 50)
                    Text("第 ${i / 50 + 1} 章", Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.titleMedium)
                YCard(Modifier.padding(bottom = 8.dp), onClick = if (ok) ({ enter(i) }) else null, padding = 12.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val st = p.progress.stars[i] ?: 0
                        Text("第 $number 关 · ${p.levels[i].size} 词" + if (st > 0) " · " + "★".repeat(st) else "",
                            Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                            color = if (i == next) colors.primary else colors.text)
                        TextButton({ details(i) }, enabled = ok) { Text("详情") }
                        TextButton({ enter(i) }, enabled = ok) { Text(if (ok) "挑战" else "未解锁") }
                    }
                }
            }
        } else {
            val pages = paging.pages(visible.size)
            LazyColumn(Modifier.fillMaxSize(), state = scroll) {
                items(pages) { pg ->
                    val positions = visible.indices.filter { paging.page(it) == pg }
                    val entries = positions.map { MapEntry(visible[it], it) }
                    val firstPos = positions.firstOrNull() ?: 0
                    if (firstPos > 0 && visible[firstPos - 1] / 50 != visible[firstPos] / 50 || positions.any { it > 0 && visible[it - 1] / 50 != visible[it] / 50 })
                        Text("第 ${visible[firstPos] / 50 + 1} 章", Modifier.padding(start = 12.dp, top = 8.dp), style = MaterialTheme.typography.titleMedium)
                    MapPage(
                        page = pg, paging = paging, entries = entries, progress = p.progress, cur = next,
                        unlocked = { i -> p.rules.skip || p.progress.unlocked(i) },
                        prev = if (firstPos > 0) MapEntry(visible[firstPos - 1], firstPos - 1) else null,
                        next = positions.lastOrNull()?.let { lp -> if (lp + 1 < visible.size) MapEntry(visible[lp + 1], lp + 1) else null },
                        lastPage = pg == pages - 1,
                    ) { enter(it) }
                    if (state.showTools && all && every > 0) positions.map { visible[it] }.filter { (it + 1) % every == 0 }.forEach { i ->
                        val number = i + 1
                        val status = when {
                            number <= p.lastStage -> "已完成"
                            number == ready -> "开始复习"
                            number <= passed -> "排队中"
                            else -> "还差 ${number - passed} 关"
                        }
                        YCard(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), onClick = {
                            if (number == ready) review()
                            else note = when {
                                number <= p.lastStage -> "本轮已完成，可从首页选择自由练习。"
                                number <= passed -> "请先完成第 ${(ready ?: number) / every} 轮复习。"
                                else -> "累计通过 $number 个不同关卡后开启，不影响继续闯关。"
                            }
                        }, padding = 12.dp, emphasized = number == ready) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("阶段复习 · 第 ${number / every} 轮", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                Text(status, color = if (number == ready) colors.primary else colors.text2)
                            }
                        }
                    }
                }
            }
        }
    }
    if (map && all) {
        Spacer(Modifier.height(14.dp))
        PrimaryButton(
            if (next == p.levels.size) "重玩第 ${current + 1} 关 →" else "继续第 ${current + 1} 关 →",
            Modifier.fillMaxWidth()
        ) { enter(current) }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable {
                openHardWords?.invoke() ?: details(current)
            }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text(if (openHardWords != null) "难词本" else "关卡详情", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium), color = colors.text)
            }
            Box(Modifier.width(1.dp).height(18.dp).background(colors.line))
            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable {
                openDashboard?.invoke() ?: run { state.showTools = !state.showTools }
            }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text(if (openDashboard != null) "学习数据" else if (state.showTools) "收起筛选" else "筛选与列表", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium), color = colors.text)
            }
        }
    }
}
