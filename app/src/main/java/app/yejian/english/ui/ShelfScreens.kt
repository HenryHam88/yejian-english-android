package app.yejian.english.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.space.*
import app.yejian.english.ui.theme.LocalYejian

private val CardShape = RoundedCornerShape(14.dp)

@Composable
fun ShelfSearchField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    val c = LocalYejian.current
    OutlinedTextField(value, onChange, modifier.fillMaxWidth().heightIn(min = 52.dp), placeholder = { Text(placeholder, color = c.text2) }, singleLine = true,
        leadingIcon = { Icon(Icons.Default.Search, null, tint = c.text2) },
        trailingIcon = { if (value.isNotEmpty()) IconActionButton(Icons.Default.Clear, "清除搜索", tint = c.text2) { onChange("") } },
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.text.copy(alpha = 0.6f), unfocusedBorderColor = c.line, focusedContainerColor = c.surface, unfocusedContainerColor = c.surface, cursorColor = c.text))
}

private fun statusTone(s: ReadingStatus) = when (s) { ReadingStatus.UNREAD -> Tone.OUTLINE; ReadingStatus.IN_PROGRESS -> Tone.ACCENT; ReadingStatus.COMPLETED -> Tone.NEUTRAL }
private fun statusLabel(s: ReadingStatus) = if (s == ReadingStatus.COMPLETED) "✓ " + s.zh else s.zh

