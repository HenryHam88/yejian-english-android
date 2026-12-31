package app.yejian.english

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest

data class BackdropPhoto(
    val id: String,
    val title: String,
    val copyright: String = "",
    val file: File? = null,
    val localKey: String = "",
    val mime: String = "image/jpeg",
) {
    val localRes: Int get() = LocalBackdrops.find(localKey)?.res ?: 0
}

object LocalBackdrops {
    data class Entry(val key: String, val res: Int, val title: String) {
        fun photo() = BackdropPhoto("local-$key", title, "页间内置图片", localKey = key, mime = "image/webp")
    }

    // Resolve resources lazily so pure parsing code does not need Android resources.
    val all: List<Entry> by lazy {
        listOf(
            Entry("paper_hero_daily", R.drawable.paper_hero_daily, "阳光下的书桌、书页与咖啡"),
            Entry("paper_coast", R.drawable.paper_coast, "日落时分的海岸"),
            Entry("paper_city", R.drawable.paper_city, "亚麻布上的旧书"),
            Entry("paper_clock", R.drawable.paper_clock, "手冲咖啡与橘子"),
            Entry("paper_kyoto", R.drawable.paper_kyoto, "阳光照进咖啡馆门口"),
            Entry("paper_study", R.drawable.paper_study, "钢笔、笔记本与眼镜"),
        )
    }

    fun find(key: String): Entry? = if (key.isBlank()) null else all.firstOrNull { it.key == key }

    fun photo(index: Int): BackdropPhoto = all[Math.floorMod(index, all.size)].photo()
}

internal fun writeBackdropFile(dest: File, bytes: ByteArray) {
    dest.parentFile?.mkdirs()
    val tmp = File.createTempFile(dest.name, ".writing", dest.parentFile)
    try {
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(dest)) throw IOException("无法保存图片文件")
    } finally {
        if (tmp.exists()) tmp.delete()
    }
}

internal fun backdropHash(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }.take(32)

/** 收藏图片独立保存在 filesDir，不受每日缓存清理影响。 */
class FavoriteBackdropStore(
    private val dir: File,
    private val readLocal: (BackdropPhoto) -> ByteArray,
) {
    private val indexFile = File(dir, "index.json")
    private val _favorites = MutableStateFlow<List<BackdropPhoto>>(emptyList())
    val favorites: StateFlow<List<BackdropPhoto>> = _favorites.asStateFlow()
    private var loaded = false

    @Synchronized
    fun list(): List<BackdropPhoto> {
        ensureLoaded()
        return _favorites.value
    }

    private fun ensureLoaded() {
        if (loaded) return
        if (indexFile.isFile) {
            val arr = Json.parseToJsonElement(indexFile.readText()).jsonArray
            val restored = arr.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull.orEmpty()
                val name = s("file")
                if (name.isBlank() || name != File(name).name) return@mapNotNull null
                val f = File(dir, name)
                if (!f.isFile || f.length() == 0L || s("id").isBlank()) null
                else BackdropPhoto(s("id"), s("title"), s("copyright"), f, s("localKey"), s("mime").ifBlank { "image/jpeg" })
            }.distinctBy { it.id }
            _favorites.value = restored
        }
        loaded = true
    }

    fun bytesOf(photo: BackdropPhoto): ByteArray {
        val favorite = list().firstOrNull { it.id == photo.id }?.file
        val source = photo.file?.takeIf { it.isFile && it.length() > 0L }
            ?: favorite?.takeIf { it.isFile && it.length() > 0L }
        val bytes = when {
            source != null -> source.readBytes()
            photo.localKey.isNotBlank() -> readLocal(photo)
            else -> throw IOException("图片已失效，请重新选择图片")
        }
        if (bytes.isEmpty()) throw IOException("图片内容为空")
        return bytes
    }

    @Synchronized
    fun add(photo: BackdropPhoto): Boolean {
        val current = list()
        if (current.any { it.id == photo.id }) return false
        val bytes = bytesOf(photo)
        val ext = if (photo.mime == "image/webp") "webp" else "jpg"
        val dest = File(dir, backdropHash(photo.id) + "." + ext)
        writeBackdropFile(dest, bytes)
        val saved = photo.copy(file = dest)
        val next = listOf(saved) + current
        try {
            save(next)
        } catch (e: Exception) {
            dest.delete()
            throw e
        }
        _favorites.value = next
        return true
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val current = list()
        val target = current.firstOrNull { it.id == id } ?: return false
        val next = current.filterNot { it.id == id }
        save(next)
        _favorites.value = next
        target.file?.delete()
        return true
    }

    @Synchronized
    fun toggle(photo: BackdropPhoto): Boolean {
        return if (list().any { it.id == photo.id }) {
            remove(photo.id)
            false
        } else {
            add(photo)
            true
        }
    }

    private fun save(items: List<BackdropPhoto>) {
        val json = buildJsonArray {
            items.forEach { p ->
                add(buildJsonObject {
                    put("id", p.id)
                    put("file", p.file?.name.orEmpty())
                    put("title", p.title)
                    put("copyright", p.copyright)
                    put("localKey", p.localKey)
                    put("mime", p.mime)
                })
            }
        }
        writeBackdropFile(indexFile, json.toString().toByteArray(Charsets.UTF_8))
    }
}

