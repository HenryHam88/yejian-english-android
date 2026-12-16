package app.yejian.english.ai

import app.yejian.english.ai.config.*
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.TimeUnit

/** v1.0.16：「测试生图」「测试语音」与真实生图 / 合成用同样的长超时。 */
class V1016TestTimeoutsTest {
    @Test fun imageAndTtsClientsHaveLongTimeouts() {
        val img = HttpImageGenerator.imageClient
        assertEquals(180_000, img.readTimeoutMillis); assertEquals(180_000, img.callTimeoutMillis) // v1.0.17：生图最多等 3 分钟
        val tts = HttpTtsSynthesizer.ttsClient
        assertEquals(60_000, tts.readTimeoutMillis); assertEquals(90_000, tts.callTimeoutMillis)
        assertEquals(30_000, ConnTest.defaultClient.callTimeoutMillis)
    }

    @Test fun imageTestDefaultsToRealImageClientAndPollsFor180s() {
        val conn = File("src/main/java/app/yejian/english/ai/config/ConnTest.kt").readText()
        assertTrue(conn.contains("model: String, client: OkHttpClient = app.yejian.english.ai.HttpImageGenerator.imageClient"))
        val cap = File("src/main/java/app/yejian/english/ai/config/CapabilityTesters.kt").readText()
        assertTrue(cap.contains("private val imageClient: OkHttpClient = app.yejian.english.ai.HttpImageGenerator.imageClient"))
        val polls = Regex("""pollDelayMs: Long = (\d+), maxPolls: Int = (\d+)""").find(cap)!!
        assertTrue(polls.groupValues[1].toLong() * polls.groupValues[2].toInt() >= 180_000)
        val state = File("src/main/java/app/yejian/english/AppState.kt").readText()
        assertTrue(state.contains("HttpTtsSynthesizer(m).synthesize"))
    }

    @Test fun imageTestTimeoutMessageShows180s() {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().headersDelay(2, TimeUnit.SECONDS).body("{}").build())
            val short = OkHttpClient.Builder().readTimeout(300, TimeUnit.MILLISECONDS).build()
            val r = runBlocking { ConnTest.image(srv.url("/v1").toString(), "sk", "img", short) }
            assertFalse(r.ok); assertEquals(ChannelTestErrorType.timeout, r.errorType)
            assertTrue(r.message.contains("等了 180 秒没有回应"), r.message)
        } finally { srv.close() }
    }

    @Test fun ttsTimeoutKeepsCauseSoTestCanReport90s() {
        val srv = MockWebServer(); srv.start()
        try {
            srv.enqueue(MockResponse.Builder().headersDelay(2, TimeUnit.SECONDS).body("{}").build())
            val short = OkHttpClient.Builder().readTimeout(300, TimeUnit.MILLISECONDS).build()
            val e = runCatching { runBlocking { HttpTtsSynthesizer(TtsModel(srv.url("/v1").toString(), "sk", "tts", "p", "custom", "alloy", 1), short).synthesize("hi") } }.exceptionOrNull()
            assertNotNull(e); assertEquals("网络连不上，稍后再试", e!!.message)
            assertTrue(generateSequence<Throwable>(e) { it.cause }.any { it is java.io.InterruptedIOException })
        } finally { srv.close() }
    }
}
