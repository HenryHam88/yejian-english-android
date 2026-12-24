package app.yejian.english

import app.yejian.english.ai.*
import app.yejian.english.ai.config.ConnTest
import app.yejian.english.domain.importer.SmartPage
import app.yejian.english.domain.importer.SmartRules
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class Review26AgentFixesTest {

    // 1. Timeouts: studyClient has longer timeout while ConnTest.defaultClient stays unchanged
    @Test fun studyClientHasLongerTimeoutsWithoutChangingConnTest() {
        assertEquals(30_000, ConnTest.defaultClient.callTimeoutMillis)
        assertEquals(25_000, ConnTest.defaultClient.readTimeoutMillis)
        assertTrue(studyClient.readTimeoutMillis >= 120_000)
        assertTrue(studyClient.callTimeoutMillis >= 240_000)
        assertTrue(studyClient.interceptors.contains(RequestStats.interceptor))
    }

    // 2. Specific plain Chinese errors without leaking secrets or forbidden words
    @Test fun errorFormattingIsSpecificAndSafe() {
        val forbidden = listOf("中转站", "relay", "8443", "9443", "proxy")
        val cases = listOf(
            formatAgentError(StudyTruncatedException("length"), "整理") to "截断",
            formatAgentError(StudyHttpException(401, "Invalid key sk-secret12345678"), "通读") to "401",
            formatAgentError(StudyHttpException(429, "Rate limit"), "整理") to "429",
            formatAgentError(StudyHttpException(502, "Bad gateway"), "整理") to "502",
            formatAgentError(StudyHttpException(400, "Bearer abcdefgh12345678 bad param"), "整理") to "400",
            formatAgentError(SocketTimeoutException("timeout"), "整理") to "超时",
            formatAgentError(UnknownHostException("api.example.com"), "通读") to "无法解析",
            formatAgentError(SmartRules.InvalidModelOutputException("bad"), "整理") to "JSON",
            formatAgentError(SerializationException("missing field"), "通读") to "结构",
            formatAgentError(SocketTimeoutException("timeout"), "识别") to "OCR 识别失败"
        )
        for ((msg, expected) in cases) {
            assertTrue("Expected $expected in $msg", msg.contains(expected))
            assertFalse("Should not leak secret in $msg", msg.contains("sk-secret12345678"))
            assertFalse("Should not leak bearer token in $msg", msg.contains("abcdefgh12345678"))
            for (bad in forbidden) {
                assertFalse("Forbidden word $bad in $msg", msg.contains(bad, ignoreCase = true))
            }
        }
    }

    // 3. Resume does not duplicate outline summary or tool traces within same user turn
    @Test fun resumeDoesNotDuplicateSummaryOrToolTraces() {
        var c = Conversation(turns = listOf(Turn(true, "整理这 6 页")))
        c = c.sayOnce("共发现 2 篇阅读文章。")
        c = c.sayOnce("工具 · 查找文章 · 已查阅 2 篇的索引")
        // Simulated resume of the same user turn
        c = c.sayOnce("共发现 2 篇阅读文章。")
        c = c.sayOnce("工具 · 查找文章 · 已查阅 2 篇的索引")
        assertEquals(1, c.turns.count { !it.user && it.text == "共发现 2 篇阅读文章。" })
        assertEquals(1, c.turns.count { !it.user && it.text == "工具 · 查找文章 · 已查阅 2 篇的索引" })
        // A new user turn allows the same text again if needed
        c = c.copy(turns = c.turns + Turn(true, "再查一次")).sayOnce("工具 · 查找文章 · 已查阅 2 篇的索引")
        assertEquals(2, c.turns.count { !it.user && it.text == "工具 · 查找文章 · 已查阅 2 篇的索引" })
    }

    // 4. Bad output is never cached and concurrent requests only reject their own key
    @Test fun badModelOutputNotCachedAndConcurrentKeysIsolated() = runBlocking {
        val items = AgentDocument.evidence(listOf(
            SmartPage("p1", "a.pdf", 1, "First article line."),
            SmartPage("p2", "b.pdf", 1, "Second article line."),
            SmartPage("p3", "c.pdf", 1, "Third article line.")
        ))
        val index = items.associateBy { it.num }
        val cache = mutableMapOf<String, String>()
        val lock = Mutex()

        suspend fun validatedAsk(key: String, raw: String, parse: (String) -> Any): Any {
            val parsed = parse(raw)
            lock.withLock { cache[key] = raw }
            return parsed
        }

        val refs = listOf(
            OutlineRef(1, "A1", body = listOf(1)) to """{"paragraphs":["First article line."]}""",
            OutlineRef(2, "A2", body = listOf(2)) to """{"wrong_field": 123}""",
            OutlineRef(3, "A3", body = listOf(3)) to """{"paragraphs":["Third article line."]}"""
        )
        val results = refs.map { (ref, response) ->
            async {
                runCatching {
                    AgentDocument.rebuildValidated(ref, index, "", 6000, false) { _, _, parse ->
                        validatedAsk(ref.title, response, parse)
                    }
                }
            }
        }.awaitAll()

        assertTrue(results[0].isSuccess)
        assertTrue(results[1].isFailure)
        assertTrue(results[2].isSuccess)
        assertTrue("A1" in cache)
        assertFalse("Bad A2 output must not be cached", "A2" in cache)
        assertTrue("A3" in cache)
    }

    // 5. Bookshelf selection accumulates readable and clear resets catalog/writable consistently
    @Test fun bookshelfSelectionAccumulatesAndClearsConsistently() {
        val g0 = Grant(destination = "default", readable = setOf("a1"), catalog = setOf("s1"), writable = setOf("s1"))
        val g1 = addReadableGrant(g0, setOf("a2", "a3"))
        assertEquals(setOf("a1", "a2", "a3"), g1.readable)
        val g2 = clearReadableGrant(g1)
        assertTrue(g2.readable.isEmpty())
        assertTrue(g2.catalog.isEmpty())
        assertTrue(g2.writable.isEmpty())
    }

    // 6. Typing destination name does not flood undo history or create empty ChangeSet
    @Test fun typingDestinationDoesNotFloodHistoryOrCreateEmptyPlan() {
        var c = Conversation(grant = Grant(destination = "", create = true))
        for (i in 1..15) {
            c = c.updateDestination("新空间".take(1) + i)
        }
        assertNull("Must not create empty ChangeSet when plan is null", c.plan)
        assertTrue("Must not push undo history", c.past.isEmpty())
        assertEquals("新15", c.pendingNewSpace)

        val row = Proposal(title = "Test", paragraphs = listOf("Hello world."))
        val existingPlan = ChangeSet(grant = c.grant, spaceVersion = "", rows = listOf(row))
        var c2 = c.copy(plan = existingPlan)
        for (i in 1..12) {
            c2 = c2.updateDestination("Space $i")
        }
        assertEquals("Space 12", c2.plan!!.newSpace)
        assertTrue("Typing must not push undo history even with existing plan", c2.past.isEmpty())
    }

    // 7. Splitting a proposal splits original and refs appropriately
    @Test fun splitProposalSplitsOriginalAndRefs() {
        val r = Proposal(
            title = "Combined",
            paragraphs = listOf("First para.", "Second para.", "Third para.", "Fourth para."),
            original = "First para.\nSecond para.\nThird para.\nFourth para.",
            refs = listOf("p1#1", "p1#2", "p1#3", "p1#4"),
            extras = mapOf("题目" to "Q1")
        )
        val (a, b) = AgentDocument.splitProposal(r, "Part One", "2026-06", r.paragraphs, 2)
        assertEquals(listOf("First para.", "Second para."), a.paragraphs)
        assertEquals(listOf("Third para.", "Fourth para."), b.paragraphs)
        assertEquals("First para.\nSecond para.", a.original)
        assertEquals("Third para.\nFourth para.", b.original)
        assertEquals("仅排版变化", AgentDocument.difference(a.original, a.paragraphs.joinToString("\n")))
        assertEquals("仅排版变化", AgentDocument.difference(b.original, b.paragraphs.joinToString("\n")))
        assertEquals(listOf("p1#1", "p1#2"), a.refs)
        assertEquals(listOf("p1#3", "p1#4"), b.refs)
        assertEquals(mapOf("题目" to "Q1"), a.extras)
        assertTrue(b.extras.isEmpty())
    }

    // 8. Undo / Redo clears focus so missing focused row never crashes send()
    @Test fun undoAndRedoClearFocus() {
        val g = Grant(destination = "default")
        val p1 = Proposal(key = "k1", title = "A", paragraphs = listOf("Body A"))
        val p2 = Proposal(key = "k2", title = "B", paragraphs = listOf("Body B"))
        val plan1 = ChangeSet(grant = g, spaceVersion = "v1", rows = listOf(p1))
        val plan2 = ChangeSet(grant = g, spaceVersion = "v1", rows = listOf(p1, p2))
        val c = Conversation(grant = g, plan = plan2, past = listOf(plan1), focus = "k2")
        val undone = c.undoDraft()
        assertEquals(plan1, undone.plan)
        assertEquals("", undone.focus)
        val redone = undone.copy(focus = "k1").redoDraft()
        assertEquals(plan2, redone.plan)
        assertEquals("", redone.focus)
    }

    // 9. Conversation serialization preserves new fields for idempotent recovery
    @Test fun conversationRoundTripPreservesNewFields() {
        val c = Conversation(
            lastError = "请求超时（整理）。",
            pendingNewSpace = "四级真题",
            pendingRenameTo = "新名称",
            proposedPlan = "建议分成 2 篇"
        )
        val restored = agentJson.decodeFromString<Conversation>(agentJson.encodeToString(c))
        assertEquals(c, restored)
    }

    // 10. Streaming finish_reason: empty string does not end stream; length reports truncation
    @Test fun streamFinishReasonHandlesEmptyAndLength() {
        val normal = sequenceOf(
            """data: {"choices":[{"delta":{"content":"{\"ok\":"},"finish_reason":""}]}""",
            """data: {"choices":[{"delta":{"content":"true}"},"finish_reason":"stop"}]}""",
            "data: [DONE]"
        )
        assertEquals("""{"ok":true}""", readChat(normal) {})

        val truncated = sequenceOf(
            """data: {"choices":[{"delta":{"content":"{\"ok\":tru"},"finish_reason":"length"}]}""",
            "data: [DONE]"
        )
        val truncErr = runCatching { readChat(truncated) {} }.exceptionOrNull()
        assertTrue(truncErr is StudyTruncatedException)

        val incomplete = sequenceOf(
            """data: {"choices":[{"delta":{"content":"partial"},"finish_reason":""}]}"""
        )
        val incErr = runCatching { readChat(incomplete) {} }.exceptionOrNull()
        assertTrue(incErr is StudyStreamException)
        assertEquals("incomplete", (incErr as StudyStreamException).code)

        val nonStreamTrunc = """{"choices":[{"message":{"content":"partial"},"finish_reason":"length"}]}"""
        assertTrue(runCatching { readChatResponseJson(nonStreamTrunc) }.exceptionOrNull() is StudyTruncatedException)
    }

    // 11. SmartRules.jsonObject handles missing braces, prose braces, code fences, and string braces
    @Test fun smartRulesJsonObjectIsRobust() {
        assertTrue(
            runCatching { SmartRules.jsonObject("抱歉，我无法整理这些内容") }.exceptionOrNull()
                is SmartRules.InvalidModelOutputException
        )
        assertTrue(
            runCatching { SmartRules.jsonObject("{\"summary\":\"unclosed") }.exceptionOrNull()
                is SmartRules.InvalidModelOutputException
        )
        val withProseBraces = """说明 {仅供参考}：
```json
{"summary":"完成","note":"含 } 花括号"}
```
附注 {结束}"""
        val obj = SmartRules.jsonObject(withProseBraces)
        assertEquals("完成", obj["summary"]?.toString()?.trim('"'))
        assertEquals("含 } 花括号", obj["note"]?.toString()?.trim('"'))
    }

    // 12. Look-first / propose-plan-and-wait intent detection and advice parsing
    @Test fun inspectFirstIntentAndAdviceWork() {
        assertTrue(AgentDocument.isInspectOnlyRequest("你可以先查看，然后你觉得怎么整理"))
        assertTrue(AgentDocument.isInspectOnlyRequest("先帮我看看里面有什么内容，给个整理方案"))
        assertTrue(AgentDocument.isInspectOnlyRequest("先别整理，说说怎么分篇比较好"))
        assertTrue(AgentDocument.isInspectOnlyRequest("看看这份资料里有什么，帮我分一下"))
        assertTrue(AgentDocument.isInspectOnlyRequest("按套卷分篇，保留英文原标题，题解单放"))
        assertFalse(AgentDocument.isInspectOnlyRequest("好，开始整理"))
        assertFalse(AgentDocument.isInspectOnlyRequest("直接整理吧"))
        assertFalse(AgentDocument.isInspectOnlyRequest("按方案开始整理"))
        assertFalse(AgentDocument.isInspectOnlyRequest("按这个方案生成草稿"))
        assertFalse(AgentDocument.isInspectOnlyRequest("好的", hasProposedPlan = true))
        assertTrue(AgentDocument.isInspectOnlyRequest("把第二篇去掉", hasProposedPlan = true))
        assertFalse(formatAgentError(IllegalArgumentException("Failed requirement."), "通读").contains("Failed requirement"))

        val advice = AgentDocument.decodeAdvice("""{"summary":"共有 6 页四级阅读真题","plan":"建议分成 3 篇，题解单放","question":"是否按此方案开始整理？"}""")
        val formatted = AgentDocument.formatAdvice(advice)
        assertTrue(formatted.contains("共有 6 页四级阅读真题"))
        assertTrue(formatted.contains("建议分成 3 篇"))
        assertTrue(formatted.contains("是否按此方案开始整理？"))

        val bigPages = (1..20).map { SmartPage("f", "doc.pdf", it, "Word ".repeat(400)) }
        val preview = AgentDocument.inspectMaterials(AgentDocument.evidence(bigPages), 3000)
        assertTrue(preview.length <= 3000)
    }

    // 10. Outline normalization resolves non-body overlaps & structural markers while catching real missing/conflicting body
    @Test fun outlineNormalizeAndDiagnoseProtectRealContent() {
        val sample = """
            Passage One
            The Secret Life of Urban Trees
            Trees in cities do far more than provide shade.
            1. What is the main idea?
            Passage Two
            Why We Forget Names
            Forgetting a name is common.
            答案与解析
            1. B 文章讲城市树木的益处。
        """.trimIndent()
        val items = AgentDocument.evidence(listOf(SmartPage("p1", "paste", 1, sample)))
        // Real-model failure pattern: line 9 in both 答案 and 解析, line 1/5/8 omitted from excluded, placeholder group
        val raw = OutlinePlan(
            summary = "共整理 2 篇，第8条为栏目标题。",
            articles = listOf(
                OutlineRef(1, "The Secret Life of Urban Trees", group = "未标注年月与套卷", body = listOf(3),
                    other = mapOf("标题" to listOf(2), "题目" to listOf(4), "答案" to listOf(9), "解析" to listOf(9))),
                OutlineRef(2, "Why We Forget Names", group = "未注明", body = listOf(7),
                    other = mapOf("标题" to listOf(6), "来源" to listOf(1)))
            ),
            excluded = mapOf("排除原因" to emptyList())
        )
        val norm = AgentDocument.normalizeOutline(raw, items)
        assertTrue("Expected no diagnostics, got: " + AgentDocument.diagnoseOutline(norm, items),
            AgentDocument.diagnoseOutline(norm, items).isEmpty())
        AgentDocument.validate(norm, items)
        assertEquals("", norm.articles[0].group)
        assertEquals("", norm.articles[1].group)
        assertEquals(listOf(9), norm.articles[0].other["答案"])
        assertNull(norm.articles[0].other["解析"])
        assertFalse("Summary must not leak internal line ref", norm.summary.contains("第8条"))

        // Real missing prose line (line 7) MUST be diagnosed, NOT silently excluded
        val missingProse = raw.copy(articles = listOf(raw.articles[0]))
        val normMissing = AgentDocument.normalizeOutline(missingProse, items)
        val diagMissing = AgentDocument.diagnoseOutline(normMissing, items)
        assertTrue("Missing prose must trigger diagnostic", diagMissing.any { "[7]" in it })

        // Cross-article body conflict MUST be diagnosed
        val conflictBody = raw.copy(articles = listOf(
            raw.articles[0],
            raw.articles[1].copy(body = listOf(3, 7))
        ))
        val normConflict = AgentDocument.normalizeOutline(conflictBody, items)
        val diagConflict = AgentDocument.diagnoseOutline(normConflict, items)
        assertTrue("Body conflict must trigger diagnostic", diagConflict.any { "[3]" in it })
    }

    // 11. Deterministic paragraph assembly merges mid-sentence OCR wraps without inventing text
    @Test fun deterministicAssemblyMergesOcrWrapsAndPreservesParagraphs() {
        val merged = AgentDocument.assembleParagraphs(listOf(
            "A) Mr. Smith worked",
            "15 hours a day.",
            "Second paragraph starts here."
        ))
        assertEquals(listOf("A) Mr. Smith worked 15 hours a day.", "Second paragraph starts here."), merged)

        val multi = AgentDocument.assembleParagraphs(listOf(
            "Honeybees remember landmarks and the position of the sun.",
            "When the sky is cloudy, they rely on familiar objects."
        ))
        assertEquals(2, multi.size)
        assertEquals("未标注年月与套卷".let(AgentDocument::cleanGroup), "")
        assertEquals("2026春季精读", AgentDocument.cleanGroup("2026春季精读"))
    }

    // 12. ChatThinking recognizes deepseek-v4-1-flash-1214 and sends max effort
    @Test fun chatThinkingRecognizesDeepseekV4FlashDated() {
        val levels = chatLevels("custom", "deepseek-v4-1-flash-1214")
        assertTrue("Expected max level for deepseek-v4-1-flash-1214", levels.any { it.id == "max" })
        val t = ConfiguredSenseAi.Target("https://example.org", "", "deepseek-v4-1-flash-1214", "custom", "max", false)
        val body = studyBody(t, app.yejian.english.ai.config.ChatRequest.userText("hi"), null, true)
        assertEquals("max", body["reasoning_effort"]!!.jsonPrimitive.content)
        assertEquals("enabled", body["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    // 13. OcrText cleans DeepSeek OCR layout role tags and bare role prefixes without corrupting English prose
    @Test fun ocrTextCleansRoleLabelsAndPreservesProse() {
        val rawWithTags = "<｜ref｜>header<｜/ref｜><｜det｜>[[10,10,200,40]]<｜/det｜>\n12/25/26\n" +
            "<｜ref｜>title<｜/ref｜><｜det｜>[[10,50,500,90]]<｜/det｜>\nPassage One: The Secret of Singing Sand Dunes\n" +
            "<｜ref｜>text<｜/ref｜><｜det｜>[[10,100,500,300]]<｜/det｜>\nIn roughly thirty-five deserts around the world, sand dunes hum."
        val cleaned = app.yejian.english.ai.ocr.OcrText.clean(rawWithTags)
        assertFalse("Should not contain role label 'text': $cleaned", cleaned.contains("text In"))
        assertFalse("Should not contain role label 'title': $cleaned", cleaned.contains("title Passage"))
        assertTrue(cleaned.contains("Passage One: The Secret of Singing Sand Dunes"))
        assertTrue(cleaned.contains("In roughly thirty-five deserts around the world, sand dunes hum."))

        val bare = "header 12/25/26, 12:27 AM\ntitle Passage One: Singing Sand Dunes\ntext In roughly thirty-five deserts...\nText messages are common."
        val cleanedBare = app.yejian.english.ai.ocr.OcrText.clean(bare)
        assertFalse(cleanedBare.contains("text In"))
        assertFalse(cleanedBare.contains("title Passage"))
        assertTrue(cleanedBare.contains("In roughly thirty-five deserts..."))
        assertTrue("Normal sentence starting with 'Text ' must be preserved", cleanedBare.contains("Text messages are common."))
    }

    // 14. Footnote markers are removed deterministically without touching real numbers
    @Test fun footnoteMarkersCleanedWithoutTouchingRealNumbers() {
        assertEquals("Introducing dung beetles into fresh cow pats in the pasture.",
            AgentDocument.cleanFootnoteMarkers("Introducing dung1 beetles into fresh cow pats2 in the pasture."))
        assertEquals("consumption of a low-calorie yet balanced diet",
            AgentDocument.cleanFootnoteMarkers("consumption of a low-calorie∗ yet balanced diet"))
        assertEquals("CO2 and H2O at 30 cm in the 1990s using html5 and utf8",
            AgentDocument.cleanFootnoteMarkers("CO2 and H2O at 30 cm in the 1990s using html5 and utf8"))
    }

    // 15. Source-grounded titles are not flagged AI 拟题; truly invented titles keep the flag
    @Test fun sourceGroundedTitlesNotFlaggedAiTitle() = runBlocking {
        val items = AgentDocument.evidence(listOf(
            SmartPage("p1", "exam.pdf", 1, "Passage One: How Maps Shape What We\nNotice\nEvery map is an argument about what matters.\nAdapted from ‘The Serious Search for an Anti-Aging Pill’.\nNo treatment slows aging yet.")
        ))
        val index = items.associateBy { it.num }
        val refFromSource = OutlineRef(1, "How Maps Shape What We Notice", body = listOf(3), risk = "AI拟题")
        val p1 = AgentDocument.assembleGrounded(refFromSource, index, false) { _, _, _ -> error("no ask") }
        assertTrue("Wrapped source title must not be flagged AI拟题: ${p1.issues}", p1.issues.none { "拟题" in it })

        val refAdapted = OutlineRef(2, "The Serious Search for an Anti-Aging Pill", body = listOf(5), risk = "AI拟题；图表缺失")
        val p2 = AgentDocument.assembleGrounded(refAdapted, index, false) { _, _, _ -> error("no ask") }
        assertTrue("Adapted source title must not be flagged AI拟题: ${p2.issues}", p2.issues.none { "拟题" in it })
        assertTrue("Model free-text risk goes to notes, not blocking issues: notes=${p2.notes} issues=${p2.issues}", p2.notes.any { "图表缺失" in it } && p2.issues.isEmpty())

        val refInvented = OutlineRef(3, "Completely Invented Reading Title", body = listOf(3))
        val p3 = AgentDocument.assembleGrounded(refInvented, index, false) { _, _, _ -> error("no ask") }
        assertTrue("Reasonable invented title belongs in notes, not blocking issues: notes=${p3.notes} issues=${p3.issues}", p3.notes.any { "拟题" in it } && p3.issues.none { "拟题" in it })
    }

    // 16. Gap-fill (七选五) passages are restored into readable prose from source options + answers
    @Test fun gapFillPassageRestoredFromOptionsAndAnswers() = runBlocking {
        val text = """
            Building a steady reading habit rarely happens by accident. ___36___ Many learners quit early.
            Start with material where you know most words. ___37___ Working memory stays focused.
            A. Choose a fixed daily slot.
            C. The biggest obstacle is picking texts that are too difficult.
            D. Comfort with vocabulary lets you follow ideas naturally.
            七选五：36. C  37. D
        """.trimIndent()
        val items = AgentDocument.evidence(listOf(SmartPage("p1", "gaokao.pdf", 1, text)))
        val index = items.associateBy { it.num }
        val ref = OutlineRef(1, "Building a Steady Reading Habit", body = listOf(1, 2),
            other = mapOf("题目" to listOf(3, 4, 5), "答案" to listOf(6)))
        val p = AgentDocument.assembleGrounded(ref, index, false) { _, _, _ -> error("no ask") }
        assertFalse("Blanks should be restored", p.paragraphs.joinToString(" ").contains("___36___"))
        assertTrue(p.paragraphs[0].contains("The biggest obstacle is picking texts that are too difficult."))
        assertTrue(p.paragraphs[1].contains("Comfort with vocabulary lets you follow ideas naturally."))
        assertTrue("Restored gap-fill must not trigger verify diff warning: ${p.issues}", p.issues.none { "差异" in it })
    }

    // 17. PageQuality classifies pure text pages and Chinese answer pages as TEXT (not MIXED)
    @Test fun pageQualityClassifiesDigitalAndChinesePagesAsText() {
        val digitalShort = app.yejian.english.domain.importer.SourcePage(2, "1. A 2. B", imageAvailable = false)
        assertEquals(app.yejian.english.domain.importer.PageKind.TEXT, digitalShort.kind)
        val chineseAnswer = app.yejian.english.domain.importer.SourcePage(2,
            "答案与解析\n1. A 解析：第一段指出地铁图为了方便乘客一目了然地看到换乘站，牺牲了精确地理距离。",
            imageAvailable = true)
        assertEquals(app.yejian.english.domain.importer.PageKind.TEXT, chineseAnswer.kind)
    }

    // 18. Proposal advice drops optional translation follow-up questions
    @Test fun formatAdviceDropsOptionalTranslationQuestion() {
        val advice = ProposalAdvice("概览", "分成两篇。", "是否需要为这两篇短文补充中文译文？")
        val formatted = AgentDocument.formatAdvice(advice)
        assertFalse("Optional translation question should be stripped: $formatted", formatted.contains("补充中文译文"))
    }

    // 19. Deterministic mergeOutlines preserves all line IDs and merges cross-batch continuations
    @Test fun mergeOutlinesCombinesBatchesAndCrossBatchContinuations() {
        val items = AgentDocument.evidence(listOf(
            SmartPage("p1", "big.pdf", 1, "Article One\nFirst sentence ends mid"),
            SmartPage("p2", "big.pdf", 2, "sentence here.\nArticle Two\nSecond body.")
        ))
        val index = items.associateBy { it.num }
        val b1 = OutlinePlan("批1", listOf(OutlineRef(1, "Article One", body = listOf(2), other = mapOf("标题" to listOf(1)))), mapOf("页眉" to emptyList()))
        val b2 = OutlinePlan("批2", listOf(
            OutlineRef(1, "Article One Continuation", body = listOf(3)),
            OutlineRef(2, "Article Two", body = listOf(5), other = mapOf("标题" to listOf(4)))
        ))
        val merged = AgentDocument.mergeOutlines(listOf(b1, b2), index)
        AgentDocument.validate(merged, items)
        assertEquals(2, merged.articles.size)
        assertEquals(listOf(2, 3), merged.articles[0].body)
        assertEquals(1, merged.articles[0].number)
        assertEquals(2, merged.articles[1].number)
    }

    // 20. sanitizeModelRisk strips internal batch wording while preserving genuine content issues
    @Test fun sanitizeModelRiskStripsInternalBatchPhrases() {
        assertEquals("", AgentDocument.sanitizeModelRisk("AI拟题；正文在本批末尾截断，后续需续接；跨页续文"))
        assertEquals("题干流程图缺失", AgentDocument.sanitizeModelRisk("标题取自来源说明；本批末尾正文未完，后续跨页续文需并入本篇；题干流程图缺失"))
    }

    // 21. mergeOutlines deduplicates repeated passages and unions their questions/answers
    @Test fun mergeOutlinesDeduplicatesRepeatedPassagesAndUnionsExtras() {
        val body1 = "Urban trees lower summer street temperatures by shading asphalt and releasing moisture through their leaves."
        val items = AgentDocument.evidence(listOf(
            SmartPage("p1", "doc.pdf", 1, "Urban Trees\n$body1\nQ1. How do trees cool streets?\n1. A"),
            SmartPage("p2", "doc.pdf", 2, "Urban Trees\n$body1\nQ2. What do leaves release?\n2. B")
        ))
        val index = items.associateBy { it.num }
        val p1 = OutlinePlan("批1", listOf(OutlineRef(1, "Urban Trees", body = listOf(2), other = mapOf("标题" to listOf(1), "题目" to listOf(3), "答案" to listOf(4)))))
        val p2 = OutlinePlan("批2", listOf(OutlineRef(1, "Urban Trees", body = listOf(6), other = mapOf("标题" to listOf(5), "题目" to listOf(7), "答案" to listOf(8)))))
        val merged = AgentDocument.mergeOutlines(listOf(p1, p2), index)
        AgentDocument.validate(merged, items)
        assertEquals("Duplicate passage should be merged into 1", 1, merged.articles.size)
        assertEquals(listOf(3, 7), merged.articles[0].other["题目"])
        assertEquals(listOf(4, 8), merged.articles[0].other["答案"])
    }

    // 22. assembleParagraphs does not split mid-sentence before a number like "60." and ReadingFlow ignores excerpt-end
    @Test fun assembleParagraphsKeepsMidSentenceNumberAndReadingFlowChecksRealBreaks() {
        val merged = AgentDocument.assembleParagraphs(listOf(
            "Team, which re-employed any of the early retired who wanted to go on working up to the age of",
            "60. An employee who joined Skill Team at the age of 55 worked part-time."
        ))
        assertEquals(1, merged.size)
        assertTrue(merged[0].contains("up to the age of 60. An employee"))
        assertTrue(app.yejian.english.domain.importer.ReadingFlow.warnings(merged).isEmpty())

        // Final line of an excerpt ending mid-sentence must NOT trigger blocking break warning
        assertTrue(app.yejian.english.domain.importer.ReadingFlow.warnings(listOf(
            "First complete paragraph.",
            "Excerpt ends mid-sentence on the last line of"
        )).isEmpty())

        // Real break between two paragraphs MUST still be flagged
        assertTrue(app.yejian.english.domain.importer.ReadingFlow.warnings(listOf(
            "First paragraph broken right after of",
            "second paragraph continues it."
        )).any { "句中断开" in it })
    }

    // 23. extractCleanTitle drops subtitle/blurb while preserving wrapped two-column titles
    @Test fun extractCleanTitleDropsBlurbAndKeepsWrappedTitle() {
        val clean = AgentDocument.extractCleanTitle(
            listOf("Science in 16th-century London", "The Jewel House, a new book by historical researcher and author", "Deborah Harkness"),
            "Science in 16th-century London"
        )
        assertEquals("Science in 16th-century London", clean)

        val wrapped = AgentDocument.extractCleanTitle(
            listOf("Passage One: How Maps Shape What We", "Notice"),
            "How Maps Shape What We Notice"
        )
        assertEquals("Passage One: How Maps Shape What We Notice", wrapped)
    }

    // 24. 单独成行的 Passage One / Passage Two 篇章标记不应成为标题；同行的 "Passage One: ..." 保持不变
    @Test fun extractCleanTitleDropsStandalonePassageLabelLine() {
        assertEquals("How Bees Find Their Way", AgentDocument.extractCleanTitle(listOf("Passage One", "How Bees Find Their Way"), "How Bees Find Their Way"))
        assertEquals("The History of Paper", AgentDocument.extractCleanTitle(listOf("Passage Two", "The History of Paper"), "Passage Two The History of Paper"))
        assertEquals("How Bees Find Their Way", AgentDocument.extractCleanTitle(listOf("Passage One"), "How Bees Find Their Way"))
        assertEquals("Passage One: How Maps Shape What We Notice", AgentDocument.extractCleanTitle(listOf("Passage One: How Maps Shape What We Notice"), "How Maps Shape What We Notice"))
        assertEquals("Article 1: Designing Quieter Cities", AgentDocument.extractCleanTitle(listOf("Article 1: Designing Quieter Cities"), "Designing Quieter Cities"))
    }

    // 25. 行尾连字符换行拼接后不留空格，且校验视为排版变化
    @Test fun assembleParagraphsJoinsHyphenatedLineBreaks() {
        val merged = AgentDocument.assembleParagraphs(listOf(
            "Commercial seed catalogs often favor varieties bred for long-",
            "distance shipping rather than local flavor."
        ))
        assertEquals(listOf("Commercial seed catalogs often favor varieties bred for long-distance shipping rather than local flavor."), merged)
        val chem = AgentDocument.assembleParagraphs(listOf("amino acids such as L-", "theanine, which lend sweetness."))
        assertEquals("amino acids such as L-theanine, which lend sweetness.", chem[0])
        assertEquals("仅排版变化", AgentDocument.difference(
            "bred for long-\ndistance shipping rather than local flavor.",
            "bred for long-distance shipping rather than local flavor."
        ))
    }

    // 26. 正文之后带空位的项目符号题目行（跨两行）不应留在 body，应移入题目
    @Test fun questionBulletAfterBodyMovesToQuestions() {
        val items = AgentDocument.evidence(listOf(SmartPage("m", "ielts.pdf", 31, listOf(
            "The life and work of Marie Curie",
            "The marriage of Pierre and Marie Curie in 1895 marked the start of a partnership.",
            "Her contribution to physics had been immense, but because of her influence on subsequent",
            "generations of nuclear physicists and chemists.",
            "•    The radioactive material stocked in Paris contributed to the discoveries in the 1930s",
            "     of the 6 ………… and of what was known as artificial radioactivity."
        ).joinToString("\n"))))
        assertEquals(6, items.size)
        val plan = OutlinePlan(summary = "", articles = listOf(
            OutlineRef(1, "The life and work of Marie Curie", body = listOf(2, 3, 4, 5, 6), other = mapOf("标题" to listOf(1)))
        ))
        val fixed = AgentDocument.normalizeOutline(plan, items).articles.single()
        assertEquals(listOf(2, 3, 4), fixed.body)
        assertEquals(listOf(5, 6), fixed.other["题目"])
        AgentDocument.validate(AgentDocument.normalizeOutline(plan, items), items)

        val oneLine = AgentDocument.evidence(listOf(SmartPage("m2", "ielts.pdf", 31, listOf(
            "Her contribution to physics had been immense, but because of her influence on subsequent generations of nuclear physicists and chemists.",
            "• The radioactive material stocked in Paris contributed to the discoveries in the 1930s of the 6 ………… and of what was known as artificial radioactivity."
        ).joinToString("\n"))))
        val one = AgentDocument.normalizeOutline(OutlinePlan(summary = "", articles = listOf(
            OutlineRef(1, "The life and work of Marie Curie", body = oneLine.map { it.num })
        )), oneLine).articles.single()
        assertEquals(listOf(1), one.body)
        assertEquals(listOf(2), one.other["题目"])

        // 正文中的普通项目符号（无题目空位）保持在 body
        val prose = AgentDocument.evidence(listOf(SmartPage("b", "list.pdf", 1, listOf(
            "The survey found three habits.",
            "• Readers who plan ahead finish more books.",
            "• Readers who choose easy texts keep going."
        ).joinToString("\n"))))
        val kept = AgentDocument.normalizeOutline(OutlinePlan(summary = "", articles = listOf(
            OutlineRef(1, "Habits", body = listOf(1, 2, 3))
        )), prose).articles.single()
        assertEquals(listOf(1, 2, 3), kept.body)
    }

    // 27. 跨批：后一批的续接片段 body 只有题目行（项目符号 + 带空位的续行），合并到前篇后仍要移回题目
    @Test fun crossBatchContinuationWithOnlyQuestionBulletMovesToQuestionsAfterMerge() {
        val items = AgentDocument.evidence(listOf(
            SmartPage("m1", "ielts.pdf", 31, listOf(
                "The life and work of Marie Curie",
                "The marriage of Pierre and Marie Curie in 1895 marked the start of a partnership.",
                "Her contribution to physics had been immense, but because of her influence on subsequent",
                "generations of nuclear physicists and chemists."
            ).joinToString("\n")),
            SmartPage("m2", "ielts.pdf", 32, listOf(
                "• The radioactive material stocked in Paris contributed to the discoveries in the 1930s",
                "of the 6 ………… and of what was known as artificial radioactivity."
            ).joinToString("\n"))
        ))
        assertEquals(6, items.size)
        val index = items.associateBy { it.num }
        val batch1 = AgentDocument.normalizeOutline(OutlinePlan(summary = "", articles = listOf(
            OutlineRef(1, "The life and work of Marie Curie", body = listOf(2, 3, 4), other = mapOf("标题" to listOf(1)))
        )), items.filter { it.num <= 4 })
        // 续接片段只有题目行：批内无法移走（移走后正文为空），保持原样
        val batch2 = AgentDocument.normalizeOutline(OutlinePlan(summary = "", articles = listOf(
            OutlineRef(1, "The life and work of Marie Curie", body = listOf(5, 6))
        )), items.filter { it.num >= 5 })
        val merged = AgentDocument.mergeOutlines(listOf(batch1, batch2), index)
        assertEquals(1, merged.articles.size)
        assertEquals(listOf(2, 3, 4, 5, 6), merged.articles.single().body)
        val fixed = merged.copy(articles = merged.articles.map { AgentDocument.detachQuestionLinesFromBody(it, index) })
        val article = fixed.articles.single()
        assertEquals(listOf(2, 3, 4), article.body)
        assertEquals(listOf(5, 6), article.other["题目"])
        AgentDocument.validate(fixed, items)

        // 单行续接片段（项目符号与空位同一行）同样处理
        val oneLine = AgentDocument.evidence(listOf(
            SmartPage("n1", "ielts.pdf", 31, listOf(
                "Her contribution to physics had been immense, but because of her influence on subsequent generations.",
                "She had often carried test tubes containing radioactive isotopes in her pocket."
            ).joinToString("\n")),
            SmartPage("n2", "ielts.pdf", 32, "• The radioactive material stocked in Paris contributed to the discoveries in the 1930s of the 6 ………… and of what was known as artificial radioactivity.")
        ))
        val idx2 = oneLine.associateBy { it.num }
        val m2 = AgentDocument.mergeOutlines(listOf(
            OutlinePlan(summary = "", articles = listOf(OutlineRef(1, "Curie", body = listOf(1, 2)))),
            OutlinePlan(summary = "", articles = listOf(OutlineRef(1, "Curie", body = listOf(3))))
        ), idx2)
        assertEquals(listOf(1, 2, 3), m2.articles.single().body)
        val f2 = m2.articles.map { AgentDocument.detachQuestionLinesFromBody(it, idx2) }.single()
        assertEquals(listOf(1, 2), f2.body)
        assertEquals(listOf(3), f2.other["题目"])
    }
}