// ———————————— 第一层：空间书架 ————————————
@Composable
fun ShelfHome(state: AppState, onImport: () -> Unit, onOpenSpace: (String) -> Unit, onOpen: (String) -> Unit) {
    val c = LocalYejian.current
    val articles by state.articles.collectAsState()
    val spaces by state.spaces.collectAsState()
    val v by state.cardsVersion.collectAsState()
    val sums = remember(articles, spaces, v) { state.shelf() }
    var q by rememberSaveable { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Space?>(null) }
    var describing by remember { mutableStateOf<Space?>(null) }
    var deleting by remember { mutableStateOf<Space?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(toast) { if (toast != null) { kotlinx.coroutines.delay(3000); toast = null } }
    val now = System.currentTimeMillis()
    val hits by produceState(emptyList<app.yejian.english.domain.space.SearchHit>(), q, articles) {
        if (q.isBlank()) { value = emptyList() } else { kotlinx.coroutines.delay(150)
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Shelf.search(articles, q) } } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cols = if (maxWidth >= 600.dp) 2 else 1
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 16.dp, bottom = 10.dp)) {
                    Text("文章", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f).semantics { heading() })
                    GhostButton("新建空间", icon = Icons.Default.Add) { creating = true }
                    Spacer(Modifier.width(4.dp))
                    YButton("导入", kind = ButtonKind.PRIMARY, icon = Icons.Default.Add, compact = true, onClick = onImport)
                }
                ShelfSearchField(q, { q = it }, "搜索所有空间的标题或正文")
                toast?.let { Caption(it, Modifier.padding(top = 8.dp)) }
            }
            if (q.isNotBlank()) {
                item { Text(if (hits.isEmpty()) "没有找到匹配的文章" else "在所有空间中找到 " + hits.size + " 篇", style = MaterialTheme.typography.labelLarge, color = c.text2, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)) }
                items(hits, key = { "hit:" + it.article.id }) { h ->
                    Spacer(Modifier.height(8.dp))
                    YCard(onClick = { onOpen(h.article.id) }, padding = 14.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(h.article.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp)); Pill(state.spaceName(h.article.spaceId), Tone.OUTLINE)
                        }
                        Text(h.snippet, style = MaterialTheme.typography.bodySmall, color = c.text2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            } else {
                val cont = Shelf.continueLearning(articles)
                if (cont.isNotEmpty()) item {
                    Text("继续学习", style = MaterialTheme.typography.labelLarge, color = c.text2, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        cont.forEach { a -> val p = state.readProgress.collectAsState().value[a.id] ?: 0f
                            Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(12.dp)).clickable { onOpen(a.id) }
                                .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(a.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(state.spaceName(a.spaceId) + " · 已读 " + (p * 100).toInt() + "%", style = MaterialTheme.typography.labelSmall, color = c.text2, maxLines = 1)
                                }
                                Icon(Icons.Default.PlayArrow, "继续", tint = c.text2, modifier = Modifier.size(18.dp))
                            }
                        }
                        if (cont.size == 1 && cols == 2) Spacer(Modifier.weight(1f))
                    }
                }
                if (articles.isEmpty()) item {
                    Spacer(Modifier.height(16.dp))
                    YCard { EmptyState(Icons.Default.Edit, "从一篇文章开始", "粘贴英文或导入 PDF / Word，文章会先进入「默认书架」，之后可以随时整理到不同空间。") {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            PrimaryButton("导入第一篇", Modifier.fillMaxWidth(), onClick = onImport)
                            SecondaryButton("先体验示例短文", Modifier.fillMaxWidth()) { onOpen(state.openDemo().id) }
                        } } }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 14.dp)) {
                        Text("学习空间", style = MaterialTheme.typography.labelLarge, color = c.text2)
                        HelpTooltipIcon("把文章按目的分开放：考研、工作、兴趣……新文章默认进「默认书架」。卡片去重与 FSRS 复习进度是全局的，跨空间同一个考点只会有一张卡。删除空间不会删除文章，文章会回到默认书架。", "学习空间", Modifier.offset(x = (-6).dp))
                    }
                }
                items(sums.chunked(cols), key = { row -> row.joinToString { it.space.id } }) { row ->
                    Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { s -> SpaceCard(s, now, Modifier.weight(1f), onClick = { onOpenSpace(s.space.id) },
                            onRename = { renaming = s.space }, onDescribe = { describing = s.space }, onPin = { state.toggleSpacePin(s.space.id) }, onDelete = { deleting = s.space }) }
                        if (row.size < cols) Spacer(Modifier.weight(1f))
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().clip(CardShape).border(1.dp, c.line, CardShape).clickable { onOpenSpace(ALL_SPACES) }.heightIn(min = 56.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.List, null, tint = c.text2, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Text("全部文章", style = MaterialTheme.typography.bodyLarge); Text(articles.size.toString() + " 篇 · 跨空间搜索、筛选、批量整理", style = MaterialTheme.typography.bodySmall, color = c.text2) }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2)
                    }
                    Spacer(Modifier.height(32.dp))
                }
            }
        }
    }
    if (creating) SpaceEditDialog("新建空间", "", "", showDesc = true, onDismiss = { creating = false }) { n, d ->
        when (val r = state.createSpace(n)) { is SpaceResult.Ok -> { if (d.isNotBlank()) state.describeSpace(r.space.id, d); creating = false; toast = "已创建「" + r.space.name + "」"; null }; is SpaceResult.Rejected -> r.reason } }
    renaming?.let { s -> SpaceEditDialog("重命名空间", s.name, "", showDesc = false, onDismiss = { renaming = null }) { n, _ ->
        when (val r = state.renameSpace(s.id, n)) { is SpaceResult.Ok -> { renaming = null; null }; is SpaceResult.Rejected -> r.reason } } }
    describing?.let { s -> SpaceEditDialog("编辑说明", s.name, s.description, showDesc = true, nameEditable = false, onDismiss = { describing = null }) { _, d ->
        when (val r = state.describeSpace(s.id, d)) { is SpaceResult.Ok -> { describing = null; null }; is SpaceResult.Rejected -> r.reason } } }
    deleting?.let { s -> val n = articles.count { it.spaceId == s.id }; val inbox = state.spaceName(DEFAULT_SPACE_ID)
        AlertDialog({ deleting = null }, containerColor = c.surface, title = { Text("删除「" + s.name + "」？") },
            text = { Text(if (n > 0) "空间里的 " + n + " 篇文章不会被删除，会移到「" + inbox + "」。卡片与复习进度不受影响。" else "这个空间是空的，删除后不影响任何文章。") },
            confirmButton = { DestructiveButton("删除空间") { val r = state.deleteSpace(s.id); toast = if (r is SpaceResult.Rejected) r.reason else "已删除，文章已移到「" + inbox + "」"; deleting = null } },
            dismissButton = { GhostButton("取消") { deleting = null } }) }
}

