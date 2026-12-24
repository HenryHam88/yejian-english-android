package app.yejian.english.domain.importer

import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** 页类型：文字层 / 扫描 / 混合。userPage 从 1 开始（与 OCR 0 基索引分离）。 */
enum class PageKind { TEXT, SCANNED, MIXED, EMPTY }

data class TextBlock(val text: String, val column: Int = 0, val y: Float = 0f)

data class SourcePage(val userPage: Int, val text: String, val imageAvailable: Boolean = true, val blocks: List<TextBlock> = emptyList()) {
    val kind: PageKind get() = PageQuality.classify(this)
}

object PageQuality {
    /** 文本质量 0..1：可读字母/中文占比。 */
    fun score(t: String): Double {
        val s = t.filterNot { it.isWhitespace() }
        if (s.isEmpty()) return 0.0
        val good = s.count { it.isLetterOrDigit() || it in ".,;:!?'\"()-%’“”" }
        val garbled = s.count { it == '\uFFFD' || it.code in 0xE000..0xF8FF }
        return (good - garbled * 3).coerceAtLeast(0).toDouble() / s.length
    }
    fun classify(p: SourcePage): PageKind {
        val words = p.text.split(Regex("\\s+")).count { it.length > 1 }
        val cjk = p.text.count { it in '\u4e00'..'\u9fff' }
        val effectiveWords = words + cjk / 2
        return when {
            p.text.isBlank() && !p.imageAvailable -> PageKind.EMPTY
            p.text.isBlank() -> PageKind.SCANNED
            score(p.text) < 0.7 -> PageKind.SCANNED
            effectiveWords < 15 && p.imageAvailable -> PageKind.MIXED
            else -> PageKind.TEXT
        }
    }
    /** 页序检查：页码缺失/重复。 */
    fun checkOrder(pages: List<SourcePage>): List<String> {
        val issues = mutableListOf<String>()
        val nums = pages.map { it.userPage }
        if (nums != nums.sorted()) issues += "页序错乱"
        val dup = nums.groupBy { it }.filter { it.value.size > 1 }.keys
        if (dup.isNotEmpty()) issues += "重复页 $dup"
        if (nums.isNotEmpty()) { val missing = (nums.min()..nums.max()).filter { it !in nums }; if (missing.isNotEmpty()) issues += "缺页 $missing" }
        return issues
    }
}

/** 双栏阅读顺序：按 (栏, y) 重排，可由用户指定先右后左。 */
object ColumnOrder {
    fun reorder(blocks: List<TextBlock>, rightFirst: Boolean = false): String =
        blocks.sortedWith(compareBy<TextBlock>({ if (rightFirst) -it.column else it.column }, { it.y })).joinToString("\n") { it.text }
}

/** 云端识别前的告知内容。 */
data class CloudDisclosure(val service: String, val endpoint: String, val pages: List<Int>, val wholeFile: Boolean, val estimatedCost: String) {
    val message get() = "将发送到 $service（$endpoint）：" + (if (wholeFile) "整份文件" else "第 ${pages.joinToString("、")} 页的页面图像") + "，可能产生费用：$estimatedCost"
}

data class OcrPlan(val pages: List<Int>, val disclosure: CloudDisclosure)

object OcrPlanner {
    /** 只把用户选中的扫描/混合页送 OCR；文字层页永不上传。无法截取单页时要求用户显式选择整份发送。 */
    fun plan(pages: List<SourcePage>, userSelected: Set<Int>, service: String, endpoint: String, canExtractPages: Boolean, userAllowsWholeFile: Boolean = false): OcrPlan? {
        val eligible = pages.filter { it.userPage in userSelected && it.kind in setOf(PageKind.SCANNED, PageKind.MIXED) }.map { it.userPage }
        if (eligible.isEmpty()) return null
        if (!canExtractPages && !userAllowsWholeFile) return null
        return OcrPlan(eligible, CloudDisclosure(service, endpoint, eligible, !canExtractPages, "约 ${eligible.size} 页 × 服务方单价"))
    }

    /** 把 OCR 结果按原页插回：已有文字层的 TEXT 页不被覆盖、也不重复拼接。 */
    fun merge(pages: List<SourcePage>, ocr: Map<Int, String>): List<Pair<Int, String>> = pages.sortedBy { it.userPage }.map { p ->
        val o = ocr[p.userPage]
        p.userPage to when {
            o == null -> p.text
            p.kind == PageKind.TEXT -> p.text
            else -> o.trim()
        }
    }
}

