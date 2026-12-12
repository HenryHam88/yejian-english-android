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
        assertTrue(r.sourceLabel.contains("内置"))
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

    private fun coord(scope: CoroutineScope, ai: FakeSenseAi, consent: ConsentManager = ConsentManager(), online: Boolean = true) =
        LookupCoordinator(scope, ai, consent) { online }

    @Test fun consentRequiredFirst() = runTest {
        val ai = FakeSenseAi(); val c = coord(this, ai)
        val p = c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!)
        assertTrue(p.ai is AiSenseState.NeedsConsent); assertEquals(0, c.aiCalls)
        c.answerConsent(ConsentDecision.ALLOW_ONCE); advanceUntilIdle()
        assertTrue(c.panel.value!!.ai is AiSenseState.Ready)
        // allow once => next tap asks again
        val p2 = c.tap("s2", 1, s2, wl.lookupAt(s2, idx(s2, "car"))!!)
        assertTrue(p2.ai is AiSenseState.NeedsConsent)
    }
    @Test fun rememberAndRevokeAndServiceChange() = runTest {
        val consent = ConsentManager()
        val c = coord(this, FakeSenseAi(), consent)
        c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!); c.answerConsent(ConsentDecision.REMEMBER_SERVICE); advanceUntilIdle()
        assertTrue(c.tap("s2", 1, s2, wl.lookupAt(s2, idx(s2, "broke"))!!).ai is AiSenseState.Loading)
        advanceUntilIdle()
        val other = coord(this, FakeSenseAi(serviceId = "other"), consent)
        assertTrue(other.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "union"))!!).ai is AiSenseState.NeedsConsent)
        consent.revoke()
        assertTrue(c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "city"))!!).ai is AiSenseState.NeedsConsent)
    }
    @Test fun localOnlyNeverCalls() = runTest {
        val consent = ConsentManager(); val c = coord(this, FakeSenseAi(), consent)
        c.tap("s1", 1, s1, wl.lookupAt(s1, idx(s1, "broke"))!!); c.answerConsent(ConsentDecision.LOCAL_ONLY); advanceUntilIdle()
        assertTrue(c.tap("s2", 1, s2, wl.lookupAt(s2, idx(s2, "broke"))!!).ai is AiSenseState.LocalOnly)
        assertEquals(0, c.aiCalls)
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
