package app.yejian.english.ai

import app.yejian.english.ai.fake.FakeMode
import app.yejian.english.ai.fake.FakePracticeAi
import app.yejian.english.ai.fake.FakeSenseAi
import app.yejian.english.ai.fake.FakeTranslationAi
import app.yejian.english.ai.ocr.OcrPurpose
import app.yejian.english.ai.ocr.OcrUpload
import app.yejian.english.ai.ocr.UnconfiguredOcrService
import app.yejian.english.ai.web.WebAugment
import app.yejian.english.domain.ai.AiNotConfiguredException
import app.yejian.english.domain.ai.AiSenseRequest
import app.yejian.english.domain.article.ArticleFactory
import app.yejian.english.domain.cards.CardMode
import app.yejian.english.domain.cards.Occurrence
import app.yejian.english.domain.cards.StoredCard
import app.yejian.english.domain.cards.TestPoint
import app.yejian.english.domain.demo.DemoArticle
import app.yejian.english.domain.practice.AttemptKind
import app.yejian.english.domain.practice.PracticeAttempt
import app.yejian.english.domain.practice.PracticeValidator
import app.yejian.english.domain.practice.Validation
import app.yejian.english.domain.prompts.PromptCenter
import app.yejian.english.domain.prompts.PromptTask
import app.yejian.english.domain.translation.ErrorType
import app.yejian.english.domain.translation.Issue
import app.yejian.english.domain.translation.Verdict
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** 批次A 接线测试：未配置抛错、模拟模式才 fake、提示词模板生效、真请求解析与内容校验。 */
class AiWiringTest {
    private fun chatOk(contentJsonEscaped: String) = MockResponse.Builder().addHeader("Content-Type", "application/json")
        .body("{\"choices\":[{\"message\":{\"content\":\"$contentJsonEscaped\"}}]}").build()

    @Test fun unconfiguredThrowsInsteadOfFake() = runBlocking {
        var mode = FakeMode.NORMAL
        val tr = ConfiguredTranslationAi(FakeTranslationAi(), { mode }, { mode = it }, { null }, OkHttpClient())
        assertFalse(tr.isFake)
        assertThrows(AiNotConfiguredException::class.java) { runBlocking { tr.critique("Talks broke down.", "1", 1) } }
        assertThrows(AiNotConfiguredException::class.java) { runBlocking { tr.reference("Talks broke down.") } }
        val pr = ConfiguredPracticeAi(FakePracticeAi(), { mode }, { null }, OkHttpClient())
        val article = ArticleFactory.create("a1", DemoArticle.TITLE, DemoArticle.PARAGRAPHS, false, 0)
        assertThrows(AiNotConfiguredException::class.java) {
            runBlocking { pr.reading(article, article.current.paragraphs.map { it.id }.toSet(), 3) }
        }
        val sense = ConfiguredSenseAi(FakeSenseAi(), { null }, { WebAugment.GatherOutcome(null, "off") }, OkHttpClient())
        assertFalse(sense.isLive)
        assertThrows(AiNotConfiguredException::class.java) {
            runBlocking { sense.contextSense(AiSenseRequest("broke", "break down", "Talks broke down.")) }
        }
        // OCR 未配置明确抛错，不静默替身
        assertThrows(AiNotConfiguredException::class.java) {
            runBlocking { UnconfiguredOcrService().recognize(OcrUpload("a.png", "image/png", ByteArray(1), listOf(1)), OcrPurpose.TEXT) }
        }
    }

    @Test fun fakeOnlyInSimulationModeAndMarked() = runBlocking {
        var mode = FakeMode.SLOW
        val tr = ConfiguredTranslationAi(FakeTranslationAi(), { mode }, { mode = it }, { null }, OkHttpClient())
        assertTrue(tr.isFake)
        mode = FakeMode.LEAKY
        assertTrue(tr.critique("Talks broke down.", "坏了", 1).items.isNotEmpty()) // 替身仅模拟模式
        val sense = ConfiguredSenseAi(FakeSenseAi(FakeMode.LEAKY), { null }, { WebAugment.GatherOutcome(null, "off") }, OkHttpClient())
        assertTrue(sense.isFakeMode); assertFalse(sense.isLive) // 模拟不算已配置
        assertTrue(sense.contextSense(AiSenseRequest("broke", "break down", "Talks broke down.")).isFake)
    }