/** Word .docx 本地解析：段落/标题/列表。旧版 .doc 不在本地解析。 */
enum class BlockType { HEADING, PARAGRAPH, LIST_ITEM }
data class DocBlock(val type: BlockType, val text: String, val level: Int = 0)

sealed interface DocParseResult {
    data class Ok(val blocks: List<DocBlock>) : DocParseResult
    data class NeedsCloud(val reason: String, val disclosure: String) : DocParseResult
    data class Failed(val reason: String) : DocParseResult
}

object DocxParser {
    fun parse(bytes: ByteArray, fileName: String): DocParseResult {
        val lower = fileName.lowercase()
        if (lower.endsWith(".doc") || (bytes.size > 8 && bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte()))
            return DocParseResult.NeedsCloud("旧版 .doc 格式无法在本机解析", "可在电脑上另存为 .docx 后导入；或经你确认后将整份 .doc 文件发送至所配置的文档解析服务")
        val xml = runCatching {
            ZipInputStream(bytes.inputStream()).use { z ->
                generateSequence { z.nextEntry }.firstOrNull { it.name == "word/document.xml" }?.let { z.readBytes().toString(Charsets.UTF_8) }
            }
        }.getOrNull() ?: return DocParseResult.Failed("不是有效的 .docx 文件")
        val blocks = Regex("<w:p[ >].*?</w:p>|<w:p/>", RegexOption.DOT_MATCHES_ALL).findAll(xml).mapNotNull { m ->
            val p = m.value
            val text = Regex("<w:t(?: [^>]*)?>(.*?)</w:t>|<w:tab/>|<w:br/>", RegexOption.DOT_MATCHES_ALL).findAll(p)
                .joinToString("") { t -> if (t.value.startsWith("<w:t")) unescape(t.groupValues[1]) else " " }.trim()
            if (text.isEmpty()) return@mapNotNull null
            val style = Regex("<w:pStyle w:val=\"([^\"]+)\"").find(p)?.groupValues?.get(1).orEmpty()
            val heading = Regex("(?i)heading\\s*(\\d)|^title$").find(style)
            when {
                heading != null -> DocBlock(BlockType.HEADING, text, heading.groupValues[1].toIntOrNull() ?: 1)
                p.contains("<w:numPr>") || style.contains("List", true) -> DocBlock(BlockType.LIST_ITEM, text, Regex("<w:ilvl w:val=\"(\\d+)\"").find(p)?.groupValues?.get(1)?.toInt() ?: 0)
                else -> DocBlock(BlockType.PARAGRAPH, text)
            }
        }.toList()
        if (blocks.isEmpty()) return DocParseResult.Failed("文档中没有可识别的文字（可能是图片型文档）：不会生成空文章")
        return DocParseResult.Ok(blocks)
    }
    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
    fun toParagraphs(blocks: List<DocBlock>): List<String> = blocks.map { if (it.type == BlockType.LIST_ITEM) "• " + it.text else it.text }
}

/** 对照校对：页眉页脚、行尾断词、跨页断句、重复行、错序修正；手工修改保留；只重试失败页。 */
enum class PageStatus { PENDING, OK, FAILED, EDITED }
data class ProofPage(val userPage: Int, val original: String, val recognized: String, val status: PageStatus, val manual: String? = null) {
    val effective get() = manual ?: recognized
}

data class RetryDiff(val userPage: Int, val manualText: String, val newRecognized: String)

class ProofreadSession(pages: List<ProofPage>) {
    val pages = pages.associateBy { it.userPage }.toSortedMap()
    private val committedHashes = HashSet<String>()

    fun edit(page: Int, text: String) { pages[page] = pages[page]!!.copy(manual = text, status = PageStatus.EDITED) }