@Composable
fun SpaceCard(s: ShelfSummary, now: Long, modifier: Modifier, onClick: () -> Unit, onRename: () -> Unit, onDescribe: () -> Unit, onPin: () -> Unit, onDelete: () -> Unit) {
    val c = LocalYejian.current
    var menu by remember { mutableStateOf(false) }
    Column(modifier.clip(CardShape).background(c.surface).border(1.dp, if (s.space.isPinned) c.text.copy(alpha = 0.35f) else c.line, CardShape).clickable(onClick = onClick)
        .padding(start = 16.dp, top = 12.dp, bottom = 16.dp, end = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(top = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(s.space.name, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (s.space.isPinned) Pill("置顶", Tone.STRONG)
                }
                Text(s.space.description.ifBlank { if (s.space.isDefault) INBOX_DESC else "暂无说明" }, style = MaterialTheme.typography.bodySmall, color = c.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Box {
                IconActionButton(Icons.Default.MoreVert, "空间操作：" + s.space.name, tint = c.text2) { menu = true }
                DropdownMenu(menu, { menu = false }, containerColor = c.surface) {
                    DropdownMenuItem({ Text("重命名") }, { menu = false; onRename() }, leadingIcon = { Icon(Icons.Default.Edit, null) })
                    DropdownMenuItem({ Text("编辑说明") }, { menu = false; onDescribe() }, leadingIcon = { Icon(Icons.Default.Create, null) })
                    DropdownMenuItem({ Text(if (s.space.isPinned) "取消置顶" else "置顶") }, { menu = false; onPin() }, leadingIcon = { Icon(Icons.Default.Star, null) })
                    if (!s.space.isDefault) { HorizontalDivider(color = c.line, thickness = 0.5.dp)
                        DropdownMenuItem({ Text("删除空间", color = c.danger) }, { menu = false; onDelete() }, leadingIcon = { Icon(Icons.Default.Delete, null, tint = c.danger) }) }
                }
            }
        }
        Column(Modifier.padding(end = 12.dp)) {
            Spacer(Modifier.height(12.dp))
            Text(s.articleCount.toString() + " 篇文章 · 已完成 " + s.completed + " 篇 · 学习中 " + s.inProgress + " 篇", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp)); ThinProgress(s.progress, height = 3.dp)
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (s.dueCardCount > 0) s.dueCardCount.toString() + " 张待复习" else "暂无待复习", style = MaterialTheme.typography.labelLarge, color = if (s.dueCardCount > 0) c.text else c.text2, modifier = Modifier.weight(1f))
                Text("活跃于 " + Shelf.relative(s.lastActiveAt, now), style = MaterialTheme.typography.labelSmall, color = c.text2)
            }
        }
    }
}

/** 名称 / 说明编辑对话框；onSave 返回错误信息（null 表示成功）。 */
@Composable
fun SpaceEditDialog(title: String, name: String, desc: String, showDesc: Boolean, nameEditable: Boolean = true, onDismiss: () -> Unit, onSave: (String, String) -> String?) {
    val c = LocalYejian.current
    var n by remember(title, name) { mutableStateOf(name) }; var d by remember(title, desc) { mutableStateOf(desc) }; var err by remember(title, name) { mutableStateOf<String?>(null) }
    AlertDialog(onDismiss, containerColor = c.surface, title = { Text(title) }, text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (nameEditable) OutlinedTextField(n, { n = it.take(20); err = null }, label = { Text("空间名称") },
            supportingText = { Text(n.length.toString() + " / 20 字" + if (title == "新建空间") " · 文章之后可随时移动到这个空间" else "") },
            singleLine = true, modifier = Modifier.fillMaxWidth()) else Text(name, style = MaterialTheme.typography.titleMedium)
        if (showDesc) OutlinedTextField(d, { d = it; err = null }, label = { Text("说明（可选）") }, modifier = Modifier.fillMaxWidth())
        err?.let { Warn(it) } } },
        confirmButton = { YButton("保存", kind = ButtonKind.PRIMARY, compact = true, enabled = !nameEditable || n.isNotBlank()) { err = onSave(n, d) } },
        dismissButton = { GhostButton("取消", onClick = onDismiss) })
}

