package app.yejian.english.domain

import app.yejian.english.ai.fake.*
import app.yejian.english.domain.dict.*
import app.yejian.english.domain.layout.*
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

    private fun coord(scope: CoroutineScope, ai: FakeSenseAi, @Suppress("UNUSED_PARAMETER") consent: Any? = null, online: Boolean = true, configured: Boolean = true, auto: Boolean = true) =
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
        val consent = ConsentManager().apply { decide("fake-local", ConsentDecision.REMEMBER_SERVICE, 0) }
        val ai = FakeSenseAi(FakeMode.OUT_OF_ORDER); val c = coord(this, ai, consent)
        c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!) // slow
        advanceTimeBy(10)
        val b = c.tap("s2", 1, s2, wl.lookupAt(s2, idx(s2, "broke"))!!) // fast
        advanceUntilIdle()
        val p = c.panel.value!!
        assertEquals(b.requestId, p.requestId)
        assertEquals("（车辆）抛锚，出故障", (p.ai as AiSenseState.Ready).result.contextMeaningZh)
    }
    @Test fun differentContextsNotSharedCacheButSameHits() = runTest {
        val consent = ConsentManager().apply { decide("fake-local", ConsentDecision.REMEMBER_SERVICE, 0) }
        val c = coord(this, FakeSenseAi(), consent)
        c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!); advanceUntilIdle()
        assertEquals("（谈判）破裂", (c.panel.value!!.ai as AiSenseState.Ready).result.contextMeaningZh)
        c.tap("s2", 1, s2, wl.lookupAt(s2, idx(s2, "broke"))!!); advanceUntilIdle()
        assertEquals("（车辆）抛锚，出故障", (c.panel.value!!.ai as AiSenseState.Ready).result.contextMeaningZh)
        assertEquals(2, c.cacheSize())
        val again = c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!)
        assertTrue((again.ai as AiSenseState.Ready).fromCache); assertEquals(2, c.aiCalls)
        // new sentence version => new key
        assertFalse(c.tap("s1", 2, s1, wl.lookupAt(s1, idx(s1, "broke"))!!).ai is AiSenseState.Ready)
    }
    @Test fun offlineNoQueueAndCloseDiscards() = runTest {
        val consent = ConsentManager().apply { decide("fake-local", ConsentDecision.REMEMBER_SERVICE, 0) }
        val off = coord(this, FakeSenseAi(), consent, online = false)
        off.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!); advanceUntilIdle()
        assertTrue(off.panel.value!!.ai is AiSenseState.Failed); assertEquals(0, off.aiCalls)
        val c = coord(this, FakeSenseAi(FakeMode.SLOW), consent)
        c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!); advanceTimeBy(100); c.close(); advanceUntilIdle()
        assertNull(c.panel.value); assertEquals(0, c.cacheSize())
    }
    @Test fun aiFailureKeepsLocal() = runTest {
        val consent = ConsentManager().apply { decide("fake-local", ConsentDecision.REMEMBER_SERVICE, 0) }
        val c = coord(this, FakeSenseAi(FakeMode.OFFLINE), consent)
        c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!); advanceUntilIdle()
        val p = c.panel.value!!; assertTrue(p.ai is AiSenseState.Failed); assertEquals("break down", p.local.entry!!.headword)
    }
    @Test fun popupPlacement() {
        assertEquals(Placement.BELOW, PopupPlacement.place(100, 140, 300, 1000).placement)
        assertEquals(Placement.ABOVE, PopupPlacement.place(800, 840, 300, 1000).placement)
        val r = PopupPlacement.place(400, 700, 500, 900)
        assertEquals(Placement.BOTTOM_SHEET, r.placement); assertTrue(r.scrollBy > 0)
    }
}
