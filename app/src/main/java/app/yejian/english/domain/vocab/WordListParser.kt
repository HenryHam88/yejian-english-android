package app.yejian.english.domain.vocab

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream

/** 编码识别：BOM → 严格 UTF-8 → GB18030。 */
object TextDecoding {
    fun decode(b: ByteArray): Pair<String, String> {
        if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) return String(b, 3, b.size - 3, Charsets.UTF_8) to "UTF-8 BOM"
        if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16LE) to "UTF-16LE"
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16BE) to "UTF-16BE"
        return try { Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString() to "UTF-8" }
        catch (e: CharacterCodingException) { String(b, Charset.forName("GB18030")) to "GB18030" }
    }
}

/** .xlsx 读取（第一张表，含共享字符串），纯本地。 */
object XlsxReader {
    fun rows(bytes: ByteArray): List<List<String>> {
        val files = HashMap<String, String>()
        ZipInputStream(bytes.inputStream()).use { z -> generateSequence { z.nextEntry }.forEach { e -> if (e.name == "xl/sharedStrings.xml" || e.name.matches(Regex("xl/worksheets/sheet1\\.xml"))) files[e.name] = z.readBytes().toString(Charsets.UTF_8) } }
        val shared = Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(files["xl/sharedStrings.xml"].orEmpty())
            .map { si -> Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).findAll(si.groupValues[1]).joinToString("") { it.groupValues[1] }.xmlUnescape() }.toList()
        val sheet = files["xl/worksheets/sheet1.xml"] ?: return emptyList()
        return Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(sheet).map { row ->
            val cells = sortedMapOf<Int, String>()
            Regex("<c r=\"([A-Z]+)\\d+\"([^>]*?)(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL).findAll(row.groupValues[1]).forEach { c ->
                val col = c.groupValues[1].fold(0) { a, ch -> a * 26 + (ch - 'A' + 1) } - 1
                val attrs = c.groupValues[2]; val inner = c.groupValues[3]
                val v = Regex("<v>(.*?)</v>").find(inner)?.groupValues?.get(1)
                val text = when {
                    attrs.contains("t=\"s\"") -> v?.toIntOrNull()?.let { shared.getOrNull(it) }
                    attrs.contains("t=\"inlineStr\"") -> Regex("<t[^>]*>(.*?)</t>").find(inner)?.groupValues?.get(1)?.xmlUnescape()
                    else -> v
                }.orEmpty()
                cells[col] = text
            }
            val max = cells.keys.maxOrNull() ?: -1
            (0..max).map { cells[it].orEmpty() }
        }.toList()
    }
    private fun String.xmlUnescape() = replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}

enum class Field { WORD, POS, ZH, EXAMPLE, TAGS, NOTE, IGNORE }
enum class RowOutcome { NEW, MERGE, CONFLICT, SKIP, FAIL }
data class ParsedRow(val line: Int, val raw: String, val entry: BankEntry?, val outcome: RowOutcome, val reason: String = "")
data class ParsePreview(val rows: List<ParsedRow>, val delimiter: String, val hasHeader: Boolean, val columns: List<Field>, val encoding: String = "") {
    fun count(o: RowOutcome) = rows.count { it.outcome == o }
    val summary get() = "新增 ${count(RowOutcome.NEW)} · 合并 ${count(RowOutcome.MERGE)} · 冲突 ${count(RowOutcome.CONFLICT)} · 跳过 ${count(RowOutcome.SKIP)} · 失败 ${count(RowOutcome.FAIL)}"
    /** 格式混排、规则无法可靠解析时建议“让 AI 识别”。 */
    val suggestAi get() = rows.isNotEmpty() && count(RowOutcome.FAIL).toDouble() / rows.size > 0.3
}

/** 规则解析（不付费发 AI）：自动识别分隔符/表头/列，保留多词短语。 */
object WordListParser {
    private val posRe = Regex("^(n|v|vt|vi|adj|adv|prep|conj|pron|det|num|int|aux|phr v|phr|abbr|a)\\.?(/[a-z]+\\.?)*$", RegexOption.IGNORE_CASE)
    private val enWord = Regex("^[A-Za-z][A-Za-z'’\\-]*( [A-Za-z][A-Za-z'’\\-]*){0,5}$")
    private val cjk = Regex("[\\u4e00-\\u9fff]")
    private val headerWords = setOf("word", "english", "单词", "词条", "词汇", "pos", "词性", "meaning", "中文", "释义", "example", "例句", "tags", "标签", "note", "备注")

    fun splitCsvLine(line: String, d: Char): List<String> {
        val out = mutableListOf<String>(); val sb = StringBuilder(); var q = false; var i = 0
        while (i < line.length) { val c = line[i]
            when { c == '"' && q && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> q = !q
                c == d && !q -> { out += sb.toString().trim(); sb.clear() }
                else -> sb.append(c) }; i++ }
        out += sb.toString().trim(); return out
    }

