package app.yejian.english.stage3

import app.yejian.english.domain.article.ArticleFactory
import app.yejian.english.domain.cards.TestPoint
import app.yejian.english.domain.demo.DemoArticle
import app.yejian.english.domain.practice.*
import app.yejian.english.domain.suggestion.SuggestionGate
import app.yejian.english.domain.translation.ErrorType
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PracticeTest {
    private val bd = TestPoint("break down", "phr v", "break_down.fail")
    private fun pq(s: String, sense: String?, src: String? = null) = ParaphraseQuestion("q1", bd, s, sense, claimedSourceArticleId = src, acceptableMeanings = listOf("谈判破裂|破裂|没谈拢|谈崩"), originCardId = "c1")

    @Test fun a16ParaphraseSameSenseLabelledAndMeaningJudged() {
        val forms = listOf("break down", "broke down", "breaks down", "broken down")
        assertEquals(Validation.Ok, PracticeValidator.paraphrase(pq("Negotiations between the two clubs broke down over the fee.", "break_down.fail"), "break_down.fail", forms, emptySet()))
        assertTrue(PracticeValidator.paraphrase(pq("My car broke down on the motorway.", "break_down.machine"), "break_down.fail", forms, emptySet()) is Validation.Rejected)
        assertTrue(PracticeValidator.paraphrase(pq("Talks broke down.", "break_down.fail", src = "demo"), "break_down.fail", forms, emptySet()) is Validation.Rejected)
        assertTrue(PracticeValidator.paraphrase(pq("Negotiations between the two clubs broke down over the fee.", "break_down.fail"), "break_down.fail", forms, setOf("Negotiations between the two clubs broke down over the fee.")) is Validation.Rejected)
        assertTrue(MeaningJudge.judge("两家俱乐部没谈拢", pq("x", null).acceptableMeanings)); assertTrue(MeaningJudge.judge("谈判破裂了", pq("x", null).acceptableMeanings))
        assertFalse(MeaningJudge.judge("车坏了", pq("x", null).acceptableMeanings))
    }
    @Test fun a17ErrorRetryNewSentenceSeparateRecord() {
        val q = ErrorRetryQuestion("e1", ErrorType.MEANING, "H_POLARITY", "Neither candidate accepted the offer.", "Neither side ruled out another meeting.", "双方都排除了再开会", listOf("都没有|均未|两人都不"))
        assertEquals(Validation.Ok, PracticeValidator.errorRetry(q, emptySet()))
        assertTrue(PracticeValidator.errorRetry(q.copy(sentence = q.originalSource), emptySet()) is Validation.Rejected)
        val gate = SuggestionGate { }
        val s = PracticeSession<ErrorRetryQuestion>(PracticeRequest(PracticeKind.ERROR_RETRY, listOf("i1"), 1, Difficulty.MEDIUM, true), gate) { it.id }
        s.add(q); assertFalse(s.explanationVisible("e1"))
        val a = s.answer("e1", AttemptKind.ERROR_RETEST, MeaningJudge.judge("两位候选人都没有接受", q.keyChecks))
        assertTrue(a.correct); assertEquals(AttemptKind.ERROR_RETEST, a.kind); assertTrue(s.explanationVisible("e1"))
        assertEquals("双方都排除了再开会", q.oldDraft) // 可回看旧译文
        assertThrows(IllegalArgumentException::class.java) { PracticeSession<ErrorRetryQuestion>(PracticeRequest(PracticeKind.ERROR_RETRY, emptyList(), 1, Difficulty.EASY, false), gate) { it.id } }
    }
    @Test fun a18ReadingCoverageEvidenceAndReport() {
        val a = ArticleFactory.create("demo", DemoArticle.TITLE, DemoArticle.PARAGRAPHS, true, 0)
        val p1 = a.current.paragraphs[0].id; val all = a.current.paragraphs.map { it.id }.toSet()
        val s2 = a.current.segments[1].id; val s4 = a.current.segments[3].id
        val detail = ReadingQuestion("r1", ReadingType.DETAIL, "Why did the talks break down?", listOf("Over pay", "Over hours", "Over holidays"), 0, mapOf(1 to "原文未提工时", 2 to "原文未提假期"), listOf(s2), "第二句说明谈判因薪酬破裂")
        assertEquals(Validation.Ok, PracticeValidator.reading(detail, a, setOf(p1)))
        assertEquals("选段练习（1/2 段）", PracticeValidator.coverageLabel(a, setOf(p1))); assertEquals("全文练习", PracticeValidator.coverageLabel(a, all))
        val main = ReadingQuestion("r2", ReadingType.MAIN, "Main idea?", listOf("Talks failed then resumed without a deal yet", "A strike began"), 0, mapOf(1 to "未提罢工"), listOf(s2, s4), "全文讲谈判破裂后仍未达成协议")
        assertTrue(PracticeValidator.reading(main, a, setOf(p1)) is Validation.Rejected); assertEquals(Validation.Ok, PracticeValidator.reading(main, a, all))
        assertTrue(PracticeValidator.reading(detail.copy(distractorReasons = mapOf(1 to "x")), a, all) is Validation.Rejected)
        assertTrue(PracticeValidator.reading(detail.copy(evidenceSegmentIds = listOf("nope")), a, all) is Validation.Rejected)
        assertTrue(PracticeValidator.reading(detail.copy(evidenceSegmentIds = listOf(s4)), a, setOf(p1)) is Validation.Rejected)
        assertTrue(PracticeValidator.reading(detail.copy(options = listOf("Over pay", "Over pay")), a, all) is Validation.Rejected)
        val gate = SuggestionGate { }
        val s = PracticeSession<ReadingQuestion>(PracticeRequest(PracticeKind.READING, listOf(p1), 1, Difficulty.EASY, true), gate) { it.id }
        s.add(detail); s.answer("r1", AttemptKind.READING, correct = false, readingType = ReadingType.DETAIL, full = false)
        assertEquals(1, gate.summary().size) // 只生成建议，未入队
        val voided = s.reportProblem("r1", "证据无效")!!; assertTrue(voided.voided); assertTrue(s.questions.isEmpty())
    }
}

