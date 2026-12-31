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
}
