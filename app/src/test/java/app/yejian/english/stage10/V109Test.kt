package app.yejian.english.stage10

import app.yejian.english.ai.*
import app.yejian.english.ai.config.*
import app.yejian.english.ai.ocr.*
import app.yejian.english.domain.ai.*
import app.yejian.english.domain.article.ArticleFactory
import app.yejian.english.domain.backup.PrefsFilter
import app.yejian.english.domain.dict.WordLookup
import app.yejian.english.domain.lookup.*
import app.yejian.english.stage9.V108Test
import kotlinx.coroutines.*
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** 并发护栏：单次运行 ≤16、全局在途 ≤8（旧7，1000 不再放行）；真并发引擎（Semaphore + 429 退避）；一键语境义批量写缓存。 */
class V109Test {
    private val noSleep = RetryPolicy(sleep = {})

    @Test fun clampAndParse() {
        assertEquals(1, Concurrency.clamp(0)); assertEquals(1, Concurrency.clamp(1))
        assertEquals(Concurrency.MAX, Concurrency.clamp(1000)); assertEquals(Concurrency.MAX, Concurrency.clamp(1500))
        assertEquals(1, Concurrency.clamp(-7)); assertEquals(5, Concurrency.DEFAULT); assertEquals(8, Concurrency.GLOBAL_MAX)
        assertEquals(Concurrency.MAX, Concurrency.parse("1500")); assertEquals(1, Concurrency.parse("0")); assertEquals(16, Concurrency.parse(" 42 ")); assertNull(Concurrency.parse("abc")); assertNull(Concurrency.parse(""))
        assertEquals(listOf(1, 2, 4, 8, 16), Concurrency.PRESETS)
    }

    @Test fun perModelIndependentAndPersisted() {
        val b = AiBook()
        assertEquals(5, b.concurrencyOf("p1", "m1"))
        b.setConcurrency("p1", "m1", 10); b.setConcurrency("p1", "m2", 1500); b.setConcurrency("p2", "m1", 0)
        assertEquals(10, b.concurrencyOf("p1", "m1")); assertEquals(Concurrency.MAX, b.concurrencyOf("p1", "m2")); assertEquals(1, b.concurrencyOf("p2", "m1"))
        assertEquals(5, b.concurrencyOf("p2", "m2"))
        b.setOcrConcurrency(1500); assertEquals(Concurrency.MAX, b.ocrConcurrency); b.setOcrConcurrency(20)
        val back = AiBook.decode(AiBook.encode(b))
        assertEquals(10, back.concurrencyOf("p1", "m1")); assertEquals(Concurrency.MAX, back.concurrencyOf("p1", "m2")); assertEquals(1, back.concurrencyOf("p2", "m1")); assertEquals(16, back.ocrConcurrency)
        // 备份：只存 "provider|model=N"，不含任何密钥；超护栏值读回时夹紧
        val kv = ConcurrencyKv.encode(mapOf("p1|m1" to 10, "p1|m2" to 1000, "bad|x" to 5000))
        assertEquals(mapOf("p1|m1" to 10, "p1|m2" to Concurrency.MAX, "bad|x" to Concurrency.MAX), ConcurrencyKv.decode(kv))
        val prefs = PrefsFilter.safe(mapOf("ai_concurrency" to kv, "ocr_concurrency" to "20", "api_key" to "sk-xxx"))
        assertEquals(setOf("ai_concurrency", "ocr_concurrency"), prefs.keys)
    }

    @Test fun okHttpDispatchersBoundedByGuardrail() {
        // 全局在途护栏为 8，调度器只需够用；AiDispatch 的上限与护栏对齐（各 client 迁移到 AiDispatch 属 A 批）
        assertTrue(AiDispatch.okDispatcher().maxRequestsPerHost <= Concurrency.GLOBAL_MAX)
        listOf(ConnTest.defaultClient, OcrEndpoint.sharedClient).forEach { c ->
            assertTrue(c.dispatcher.maxRequests >= Concurrency.GLOBAL_MAX)
            assertTrue(c.dispatcher.maxRequestsPerHost >= Concurrency.GLOBAL_MAX)
        }
    }

