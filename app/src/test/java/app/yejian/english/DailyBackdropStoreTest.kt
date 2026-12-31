package app.yejian.english

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

class DailyBackdropStoreTest {

    private class FakeImageBitmap(val tag: String) : ImageBitmap {
        override val width: Int = 100
        override val height: Int = 50
        override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888
        override val colorSpace: ColorSpace = ColorSpaces.Srgb
        override val hasAlpha: Boolean = false
        override fun readPixels(buffer: IntArray, startX: Int, startY: Int, width: Int, height: Int, bufferOffset: Int, stride: Int) = Unit
        override fun prepareToDraw() = Unit
    }

    @Test
    fun parseBingJson_parsesMultiImageAndNormalizesRelativeAndAbsoluteUrls() {
        val json = """
            {
              "images": [
                {
                  "startdate": "20261230",
                  "url": "/th?id=OHR.LondonNYE_1920x1080.jpg",
                  "title": "再见，2026！",
                  "copyright": "伦敦大本钟 (© Getty)"
                },
                {
                  "startdate": "20261229",
                  "url": "https://cdn.example.com/photo2.jpg",
                  "title": "",
                  "copyright": "阿尔卑斯晨光 (© Test)"
                },
                {
                  "startdate": "20261228",
                  "url": ""
                }
              ]
            }
        """.trimIndent()

        val list = DailyBackdropStore.parseBingJson(json, "https://cn.bing.com")
        assertEquals(2, list.size)
        assertEquals("20261230", list[0].startdate)
        assertEquals("https://cn.bing.com/th?id=OHR.LondonNYE_1920x1080.jpg", list[0].url)
        assertEquals("再见，2026！", list[0].title)
        assertEquals("https://cdn.example.com/photo2.jpg", list[1].url)
        assertEquals("阿尔卑斯晨光", list[1].title)
    }

    @Test
    fun parseBingJson_handlesMalformedAndEmptyGracefully() {
        assertTrue(DailyBackdropStore.parseBingJson("").isEmpty())
        assertTrue(DailyBackdropStore.parseBingJson("{not-json").isEmpty())
        assertTrue(DailyBackdropStore.parseBingJson("""{"images":[]}""").isEmpty())
        assertTrue(DailyBackdropStore.parseBingJson("""{"other":123}""").isEmpty())
    }

    @Test
    fun rotationHelpers_wrapAroundCleanly() {
        assertEquals(0, DailyBackdropStore.nextIndex(0, 0))
        assertEquals(1, DailyBackdropStore.nextIndex(0, 3))
        assertEquals(2, DailyBackdropStore.nextIndex(1, 3))
        assertEquals(0, DailyBackdropStore.nextIndex(2, 3))

        assertEquals(0, DailyBackdropStore.dailyRotationIndex(365, 0))
        assertEquals(5, DailyBackdropStore.dailyRotationIndex(365, 6))
        assertEquals(0, DailyBackdropStore.dailyRotationIndex(366, 6))
    }