internal object BackdropImages {
    fun localBytes(context: Context, photo: BackdropPhoto): ByteArray {
        val res = photo.localRes
        if (res == 0) throw IOException("找不到内置图片")
        // The bundled assets are WebP. Copy the original resource bytes to preserve quality.
        val original = context.resources.openRawResource(res).use { it.readBytes() }
        if (original.isNotEmpty()) return original
        val bitmap = BitmapFactory.decodeResource(context.resources, res) ?: throw IOException("无法读取内置图片")
        return try {
            ByteArrayOutputStream().use {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) throw IOException("无法保存内置图片")
                it.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    fun decode(file: File, maxDim: Int): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return decodeWith(bounds, maxDim) { BitmapFactory.decodeFile(file.absolutePath, it) }
    }

    fun decodeResource(context: Context, res: Int, maxDim: Int): ImageBitmap? {
        if (res == 0) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true; inScaled = false }
        BitmapFactory.decodeResource(context.resources, res, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return decodeWith(bounds, maxDim) { it.inScaled = false; BitmapFactory.decodeResource(context.resources, res, it) }
    }

    private inline fun decodeWith(bounds: BitmapFactory.Options, maxDim: Int, decode: (BitmapFactory.Options) -> Bitmap?): ImageBitmap? {
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = decode(opts) ?: return null
        val size = maxOf(bitmap.width, bitmap.height)
        if (size <= maxDim) return bitmap.asImageBitmap()
        val ratio = maxDim.toFloat() / size
        val scaled = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
        if (scaled !== bitmap) bitmap.recycle()
        return scaled.asImageBitmap()
    }

    fun saveToGallery(context: Context, photo: BackdropPhoto, bytes: ByteArray) {
        val resolver = context.contentResolver
        val ext = when (photo.mime) {
            "image/webp" -> "webp"
            "image/png" -> "png"
            else -> "jpg"
        }
        val name = "页间_" + System.currentTimeMillis() + "_" + backdropHash(photo.id).take(6) + "." + ext
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, photo.mime)
            put(MediaStore.Images.Media.TITLE, photo.title)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/页间")
            values.put(MediaStore.Images.Media.IS_PENDING, 1)
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法在相册中创建图片")
            try {
                val out = resolver.openOutputStream(uri) ?: throw IOException("无法写入相册")
                out.use { it.write(bytes) }
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                if (resolver.update(uri, done, null, null) < 1) throw IOException("无法完成相册保存")
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "页间")
            if (!folder.isDirectory && !folder.mkdirs()) throw IOException("无法创建相册目录")
            val dest = File(folder, name)
            try {
                dest.writeBytes(bytes)
                android.media.MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(photo.mime), null)
            } catch (e: Exception) {
                dest.delete()
                throw e
            }
        }
    }
}
