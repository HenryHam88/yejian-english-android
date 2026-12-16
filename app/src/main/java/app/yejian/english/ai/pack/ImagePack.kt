package app.yejian.english.ai.pack

import app.yejian.english.ai.CachedImage
import app.yejian.english.ai.ImageCache
import app.yejian.english.domain.game.GameWord
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * v1.0.20 配图包：一个 .zip = images/ 下的图片 + manifest.json（最后写入）。
 * 每个分卷都是独立完整的配图包（自己的 manifest 只列自己里面的图）。
 */
@Serializable
data class PackEntry(
    val word: String,
    val zh: String,
    /** App 里这张图的 key（v1.0.17 起：规范化单词 + "|" + 第一条中文义项）。导入时按 word + zh 重新算，以 App 当前规则为准。 */
    val key: String,
    val pos: String = "",
    val file: String,
    val sha256: String,
    val width: Int = 0,
    val height: Int = 0,
    val bytes: Long = 0,
)

@Serializable
data class PackManifest(
    val format: Int = ImagePack.FORMAT,
    val kind: String = ImagePack.KIND,
    /** 导出时的 App 版本。 */
    val app: String = "",
    val createdAt: Long = 0,
    /** webp512 / original */
    val quality: String = "",
    /** 画风提示词：内置 / 自定义名字。 */
    val style: String = "",
    /** 画风提示词版本（GAME_IMAGE_STYLE@v1 内置）。 */
    val promptId: String = "",
    /** 导出范围的说明（全部 / 词单名 / 选中的词）。 */
    val scope: String = "",
    /** 范围内一共多少个词（有图没图都算）。 */
    val totalInScope: Int = 0,
    /** 这个包里实际有几张（只导出有图的词）。 */
    val included: Int = 0,
    /** 是不是「只导出上次导出后新增的」增量包。 */
    val incremental: Boolean = false,
    /** 同一次导出的分卷共用一个 packId。 */
    val packId: String = "",
    val part: Int = 1,
    val entries: List<PackEntry> = emptyList(),
)

enum class PackQuality(val id: String, val zh: String) { COMPRESSED("webp512", "压缩（推荐）"), ORIGINAL("original", "原图") }

object ImagePack {
    const val FORMAT = 1
    const val KIND = "yejian-word-images"
    const val MANIFEST = "manifest.json"
    /** 单个分卷上限（1.9GB，FAT32 / 网盘 / GitHub 2GB 附件都放得下）。 */
    const val PART_LIMIT = 1_900_000_000L
    const val MAX_ENTRY = 16L * 1024 * 1024
    const val MAX_MANIFEST = 64L * 1024 * 1024
    const val MAX_ENTRIES = 200_000
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val SAFE = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,120}(/[A-Za-z0-9][A-Za-z0-9._-]{0,120})?$")
    /** 只认「images/xxx.webp」这种最多一层、只含字母数字 . _ - 的名字（拒绝 ../、绝对路径、反斜杠、盘符）。 */
    fun safeName(n: String): Boolean = SAFE.matches(n) && !n.contains("..")
    fun sha256(b: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(b))
    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val buf = ByteArray(64 * 1024); while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return hex(md.digest())
    }
    private fun hex(d: ByteArray) = d.joinToString("") { "%02x".format(it) }
    private fun at(b: ByteArray, i: Int, c: Char) = b[i] == c.code.toByte()
    /** 按文件头认图片格式（不是图片返回 null）。 */
    fun ext(b: ByteArray): String? = when {
        b.size >= 12 && at(b, 0, 'R') && at(b, 1, 'I') && at(b, 2, 'F') && at(b, 3, 'F') && at(b, 8, 'W') && at(b, 9, 'E') && at(b, 10, 'B') && at(b, 11, 'P') -> "webp"
        b.size >= 8 && b[0] == 0x89.toByte() && at(b, 1, 'P') && at(b, 2, 'N') && at(b, 3, 'G') -> "png"
        b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte() -> "jpg"
        else -> null
    }
    fun fileName(date: Long, part: Int = 1): String =
        "页间-配图包-" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(date)) + (if (part > 1) "-part" + part else "") + ".zip"
    /** 带上限的读：超过 max 立刻失败（不信 zip 里声明的大小，防压缩炸弹）。 */
    fun readCapped(i: InputStream, max: Long): ByteArray {
        val out = ByteArrayOutputStream(); val buf = ByteArray(32 * 1024); var total = 0L
        while (true) { val n = i.read(buf); if (n < 0) break; total += n; if (total > max) throw IOException("文件过大"); out.write(buf, 0, n) }
        return out.toByteArray()
    }
}

