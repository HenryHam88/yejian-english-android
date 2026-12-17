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
import androidx.compose.ui.unit.sp
import app.yejian.english.AppState
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.space.*
import app.yejian.english.ui.theme.LocalYejian

private val CardShape = RoundedCornerShape(26.dp)

@Composable
fun ShelfSearchField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    val c = LocalYejian.current
    OutlinedTextField(value, onChange, modifier.fillMaxWidth().heightIn(min = 56.dp), placeholder = { Text(placeholder, color = c.text2) }, singleLine = true,
        leadingIcon = { Icon(Icons.Default.Search, null, tint = c.text2, modifier = Modifier.padding(start = 6.dp)) },
        trailingIcon = { if (value.isNotEmpty()) IconActionButton(Icons.Default.Clear, "清除搜索", tint = c.text2) { onChange("") } },
        shape = RoundedCornerShape(999.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.sage, unfocusedBorderColor = c.line.copy(alpha = 0.8f), focusedContainerColor = c.surface, unfocusedContainerColor = c.surface, cursorColor = c.hero, focusedTextColor = c.text, unfocusedTextColor = c.text))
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
    val now = System.currentTimeMillis()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cols = if (maxWidth >= 600.dp) 2 else 1
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 18.dp, bottom = 16.dp)) {
                    Text("文章", style = MaterialTheme.typography.headlineLarge.copy(fontSize = 34.sp, fontWeight = FontWeight.Bold), color = c.text, modifier = Modifier.weight(1f).semantics { heading() })
                    YButton("新建空间", kind = ButtonKind.SECONDARY, icon = Icons.Default.Add, compact = true) { creating = true }
                    Spacer(Modifier.width(8.dp))
                    YButton("导入", kind = ButtonKind.PRIMARY, icon = Icons.Default.Add, compact = true, onClick = onImport)
                }
                ShelfSearchField(q, { q = it }, "搜索所有空间的标题或正文")
                toast?.let { Caption(it, Modifier.padding(top = 8.dp)) }
            }
            if (q.isNotBlank()) {
                val hits = Shelf.search(articles, q)
                item { Text(if (hits.isEmpty()) "没有找到匹配的文章" else "在所有空间中找到 " + hits.size + " 篇", style = MaterialTheme.typography.labelLarge, color = c.text2, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)) }
                items(hits, key = { "hit:" + it.article.id }) { h ->
                    Spacer(Modifier.height(8.dp))
                    YCard(onClick = { onOpen(h.article.id) }, padding = 18.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(h.article.title, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp)); Pill(state.spaceName(h.article.spaceId), Tone.OUTLINE)
                        }
                        Text(h.snippet, style = MaterialTheme.typography.bodySmall, color = c.text2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                item { Spacer(Modifier.height(36.dp)) }
            } else {
                val cont = Shelf.continueLearning(articles)
                if (cont.isNotEmpty()) item {
                    SectionHeader("继续学习")
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        cont.forEachIndexed { idx, a -> val p = state.readProgress.collectAsState().value[a.id] ?: 0f
                            val cover = if (idx % 2 == 0) c.hero else c.clay
                            Column(Modifier.weight(1f).height(212.dp).shadow(8.dp, CardShape).clip(CardShape).background(cover).clickable { onOpen(a.id) }
                                .padding(start = 18.dp, top = 18.dp, end = 18.dp, bottom = 16.dp)) {
                                Text(state.spaceName(a.spaceId), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp), color = c.onHero.copy(alpha = 0.82f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(a.title, style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 27.sp), color = c.onHero, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
                                Spacer(Modifier.weight(1f)); Spacer(Modifier.height(16.dp))
                                ThinProgress(p, height = 4.dp, color = c.goldSoft, trackColor = c.onHero.copy(alpha = 0.30f))
                                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("已读 " + (p * 100).toInt() + "%", style = MaterialTheme.typography.bodyMedium, color = c.onHero, modifier = Modifier.weight(1f))
                                    Box(Modifier.size(42.dp).clip(RoundedCornerShape(999.dp)).background(c.surface), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.PlayArrow, "继续", tint = c.hero, modifier = Modifier.size(20.dp))
                                    }
                                }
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
                    SectionHeader("学习空间", description = "把文章按目的分开放：考研、工作、兴趣……新文章默认进「默认书架」。卡片去重与 FSRS 复习进度是全局的，跨空间同一个考点只会有一张卡。删除空间不会删除文章，文章会回到收件箱。")
                }
                items(sums.chunked(cols), key = { row -> row.joinToString { it.space.id } }) { row ->
                    Row(Modifier.padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        row.forEach { s -> SpaceCard(s, now, Modifier.weight(1f), onClick = { onOpenSpace(s.space.id) },
                            onRename = { renaming = s.space }, onDescribe = { describing = s.space }, onPin = { state.toggleSpacePin(s.space.id) }, onDelete = { deleting = s.space }) }
                        if (row.size < cols) Spacer(Modifier.weight(1f))
                    }
                }
                item {
                    YCard(onClick = { onOpenSpace(ALL_SPACES) }, padding = 18.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(Icons.AutoMirrored.Filled.List, "全部文章", size = 52.dp); Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) { Text("全部文章", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 18.sp), color = c.text); Text(articles.size.toString() + " 篇 · 跨空间搜索、筛选、批量整理", style = MaterialTheme.typography.bodyMedium, color = c.text2, modifier = Modifier.padding(top = 3.dp)) }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.sageSoft.copy(alpha = 0.55f))
                        .border(1.dp, c.sage.copy(alpha = 0.35f), RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Edit, null, tint = c.hero, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(12.dp))
                        Text("点任意单词，即可看它在本句中的语境义。", style = MaterialTheme.typography.bodyMedium, color = c.text)
                    }
                    Spacer(Modifier.height(36.dp))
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
        AlertDialog({ deleting = null }, containerColor = c.surface, shape = RoundedCornerShape(28.dp), title = { Text("删除「" + s.name + "」？", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = c.text) },
            text = { Text(if (n > 0) "空间里的 " + n + " 篇文章不会被删除，会移到「" + inbox + "」。卡片与复习进度不受影响。" else "这个空间是空的，删除后不影响任何文章。") },
            confirmButton = { DestructiveButton("删除空间") { val r = state.deleteSpace(s.id); toast = if (r is SpaceResult.Rejected) r.reason else "已删除，文章已移到「" + inbox + "」"; deleting = null } },
            dismissButton = { GhostButton("取消") { deleting = null } }) }
}