    @Test fun translationRealRequestAndStrictParse() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            val target = ConfiguredSenseAi.Target(srv.url("/v1").toString(), "k", "m", "custom", null, false)
            var mode = FakeMode.NORMAL
            val tr = ConfiguredTranslationAi(FakeTranslationAi(), { mode }, { mode = it }, { target }, OkHttpClient())
            srv.enqueue(chatOk("{\\\"overall\\\":\\\"SUBSTANTIVE_ERROR\\\",\\\"items\\\":[{\\\"verdict\\\":\\\"SUBSTANTIVE_ERROR\\\",\\\"sourceSpan\\\":\\\"broke down\\\",\\\"draftSpan\\\":\\\"坏了\\\",\\\"errorType\\\":\\\"MEANING\\\",\\\"hintCode\\\":\\\"H_PHRASAL\\\"}]}"))
            val raw = tr.critique("Talks broke down.", "会谈坏了。", 1)
            assertEquals("SUBSTANTIVE_ERROR", raw.overall); assertEquals("broke down", raw.items.single().sourceSpan)
            val sent = srv.takeRequest().body!!.utf8()
            assertTrue(sent.contains("<data")) // 原文/译文在 user 数据块
            srv.enqueue(chatOk("谈判破裂了。"))
            assertEquals("谈判破裂了。", tr.reference("Talks broke down."))
            // 模型乱回：抛错，不假判 CORRECT
            srv.enqueue(chatOk("我觉得挺好的"))
            assertThrows(IllegalStateException::class.java) { runBlocking { tr.critique("Talks broke down.", "1", 1) } }
        } finally { srv.close() }
    }

    @Test fun practiceRealRequestValidated() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            val target = ConfiguredSenseAi.Target(srv.url("/v1").toString(), "k", "m", "custom", null, false)
            val pr = ConfiguredPracticeAi(FakePracticeAi(), { FakeMode.NORMAL }, { target }, OkHttpClient())
            val article = ArticleFactory.create("a1", DemoArticle.TITLE, DemoArticle.PARAGRAPHS, false, 0)
            val covered = article.current.paragraphs.map { it.id }.toSet()
            val seg = article.current.segments.first { it.text.contains("broke down") }
            srv.enqueue(chatOk("[{\\\"type\\\":\\\"DETAIL\\\",\\\"stem\\\":\\\"What happened to the talks about pay?\\\",\\\"options\\\":[\\\"They broke down\\\",\\\"They reached a deal on pay\\\",\\\"They were cancelled\\\"],\\\"answer\\\":0,\\\"distractorReasons\\\":{\\\"1\\\":\\\"原文说没有达成协议\\\",\\\"2\\\":\\\"会谈举行过\\\"},\\\"evidenceSegmentIds\\\":[\\\"${seg.id}\\\"],\\\"explanation\\\":\\\"原文说谈判破裂\\\"}]"))
            val qs = pr.reading(article, covered, 1)
            assertEquals(1, qs.size); assertEquals(0, qs[0].answer)
            assertEquals(Validation.Ok, PracticeValidator.reading(qs[0], article, covered))
            // 与文章无关的题被校验器拒绝 -> 抛错不凑数
            srv.enqueue(chatOk("[{\\\"type\\\":\\\"DETAIL\\\",\\\"stem\\\":\\\"What colour is the submarine?\\\",\\\"options\\\":[\\\"Yellow\\\",\\\"Purple\\\"],\\\"answer\\\":0,\\\"distractorReasons\\\":{\\\"1\\\":\\\"x\\\"},\\\"evidenceSegmentIds\\\":[\\\"${seg.id}\\\"],\\\"explanation\\\":\\\"y\\\"}]"))
            assertThrows(IllegalStateException::class.java) { runBlocking { pr.reading(article, covered, 1) } }
            // 换句题：模板句被拒
            val card = StoredCard("c1", TestPoint("break down", "phr v", "break_down.fail"), CardMode.RECOGNIZE, "谈判破裂",
                listOf(Occurrence("a1", app.yejian.english.domain.article.SpanAnchor(seg.id, 0, 5, 1), "broke down")), "b1")
            srv.enqueue(chatOk("{\\\"sentence\\\":\\\"This is an AI example using break down.\\\",\\\"acceptableMeanings\\\":[\\\"破裂\\\"]}"))
            assertThrows(IllegalStateException::class.java) { runBlocking { pr.paraphrase(card) } }
            srv.enqueue(chatOk("{\\\"sentence\\\":\\\"Peace talks broke down after a week of arguing.\\\",\\\"acceptableMeanings\\\":[\\\"破裂\\\",\\\"没谈拢\\\"]}"))
            assertTrue(pr.paraphrase(card).sentence.contains("broke down"))
            // 错因再练
            val issue = Issue("i1", Verdict.SUBSTANTIVE_ERROR, "broke down", "坏了", ErrorType.MEANING, "固定搭配")
            srv.enqueue(chatOk("{\\\"sentence\\\":\\\"The marriage broke down after years of quarrels.\\\",\\\"keyChecks\\\":[\\\"破裂\\\"]}"))
            assertEquals(listOf("破裂"), pr.errorRetry(issue, "Talks broke down.", "会谈坏了").keyChecks)
        } finally { srv.close() }
    }

    @Test fun promptTemplateActuallyUsedInRequest() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            val prompts = PromptCenter()
            val (v, _) = prompts.saveDraft(PromptTask.FIRST_DRAFT_HINT, "MY-CUSTOM-TUTOR-RULE for {{level}}: judge strictly.")
            val trial = prompts.trialRun(PromptTask.FIRST_DRAFT_HINT, v!!.version,
                mapOf("source" to "s", "draft" to "d", "level" to "CET-6"))
            assertTrue(trial.ok, trial.problems.toString())
            assertTrue(prompts.activate(PromptTask.FIRST_DRAFT_HINT, v.version))
            val target = ConfiguredSenseAi.Target(srv.url("/v1").toString(), "k", "m", "custom", null, false)
            var mode = FakeMode.NORMAL
            val tr = ConfiguredTranslationAi(FakeTranslationAi(), { mode }, { mode = it }, { target }, OkHttpClient(),
                promptProvider = { task, values -> prompts.renderActiveSystem(task, values) })
            srv.enqueue(chatOk("{\\\"overall\\\":\\\"CORRECT\\\",\\\"items\\\":[]}"))
            tr.critique("Talks broke down.", "谈判破裂了。", 1)
            val sent = srv.takeRequest().body!!.utf8()
            assertTrue(sent.contains("MY-CUSTOM-TUTOR-RULE"), sent) // 用户模板真进了 system
            assertTrue(sent.contains("CET-6"))
            // 试运行真校验：未知变量/缺样本不通过
            val (bad, _) = prompts.saveDraft(PromptTask.CONTEXT_SENSE, "Explain {{target}}")
            assertFalse(prompts.trialRun(PromptTask.CONTEXT_SENSE, bad!!.version, emptyMap()).ok)
        } finally { srv.close() }
    }

    @Test fun senseWebFailureMarkedNotWebVersion() = runBlocking {
        val srv = MockWebServer(); srv.start()
        try {
            val target = ConfiguredSenseAi.Target(srv.url("/v1").toString(), "k", "m", "custom", null, true)
            val ai = ConfiguredSenseAi(FakeSenseAi(), { target },
                { WebAugment.GatherOutcome(null, "搜索服务密钥无效") }, OkHttpClient())
            srv.enqueue(chatOk("{\\\"headword\\\":\\\"break down\\\",\\\"contextMeaningZh\\\":\\\"破裂\\\",\\\"evidence\\\":\\\"原句\\\",\\\"senseId\\\":null}"))
            val r = ai.contextSense(AiSenseRequest("broke", "break down", "Talks broke down."))
            assertFalse(r.webUsed); assertFalse(ai.lastWebUsed)
            assertEquals("搜索服务密钥无效", ai.lastWebError); assertNull(ai.lastWeb)
            assertFalse(r.evidence.contains("联网参考"))
        } finally { srv.close() }
    }

    @Test fun practiceAttemptIsDemoJsonCompat() {
        val old = """{"id":"a1","questionId":"q1","kind":"READING","correct":true,"helped":false,"firstAttempt":true}"""
        val decoded = kotlinx.serialization.json.Json.decodeFromString(PracticeAttempt.serializer(), old)
        assertFalse(decoded.isDemo) // 旧 JSON 无 isDemo 默认 false
        val demo = decoded.copy(isDemo = true)
        val round = kotlinx.serialization.json.Json.decodeFromString(PracticeAttempt.serializer(),
            kotlinx.serialization.json.Json.encodeToString(PracticeAttempt.serializer(), demo))
        assertTrue(round.isDemo)
        assertEquals(AttemptKind.READING, round.kind)
    }
}