private class CountingStream(out: OutputStream) : FilterOutputStream(out) {
    var count = 0L; private set
    override fun write(b: Int) { out.write(b); count++ }
    override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
}

/**
 * 导出：一张一张读、写进 zip（不会同时把所有图放进内存），manifest 最后写。
 * 超过 partLimit 就收尾当前分卷、开下一个（每个分卷都是完整的包）。
 * compress 只作用于导出的副本，本机原图一个字节都不动。
 */
class PackExporter(private val cache: ImageCache, private val compress: (ByteArray) -> ByteArray, private val dims: (ByteArray) -> IntArray) {
    data class Meta(val app: String, val style: String = "", val promptId: String = "", val scope: String = "", val totalInScope: Int = 0, val incremental: Boolean = false)
    data class Result(val parts: Int, val included: Int, val bytes: Long, val imageBytes: Long, val exported: Map<String, Long>, val cancelled: Boolean, val failed: List<String>)

    fun export(items: List<CachedImage>, quality: PackQuality, meta: Meta, openPart: (Int) -> OutputStream, partLimit: Long = ImagePack.PART_LIMIT,
               now: Long = System.currentTimeMillis(), progress: (Int, Int) -> Unit = { _, _ -> }, cancelled: () -> Boolean = { false }): Result {
        val packId = ImagePack.sha256((now.toString() + "|" + meta.scope + "|" + items.size).toByteArray()).take(12)
        var part = 0
        var zip: ZipOutputStream? = null
        var counter: CountingStream? = null
        var entries = ArrayList<PackEntry>()
        var names = HashSet<String>()
        var manifestEst = 1024L
        val exported = HashMap<String, Long>(); val failed = ArrayList<String>()
        var total = 0L; var imageBytes = 0L; var done = 0
        fun finishPart() {
            val z = zip ?: return
            val m = PackManifest(app = meta.app, createdAt = now, quality = quality.id, style = meta.style, promptId = meta.promptId, scope = meta.scope,
                totalInScope = meta.totalInScope, included = entries.size, incremental = meta.incremental, packId = packId, part = part, entries = entries)
            z.putNextEntry(ZipEntry(ImagePack.MANIFEST).apply { time = now })
            z.write(ImagePack.json.encodeToString(PackManifest.serializer(), m).toByteArray())
            z.closeEntry(); z.finish(); z.close()
            total += counter!!.count
            zip = null; entries = ArrayList(); names = HashSet(); manifestEst = 1024L
        }
        fun openPart() { part++; val cs = CountingStream(BufferedOutputStream(openPart(part), 64 * 1024)); counter = cs; zip = ZipOutputStream(cs) }
        try {
            for (im in items) {
                if (cancelled()) { runCatching { zip?.close() }; zip = null; return Result(part, exported.size, total, imageBytes, exported, true, failed) }
                val raw = runCatching { cache.file(im.key).readBytes() }.getOrNull()
                val data = raw?.let { r -> if (quality == PackQuality.ORIGINAL) r else runCatching { compress(r) }.getOrElse { r } }
                val ext = data?.let { ImagePack.ext(it) }
                if (data == null || ext == null) { failed += im.word; done++; progress(done, items.size); continue }
                val sha = ImagePack.sha256(data)
                val wh = runCatching { dims(data) }.getOrElse { intArrayOf(0, 0) }
                val entryCost = data.size + 160L + 2 * im.key.length
                if (zip == null) openPart()
                else if (entries.isNotEmpty() && counter!!.count + entryCost + manifestEst + 300 > partLimit) { finishPart(); openPart() }
                var name = "images/" + sha.take(24) + "." + ext; var n = 2
                while (!names.add(name)) name = "images/" + sha.take(24) + "-" + (n++) + "." + ext
                val e = ZipEntry(name).apply {
                    method = ZipEntry.STORED; size = data.size.toLong(); compressedSize = data.size.toLong()
                    crc = CRC32().also { it.update(data) }.value; time = now }
                zip!!.putNextEntry(e); zip!!.write(data); zip!!.closeEntry()
                entries += PackEntry(im.word, im.zh, im.key, im.pos, name, sha, wh.getOrElse(0) { 0 }, wh.getOrElse(1) { 0 }, data.size.toLong())
                manifestEst += 220 + 3L * (im.word.length + im.zh.length + im.key.length)
                exported[im.key] = im.at; imageBytes += data.size
                done++; progress(done, items.size)
            }
            finishPart()
        } catch (e: Throwable) { runCatching { zip?.close() }; throw e }
        return Result(part, exported.size, total, imageBytes, exported, false, failed)
    }
}