    fun removeHeadersFooters() {
        val firstLines = pages.values.mapNotNull { it.effective.lines().firstOrNull()?.trim() }.groupingBy { normalizeNum(it) }.eachCount()
        val lastLines = pages.values.mapNotNull { it.effective.lines().lastOrNull()?.trim() }.groupingBy { normalizeNum(it) }.eachCount()
        val n = pages.size
        for ((k, p) in pages.toMap()) {
            if (p.manual != null) continue
            var lines = p.recognized.lines()
            if (n >= 2 && lines.isNotEmpty() && (firstLines[normalizeNum(lines.first().trim())] ?: 0) >= 2) lines = lines.drop(1)
            if (n >= 2 && lines.isNotEmpty() && (lastLines[normalizeNum(lines.last().trim())] ?: 0) >= 2) lines = lines.dropLast(1)
            pages[k] = p.copy(recognized = lines.joinToString("\n"))
        }
    }
    private fun normalizeNum(s: String) = s.replace(Regex("\\d+"), "#")

    fun failedPages() = pages.values.filter { it.status == PageStatus.FAILED }.map { it.userPage }

    /** 再次识别前展示与人工改动的差异；成功页与人工页不被覆盖。 */
    fun applyRetry(results: Map<Int, String?>): List<RetryDiff> {
        val diffs = mutableListOf<RetryDiff>()
        for ((page, text) in results) {
            val p = pages[page] ?: continue
            if (p.status == PageStatus.OK) continue
            if (p.manual != null) { if (text != null) diffs += RetryDiff(page, p.manual, text); continue }
            pages[page] = if (text == null) p.copy(status = PageStatus.FAILED) else p.copy(recognized = text, status = PageStatus.OK)
        }
        return diffs
    }

    /** 合成全文：行尾断词连接、行内换行合并、跨页断句连接、去重复行。 */
    fun assemble(): List<String> {
        val raw = pages.values.filter { it.status != PageStatus.FAILED && it.status != PageStatus.PENDING }.joinToString("\n") { it.effective.trim() }
        val dedup = raw.lines().fold(mutableListOf<String>()) { acc, l -> if (acc.isEmpty() || acc.last().trim() != l.trim() || l.isBlank()) acc += l; acc }
        val text = dedup.joinToString("\n")
            .replace(Regex("([A-Za-z])-\\n([a-z])"), "$1$2")
        // 段落仅以空行分隔；单换行（含跨页）合并为空格，修复跨页断句
        return text.split(Regex("\\n\\s*\\n")).map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }
    }

    /** 重试/重复提交不重复入库：同内容只提交一次。 */
    fun commitOnce(): List<String>? { val paras = assemble(); val h = Hashing.sha256(paras.joinToString("\n")); return if (committedHashes.add(h)) paras else null }
}

object Hashing { fun sha256(s: String): String = sha256(s.toByteArray()); fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) } }

/** 长文分批：完成/失败/未处理区间，可取消/恢复，可先读已确认部分。 */
class BatchProgress(val total: Int, val batchSize: Int) {
    enum class St { PENDING, DONE, FAILED }
    private val st = Array(total) { St.PENDING }
    var cancelled = false; private set
    fun batches(): List<IntRange> = (0 until total step batchSize).map { it until minOf(total, it + batchSize) }
    suspend fun run(worker: suspend (IntRange) -> Boolean) {
        cancelled = false
        for (b in batches()) {
            if (cancelled) return
            if (b.all { st[it] == St.DONE }) continue
            val ok = runCatching { worker(b) }.getOrDefault(false)
            b.forEach { st[it] = if (ok) St.DONE else St.FAILED }
        }
    }
    fun cancel() { cancelled = true }
    fun ranges(s: St): List<IntRange> { val out = mutableListOf<IntRange>(); var i = 0
        while (i < total) { if (st[i] == s) { val j = i; while (i < total && st[i] == s) i++; out += j until i } else i++ }; return out }
    fun confirmedReadable(): List<Int> = (0 until total).filter { st[it] == St.DONE }
}

/** 重复导入检测。 */
enum class DuplicateChoice { CONTINUE_EXISTING, UPDATE_NEW_VERSION, SAVE_AS_NEW }
object DuplicateDetector {
    fun fingerprint(paragraphs: List<String>) = Hashing.sha256(paragraphs.joinToString("\n") { it.lowercase().replace(Regex("\\s+"), " ").trim() })
    fun find(existing: Map<String, String>, paragraphs: List<String>): String? { val f = fingerprint(paragraphs); return existing.entries.firstOrNull { it.value == f }?.key }
}
