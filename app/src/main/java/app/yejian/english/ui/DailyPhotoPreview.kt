package app.yejian.english.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import app.yejian.english.BackdropImages
import app.yejian.english.BackdropPhoto
import app.yejian.english.DailyBackdropStore
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DailyPhotoPreviewDialog(
    store: DailyBackdropStore,
    photo: BackdropPhoto,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by store.state.collectAsState()
    val favorites by store.favorites.collectAsState()
    val favorite = favorites.any { it.id == photo.id }
    val isCurrent = state.current?.id == photo.id
    var message by remember(photo.id) { mutableStateOf<String?>(null) }
    var busy by remember(photo.id) { mutableStateOf(false) }
    var loaded by remember(store, photo.id) { mutableStateOf(store.cachedBitmap(photo, false)) }
    var loadFailed by remember(store, photo.id) { mutableStateOf(false) }

    LaunchedEffect(store, photo.id) {
        loaded = loaded ?: store.loadBitmap(photo, false)
        loadFailed = loaded == null
    }

    fun runAction(action: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                message = action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "操作未完成，请检查存储空间后重试"
            } finally {
                busy = false
            }
        }
    }

    val save: () -> Unit = {
        runAction {
            try {
                val bytes = store.imageBytes(photo)
                withContext(Dispatchers.IO) { BackdropImages.saveToGallery(context.applicationContext, photo, bytes) }
                "已保存到相册（Pictures/页间）"
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                "无法保存到相册，请在系统设置中授予存储权限后重试"
            } catch (_: Exception) {
                "保存失败，请检查手机存储空间后重试"
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) save()
        else message = "需要存储权限才能保存图片，可在系统设置中开启后重试"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(Modifier.fillMaxSize().background(Color(0xFF111312)).safeDrawingPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "关闭预览", tint = Color.White) }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val bitmap = loaded
                if (bitmap != null) {
                    Image(bitmap, photo.title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                } else if (loadFailed) {
                    Text("图片暂时无法读取，请关闭后重试", color = Color.White.copy(alpha = .8f))
                } else {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                }
            }
            Column(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    photo.title.ifBlank { "每日配图" },
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (photo.copyright.isNotBlank() && photo.copyright != photo.title) {
                    Text(
                        photo.copyright,
                        color = Color.White.copy(alpha = .70f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                message?.let { Text(it, color = Color(0xFFE6D5AC), style = MaterialTheme.typography.bodySmall) }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PhotoAction(
                        label = if (favorite) "已收藏" else "收藏",
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        onClick = { runAction { if (store.toggleFavorite(photo)) "已收藏" else "已取消收藏" } },
                    )
                    PhotoAction(
                        label = "保存到相册",
                        enabled = !busy && loaded != null,
                        modifier = Modifier.weight(1.15f),
                        onClick = {
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                            ) permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            else save()
                        },
                    )
                    PhotoAction(
                        label = if (isCurrent && state.pinned) "当前背景" else "设为当前背景",
                        enabled = !busy && !(isCurrent && state.pinned) && loaded != null,
                        primary = true,
                        modifier = Modifier.weight(1.3f),
                        onClick = {
                            runAction {
                                if (store.setPrimary(photo)) "已设为当前背景，点「换一张」可恢复每日轮换"
                                else "设置失败，请重新选择图片后重试"
                            }
                        },
                    )
                }
                if (state.pinned && isCurrent) {
                    TextButton(
                        onClick = { runAction { store.resumeDailyRotation(); "已恢复每日轮换" } },
                        enabled = !busy,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) { Text("恢复每日轮换", color = Color.White.copy(alpha = .8f)) }
                }
            }
        }
    }
}

@Composable
private fun PhotoAction(
    label: String,
    enabled: Boolean,
    modifier: Modifier,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier.heightIn(min = 46.dp).clip(shape)
            .background(
                if (primary) Color(0xFFF7F5F0).copy(alpha = if (enabled) 1f else .55f)
                else Color.White.copy(alpha = if (enabled) .12f else .07f)
            )
            .border(.5.dp, Color.White.copy(alpha = if (primary) 0f else .18f), shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (primary) Color(0xFF1E4E46) else Color.White.copy(alpha = if (enabled) 1f else .5f),
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun FavoriteBackdropsSettingsRow(store: DailyBackdropStore) {
    val favorites by store.favorites.collectAsState()
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(store) { store.loadSaved() }
    NavRow("收藏的每日配图", "已收藏 " + favorites.size + " 张", Icons.Default.FavoriteBorder) { open = true }
    if (open) FavoriteBackdropsDialog(store) { open = false }
}

@Composable
private fun FavoriteBackdropsDialog(store: DailyBackdropStore, onDismiss: () -> Unit) {
    val c = LocalYejian.current
    val favorites by store.favorites.collectAsState()
    var selected by remember { mutableStateOf<BackdropPhoto?>(null) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = c.bg) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("收藏的每日配图", style = MaterialTheme.typography.titleLarge, color = c.text)
                        Text("已收藏 " + favorites.size + " 张", style = MaterialTheme.typography.bodySmall, color = c.text2)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "关闭收藏", tint = c.text) }
                }
                if (favorites.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "还没有收藏的配图\n长按文章或闯关页面中的配图，即可预览并收藏",
                            color = c.text2,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(150.dp),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(favorites, key = { it.id }) { photo ->
                            val bitmap = rememberAsyncBackdropBitmap(store, photo, true)
                            Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable { selected = photo }) {
                                Box(Modifier.fillMaxWidth().aspectRatio(1.25f).clip(RoundedCornerShape(16.dp)).background(c.sageSoft)) {
                                    if (bitmap != null) Image(bitmap, photo.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                }
                                Text(
                                    photo.title.ifBlank { "每日配图" },
                                    Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp, bottom = 2.dp),
                                    color = c.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    selected?.let { photo -> DailyPhotoPreviewDialog(store, photo) { selected = null } }
}
