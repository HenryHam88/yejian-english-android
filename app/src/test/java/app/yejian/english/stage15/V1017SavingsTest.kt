package app.yejian.english.stage15

import app.yejian.english.ai.*
import app.yejian.english.ai.config.ConnTest
import app.yejian.english.domain.game.*
import app.yejian.english.game.GameCenter
import kotlinx.coroutines.*
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** v1.0.17：单飞、只重新下载、超时不重画、429/503 只重试一次、请求统计、AI 重点缓存、检测结果双 key、旧图挪 key。 */
class V1017SavingsTest {
    private fun tmp(): File = java.nio.file.Files.createTempDirectory("v1017s").toFile()
    private fun im(base: String = "http://x") = ImageModel(base, "k", "img-" + java.util.UUID.randomUUID(), "p", 8)
    private val png = byteArrayOf(1, 2, 3, 4)
    private val b64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8//8/AwAFAAE="

    // ———— 14. 同一个词同一时间只发一个请求 ————
    @Test fun singleFlightPerWord() = runBlocking {
        val calls = AtomicInteger(); val gate = CompletableDeferred<Unit>()
        val gen = ImageGenerator { calls.incrementAndGet(); gate.await(); png }
        val m = im()
        val svc = GameImageService(ImageCache(tmp()).also { it.load() }, { m }, CoroutineScope(SupervisorJob()), generatorOf = { gen })
        val w = GameWord("apple", "苹果", "n.")
        val jobs = listOf(async(Dispatchers.Default) { svc.drawOnce(w, m, gen).map { } }, async(Dispatchers.Default) { svc.regenerate(w) },
            async(Dispatchers.Default) { svc.redrawOne(w) }, async(Dispatchers.Default) { svc.ensure(listOf(w)); Result.success(Unit) })
        withTimeout(5_000) { while (calls.get() == 0) delay(10) }
        delay(100); assertTrue(svc.drawingNow(w.key))
        gate.complete(Unit)
        jobs.awaitAll().forEach { assertTrue(it.isSuccess) }
        assertEquals(1, calls.get(), "四个调用方只发一个请求")
        assertEquals(1, svc.requests.get())
        assertFalse(svc.drawingNow(w.key))
        // 画完以后再重画：正常再发一次
        svc.regenerate(w); assertEquals(2, calls.get())
    }

    @Test fun pipelineAndRedrawShareOneRequest() = runBlocking {
        val calls = CopyOnWriteArrayList<String>(); val gate = CompletableDeferred<Unit>()
        val gen = ImageGenerator { p -> calls += p; gate.await(); png }
        val m = im()
        val svc = GameImageService(ImageCache(tmp()).also { it.load() }, { m }, CoroutineScope(SupervisorJob()), generatorOf = { gen })
        val p = GameImagePipeline(CoroutineScope(SupervisorJob() + Dispatchers.Default), DepictabilityChecker({ null }), svc, { emptyMap() }, {}, { m }, { gen })
        val ws = listOf(GameWord("apple", "苹果", "n."), GameWord("pear", "梨", "n."))
        p.start(ws, force = true)
        withTimeout(5_000) { while (calls.size < 2) delay(10) }
        val r = async(Dispatchers.Default) { svc.regenerate(ws[0]) }
        delay(100); gate.complete(Unit); p.awaitDone(); assertTrue(r.await().isSuccess)
        assertEquals(2, calls.size, "重画等预生成那一个请求的结果")
    }