    fun detectDelimiter(lines: List<String>): String {
        val cands = listOf("\t", ",", ";", "|")
        val best = cands.maxByOrNull { d -> lines.take(20).count { it.contains(d) } * 10 - lines.take(20).map { l -> l.split(d).size }.distinct().size }
        return if (best != null && lines.take(20).count { it.contains(best) } >= (lines.take(20).size + 1) / 2) best else "space"
    }

    fun rowsFromText(text: String): Pair<List<List<String>>, String> {
        val lines = text.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
        val d = detectDelimiter(lines)
        val rows = lines.map { l -> when (d) {
            "space" -> splitLoose(l)
            "\t" -> l.split('\t').map { it.trim() }
            else -> splitCsvLine(l, d[0])
        } }
        return rows to d
    }

    /** 一行一词（无分隔符）：英文词组 + 可选词性 + 中文义，保留 rule out 等多词短语。 */
    fun splitLoose(l: String): List<String> {
        val toks = l.trim().replace(Regex("^\\d+[.、)]\\s*"), "").split(Regex("\\s+")).filter { it.isNotEmpty() && it !in setOf("-", "—", ":", "：") }
        val word = mutableListOf<String>(); var i = 0
        while (i < toks.size && Regex("^[A-Za-z][A-Za-z'’\\-]*$").matches(toks[i]) && !posRe.matches(toks[i])) { word += toks[i]; i++ }
        if (word.isEmpty()) return listOf(l.trim())
        val pos = if (i < toks.size && posRe.matches(toks[i])) toks[i++] else ""
        return listOf(word.joinToString(" "), pos, toks.drop(i).joinToString(" "))
    }

    fun inferColumns(rows: List<List<String>>): Pair<List<Field>, Boolean> {
        val first = rows.firstOrNull().orEmpty()
        val header = first.isNotEmpty() && first.count { it.trim().lowercase() in headerWords } >= 1
        val body = if (header) rows.drop(1) else rows
        val n = rows.maxOfOrNull { it.size } ?: 0
        val used = HashSet<Field>()
        val cols = (0 until n).map { c ->
            if (header) headerField(first.getOrNull(c).orEmpty())?.let { if (used.add(it)) return@map it }
            val vals = body.mapNotNull { it.getOrNull(c)?.trim() }.filter { it.isNotEmpty() }
            fun frac(p: (String) -> Boolean) = if (vals.isEmpty()) 0.0 else vals.count(p).toDouble() / vals.size
            val f = when {
                Field.WORD !in used && frac { enWord.matches(it) && it.split(' ').size <= 4 } > 0.6 -> Field.WORD
                Field.POS !in used && frac { posRe.matches(it) } > 0.6 -> Field.POS
                Field.ZH !in used && frac { cjk.containsMatchIn(it) } > 0.6 -> Field.ZH
                Field.EXAMPLE !in used && frac { it.split(' ').size >= 4 && it.any { ch -> ch.isLetter() } } > 0.6 -> Field.EXAMPLE
                Field.TAGS !in used && frac { it.length <= 12 } > 0.6 -> Field.TAGS
                else -> Field.NOTE.takeIf { it !in used } ?: Field.IGNORE
            }
            used += f; f
        }
        return cols to header
    }
    private fun headerField(h: String) = when (h.trim().lowercase()) {
        "word", "english", "单词", "词条", "词汇" -> Field.WORD; "pos", "词性" -> Field.POS; "meaning", "中文", "释义" -> Field.ZH
        "example", "例句" -> Field.EXAMPLE; "tags", "标签" -> Field.TAGS; "note", "备注" -> Field.NOTE; else -> null }

