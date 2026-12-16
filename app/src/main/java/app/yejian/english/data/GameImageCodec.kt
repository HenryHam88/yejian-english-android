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
    /**
     * v1.0.20 配图包「压缩（推荐）」：长边缩到 512px 以内、WebP 质量 80（只作用于导出的副本）。
     * 本来就是不超过 512px 的 WebP（App 存的图都是 320px WebP）就原样用，不再二次压缩、不放大。
     */
    fun compressForPack(raw: ByteArray, max: Int = 512, quality: Int = 80): ByteArray {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) throw IllegalStateException("图片格式不支持")
        val isWebp = raw.size > 12 && raw[8] == 'W'.code.toByte() && raw[9] == 'E'.code.toByte() && raw[10] == 'B'.code.toByte() && raw[11] == 'P'.code.toByte()
        if (isWebp && maxOf(o.outWidth, o.outHeight) <= max) return raw
        var sample = 1; while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= max) sample *= 2
        val b = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: throw IllegalStateException("图片格式不支持")
        val long = maxOf(b.width, b.height)
        val s = if (long > max) Bitmap.createScaledBitmap(b, (b.width * max.toFloat() / long).toInt().coerceAtLeast(1), (b.height * max.toFloat() / long).toInt().coerceAtLeast(1), true).also { if (it !== b) b.recycle() } else b
        val out = ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        val fmt = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        s.compress(fmt, quality, out); s.recycle()
        return out.toByteArray()
    }
    /** 图片宽高（不解码像素）。 */
    fun dims(raw: ByteArray): IntArray { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(raw, 0, raw.size, o); return intArrayOf(o.outWidth.coerceAtLeast(0), o.outHeight.coerceAtLeast(0)) }

    /** 开局前：从缓存读出、缩到卡片尺寸、解码成 ImageBitmap（玩的时候不再读文件）。 */
    fun decodeForCard(bytes: ByteArray, sizePx: Int): ImageBitmap? = decodeScaled(bytes, sizePx)?.asImageBitmap()

    fun decodeBitmap(bytes: ByteArray, sizePx: Int): Bitmap? = decodeScaled(bytes, sizePx)

    /** 解码次数（测试用：玩的过程中不应再解码任何图片）。 */
    val decodes = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * v1.0.19 开局前（后台线程）：解码 → 缩到正好卡片尺寸 → 把圆角直接烤进位图（玩的时候不再 clipPath）→ prepareToDraw() 提前上传到 GPU。
     * 这样图片卡出现的那一帧只是一次 drawBitmap，不解码、不缩放、不裁剪。
     */
    fun decodeCard(bytes: ByteArray, sizePx: Int, radiusPx: Float): Bitmap? = decodeScaled(bytes, sizePx)?.let { bakeCard(it, sizePx, radiusPx) }

    /** 把任意位图做成 sizePx×sizePx、带圆角（角外透明）的卡片图，并 prepareToDraw()。src 会被回收（除非就是返回值）。 */
    fun bakeCard(src: Bitmap, sizePx: Int, radiusPx: Float): Bitmap {
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
        p.shader = android.graphics.BitmapShader(src, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply {
            setLocalMatrix(android.graphics.Matrix().apply { setScale(sizePx.toFloat() / src.width, sizePx.toFloat() / src.height) }) }
        c.drawRoundRect(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), radiusPx, radiusPx, p)
        if (src !== out) src.recycle()
        out.prepareToDraw()
        return out
    }

    private fun decodeScaled(raw: ByteArray, max: Int): Bitmap? {
        decodes.incrementAndGet()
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