data class Incoming(val entry: PackEntry, val key: String, val zip: File, val packIndex: Int) {
    val word: GameWord get() = GameWord(entry.word.trim(), entry.zh.trim(), entry.pos)
}
data class Conflict(val incoming: Incoming, val current: CachedImage)
data class Invalid(val where: String, val reason: String)
data class ImportPreview(val files: List<File>, val manifests: List<PackManifest>, val total: Int, val fresh: List<Incoming>, val conflicts: List<Conflict>,
                         /** 和本机完全一样（sha256 相同）的图：直接跳过，不算冲突。 */ val identical: Int, val invalid: List<Invalid>) {
    val importable: Boolean get() = fresh.isNotEmpty() || conflicts.isNotEmpty()
}

/** 读配图包：校验路径、大小、manifest、每张图的 sha256，再和本机比，分成新增 / 冲突 / 完全相同 / 无效。 */
object PackReader {
    fun inspect(files: List<File>, cache: ImageCache, progress: (Int) -> Unit = {}, cancelled: () -> Boolean = { false }): ImportPreview {
        val manifests = ArrayList<PackManifest>(); val fresh = LinkedHashMap<String, Incoming>(); val conflicts = LinkedHashMap<String, Conflict>()
        val invalid = ArrayList<Invalid>(); var identical = 0; var total = 0
        val localSha = HashMap<String, String>()
        files.forEachIndexed { idx, f ->
            val label = if (files.size > 1) "第 " + (idx + 1) + " 个文件" else "这个文件"
            val zf = try { ZipFile(f) } catch (e: Exception) { invalid += Invalid(label, "不是有效的 zip 文件"); return@forEachIndexed }
            zf.use { z ->
                var bad: String? = null; var n = 0
                val en = z.entries()
                while (en.hasMoreElements()) {
                    val e = en.nextElement(); n++
                    if (n > ImagePack.MAX_ENTRIES) { bad = "文件数过多"; break }
                    val name = if (e.isDirectory) e.name.trimEnd('/') else e.name
                    if (!ImagePack.safeName(name)) { bad = "含有不安全的路径（" + e.name.take(40) + "）"; break }
                    if (!e.isDirectory && e.name != ImagePack.MANIFEST && e.size > ImagePack.MAX_ENTRY) { bad = "单个文件过大（" + e.name.take(40) + "）"; break }
                }
                if (bad != null) { invalid += Invalid(label, bad + "，整包拒绝"); return@use }
                val me = z.getEntry(ImagePack.MANIFEST) ?: run { invalid += Invalid(label, "缺少 manifest.json"); return@use }
                val m = try { ImagePack.json.decodeFromString(PackManifest.serializer(), String(z.getInputStream(me).use { ImagePack.readCapped(it, ImagePack.MAX_MANIFEST) })) }
                    catch (e: Exception) { invalid += Invalid(label, "manifest.json 格式不对"); return@use }
                if (m.kind != ImagePack.KIND) { invalid += Invalid(label, "不是页间配图包"); return@use }
                if (m.format > ImagePack.FORMAT) { invalid += Invalid(label, "配图包格式太新，请先升级 App"); return@use }
                manifests += m
                for (pe in m.entries) {
                    if (cancelled()) break
                    total++; progress(total)
                    val where = pe.word.ifBlank { pe.file }
                    val ze = if (ImagePack.safeName(pe.file)) z.getEntry(pe.file) else null
                    if (pe.word.isBlank()) { invalid += Invalid(where, "缺少单词"); continue }
                    if (ze == null) { invalid += Invalid(where, "图片文件缺失"); continue }
                    val data = try { z.getInputStream(ze).use { ImagePack.readCapped(it, ImagePack.MAX_ENTRY) } } catch (e: Exception) { invalid += Invalid(where, "图片过大或已损坏"); continue }
                    val sha = ImagePack.sha256(data)
                    if (!sha.equals(pe.sha256.trim(), ignoreCase = true)) { invalid += Invalid(where, "sha256 校验不通过"); continue }
                    if (ImagePack.ext(data) == null) { invalid += Invalid(where, "不是图片"); continue }
                    val inc = Incoming(pe.copy(sha256 = sha), GameWord(pe.word.trim(), pe.zh.trim(), pe.pos).key, f, idx)
                    val earlier = fresh[inc.key]?.entry?.sha256 ?: conflicts[inc.key]?.incoming?.entry?.sha256
                    if (earlier != null) { if (earlier == sha) identical++ else invalid += Invalid(where, "同一批里重复（保留先出现的）"); continue }
                    val curKey = cache.find(inc.word)
                    val cur = curKey?.let { cache.get(it) }
                    if (cur == null) { fresh[inc.key] = inc; continue }
                    val ls = localSha.getOrPut(cur.key) { runCatching { ImagePack.sha256(cache.file(cur.key)) }.getOrDefault("") }
                    if (ls == sha) identical++ else conflicts[inc.key] = Conflict(inc, cur)
                }
            }
        }
        return ImportPreview(files, manifests, total, fresh.values.toList(), conflicts.values.toList(), identical, invalid)
    }

