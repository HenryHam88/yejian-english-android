package app.yejian.english.ai.pack

import app.yejian.english.ai.CachedImage
import app.yejian.english.ai.ImageCache
import app.yejian.english.domain.game.GameWord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val DAY = 24L * 3600 * 1000

/** 回收站里的一张图（换下来 / 删掉的），保留 7 天，可以恢复。 */
@Serializable
data class RecycledImage(val id: String, val image: CachedImage, val at: Long, val reason: String = "")

class ImageRecycle(val dir: File, val keepMs: Long = 7 * DAY) {
    private fun img(id: String) = File(dir, id + ".img")
    private fun meta(id: String) = File(dir, id + ".json")
    @Synchronized fun add(c: CachedImage, src: File, reason: String, now: Long = System.currentTimeMillis()): RecycledImage? {
        if (!src.exists()) return null
        dir.mkdirs()
        val id = now.toString(36) + "-" + ImagePack.sha256((c.key + now + System.nanoTime()).toByteArray()).take(10)
        src.copyTo(img(id), overwrite = true)
        val r = RecycledImage(id, c, now, reason)
        meta(id).writeText(ImagePack.json.encodeToString(RecycledImage.serializer(), r))
        return r
    }
    /** 全部（新的在前）；顺便清掉超过 7 天的。 */
    @Synchronized fun list(now: Long = System.currentTimeMillis()): List<RecycledImage> {
        purge(now)
        return (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).mapNotNull { f ->
            runCatching { ImagePack.json.decodeFromString(RecycledImage.serializer(), f.readText()) }.getOrNull()?.takeIf { img(it.id).exists() }
        }.sortedByDescending { it.at }
    }
    @Synchronized fun purge(now: Long = System.currentTimeMillis()): Int {
        var n = 0
        (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).forEach { f ->
            val r = runCatching { ImagePack.json.decodeFromString(RecycledImage.serializer(), f.readText()) }.getOrNull()
            if (r == null || now - r.at > keepMs) { f.delete(); img(f.name.removeSuffix(".json")).delete(); n++ }
        }
        return n
    }
    fun bytes(r: RecycledImage): ByteArray? = img(r.id).takeIf { it.exists() }?.readBytes()
    fun daysLeft(r: RecycledImage, now: Long = System.currentTimeMillis()): Int = (((r.at + keepMs) - now + DAY - 1) / DAY).toInt().coerceAtLeast(0)
    @Synchronized fun delete(r: RecycledImage) { img(r.id).delete(); meta(r.id).delete() }
    /** 恢复：放回原来的 key；那里现在有图的话，现在的图也先放进回收站（什么都不会丢）。 */
    @Synchronized fun restore(r: RecycledImage, cache: ImageCache, now: Long = System.currentTimeMillis()): Boolean {
        val data = bytes(r) ?: return false
        val c = r.image
        cache.get(c.key)?.let { cur -> add(cur, cache.file(cur.key), "恢复时换下", now) ?: return false }
        cache.putStored(GameWord(c.word, c.zh, c.pos, c.example), data, now)
        delete(r)
        return true
    }
}

/** 「两张都留」时多出来的那张（备选图）。在单词配图页可以换成主图。 */
@Serializable
data class AltImage(val id: String, val key: String, val word: String, val zh: String, val pos: String = "", val at: Long = 0)

