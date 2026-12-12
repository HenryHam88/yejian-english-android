package app.yejian.english.stage2

import app.yejian.english.ai.fake.FakeOcrService
import app.yejian.english.ai.ocr.*
import app.yejian.english.domain.article.*
import app.yejian.english.domain.importer.*
import app.yejian.english.domain.text.SentenceSplitter
import kotlinx.coroutines.test.runTest
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ImportTest {
    private val longText = "This page has a proper text layer with plenty of readable English words so that it is classified as text by the checker today."
    private val pages = listOf(SourcePage(1, longText), SourcePage(2, ""), SourcePage(3, "\uFFFD\uFFFD\uFFFD ab"), SourcePage(4, longText))

    @Test fun classifyAndOrder() {
        assertEquals(listOf(PageKind.TEXT, PageKind.SCANNED, PageKind.SCANNED, PageKind.TEXT), pages.map { it.kind })
        assertTrue(PageQuality.checkOrder(listOf(SourcePage(1, "a"), SourcePage(3, "b"))).any { it.contains("缺页") })
        assertTrue(PageQuality.checkOrder(listOf(SourcePage(2, "a"), SourcePage(1, "b"))).contains("页序错乱"))
    }
    @Test fun ocrOnlySelectedScannedPagesWithDisclosure() {
        val plan = OcrPlanner.plan(pages, setOf(1, 2), "DeepSeek OCR", "https://api/tools/ocr", canExtractPages = true)!!
        assertEquals(listOf(2), plan.pages) // 文字层页 1 不上传，未选中的扫描页 3 不上传
        assertFalse(plan.disclosure.wholeFile); assertTrue(plan.disclosure.message.contains("第 2 页"))
        assertNull(OcrPlanner.plan(pages, setOf(2), "x", "y", canExtractPages = false))
        assertTrue(OcrPlanner.plan(pages, setOf(2), "x", "y", canExtractPages = false, userAllowsWholeFile = true)!!.disclosure.wholeFile)
    }
    @Test fun mergeByOriginalPageNoDup() {
        val merged = OcrPlanner.merge(pages, mapOf(2 to "OCR two", 1 to "SHOULD NOT REPLACE"))
        assertEquals(listOf(1, 2, 3, 4), merged.map { it.first })
        assertEquals(longText, merged[0].second); assertEquals("OCR two", merged[1].second)
        assertEquals(1, merged.count { it.second == longText && it.first == 1 })
    }
    @Test fun twoColumnOrder() {
        val b = listOf(TextBlock("R1", 1, 0f), TextBlock("L2", 0, 10f), TextBlock("L1", 0, 0f))
        assertEquals("L1\nL2\nR1", ColumnOrder.reorder(b)); assertEquals("R1\nL1\nL2", ColumnOrder.reorder(b, rightFirst = true))
    }
    @Test fun ocrResponseLeadingWhitespaceZeroBasedIndex() {
        val r = OcrResponseParser.parse("\n\n  {\"pages\":[{\"index\":1,\"text\":\"B\"},{\"index\":0,\"text\":\"A\"}]}", listOf(5, 9, 12))
        assertEquals(listOf(5, 9), r.pages.map { it.userPage }); assertEquals(listOf("A", "B"), r.pages.map { it.text })
        assertEquals(listOf(12), r.missingUserPages)
        assertTrue(r.issues.any { it.contains("页序") }); assertTrue(r.issues.any { it.contains("页数") })
    }
    @Test fun deepSeekMultipartProtocol() {
        val svc = DeepSeekOcrService("https://api.deepseek.com/", { "sk-x" })
        val req = svc.buildRequest(OcrUpload("p2.png", "image/png", byteArrayOf(1, 2, 3), listOf(2)), OcrPurpose.RICH_LAYOUT)
        assertEquals("https://api.deepseek.com/v1/tools/ocr", req.url.toString()); assertEquals("POST", req.method)
        val body = req.body as okhttp3.MultipartBody
        assertEquals("multipart", body.type.type); assertEquals("form-data", body.type.subtype)
        val buf = Buffer(); body.writeTo(buf); val s = buf.readUtf8()
        assertTrue(s.contains("name=\"file\"; filename=\"p2.png\"")); assertTrue(s.contains("name=\"purpose\"")); assertTrue(s.contains("rich_layout_recognition"))
        assertFalse(s.contains("model")); assertFalse(s.contains("prompt")); assertFalse(s.contains("sk-x"))
        assertEquals(2, body.size)
    }
    @Test fun fakeOcrFailedPagesRetryOnly() = runTest {
        val ocr = FakeOcrService(failPages = mutableSetOf(3))
        val r1 = ocr.recognize(OcrUpload("x.pdf", "application/pdf", byteArrayOf(), listOf(2, 3)), OcrPurpose.TEXT)
        assertEquals(listOf(3), r1.missingUserPages)
        val s = ProofreadSession(listOf(ProofPage(2, "", "", PageStatus.PENDING), ProofPage(3, "", "", PageStatus.PENDING)))
        s.applyRetry(mapOf(2 to r1.pages.first { it.userPage == 2 }.text, 3 to null))
        assertEquals(listOf(3), s.failedPages())
        ocr.failPages.clear()
        val r2 = ocr.recognize(OcrUpload("x.pdf", "application/pdf", byteArrayOf(), s.failedPages()), OcrPurpose.TEXT)
        assertEquals(listOf(3), ocr.uploads.last().userPages) // 只重试失败页
        s.applyRetry(r2.pages.associate { it.userPage to it.text })
        assertTrue(s.failedPages().isEmpty())
    }
    @Test fun proofreadFixesAndManualPreserved() {
        val s = ProofreadSession(listOf(
            ProofPage(1, "", "Journal of Things 1\nThe experi-\nment was a suc-\ncess and the team\nPage 1", PageStatus.OK),
            ProofPage(2, "", "Journal of Things 2\ncontinued into the night.\nRepeated line.\nRepeated line.\nPage 2", PageStatus.OK),
            ProofPage(3, "", "", PageStatus.FAILED)))
        s.removeHeadersFooters()
        val paras = s.assemble()
        assertEquals(1, paras.size, paras.toString())
        assertTrue(paras[0].startsWith("The experiment was a success and the team continued into the night."))
        assertFalse(paras[0].contains("Journal")); assertFalse(paras[0].contains("Page 1"))
        assertEquals(1, Regex("Repeated line").findAll(paras[0]).count())
        s.edit(3, "Manual fix page three.")
        val diffs = s.applyRetry(mapOf(1 to "OVERWRITE", 3 to "OCR page three"))
        assertEquals(1, diffs.size); assertEquals("Manual fix page three.", s.pages[3]!!.effective)
        assertFalse(s.pages[1]!!.effective.contains("OVERWRITE"))
        assertNotNull(s.commitOnce()); assertNull(s.commitOnce()) // 重试不重复入库
    }
    private fun docx(xml: String): ByteArray { val bo = ByteArrayOutputStream(); ZipOutputStream(bo).use { z -> z.putNextEntry(ZipEntry("word/document.xml")); z.write(xml.toByteArray()); z.closeEntry() }; return bo.toByteArray() }
    @Test fun docxParagraphsHeadingsLists() {
        val xml = """<w:document><w:body><w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Pay Talks</w:t></w:r></w:p>
            <w:p><w:r><w:t xml:space="preserve">Talks broke down </w:t></w:r><w:r><w:t>&amp; resumed.</w:t></w:r></w:p>
            <w:p><w:pPr><w:numPr><w:ilvl w:val="1"/></w:numPr></w:pPr><w:r><w:t>rule out</w:t></w:r></w:p><w:p/></w:body></w:document>"""
        val r = DocxParser.parse(docx(xml), "a.docx") as DocParseResult.Ok
        assertEquals(listOf(BlockType.HEADING, BlockType.PARAGRAPH, BlockType.LIST_ITEM), r.blocks.map { it.type })
        assertEquals("Talks broke down & resumed.", r.blocks[1].text); assertEquals(1, r.blocks[2].level)
    }
    @Test fun legacyDocAndEmptyDocsNeverCreateEmptyArticle() {
        assertTrue(DocxParser.parse(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0, 0, 0, 0, 0), "old.doc") is DocParseResult.NeedsCloud)
        assertTrue(DocxParser.parse(docx("<w:document><w:body><w:p/></w:body></w:document>"), "img.docx") is DocParseResult.Failed)
        assertTrue(DocxParser.parse("garbage".toByteArray(), "x.docx") is DocParseResult.Failed)
    }
    @Test fun batchProgressCancelResume() = runTest {
        val bp = BatchProgress(10, 3); var calls = 0
        bp.run { r -> calls++; if (calls == 2) { bp.cancel(); false } else true }
        assertEquals(listOf(0..2), bp.ranges(BatchProgress.St.DONE)); assertEquals(listOf(3..5), bp.ranges(BatchProgress.St.FAILED)); assertEquals(listOf(6..9), bp.ranges(BatchProgress.St.PENDING))
        assertEquals(listOf(0, 1, 2), bp.confirmedReadable())
        bp.run { true }; assertEquals(listOf(0..9), bp.ranges(BatchProgress.St.DONE))
    }
    @Test fun duplicateImportDetected() {
        val f = DuplicateDetector.fingerprint(listOf("Hello  World."))
        assertEquals("a1", DuplicateDetector.find(mapOf("a1" to f), listOf("hello world.")))
        assertNull(DuplicateDetector.find(mapOf("a1" to f), listOf("Other.")))
    }
    @Test fun a04SplitAndEditAfterMergeKeepsTrace() {
        assertEquals(1, SentenceSplitter.split("Dr. Lee said pay rose 3.5% this year.").size)
        var a = ArticleFactory.create("a", "t", listOf("The talks broke down. Neither side ruled out another meeting."), false, 0)
        val (s1, s2) = a.current.segments
        val cardAnchor = SpanAnchor(s2.id, 0, 7, 1)
        a = ArticleEditor.merge(a, s1.id, s2.id)
        a = ArticleEditor.editText(a, s1.id, a.current.segments[0].text.replace("talks", "negotiations"))
        val m = ArticleEditor.remap(a, cardAnchor, "Neither")!!
        assertEquals("Neither", a.current.segment(m.segmentId)!!.text.substring(m.start, m.end))
        assertEquals(4, a.versions.size.let { it + 1 }) // v1 + merge + edit = 3 versions
        assertNotNull(a.versions.first { it.versionNo == 1 }.segment(s2.id)) // 旧版本仍可追溯
    }
}
