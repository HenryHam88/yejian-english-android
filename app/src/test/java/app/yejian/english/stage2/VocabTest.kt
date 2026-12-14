package app.yejian.english.stage2

import app.yejian.english.domain.cards.TestPoint
import app.yejian.english.domain.vocab.*
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class VocabTest {
    @Test fun examBanksAreLabelledDemo() {
        val r = BankRegistry.withDemoExams()
        assertEquals(listOf("CET-4", "CET-6", "TEM-4", "TEM-8"), r.banks.values.map { it.name })
        assertTrue(r.banks.values.all { it.status == BankStatus.DEMO_SAMPLE && it.status.zh.contains("演示样本") && it.source.contains("非官方") })
        assertTrue(r.examTags("address").containsAll(listOf("CET-4", "CET-6", "TEM-8")))
    }
    @Test fun searchFilterAndSharedProgress() {
        val r = BankRegistry.withDemoExams()
        val learned = setOf(TestPoint("address", "v", "address.v.deal"))
        val st = { p: TestPoint -> if (p in learned) LearnState.LEARNING else LearnState.NOT_IN_CARDS }
        assertEquals(1, r.search("cet6", "addr", LearnState.LEARNING, st).size)
        assertEquals(1, r.search("tem8", "", LearnState.LEARNING, st).size) // 跨库共享同一考点进度
        assertEquals(0, r.search("cet4", "address", LearnState.LEARNING, st).size) // 名词义不混入
    }
    @Test fun pasteKeepsMultiwordAndDetectsColumns() {
        val (rows, d) = WordListParser.rowsFromText("rule out v. 排除\nbreak down 破裂\n3. pay rise n. 加薪\n排除这个")
        assertEquals("space", d)
        val p = WordListParser.preview(rows, d, emptyList())
        assertEquals(listOf("rule out", "break down", "pay rise"), p.rows.mapNotNull { it.entry?.headword })
        assertEquals("v", p.rows[0].entry!!.pos); assertEquals("排除", p.rows[0].entry!!.zh)
        assertEquals(1, p.count(RowOutcome.FAIL))
    }
    @Test fun csvWithHeaderQuotesAndConflicts() {
        val text = "Word,POS,Meaning,Example\n\"rule out\",phr v,排除,\"They ruled out a strike, at last.\"\naddress,n,地址,\naddress,n,地址,\n,v,空,"
        val (rows, d) = WordListParser.rowsFromText(text)
        assertEquals(",", d)
        val existing = listOf(BankEntry("address", "n", "演讲"))
        val p = WordListParser.preview(rows, d, existing)
        assertTrue(p.hasHeader)
        assertEquals("They ruled out a strike, at last.", p.rows[0].entry!!.example)
        assertEquals(listOf(RowOutcome.NEW, RowOutcome.CONFLICT, RowOutcome.SKIP, RowOutcome.FAIL), p.rows.map { it.outcome })
        assertTrue(p.summary.contains("新增 1"))
    }
    @Test fun tsvAndEncoding() {
        val gbk = "rule out\t排除\nneither\t两者都不".toByteArray(charset("GB18030"))
        val (text, enc) = TextDecoding.decode(gbk); assertEquals("GB18030", enc)
        val (rows, d) = WordListParser.rowsFromText(text); assertEquals("\t", d)
        assertEquals(listOf(Field.WORD, Field.ZH), WordListParser.inferColumns(rows).first)
        assertEquals("UTF-8 BOM", TextDecoding.decode(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 'a'.code.toByte())).second)
    }
    @Test fun xlsx() {
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            z.putNextEntry(ZipEntry("xl/sharedStrings.xml")); z.write("<sst><si><t>word</t></si><si><t>meaning</t></si><si><t>rule out</t></si><si><t>排除</t></si></sst>".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml")); z.write("<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c></row><row r=\"2\"><c r=\"A2\" t=\"s\"><v>2</v></c><c r=\"B2\" t=\"s\"><v>3</v></c></row></sheetData></worksheet>".toByteArray()); z.closeEntry()
        }
        val rows = XlsxReader.rows(bo.toByteArray())
        assertEquals(listOf(listOf("word", "meaning"), listOf("rule out", "排除")), rows)
        assertEquals("rule out", WordListParser.preview(rows, "xlsx", emptyList()).rows.single().entry!!.headword)
    }
    @Test fun commitRetryFailedUndoAndReimportKeepsProgress() {
        val r = BankRegistry(); val imp = PersonalBankImporter(r)
        val (rows, d) = WordListParser.rowsFromText("rule out\t排除\n排除错行\t?\nneither\t两者都不")
        val p = WordListParser.preview(rows, d, emptyList())
        val b = imp.commit("b1", "mine", p)
        assertEquals(2, r.banks["mine"]!!.entries.size); assertEquals(1, b.failedLines.size)
        assertTrue(imp.errorReport(b).contains("未找到英文词项") || imp.errorReport(b).contains("非英文"))
        assertSame(b, imp.commit("b1", "mine", p))
        // 只重试失败行（用户改正后）
        val fixed = WordListParser.preview(listOf(listOf("pay rise", "加薪")), "\t", r.banks["mine"]!!.entries, columns = listOf(Field.WORD, Field.ZH))
        imp.commit("b1-retry", "mine", fixed); assertEquals(3, r.banks["mine"]!!.entries.size)
        // 重复导入：合并不重置（进度按 TestPoint 存在别处，不受词库导入影响）
        val again = WordListParser.preview(rows, d, r.banks["mine"]!!.entries)
        assertEquals(2, again.count(RowOutcome.MERGE))
        imp.commit("b2", "mine", again); assertEquals(3, r.banks["mine"]!!.entries.size)
        imp.undo("b1-retry"); assertEquals(2, r.banks["mine"]!!.entries.size)
    }
    @Test fun aiFillDoesNotOverwrite() {
        val e = BankEntry("rule out", "", "", note = "我的笔记")
        val f = AiMerge.apply(e, AiFill("rule out", "phr v", "排除", confident = true))
        assertEquals("phr v", f.pos); assertEquals("排除", f.zh); assertEquals(setOf("pos", "zh"), f.aiFilled); assertEquals("我的笔记", f.note)
        val g = AiMerge.apply(BankEntry("x", "n", "原义"), AiFill("x", "v", "新义", true)); assertEquals("原义", g.zh); assertEquals("n", g.pos)
        val h = AiMerge.apply(BankEntry("y"), AiFill("y", null, "猜", confident = false)); assertEquals("", h.zh); assertTrue("zh" in h.needsReview)
        val (rows, _) = WordListParser.rowsFromText("@@@ ### !!!\n??? ***\nfoo bar baz qux quux corge grault")
        assertTrue(WordListParser.preview(rows, "space", emptyList()).suggestAi)
    }

    @Test fun xlsxMultiSheetAndColumnCap() {
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            z.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            z.write("<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>alpha</t></is></c><c r=\"ZZZZ1\" t=\"inlineStr\"><is><t>evil</t></is></c></row></sheetData></worksheet>".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("xl/worksheets/sheet2.xml"))
            z.write("<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>beta</t></is></c></row></sheetData></worksheet>".toByteArray()); z.closeEntry()
        }
        val sheets = XlsxReader.sheets(bo.toByteArray())
        assertEquals(2, sheets.size) // 多 sheet 全读，不再只读 sheet1
        assertEquals(listOf(listOf("alpha")), sheets[0]) // 超列上限的 ZZZZ 列被跳过，不溢出
        assertEquals(listOf(listOf("alpha"), listOf("beta")), XlsxReader.rows(bo.toByteArray()))
        assertThrows(IllegalArgumentException::class.java) { XlsxReader.rows(ByteArray(XlsxReader.MAX_BYTES + 1)) }
    }
    @Test fun sameWordDifferentSenseConflictAndPolicy() {
        val (rows, d) = WordListParser.rowsFromText("address\tn\t地址\naddress\tn\t演讲\naddress\tv\t处理")
        val p = WordListParser.preview(rows, d, emptyList())
        assertEquals(listOf(RowOutcome.NEW, RowOutcome.CONFLICT, RowOutcome.NEW), p.rows.map { it.outcome })
        assertEquals(listOf(2), p.conflictLines)
        val r = BankRegistry(); val imp = PersonalBankImporter(r)
        val b = imp.commit("b1", "mine", p) // 默认保留旧义但报数，不静默丢弃
        assertEquals(1, b.conflictsKeptOld); assertTrue(b.summary.contains("冲突保留旧义 1"))
        assertEquals(2, r.banks["mine"]!!.entries.size)
        // 策略 API：KEEP_BOTH 时同词不同义共存
        val r2 = BankRegistry(); val imp2 = PersonalBankImporter(r2)
        imp2.commit("b1", "mine", p, defaultPolicy = ConflictPolicy.KEEP_BOTH)
        assertEquals(3, r2.banks["mine"]!!.entries.size)
    }
    @Test fun wordListSizeCaps() {
        assertThrows(IllegalArgumentException::class.java) {
            WordListParser.rowsFromText("a".repeat(WordListParser.MAX_TEXT_CHARS + 1))
        }
        val many = (1..WordListParser.MAX_ROWS + 5).map { listOf("word$it", "义") }
        val p = WordListParser.preview(many, "\t", emptyList(), columns = listOf(Field.WORD, Field.ZH))
        assertTrue(p.truncated); assertEquals(WordListParser.MAX_ROWS, p.rows.size)
    }
}
