package app.yejian.english.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import java.io.ByteArrayOutputStream

/** 能力测试的本地样例：白底红色三角形 PNG；两页 PDF（BLUE HARBOR 17 / GREEN HILL 29）。 */
object TestAssets {
    val redTrianglePngBase64: String by lazy {
        val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888); val cv = Canvas(bmp); cv.drawColor(Color.WHITE)
        cv.drawPath(Path().apply { moveTo(128f, 30f); lineTo(226f, 220f); lineTo(30f, 220f); close() }, Paint().apply { color = Color.RED; isAntiAlias = true })
        val out = ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }
    fun ocrPdf(): ByteArray {
        val doc = android.graphics.pdf.PdfDocument()
        listOf("BLUE HARBOR 17", "GREEN HILL 29").forEachIndexed { i, t ->
            val page = doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
            page.canvas.drawText(t, 80f, 200f, Paint().apply { color = Color.BLACK; textSize = 40f; isFakeBoldText = true }); doc.finishPage(page) }
        return ByteArrayOutputStream().also { doc.writeTo(it); doc.close() }.toByteArray()
    }
}
