package app.yejian.english.ui

import android.net.Uri
import androidx.lifecycle.viewModelScope
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.importer.*
import app.yejian.english.domain.text.PasteImporter
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.*

@Composable
internal fun rememberTextExport(state: AppState): (List<Article>) -> Unit {
    val context = LocalContext.current.applicationContext
    var pending by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val ids = pending
        pending = emptyList()
        if (uri != null && ids.isNotEmpty()) state.viewModelScope.launch {
            val articles = state.articles.value.associateBy { it.id }
            val copy = ids.mapNotNull { articles[it] }
            if (copy.size != ids.size) {
                android.widget.Toast.makeText(context,"文章尚未加载或已移除，请重新导出",android.widget.Toast.LENGTH_LONG).show()
                return@launch
            }
            val ok = withContext(Dispatchers.IO) { runCatching {
                requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { out ->
                    copy.forEach { a -> out.write(a.title + "\n\n" + a.current.fullText + "\n\n") }
                }
            }.isSuccess }
            android.widget.Toast.makeText(context, if (ok) "已导出正文" else "导出失败，请检查保存位置", android.widget.Toast.LENGTH_LONG).show()
        }
    }
    return { articles -> if (articles.isNotEmpty()) { pending = articles.map { it.id }; save.launch("页间文章.txt") } }
}

internal fun Article.fingerprint() = DuplicateDetector.fingerprint(current.paragraphs.map { p -> p.segments.joinToString(" ") { it.text } })

@Composable
internal fun BatchImportDialog(state: AppState, target: String, close: () -> Unit, done: () -> Unit) {
    val scope = rememberCoroutineScope()
    var queue by rememberSaveable { mutableStateOf<List<Uri>>(emptyList()) }
    var duplicateIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val articles by state.articles.collectAsState()
    val trash by state.trash.collectAsState()
    val duplicates = remember(duplicateIds,articles,trash) {
        if (duplicateIds.isEmpty()) emptyList() else {
            val available = (trash + articles).associateBy { it.id }
            duplicateIds.mapNotNull { available[it] }
        }
    }
    var copying by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var results by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var failed by rememberSaveable { mutableStateOf<List<Uri>>(emptyList()) }
    var count by rememberSaveable { mutableIntStateOf(0) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if (files.isNotEmpty()) queue = files.distinct()
    }
    fun start() {
        if (job != null || queue.isEmpty()) return
        job = scope.launch {
            try {
                val original = (state.trash.value + state.articles.value).filterNot { it.isDemo }
                val existing = withContext(Dispatchers.Default) { original.associateBy { it.fingerprint() }.toMutableMap() }
                while (queue.isNotEmpty()) {
                    ensureActive()
                    val uri = queue.first()
                    var name = "文档"
                    try {
                        val pair = withContext(Dispatchers.IO) {
                            name = state.docReader.displayName(uri)
                            val bytes = state.docReader.readBytes(uri)
                            val raw = when (name.substringAfterLast('.').lowercase()) {
                                "txt" -> bytes.toString(Charsets.UTF_8)
                                "docx" -> {
                                    val doc = DocxParser.parse(bytes,name) as? DocParseResult.Ok ?: error("请单独导入 Word 校对")
                                    DocxParser.toParagraphs(doc.blocks).joinToString("\n\n")
                                }
                                "pdf" -> {
                                    val pages = state.docReader.pdfPages(bytes)
                                    if (pages.any { it.kind == PageKind.SCANNED || it.kind == PageKind.MIXED }) error("含扫描页，请单独导入并确认 OCR")
                                    pages.joinToString("\n\n") { it.text }
                                }
                                else -> error("不支持此格式")
                            }
                            val draft = PasteImporter.prepare(raw, name.substringBeforeLast('.')) ?: error("未提取到正文")
                            draft to DuplicateDetector.fingerprint(draft.paragraphs)
                        }
                        val prior = existing[pair.second]
                        if (prior != null) {
                            if (prior.id !in duplicateIds) duplicateIds = duplicateIds + prior.id
                            results = results + (name + " · 重复，已跳过 · " + state.spaceName(prior.spaceId))
                        } else {
                            val a = state.importDocument(pair.first, target)
                            existing[pair.second] = a
                            count++
                            results = results + (name + " · 已导入")
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        failed = failed + uri
                        results = results + (name + " · " + (if (e is IllegalStateException) e.message else "读取失败"))
                    }
                    queue = queue.drop(1)
                }
            } finally { job = null }
        }
    }
    AlertDialog(onDismissRequest = { if (job == null && !copying) close() }, containerColor = LocalYejian.current.surface,
        title = { Text("批量导入") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Caption("存入「" + state.spaceName(target) + "」。支持 TXT、文字版 PDF、DOCX。只在本机处理，不调用 OCR。")
                TextButton({ pick.launch(arrayOf("text/plain","application/pdf","application/vnd.openxmlformats-officedocument.wordprocessingml.document")) }, enabled = job == null && queue.isEmpty()) { Text("选择多个文件") }
                Caption("已导入 $count 篇 · 剩余 " + queue.size + " 份")
                if (job != null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                if (failed.isNotEmpty() && job == null && queue.isEmpty()) TextButton({ queue = failed.toList(); failed = emptyList(); start() }) { Text("只重试失败项") }
                if (job == null) duplicates.forEach { prior ->
                    Text(prior.title)
                    if (prior.trashedAt != null) TextButton({
                        state.recover(setOf(prior.id)); duplicateIds = duplicateIds - prior.id
                        results = results + (prior.title + " · 已恢复")
                    }, enabled = !copying) { Text("从回收站恢复") }
                    TextButton({
                        copying = true
                        scope.launch {
                            try {
                                val draft = PasteImporter.prepare(prior.current.fullText, prior.title) ?: error("空正文")
                                state.importDocument(draft, target)
                                count++; duplicateIds = duplicateIds - prior.id
                                results = results + (prior.title + " · 已另存")
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { results = results + (prior.title + " · 另存失败") }
                            finally { copying = false }
                        }
                    }, enabled = !copying) { Text("将已有正文另存一份") }
                }
                results.asReversed().forEach { Caption(it) }
            }
        }, confirmButton = {
            if (job != null) TextButton({ job?.cancel() }) { Text("暂停") }
            else if (queue.isNotEmpty()) TextButton({ start() }) { Text("导入剩余文件") }
            else TextButton(done, enabled = !copying) { Text("完成") }
        }, dismissButton = { TextButton(close, enabled = job == null && !copying) { Text("关闭") } })
}
