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

/** 本地文档读取：PDF 文字层逐页提取（不上传）；扫描页仅在用户选择后渲染为图像供 OCR。 */
class DocumentReader(private val ctx: Context) {
    fun readBytes(uri: Uri): ByteArray = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
    fun displayName(uri: Uri): String = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME); if (c.moveToFirst() && i >= 0) c.getString(i) else null } ?: uri.lastPathSegment.orEmpty()

    fun pdfPages(bytes: ByteArray): List<SourcePage> {
        PDFBoxResourceLoader.init(ctx)
        PDDocument.load(bytes).use { doc ->
            val stripper = PDFTextStripper()
            return (1..doc.numberOfPages).map { p -> stripper.startPage = p; stripper.endPage = p; SourcePage(p, stripper.getText(doc).trim()) }
        }
    }

    /** 渲染单页为 PNG（只用于用户选中的扫描页）。 */
    fun renderPage(bytes: ByteArray, userPage: Int): ByteArray {
        val f = File.createTempFile("ocr", ".pdf", ctx.cacheDir); f.writeBytes(bytes)
        try {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd -> PdfRenderer(pfd).use { r -> r.openPage(userPage - 1).use { pg ->
                val bmp = Bitmap.createBitmap(pg.width * 2, pg.height * 2, Bitmap.Config.ARGB_8888); bmp.eraseColor(android.graphics.Color.WHITE)
                pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            } } }
        } finally { f.delete() }
    }
}
