package app.yejian.english.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream

/** 配图的压缩与解码（只在后台线程调用）。 */
object GameImageCodec {
    /** 存盘前：缩到 320px 以内、转 WebP（每张大约 10–30KB）。 */
    fun transcode(raw: ByteArray, max: Int = 320): ByteArray {
        val bmp = decodeScaled(raw, max) ?: throw IllegalStateException("图片格式不支持")
        val out = ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        val fmt = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        bmp.compress(fmt, 82, out); bmp.recycle()
        return out.toByteArray()
    }
    /** 开局前：从缓存读出、缩到卡片尺寸、解码成 ImageBitmap（玩的时候不再读文件）。 */
    fun decodeForCard(bytes: ByteArray, sizePx: Int): ImageBitmap? = decodeScaled(bytes, sizePx)?.asImageBitmap()

    fun decodeBitmap(bytes: ByteArray, sizePx: Int): Bitmap? = decodeScaled(bytes, sizePx)

    private fun decodeScaled(raw: ByteArray, max: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1; while (o.outWidth / (sample * 2) >= max && o.outHeight / (sample * 2) >= max) sample *= 2
        val b = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val side = minOf(b.width, b.height)
        val sq = if (b.width != b.height) Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side).also { if (it !== b) b.recycle() } else b
        if (sq.width <= max) return sq
        return Bitmap.createScaledBitmap(sq, max, max, true).also { if (it !== sq) sq.recycle() }
    }
}