    fun preview(rows: List<List<String>>, delimiter: String, existing: List<BankEntry>, columns: List<Field>? = null, encoding: String = ""): ParsePreview {
        val (inferred, header) = inferColumns(rows)
        val cols = columns ?: inferred
        val body = if (header) rows.drop(1) else rows
        val seen = HashMap<String, BankEntry>()
        val out = body.mapIndexed { i, r ->
            val line = i + 1 + if (header) 1 else 0
            fun get(f: Field) = cols.indexOf(f).takeIf { it >= 0 }?.let { r.getOrNull(it)?.trim() }.orEmpty()
            val word = get(Field.WORD)
            val raw = r.joinToString(" | ")
            when {
                word.isEmpty() -> ParsedRow(line, raw, null, RowOutcome.FAIL, "未找到英文词项")
                !enWord.matches(word) -> ParsedRow(line, raw, null, RowOutcome.FAIL, "词项含非英文字符：$word")
                else -> {
                    val e = BankEntry(word.lowercase().replace(Regex("\\s+"), " "), normPos(get(Field.POS)), get(Field.ZH), get(Field.EXAMPLE),
                        get(Field.TAGS).split(Regex("[,;，；/ ]")).filter { it.isNotBlank() }, get(Field.NOTE),
                        needsReview = if (get(Field.ZH).isEmpty()) setOf("zh") else emptySet())
                    val dupInFile = seen[e.headword + "|" + e.pos]
                    val old = existing.firstOrNull { it.headword == e.headword && it.pos == e.pos }
                    seen[e.headword + "|" + e.pos] = e
                    when {
                        dupInFile != null && dupInFile.zh == e.zh -> ParsedRow(line, raw, e, RowOutcome.SKIP, "文件内重复")
                        old != null && (old.zh == e.zh || e.zh.isEmpty()) -> ParsedRow(line, raw, e, RowOutcome.MERGE, "已存在，合并补充字段")
                        old != null -> ParsedRow(line, raw, e, RowOutcome.CONFLICT, "已存在不同释义：${old.zh}")
                        else -> ParsedRow(line, raw, e, RowOutcome.NEW)
                    }
                }
            }
        }
        return ParsePreview(out, delimiter, header, cols, encoding)
    }
    private fun normPos(p: String) = p.lowercase().trimEnd('.').let { when (it) { "vt", "vi" -> "v"; "a" -> "adj"; "phr" -> "phr v"; else -> it } }
}

enum class ConflictChoice { KEEP_OLD, USE_NEW, KEEP_BOTH }
data class ImportBatch(val id: String, val bankId: String, val added: List<BankEntry>, val merged: List<Pair<BankEntry, BankEntry>>, val failedLines: List<ParsedRow>)

/** AI 识别补全：只填空字段并标注来源，不覆盖用户原注；不确定字段留空待核对。 */
data class AiFill(val headword: String, val pos: String?, val zh: String?, val confident: Boolean)
object AiMerge {
    fun apply(e: BankEntry, f: AiFill): BankEntry {
        var r = e; val filled = e.aiFilled.toMutableSet(); val review = e.needsReview.toMutableSet()
        if (r.pos.isEmpty() && f.pos != null) { r = r.copy(pos = f.pos); filled += "pos" }
        if (r.zh.isEmpty()) { if (f.zh != null && f.confident) { r = r.copy(zh = f.zh); filled += "zh"; review -= "zh" } else review += "zh" }
        return r.copy(aiFilled = filled, needsReview = review)
    }
}

/** 入库 ≠ 制卡 ≠ 掌握：只修改词库成员，不触碰复习进度。 */
class PersonalBankImporter(private val registry: BankRegistry) {
    private val batches = LinkedHashMap<String, ImportBatch>()
    fun commit(batchId: String, bankId: String, p: ParsePreview, conflicts: Map<Int, ConflictChoice> = emptyMap()): ImportBatch {
        batches[batchId]?.let { return it }
        val bank = registry.banks.getOrPut(bankId) { WordBank(bankId, bankId, "用户导入", "1", BankStatus.PERSONAL) }
        val added = mutableListOf<BankEntry>(); val merged = mutableListOf<Pair<BankEntry, BankEntry>>()
        for (r in p.rows) { val e = r.entry ?: continue
            when (r.outcome) {
                RowOutcome.NEW -> { bank.entries += e; added += e }
                RowOutcome.MERGE -> { val i = bank.entries.indexOfFirst { it.headword == e.headword && it.pos == e.pos }
                    val old = bank.entries[i]; val m = old.copy(example = old.example.ifEmpty { e.example }, tags = (old.tags + e.tags).distinct(), note = old.note.ifEmpty { e.note }, zh = old.zh.ifEmpty { e.zh })
                    bank.entries[i] = m; merged += old to m }
                RowOutcome.CONFLICT -> when (conflicts[r.line] ?: ConflictChoice.KEEP_OLD) {
                    ConflictChoice.KEEP_BOTH -> { bank.entries += e; added += e }
                    ConflictChoice.USE_NEW -> { val i = bank.entries.indexOfFirst { it.headword == e.headword && it.pos == e.pos }; val old = bank.entries[i]; bank.entries[i] = e.copy(note = old.note.ifEmpty { e.note }); merged += old to bank.entries[i] }
                    ConflictChoice.KEEP_OLD -> {}
                }
                else -> {}
            } }
        return ImportBatch(batchId, bankId, added, merged, p.rows.filter { it.outcome == RowOutcome.FAIL }).also { batches[batchId] = it }
    }
    fun undo(batchId: String) { val b = batches.remove(batchId) ?: return; val bank = registry.banks[b.bankId] ?: return
        b.added.forEach { bank.entries.remove(it) }
        b.merged.forEach { (old, new) -> val i = bank.entries.indexOf(new); if (i >= 0) bank.entries[i] = old } }
    fun errorReport(b: ImportBatch): String = "行号,原文,原因\n" + b.failedLines.joinToString("\n") { "${it.line},\"${it.raw.replace("\"", "\"\"")}\",${it.reason}" }
}
