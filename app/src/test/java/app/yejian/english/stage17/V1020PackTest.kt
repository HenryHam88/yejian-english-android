package app.yejian.english.stage17

import android.graphics.Bitmap
import app.yejian.english.ai.GameImageService
import app.yejian.english.ai.ImageCache
import app.yejian.english.ai.ImageGenerator
import app.yejian.english.ai.ImageModel
import app.yejian.english.ai.pack.*
import app.yejian.english.data.GameImageCodec
import app.yejian.english.domain.game.GameWord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** v1.0.20 配图包：manifest 往返、sha 校验、zip-slip、冲突模式、对比决定、回收站、链接导入（MockWebServer）、1 万张流式导出、增量导出与多包合并、分卷。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class V1020PackTest {
    private fun tmp(p: String = "v1020"): File = java.nio.file.Files.createTempDirectory(p).toFile()
    private fun cache(): ImageCache = ImageCache(tmp("img")).also { it.load() }
    private fun packs(c: ImageCache, client: OkHttpClient? = null) = ImagePacks(c, tmp("files"), tmp("cache"), "1.0.20", { "内置" to "GAME_IMAGE_STYLE@v1-builtin" }, client = client)
    /** 小假图：WebP 文件头 + 内容（导入只认文件头，不解码）。 */
    private fun img(seed: String, size: Int = 120): ByteArray {
        val body = ByteArray(size) { i -> (seed.hashCode() * 31 + i * 7).toByte() }
        return "RIFF".toByteArray() + byteArrayOf(0, 0, 0, 0) + "WEBP".toByteArray() + body
    }
    private fun w(word: String, zh: String) = GameWord(word, zh, "n.")
    private fun exportTo(p: ImagePacks, items: List<app.yejian.english.ai.CachedImage> = p.cache.all(), q: PackQuality = PackQuality.ORIGINAL, total: Int = items.size,
                         incremental: Boolean = false, scope: String = "all", limit: Long = ImagePack.PART_LIMIT): Pair<List<File>, PackExporter.Result> {
        val dir = tmp("out"); val files = ArrayList<File>()
        val r = p.exporter.export(items, q, PackExporter.Meta("1.0.20", "内置", "GAME_IMAGE_STYLE@v1-builtin", scope, total, incremental),
            { i -> File(dir, ImagePack.fileName(0, i)).also { files += it }.outputStream() }, partLimit = limit)
        p.marks.record(scope, r.exported)
        return files to r
    }
    private fun manifest(f: File): PackManifest = ZipFile(f).use { z -> ImagePack.json.decodeFromString(PackManifest.serializer(), String(z.getInputStream(z.getEntry("manifest.json")).readBytes())) }
    private fun zip(f: File, entries: List<Pair<String, ByteArray>>) { ZipOutputStream(f.outputStream()).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } } }

    @Test fun manifestRoundTrip() {
        val src = packs(cache())
        listOf("apple" to "苹果；苹果树", "umbrella" to "雨伞", "garden" to "花园").forEach { (a, b) -> src.cache.putStored(w(a, b), img(a)) }
        val (files, r) = exportTo(src, total = 5)
        assertEquals(1, files.size); assertEquals(3, r.included)
        val m = manifest(files[0])
        assertEquals(ImagePack.FORMAT, m.format); assertEquals(ImagePack.KIND, m.kind); assertEquals("1.0.20", m.app); assertEquals("original", m.quality)
        assertEquals("GAME_IMAGE_STYLE@v1-builtin", m.promptId); assertEquals(5, m.totalInScope); assertEquals(3, m.included)
        val e = m.entries.first { it.word == "apple" }
        assertEquals("apple|苹果", e.key); assertEquals(src.cache.get("apple|苹果")!!.key, e.key)
        assertEquals(ImagePack.sha256(img("apple")), e.sha256); assertTrue(e.file.startsWith("images/") && e.file.endsWith(".webp"))
        val dst = packs(cache())
        val p = PackReader.inspect(files, dst.cache)
        assertEquals(3, p.total); assertEquals(3, p.fresh.size); assertEquals(0, p.conflicts.size); assertTrue(p.invalid.isEmpty())
        val res = dst.importer.apply(p, ConflictMode.SKIP)
        assertEquals(3, res.added)
        assertArrayEquals(img("umbrella"), dst.cache.bytes("umbrella|雨伞"))
        val again = PackReader.inspect(files, dst.cache)
        assertEquals(3, again.identical); assertEquals(0, again.fresh.size); assertEquals(0, again.conflicts.size)
    }

    @Test fun shaMismatchRejectedPerImage() {
        val f = File(tmp(), "p.zip")
        val good = img("good"); val bad = img("bad")
        val m = PackManifest(app = "x", entries = listOf(PackEntry("good", "好", "good|好", file = "images/a.webp", sha256 = ImagePack.sha256(good)),
            PackEntry("bad", "坏", "bad|坏", file = "images/b.webp", sha256 = ImagePack.sha256(good))))
        zip(f, listOf("images/a.webp" to good, "images/b.webp" to bad, "manifest.json" to ImagePack.json.encodeToString(PackManifest.serializer(), m).toByteArray()))
        val c = cache(); val p = PackReader.inspect(listOf(f), c)
        assertEquals(listOf("good"), p.fresh.map { it.entry.word })
        assertEquals("sha256 校验不通过", p.invalid.single().reason)
        packs(c).importer.apply(p, ConflictMode.SKIP)
        assertNull(c.get("bad|坏")); assertNotNull(c.get("good|好"))
    }

    @Test fun zipSlipAndHugeEntriesRejectWholePack() {
        val good = img("g")
        val m = ImagePack.json.encodeToString(PackManifest.serializer(), PackManifest(entries = listOf(PackEntry("g", "好", "g|好", file = "images/a.webp", sha256 = ImagePack.sha256(good))))).toByteArray()
        for (evil in listOf("../evil.webp", "images/../../evil.webp", "/abs/evil.webp", "images\\evil.webp", "a/b/c.webp", "C:evil")) {
            val f = File(tmp(), "slip.zip"); zip(f, listOf("images/a.webp" to good, evil to good, "manifest.json" to m))
            val p = PackReader.inspect(listOf(f), cache())
            assertTrue(evil, p.fresh.isEmpty()); assertTrue(evil + " " + p.invalid, p.invalid.single().reason.contains("不安全的路径") && p.invalid.single().reason.contains("整包拒绝"))
        }
        assertFalse(ImagePack.safeName("../x")); assertTrue(ImagePack.safeName("images/abc_1-2.webp"))
        val f = File(tmp(), "huge.zip"); zip(f, listOf("images/a.webp" to good, "images/big.webp" to ByteArray(17 * 1024 * 1024), "manifest.json" to m))
        val p = PackReader.inspect(listOf(f), cache())
        assertTrue(p.fresh.isEmpty()); assertTrue(p.invalid.single().reason.contains("过大"))
        val junk = File(tmp(), "junk.zip").apply { writeText("hello") }
        assertEquals("不是有效的 zip 文件", PackReader.inspect(listOf(junk), cache()).invalid.single().reason)
        val other = File(tmp(), "o.zip"); zip(other, listOf("manifest.json" to "{\"kind\":\"something-else\"}".toByteArray()))
        assertEquals("不是页间配图包", PackReader.inspect(listOf(other), cache()).invalid.single().reason)
    }

    private fun conflictSetup(): Triple<ImagePacks, ImportPreview, File> {
        val src = packs(cache())
        src.cache.putStored(w("apple", "苹果"), img("a2")); src.cache.putStored(w("bike", "自行车"), img("b2"))
        src.cache.putStored(w("cat", "猫"), img("c1")); src.cache.putStored(w("dog", "狗"), img("d"))
        val (files, _) = exportTo(src)
        val dst = packs(cache())
        dst.cache.putStored(w("apple", "苹果"), img("a1")); dst.cache.putStored(w("bike", "自行车"), img("b1")); dst.cache.putStored(w("cat", "猫"), img("c1"))
        val p = PackReader.inspect(files, dst.cache)
        assertEquals(listOf("dog"), p.fresh.map { it.entry.word })
        assertEquals(setOf("apple", "bike"), p.conflicts.map { it.incoming.entry.word }.toSet())
        assertEquals(1, p.identical)
        return Triple(dst, p, files[0])
    }

    @Test fun conflictModes() {
        conflictSetup().let { (d, p, _) ->
            val r = d.importer.apply(p, ConflictMode.SKIP)
            assertEquals(1, r.added); assertEquals(2, r.kept); assertEquals(1, r.identical)
            assertArrayEquals(img("a1"), d.cache.bytes("apple|苹果")); assertArrayEquals(img("d"), d.cache.bytes("dog|狗"))
            assertTrue(d.recycle.list().isEmpty())
        }
        conflictSetup().let { (d, p, _) ->
            val r = d.importer.apply(p, ConflictMode.REPLACE)
            assertEquals(1, r.added); assertEquals(2, r.replaced)
            assertArrayEquals(img("a2"), d.cache.bytes("apple|苹果")); assertArrayEquals(img("b2"), d.cache.bytes("bike|自行车"))
            assertEquals(2, d.recycle.list().size)
        }
        conflictSetup().let { (d, p, _) ->
            val r = d.importer.apply(p, ConflictMode.COMPARE, mapOf("apple|苹果" to Decision.BOTH, "bike|自行车" to Decision.REPLACE))
            assertEquals(1, r.alternates); assertEquals(1, r.replaced)
            assertArrayEquals(img("a1"), d.cache.bytes("apple|苹果")); assertArrayEquals(img("a2"), d.alts.bytes(d.alts.of("apple|苹果").single()))
            assertArrayEquals(img("b2"), d.cache.bytes("bike|自行车")); assertArrayEquals(img("b1"), d.recycle.bytes(d.recycle.list().single()))
        }
    }

    @Test fun compareSessionDecisions() {
        val (d, p, _) = conflictSetup()
        d.importer.apply(p, ConflictMode.COMPARE, includeConflicts = false)
        assertNotNull(d.cache.get("dog|狗"))
        val s = d.conflictSession(p)
        assertEquals(2, s.pairs.size)
        assertNotNull(s.pairs[0].newBytes())
        val iApple = s.pairs.indexOfFirst { it.word.word == "apple" }; val iBike = 1 - iApple
        val msg = s.onDone(mapOf(iApple to Decision.REPLACE, iBike to Decision.KEEP))
        assertTrue(msg, msg.contains("换新 1"))
        assertArrayEquals(img("a2"), d.cache.bytes("apple|苹果")); assertArrayEquals(img("b1"), d.cache.bytes("bike|自行车"))
        val cur = d.cache.get("bike|自行车")!!
        assertTrue(d.singleSession(cur, w("bike", "自行车"), img("b9"), "x").onDone(mapOf(0 to Decision.BOTH)).contains("备选"))
        val alt = d.alts.of("bike|自行车").single()
        d.singleSession(cur, w("bike", "自行车"), d.alts.bytes(alt)!!, "换成备选图") { d.alts.delete(alt) }.onDone(mapOf(0 to Decision.REPLACE))
        assertArrayEquals(img("b9"), d.cache.bytes("bike|自行车")); assertTrue(d.alts.of("bike|自行车").isEmpty())
    }

    @Test fun recycleRestoreAndExpiry() {
        val p = packs(cache()); val c = p.cache
        val old = c.putStored(w("apple", "苹果"), img("old"), now = 1_000)
        p.importer.applyOne(old, w("apple", "苹果"), img("new"), Decision.REPLACE, "测试", now = 2_000)
        assertArrayEquals(img("new"), c.bytes("apple|苹果"))
        val r = p.recycle.list(now = 3_000).single()
        assertEquals("测试", r.reason); assertEquals(7, p.recycle.daysLeft(r, now = 3_000))
        assertTrue(p.recycle.restore(r, c, now = 4_000))
        assertArrayEquals(img("old"), c.bytes("apple|苹果"))
        val back = p.recycle.list(now = 5_000).single()
        assertArrayEquals(img("new"), p.recycle.bytes(back))
        assertTrue(p.recycle.list(now = 4_000 + 8L * 24 * 3600 * 1000).isEmpty())
    }

    @Test fun urlImportFollowsRedirectAndResumes() {
        val src = packs(cache())
        (1..30).forEach { src.cache.putStored(w("w$it", "义$it"), img("w$it", 2000)) }
        val (files, _) = exportTo(src)
        val bytes = files[0].readBytes()
        MockWebServer().use { srv ->
            srv.start()
            srv.enqueue(MockResponse.Builder().code(302).addHeader("Location", srv.url("/assets/pack.zip").toString()).build())
            srv.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/zip").body(okio.Buffer().write(bytes)).build())
            val dst = packs(cache(), OkHttpClient())
            val seen = ArrayList<Long>()
            val url = srv.url("/releases/download/v1/pack.zip").toString()
            val f = runBlocking { dst.downloader.download(url) { seen += it.bytes } }
            assertArrayEquals(bytes, f.readBytes()); assertEquals(bytes.size.toLong(), seen.last())
            srv.takeRequest(); assertEquals("/assets/pack.zip", srv.takeRequest().url.encodedPath)
            val p = PackReader.inspect(listOf(f), dst.cache); assertEquals(30, p.fresh.size)
            assertEquals(30, dst.importer.apply(p, ConflictMode.SKIP).added)
            val url2 = srv.url("/pack2.zip").toString()
            val half = bytes.size / 2
            dst.downloadDir.mkdirs(); File(dst.downloadDir, ImagePack.sha256(url2.toByteArray()).take(24) + ".part").writeBytes(bytes.copyOfRange(0, half))
            assertEquals(half.toLong(), dst.downloader.partial(url2))
            srv.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range", "bytes " + half + "-" + (bytes.size - 1) + "/" + bytes.size).body(okio.Buffer().write(bytes.copyOfRange(half, bytes.size))).build())
            val f2 = runBlocking { dst.downloader.download(url2) }
            assertEquals("bytes=" + half + "-", srv.takeRequest().headers["Range"])
            assertArrayEquals(bytes, f2.readBytes())
            srv.enqueue(MockResponse.Builder().code(404).build())
            assertTrue(runCatching { runBlocking { dst.downloader.download(srv.url("/missing.zip").toString()) } }.exceptionOrNull()!!.message!!.contains("404"))
            assertTrue(runCatching { runBlocking { dst.downloader.download("file:///etc/passwd") } }.isFailure)
        }
    }

    @Test fun streamingExport10kWithoutOom() {
        val p = packs(cache())
        val now = System.currentTimeMillis()
        (0 until 10_000).forEach { i -> p.cache.putStored(w("word$i", "义项$i"), img("x$i", 64), now) }
        val rt = Runtime.getRuntime(); System.gc(); val base = rt.totalMemory() - rt.freeMemory()
        var peak = 0L
        var written = 0L
        val sink = object : OutputStream() { override fun write(b: Int) { written++ }; override fun write(b: ByteArray, off: Int, len: Int) { written += len } }
        val r = p.exporter.export(p.cache.all(), PackQuality.ORIGINAL, PackExporter.Meta("1.0.20"), { sink },
            progress = { d, _ -> if (d % 2000 == 0) { System.gc(); peak = maxOf(peak, rt.totalMemory() - rt.freeMemory()) } })
        assertEquals(10_000, r.included); assertEquals(1, r.parts); assertEquals(written, r.bytes)
        println("10k export: " + written / 1024 + " KB, heap growth " + (peak - base) / (1024 * 1024) + " MB")
        assertTrue("heap growth " + (peak - base), peak - base < 48L * 1024 * 1024)
    }

    @Test fun splitPartsAreStandalonePacks() {
        val src = packs(cache())
        (1..20).forEach { src.cache.putStored(w("s$it", "分$it"), img("s$it", 2000)) }
        val (files, r) = exportTo(src, limit = 9_000)
        assertTrue(r.parts > 1); assertEquals(r.parts, files.size)
        val ms = files.map { manifest(it) }
        assertEquals(1, ms.map { it.packId }.toSet().size); assertEquals((1..r.parts).toList(), ms.map { it.part })
        files.forEach { f -> val p = PackReader.inspect(listOf(f), cache()); assertTrue(p.fresh.isNotEmpty()); assertTrue(p.invalid.isEmpty()); assertTrue("" + f.length(), f.length() <= 9_000 + 2_500) }
        assertEquals(20, ms.sumOf { it.entries.size })
        assertTrue(files[1].name.contains("-part2"))
        val all = PackReader.inspect(files, cache()); assertEquals(20, all.fresh.size)
    }

    @Test fun incrementalExportAndSequentialImportsMerge() {
        val src = packs(cache())
        (1..5).forEach { src.cache.putStored(w("a$it", "甲$it"), img("a$it"), now = 1_000L + it) }
        val (p1, r1) = exportTo(src, total = 8)
        assertEquals(5, r1.included)
        (1..3).forEach { src.cache.putStored(w("b$it", "乙$it"), img("b$it"), now = 5_000L + it) }
        src.cache.putStored(w("a1", "甲1"), img("a1-v2"), now = 6_000)
        val newer = src.marks.newSince("all", src.cache.all())
        assertEquals(setOf("b1", "b2", "b3", "a1"), newer.map { it.word }.toSet())
        val (p2, _) = exportTo(src, newer, total = 8, incremental = true)
        val m2 = manifest(p2[0]); assertTrue(m2.incremental); assertEquals(4, m2.included); assertEquals(8, m2.totalInScope)
        assertTrue(src.marks.newSince("all", src.cache.all()).isEmpty())
        val dst = packs(cache())
        assertEquals(5, dst.importer.apply(PackReader.inspect(p1, dst.cache), ConflictMode.SKIP).added)
        val pv2 = PackReader.inspect(p2, dst.cache)
        assertEquals(3, pv2.fresh.size); assertEquals(listOf("a1"), pv2.conflicts.map { it.incoming.entry.word }); assertEquals(0, pv2.identical)
        dst.importer.apply(pv2, ConflictMode.SKIP)
        assertEquals(8, dst.cache.count)
        val again = PackReader.inspect(p1, dst.cache)
        assertEquals(5, again.identical); assertEquals(0, again.conflicts.size); assertEquals(0, again.fresh.size)
        val dst2 = packs(cache())
        val both = PackReader.inspect(p1 + p2, dst2.cache)
        assertEquals(8, both.fresh.size)
        assertEquals(1, both.invalid.size)
        assertEquals(8, dst2.importer.apply(both, ConflictMode.SKIP).added)
    }

    @Test fun importedImagesNeedNoRequests() = runBlocking {
        val src = packs(cache()); src.cache.putStored(w("apple", "苹果"), img("a")); src.cache.putStored(w("kite", "风筝"), img("k"))
        val (files, _) = exportTo(src)
        val c = cache(); val dst = packs(c)
        dst.importer.apply(PackReader.inspect(files, c), ConflictMode.SKIP)
        val calls = AtomicInteger()
        val svc = GameImageService(c, { ImageModel("http://x", "k", "m", "p", 2) }, CoroutineScope(SupervisorJob() + Dispatchers.Default), { ImageGenerator { calls.incrementAndGet(); img("gen") } })
        val ws = listOf(w("apple", "苹果"), w("kite", "风筝"))
        assertTrue(svc.missing(ws).isEmpty())
        svc.ensure(ws)
        assertEquals(0, calls.get()); assertEquals(0, svc.requests.get())
    }

    /** 真实图片：本机存的 320px WebP 与导出「压缩」的 512px WebP 各多大、清不清楚。 */
    @Test fun compressionOnRealImages() {
        val names = listOf("apple-flat.png", "rainbow-flat.png", "cat-flat.png", "apple-photo.jpg")
        val out = File("../docs").apply { mkdirs() }
        val dump = File("build/v1020-quality").apply { mkdirs() }
        val sb = StringBuilder("v1.0.20 配图包画质测量（WebP 质量 80，长边 512px；App 本机存图为 320px WebP 质量 82）\n")
        var s320 = 0L; var s512 = 0L
        for (n in names) {
            val raw = javaClass.classLoader!!.getResourceAsStream("packsample/" + n)!!.readBytes()
            val stored = GameImageCodec.transcode(raw)
            val packed = GameImageCodec.compressForPack(raw)
            val d = GameImageCodec.dims(packed)
            assertEquals(512, maxOf(d[0], d[1]))
            assertEquals("webp", ImagePack.ext(packed))
            assertSame(stored, GameImageCodec.compressForPack(stored))
            s320 += stored.size; s512 += packed.size
            sb.append(n).append("：原图 ").append(raw.size / 1024).append(" KB → 本机 320px ").append(stored.size / 1024).append(" KB · 导出 512px ").append(packed.size / 1024).append(" KB\n")
            val card = GameImageCodec.decodeBitmap(packed, 264)!!
            File(dump, n.substringBefore('.') + "-512-card.png").outputStream().use { card.compress(Bitmap.CompressFormat.PNG, 100, it) }
            File(dump, n.substringBefore('.') + "-512.webp").writeBytes(packed)
        }
        val avg512 = s512 / names.size / 1024.0; val avg320 = s320 / names.size / 1024.0
        sb.append(String.format(java.util.Locale.US, "平均：本机 320px %.1f KB/张，导出 512px %.1f KB/张；1 万张约 %.0f MB（320px）/ %.0f MB（512px）\n", avg320, avg512, avg320 * 10000 / 1024, avg512 * 10000 / 1024))
        File(out, "v1020-pack-quality.txt").writeText(sb.toString()); println(sb)
        assertTrue(avg512 < 80)
    }
}