    @Test
    fun store_fetchesOncePerDay_cachesToDisk_andCyclesWithNextPhoto() = runBlocking {
        val tempDir = Files.createTempDirectory("daily-backdrop-test").toFile()
        val apiHits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val baseHost = "http://127.0.0.1:$port"

        server.createContext("/api") { ex ->
            apiHits.incrementAndGet()
            val body = """
                {
                  "images": [
                    {"startdate":"20261230","url":"/img/a.jpg","title":"Photo A"},
                    {"startdate":"20261229","url":"/img/b.jpg","title":"Photo B"}
                  ]
                }
            """.trimIndent().toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/img/a.jpg") { ex ->
            val b = "FAKE_JPG_A".toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        server.createContext("/img/b.jpg") { ex ->
            val b = "FAKE_JPG_B".toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        server.start()

        try {
            var currentDay = LocalDate.of(2026, 12, 30)
            val store = DailyBackdropStore(
                cacheRoot = tempDir,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                ioDispatcher = Dispatchers.IO,
                todayProvider = { currentDay },
                endpoints = listOf("$baseHost/api" to baseHost),
                decodeBitmap = { file -> FakeImageBitmap(file.readText()) },
            )

            // First refresh fetches API and downloads photo A
            store.refreshIfNeededSuspend()
            assertEquals(1, apiHits.get())
            assertEquals(2, store.state.value.total)
            assertEquals(0, store.state.value.index)
            assertEquals("Photo A", store.state.value.title)
            assertEquals("FAKE_JPG_A", (store.state.value.bitmap as? FakeImageBitmap)?.tag)

            // Second refresh on same day should NOT hit API again
            store.refreshIfNeededSuspend()
            assertEquals(1, apiHits.get())

            // nextPhoto cycles 0 -> 1 -> 0
            store.nextPhotoSuspend()
            assertEquals(1, store.state.value.index)
            assertEquals("Photo B", store.state.value.title)
            assertEquals("FAKE_JPG_B", (store.state.value.bitmap as? FakeImageBitmap)?.tag)

            store.nextPhotoSuspend()
            assertEquals(0, store.state.value.index)
            assertEquals("Photo A", store.state.value.title)
            assertNotNull(store.state.value.bitmap)

            // Next calendar day triggers fresh fetch
            currentDay = LocalDate.of(2026, 12, 31)
            store.refreshIfNeededSuspend()
            assertEquals(2, apiHits.get())
        } finally {
            server.stop(0)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun store_offlineFallbackCyclesFallbackIndexWithoutCrashing() = runBlocking {
        val tempDir = Files.createTempDirectory("daily-backdrop-offline").toFile()
        try {
            val store = DailyBackdropStore(
                cacheRoot = tempDir,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                ioDispatcher = Dispatchers.IO,
                todayProvider = { LocalDate.of(2026, 12, 30) },
                endpoints = listOf("http://127.0.0.1:1/unreachable" to "http://127.0.0.1:1"),
                decodeBitmap = { null },
            )
            store.refreshIfNeededSuspend()
            assertNull(store.state.value.bitmap)
            assertEquals(0, store.state.value.total)
            assertEquals(0, store.state.value.fallbackIndex)

            for (expected in 1 until DailyBackdropStore.LOCAL_FALLBACK_COUNT) {
                store.nextPhotoSuspend()
                assertEquals(expected, store.state.value.fallbackIndex)
            }
            // Wraps back to 0
            store.nextPhotoSuspend()
            assertEquals(0, store.state.value.fallbackIndex)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun multiSlot_prefetchesEightPhotos_keepsAdjacentAndPrimaryDistinct_andRotatesDaily() = runBlocking {
        val tempDir = Files.createTempDirectory("daily-multi-slot").toFile()
        val imageHits = AtomicInteger(0)
        var day = LocalDate.of(2026, 12, 30)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:" + server.address.port
        server.createContext("/api") { ex ->
            val entries = (0 until 8).joinToString(",") { i ->
                val date = DailyBackdropStore.dayKey(day.minusDays(i.toLong()))
                """{"startdate":"$date","url":"/img/$date.jpg","title":"Photo $date","copyright":"Copyright $date"}"""
            }
            val bytes = ("{" + "\"images\":[" + entries + "]}").toByteArray()
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/img/") { ex ->
            imageHits.incrementAndGet()
            val bytes = ex.requestURI.path.toByteArray()
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val store = DailyBackdropStore(
                cacheRoot = File(tempDir, "cache"),
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                todayProvider = { day },
                endpoints = listOf("$base/api" to base),
                decodeBitmap = { file -> FakeImageBitmap(file.readText()) },
                durableRoot = File(tempDir, "files"),
            )
            store.refreshIfNeededSuspend()
            store.awaitPrefetch()
            assertEquals(8, store.photos.value.size)
            assertEquals(8, imageHits.get())

            repeat(8) {
                val s = store.state.value
                assertEquals(8, (0 until 8).map { s.photoForSlot(it).id }.toSet().size)
                for (slot in 1..30) {
                    assertTrue(s.photoForSlot(slot).id != s.photoForSlot(0).id)
                    assertTrue(s.photoForSlot(slot).id != s.photoForSlot(slot + 1).id)
                    assertEquals(s.photoForSlot(slot), store.photoForSlot(slot))
                }
                store.nextPhotoSuspend()
            }
            store.refreshIfNeededSuspend()
            store.awaitPrefetch()
            assertEquals(8, imageHits.get())

            val before = store.state.value.photoForSlot(0).id
            repeat(3) {
                day = day.plusDays(1)
                store.refreshIfNeededSuspend()
                store.awaitPrefetch()
            }
            assertTrue(before != store.state.value.photoForSlot(0).id)
            assertEquals(8, store.photos.value.size)
            val cached = File(tempDir, "cache/daily-backdrop").listFiles()!!.filter { it.name.endsWith(".jpg") }
            assertTrue(cached.size <= DailyBackdropStore.MAX_CACHED_IMAGES)
        } finally {
            server.stop(0)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun offlineMultiSlot_usesSixLocalPhotosAndChangesWithDate() {
        val day = LocalDate.of(2026, 12, 30)
        val s = DailyPhotoState(date = day)
        assertEquals(6, (0 until 6).map { s.photoForSlot(it).id }.toSet().size)
        assertTrue((0 until 20).all { s.photoForSlot(it).localKey.isNotBlank() })
        for (slot in 1..20) {
            assertTrue(s.photoForSlot(0).id != s.photoForSlot(slot).id)
            assertTrue(s.photoForSlot(slot).id != s.photoForSlot(slot + 1).id)
        }
        val tomorrow = DailyPhotoState(date = day.plusDays(1))
        for (slot in 0 until 6) assertTrue(s.photoForSlot(slot).id != tomorrow.photoForSlot(slot).id)
        assertEquals(s.photoForSlot(1).id, s.copy(fallbackIndex = 1).photoForSlot(0).id)

        val online = BackdropPhoto("bing-1", "Only one", file = File("unused.jpg"))
        val single = DailyPhotoState(photos = listOf(online), current = online, date = day)
        for (slot in 1..6) assertTrue(single.photoForSlot(slot).id != online.id)
    }

    @Test
    fun favorites_persistDeduplicateRemove_andSurviveDailyCacheEviction() = runBlocking {
        val tempDir = Files.createTempDirectory("daily-favorites").toFile()
        val cache = File(tempDir, "cache")
        val durable = File(tempDir, "files")
        val daily = File(cache, "daily-backdrop").apply { mkdirs() }
        var day = LocalDate.of(2026, 12, 30)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:" + server.address.port
        server.createContext("/api") { ex ->
            val entries = (0 until 8).joinToString(",") { i ->
                val date = DailyBackdropStore.dayKey(day.minusDays(i.toLong()))
                """{"startdate":"$date","url":"/img/$date.jpg","title":"Photo $date","copyright":"Copyright $date"}"""
            }
            val bytes = ("{" + "\"images\":[" + entries + "]}").toByteArray()
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/img/") { ex ->
            val bytes = ex.requestURI.path.toByteArray()
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        fun create() = DailyBackdropStore(
            cacheRoot = cache,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            todayProvider = { day },
            endpoints = listOf("$base/api" to base),
            decodeBitmap = { file -> FakeImageBitmap(file.readText()) },
            durableRoot = durable,
            localImageBytes = { photo -> ("LOCAL-" + photo.localKey).toByteArray() },
        )
        try {
            val store = create()
            store.refreshIfNeededSuspend()
            store.awaitPrefetch()
            val online = store.state.value.photoForSlot(0)
            val local = LocalBackdrops.photo(2)
            val original = online.file!!.readBytes()

            assertTrue(store.toggleFavorite(online))
            assertFalse(store.favoriteStore.add(online))
            assertTrue(store.toggleFavorite(local))
            assertEquals(2, store.favorites.value.size)
            assertTrue(File(durable, "favorite-backdrops/index.json").isFile)

            assertTrue(store.setPrimary(local))
            assertEquals(local.id, store.state.value.current?.id)

            repeat(12) {
                day = day.plusDays(1)
                store.refreshIfNeededSuspend()
                store.awaitPrefetch()
            }
            assertFalse(online.file!!.exists())
            assertTrue(daily.listFiles()!!.count { it.name.endsWith(".jpg") } <= 10)
            assertEquals(2, store.favorites.value.size)

            val restored = create()
            restored.refreshIfNeededSuspend()
            restored.awaitPrefetch()
            val list = restored.favoriteStore.list()
            assertEquals(2, list.size)
            val savedOnline = list.first { it.id == online.id }
            assertArrayEquals(original, savedOnline.file!!.readBytes())
            assertEquals(online.copyright, savedOnline.copyright)
            assertEquals(local.id, restored.state.value.current?.id)
            assertTrue(restored.state.value.pinned)

            assertTrue(restored.removeFavorite(online.id))
            assertFalse(savedOnline.file!!.exists())
            assertEquals(listOf(local.id), restored.favorites.value.map { it.id })

            assertTrue(restored.removeFavorite(local.id))
            assertEquals(local.id, restored.state.value.current?.id)
            assertArrayEquals(("LOCAL-" + local.localKey).toByteArray(), restored.imageBytes(restored.state.value.current!!))
            restored.resumeDailyRotation()
            assertFalse(restored.state.value.pinned)

            val again = create()
            again.refreshIfNeededSuspend()
            again.awaitPrefetch()
            assertTrue(again.favoriteStore.list().isEmpty())
        } finally {
            server.stop(0)
            tempDir.deleteRecursively()
        }
    }
}
