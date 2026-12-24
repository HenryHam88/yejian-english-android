package app.yejian.english.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.ai.ocr.OcrPurpose
import app.yejian.english.ai.ocr.OcrUpload
import app.yejian.english.domain.article.ArticleFactory
import app.yejian.english.domain.importer.DuplicateDetector
import app.yejian.english.domain.space.*
import app.yejian.english.domain.text.PasteImporter
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ImportMode(val zh: String) { PASTE("粘贴文本"), URL("网页链接"), PDF("PDF"), WORD("Word"), IMAGE("图片 OCR") }

/** 文档/图片选择卡：虚线边框奶油底 + 图标底（点击逻辑由调用方原样传入）。 */
@Composable
fun DashedPickCard(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalYejian.current
    val shape = RoundedCornerShape(22.dp)
    Row(modifier.fillMaxWidth().heightIn(min = 72.dp).clip(shape).background(c.raised)
        .drawBehind {
            drawRoundRect(color = c.gold.copy(alpha = 0.75f), cornerRadius = CornerRadius(22.dp.toPx()),
                style = Stroke(width = 1.4.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
        }
        .clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        IconBadge(icon, label, size = 44.dp); Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = c.text)
    }
}

/** 独立的导入页（全屏，不显示底部导航）：目标空间 → 来源 → 预览校对 → 入库并直达文章工作区。 */
@Composable
fun ImportScreen(state: AppState, initialTarget: String, onCancel: () -> Unit, initialMode: ImportMode = ImportMode.PASTE, initialUrl: String = "", onOpenShelf: (String) -> Unit = { onCancel() }, onOpenSettings: () -> Unit = { onCancel() }, onDone: (String) -> Unit) {
    val c = LocalYejian.current
    var route by rememberSaveable {mutableStateOf(if(initialMode==ImportMode.PASTE && initialUrl.isBlank())"选择" else "普通")}
    if(route=="选择"){AgentEntrySheet(onCancel){route=it};return}
    if(route=="对话"){AgentScreen(state,initialTarget,onCancel,onOpenShelf,onOpenSettings,onDone);return}
    val saveScope = rememberCoroutineScope()
    var smart by rememberSaveable {mutableStateOf(initialMode==ImportMode.PASTE && initialUrl.isBlank())}
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    androidx.activity.compose.BackHandler { if (!saving) onCancel() }
    // 空间详情和今天预选当前空间，全部空间回退到默认书架
    var target by rememberSaveable { mutableStateOf(state.spaceBook.resolve(initialTarget)) }
    fun saveNew(d: app.yejian.english.domain.text.ImportDraft) {
        if (saving) return
        saving = true
        saveError = null
        saveScope.launch {
            val saved = try { state.importDocument(d, target) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { saveError = "未能保存文章，内容已保留。请检查存储空间后重试。"; return@launch }
            finally { saving = false }
            onDone(saved.id)
        }
    }
    var mode by rememberSaveable { mutableStateOf(initialMode) }
    var raw by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var undoClean by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var createErr by remember { mutableStateOf<String?>(null) }
    val draft = remember(raw, title, undoClean) { PasteImporter.prepare(raw, title)?.let { if (undoClean) it.undoCleaning() else it } }
    val fill: (String, List<String>) -> Unit = { t, paras -> if (title.isBlank()) title = t; raw = paras.joinToString("\n\n") }
    if(smart){SmartScreen(state,onCancel,onDone,target){smart=false};return}
    Column(Modifier.fillMaxSize().background(c.bg).systemBarsPadding().imePadding().padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconActionButton(Icons.Default.Close, "取消导入", onClick = { if (!saving) onCancel() })
            Spacer(Modifier.width(4.dp))
            Text("导入文章", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        SecondaryButton("AI 智能导入",Modifier.fillMaxWidth(),enabled=!saving){smart=true}
        Caption("多份文件或照片一起整理，先预览分篇和空间再保存。")
        SettingsGroup("存入空间", "文章导入后进入这个空间。从某个空间里点「导入」会自动选中它；从书架首页导入默认进「默认书架」。") {
            Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Default.Home, "存入空间"); Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f)) {
                    Row(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(999.dp)).background(c.raised).border(1.dp, c.line, RoundedCornerShape(999.dp)).clickable { menu = true }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(state.spaceName(target), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = c.text); Spacer(Modifier.width(6.dp)); Text("▾", color = c.text2)
                    }
                    SpaceMenu(state, menu, target, { menu = false }) { target = it; menu = false }
                }
                GhostButton("新建空间", icon = Icons.Default.Add) { creating = true; newName = ""; createErr = null }
            }
        }
        Spacer(Modifier.height(14.dp))
        Segmented(ImportMode.entries.map { it to it.zh }, mode, { mode = it })
        Spacer(Modifier.height(6.dp))
        when (mode) {
            ImportMode.PASTE -> ModeHint("粘贴英文，自动分段分句", "粘贴后会自动分段、分句，并清理异常空格；清理可以一键撤销。")
            ImportMode.URL -> { ModeHint("抓取网页正文", "先在本机抓取网页并提取正文，失败或需要脚本渲染时改用 DeepSeek 网页抓取；只保留英文成句的段落，抓取后可在下方校对再入库。不会抓取本机或局域网地址。"); key(mode) { UrlImportSection(state, initialUrl) { t, ps -> title = t; raw = ps.joinToString("\n\n") } } }
            ImportMode.PDF -> { ModeHint("本机提取文字层", "有文字层的页面在本机提取；扫描页或混合页只有在你勾选并确认后，才会单独发送给 OCR 服务识别。"); key(mode) { DocumentImportSection(state, ImportMode.PDF, fill) } }
            ImportMode.WORD -> { ModeHint("本机解析 .docx", "Word（.docx）完全在本机解析，不会外发；旧版 .doc 请先另存为 .docx。"); key(mode) { DocumentImportSection(state, ImportMode.WORD, fill) } }
            ImportMode.IMAGE -> { ModeHint("确认后识别图片文字", "选择图片后会先询问你，确认后才把这一张图发送给 OCR 服务；识别结果进入下方正文框，可对照校对后再入库。"); key(mode) { ImageOcrSection(state, fill) } }
        }
        SectionHeader(if (mode == ImportMode.PASTE) "正文" else "预览与校对")
        OutlinedTextField(title, { title = it }, label = { Text("标题（可改）") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = YFieldShape, colors = yFieldColors())
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(raw, { raw = it }, label = { Text("英文正文") }, modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp), shape = RoundedCornerShape(22.dp), colors = yFieldColors())
        if (draft != null) {
            YResultNote(true, draft.paragraphs.size.toString() + " 段 · 标题：" + draft.title + " · 将存入「" + state.spaceName(target) + "」", Modifier.padding(top = 10.dp))
            if (draft.cleanedChanges > 0 || undoClean) Row(verticalAlignment = Alignment.CenterVertically) {
                Caption(if (undoClean) "已撤销空格清理" else "已清理 " + draft.cleanedChanges + " 处异常空格")
                TextButton({ undoClean = !undoClean }, Modifier.heightIn(min = 48.dp)) { Text(if (undoClean) "重新清理" else "撤销", color = c.sage, fontWeight = FontWeight.SemiBold) }
            }
        } else if (raw.isNotEmpty()) Warn("内容为空白，不会入库")
        Spacer(Modifier.height(16.dp))
        var dup by remember { mutableStateOf<String?>(null) }
        saveError?.let { Warn(it) }
        PrimaryButton(if (saving) "正在保存…" else "导入并开始阅读", Modifier.fillMaxWidth(), enabled = draft != null && !saving) { draft?.let { d ->
            val existing = (state.articles.value + state.trash.value).filterNot { it.isDemo }.associate { it.id to DuplicateDetector.fingerprint(it.current.paragraphs.map { p -> p.segments.joinToString(" ") { s -> s.text } }) }
            val hit = DuplicateDetector.find(existing, PasteImporter.splitParagraphs(d.paragraphs.joinToString("\n\n")).flatMap { listOf(it) })
            if (hit != null) dup = hit else saveNew(d) } }
        Spacer(Modifier.height(40.dp))
        dup?.let { id -> val trashed = state.trash.value.any { it.id == id }; AlertDialog({ dup = null }, containerColor = c.surface, shape = RoundedCornerShape(28.dp), titleContentColor = c.text, textContentColor = c.text2, title = { Text("这篇文章已导入过") }, text = { Text(if (trashed) "这篇文章在回收站。恢复会保留原有的学习记录。" else "继续阅读已有文章、更新为其新版本，或另存为新文章？") },
            confirmButton = { Column {
                TextButton({ dup = null; if (trashed) state.recover(setOf(id)); onDone(id) }, Modifier.heightIn(min = 48.dp)) { Text(if (trashed) "恢复并阅读" else "继续已有", color = c.sage, fontWeight = FontWeight.SemiBold) }
                if (!trashed) TextButton({ dup = null; val a = state.article(id) ?: return@TextButton; val nv = ArticleFactory.create(a.id, a.title, draft!!.paragraphs, a.isDemo, a.createdAt).current.copy(versionNo = a.current.versionNo + 1)
                    state.updateArticle(a.copy(versions = a.versions + nv)); onDone(id) }, Modifier.heightIn(min = 48.dp)) { Text("更新为新版本", color = c.sage, fontWeight = FontWeight.SemiBold) }
                TextButton({ dup = null; draft?.let { saveNew(it) } }, Modifier.heightIn(min = 48.dp)) { Text("另存为新文章", color = c.sage, fontWeight = FontWeight.SemiBold) } } },
            dismissButton = { TextButton({ dup = null }, Modifier.heightIn(min = 48.dp)) { Text("取消", color = c.text2) } }) }
    }
    if (creating) AlertDialog({ creating = false }, containerColor = c.surface, shape = RoundedCornerShape(28.dp), titleContentColor = c.text, textContentColor = c.text2, title = { Text("新建空间") },
        text = { Column { OutlinedTextField(newName, { newName = it }, label = { Text("空间名称") }, singleLine = true, shape = YFieldShape, colors = yFieldColors()); createErr?.let { Warn(it) } } },
        confirmButton = { TextButton({ when (val r = state.createSpace(newName)) { is SpaceResult.Ok -> { target = r.space.id; creating = false }; is SpaceResult.Rejected -> createErr = r.reason } }, Modifier.heightIn(min = 48.dp)) { Text("创建并选用", color = c.sage, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton({ creating = false }, Modifier.heightIn(min = 48.dp)) { Text("取消", color = c.text2) } })
}

/** 图片 OCR：选图 → 发送前确认 → 识别 → 结果进入正文框供校对。 */
@Composable
fun ImageOcrSection(state: AppState, onText: (String, List<String>) -> Unit) {
    val c = LocalYejian.current
    val scope = rememberCoroutineScope()
    var bytes by remember { mutableStateOf<ByteArray?>(null) }
    var mime by remember { mutableStateOf("image/png") }
    var name by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { state.docReader.readBytes(uri) to state.docReader.displayName(uri) } }
                .onSuccess { (b, n) -> bytes = b; name = n; mime = if (n.lowercase().endsWith(".jpg") || n.lowercase().endsWith(".jpeg")) "image/jpeg" else "image/png"; msg = null; confirm = true }
                .onFailure { msg = "读取图片失败：" + it.message }
        }
    }
    Spacer(Modifier.height(8.dp))
    DashedPickCard(Icons.Default.Add, "选择图片") { picker.launch("image/*") }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(999.dp)), color = c.sage, trackColor = c.track)
    if (name.isNotBlank()) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Pill("已选", Tone.ACCENT); Spacer(Modifier.width(8.dp)); Caption("已选：" + name) }
    msg?.let { Warn(it) }
    if (confirm) AlertDialog({ confirm = false }, containerColor = c.surface, shape = RoundedCornerShape(28.dp), titleContentColor = c.text, textContentColor = c.text2, title = { Text("发送前确认") },
        text = { Text("将把这张图片发送给 OCR 服务「" + state.ocr.serviceName + "」识别文字（" + state.ocr.endpoint + "）。仅发送这一张图，不附带提示词。") },
        confirmButton = { TextButton({ confirm = false; val b = bytes ?: return@TextButton
            scope.launch { busy = true
                val r = runCatching { state.ocr.recognize(OcrUpload(name.ifBlank { "image.png" }, mime, b, listOf(1)), OcrPurpose.TEXT) }
                busy = false
                r.onSuccess { res -> val t = res.pages.joinToString("\n\n") { it.text }.trim()
                    if (t.isBlank()) msg = "没有识别出文字，可以换一张更清晰的图片重试" else { onText(name.substringBeforeLast('.').ifBlank { "图片文章" }, t.split(Regex("\\n\\s*\\n")).filter { it.isNotBlank() }); msg = "已识别，请在下方对照校对后再入库" } }
                    .onFailure { msg = "识别失败：" + (it.message ?: "未知错误") + "（可重新选择图片重试）" } } }, Modifier.heightIn(min = 48.dp)) { Text("确认发送", color = c.sage, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton({ confirm = false }, Modifier.heightIn(min = 48.dp)) { Text("取消", color = c.text2) } })
}

/** 导入方式的一行简述 + 小问号详细说明。 */
@Composable
fun ModeHint(short: String, long: String) {
    val c = LocalYejian.current
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(short, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = c.sage,
            modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(c.sageSoft).border(1.dp, c.sage.copy(alpha = 0.35f), RoundedCornerShape(999.dp)).padding(horizontal = 11.dp, vertical = 4.dp))
        HelpTooltipIcon(long, short)
    }
}


