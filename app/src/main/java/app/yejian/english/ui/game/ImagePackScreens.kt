package app.yejian.english.ui.game

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.AppState
import app.yejian.english.ai.CachedImage
import app.yejian.english.ai.pack.*
import app.yejian.english.data.GameImageCodec
import app.yejian.english.domain.game.GameText
import app.yejian.english.domain.game.GameWord
import app.yejian.english.game.GameScreen
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

private val dateFmt = java.text.SimpleDateFormat("M月d日 HH:mm", java.util.Locale.CHINA)
private fun mb(b: Long): String = if (b < 1024L * 1024) ((b + 1023) / 1024).toString() + " KB" else String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)

/** 从字节解码的小图（后台解码）。 */
@Composable
fun BytesThumb(key: Any, size: Dp, modifier: Modifier = Modifier, onClick: ((ImageBitmap) -> Unit)? = null, load: () -> ByteArray?) {
    val c = LocalYejian.current
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(48)
    val bmp by produceState<ImageBitmap?>(null, key, px) { value = withContext(Dispatchers.IO) { runCatching { load()?.let { GameImageCodec.decodeForCard(it, px) } }.getOrNull() } }
    val shape = RoundedCornerShape(16.dp)
    Box(modifier.size(size).clip(shape).border(1.dp, c.line.copy(alpha = 0.65f), shape).background(c.track.copy(alpha = 0.6f))
        .then(if (onClick != null) Modifier.clickable { bmp?.let(onClick) } else Modifier), contentAlignment = Alignment.Center) {
        bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

// ———————————— 导出 ————————————

private enum class ExportScope(val zh: String) { ALL("全部配图"), LIST("一个词单"), WORDS("选几个词") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PackExportScreen(state: AppState, initial: Set<String> = emptySet(), onClose: (() -> Unit)? = null) {
    val c = LocalYejian.current
    val packs = state.imagePacks
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val lists by state.game.lists.collectAsState()
    val ver by packs.version.collectAsState()
    val all = remember(ver) { state.gameImageCache.all() }
    var sc by remember { mutableStateOf(if (initial.isEmpty()) ExportScope.ALL else ExportScope.WORDS) }
    var listId by remember { mutableStateOf<String?>(null) }
    val picked = remember { mutableStateMapOf<String, Boolean>().apply { initial.forEach { put(it, true) } } }
    var query by remember { mutableStateOf("") }
    var onlyNew by remember { mutableStateOf(false) }
    var quality by remember { mutableStateOf(PackQuality.COMPRESSED) }
    var running by remember { mutableStateOf(false) }
    var done by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    val cancel = remember { AtomicBoolean(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var markTick by remember { mutableIntStateOf(0) }

    val list = lists.firstOrNull { it.id == listId }
    val scopeId = when (sc) { ExportScope.ALL -> "all"; ExportScope.LIST -> "list:" + (listId ?: ""); ExportScope.WORDS -> "words" }
    val scopeLabel = when (sc) { ExportScope.ALL -> "全部配图"; ExportScope.LIST -> "词单「" + (list?.name ?: "") + "」"; ExportScope.WORDS -> "选中的词" }
    val pickedKeys = picked.filterValues { it }.keys.toSet()
    val inScope: Pair<Int, List<CachedImage>> = remember(sc, list, all, pickedKeys) {
        when (sc) {
            ExportScope.ALL -> all.size to all
            ExportScope.LIST -> { val ws = list?.words.orEmpty().distinctBy { it.key }
                ws.size to ws.mapNotNull { w -> state.gameImageCache.find(w)?.let { state.gameImageCache.get(it) } }.distinctBy { it.key } }
            ExportScope.WORDS -> { val ims = all.filter { it.key in pickedKeys }; ims.size to ims }
        }
    }
    val mark = remember(scopeId, markTick) { packs.marks.get(scopeId) }
    val items = remember(inScope, onlyNew, mark) { if (onlyNew) packs.marks.newSince(scopeId, inScope.second) else inScope.second }
    val est = items.sumOf { it.bytes } + items.size * 300L + 4096
    val now = remember { System.currentTimeMillis() }

    fun start(open: (Int) -> java.io.OutputStream, single: Boolean, cleanup: () -> Unit) {
        running = true; cancel.set(false); done = 0; total = items.size; note = null
        val sel = items; val sid = scopeId; val label = scopeLabel; val totalScope = inScope.first; val incr = onlyNew; val q = quality
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching {
                val (style, pid) = packs.style()
                packs.exporter.export(sel, q, PackExporter.Meta(packs.appVersion, style, pid, label, totalScope, incr), open,
                    partLimit = if (single) Long.MAX_VALUE else ImagePack.PART_LIMIT, progress = { d, t -> done = d; total = t }, cancelled = { cancel.get() })
            } }
            running = false
            r.onSuccess { res ->
                if (res.cancelled) { withContext(Dispatchers.IO) { runCatching(cleanup) }; note = "已取消，没写完的文件已删除" }
                else { withContext(Dispatchers.IO) { packs.marks.record(sid, res.exported) }; markTick++
                    note = "已导出 " + res.included + " 张 · " + mb(res.bytes) + (if (res.parts > 1) " · 分成 " + res.parts + " 个文件" else "") +
                        (if (res.failed.isNotEmpty()) " · " + res.failed.size + " 张读不出来，已跳过" else "") }
            }.onFailure { e -> withContext(Dispatchers.IO) { runCatching(cleanup) }; note = "导出失败：" + (e.message ?: e.javaClass.simpleName) }
        }
    }
    val creator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri == null) { note = "已取消"; return@rememberLauncherForActivityResult }
        start({ ctx.contentResolver.openOutputStream(uri, "w") ?: throw java.io.IOException("打不开这个位置") }, true) { DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
    }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { t: Uri? ->
        if (t == null) { note = "已取消"; return@rememberLauncherForActivityResult }
        val made = ArrayList<Uri>()
        start({ i -> val parent = DocumentsContract.buildDocumentUriUsingTree(t, DocumentsContract.getTreeDocumentId(t))
            val u = DocumentsContract.createDocument(ctx.contentResolver, parent, "application/zip", ImagePack.fileName(now, i)) ?: throw java.io.IOException("建不了文件")
            made += u; ctx.contentResolver.openOutputStream(u, "w") ?: throw java.io.IOException("打不开这个位置") }, false) {
            made.forEach { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, it) } } }
    }

    GameSubPage("导出配图包", { if (!running) { if (onClose != null) onClose() else state.game.go(GameScreen.Gallery) } }, "把本机已经画好的配图打包成一个 .zip（图片 + manifest.json），可以发给别人或放到 GitHub 上。只导出有图的词；压缩只作用于导出的副本，本机原图不变。") {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SectionHeader("范围")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportScope.entries.forEach { s -> YChip(s.zh, sc == s) { sc = s } }
            }
            if (sc == ExportScope.LIST) {
                Spacer(Modifier.height(10.dp))
                if (lists.isEmpty()) Caption("还没有词单。")
                else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    lists.forEach { l -> YChip(l.name + " · " + l.words.size, listId == l.id) { listId = l.id } } }
            }
            if (sc == ExportScope.WORDS) {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("搜索单词或释义") }, shape = RoundedCornerShape(16.dp), colors = yFieldColors())
                val shown = remember(all, query) { val q = query.trim().lowercase(); if (q.isEmpty()) all else all.filter { it.word.lowercase().contains(q) || it.zh.contains(q) } }
                Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Caption("已选 " + pickedKeys.size + " 个", Modifier.weight(1f))
                    YButton("全选", kind = ButtonKind.SECONDARY, compact = true) { shown.forEach { picked[it.key] = true } }
                    YButton("清空", kind = ButtonKind.SECONDARY, compact = true) { picked.clear() }
                }
                val shape = RoundedCornerShape(20.dp)
                LazyColumn(Modifier.fillMaxWidth().height(240.dp).clip(shape).background(c.surface).border(1.dp, c.line.copy(alpha = 0.65f), shape)) {
                    items(shown, key = { it.key }) { im ->
                        Row(Modifier.fillMaxWidth().clickable { picked[im.key] = !(picked[im.key] ?: false) }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(picked[im.key] == true, { v -> picked[im.key] = v }, colors = CheckboxDefaults.colors(checkedColor = c.hero, checkmarkColor = c.onHero, uncheckedColor = c.line))
                            Text(im.word, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            Spacer(Modifier.width(8.dp)); Caption(GameText.sense(im.zh))
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface).border(1.dp, c.line.copy(alpha = 0.65f), RoundedCornerShape(20.dp))
                .clickable { onlyNew = !onlyNew }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("只导出上次导出后新增的", style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                    Caption(mark?.let { "上次导出：" + dateFmt.format(java.util.Date(it.at)) + " · 累计 " + it.keys.size + " 张" } ?: "这个范围还没导出过（会导出全部）")
                }
                Switch(onlyNew, { onlyNew = it }, colors = ySwitchColors())
            }
            SectionHeader("画质")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { PackQuality.entries.forEach { q -> YChip(q.zh, quality == q) { quality = q } } }
            Caption(if (quality == PackQuality.COMPRESSED) "WebP，长边不超过 512px，每张约 10–20 KB，游戏卡片上看足够清楚。本机本来就是 320px 的小图原样放进包里，不二次压缩。" else "和本机保存的文件一模一样。", Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(12.dp))
            YCard(Modifier.fillMaxWidth()) {
                Text("将导出 " + items.size + " 张", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = c.text)
                Caption(scopeLabel + "：" + inScope.first + " 个词 · 有图 " + inScope.second.size + " · 没图 " + (inScope.first - inScope.second.size).coerceAtLeast(0) + "（没图的不导出）")
                if (onlyNew) Caption("其中上次导出后新增 " + items.size + " 张")
                Caption("预计约 " + mb(est) + (if (est > ImagePack.PART_LIMIT) " · 超过 1.9GB，会分成 " + ((est + ImagePack.PART_LIMIT - 1) / ImagePack.PART_LIMIT) + " 个文件（每个都能单独导入）" else ""))
                Caption("文件名：" + ImagePack.fileName(now))
            }
            Spacer(Modifier.height(12.dp))
            if (running) {
                LinearProgressIndicator(progress = { if (total == 0) 0f else done.toFloat() / total }, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)), color = c.gold, trackColor = c.track)
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Caption("已写入 " + done + "/" + total, Modifier.weight(1f))
                    YButton("取消", kind = ButtonKind.SECONDARY, compact = true) { cancel.set(true) }
                }
            } else PrimaryButton("导出（选择保存位置）", Modifier.fillMaxWidth(), enabled = items.isNotEmpty()) {
                if (est > ImagePack.PART_LIMIT) tree.launch(null) else creator.launch(ImagePack.fileName(now))
            }
            note?.let { Caption(it, Modifier.padding(top = 8.dp)) }
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ———————————— 导入 ————————————

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PackImportScreen(state: AppState) {
    val c = LocalYejian.current
    val packs = state.imagePacks
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val preview by packs.pendingImport.collectAsState()
    var url by remember { mutableStateOf("") }
    var dl by remember { mutableStateOf<PackDownloader.Progress?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf(ConflictMode.SKIP) }
    var note by remember { mutableStateOf<String?>(null) }
    val cancel = remember { AtomicBoolean(false) }

    fun inspect(files: List<File>) {
        busy = "正在校验…"; cancel.set(false)
        job = scope.launch {
            val p = withContext(Dispatchers.IO) { PackReader.inspect(files, state.gameImageCache, progress = { n -> busy = "正在校验 " + n + " 张…" }, cancelled = { cancel.get() }) }
            busy = null; job = null
            if (cancel.get()) note = "已取消" else { packs.pendingImport.value = p; note = null }
        }
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        busy = "正在读取文件…"; note = null; packs.pendingImport.value = null
        job = scope.launch {
            val files = withContext(Dispatchers.IO) { runCatching {
                packs.importDir.deleteRecursively(); packs.importDir.mkdirs()
                uris.mapIndexed { i, u -> val f = File(packs.importDir, "in-" + i + ".zip")
                    (ctx.contentResolver.openInputStream(u) ?: throw java.io.IOException("打不开文件")).use { input -> f.outputStream().use { input.copyTo(it, 64 * 1024) } }; f }
            } }
            files.onSuccess { inspect(it) }.onFailure { busy = null; job = null; note = "读取失败：" + (it.message ?: "") }
        }
    }

    GameSubPage("导入配图包", { if (busy == null) state.game.go(GameScreen.Gallery) }, "导入别人分享的配图包（.zip）。新词的图直接可用，不再发生图请求；和本机一样的图自动跳过。") {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SectionHeader("从文件")
            SecondaryButton("选择配图包文件（分卷可以一起选）", Modifier.fillMaxWidth(), enabled = busy == null && dl == null) { opener.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }
            SectionHeader("从链接")
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("配图包链接（如 GitHub Release 附件）") }, shape = RoundedCornerShape(16.dp), colors = yFieldColors())
            val resumable = remember(url, dl) { if (url.isBlank()) 0L else runCatching { packs.downloader.partial(url) }.getOrDefault(0L) }
            if (resumable > 0 && dl == null) Caption("上次下到 " + mb(resumable) + "，会接着下", Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(8.dp))
            val d = dl
            if (d != null) {
                LinearProgressIndicator(progress = { if (d.total > 0) d.bytes.toFloat() / d.total else 0f }, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)), color = c.gold, trackColor = c.track)
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Caption("已下载 " + mb(d.bytes) + (if (d.total > 0) " / " + mb(d.total) else ""), Modifier.weight(1f))
                    YButton("取消", kind = ButtonKind.SECONDARY, compact = true) { job?.cancel() }
                }
            } else PrimaryButton("下载并校验", Modifier.fillMaxWidth(), enabled = busy == null && url.isNotBlank()) {
                note = null; packs.pendingImport.value = null; dl = PackDownloader.Progress(0, -1, false)
                job = scope.launch {
                    val r = runCatching { packs.downloader.download(url) { p -> dl = p } }
                    dl = null; job = null
                    r.onSuccess { inspect(listOf(it)) }.onFailure { e -> note = if (e is kotlinx.coroutines.CancellationException) "已暂停，再点一次会接着下" else "下载失败：" + (e.message ?: e.javaClass.simpleName) }
                }
            }
            busy?.let { b -> Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Caption(b, Modifier.weight(1f)); YButton("取消", kind = ButtonKind.SECONDARY, compact = true) { cancel.set(true); job?.cancel() } } }
            preview?.let { p -> ImportPreviewCard(p, mode, { mode = it }) {
                busy = "正在导入…"
                scope.launch {
                    val compare = mode == ConflictMode.COMPARE && p.conflicts.isNotEmpty()
                    val r = withContext(Dispatchers.IO) { packs.importer.apply(p, mode, includeConflicts = !compare, progress = { a, b -> busy = "正在导入 " + a + "/" + b + "…" }) }
                    packs.changed(); busy = null; packs.pendingImport.value = null
                    if (!compare) withContext(Dispatchers.IO) { packs.cleanup(p) }
                    note = "已导入：" + r.label
                    if (compare) {
                        packs.compare.value = packs.conflictSession(p) { packs.cleanup(p) }
                        state.game.compareBack.value = GameScreen.Gallery
                        state.game.go(GameScreen.PackCompare)
                    }
                }
            } }
            note?.let { Caption(it, Modifier.padding(top = 10.dp)) }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImportPreviewCard(p: ImportPreview, mode: ConflictMode, onMode: (ConflictMode) -> Unit, onImport: () -> Unit) {
    val c = LocalYejian.current
    Spacer(Modifier.height(16.dp))
    YCard(Modifier.fillMaxWidth()) {
        Text("预览", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = c.text)
        p.manifests.firstOrNull()?.let { m ->
            Caption("来自 页间 " + m.app.ifBlank { "?" } + " · " + java.text.SimpleDateFormat("yyyy/M/d", java.util.Locale.CHINA).format(java.util.Date(m.createdAt)) +
                (if (m.style.isNotBlank()) " · 画风 " + m.style else "") + (if (m.incremental) " · 增量包" else "") + (if (p.files.size > 1) " · " + p.files.size + " 个文件" else ""))
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(p.total.toString(), "共", Modifier.weight(1f)); StatTile(p.fresh.size.toString(), "新增", Modifier.weight(1f))
            StatTile(p.conflicts.size.toString(), "冲突", Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Caption("完全相同 " + p.identical + " 张（自动跳过，不算冲突）")
        if (p.invalid.isNotEmpty()) Caption("无效 " + p.invalid.size + " 张（不导入）")
        p.invalid.take(5).forEach { Caption("· " + it.where + "：" + it.reason) }
        if (p.invalid.size > 5) Caption("…还有 " + (p.invalid.size - 5) + " 条")
        if (p.conflicts.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("同一个词 + 义项本机已经有图（" + p.conflicts.size + " 张）", style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ConflictMode.entries.forEach { m -> YChip(m.zh + (if (m == ConflictMode.SKIP) "（默认）" else ""), mode == m) { onMode(m) } } }
            Caption(when (mode) { ConflictMode.SKIP -> "保留本机的图，只导入新词。"; ConflictMode.REPLACE -> "冲突的都换成包里的图，旧图放进回收站（7 天内可恢复）。"; ConflictMode.COMPARE -> "先导入新词，再一张张对比决定。" }, Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(12.dp))
        val n = p.fresh.size + if (mode == ConflictMode.REPLACE) p.conflicts.size else 0
        PrimaryButton(if (!p.importable) "没有可导入的图" else if (mode == ConflictMode.COMPARE && p.conflicts.isNotEmpty()) "导入并开始对比" else "导入 " + n + " 张", Modifier.fillMaxWidth(), enabled = p.importable) { onImport() }
    }
}

// ———————————— 对比 ————————————

@Composable
fun PackCompareScreen(state: AppState, review:Boolean=false, onClose: (() -> Unit)? = null) {
    val c = LocalYejian.current
    val packs = state.imagePacks
    val scope = rememberCoroutineScope()
    val session = if(review) state.tasks.comparison else packs.compare.collectAsState().value
    fun discard() { if(review) state.tasks.clearComparison() else packs.compare.value=null }
    val back: () -> Unit = onClose ?: { state.game.go(state.game.compareBack.value) }
    val s = session
    if (s == null || s.pairs.isEmpty()) { GameSubPage("对比配图", back) { Caption("没有要对比的图。") }; return }
    val n = s.pairs.size
    val decisions = if(review) state.tasks.choices else remember(s.id) { mutableStateMapOf<Int, Decision>() }
    val pager = rememberPagerState(pageCount = { n })
    var finished by remember(s.id) { mutableStateOf<String?>(null) }
    var applying by remember(s.id) { mutableStateOf(false) }
    var zoom by remember { mutableStateOf<ImageBitmap?>(null) }
    fun finishIfDone() {
        if (decisions.size < n || applying || finished != null) return
        applying = true
        scope.launch { val msg = withContext(Dispatchers.IO) { runCatching { s.onDone(decisions.toMap()) }.getOrElse { "出错了：" + (it.message ?: "") } }; finished = msg; applying = false }
    }
    fun decide(i: Int, d: Decision) {
        decisions[i] = d
        if (decisions.size == n) finishIfDone()
        else { val next = ((i + 1 until n) + (0 until i)).firstOrNull { it !in decisions } ?: return; scope.launch { pager.animateScrollToPage(next) } }
    }
    val leave: () -> Unit = { if (!applying) { if (finished != null) discard(); back() } }
    Box(Modifier.fillMaxSize()) {
        GameSubPage("对比配图", leave, "上面是本机现在的图，下面是新的。左右滑动切换；点图放大。换下来的旧图放进回收站，7 天内可恢复。") {
            val f = finished
            if (f != null) {
                YCard(Modifier.fillMaxWidth()) { Text(f, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text) }
                Spacer(Modifier.height(12.dp))
                PrimaryButton("完成", Modifier.fillMaxWidth()) { discard(); back() }
                return@GameSubPage
            }
            val i = pager.currentPage
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text((i + 1).toString() + "/" + n, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                Spacer(Modifier.width(10.dp))
                Caption("已决定 " + decisions.size + (decisions[i]?.let { " · 这一对：" + it.zh } ?: ""), Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), pageSpacing = 16.dp) { page ->
                val pair = s.pairs[page]
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CompareBlock("现在的", pair.current.key + "@" + pair.current.at, pair.current.word, pair.current.zh, Modifier.weight(1f), { zoom = it }) { state.gameImageCache.bytes(pair.current.key) }
                    CompareBlock("新的", "new-" + s.id + "-" + page, pair.word.word, pair.word.zh, Modifier.weight(1f), { zoom = it }) { pair.newBytes() }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                YButton("保留现在的", Modifier.weight(1.2f), kind = ButtonKind.SECONDARY, compact = true, enabled = !applying) { decide(i, Decision.KEEP) }
                YButton("换成新的", Modifier.weight(1f), kind = ButtonKind.PRIMARY, compact = true, enabled = !applying) { decide(i, Decision.REPLACE) }
                YButton("两张都留", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true, enabled = !applying) { decide(i, Decision.BOTH) }
            }
            if (n > 1) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YButton("剩下的全部保留", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true, enabled = !applying) { (0 until n).filter { it !in decisions }.forEach { decisions[it] = Decision.KEEP }; finishIfDone() }
                    YButton("剩下的全部换新", Modifier.weight(1f), kind = ButtonKind.SECONDARY, compact = true, enabled = !applying) { (0 until n).filter { it !in decisions }.forEach { decisions[it] = Decision.REPLACE }; finishIfDone() }
                }
            }
            if (applying) Caption("正在处理…", Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(12.dp))
        }
        zoom?.let { z ->
            BackHandler { zoom = null }
            Box(Modifier.fillMaxSize().background(Color(0xFF2A2118).copy(alpha = 0.92f)).clickable(remember { MutableInteractionSource() }, null) { zoom = null }, contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(z, null, Modifier.fillMaxWidth().aspectRatio(1f).padding(16.dp).clip(RoundedCornerShape(24.dp)), contentScale = ContentScale.Fit)
                    Text("点任意处关闭", color = c.onHero.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun CompareBlock(label: String, key: String, word: String, zh: String, modifier: Modifier, onZoom: (ImageBitmap) -> Unit, load: () -> ByteArray?) {
    val c = LocalYejian.current
    val shape = RoundedCornerShape(24.dp)
    BoxWithConstraints(modifier.fillMaxWidth()
        .shadow(5.dp, shape, ambientColor = c.brown.copy(alpha = 0.18f), spotColor = c.brown.copy(alpha = 0.22f))
        .clip(shape).background(c.surface).border(1.dp, c.line.copy(alpha = 0.65f), shape).padding(12.dp)) {
      val side = minOf(maxHeight, maxWidth * 0.62f)
      Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        BytesThumb(key, side, onClick = onZoom, load = load)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Pill(label, if (label == "新的") Tone.STRONG else Tone.ACCENT)
            Spacer(Modifier.height(8.dp))
            Text(word, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = c.text, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(GameText.sense(zh).ifBlank { "（没有释义）" }, style = MaterialTheme.typography.bodyMedium, color = c.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Caption("点图放大")
        }
      }
    }
}

// ———————————— 回收站 ————————————

@Composable
fun RecycleScreen(state: AppState) {
    val c = LocalYejian.current
    val packs = state.imagePacks
    val scope = rememberCoroutineScope()
    val ver by packs.version.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    val items by produceState(emptyList<RecycledImage>(), ver, tick) { value = withContext(Dispatchers.IO) { packs.recycle.list() } }
    var confirm by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    GameSubPage("回收站", { state.game.go(GameScreen.Gallery) }, "换下来或删掉的配图在这里保留 7 天，过期自动清理。恢复时如果那个词现在有图，现在的图也会先放进回收站。") {
        Caption("换下来或删掉的图保留 7 天，可以恢复。")
        note?.let { Caption(it, Modifier.padding(top = 4.dp)) }
        Spacer(Modifier.height(8.dp))
        if (items.isEmpty()) EmptyState(Icons.Default.Delete, "回收站是空的", "换图或删除时，旧图会先放在这里。")
        else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 8.dp)) {
                items(items, key = { it.id }) { r ->
                    val rowShape = RoundedCornerShape(20.dp)
                    Row(Modifier.fillMaxWidth().clip(rowShape).background(c.surface).border(1.dp, c.line.copy(alpha = 0.65f), rowShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        BytesThumb(r.id, 56.dp) { packs.recycle.bytes(r) }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(r.image.word, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Caption(GameText.sense(r.image.zh) + (if (r.reason.isNotBlank()) " · " + r.reason else ""), Modifier)
                            Caption(dateFmt.format(java.util.Date(r.at)) + " · 还剩 " + packs.recycle.daysLeft(r) + " 天")
                        }
                        YButton("恢复", kind = ButtonKind.SECONDARY, compact = true, icon = Icons.Default.Refresh) {
                            scope.launch { val ok = withContext(Dispatchers.IO) { packs.recycle.restore(r, state.gameImageCache) }; packs.changed(); tick++
                                note = if (ok) "已恢复「" + r.image.word + "」" else "没恢复成" }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (confirm) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 12.dp)) {
                YButton("确认彻底删除 " + items.size + " 张", Modifier.weight(1f), kind = ButtonKind.DESTRUCTIVE, compact = true) {
                    scope.launch { withContext(Dispatchers.IO) { items.forEach { packs.recycle.delete(it) } }; confirm = false; tick++ } }
                YButton("取消", kind = ButtonKind.SECONDARY, compact = true) { confirm = false }
            } else SecondaryButton("清空回收站", Modifier.fillMaxWidth().padding(bottom = 12.dp)) { confirm = true }
        }
    }
}

// ———————————— 单张图的操作（单词配图页点一张图） ————————————

@Composable
fun ImageActionSheet(state: AppState, im: CachedImage, onDismiss: () -> Unit, onChanged: () -> Unit, inlineCompare: (() -> Unit)? = null, inDialog: Boolean = false) {
    val c = LocalYejian.current
    val packs = state.imagePacks
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val ver by packs.version.collectAsState()
    var setup by remember { mutableStateOf(false) }
    if(setup) RedrawSetup(state,listOf(im),{setup=false}){setup=false;onDismiss()}
    val inQueue=state.redraws.flow.collectAsState().value.rows.any { it.key==im.key && it.active }
    val alts by produceState(emptyList<AltImage>(), im.key, ver) { value = withContext(Dispatchers.IO) { packs.alts.of(im.key) } }
    fun toCompare(data: ByteArray, word: GameWord, reason: String, after: () -> Unit = {}) {
        packs.compare.value = packs.singleSession(im, word, data, reason, after)
        if (inlineCompare != null) { onDismiss(); inlineCompare(); return }
        state.game.compareBack.value = GameScreen.Gallery
        onDismiss(); state.game.go(GameScreen.PackCompare)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = "正在读取图片…"; err = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching {
                val raw = (ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("打不开图片")).use { ImagePack.readCapped(it, 30L * 1024 * 1024) }
                state.gameImageCache.transcodeOnly(raw) } }
            busy = null
            r.onSuccess { toCompare(it, state.game.redrawWord(im), "换成相册里的图") }.onFailure { err = "这张图用不了：" + (it.message ?: "") }
        }
    }
    BackHandler(enabled = inDialog || busy == null) { if (busy == null) onDismiss() }
    Box(Modifier.fillMaxSize().then(if (inDialog) Modifier.background(Color(0xFF2A2118).copy(alpha = 0.38f)).statusBarsPadding().displayCutoutPadding() else Modifier.bleed(20.dp).background(Color(0xFF2A2118).copy(alpha = 0.38f))).clickable(remember { MutableInteractionSource() }, null) { if (busy == null) onDismiss() }, contentAlignment = Alignment.BottomCenter) {
        val shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
        Column(Modifier.fillMaxWidth().clip(shape).background(c.surface).border(1.dp, c.line.copy(alpha = 0.65f), shape)
            .clickable(remember { MutableInteractionSource() }, null) {}
            .then(if (inDialog) Modifier.navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = 20.dp, vertical = 14.dp)) {
            Box(Modifier.align(Alignment.CenterHorizontally).width(44.dp).height(5.dp).clip(RoundedCornerShape(999.dp)).background(c.line))
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BytesThumb(im.key + "@" + im.at, 96.dp) { state.gameImageCache.bytes(im.key) }
                Column(Modifier.padding(start = 14.dp).weight(1f)) {
                    Text(im.word, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(GameText.sense(im.zh).ifBlank { "（没有释义）" }, style = MaterialTheme.typography.bodyLarge, color = c.text2)
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Pill("已配图", Tone.ACCENT)
                        Caption(mb(im.bytes) + (if (alts.isNotEmpty()) " · 备选图 " + alts.size + " 张" else ""))
                    }
                }
            }
            if (alts.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Caption("备选图（点一张去对比，可以换成主图）")
                var remove by remember { mutableStateOf<AltImage?>(null) }
                remove?.let { alt ->
                    AlertDialog(onDismissRequest={remove=null}, title={Text("删除这张备选图？")},text={Text("主图不受影响，删除后无法恢复。")},
                        confirmButton={TextButton({ scope.launch { withContext(Dispatchers.IO){ packs.alts.delete(alt) };packs.changed();remove=null } }){Text("删除")}},
                        dismissButton={TextButton({remove=null}){Text("返回")}})
                }
                Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    alts.forEach { a -> Column { BytesThumb(a.id, 52.dp, onClick = {
                        scope.launch { val d = withContext(Dispatchers.IO) { packs.alts.bytes(a) } ?: return@launch
                            toCompare(d, GameWord(a.word, a.zh, a.pos), "换成备选图") { packs.alts.delete(a) } } }) { packs.alts.bytes(a) }
                        TextButton({remove=a}){Text("删除")}
                    } }
                }
            }
            Spacer(Modifier.height(14.dp))
            AddHardWord(state,GameWord(im.word,im.zh,im.pos,im.example))
            SecondaryButton("从相册选图", Modifier.fillMaxWidth(), enabled = busy == null, icon = Icons.Default.Add) { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            Spacer(Modifier.height(8.dp))
            SecondaryButton(if (busy?.startsWith("正在生成") == true) busy!! else "重新生成", Modifier.fillMaxWidth(), enabled = busy == null, icon = Icons.Default.Refresh) {
                setup=true
            }
            Spacer(Modifier.height(8.dp))
            SecondaryButton("删除（放进回收站）", Modifier.fillMaxWidth(), enabled = busy == null && !inQueue, icon = Icons.Default.Delete) {
                scope.launch { withContext(Dispatchers.IO) { if (packs.recycle.add(im, state.gameImageCache.file(im.key), "在单词配图页删除") != null) {
                        state.gameImageCache.delete(im.key); true
                    } else false }.also { ok -> if (!ok) { err = "无法加入回收站，原图已保留"; return@launch } }
                    packs.changed(); onChanged(); onDismiss() }
            }
            Spacer(Modifier.height(8.dp))
            GhostButton("取消", Modifier.fillMaxWidth(), enabled = busy == null) { if (busy == null) onDismiss() }
            busy?.let { Caption(it) }
            err?.let { Text(it, color = c.warn, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/** 盖过页面左右 20dp 边距（遮罩铺满整屏宽）。 */
private fun Modifier.bleed(h: Dp): Modifier = this.layout { m, cons ->
    val e = h.roundToPx()
    val w = if (cons.hasBoundedWidth) cons.maxWidth + 2 * e else cons.maxWidth
    val p = m.measure(cons.copy(minWidth = w, maxWidth = w))
    layout(cons.maxWidth, p.height) { p.place(-e, 0) }
}
