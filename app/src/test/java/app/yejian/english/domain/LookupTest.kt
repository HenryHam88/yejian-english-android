package app.yejian.english.domain

import app.yejian.english.ai.fake.*
import app.yejian.english.domain.dict.*
import app.yejian.english.domain.lookup.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LookupTest {
    private val dict = BuiltinDictionary()
    private val wl = WordLookup(dict)
    private val s1 = "Talks between the union and the city broke down late on Friday."
    private val s2 = "On the way home, Dr. Lee's car broke down on the highway."
    private fun idx(s: String, w: String) = Tokenizer.tokens(s).indexOfFirst { it.text == w }

    @Test fun phraseFirstWithSwitchBack() {
        val r = wl.lookupAt(s1, idx(s1, "broke"))!!
        assertTrue(r.isPhrase); assertEquals("broke down", r.surface); assertEquals("break down", r.entry!!.headword)
        val alt = r.alternatives.last(); assertFalse(alt.isPhrase); assertEquals("break", alt.entry!!.headword)
        assertFalse(r.sourceLabel.contains("自编示例数据"))
    }
    @Test fun tapParticleAlsoFindsPhrase() { assertEquals("break down", wl.lookupAt(s1, idx(s1, "down"))!!.entry!!.headword) }
    @Test fun adjustBoundary() {
        val i = idx(s1, "broke")
        assertEquals("break", wl.lookupRange(s1, i, i)!!.entry!!.headword)
        assertEquals("break down", wl.lookupRange(s1, i, i + 1)!!.entry!!.headword)
    }
    @Test fun commonWords() {
        val s = "The city must address workers' concerns and did not rule out a pay rise; neither side agreed."
        assertEquals("address", wl.lookupAt(s, idx(s, "address"))!!.entry!!.headword)
        assertEquals("rule out", wl.lookupAt(s, idx(s, "rule"))!!.entry!!.headword)
        assertEquals("pay rise", wl.lookupAt(s, idx(s, "pay"))!!.entry!!.headword)
        assertEquals("neither", wl.lookupAt(s, idx(s, "neither"))!!.entry!!.headword)
    }
    @Test fun localLookupFast() {
        val t0 = System.nanoTime(); repeat(200) { wl.lookupAt(s2, idx(s2, "broke")) }
        val perMs = (System.nanoTime() - t0) / 200 / 1_000_000.0
        assertTrue(perMs < 200, "local lookup avg ${perMs}ms")
    }

    private fun coord(scope: CoroutineScope, ai: FakeSenseAi, online: Boolean = true, configured: Boolean = true, auto: Boolean = true) =
        LookupCoordinator(scope, ai, isConfigured = { configured }, autoFetch = { auto }) { online }

    @Test fun autoFetchesWithoutConsentPrompt() = runTest {
        val c = coord(this, FakeSenseAi())
        val p = c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!)
        assertTrue(p.ai is AiSenseState.Loading) // 不再出现「允许本次 / 记住此服务」
        advanceUntilIdle()
        assertTrue(c.panel.value!!.ai is AiSenseState.Ready); assertEquals(1, c.aiCalls)
        assertTrue(c.tap("s2", 1, s2, wl.lookupAt(s2, idx(s2, "car"))!!).ai is AiSenseState.Loading)
    }
    @Test fun notConfiguredShowsSetupHintAndNeverCalls() = runTest {
        val c = coord(this, FakeSenseAi(), configured = false)
        assertTrue(c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!).ai is AiSenseState.NotConfigured)
        c.requestAi(); advanceUntilIdle(); assertEquals(0, c.aiCalls)
    }
    @Test fun manualModeSingleAiButton() = runTest {
        val c = coord(this, FakeSenseAi(), auto = false)
        assertTrue(c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!).ai is AiSenseState.Manual); assertEquals(0, c.aiCalls)
        c.requestAi(); advanceUntilIdle()
        assertTrue(c.panel.value!!.ai is AiSenseState.Ready); assertEquals(1, c.aiCalls)
    }
    @Test fun prefetchAndPersistMakeTapInstant() = runTest {
        val stored = mutableMapOf<LookupKey, app.yejian.english.domain.ai.AiSenseResult>()
        val ai = FakeSenseAi()
        val c = LookupCoordinator(this, ai, store = { k, r -> stored[k] = r }) { true }
        val local = wl.lookupAt(s1, idx(s1, "broke"))!!
        assertTrue(c.prefetch("s1", 1, s1, local)); assertFalse(c.prefetch("s1", 1, s1, local))
        assertTrue((c.tap("s1", 1, s1, local).ai as AiSenseState.Ready).fromCache)
        // 重启后从持久化缓存恢复
        val k = stored.keys.single(); assertEquals(k, SenseCache.parse(SenseCache.kvKey(k)))
        val c2 = LookupCoordinator(this, ai) { true }; c2.preload(stored)
        assertTrue((c2.tap("s1", 1, s1, local).ai as AiSenseState.Ready).fromCache); assertEquals(0, c2.aiCalls)
    }
    @Test fun raceLateResponseDoesNotOverwrite() = runTest {
        val ai = FakeSenseAi(FakeMode.OUT_OF_ORDER); val c = coord(this, ai)
        c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!) // slow
        advanceTimeBy(10)
        val b = c.tap("s2", 1, s2, wl.lookupAt(s2, idx(s2, "broke"))!!) // fast
        advanceUntilIdle()
        val p = c.panel.value!!
        assertEquals(b.requestId, p.requestId)
        assertTrue((p.ai as AiSenseState.Ready).result.contextMeaningZh.isNotBlank())
    }
    @Test fun differentContextsNotSharedCacheButSameHits() = runTest {
        val c = coord(this, FakeSenseAi())
        c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!); advanceUntilIdle()
        val m1 = (c.panel.value!!.ai as AiSenseState.Ready).result.contextMeaningZh
        c.tap("s2", 1, s2, wl.lookupAt(s2, idx(s2, "broke"))!!); advanceUntilIdle()
        val m2 = (c.panel.value!!.ai as AiSenseState.Ready).result.contextMeaningZh
        assertTrue(m1.isNotBlank() && m2.isNotBlank() && m1 != m2) // 不同语境不同义，不背书替身硬编码词表
        assertEquals(2, c.cacheSize())
        val again = c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!)
        assertTrue((again.ai as AiSenseState.Ready).fromCache); assertEquals(2, c.aiCalls)
        // new sentence version => new key
        assertFalse(c.tap("s1", 2, s1, wl.lookupAt(s1, idx(s1, "broke"))!!).ai is AiSenseState.Ready)
    }
    @Test fun offlineNoQueueAndCloseDiscards() = runTest {
        val off = coord(this, FakeSenseAi(), online = false)
        off.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!); advanceUntilIdle()
        assertTrue(off.panel.value!!.ai is AiSenseState.Failed); assertEquals(0, off.aiCalls)
        val c = coord(this, FakeSenseAi(FakeMode.SLOW))
        c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!); advanceTimeBy(100); c.close(); advanceUntilIdle()
        assertNull(c.panel.value); assertEquals(0, c.cacheSize())
    }
    @Test fun aiFailureKeepsLocal() = runTest {
        val c = coord(this, FakeSenseAi(FakeMode.OFFLINE))
        c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!); advanceUntilIdle()
        val p = c.panel.value!!; assertTrue(p.ai is AiSenseState.Failed); assertEquals("break down", p.local.entry!!.headword)
    }

    @Test fun multiPosEntriesAllExposed() {
        val s = "Please address the workers and write the address clearly."
        val r = wl.lookupAt(s, idx(s, "address"))!!
        assertEquals(setOf("v", "n"), r.allEntries.map { it.pos }.toSet())
        assertTrue(r.allSenses.size >= 3)
        assertEquals(r.allEntries.first(), r.entry)
    }
    @Test fun inFlightDedupAndCacheCap() = runTest {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val ai = object : app.yejian.english.domain.ai.SenseAi {
            override val serviceId = "svc"; override val modelId = "m"; override val promptVersion = "v1"
            override suspend fun contextSense(req: app.yejian.english.domain.ai.AiSenseRequest):
                app.yejian.english.domain.ai.AiSenseResult {
                calls.incrementAndGet(); delay(50)
                return app.yejian.english.domain.ai.AiSenseResult(req.headword ?: req.surface, "义", "据")
            }
        }
        val c = LookupCoordinator(this, ai, maxCacheSize = 2) { true }
        val local = wl.lookupAt(s1, idx(s1, "broke"))!!
        val jobs = (1..5).map { async { c.prefetchOrThrow("s1", 1, s1, local) } }
        jobs.awaitAll()
        assertEquals(1, calls.get()) // 在途去重：5 路并发只发 1 次
        assertEquals(1, c.aiCalls)
        // 缓存上限 LRU 淘汰
        c.prefetchOrThrow("s2", 1, s2, wl.lookupAt(s2, idx(s2, "car"))!!)
        c.prefetchOrThrow("s3", 1, s1, wl.lookupAt(s1, idx(s1, "union"))!!)
        assertEquals(2, c.cacheSize())
    }
    @Test fun cacheKeyCompleteAndPersistRoundTrip() {
        val c = LookupCoordinator(CoroutineScope(SupervisorJob()), FakeSenseAi()) { true }
        val local = wl.lookupAt(s1, idx(s1, "broke"))!!
        val k = c.keyOf("s1", 1, s1, local)
        assertEquals("broke down", k.surface); assertEquals("break down", k.headword); assertTrue(k.serviceId.isNotEmpty())
        assertEquals(k, SenseCache.parse(SenseCache.kvKey(k)))
        // 旧 7 字段键仍可解析
        val old = SenseCache.parse("sense:s1|1|0|5|123|m|v1")!!
        assertEquals("s1", old.segmentId); assertEquals("", old.surface)
    }
    @Test fun dictLoadFailureStateVisible() {
        val layered = LayeredDictionary(dict)
        assertTrue(layered.loadState is DictLoadState.Loading)
        layered.markFailed("文件缺失")
        assertTrue(layered.loadState is DictLoadState.Failed)
        assertTrue(layered.sourceLabel.contains("加载失败"))
        assertTrue(DictAssets.loadAllResult({ throw java.io.FileNotFoundException(it) }, dict).isFailure)
    }
}