class PracticeValidatorStrengthTest {
    @Test fun templateAndUnrelatedAndBadAnswerRejected() {
        val a = ArticleFactory.create("a1", DemoArticle.TITLE, DemoArticle.PARAGRAPHS, false, 0)
        val all = a.current.paragraphs.map { it.id }.toSet()
        val seg = a.current.segments.first { it.text.contains("broke down") }
        val good = ReadingQuestion("r1", ReadingType.DETAIL, "What happened to the talks about pay?",
            listOf("They broke down", "They reached a deal", "They were cancelled"), 0,
            mapOf(1 to "没达成", 2 to "举行过"), listOf(seg.id), "原文说破裂")
        assertEquals(Validation.Ok, PracticeValidator.reading(good, a, all))
        // 答案不在选项内
        assertTrue(PracticeValidator.reading(good.copy(answer = 5), a, all) is Validation.Rejected)
        // 与文章无关
        assertTrue(PracticeValidator.reading(good.copy(stem = "What colour is the submarine?",
            options = listOf("Yellow", "Purple"), distractorReasons = mapOf(1 to "x")), a, all) is Validation.Rejected)
        // 模板句换句题
        val bd = TestPoint("break down", "phr v", "break_down.fail")
        val tpl = ParaphraseQuestion("q", bd, "This is an AI example using break down.", "break_down.fail",
            acceptableMeanings = listOf("破裂"), originCardId = "c1")
        assertTrue(PracticeValidator.paraphrase(tpl, "break_down.fail", listOf("break down"), emptySet()) is Validation.Rejected)
        // 会话 isDemo 打标传到作答
        val gate = SuggestionGate { }
        val s = PracticeSession<ReadingQuestion>(PracticeRequest(PracticeKind.READING, all.toList(), 1, Difficulty.EASY, true), gate, isDemo = true) { it.id }
        s.add(good)
        assertTrue(s.answer("r1", AttemptKind.READING, true).isDemo)
    }
}
