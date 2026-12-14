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

enum class ImportMode(val zh: String) { PASTE("粘贴文本"), TXT("TXT"), URL("网页链接"), PDF("PDF"), WORD("Word"), IMAGE("图片 OCR") }

/** 独立的导入页（全屏，不显示底部导航）：目标空间 → 来源 → 预览校对 → 入库并直达文章工作区。 */
@Composable
fun ImportScreen(state: AppState, initialTarget: String, onCancel: () -> Unit, initialMode: ImportMode = ImportMode.PASTE, initialUrl: String = "", onDone: (String) -> Unit) {
    val c = LocalYejian.current
    androidx.activity.compose.BackHandler(onBack = onCancel)
    // 从空间内进入 → 预选该空间；从书架/今天进入 → 默认书架
    var target by rememberSaveable { mutableStateOf(state.spaceBook.resolve(initialTarget)) }
    var mode by rememberSaveable { mutableStateOf(initialMode) }
    var raw by remember { mutableStateOf("") } // 整文不进 rememberSaveable，避免 TransactionTooLarge
    var title by rememberSaveable { mutableStateOf("") }
    var undoClean by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var createErr by remember { mutableStateOf<String?>(null) }
    // 粘贴硬换行合并：单换行且前后非空行时并入同一段（句末标点后保留分段由空行决定）
    val mergedRaw = remember(raw) { raw.replace("\r\n", "\n").lines().fold(mutableListOf<String>()) { acc, line ->
        val t = line.trim()
        when { t.isEmpty() -> acc += ""
            acc.isEmpty() || acc.last().isEmpty() -> acc += t
            acc.last().endsWith("-") -> acc[acc.lastIndex] = acc.last().dropLast(1) + t
            else -> acc[acc.lastIndex] = acc.last() + " " + t }
        acc }.joinToString("\n") }
    val draft = remember(mergedRaw, title, undoClean) { PasteImporter.prepare(mergedRaw, title)?.let { if (undoClean) it.undoCleaning() else it } }
    val fill: (String, List<String>) -> Unit = { t, paras -> title = t; raw = paras.joinToString("\n\n") } // 二次导入更新标题
    // 离开导入页：清暂存原件与 OCR 临时文件，避免串到下一次导入
    DisposableEffect(Unit) { onDispose { state.clearStagedAttachment(); state.docReader.clearTempCache() } }
    Column(Modifier.fillMaxSize().background(c.bg).systemBarsPadding().imePadding().padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconActionButton(Icons.Default.Close, "取消导入", onClick = onCancel)
            Text("导入文章", style = MaterialTheme.typography.titleMedium)
        }
        SettingsGroup("存入空间", "文章导入后进入这个空间。从某个空间里点「导入」会自动选中它；从书架首页导入默认进「默认书架」。") {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Row(Modifier.heightIn(min = 48.dp).clickable { menu = true }, verticalAlignment = Alignment.CenterVertically) {
                        Text(state.spaceName(target), style = MaterialTheme.typography.bodyLarge); Spacer(Modifier.width(6.dp)); Text("▾", color = c.text2)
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
            ImportMode.TXT -> { ModeHint("本机读取 TXT", "TXT 文件完全在本机读取（自动识别 UTF-8/GB18030 等编码），不外发；读入后可在下方校对再入库。"); key(mode) { TxtImportSection(state, fill) } }
            ImportMode.PDF -> { ModeHint("本机提取文字层", "有文字层的页面在本机提取；扫描页或混合页只有在你勾选并确认后，才会单独发送给 OCR 服务识别。"); key(mode) { DocumentImportSection(state, ImportMode.PDF, fill) } }
            ImportMode.WORD -> { ModeHint("本机解析 .docx", "Word（.docx）完全在本机解析，不会外发；旧版 .doc 本机无法解析，请先另存为 .docx（不会自动外发）。"); key(mode) { DocumentImportSection(state, ImportMode.WORD, fill) } }
            ImportMode.IMAGE -> { ModeHint("确认后识别图片文字", "选择图片后会先询问你，确认后才把这一张图发送给 OCR 服务；识别结果进入下方正文框，可对照校对后再入库。"); key(mode) { ImageOcrSection(state, fill) } }
        }
        SectionTitle(if (mode == ImportMode.PASTE) "正文" else "预览与校对")
        OutlinedTextField(title, { title = it }, label = { Text("标题（可改）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(raw, { raw = it }, label = { Text("英文正文") }, modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp))
        if (draft != null) {
            Caption(draft.paragraphs.size.toString() + " 段 · 标题：" + draft.title + " · 将存入「" + state.spaceName(target) + "」", Modifier.padding(top = 8.dp))
            if (draft.cleanedChanges > 0 || undoClean) Row(verticalAlignment = Alignment.CenterVertically) {
                Caption(if (undoClean) "已撤销空格清理" else "已清理 " + draft.cleanedChanges + " 处异常空格")
                TextButton({ undoClean = !undoClean }) { Text(if (undoClean) "重新清理" else "撤销", color = c.text) }
            }
        } else if (raw.isNotEmpty()) Warn("内容为空白，不会入库")
        Spacer(Modifier.height(16.dp))
        var dup by remember { mutableStateOf<String?>(null) }
        PrimaryButton("导入并开始阅读", Modifier.fillMaxWidth(), enabled = draft != null) { draft?.let { d ->
            val existing = state.articles.value.associate { it.id to DuplicateDetector.fingerprint(it.current.paragraphs.map { p -> p.segments.joinToString(" ") { s -> s.text } }) }
            val hit = DuplicateDetector.find(existing, PasteImporter.splitParagraphs(d.paragraphs.joinToString("\n\n")).flatMap { listOf(it) })
            if (hit != null) dup = hit else onDone(state.importArticle(d, spaceId = target).id) } }
        Spacer(Modifier.height(40.dp))
        dup?.let { id -> AlertDialog({ dup = null }, containerColor = c.surface, title = { Text("这篇文章已导入过") }, text = { Text("继续阅读已有文章、更新为其新版本，或另存为新文章？") },
            confirmButton = { Column {
                TextButton({ dup = null; state.storeStagedAttachment(id); onDone(id) }) { Text("继续已有", color = c.text) }
                TextButton({ dup = null; val a = state.article(id)!!; val nv = ArticleFactory.create(a.id, draft!!.title, draft.paragraphs, a.isDemo, a.createdAt).current.copy(versionNo = a.current.versionNo + 1)
                    state.updateArticle(a.copy(title = draft.title, versions = a.versions + nv)); state.storeStagedAttachment(id); onDone(id) }) { Text("更新为新版本（含标题）", color = c.text) }
                TextButton({ dup = null; onDone(state.importArticle(draft!!, spaceId = target).id) }) { Text("另存为新文章", color = c.text) } } },
            dismissButton = { TextButton({ dup = null }) { Text("取消", color = c.text2) } }) }
    }
    if (creating) AlertDialog({ creating = false }, containerColor = c.surface, title = { Text("新建空间") },
        text = { Column { OutlinedTextField(newName, { newName = it }, label = { Text("空间名称") }, singleLine = true); createErr?.let { Warn(it) } } },
        confirmButton = { TextButton({ when (val r = state.createSpace(newName)) { is SpaceResult.Ok -> { target = r.space.id; creating = false }; is SpaceResult.Rejected -> createErr = r.reason } }) { Text("创建并选用", color = c.text) } },
        dismissButton = { TextButton({ creating = false }) { Text("取消", color = c.text2) } })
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
    QuietButton("选择图片", Modifier.fillMaxWidth()) { picker.launch("image/*") }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp), color = c.text2)
    if (name.isNotBlank()) Caption("已选：" + name, Modifier.padding(top = 6.dp))
    msg?.let { Warn(it) }
    if (confirm) AlertDialog({ confirm = false }, containerColor = c.surface, title = { Text(if (isFakeBackend(state.ocr)) "模拟识别确认" else "发送前确认") },
        text = { Text(if (isFakeBackend(state.ocr)) "尚未配置 OCR 密钥：不会发送这张图片、不会收费，只在本机生成模拟文本预览流程。模拟文本会标注【模拟OCR】，请勿当作正式文章入库。"
            else "将把这张图片发送给 OCR 服务「" + state.ocr.serviceName + "」识别文字（" + state.ocr.endpoint + "）。仅发送这一张图，不附带提示词。") },
        confirmButton = { TextButton({ confirm = false; val b = bytes ?: return@TextButton
            scope.launch { busy = true
                val r = runCatching { state.ocr.recognize(OcrUpload(name.ifBlank { "image.png" }, mime, b, listOf(1)), OcrPurpose.TEXT) }
                busy = false
                r.onSuccess { res -> val t = res.pages.joinToString("\n\n") { it.text }.trim()
                    if (t.isBlank()) msg = "没有识别出文字，可以换一张更清晰的图片重试" else {
                        val base = name.substringBeforeLast('.').ifBlank { "图片文章" }
                        onText(if (isFakeBackend(state.ocr)) "【模拟OCR】$base" else base, t.split(Regex("\\n\\s*\\n")).filter { it.isNotBlank() })
                        msg = if (isFakeBackend(state.ocr)) "模拟文本已填入（已标注），配置 OCR 密钥后可真实识别" else "已识别，请在下方对照校对后再入库" } }
                    .onFailure { msg = "识别失败：" + (it.message ?: "未知错误") + "（可重新选择图片重试）" } } }) { Text(if (isFakeBackend(state.ocr)) "生成模拟文本" else "确认发送", color = c.text) } },
        dismissButton = { TextButton({ confirm = false }) { Text("取消", color = c.text2) } })
}

/** 导入方式的一行简述 + 小问号详细说明。 */
@Composable
fun ModeHint(short: String, long: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(short, style = MaterialTheme.typography.bodySmall, color = LocalYejian.current.text2)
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
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
    val ok = url.trim().startsWith("http://") || url.trim().startsWith("https://")
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape).background(c.surface).border(1.dp, c.line, shape)
        .clickable(enabled = !busy && ok) { busy = true; msg = null
            scope.launch {
                val r = runCatching { state.importFromUrl(url.trim()) }
                busy = false
                r.onSuccess { (t, ps, via) -> onText(t, ps); msg = true to ("已抓取「" + t + "」，" + ps.size + " 段（" + via + "）。请在下方校对后点「导入并开始阅读」。") }
                 .onFailure { msg = false to (it.message ?: "抓取失败") }
            } }
        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (busy) CircularProgressIndicator(Modifier.size(16.dp), color = c.text, strokeWidth = 2.dp) else Icon(Icons.Default.Search, null, Modifier.size(18.dp), tint = if (ok) c.text else c.text2)
        Spacer(Modifier.width(8.dp))
        Text(if (busy) "正在抓取…" else "抓取并导入", style = MaterialTheme.typography.labelLarge, color = if (ok) c.text else c.text2)
    }
    msg?.let { (good, m) -> Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Top) {
        Icon(if (good) Icons.Default.CheckCircle else Icons.Default.Warning, null, Modifier.size(16.dp), tint = connColor(good)); Spacer(Modifier.width(6.dp))
        Text(m, style = MaterialTheme.typography.bodySmall, color = connColor(good)) } }
}


/** TXT 导入：本机读取 + 编码识别，填入标题/正文供校对。 */
@Composable
fun TxtImportSection(state: AppState, onText: (String, List<String>) -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch { busy = true
            runCatching { withContext(Dispatchers.IO) {
                val b = state.docReader.readBytes(uri); val n = state.docReader.displayName(uri)
                val (t, enc) = app.yejian.english.domain.vocab.TextDecoding.decode(b)
                Triple(n, t, enc) } }
                .onSuccess { (n, t, enc) ->
                    if (t.isBlank()) msg = "这个 TXT 是空的，没有可导入的正文"
                    else { onText(n.substringBeforeLast('.'), listOf(t)); msg = "已读取（编码 $enc），请在下方校对后导入" } }
                .onFailure { msg = "读取失败：" + (it.message ?: "未知错误") }
            busy = false }
    }
    Spacer(Modifier.height(8.dp))
    QuietButton("选择 TXT 文件", Modifier.fillMaxWidth()) { picker.launch(arrayOf("text/plain", "text/*")) }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    msg?.let { Caption(it, Modifier.padding(top = 6.dp)) }
}