class ImageAlternates(val dir: File) {
    private fun img(id: String) = File(dir, id + ".img")
    private fun meta(id: String) = File(dir, id + ".json")
    @Synchronized fun add(key: String, w: GameWord, data: ByteArray, now: Long = System.currentTimeMillis()): AltImage {
        dir.mkdirs()
        val id = now.toString(36) + "-" + ImagePack.sha256(data).take(12)
        img(id).writeBytes(data)
        val a = AltImage(id, key, w.word, w.zh, w.pos, now)
        meta(id).writeText(ImagePack.json.encodeToString(AltImage.serializer(), a))
        return a
    }
    @Synchronized fun all(): List<AltImage> = (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).mapNotNull { f ->
        runCatching { ImagePack.json.decodeFromString(AltImage.serializer(), f.readText()) }.getOrNull()?.takeIf { img(it.id).exists() } }.sortedByDescending { it.at }
    fun of(key: String): List<AltImage> = all().filter { it.key == key }
    fun bytes(a: AltImage): ByteArray? = img(a.id).takeIf { it.exists() }?.readBytes()
    @Synchronized fun delete(a: AltImage) { img(a.id).delete(); meta(a.id).delete() }
}

/** 每个导出范围上次导出了哪些图（key → 图的时间），用来做「只导出上次导出后新增的」。 */
@Serializable
data class ExportMark(val at: Long = 0, val keys: Map<String, Long> = emptyMap())

class PackExportMarks(private val file: File) {
    private val ser = MapSerializer(String.serializer(), ExportMark.serializer())
    @Synchronized fun all(): Map<String, ExportMark> = runCatching { ImagePack.json.decodeFromString(ser, file.readText()) }.getOrDefault(emptyMap())
    fun get(scope: String): ExportMark? = all()[scope]
    /** 上次导出后新增 / 换过的图。 */
    fun newSince(scope: String, items: List<CachedImage>): List<CachedImage> { val m = get(scope) ?: return items; return items.filter { m.keys[it.key] != it.at } }
    @Synchronized fun record(scope: String, exported: Map<String, Long>, now: Long = System.currentTimeMillis()) {
        val cur = all().toMutableMap()
        val old = cur[scope]
        cur[scope] = ExportMark(now, (old?.keys.orEmpty()) + exported)
        file.parentFile?.mkdirs(); file.writeText(ImagePack.json.encodeToString(ser, cur))
    }
}

/**
 * 从链接下载配图包（如 GitHub Release 附件）：跟随跳转，边下边写进缓存，可取消；
 * 下到一半停了，下次同一个链接用 Range 接着下（服务器不支持就从头下）。
 */
class PackDownloader(private val client: OkHttpClient, private val dir: File, private val maxBytes: Long = 4L * 1024 * 1024 * 1024) {
    data class Progress(val bytes: Long, val total: Long, val resumed: Boolean)
    fun partial(url: String): Long = File(dir, base(url) + ".part").takeIf { it.exists() }?.length() ?: 0L
    private fun base(url: String) = ImagePack.sha256(url.trim().toByteArray()).take(24)

    suspend fun download(url: String, onProgress: (Progress) -> Unit = {}): File = withContext(Dispatchers.IO) {
        val u = url.trim()
        if (!(u.startsWith("https://", true) || u.startsWith("http://", true))) throw IOException("只支持 http / https 链接")
        dir.mkdirs()
        val part = File(dir, base(u) + ".part"); val done = File(dir, base(u) + ".zip")
        if (done.exists()) done.delete()
        val have = if (part.exists()) part.length() else 0L
        val req = Request.Builder().url(u).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        client.newCall(req).execute().use { r ->
            if (r.code == 416 && have > 0) { part.renameTo(done); return@withContext done }
            if (!r.isSuccessful) throw IOException("下载失败（HTTP " + r.code + "）")
            val append = have > 0 && r.code == 206
            val body = r.body
            val len = body.contentLength()
            val total = if (len >= 0) (if (append) have + len else len) else -1L
            if (total > maxBytes) throw IOException("文件过大")
            var got = if (append) have else 0L
            onProgress(Progress(got, total, append))
            FileOutputStream(part, append).use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024); var last = got
                    while (true) {
                        ensureActive()
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); got += n
                        if (got > maxBytes) throw IOException("文件过大")
                        if (got - last >= 256 * 1024) { last = got; onProgress(Progress(got, total, append)) }
                    }
                }
            }
            onProgress(Progress(got, total, append))
            if (total >= 0 && got != total) throw IOException("下载不完整，再点一次会接着下")
        }
        part.renameTo(done)
        done
    }
    companion object {
        val defaultClient: OkHttpClient by lazy { OkHttpClient.Builder().followRedirects(true).followSslRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
    }
}