    /** 读一张图（再校验一次 sha256）。 */
    fun read(inc: Incoming): ByteArray? = runCatching {
        ZipFile(inc.zip).use { z -> readFrom(z, inc) }
    }.getOrNull()
    fun readFrom(z: ZipFile, inc: Incoming): ByteArray? {
        val e = z.getEntry(inc.entry.file) ?: return null
        val d = z.getInputStream(e).use { ImagePack.readCapped(it, ImagePack.MAX_ENTRY) }
        return if (ImagePack.sha256(d) == inc.entry.sha256) d else null
    }
}

enum class ConflictMode(val zh: String) { SKIP("全部跳过"), REPLACE("全部用新图"), COMPARE("逐个对比") }
enum class Decision(val zh: String) { KEEP("保留现在的"), REPLACE("换成新的"), BOTH("两张都留") }

data class ImportResult(val added: Int = 0, val replaced: Int = 0, val alternates: Int = 0, val kept: Int = 0, val identical: Int = 0, val invalid: Int = 0,
                        val failed: Int = 0, val cancelled: Boolean = false) {
    val label: String get() = listOfNotNull(
        if (added > 0 || (replaced + alternates + kept) == 0) "新增 " + added + " 张" else null,
        if (replaced > 0) "换新 " + replaced else null, if (alternates > 0) "两张都留 " + alternates else null, if (kept > 0) "保留现在的 " + kept else null,
        if (identical > 0) "完全相同已跳过 " + identical else null, if (invalid > 0) "无效 " + invalid else null, if (failed > 0) "失败 " + failed else null,
    ).joinToString(" · ") + (if (cancelled) "（已取消）" else "")
    operator fun plus(o: ImportResult) = ImportResult(added + o.added, replaced + o.replaced, alternates + o.alternates, kept + o.kept, identical + o.identical,
        invalid + o.invalid, failed + o.failed, cancelled || o.cancelled)
}

