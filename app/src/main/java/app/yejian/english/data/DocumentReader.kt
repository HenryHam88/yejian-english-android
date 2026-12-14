package app.yejian.english.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.yejian.english.domain.importer.SourcePage
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** 导入大小上限（中22）：超限明确报错，不全量读爆内存。 */
object ImportLimits {
    const val MAX_IMPORT_BYTES = 100L * 1024 * 1024
    const val MAX_PDF_PAGES = 2000
    const val MAX_ZIP_ENTRIES = 2000
    const val MAX_ZIP_TOTAL_BYTES = 200L * 1024 * 1024
    const val MAX_ZIP_ENTRY_BYTES = 50L * 1024 * 1024

    /** 流式限量读：超过 [maxBytes] 立即抛错（不先全量读入再判断）。 */
    fun readLimited(input: InputStream, maxBytes: Long = MAX_IMPORT_BYTES, what: String = "文件"): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) throw IllegalStateException("$what 过大（超过 ${maxBytes / 1024 / 1024} MB 上限），已拒绝导入")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /**
     * zip 限量解压（中22，给 docx/xlsx 导入路径用）：条目数/单条/解压总量三重上限，防 zip 炸弹；
     * 只返回 [wanted] 命中的条目（null=全部）。domain/importer 的解压点应改用本方法（该文件不在本批范围）。
     */
    fun readZipEntriesLimited(bytes: ByteArray, wanted: ((String) -> Boolean)? = null,
                              maxEntries: Int = MAX_ZIP_ENTRIES,
                              maxTotalBytes: Long = MAX_ZIP_TOTAL_BYTES,
                              maxEntryBytes: Long = MAX_ZIP_ENTRY_BYTES): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var entries = 0
        var total = 0L
        ZipInputStream(bytes.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                entries++
                if (entries > maxEntries) throw IllegalStateException("压缩包条目过多（超过 $maxEntries），已拒绝导入")
                if (e.isDirectory || (wanted != null && !wanted(e.name))) { z.closeEntry(); continue }
                val data = readLimited(z, maxEntryBytes, "压缩包内文件 ${e.name}")
                total += data.size
                if (total > maxTotalBytes) throw IllegalStateException("压缩包解压后过大（超过 ${maxTotalBytes / 1024 / 1024} MB），已拒绝导入")
                out[e.name] = data
                z.closeEntry()
            }
        }
        return out
    }
}

/** 本地文档读取：PDF 文字层逐页提取（不上传）；扫描页仅在用户选择后渲染为图像供 OCR。 */
class DocumentReader(private val ctx: Context) {
    init { cleanupStaleTempFiles() }

    /** 流式限量读（中22）：默认上限 100MB，超限抛 IllegalStateException 并说明。 */
    fun readBytes(uri: Uri, maxBytes: Long = ImportLimits.MAX_IMPORT_BYTES): ByteArray =
        (ctx.contentResolver.openInputStream(uri) ?: throw IllegalStateException("无法打开所选文件"))
            .use { ImportLimits.readLimited(it, maxBytes) }

    fun displayName(uri: Uri): String = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME); if (c.moveToFirst() && i >= 0) c.getString(i) else null } ?: uri.lastPathSegment.orEmpty()

    fun pdfPages(bytes: ByteArray): List<SourcePage> {
        if (bytes.size > ImportLimits.MAX_IMPORT_BYTES) throw IllegalStateException("PDF 过大（超过 ${ImportLimits.MAX_IMPORT_BYTES / 1024 / 1024} MB 上限），已拒绝导入")
        PDFBoxResourceLoader.init(ctx)
        PDDocument.load(bytes).use { doc ->
            if (doc.numberOfPages > ImportLimits.MAX_PDF_PAGES)
                throw IllegalStateException("PDF 页数过多（${doc.numberOfPages} 页，上限 ${ImportLimits.MAX_PDF_PAGES} 页），请拆分后导入")
            val stripper = PDFTextStripper()
            return (1..doc.numberOfPages).map { p -> stripper.startPage = p; stripper.endPage = p; SourcePage(p, stripper.getText(doc).trim()) }
        }
    }

    // —— OCR 渲染临时文件缓存（轻微项）：同一份 PDF 只写一份临时文件，多页复用，不再每页重写整份 ——
    @Volatile private var cachedTemp: Pair<String, File>? = null

    @Synchronized
    private fun tempFileFor(bytes: ByteArray): File {
        val key = bytes.size.toString() + ":" + bytes.contentHashCode()
        cachedTemp?.let { (k, f) -> if (k == key && f.exists() && f.length() == bytes.size.toLong()) return f }
        clearTempCacheLocked()
        val f = File.createTempFile("ocr-", ".pdf", ctx.cacheDir)
        f.writeBytes(bytes)
        cachedTemp = key to f
        return f
    }

    private fun clearTempCacheLocked() {
        cachedTemp?.second?.let { runCatching { it.delete() } }
        cachedTemp = null
    }

    /** 清理渲染临时文件（导入流程结束/取消时调用）；进程被杀残留的由下次构造时清理。 */
    @Synchronized fun clearTempCache() = clearTempCacheLocked()

    private fun cleanupStaleTempFiles() {
        runCatching {
            ctx.cacheDir.listFiles { f -> f.name.startsWith("ocr") && f.name.endsWith(".pdf") }
                ?.forEach { if (System.currentTimeMillis() - it.lastModified() > 60 * 60 * 1000L) it.delete() }
        }
    }

    /** 渲染单页为 PNG（只用于用户选中的扫描页）。位图边长封顶防 OOM。 */
    fun renderPage(bytes: ByteArray, userPage: Int): ByteArray {
        val f = tempFileFor(bytes)
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                if (userPage < 1 || userPage > r.pageCount) throw IllegalArgumentException("页码超出范围：$userPage / ${r.pageCount}")
                r.openPage(userPage - 1).use { pg ->
                    val maxDim = 3000
                    val scale = minOf(2.0, maxDim.toDouble() / maxOf(pg.width, pg.height).coerceAtLeast(1))
                    val w = (pg.width * scale).toInt().coerceAtLeast(1)
                    val h = (pg.height * scale).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    try {
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
                    } finally { bmp.recycle() }
                }
            }
        }
    }
}