// ———————————— 第二层：空间详情 ————————————
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SpaceDetailScreen(state: AppState, spaceId: String, onBack: () -> Unit, onImport: (String) -> Unit, onOpen: (String) -> Unit) {
    val c = LocalYejian.current
    val articles by state.articles.collectAsState()
    val spaces by state.spaces.collectAsState()
    val v by state.cardsVersion.collectAsState()
    val isAll = spaceId == ALL_SPACES
    val space = spaces.firstOrNull { it.id == spaceId }
    if (!isAll && space == null) { LaunchedEffect(spaceId) { onBack() }; return }
    var q by rememberSaveable(spaceId) { mutableStateOf("") }
    var statusName by rememberSaveable(spaceId) { mutableStateOf<String?>(null) }
    var sortName by rememberSaveable(spaceId) { mutableStateOf(ArticleSort.RECENT_STUDY.name) }
    val status = statusName?.let { ReadingStatus.valueOf(it) }; val sort = ArticleSort.valueOf(sortName)
    var selecting by rememberSaveable(spaceId) { mutableStateOf(false) }
    var selected by remember(spaceId) { mutableStateOf(setOf<String>()) }
    var moving by remember { mutableStateOf<Set<String>?>(null) }
    var statusFor by remember { mutableStateOf<Set<String>?>(null) }
    var deletingIds by remember { mutableStateOf<Set<String>?>(null) }
    var sortMenu by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(toast) { if (toast != null) { kotlinx.coroutines.delay(3000); toast = null } }
    fun exitSelect() { selecting = false; selected = emptySet() }
    BackHandler { if (selecting) exitSelect() else onBack() }
    val inSpace = if (isAll) articles else articles.filter { it.spaceId == spaceId }
    val searched by produceState(inSpace, q, inSpace) {
        value = if (q.isBlank()) inSpace else { kotlinx.coroutines.delay(150)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Shelf.search(inSpace, q).map { it.article } } } }
    val shown = Shelf.sort(Shelf.filter(searched, status), sort)
    selected = selected.filter { id -> inSpace.any { it.id == id } }.toSet()
    val due = remember(articles, v, spaceId) { state.dueCount(if (isAll) null else inSpace.map { it.id }.toSet()) }
    val title = if (isAll) "全部文章" else space!!.name
    val target = if (isAll) DEFAULT_SPACE_ID else spaceId
    Scaffold(containerColor = c.bg, topBar = {
        Row(Modifier.fillMaxWidth().background(c.bg).statusBarsPadding().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) {
                IconActionButton(Icons.Default.Close, "退出批量") { exitSelect() }
                Text("已选 " + selected.size + " 篇", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 4.dp))
                val allSel = shown.isNotEmpty() && selected.containsAll(shown.map { it.id })
                GhostButton(if (allSel) "取消全选" else "全选") { selected = Shelf.toggleAll(selected, shown.map { it.id }) }
                GhostButton("完成") { exitSelect() }
            } else {
                IconActionButton(Icons.AutoMirrored.Filled.ArrowBack, "返回书架", onClick = onBack)
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(inSpace.size.toString() + " 篇 · " + due + " 张待复习", style = MaterialTheme.typography.labelSmall, color = c.text2)
                }
                GhostButton("批量", enabled = inSpace.isNotEmpty()) { selecting = true }
                Spacer(Modifier.width(4.dp))
                YButton("导入", kind = ButtonKind.PRIMARY, icon = Icons.Default.Add, compact = true) { onImport(target) }
                Spacer(Modifier.width(8.dp))
            }
        }
    }, bottomBar = {
        if (selecting) BatchActionBar(selected.isNotEmpty(), onMove = { moving = selected }, onStatus = { statusFor = selected }, onDelete = { deletingIds = selected })
    }) { pad ->
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val edge = edgePadding(maxWidth)
            LazyColumn(Modifier.fillMaxSize().widthIn(max = 760.dp), contentPadding = PaddingValues(horizontal = edge, vertical = 4.dp)) {
                item {
                    ShelfSearchField(q, { q = it }, if (isAll) "搜索全部文章" else "在「" + title + "」中搜索")
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            YChip("全部 " + searched.size, status == null) { statusName = null }
                            ReadingStatus.entries.forEach { s -> YChip(s.zh + " " + searched.count { it.status == s }, status == s) { statusName = if (status == s) null else s.name } }
                        }
                        Box {
                            GhostButton(sort.zh, icon = Icons.Default.ArrowDropDown) { sortMenu = true }
                            DropdownMenu(sortMenu, { sortMenu = false }, containerColor = c.surface) {
                                ArticleSort.entries.forEach { s -> DropdownMenuItem({ Text(s.zh + if (s == sort) "  ✓" else "") }, { sortName = s.name; sortMenu = false }) }
                            }
                        }
                    }
                    toast?.let { Caption(it, Modifier.padding(bottom = 4.dp)) }
                }
                if (shown.isEmpty()) item {
                    EmptyState(Icons.Default.Search, if (inSpace.isEmpty()) "这里还没有文章" else "没有符合条件的文章", if (inSpace.isEmpty()) "导入的文章会直接存进这个空间。" else "换个关键词或状态试试。") {
                        if (inSpace.isEmpty()) PrimaryButton("导入到这里") { onImport(target) }
                    }
                }
                items(shown, key = { it.id }) { a ->
                    val checked = a.id in selected
                    Spacer(Modifier.height(10.dp))
                    ArticleShelfCard(state, a, showSpace = isAll, selecting = selecting, checked = checked,
                        onClick = { if (selecting) selected = if (checked) selected - a.id else selected + a.id else onOpen(a.id) },
                        onLongClick = { if (!selecting) { selecting = true; selected = setOf(a.id) } else selected = if (checked) selected - a.id else selected + a.id },
                        onMove = { moving = setOf(a.id) }, onDelete = { deletingIds = setOf(a.id) })
                }
                item { Spacer(Modifier.height(if (selecting) 24.dp else 40.dp)) }
            }
        }
    }
    moving?.let { ids -> MoveToSpaceSheet(state, ids, if (isAll) null else spaceId, onDismiss = { moving = null }) { n, name -> moving = null; toast = "已将 " + n + " 篇移到「" + name + "」"; exitSelect() } }
    statusFor?.let { ids -> AlertDialog({ statusFor = null }, containerColor = c.surface, title = { Text("标记 " + ids.size + " 篇为") }, text = {
        Column { ReadingStatus.entries.forEach { s -> Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { state.setStatus(ids, s); statusFor = null; toast = "已标记为「" + s.zh + "」"; exitSelect() }
            .heightIn(min = 52.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) { Pill(statusLabel(s), statusTone(s)); Spacer(Modifier.width(10.dp))
            Text(when (s) { ReadingStatus.UNREAD -> "还没开始读"; ReadingStatus.IN_PROGRESS -> "正在读、记、译"; ReadingStatus.COMPLETED -> "这篇已经学完" }, style = MaterialTheme.typography.bodyMedium, color = c.text2) } } } },
        confirmButton = {}, dismissButton = { GhostButton("取消") { statusFor = null } }) }
    deletingIds?.let { ids -> AlertDialog({ deletingIds = null }, containerColor = c.surface, title = { Text("确定删除选中的 " + ids.size + " 篇文章？") },
        text = { Text("文章正文与阅读进度会被删除，且无法撤销。已制作的闪卡、复习记录与生词标记是全局的，会保留；该文的翻译草稿与译文缓存不会随之清理。") },
        confirmButton = { DestructiveButton("删除 " + ids.size + " 篇") { val n = state.deleteArticles(ids); deletingIds = null; toast = "已删除 " + n + " 篇"; exitSelect() } },
        dismissButton = { GhostButton("取消") { deletingIds = null } }) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ArticleShelfCard(state: AppState, a: Article, showSpace: Boolean, selecting: Boolean, checked: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, onMove: () -> Unit, onDelete: () -> Unit) {
    val c = LocalYejian.current
    val v by state.cardsVersion.collectAsState()
    val cards = remember(v, a.id) { articleCardCount(state, a) }
    var menu by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    Row(Modifier.fillMaxWidth().clip(CardShape).background(if (checked) c.track else c.surface).border(1.dp, if (checked) c.text.copy(alpha = 0.55f) else c.line, CardShape)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "多选")
        .semantics { if (selecting) stateDescription = if (checked) "已选" else "未选" }
        .padding(start = if (selecting) 4.dp else 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (selecting) Checkbox(checked, { onClick() }, colors = CheckboxDefaults.colors(checkedColor = c.primary, checkmarkColor = c.onPrimary, uncheckedColor = c.text2))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (a.isPinned) Pill("置顶", Tone.STRONG)
                Text(a.title, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill(statusLabel(a.status), statusTone(a.status))
                if (a.isDemo) Pill("示例", Tone.OUTLINE)
                if (showSpace) Pill(state.spaceName(a.spaceId), Tone.OUTLINE)
            }
            Text(a.current.segments.size.toString() + " 句 · " + cards + " 张卡 · " + (if (a.lastOpenedAt > 0) "学习于 " + Shelf.relative(a.lastOpenedAt, now) else "导入于 " + Shelf.relative(a.createdAt, now)),
                style = MaterialTheme.typography.labelSmall, color = c.text2, modifier = Modifier.padding(top = 6.dp))
        }
        if (!selecting) Box {
            IconActionButton(Icons.Default.MoreVert, "文章操作：" + a.title, tint = c.text2) { menu = true }
            DropdownMenu(menu, { menu = false }, containerColor = c.surface) {
                DropdownMenuItem({ Text(if (a.isPinned) "取消置顶" else "置顶") }, { menu = false; state.toggleArticlePin(a.id) }, leadingIcon = { Icon(Icons.Default.Star, null) })
                ReadingStatus.entries.filter { it != a.status }.forEach { s -> DropdownMenuItem({ Text("标记为" + s.zh) }, { menu = false; state.setStatus(setOf(a.id), s) }, leadingIcon = { Icon(Icons.Default.CheckCircle, null) }) }
                DropdownMenuItem({ Text("移动到空间…") }, { menu = false; onMove() }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) })
                HorizontalDivider(color = c.line, thickness = 0.5.dp)
                DropdownMenuItem({ Text("删除", color = c.danger) }, { menu = false; onDelete() }, leadingIcon = { Icon(Icons.Default.Delete, null, tint = c.danger) })
            }
        }
    }
}