@Composable
fun SpaceCard(s: ShelfSummary, now: Long, modifier: Modifier, onClick: () -> Unit, onRename: () -> Unit, onDescribe: () -> Unit, onPin: () -> Unit, onDelete: () -> Unit) {
    val c = LocalYejian.current
    var menu by remember { mutableStateOf(false) }
    Column(modifier.shadow(if (c.isDark) 2.dp else 6.dp, CardShape).clip(CardShape).background(c.surface).border(1.dp, if (s.space.isPinned) c.gold.copy(alpha = 0.6f) else c.line.copy(alpha = 0.7f), CardShape).clickable(onClick = onClick)
        .padding(start = 20.dp, top = 16.dp, bottom = 20.dp, end = 8.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.space.name, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold, fontSize = 25.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (s.space.isPinned) Pill("置顶", Tone.ACCENT)
                }
                Text(s.space.description.ifBlank { if (s.space.isDefault) INBOX_DESC else "暂无说明" }, style = MaterialTheme.typography.bodyMedium.copy(letterSpacing = 0.4.sp), color = c.text2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
            }
            Box {
                IconActionButton(Icons.Default.MoreVert, "空间操作：" + s.space.name, tint = c.text2) { menu = true }
                DropdownMenu(menu, { menu = false }, containerColor = c.raised) {
                    DropdownMenuItem({ Text("重命名") }, { menu = false; onRename() }, leadingIcon = { Icon(Icons.Default.Edit, null) })
                    DropdownMenuItem({ Text("编辑说明") }, { menu = false; onDescribe() }, leadingIcon = { Icon(Icons.Default.Create, null) })
                    DropdownMenuItem({ Text(if (s.space.isPinned) "取消置顶" else "置顶") }, { menu = false; onPin() }, leadingIcon = { Icon(Icons.Default.Star, null) })
                    if (!s.space.isDefault) { HorizontalDivider(color = c.line, thickness = 0.5.dp)
                        DropdownMenuItem({ Text("删除空间", color = c.danger) }, { menu = false; onDelete() }, leadingIcon = { Icon(Icons.Default.Delete, null, tint = c.danger) }) }
                }
            }
        }
        Column(Modifier.padding(end = 12.dp)) {
            Spacer(Modifier.height(16.dp))
            Text(s.articleCount.toString() + " 篇 · 已完成 " + s.completed + " · 学习中 " + s.inProgress, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text)
            Spacer(Modifier.height(12.dp)); ThinProgress(s.progress, height = 6.dp, color = c.sage)
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (s.dueCardCount > 0) s.dueCardCount.toString() + " 张待复习" else "暂无待复习", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = if (s.dueCardCount > 0) c.clay else c.sage, modifier = Modifier.weight(1f))
                Text("活跃于 " + Shelf.relative(s.lastActiveAt, now), style = MaterialTheme.typography.bodySmall, color = c.text2)
            }
        }
    }
}