    // ———— 7. 图片链接：下载失败只重新下载 ————
    private fun urlServer(dlFails: Int, genDelayMs: Long = 0, genCode: Int = 200, retryAfter: String? = null): Triple<MockWebServer, AtomicInteger, AtomicInteger> {
        val gen = AtomicInteger(); val dl = AtomicInteger(); val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.url.encodedPath.contains("images")) { gen.incrementAndGet(); if (genDelayMs > 0) Thread.sleep(genDelayMs)
                if (genCode != 200) return MockResponse.Builder().code(genCode).also { b -> retryAfter?.let { b.addHeader("Retry-After", it) } }.body("{\"error\":\"busy\"}").build()
                return MockResponse.Builder().addHeader("Content-Type", "application/json").body("{\"data\":[{\"url\":\"" + srv.url("/dl/a.png") + "\"}]}").build() }
            val n = dl.incrementAndGet()
            return if (n <= dlFails) MockResponse.Builder().code(502).body("bad").build() else MockResponse.Builder().body(okio.Buffer().write(java.util.Base64.getDecoder().decode(b64))).build()
        } }
        srv.start(); return Triple(srv, gen, dl)
    }

    @Test fun downloadFailureRetriesDownloadOnly() = runBlocking {
        val (srv, gen, dl) = urlServer(dlFails = 2)
        val m = im(srv.url("/v1").toString())
        val bytes = HttpImageGenerator(m, ConnTest.defaultClient, downloadRetryDelayMs = 1).generate("p")
        assertTrue(bytes.isNotEmpty()); assertEquals(1, gen.get(), "只生成一次"); assertEquals(3, dl.get(), "下载试了 3 次")
        srv.close()
    }

    @Test fun downloadAlwaysFailing_noRegeneration_markedMaybeCharged() = runBlocking {
        val (srv, gen, dl) = urlServer(dlFails = 99)
        val m = im(srv.url("/v1").toString())
        val svc = GameImageService(ImageCache(tmp()).also { it.load() }, { m }, CoroutineScope(SupervisorJob()),
            generatorOf = { HttpImageGenerator(it, ConnTest.defaultClient, downloadRetryDelayMs = 1) }, policy = RetryPolicy.images(sleep = {}))
        val counter = GameImageService.DrawCounter()
        val r = svc.drawOnce(GameWord("apple", "苹果", "n."), m, HttpImageGenerator(m, ConnTest.defaultClient, downloadRetryDelayMs = 1), counter)
        assertTrue(r.exceptionOrNull() is MaybeChargedException, r.toString())
        assertTrue(r.exceptionOrNull()!!.message!!.contains("可能已扣费"))
        assertEquals(1, gen.get(), "下载失败不重新生成"); assertEquals(3, dl.get())
        assertEquals(GameImageService.DrawCounts(1, 0, 1, 0, 1), counter.snap())
        srv.close()
    }

    // ———— 8. 超时不重画，记「可能已扣费」 ————
    @Test fun timeoutIsNotRetriedAndCountsAsMaybeCharged() = runBlocking {
        val (srv, gen, _) = urlServer(dlFails = 0, genDelayMs = 1_500)
        val m = im(srv.url("/v1").toString())
        val slow = OkHttpClient.Builder().readTimeout(300, TimeUnit.MILLISECONDS).build()
        val svc = GameImageService(ImageCache(tmp()).also { it.load() }, { m }, CoroutineScope(SupervisorJob()), policy = RetryPolicy.images(sleep = {}))
        val counter = GameImageService.DrawCounter()
        val r = svc.drawOnce(GameWord("apple", "苹果", "n."), m, HttpImageGenerator(m, slow), counter)
        assertTrue(r.exceptionOrNull() is MaybeChargedException, r.toString())
        delay(1_600)
        assertEquals(1, gen.get(), "超时不自动重试"); assertEquals(1, counter.snap().charged); assertEquals(0, counter.snap().retries)
        srv.close()
    }

    @Test fun imageClientWaitsThreeMinutes() {
        assertEquals(180_000, HttpImageGenerator.imageClient.readTimeoutMillis)
        assertEquals(180_000, HttpImageGenerator.imageClient.callTimeoutMillis)
    }

    // ———— 9. 429 / 503 最多重试一次，按 Retry-After 等 ————
    @Test fun busyRetriedOnceHonoringRetryAfter() = runBlocking {
        val (srv, gen, _) = urlServer(dlFails = 0, genCode = 503, retryAfter = "3")
        val m = im(srv.url("/v1").toString())
        val slept = CopyOnWriteArrayList<Long>()
        val svc = GameImageService(ImageCache(tmp()).also { it.load() }, { m }, CoroutineScope(SupervisorJob()), policy = RetryPolicy.images(sleep = { slept += it }))
        val counter = GameImageService.DrawCounter()
        val r = svc.drawOnce(GameWord("apple", "苹果", "n."), m, HttpImageGenerator(m, ConnTest.defaultClient), counter)
        assertTrue(r.isFailure); assertEquals(2, gen.get(), "最多重试一次"); assertEquals(listOf(3_000L), slept.toList())
        assertEquals(GameImageService.DrawCounts(2, 0, 1, 1, 0), counter.snap())
        srv.close()
        val (srv2, gen2, _) = urlServer(dlFails = 0, genCode = 500)
        val m2 = im(srv2.url("/v1").toString())
        svc.drawOnce(GameWord("pear", "梨", "n."), m2, HttpImageGenerator(m2, ConnTest.defaultClient))
        assertEquals(1, gen2.get(), "500 不重试（可能已经画了）")
        srv2.close()
        val p = RetryPolicy.images()
        assertTrue(p.isTransient(AiHttpException(429, "x"))); assertTrue(p.isTransient(AiHttpException(503, "x")))
        assertFalse(p.isTransient(AiHttpException(0, "x"))); assertFalse(p.isTransient(MaybeChargedException("x"))); assertFalse(p.isTransient(java.io.IOException("x")))
        assertEquals(1, p.maxRetries)
    }

    // ———— 13. 请求统计 ————
    @Test fun requestStatsCountPerModelTodayAndTotal() {
        val srv = MockWebServer(); srv.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body("{}").build() }; srv.start()
        val saved = CopyOnWriteArrayList<String>()
        RequestStats.clear(); RequestStats.persist = { saved += it }
        var day = "2026-12-16"; RequestStats.today = { day }
        val cl = OkHttpClient.Builder().addInterceptor(RequestStats.interceptor).build()
        fun post(model: String) = cl.newCall(Request.Builder().url(srv.url("/v1/chat/completions")).post("{\"model\":\"$model\",\"messages\":[]}".toRequestBody("application/json".toMediaType())).build()).execute().close()
        post("stat-a"); post("stat-a"); post("stat-b")
        cl.newCall(Request.Builder().url(srv.url("/dl/x.png")).build()).execute().close()
        val a = RequestStats.counters.value.first { it.model == "stat-a" }
        assertEquals(2, a.todayOn(day)); assertEquals(2, a.total); assertEquals(srv.hostName, a.host)
        assertEquals(1, RequestStats.counters.value.first { it.model == "stat-b" }.total)
        assertEquals(3, RequestStats.counters.value.sumOf { it.total }, "GET（图片下载）不算")
        assertEquals("stat-a", RequestStats.sorted().first().model)
        day = "2026-12-17"
        assertEquals(0, a.todayOn(day)); post("stat-a")
        val a2 = RequestStats.counters.value.first { it.model == "stat-a" }
        assertEquals(1, a2.todayOn(day)); assertEquals(3, a2.total)
        // 存 / 读
        val enc = saved.last(); RequestStats.load(enc); assertEquals(3, RequestStats.counters.value.first { it.model == "stat-a" }.total)
        assertTrue(ConnTest.defaultClient.interceptors.contains(RequestStats.interceptor), "共用客户端都挂上计数")
        RequestStats.clear(); RequestStats.today = { java.time.LocalDate.now().toString() }; RequestStats.persist = {}
        srv.close()
    }

    // ———— 11. AI 重点按文章缓存 ————
    @Test fun focusCacheAsksOncePerArticleVersion() = runBlocking {
        val persisted = HashMap<String, List<String>>()
        val fc = FocusCache { k, v -> persisted[k] = v }
        val calls = AtomicInteger()
        val k = FocusCache.key("a1", 1, listOf("hope", "brave"), "text")
        assertEquals(listOf("brave"), fc.get(k) { calls.incrementAndGet(); listOf("brave") })
        assertEquals(listOf("brave"), fc.get(k) { calls.incrementAndGet(); listOf("x") })
        assertEquals(1, calls.get(), "再次打开不再请求")
        assertEquals(listOf("hope"), fc.get(k, refresh = true) { calls.incrementAndGet(); listOf("hope") }); assertEquals(2, calls.get())
        assertEquals(listOf("hope"), fc.get(k, refresh = true) { null }, "重新生成失败：保留旧结果")
        assertNotEquals(k, FocusCache.key("a1", 2, listOf("hope", "brave"), "text"), "文章改了换 key")
        assertNotEquals(k, FocusCache.key("a1", 1, listOf("hope", "brave"), "text2"))
        assertEquals(k, FocusCache.key("a1", 1, listOf("brave", "hope", "hope"), "text"))
        val k2 = FocusCache.key("a2", 1, listOf("x"), "t")
        assertEquals(emptyList<String>(), fc.get(k2) { null }); assertFalse(fc.has(k2), "失败不缓存")
        val fc2 = FocusCache(); fc2.preload(persisted); assertEquals(listOf("hope"), fc2.get(k) { error("不该请求") })
        val ui = File("src/main/java/app/yejian/english/ui/ArticleScreens.kt").readText()
        assertTrue(ui.contains("\"重新生成\"")); assertTrue(ui.contains("refresh = regen > 0"))
    }

    // ———— 2. 检测结果存旧 key + 新 key；临时结果不盖正式结果 ————
    @Test fun depictCacheSavedUnderBothKeys() {
        val ck = DepictabilityChecker({ null })
        val c = GameCenter(CoroutineScope(SupervisorJob()), { _, _ -> }, GameImageService(ImageCache(tmp()), { null }, CoroutineScope(SupervisorJob())), ck)
        c.rememberDepict(listOf(DepictVerdict("bare|", "bare", true, "r", true, zh = "义bare", scene = "S")))
        assertEquals("S", c.depictCache()["bare|"]!!.scene); assertEquals("S", c.depictCache()["bare|义bare"]!!.scene)
        assertEquals("bare|义bare", c.depictCache()["bare|义bare"]!!.key)
        c.rememberDepict(listOf(DepictVerdict("bare|", "bare", false, "超时", false, provisional = true)))
        assertTrue(c.depictCache()["bare|"]!!.byModel, "临时结果不盖掉模型结果")
        c.rememberDepict(listOf(DepictVerdict("the|", "the", false, "功能词", false)))
        assertNotNull(c.depictCache()["the|"], "规则定下的也存")
    }

    // ———— 1 / 3 / 4. 检测：有图不问、规则能定不问、临时结果下次重问 ————
    @Test fun checkerSkipsDrawnAndRuleWordsAndResendsProvisional() = runBlocking {
        val sent = CopyOnWriteArrayList<String>()
        val ck = DepictabilityChecker({ CheckModel(ConfiguredSenseAi.Target("http://x", "k", "m", "openai", null, false), "p", 3) }, callerOf = { _ -> { msgs ->
            Regex("^\\d+\\. (\\S+)", RegexOption.MULTILINE).findAll(msgs[1].toString().replace("\\n", "\n")).forEach { sent += it.groupValues[1] }; "{\"items\":[]}" } })
        val words = listOf(GameWord("apple", "苹果", "n."), GameWord("the", "", ""), GameWord("of", "", ""), GameWord("lion", "狮子", "n."), GameWord("old", "旧的", "adj."))
        val prov = DepictVerdict(words[4].key, "old", false, "形容词", false, provisional = true)
        val rep = ck.check(words, mapOf(prov.key to prov), hasImage = { it.word == "apple" })
        assertEquals(setOf("lion", "old", "the", "of"), sent.toSet(), "有图的 apple 不发；没释义的功能词 the / of 发一次要释义；临时结果 old 重发")
        assertEquals(DepictabilityChecker.HAS_IMAGE, rep.verdicts.first { it.word == "apple" }.reason)
        assertTrue(rep.verdicts.first { it.word == "lion" }.provisional, "模型没给结果 → 临时")
        assertTrue(rep.verdicts.first { it.word == "the" }.provisional, "模型这次没回（回复看不懂）→ 临时，下次再要一次释义")
        sent.clear()
        val cachedThe = DepictVerdict(words[1].key, "the", false, "功能词，没有具体形象", false, zh = "定冠词")
        ck.check(words.subList(1, 3), mapOf(cachedThe.key to cachedThe))
        assertEquals(listOf("of"), sent.toList(), "拿到过释义的 the 不再发；还没释义的 of 发一次要释义")
    }

    // ———— 5. 释义后补：旧图挪到新 key ————
    @Test fun imageMigratesWhenMeaningArrives() {
        val cache = ImageCache(tmp()).also { it.load() }
        cache.put(GameWord("bare", "", "n."), png)
        assertTrue(cache.all().single().provisional)
        assertEquals("bare|", cache.find(GameWord("bare", "", "n.")))
        assertEquals("bare|裸", cache.find(GameWord("bare", "裸", "n.")))
        assertEquals(1, cache.count); assertTrue(cache.has("bare|裸")); assertFalse(cache.has("bare|"))
        assertFalse(cache.all().single().provisional); assertArrayEquals(png, cache.bytes("bare|裸"))
        val reload = ImageCache(cache.dir).also { it.load() }; assertTrue(reload.has("bare|裸")); assertEquals("裸", reload.all().single().zh)
        // 有正式释义的图不会被挪走
        cache.put(GameWord("bat", "蝙蝠", "n."), png)
        assertNull(cache.find(GameWord("bat", "球棒", "n."))); assertTrue(cache.has("bat|蝙蝠"))
        // 模型临时补的释义画的图：之后词典给了别的写法也直接挪过去
        cache.put(GameWord("tote", "托特包", "n."), png, provisional = true)
        assertEquals("tote|大手提袋", cache.find(GameWord("tote", "大手提袋", "n."))); assertEquals(3, cache.count)
    }
}
