package app.yejian.english.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.ai.config.*
import app.yejian.english.ui.theme.LocalYejian

/** 文档解析 / OCR：与 ai-flashcards 的「文档解析」页同一结构（解析方式 → 各方式设置 → 每批页数）。 */
@Composable
fun OcrSettingsScreen(state: AppState, onBack: () -> Unit) {
    val c = LocalYejian.current
    val v by state.aiVersion.collectAsState()
    val book = state.aiBook
    val provider = remember(v) { book.ocrProvider }
    val modes = remember(v) { book.ocrModes }
    val ocr = remember(v) { book.data.ocr }
    val batch = remember(v) { book.data.ocrBatchPages }
    var testing by remember { mutableStateOf<Pair<String, suspend () -> ConnResult>?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            Text("文档解析 / OCR", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            HelpTooltipIcon("扫描版 PDF、图片和 Word 需要 OCR 或文件解析服务；本地提取只读 PDF 自带的文字层，免费、离线。", "关于文档解析")
        }
        YCard {
            Text("解析方式", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OcrProvider.entries.forEach { p -> YChip(p.zh, provider == p) { book.setOcrProvider(p); state.saveAiBook() } }
            }
            Spacer(Modifier.height(10.dp))
            Text("支持的格式", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            OcrProvider.entries.forEach { p ->
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (p.word) Icons.Default.CheckCircle else Icons.Default.Close, null, Modifier.size(15.dp), tint = if (p.word) c.text else c.warn); Spacer(Modifier.width(6.dp))
                    Text(p.zh + "：" + p.formats, style = MaterialTheme.typography.bodySmall, color = if (provider == p) c.text else c.text2, fontWeight = if (provider == p) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
            Caption("Word 会整份交给所选服务解析，不在本机解析。TXT 不受这里的设置影响，总是在本机直接读取。", Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.height(12.dp))
        when (provider) {
            OcrProvider.deepseek -> YCard {
                Text("DeepSeek OCR", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("扫描版也能识别，公式会保留为 LaTeX。官方接口 POST /v1/tools/ocr，每批最多 1000 页、100 MiB，需在 180 秒内完成，所以 PDF 会在本地分批上传。按页计费约 $0.225 / 1000 页。", style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(OcrModes.TEXT to "纯文字教材", OcrModes.RICH to "带图表/版面").forEach { (m, label) ->
                        YChip(label, m in modes) { if (!book.setOcrMode(m, m !in modes)) toast = "至少保留一种模式" else state.saveAiBook() } }
                }
                Text(if (modes.size > 1) "已开启混合模式：文字很少的页或带图注的页用版面模式，其余页用文字模式。" else if (modes.first() == OcrModes.RICH) "全部页面用版面模式，保留图表和插图位置。" else "全部页面用文字模式，适合纯文字教材。两个都选可开启混合模式。",
                    style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.padding(top = 8.dp, bottom = 12.dp))
                UrlField("接口地址", ocr.baseUrl) { book.data = book.data.copy(ocr = ocr.copy(baseUrl = it)); state.saveAiBook() }
                Spacer(Modifier.height(8.dp))
                KeyField("OCR 密钥（留空则使用默认模型的密钥）", if (ocr.ownKey) state.ocrKey() else "", "sk-...") { state.setOcrKey(it) }
                if (ocr.ownKey) TextButton({ state.setOcrKey("") }, Modifier.heightIn(min = 48.dp)) { Text("清除 OCR 密钥，改用默认模型的密钥", color = c.text2) }
                TextButton({ testing = "测试 OCR" to { state.testOcr() } }, Modifier.heightIn(min = 48.dp)) { Text("测试 OCR", color = c.text) }
                Caption("测试会传一页很小的文件给 OCR，只试能不能用。")
            }
            OcrProvider.kimi -> YCard {
                Text("Kimi 文件解析", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("上传后由 Kimi 抽取文字（目前免费），支持 PDF 和 Word。PDF 每批的文字会记在该批首页；Word 按标题切成小节。", style = MaterialTheme.typography.bodySmall, color = c.text2, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                UrlField("接口地址", ocr.kimiBaseUrl) { book.data = book.data.copy(ocr = ocr.copy(kimiBaseUrl = it)); state.saveAiBook() }
                Spacer(Modifier.height(8.dp))
                KeyField("Kimi API 密钥（留空则使用 Kimi 服务商的密钥）", if (ocr.kimiOwnKey) state.kimiKey() else "", "sk-...") { state.setKimiKey(it) }
                if (ocr.kimiOwnKey) TextButton({ state.setKimiKey("") }, Modifier.heightIn(min = 48.dp)) { Text("清除 Kimi 密钥，改用 Kimi 服务商的密钥", color = c.text2) }
                TextButton({ testing = "测试 Kimi 文件解析" to { state.testKimi() } }, Modifier.heightIn(min = 48.dp)) { Text("测试连接", color = c.text) }
                Caption("测试会传一个很小的文本文件，试完就删掉。")
            }
            OcrProvider.local -> YCard {
                Text("直接读取 PDF 自带的文字层，不花钱、不联网；扫描版 PDF 没有文字层，读不出内容，公式也可能变成普通字符。不支持 Word：上传的 Word 会提示切换到 DeepSeek OCR 或 Kimi。", style = MaterialTheme.typography.bodyMedium, color = c.text2)
            }
        }
        toast?.let { Caption(it, Modifier.padding(top = 6.dp)) }
        Spacer(Modifier.height(12.dp))
        YCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("每批页数", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                IconActionButton(Icons.Default.Clear, "减少 10 页", enabled = batch > 10) { book.setOcrBatchPages(batch - 10); state.saveAiBook() }
                Text(batch.toString(), fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 40.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                IconActionButton(Icons.Default.Add, "增加 10 页", enabled = batch < 200) { book.setOcrBatchPages(batch + 10); state.saveAiBook() }
            }
        }
        Spacer(Modifier.height(40.dp))
    }
    testing?.let { (t, run) -> ConnTestSheet(t, run) { testing = null } }
}

@Composable
private fun UrlField(label: String, value: String, onSave: (String) -> Unit) {
    val c = LocalYejian.current
    var url by remember(value) { mutableStateOf(value) }
    OutlinedTextField(url, { url = it }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        trailingIcon = { if (url.trim() != value) TextButton({ onSave(url.trim()) }) { Text("保存", color = c.text) } })
}
