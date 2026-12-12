package app.yejian.english.stage2

import app.yejian.english.ai.fake.*
import app.yejian.english.domain.translation.*
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TranslationRecoveryTest {
    @Test fun switchGranularityOfflineRestartRecover() = runTest {
        val st = DraftStore()
        val p1 = DraftKey("a", 1, Granularity.PARAGRAPH, "p1"); val s1 = DraftKey("a", 1, Granularity.SENTENCE, "s1"); val s2 = DraftKey("a", 1, Granularity.SENTENCE, "s2")
        st.save(p1, "段落译到一半"); st.save(s1, "第一句完成"); st.markDone(s1); st.save(s2, "第二句草稿")
        val ai = FakeTranslationAi(FakeMode.OFFLINE); val tracker = SubmissionTracker()
        val src = "The talks broke down over pay."
        assertNull(tracker.submit(s2) { CritiqueValidator.validate(ai.critique(src, st.get(s2), 1), src, st.get(s2)) })
        assertEquals(0, tracker.errorsCounted); assertTrue(s2 in tracker.awaitingManualRetry)
        // 进程重启
        val (restored, pending) = DraftPersistence.decode(DraftPersistence.encode(st, tracker.awaitingManualRetry))
        assertEquals("段落译到一半", restored.get(p1)); assertEquals("第一句完成", restored.get(s1)); assertEquals("第二句草稿", restored.get(s2))
        assertEquals(1 to 4, restored.progress("a", Granularity.SENTENCE, 4)); assertEquals(0 to 2, restored.progress("a", Granularity.PARAGRAPH, 2))
        assertEquals(setOf(s2), pending) // 不自动补发，等待用户手动继续
        ai.mode = FakeMode.NORMAL
        val t2 = SubmissionTracker()
        val v = t2.submit(s2) { CritiqueValidator.validate(ai.critique(src, "谈判因工资问题破裂。", 1), src, "谈判因工资问题破裂。") }
        assertEquals(Verdict.CORRECT, v!!.overall); assertTrue(t2.awaitingManualRetry.isEmpty())
    }
}
