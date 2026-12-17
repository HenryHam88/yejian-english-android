package app.yejian.english.ui.game

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.yejian.english.AppState
import app.yejian.english.ai.CachedImage
import app.yejian.english.domain.game.*
import app.yejian.english.game.GameScreen
import app.yejian.english.game.PlayRequest
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import app.yejian.english.ai.pack.CompareSession
import app.yejian.english.ai.pack.ComparePair
import app.yejian.english.ai.pack.Decision
import java.io.File
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job

internal fun galleryItems(all: List<CachedImage>, query: String, keys: Set<String>?, mastery: Int,
                          sort: Int, known: (String) -> Boolean): List<CachedImage> {
    val q = GameText.norm(query)
    val result = all.filter { im ->
        (keys == null || im.key in keys) && (mastery == 0 || known(im.key) == (mastery == 1)) &&
            (q.isEmpty() || GameText.norm(im.word).contains(q) || im.zh.contains(q, ignoreCase = true))
    }
    return when (sort) {
        1 -> result.sortedBy { it.at }
        2 -> result.sortedBy { GameText.norm(it.word) }
        3 -> result.sortedByDescending { GameText.norm(it.word) }
        else -> result.sortedByDescending { it.at }
    }
}

@Composable
fun GalleryScreen(state: AppState) {
    val c = LocalYejian.current
    val cache = state.gameImageCache
    val packs = state.imagePacks
    val ver by packs.version.collectAsState()
    val prep by state.game.prep.state.collectAsState()
    val progress by state.game.images.progress.collectAsState()
    val lists by state.game.lists.collectAsState()
    val spell by state.game.spellVersion.collectAsState()
    val all = remember(ver, prep.drawDone, progress.done) { cache.all() }
    val recycled by produceState(0, ver) { value = withContext(Dispatchers.IO) { packs.recycle.list().size } }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val grid = rememberLazyGridState()
    val dir = LocalContext.current.cacheDir
    var query by remember { mutableStateOf("") }
    var order by remember { mutableIntStateOf(0) }
    var mastery by remember { mutableIntStateOf(0) }
    var list by remember { mutableStateOf<String?>(null) }
    var filters by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var multi by remember { mutableStateOf(false) }
    var sel by remember { mutableStateOf<CachedImage?>(null) }
    var export by remember { mutableStateOf<Set<String>?>(null) }
    var ask by remember { mutableStateOf<String?>(null) }
    var batch by remember { mutableStateOf<File?>(null) }
    var status by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val keys = remember(lists, list) {
        lists.find { it.id == list }?.words?.let { words -> state.fillGameMeanings(words).mapTo(hashSetOf()) { it.key } }
    }
    val visible = remember(all, query, keys, mastery, order, spell) {
        galleryItems(all, query, keys, mastery, order, state.game.spell::isMastered)
    }
    val chosen = if (multi) visible.filter { it.key in selected } else visible
    val filtered = query.isNotBlank() || list != null || mastery != 0
    fun clearSelection() { selected = emptySet(); multi = false }
    fun toggle(key: String) {
        focus.clearFocus()
        multi = true
        selected = if (key in selected) selected - key else selected + key
    }
    LaunchedEffect(query, mastery, list, order) { selected = emptySet(); grid.scrollToItem(0) }
    fun act(action: String, targets: List<CachedImage>) {
        if (job != null || targets.isEmpty()) return
        job = scope.launch {
            var tmp: File? = null
            try {
                status = if (action == "删除") "正在移入回收站…" else "正在重画…"
                if (action == "删除") {
                    val count = withContext(Dispatchers.IO) {
                        targets.count { im ->
                            runCatching {
                                if (cache.get(im.key) != im || packs.recycle.add(im, cache.file(im.key), "配图库批量删除") == null) false
                                else { cache.delete(im.key); true }
                            }.getOrDefault(false)
                        }
                    }
                    status = "已移入回收站 $count 张，未删除 ${targets.size - count} 张"
                    packs.changed()
                } else {
                    val folder = File(dir, "review-" + System.nanoTime())
                    tmp = folder
                    withContext(Dispatchers.IO) { check(folder.mkdirs()) }
                    val pairs = mutableListOf<ComparePair>()
                    for ((index, im) in targets.withIndex()) {
                        ensureActive()
                        status = "正在重画 ${index + 1} / ${targets.size}"
                        val word = withContext(Dispatchers.IO) { state.game.redrawWord(im) }
                        try { state.game.ensureBriefs(listOf(word)) }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { /* 可继续使用已有释义 */ }
                        val bytes = state.game.images.drawPreview(word).getOrNull() ?: continue
                        val file = File(folder, index.toString())
                        withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                        pairs += ComparePair(im, word) { if (file.exists()) file.readBytes() else null }
                    }
                    status = "生成 ${pairs.size} 张，未生成 ${targets.size - pairs.size} 张"
                    if (pairs.isNotEmpty()) {
                        packs.compare.value = CompareSession("对比配图", pairs) { choices ->
                            val failed = pairs.withIndex().count { (index, pair) ->
                                val decision = choices[index] ?: Decision.KEEP
                                decision != Decision.KEEP && runCatching {
                                    val data = pair.newBytes()
                                    data == null || cache.get(pair.current.key)?.at != pair.current.at ||
                                        packs.importer.applyOne(pair.current, pair.word, data, decision, "批量重画时换下") == null
                                }.getOrDefault(true)
                            }
                            packs.changed()
                            "已处理 ${pairs.size - failed} 张，失败 $failed 张。"
                        }
                        batch = folder
                        tmp = null
                    }
                }
                clearSelection()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                status = "已停止，未确认的新图不会替换原图"
                throw cancel
            } catch (e: Exception) { status = e.message ?: "操作失败" }
            finally {
                job = null
                withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { tmp?.deleteRecursively() }
            }
        }
    }
    val busy = job != null
    val canEdit = !busy && !progress.running && !prep.running
    val back = { if (multi) clearSelection() else state.game.go(GameScreen.Hub) }
    Box(Modifier.fillMaxSize()) {
        GameSubPage("单词配图", { if (!busy) back() }, "搜索英文或中文释义，长按图片多选。重新生成后先对比再替换。") {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true,
                placeholder = { Text("搜索单词或中文释义") }, shape = RoundedCornerShape(18.dp), colors = yFieldColors(),
                trailingIcon = { if (query.isNotEmpty()) TextButton({ query = "" }, enabled = !busy) { Text("清除") } })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Caption(if (multi) "已选 ${chosen.size} / ${visible.size}" else "${visible.size} / ${all.size} 张 · ${fmtBytes(all.sumOf { it.bytes })}", Modifier.weight(1f))
                TextButton({ filters = true; focus.clearFocus() }, enabled = !busy) { Text(if (list != null || mastery != 0 || order != 0) "筛选中" else "筛选排序") }
                TextButton({ if (multi) clearSelection() else { multi = true; focus.clearFocus() } }, enabled = !busy) { Text(if (multi) "取消" else "多选") }
            }
            if (busy) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Caption(status, Modifier.weight(1f))
                    if (status.startsWith("正在重画")) TextButton({ job?.cancel() }) { Text("停止") }
                }
            } else {
                var menu by remember(multi) { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (multi) {
                        val full = selected.isNotEmpty() && chosen.size == visible.size
                        YButton(if (full) "取消全选" else "全选结果", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true) {
                            selected = if (full) emptySet() else visible.mapTo(hashSetOf()) { it.key }
                        }
                    } else {
                        YButton("导入", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true) { state.game.go(GameScreen.PackImport) }
                    }
                    YButton(if (multi) "重画所选" else if (filtered) "重画结果" else "重画全部", Modifier.weight(1f),
                        kind = ButtonKind.SECONDARY, compact = true, enabled = canEdit && chosen.isNotEmpty()) { ask = "重画" }
                    Box(Modifier.weight(1f)) {
                        YButton("更多", Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY, compact = true) { menu = true }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.surface) {
                            DropdownMenuItem(text = { Text(if (multi) "导出所选" else if (filtered) "导出结果" else "导出配图包") },
                                enabled = chosen.isNotEmpty(), onClick = {
                                    menu = false
                                    export = if (multi || filtered) chosen.mapTo(hashSetOf()) { it.key } else emptySet()
                                })
                            DropdownMenuItem(text = { Text("回收站 $recycled") }, onClick = {
                                menu = false; state.game.go(GameScreen.Recycle)
                            })
                            DropdownMenuItem(text = { Text(if (multi) "删除所选" else if (filtered) "删除结果" else "全部清空", color = c.danger) },
                                enabled = canEdit && chosen.isNotEmpty(), onClick = { menu = false; ask = "删除" })
                        }
                    }
                }
                if (status.isNotEmpty()) Caption(status)
            }
            if (progress.running) Caption(progress.label)
            if (filtered && !multi && !busy) {
                val name = lists.find { it.id == list }?.name
                val title = listOfNotNull(name, listOf(null, "已掌握", "未掌握")[mastery]).joinToString(" · ")
                if (title.isNotBlank()) Caption(title)
            }
            if (prep.running) PrepProgressLines(prep)
            if (prep.stage != app.yejian.english.ai.GameImagePipeline.Stage.IDLE)
                DrawCountsLine(prep.counts, title = "本次预生成")
            if (visible.isEmpty()) Caption(if (all.isEmpty()) "还没有配图，可到关卡详情补图。" else "没有匹配的配图，请更换关键词或清除筛选。")
            LazyVerticalGrid(GridCells.Adaptive(100.dp), Modifier.weight(1f), state = grid,
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 8.dp)) {
                items(visible, key = { it.key }) { im ->
                    val checked = im.key in selected
                    Box(Modifier.border(if (checked) 2.dp else 0.dp, if (checked) c.gold else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(20.dp))) {
                        key(im.at) {
                            CachedThumb(state, im, longPress = { if (canEdit) toggle(im.key) }) {
                                if (!busy) { focus.clearFocus(); if (multi) toggle(im.key) else sel = im }
                            }
                        }
                        if (checked) Text("✓", Modifier.align(Alignment.TopEnd).background(c.hero, RoundedCornerShape(12.dp)).padding(6.dp), color = c.onHero)
                    }
                }
            }
        }
        PictureLayer(state, sel) { sel = null }
        export?.let { initial ->
            Surface(Modifier.fillMaxSize(), color = c.bg) { PackExportScreen(state, initial) { export = null } }
        }
        batch?.let { folder ->
            Surface(Modifier.fillMaxSize(), color = c.bg) {
                PackCompareScreen(state) {
                    packs.compare.value = null; batch = null
                    scope.launch(Dispatchers.IO) { folder.deleteRecursively() }
                }
            }
        }
    }
    if (filters) AlertDialog(onDismissRequest = { filters = false }, title = { Text("筛选与排序") }, containerColor = c.surface,
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            ChipRow("词单") {
                YChip("全部", list == null) { list = null }
                lists.forEach { l -> YChip(l.name, list == l.id) { list = l.id } }
            }
            ChipRow("拼写掌握") {
                listOf("全部", "已掌握", "未掌握").forEachIndexed { i, label -> YChip(label, mastery == i) { mastery = i } }
            }
            ChipRow("顺序") {
                listOf("最新", "最早", "A–Z", "Z–A").forEachIndexed { i, label -> YChip(label, order == i) { order = i } }
            }
        } }, confirmButton = { TextButton({ filters = false }) { Text("完成") } },
        dismissButton = { TextButton({ list = null; mastery = 0; order = 0 }) { Text("重置") } })
    ask?.let { action ->
        val targets = remember(action) { chosen.toList() }
        AlertDialog(onDismissRequest = { ask = null }, containerColor = c.surface,
            title = { Text("$action ${targets.size} 张配图？") },
            text = { Text(if (action == "删除") "移入回收站，7 天内可以恢复。" else if (!state.gameImageConfigured()) "请先配置生图模型。" else "预计 ${targets.size} 次生图请求，重试和提示词处理可能另计费用。生成完成后逐张对比再决定。") },
            confirmButton = { TextButton({ ask = null; act(action, targets) }, enabled = canEdit && (action == "删除" || state.gameImageConfigured())) { Text("确认$action") } },
            dismissButton = { TextButton({ ask = null }) { Text("取消") } })
    }
}