/** 网页链接导入：粘贴 http(s) 链接 → 抓取并提取英文正文 → 填入下方标题与正文供校对 → 「导入并开始阅读」存入所选空间。 */
@Composable
fun UrlImportSection(state: AppState, initialUrl: String = "", onText: (String, List<String>) -> Unit) {
    val c = LocalYejian.current
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf(initialUrl) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(url, { url = it; msg = null }, label = { Text("网页链接") }, placeholder = { Text("https://…") }, singleLine = true,
        leadingIcon = { Icon(Icons.Default.Search, null) },
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(999.dp), colors = yFieldColors())
    Spacer(Modifier.height(8.dp))
    val shape = RoundedCornerShape(999.dp)
    val ok = url.trim().startsWith("http://") || url.trim().startsWith("https://")
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape).background(if (ok && !busy) c.hero else c.track).border(1.dp, if (ok && !busy) c.hero else c.line, shape)
        .clickable(enabled = !busy && ok) { busy = true; msg = null
            scope.launch {
                val r = runCatching { state.importFromUrl(url.trim()) }
                busy = false
                r.onSuccess { (t, ps, via) -> onText(t, ps); msg = true to ("已抓取「" + t + "」，" + ps.size + " 段（" + via + "）。请在下方校对后点「导入并开始阅读」。") }
                 .onFailure { msg = false to (it.message ?: "抓取失败") }
            } }
        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (busy) CircularProgressIndicator(Modifier.size(16.dp), color = c.onHero, strokeWidth = 2.dp) else Icon(Icons.Default.Search, null, Modifier.size(18.dp), tint = if (ok) c.onHero else c.text2)
        Spacer(Modifier.width(8.dp))
        Text(if (busy) "正在抓取…" else "抓取并导入", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = if (ok) c.onHero else c.text2)
    }
    msg?.let { (good, m) -> YResultNote(good, m, Modifier.padding(top = 10.dp)) }
}