/** 名称 / 说明编辑对话框；onSave 返回错误信息（null 表示成功）。 */
@Composable
fun SpaceEditDialog(title: String, name: String, desc: String, showDesc: Boolean, nameEditable: Boolean = true, onDismiss: () -> Unit, onSave: (String, String) -> String?) {
    val c = LocalYejian.current
    var n by remember { mutableStateOf(name) }; var d by remember { mutableStateOf(desc) }; var err by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismiss, containerColor = c.surface, shape = RoundedCornerShape(28.dp), title = { Text(title, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = c.text) }, text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (nameEditable) OutlinedTextField(n, { n = it; err = null }, label = { Text("名称（最多 20 字）") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.sage, unfocusedBorderColor = c.line, focusedContainerColor = c.raised, unfocusedContainerColor = c.raised, cursorColor = c.hero, focusedTextColor = c.text, unfocusedTextColor = c.text))
        else Text(name, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = c.text)
        if (showDesc) OutlinedTextField(d, { d = it; err = null }, label = { Text("说明（可选）") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.sage, unfocusedBorderColor = c.line, focusedContainerColor = c.raised, unfocusedContainerColor = c.raised, cursorColor = c.hero, focusedTextColor = c.text, unfocusedTextColor = c.text))
        err?.let { Warn(it) } } },
        confirmButton = { YButton("保存", kind = ButtonKind.PRIMARY, compact = true, enabled = !nameEditable || n.isNotBlank()) { err = onSave(n, d) } },
        dismissButton = { GhostButton("取消", onClick = onDismiss) })
}