    @Test fun runnerRespectsConcurrencyAndGlobalGuardrail() = runBlocking {
        val five = ConcurrentRunner.run((1..20).toList(), 5, noSleep, { _, _ -> }) { delay(60) }
        assertEquals(5, five.peak); assertEquals(20, five.done)
        val one = ConcurrentRunner.run((1..6).toList(), 1, noSleep, { _, _ -> }) { delay(10) }
        assertEquals(1, one.peak)
        // 填 1000 也不放行：真实在途被全局护栏夹到 8
        val many = ConcurrentRunner.run((1..40).toList(), 1000, noSleep, { _, _ -> }) { Thread.sleep(50) }
        assertEquals(40, many.done)
        assertTrue(many.peak <= Concurrency.GLOBAL_MAX, "peak " + many.peak)
        // 两批同时跑共享全局护栏
        val peakAll = AtomicInteger(); val inFlightAll = AtomicInteger()
        val work: suspend (Int) -> Unit = { val n = inFlightAll.incrementAndGet(); peakAll.accumulateAndGet(n, ::maxOf); delay(60); inFlightAll.decrementAndGet() }
        val j1 = async { ConcurrentRunner.run((1..16).toList(), 16, noSleep, { _, _ -> }, work = work) }
        val j2 = async { ConcurrentRunner.run((1..16).toList(), 16, noSleep, { _, _ -> }, work = work) }
        j1.await(); j2.await()
        assertTrue(peakAll.get() <= Concurrency.GLOBAL_MAX, "global peak " + peakAll.get())
    }

    @Test fun retriesOn429ButNotOn401() = runBlocking {
        val tries = ConcurrentHashMap<Int, AtomicInteger>()
        val out = ConcurrentRunner.run((1..4).toList(), 4, noSleep, { _, _ -> }) { i ->
            if (tries.getOrPut(i) { AtomicInteger() }.incrementAndGet() <= 2) throw AiHttpException(429, "HTTP 429 Too Many Requests", 10)
        }
        assertEquals(4, out.done); assertEquals(0, out.failed); assertTrue(tries.values.all { it.get() == 3 })
        var n = 0
        val bad = ConcurrentRunner.run(listOf(1), 1, noSleep, { _, _ -> }) { n++; throw AiHttpException(401, "HTTP 401") }
        assertEquals(1, bad.failed); assertEquals(1, n)
        assertTrue(RetryPolicy().backoff(0, AiHttpException(429, "x", 2000)) >= 2000)
        // 重试分级：不可重试错误不重试，消息里带 429 字样也不猜
        val pol = RetryPolicy()
        assertFalse(pol.isTransient(AiHttpException(401, "HTTP 401")))
        assertFalse(pol.isTransient(AiHttpException(400, "bad request 429")))
        assertFalse(pol.isTransient(IllegalStateException("HTTP 429 Too Many Requests")))
        assertTrue(pol.isTransient(AiHttpException(503, "x")))
        assertTrue(pol.isTransient(java.net.SocketTimeoutException()))
        assertFalse(pol.isTransient(java.io.IOException("protocol error")))
        assertEquals(5000L, AiDispatch.retryAfterMs("5"))
        assertNotNull(AiDispatch.retryAfterMs("Wed, 21 Oct 2099 07:28:00 GMT"))
    }

