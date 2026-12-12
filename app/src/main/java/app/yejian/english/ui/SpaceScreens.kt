package app.yejian.english.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.domain.space.*
import app.yejian.english.ui.theme.LocalYejian

/** 紧凑的空间过滤胶囊（今天 / 词库 / 统计共用）：当前空间名 ▾，点开选择「全部空间」或某个空间。 */
@Composable
fun SpaceFilterPill(state: AppState, modifier: Modifier = Modifier) {
    val c = LocalYejian.current
    val sel by state.selectedSpace.collectAsState()
    val spaces by state.spaces.collectAsState()
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(Modifier.heightIn(min = 48.dp).clickable { open = true }, verticalAlignment = Alignment.CenterVertically) {
            Pill(state.spaceName(sel).let { n -> if (spaces.size <= 1 && sel == ALL_SPACES) "全部空间 ▾" else "$n ▾" }, if (sel == ALL_SPACES) Tone.OUTLINE else Tone.ACCENT)
        }
        DropdownMenu(open, { open = false }, containerColor = c.surface) {
            DropdownMenuItem({ Text("全部空间" + if (sel == ALL_SPACES) "  ✓" else "") }, { state.selectSpace(ALL_SPACES); open = false })
            spaces.forEach { s -> DropdownMenuItem({ Text(s.name + if (sel == s.id) "  ✓" else "") }, { state.selectSpace(s.id); open = false }) }
        }
    }
}

/** 文章页顶部：「全部」+ 各空间（带数量）+ 管理入口。 */
@Composable
fun SpaceBar(state: AppState, onManage: () -> Unit) {
    val sel by state.selectedSpace.collectAsState()
    val spaces by state.spaces.collectAsState()
    val arts by state.articles.collectAsState()
    val v by state.cardsVersion.collectAsState()
    val sums = remember(spaces, arts, v) { state.spaceSummaries() }
    val total = arts.count { !it.isDemo }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(sel == ALL_SPACES, { state.selectSpace(ALL_SPACES) }, { Text("全部 " + total) }, Modifier.heightIn(min = 48.dp))
        sums.forEach { s -> FilterChip(sel == s.space.id, { state.selectSpace(s.space.id) }, { Text(s.space.name + " " + s.articleCount) }, Modifier.heightIn(min = 48.dp)) }
        AssistChip(onManage, { Text("管理空间") }, Modifier.heightIn(min = 48.dp), leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(16.dp)) })
    }
}

/** 选择空间的下拉菜单（移动文章 / 导入目标）。 */
@Composable
fun SpaceMenu(state: AppState, open: Boolean, current: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val c = LocalYejian.current
    val spaces by state.spaces.collectAsState()
    DropdownMenu(open, onDismiss, containerColor = c.surface) {
        spaces.forEach { s -> DropdownMenuItem({ Text(s.name + if (s.id == current) "  ✓" else "") }, { onPick(s.id) }, enabled = s.id != current) }
    }
}

/** 空间管理：新建 / 重命名 / 删除（文章回到默认空间，不会被删除）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpaceManageSheet(state: AppState, onClose: () -> Unit) {
    val c = LocalYejian.current
    val spaces by state.spaces.collectAsState()
    val arts by state.articles.collectAsState()
    var newName by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<Space?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<Space?>(null) }
    ModalBottomSheet(onClose, containerColor = c.surface, shape = RoundedCornerShape(topStart = Radii.sheet, topEnd = Radii.sheet)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            SheetTitle("管理空间", "把文章按目的分开：考试、工作、兴趣……卡片与复习进度仍是全局的。")
            SettingsGroup {
                spaces.forEachIndexed { i, s -> if (i > 0) GroupDivider()
                    val n = arts.count { it.spaceId == s.id && !it.isDemo }
                    SettingsRow(s.name, n.toString() + " 篇文章" + if (s.isDefault) " · 默认，不可删除" else "", trailing = {
                        if (!s.isDefault) Row { TextButton({ renaming = s; renameText = s.name }, Modifier.heightIn(min = 48.dp)) { Text("重命名", color = c.text) }
                            TextButton({ deleting = s }, Modifier.heightIn(min = 48.dp)) { Text("删除", color = c.warn) } }
                        else TextButton({ renaming = s; renameText = s.name }, Modifier.heightIn(min = 48.dp)) { Text("重命名", color = c.text) } })
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(newName, { newName = it }, Modifier.weight(1f), label = { Text("新空间名称") }, singleLine = true)
                PrimaryButton("新建", enabled = newName.isNotBlank()) { when (val r = state.createSpace(newName)) { is SpaceResult.Ok -> { newName = ""; msg = "已创建「" + r.space.name + "」" }; is SpaceResult.Rejected -> msg = r.reason } }
            }
            msg?.let { Caption(it, Modifier.padding(top = 8.dp)) }
        }
    }
    renaming?.let { s -> AlertDialog({ renaming = null }, containerColor = c.surface, title = { Text("重命名空间") },
        text = { OutlinedTextField(renameText, { renameText = it }, singleLine = true) },
        confirmButton = { TextButton({ val r = state.renameSpace(s.id, renameText); if (r is SpaceResult.Rejected) msg = r.reason; renaming = null }) { Text("保存", color = c.text) } },
        dismissButton = { TextButton({ renaming = null }) { Text("取消", color = c.text2) } }) }
    deleting?.let { s -> val n = arts.count { it.spaceId == s.id }
        AlertDialog({ deleting = null }, containerColor = c.surface, title = { Text("删除「" + s.name + "」？") },
            text = { Text(if (n > 0) "空间里的 " + n + " 篇文章不会被删除，会移到「默认空间」。卡片与复习进度不受影响。" else "这个空间是空的，删除后不影响任何文章。") },
            confirmButton = { TextButton({ val r = state.deleteSpace(s.id); msg = if (r is SpaceResult.Rejected) r.reason else "已删除，文章已移到默认空间"; deleting = null }) { Text("删除空间", color = c.warn) } },
            dismissButton = { TextButton({ deleting = null }) { Text("取消", color = c.text2) } }) }
}