// ———————————— 第二层：空间详情 ————————————
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SpaceDetailScreen(state: AppState, spaceId: String, onBack: () -> Unit, onImport: (String) -> Unit, onOpen: (String) -> Unit, manageSpaces: (() -> Unit)? = null) {
    val c = LocalYejian.current
    val articles by state.articles.collectAsState()
    val spaces by state.spaces.collectAsState()
    val v by state.cardsVersion.collectAsState()
    val isAll = spaceId == ALL_SPACES
    var mode by rememberSaveable(spaceId) { mutableStateOf("全部") }
    var compact by rememberSaveable { mutableStateOf(false) }
    var bulk by remember { mutableStateOf(false) }
    val bin by state.trash.collectAsState()
    val warning by state.storageWarning.collectAsState()
    val inBin = mode == "回收站"
    var clearing by remember { mutableStateOf<Article?>(null) }
    var tagIds by remember { mutableStateOf<Set<String>?>(null) }
    var label by remember { mutableStateOf("") }
    var more by remember { mutableStateOf(false) }
    val export = rememberTextExport()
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
    fun exitSelect() { selecting = false; selected = emptySet() }
    BackHandler { if (selecting) exitSelect() else onBack() }
    val inSpace = remember(articles, bin, mode, spaceId) {
        (if (inBin) bin else articles).filter { a ->
            (isAll || a.spaceId == spaceId) && when (mode) {
                "收藏" -> a.favorite && !a.archived
                "归档" -> a.archived
                "回收站" -> true
                "最近" -> !a.archived && a.lastOpenedAt > 0
                else -> !a.archived
            }
        }
    }
    val searched = key(q, inSpace, spaces) {
        if (q.isBlank()) inSpace else {
            val matches = spaces.filter { it.name.contains(q.trim(), true) }.map { it.id }.toSet()
            val hits by produceState<List<Article>>(emptyList(), q, inSpace, matches) {
                kotlinx.coroutines.delay(160)
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    (Shelf.search(inSpace, q).map { it.article } + inSpace.filter { it.spaceId in matches }).distinctBy { it.id }
                }
            }
            hits
        }
    }
    val shown = remember(searched, status, sort) { Shelf.sort(Shelf.filter(searched, status), sort) }
    val visibleIds = shown.mapTo(hashSetOf()) { it.id }
    val actionIds = selected.intersect(visibleIds)
    fun clearHidden() { if (selected.isNotEmpty()) { selected = emptySet(); toast = "筛选已变化，已清空选择" } }
    val due = remember(articles, v, spaceId) { state.dueCount(if (isAll) null else inSpace.map { it.id }.toSet()) }
    val title = if (manageSpaces != null) "文章" else if (isAll) "全部文章" else space!!.name
    val target = if (isAll) DEFAULT_SPACE_ID else spaceId
    Scaffold(containerColor = c.bg, contentWindowInsets = WindowInsets(0,0,0,0), topBar = {
        Row(Modifier.fillMaxWidth().background(c.bg).then(if (manageSpaces == null) Modifier.statusBarsPadding() else Modifier).heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) {
                IconActionButton(Icons.Default.Close, "退出批量") { exitSelect() }
                Text("已选 " + actionIds.size + " 篇", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 4.dp))
                val allSel = shown.isNotEmpty() && selected.containsAll(shown.map { it.id })
                GhostButton(if (allSel) "取消全选" else "全选") { selected = Shelf.toggleAll(selected, shown.map { it.id }) }
                Box {
                    TextButton({ more = true }, enabled = actionIds.isNotEmpty()) { Text("更多") }
                    DropdownMenu(more, { more = false }) {
                        DropdownMenuItem({ Text("添加或移除标签") }, { tagIds = actionIds; label = ""; more = false })
                        for (star in listOf(true,false)) DropdownMenuItem({ Text(if (star) "收藏" else "取消收藏") }, {
                            state.revise(actionIds) { it.copy(favorite = star) }; more = false; exitSelect()
                        })
                        DropdownMenuItem({ Text(if (mode == "归档") "移出归档" else "归档") }, {
                            state.revise(actionIds) { it.copy(archived = mode != "归档") }; more = false; exitSelect()
                        })
                        DropdownMenuItem({ Text("导出正文 TXT") }, { export(shown.filter { it.id in actionIds }); more = false })
                    }
                }
            } else {
                if (manageSpaces == null) IconActionButton(Icons.AutoMirrored.Filled.ArrowBack, "返回书架", onClick = onBack)
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 21.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(inSpace.size.toString() + " 篇" + if (mode == "全部") " · " + due + " 张待复习" else " · " + mode, style = MaterialTheme.typography.bodySmall, color = c.text2)
                }
                if (manageSpaces != null) GhostButton("空间", onClick = manageSpaces)
                if (!inBin) GhostButton("批量", enabled = inSpace.isNotEmpty()) { selecting = true }
                Spacer(Modifier.width(4.dp))
                YButton("导入", kind = ButtonKind.PRIMARY, icon = Icons.Default.Add, compact = true) { onImport(target) }
                Spacer(Modifier.width(8.dp))
            }
        }
    }, bottomBar = {
        if (selecting) BatchActionBar(actionIds.isNotEmpty(), onMove = { moving = actionIds }, onStatus = { statusFor = actionIds }, onDelete = { deletingIds = actionIds })
    }) { pad ->
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val edge = if (manageSpaces == null) edgePadding(maxWidth) else 0.dp
            LazyColumn(Modifier.fillMaxSize().widthIn(max = 760.dp), contentPadding = PaddingValues(horizontal = edge, vertical = 4.dp)) {
                item {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("全部","最近","收藏","归档","回收站").forEach { option ->
                            YChip(option, mode == option) {
                                if (mode != option) { mode = option; exitSelect(); statusName = null; q = ""; toast = null }
                            }
                        }
                    }
                    if (inBin) Caption("可随时恢复。保留满 30 天后提示清理，不自动删除。")
                    if (!inBin && !selecting) Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ compact = !compact }) { Text(if (compact) "卡片视图" else "紧凑视图") }
                        TextButton({ bulk = true }) { Text("批量导入") }
                        Spacer(Modifier.weight(1f))
                        HelpButton(state)
                    }
                    if (warning != null) TextButton({ state.storageWarning.value = null }) { Text(warning!!, color = c.danger) }
                    ShelfSearchField(q, { clearHidden(); q = it }, if (isAll) "搜标题、正文、标签或空间" else "在「" + title + "」中搜索")
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            YChip("全部 " + searched.size, status == null) { clearHidden(); statusName = null }
                            ReadingStatus.entries.forEach { s -> YChip(s.zh + " " + searched.count { it.status == s }, status == s) { clearHidden(); statusName = if (status == s) null else s.name } }
                        }
                        Box {
                            GhostButton(sort.zh, icon = Icons.Default.ArrowDropDown) { sortMenu = true }
                            DropdownMenu(sortMenu, { sortMenu = false }, containerColor = c.raised) {
                                ArticleSort.entries.forEach { s -> DropdownMenuItem({ Text(s.zh + if (s == sort) "  ✓" else "") }, { sortName = s.name; sortMenu = false }) }
                            }
                        }
                    }
                    toast?.let { Caption(it, Modifier.padding(bottom = 4.dp)) }
                }
                if (shown.isEmpty()) item {
                    Spacer(Modifier.height(12.dp))
                    YCard { EmptyState(Icons.Default.Search, if (inSpace.isEmpty()) "这里还没有文章" else "没有符合条件的文章", if (mode != "全部") "可以切回全部文章。" else if (inSpace.isEmpty()) "导入的文章会直接存进这个空间。" else "换个关键词或状态试试。") {
                        if (inSpace.isEmpty() && mode == "全部") PrimaryButton("导入到这里") { onImport(target) }
                    } }
                }
                items(shown, key = { it.id }) { a ->
                    val checked = a.id in selected
                    Spacer(Modifier.height(12.dp))
                    if (inBin) YCard {
                        Text(a.title, style = MaterialTheme.typography.titleMedium)
                        val days = ((System.currentTimeMillis() - (a.trashedAt ?: 0)) / 86400000L).coerceAtLeast(0)
                        Caption("已删除 " + days + " 天 · " + (if (days >= 30) "建议清理 · " else "") + "恢复至" + state.spaceName(state.spaceBook.resolve(a.spaceId)))
                        Row {
                            TextButton({ state.recover(setOf(a.id)); toast = if (a.archived) "已恢复到归档" else "已恢复到原书架" }) { Text("恢复") }
                            TextButton({ clearing = a }) { Text("永久删除", color = c.danger) }
                        }
                    } else ArticleShelfCard(state, a, compact = compact, showSpace = isAll, selecting = selecting, checked = checked,
                        onClick = { if (selecting) selected = if (checked) selected - a.id else selected + a.id else onOpen(a.id) },
                        onLongClick = { if (!selecting) { selecting = true; selected = setOf(a.id) } else selected = if (checked) selected - a.id else selected + a.id },
                        onMove = { moving = setOf(a.id) }, onDelete = { deletingIds = setOf(a.id) })
                }
                item { Spacer(Modifier.height(if (selecting) 24.dp else 40.dp)) }
            }
        }
    }
    if (bulk) BatchImportDialog(state, target, { bulk = false }) {
        bulk = false; mode = "全部"; statusName = null; q = ""; sortName = ArticleSort.RECENT_IMPORT.name
    }
    tagIds?.let { ids ->
        val tag = label.trim()
        AlertDialog({ tagIds = null }, title = { Text("批量标签") },
            text = { OutlinedTextField(label, { label = it.take(24) }, label = { Text("一个标签") }, singleLine = true) },
            confirmButton = { TextButton({ state.revise(ids) { it.copy(tags = (it.tags + tag).distinct()) }; tagIds = null; exitSelect() }, enabled = tag.isNotBlank()) { Text("添加") } },
            dismissButton = { Row {
                TextButton({ tagIds = null }) { Text("取消") }
                TextButton({ state.revise(ids) { it.copy(tags = it.tags - tag) }; tagIds = null; exitSelect() }, enabled = tag.isNotBlank()) { Text("移除") }
            } })
    }
    clearing?.let { a ->
        AlertDialog({ clearing = null }, title = { Text("永久删除这篇文章？") },
            text = { Text("「" + a.title + "」的正文、进度和译文草稿将删除，无法撤销。独立闪卡和复习记录保留。") },
            confirmButton = { DestructiveButton("永久删除") { state.purge(a.id); clearing = null } },
            dismissButton = { GhostButton("取消") { clearing = null } })
    }
    moving?.let { ids -> MoveToSpaceSheet(state, ids, if (isAll) null else spaceId, onDismiss = { moving = null }) { n, name -> moving = null; toast = "已将 " + n + " 篇移到「" + name + "」"; exitSelect() } }
    statusFor?.let { ids -> AlertDialog({ statusFor = null }, containerColor = c.surface, shape = RoundedCornerShape(28.dp), title = { Text("标记 " + ids.size + " 篇为", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = c.text) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { ReadingStatus.entries.forEach { s -> Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.bgAlt).clickable { state.setStatus(ids, s); statusFor = null; toast = "已标记为「" + s.zh + "」"; exitSelect() }
            .heightIn(min = 52.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) { Pill(statusLabel(s), statusTone(s)); Spacer(Modifier.width(10.dp))
            Text(when (s) { ReadingStatus.UNREAD -> "还没开始读"; ReadingStatus.IN_PROGRESS -> "正在读、记、译"; ReadingStatus.COMPLETED -> "这篇已经学完" }, style = MaterialTheme.typography.bodyMedium, color = c.text2) } } } },
        confirmButton = {}, dismissButton = { GhostButton("取消") { statusFor = null } }) }
    deletingIds?.let { ids -> AlertDialog({ deletingIds = null }, containerColor = c.surface, shape = RoundedCornerShape(28.dp), title = { Text("确定删除选中的 " + ids.size + " 篇文章？", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = c.text) },
        text = { Text(shown.filter { it.id in ids }.joinToString("\n", limit = 5) { it.title } + "\n移入回收站，可恢复。闪卡和复习记录保留。") },
        confirmButton = { DestructiveButton("删除 " + ids.size + " 篇") { val n = state.deleteArticles(ids); deletingIds = null; toast = "已移入回收站 " + n + " 篇"; exitSelect() } },
        dismissButton = { GhostButton("取消") { deletingIds = null } }) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ArticleShelfCard(state: AppState, a: Article, showSpace: Boolean, selecting: Boolean, checked: Boolean, compact: Boolean = false, onClick: () -> Unit, onLongClick: () -> Unit, onMove: () -> Unit, onDelete: () -> Unit) {
    val c = LocalYejian.current
    val v by state.cardsVersion.collectAsState()
    var editing by remember { mutableStateOf(false) }
    val progress by state.readProgress.collectAsState()
    val percent = ((progress[a.id] ?: 0f) * 100).toInt()
    if (editing) {
        var name by remember { mutableStateOf(a.title) }
        var tags by remember { mutableStateOf(a.tags.joinToString("，")) }
        AlertDialog({ editing = false }, title = { Text("编辑文章") }, text = { Column {
            OutlinedTextField(name, { name = it }, label = { Text("标题") }, singleLine = true)
            OutlinedTextField(tags, { tags = it }, label = { Text("标签，用逗号分开") })
        } }, confirmButton = { TextButton({
            state.revise(setOf(a.id)) { it.copy(title = name.trim(), tags = tags.split(',', '，').map(String::trim).filter(String::isNotBlank).distinct()) }
            editing = false
        }, enabled = name.isNotBlank()) { Text("保存") } }, dismissButton = { TextButton({ editing = false }) { Text("取消") } })
    }
    val cards = remember(v, a.id) { articleCardCount(state, a) }
    var menu by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    Row(Modifier.fillMaxWidth().shadow(if (c.isDark) 2.dp else 5.dp, CardShape).clip(CardShape).background(if (checked) c.sageSoft else c.surface).border(1.dp, if (checked) c.sage else c.line.copy(alpha = 0.7f), CardShape)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "多选")
        .semantics { if (selecting) stateDescription = if (checked) "已选" else "未选" }
        .padding(start = if (selecting) 6.dp else 18.dp, top = if (compact) 6.dp else 16.dp, bottom = if (compact) 6.dp else 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (selecting) Checkbox(checked, { onClick() }, colors = CheckboxDefaults.colors(checkedColor = c.hero, checkmarkColor = c.onHero, uncheckedColor = c.text2))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (a.isPinned) Pill("置顶", Tone.ACCENT)
                Text((if (a.favorite) "★ " else "") + a.title, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = if (compact) 16.sp else 18.sp, lineHeight = 24.sp), color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (!compact) Row(Modifier.padding(top = 9.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill(statusLabel(a.status), statusTone(a.status))
                if (a.isDemo) Pill("示例", Tone.OUTLINE)
                if (showSpace) Pill(state.spaceName(a.spaceId), Tone.OUTLINE)
            }
            if (!compact && a.tags.isNotEmpty()) Caption(a.tags.joinToString("  ") { "#" + it })
            if (compact) Caption(statusLabel(a.status) + " · 已读 " + percent + "%") else
            Text("已读 " + percent + "% · " + a.current.segments.size.toString() + " 句 · " + cards + " 张卡 · " + (if (a.lastOpenedAt > 0) "学习于 " + Shelf.relative(a.lastOpenedAt, now) else "导入于 " + Shelf.relative(a.createdAt, now)),
                style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 8.dp))
        }
        if (!selecting) Box {
            IconActionButton(Icons.Default.MoreVert, "文章操作：" + a.title, tint = c.text2) { menu = true }
            DropdownMenu(menu, { menu = false }, containerColor = c.raised) {
                DropdownMenuItem({ Text("编辑标题和标签") }, { menu = false; editing = true })
                DropdownMenuItem({ Text(if (a.favorite) "取消收藏" else "收藏") }, { menu = false; state.revise(setOf(a.id)) { it.copy(favorite = !it.favorite) } })
                DropdownMenuItem({ Text(if (a.archived) "移出归档" else "归档") }, { menu = false; state.revise(setOf(a.id)) { it.copy(archived = !it.archived) } })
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
    val shape = RoundedCornerShape(24.dp)
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(max = 520.dp).fillMaxWidth().shadow(10.dp, shape).clip(shape).background(c.raised).border(1.dp, c.line.copy(alpha = 0.8f), shape).padding(6.dp)) {
            listOf(Triple(Icons.AutoMirrored.Filled.ArrowForward, "移动到空间", onMove), Triple(Icons.Default.CheckCircle, "标记状态", onStatus), Triple(Icons.Default.Delete, "删除", onDelete)).forEach { (icon, label, act) ->
                val tint = if (label == "删除") c.danger else c.text
                Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).clickable(enabled = enabled, onClick = act).heightIn(min = 56.dp).padding(vertical = 8.dp),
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
    ModalBottomSheet(onDismiss, containerColor = c.surface, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            SheetTitle("移动到空间", "已选 " + ids.size + " 篇")
            SettingsGroup {
                spaces.forEachIndexed { i, s -> if (i > 0) GroupDivider()
                    val isCur = s.id == current
                    SettingsRow(s.name, articles.count { it.spaceId == s.id }.toString() + " 篇" + if (isCur) " · 当前空间" else "", icon = Icons.AutoMirrored.Filled.List, onClick = if (isCur) null else ({ val n = state.moveArticles(ids, s.id); onMoved(n, s.name) }))
                }
            }
            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(newName, { newName = it; err = null }, Modifier.weight(1f), label = { Text("新建空间") }, singleLine = true, shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.sage, unfocusedBorderColor = c.line, focusedContainerColor = c.raised, unfocusedContainerColor = c.raised, cursorColor = c.hero, focusedTextColor = c.text, unfocusedTextColor = c.text))
                SecondaryButton("新建并移动", enabled = newName.isNotBlank()) { when (val r = state.createSpace(newName)) {
                    is SpaceResult.Ok -> { val n = state.moveArticles(ids, r.space.id); onMoved(n, r.space.name) }; is SpaceResult.Rejected -> err = r.reason } }
            }
            err?.let { Warn(it) }
        }
    }
}