/** 悬浮批量操作条：移动到空间 / 标记状态 / 删除。 */
@Composable
fun BatchActionBar(enabled: Boolean, onMove: () -> Unit, onStatus: () -> Unit, onDelete: () -> Unit) {
    val c = LocalYejian.current
    val shape = RoundedCornerShape(18.dp)
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(max = 520.dp).fillMaxWidth().shadow(10.dp, shape).clip(shape).background(c.surface).border(1.dp, c.line, shape).padding(6.dp)) {
            listOf(Triple(Icons.AutoMirrored.Filled.ArrowForward, "移动到空间", onMove), Triple(Icons.Default.CheckCircle, "标记状态", onStatus), Triple(Icons.Default.Delete, "删除", onDelete)).forEach { (icon, label, act) ->
                val tint = if (label == "删除") c.danger else c.text
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = act).heightIn(min = 56.dp).padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(icon, null, tint = tint.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(20.dp))
                    Text(label, style = MaterialTheme.typography.labelMedium, color = tint.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

/** 选择目标空间（可直接新建）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoveToSpaceSheet(state: AppState, ids: Set<String>, current: String?, onDismiss: () -> Unit, onMoved: (Int, String) -> Unit) {
    val c = LocalYejian.current
    val spaces by state.spaces.collectAsState()
    val articles by state.articles.collectAsState()
    var newName by remember { mutableStateOf("") }; var err by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismiss, containerColor = c.surface, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            SheetTitle("移动到空间", "已选 " + ids.size + " 篇")
            SettingsGroup {
                spaces.forEachIndexed { i, s -> if (i > 0) GroupDivider()
                    val isCur = s.id == current
                    SettingsRow(s.name, articles.count { it.spaceId == s.id }.toString() + " 篇" + if (isCur) " · 当前空间" else "", onClick = if (isCur) null else ({ val n = state.moveArticles(ids, s.id); onMoved(n, s.name) }))
                }
            }
            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(newName, { newName = it; err = null }, Modifier.weight(1f), label = { Text("新建空间") }, singleLine = true)
                SecondaryButton("新建并移动", enabled = newName.isNotBlank()) { when (val r = state.createSpace(newName)) {
                    is SpaceResult.Ok -> { val n = state.moveArticles(ids, r.space.id); onMoved(n, r.space.name) }; is SpaceResult.Rejected -> err = r.reason } }
            }
            err?.let { Warn(it) }
        }
    }
}