    @Test fun realHttpTranslationRunsInParallel() = runBlocking {
        val inFlight = AtomicInteger(); val peak = AtomicInteger()
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val n = inFlight.incrementAndGet(); peak.accumulateAndGet(n, ::maxOf); Thread.sleep(250); inFlight.decrementAndGet()
                return MockResponse.Builder().addHeader("Content-Type", "application/json").body("{\"choices\":[{\"message\":{\"content\":\"译文\"}}]}").build()
            }
        }
        srv.start()
        try {
            val tr = ChatParagraphTranslator(ConfiguredSenseAi.Target(srv.url("/v1").toString(), "k", "m", "openai", null, false))
            val paras = (1..12).map { "Paragraph number $it is here." }
            val r = ArticleTranslation.run(paras, null, { tr.translate(it) }, { _, _ -> }, concurrency = 6)
            assertEquals(12, r.list.count { it == "译文" }, r.lastError); assertEquals(0, r.failures)
            assertTrue(peak.get() in 2..6, "peak " + peak.get())
        } finally { srv.close() }
    }

    private class CountingAi : SenseAi {
        override val serviceId = "s"; override val modelId = "m"; override val promptVersion = "sense-v1"
        val calls = AtomicInteger(); val inFlight = AtomicInteger(); val peak = AtomicInteger(); val fail429 = ConcurrentHashMap<String, Boolean>()
        override suspend fun contextSense(req: AiSenseRequest): AiSenseResult {
            calls.incrementAndGet(); val n = inFlight.incrementAndGet(); peak.accumulateAndGet(n, ::maxOf)
            try { delay(40)
                if (req.surface == "autumn" && fail429.putIfAbsent(req.sentence, true) == null) throw AiHttpException(429, "HTTP 429")
                return AiSenseResult(req.headword ?: req.surface, "语境义：" + req.surface, req.sentence.take(10))
            } finally { inFlight.decrementAndGet() }
        }
    }

    private fun seasonTargets(): List<SenseTarget> {
        val a = ArticleFactory.create("a1", V108Test.SEASON_TITLE, V108Test.SEASON, false, 1)
        return SenseBatch.targets(a.current.segments, 1, WordLookup(V108Test.layered)) { true }
    }

    @Test fun senseBatchFillsCacheConcurrentlyAndLaterTapsAreInstant() = runBlocking {
        val targets = seasonTargets(); assertTrue(targets.size > 30, "targets " + targets.size)
        assertFalse(targets.any { it.local.surface.lowercase() in setOf("the", "and", "is", "of") })
        val ai = CountingAi(); val stored = ConcurrentHashMap<String, String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val c = LookupCoordinator(scope, ai, store = { k, v -> stored[k.toString()] = v.contextMeaningZh }, isOnline = { true })
        var last = 0
        val out = c.runBatch(targets, 10, noSleep) { d, _ -> last = d }
        assertEquals(targets.size, out.done); assertEquals(0, out.failed); assertEquals(targets.size, last)
        assertTrue(ai.peak.get() in 2..Concurrency.GLOBAL_MAX, "peak " + ai.peak.get())
        assertTrue(targets.all(c::isCached)); assertEquals(targets.size, stored.size)
        val before = ai.calls.get()
        targets.take(5).forEach { t -> val p = c.tap(t.segmentId, t.versionNo, t.sentence, t.local)
            val st = p.ai; assertTrue(st is AiSenseState.Ready && st.fromCache, st.toString()) }
        val again = c.runBatch(targets, 10, noSleep)
        assertEquals(before, ai.calls.get()); assertEquals(0, again.done + again.failed)
        scope.cancel()
    }

    @Test fun cancelKeepsFinishedSenses() = runBlocking {
        val targets = seasonTargets(); val ai = CountingAi(); val stored = ConcurrentHashMap<String, String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val c = LookupCoordinator(scope, ai, store = { k, v -> stored[k.toString()] = v.contextMeaningZh }, isOnline = { true })
        val job = scope.launch { c.runBatch(targets, 2, noSleep) }
        delay(250); job.cancelAndJoin()
        val kept = targets.count(c::isCached)
        assertTrue(kept in 1 until targets.size, "kept " + kept); assertEquals(kept, stored.size)
        val rest = c.runBatch(targets, 20, noSleep)
        assertEquals(targets.size - kept, rest.done); assertTrue(targets.all(c::isCached))
        scope.cancel()
    }

    @Test fun ocrPagesRecognizedConcurrently() = runBlocking {
        val inFlight = AtomicInteger(); val peak = AtomicInteger(); val first = ConcurrentHashMap<Int, Boolean>()
        val svc = object : OcrService {
            override val serviceName = "fake"; override val endpoint = "x"
            override suspend fun recognize(upload: OcrUpload, purpose: OcrPurpose): OcrResult {
                val n = inFlight.incrementAndGet(); peak.accumulateAndGet(n, ::maxOf)
                try { delay(50); val pg = upload.userPages.single()
                    if (pg == 3 && first.putIfAbsent(pg, true) == null) throw AiHttpException(429, "OCR HTTP 429")
                    return OcrResult(listOf(OcrPageResult(0, pg, "page " + pg)), emptyList(), emptyList())
                } finally { inFlight.decrementAndGet() }
            }
        }
        val r = OcrBatch.recognizePages(svc, (1..12).map { it to ByteArray(4) }, "image/png", OcrPurpose.TEXT, 4, noSleep)
        assertEquals((1..12).toList(), r.pages.map { it.userPage }); assertEquals(emptyList<Int>(), r.missingUserPages)
        assertEquals(4, peak.get())
    }
}