/** 对比页的一对图：上面「现在的」，下面「新的」。 */
data class ComparePair(val current: CachedImage, val word: GameWord, val newBytes: () -> ByteArray?)

/** 一次对比：做完所有决定后 onDone 落实（在后台线程调用），返回结果说明。 */
class CompareSession(val title: String, val pairs: List<ComparePair>, val onDone: (Map<Int, Decision>) -> String) { val id = System.nanoTime() }

/** 配图包 / 回收站 / 备选图 / 对比的总入口（AppState 里一个实例）。 */
class ImagePacks(val cache: ImageCache, filesDir: File, cacheDir: File, val appVersion: String,
                 private val styleInfo: () -> Pair<String, String> = { "" to "" },
                 compress: (ByteArray) -> ByteArray = { it }, private val dims: (ByteArray) -> IntArray = { intArrayOf(0, 0) },
                 client: OkHttpClient? = null) {
    val recycle = ImageRecycle(File(filesDir, "game-images-recycle"))
    val alts = ImageAlternates(File(filesDir, "game-images-alt"))
    val marks = PackExportMarks(File(filesDir, "game-images-export.json"))
    val downloadDir = File(cacheDir, "pack-download")
    val importDir = File(cacheDir, "pack-import")
    val downloader by lazy { PackDownloader(client ?: PackDownloader.defaultClient, downloadDir) }
    val exporter = PackExporter(cache, compress, dims)
    val importer = PackImporter(cache, recycle, alts)
    /** 配图有变化（导入 / 换图 / 恢复）就 +1，单词配图页据此刷新。 */
    val version = MutableStateFlow(0)
    fun changed() { version.value++ }
    val compare = MutableStateFlow<CompareSession?>(null)
    val pendingImport = MutableStateFlow<ImportPreview?>(null)
    /** 导入完删掉缓存里的临时包文件（下载的 / 从文件复制来的）。 */
    fun cleanup(p: ImportPreview) { p.files.forEach { f -> if (f.absolutePath.startsWith(downloadDir.absolutePath) || f.absolutePath.startsWith(importDir.absolutePath)) f.delete() } }
    fun style(): Pair<String, String> = runCatching(styleInfo).getOrDefault("" to "")

    /** 对比页用：一组冲突 → 对比会话（新图从 zip 里按需读）。 */
    fun conflictSession(p: ImportPreview, onFinished: (ImportResult) -> Unit = {}): CompareSession =
        CompareSession("对比配图", p.conflicts.map { cf -> ComparePair(cf.current, cf.incoming.word) { PackReader.read(cf.incoming) } }) { dec ->
            val map = p.conflicts.mapIndexedNotNull { i, cf -> dec[i]?.let { cf.incoming.key to it } }.toMap()
            val r = importer.apply(p.copy(fresh = emptyList()), ConflictMode.COMPARE, map)
            changed(); onFinished(r); "对比完成：" + r.label
        }

    /** 单张换图（相册选的 / 重新生成的 / 备选图）：先对比再决定。 */
    fun singleSession(current: CachedImage, word: GameWord, data: ByteArray, reason: String, afterReplace: () -> Unit = {}): CompareSession =
        CompareSession("对比配图", listOf(ComparePair(current, word) { data })) { dec ->
            val d = dec[0] ?: Decision.KEEP
            val r = importer.applyOne(current, word, data, d, reason)
            if (r == Decision.REPLACE) afterReplace()
            changed()
            when (r) { Decision.REPLACE -> "已换成新的（旧图在回收站，7 天内可恢复）"; Decision.BOTH -> "两张都留：新图存为备选"; Decision.KEEP -> "保留现在的"; null -> "没换成" }
        }
}
