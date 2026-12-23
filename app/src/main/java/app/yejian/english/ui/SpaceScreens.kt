package app.yejian.english.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
        Row(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(999.dp))
            .background(if (sel == ALL_SPACES) androidx.compose.ui.graphics.Color.Transparent else c.sageSoft)
            .clickable { open = true }.padding(horizontal = if (sel == ALL_SPACES) 6.dp else 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(state.spaceName(sel).let { n -> if (spaces.size <= 1 && sel == ALL_SPACES) "全部空间" else n },
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp), color = c.text, maxLines = 1)
            Icon(Icons.Default.KeyboardArrowDown, null, tint = c.text2, modifier = Modifier.size(18.dp).padding(start = 2.dp))
        }
        DropdownMenu(open, { open = false }, containerColor = c.raised) {
            DropdownMenuItem({ Text("全部空间" + if (sel == ALL_SPACES) "  ✓" else "") }, { state.selectSpace(ALL_SPACES); open = false })
            spaces.forEach { s -> DropdownMenuItem({ Text(s.name + if (sel == s.id) "  ✓" else "") }, { state.selectSpace(s.id); open = false }) }
        }
    }
}

/** 选择空间的下拉菜单（移动文章 / 导入目标）。 */
@Composable
fun SpaceMenu(state: AppState, open: Boolean, current: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val c = LocalYejian.current
    val spaces by state.spaces.collectAsState()
    DropdownMenu(open, onDismiss, containerColor = c.raised) {
        spaces.forEach { s -> DropdownMenuItem({ Text(s.name + if (s.id == current) "  ✓" else "") }, { onPick(s.id) }, enabled = s.id != current) }
    }
}