/** 把预览结果写进本机配图：新增的直接存（立刻可用、不会再发生图请求）；冲突按模式 / 逐个决定处理。换下来的旧图进回收站。 */
class PackImporter(private val cache: ImageCache, private val recycle: ImageRecycle, private val alts: ImageAlternates) {
    fun apply(p: ImportPreview, mode: ConflictMode, decisions: Map<String, Decision> = emptyMap(), includeConflicts: Boolean = true,
              now: Long = System.currentTimeMillis(), progress: (Int, Int) -> Unit = { _, _ -> }, cancelled: () -> Boolean = { false }): ImportResult {
        var added = 0; var replaced = 0; var alt = 0; var kept = 0; var failed = 0; var done = 0
        val conflictWork = if (includeConflicts) p.conflicts else emptyList()
        val totalWork = p.fresh.size + conflictWork.size
        val byZip = (p.fresh.map { it to (null as Conflict?) } + conflictWork.map { it.incoming to it }).groupBy { it.first.zip }
        for ((file, list) in byZip) {
            ZipFile(file).use { z ->
                for ((inc, conflict) in list) {
                    if (cancelled()) return ImportResult(added, replaced, alt, kept, p.identical, p.invalid.size, failed, true)
                    done++; progress(done, totalWork)
                    if (conflict == null) {
                        if (cache.find(inc.word) != null) { kept++; continue } // 期间别处已经画了：不覆盖
                        val d = runCatching { PackReader.readFrom(z, inc) }.getOrNull()
                        if (d == null) { failed++; continue }
                        runCatching { cache.putStored(inc.word, d, now) }.onSuccess { added++ }.onFailure { failed++ }
                        continue
                    }
                    val dec = when (mode) { ConflictMode.SKIP -> Decision.KEEP; ConflictMode.REPLACE -> Decision.REPLACE; ConflictMode.COMPARE -> decisions[inc.key] ?: Decision.KEEP }
                    if (dec == Decision.KEEP) { kept++; continue }
                    val d = runCatching { PackReader.readFrom(z, inc) }.getOrNull()
                    if (d == null) { failed++; continue }
                    when (applyOne(conflict.current, inc.word, d, dec, "导入配图包时换下", now)) { Decision.REPLACE -> replaced++; Decision.BOTH -> alt++; else -> failed++ }
                }
            }
        }
        return ImportResult(added, replaced, alt, kept, p.identical, p.invalid.size, failed)
    }

    /** 处理一对图：换成新的（旧图进回收站）/ 两张都留（新图存为备选）/ 保留。返回实际做了什么（失败返回 null）。 */
    fun applyOne(current: CachedImage, w: GameWord, data: ByteArray, dec: Decision, reason: String, now: Long = System.currentTimeMillis()): Decision? = runCatching {
        when (dec) {
            Decision.KEEP -> Decision.KEEP
            Decision.BOTH -> { alts.add(current.key, w, data, now); Decision.BOTH }
            Decision.REPLACE -> {
                val live = cache.get(current.key)
                if (live != null) { recycle.add(live, cache.file(live.key), reason, now) ?: throw IOException("旧图放不进回收站"); if (live.key != w.key) cache.delete(live.key) }
                val keep = live ?: current
                cache.putStored(w.copy(example = w.example.ifBlank { keep.example }, pos = w.pos.ifBlank { keep.pos }), data, now)
                Decision.REPLACE
            }
        }
    }.getOrNull()
}
