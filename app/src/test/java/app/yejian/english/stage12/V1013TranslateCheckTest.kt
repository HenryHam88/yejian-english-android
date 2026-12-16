package app.yejian.english.stage12

import app.yejian.english.ai.*
import app.yejian.english.ai.config.*
import app.yejian.english.ai.fake.FakeMode
import app.yejian.english.ai.fake.FakeTranslationAi
import app.yejian.english.domain.backup.PrefsFilter
import app.yejian.english.domain.translation.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** v1.0.13：「翻译批改」AI 用途 + 真实模型批改（不再本地假装通过）。 */
class V1013TranslateCheckTest {
    private val src = "In today's rapidly changing world, lifelong learning has become more important than ever before."
    private val noSleep = RetryPolicy(sleep = {})
    private val key = DraftKey("a1", 1, Granularity.SENTENCE, "s1")

    private fun book(): Pair<AiBook, AiProvider> {
        val b = AiBook(); val ds = b.addPreset(ProviderPreset.all.first { it.kind == "deepseek" }, now = 1)
        b.applyFetched(ds.id, listOf("deepseek-v4-flash" to null, "deepseek-v4-pro" to null))
        b.setAssignment(AiUse.TEXT, ModelChoice(ds.id, "deepseek-v4-flash"))
        return b to b.providerById(ds.id)!!
    }

    @Test fun slotDefaultsFollowTextAndLegacyLoad() {
        val u = AiUse.TRANSLATE_CHECK
        assertEquals("翻译批改", u.title); assertTrue(u.canFollow); assertTrue(u in AiUse.visible)
        assertFalse(AiUse.TEXT.intro.contains("翻译批改"))
        assertTrue(AiUse.entries.none { (it.title + it.intro).contains("中转") })
        val (b, _) = book()
        assertTrue(b.assignment(u).follow)
        val r = b.resolved(u); assertTrue(r.follow); assertEquals("deepseek-v4-flash", r.model)
        // 旧版保存的配置（assignments 里没有 TRANSLATE_CHECK）照常读取，默认跟随通用文本
        val legacy = AiBook.encode(b).let { s -> val o = Json.parseToJsonElement(s).jsonObject; JsonObject(o + ("assignments" to buildJsonObject { put("TEXT", o["assignments"]!!.jsonObject["TEXT"]!!) })).toString() }
        assertFalse(legacy.contains("TRANSLATE_CHECK"))
        val back = AiBook.decode(legacy)
        assertTrue(back.resolved(u).follow); assertEquals("deepseek-v4-flash", back.resolved(u).model)
        // 连带一份更老的、带未知字段的配置也不报错
        assertEquals("deepseek-v4-flash", AiBook.decode(legacy.dropLast(1) + ",\"futureField\":1}").resolved(u).model)
    }

    @Test fun dedicatedModelReasoningConcurrencyRoundTripAndBackup() {
        val (b, p) = book(); val u = AiUse.TRANSLATE_CHECK
        b.setReasoning(AiUse.TEXT, p.id, "deepseek-v4-flash", "low")
        assertEquals("low", b.reasoningOf(u)) // 跟随时思考也跟随
        b.setConcurrency(p.id, "deepseek-v4-flash", 7); assertEquals(7, b.concurrencyFor(u))
        b.setAssignment(u, ModelChoice(p.id, "deepseek-v4-pro"))
        val r = b.resolved(u); assertFalse(r.follow); assertEquals("deepseek-v4-pro", r.model)
        assertNull(b.reasoningOf(u)); b.setReasoning(u, p.id, "deepseek-v4-pro", "max"); assertEquals("max", b.reasoningOf(u)); assertEquals("low", b.reasoningOf(AiUse.TEXT))
        b.setConcurrency(p.id, "deepseek-v4-pro", 640); assertEquals(640, b.concurrencyFor(u)); assertEquals(7, b.concurrencyFor(AiUse.TEXT))
        val back = AiBook.decode(AiBook.encode(b))
        assertEquals(ModelChoice(p.id, "deepseek-v4-pro"), back.assignment(u)); assertEquals("max", back.reasoningOf(u)); assertEquals(640, back.concurrencyFor(u))
        // 备份：并发设置随备份走（不含密钥 / 地址）
        val kv = ConcurrencyKv.encode(b.data.concurrency)
        assertEquals(640, ConcurrencyKv.decode(PrefsFilter.safe(mapOf("ai_concurrency" to kv))["ai_concurrency"]!!)[Concurrency.key(p.id, "deepseek-v4-pro")])
        // 选回「跟随」 / 删掉专用模型 → 回到跟随通用文本
        b.removeModel(p.id, "deepseek-v4-pro"); assertTrue(b.resolved(u).follow); assertEquals("deepseek-v4-flash", b.resolved(u).model)
        b.setAssignment(u, ModelChoice(p.id, "deepseek-v4-flash")); b.setAssignment(u, ModelChoice()); assertTrue(b.resolved(u).follow)
        // 没有任何模型时：没配置
        val empty = AiBook(); assertTrue(empty.resolved(u).model.isEmpty()); assertNull(empty.resolved(u).providerId)
    }

    @Test fun parsesFencedExtraTextSynonymsAndRejectsMalformed() {
        val draft = "隐私"
        val fenced = "好的，批改如下：\n\u0060\u0060\u0060json\n{\"overall\":\"Mistranslation\",\"items\":[{\"verdict\":\"mistranslation\",\"sourceSpan\":\"Lifelong  Learning\",\"draftSpan\":\"隐私\",\"errorType\":\"meaning error\",\"hintCode\":\"whatever\",\"freeText\":\"正确译文是终身学习\"}]}\n\u0060\u0060\u0060\n以上。"
        val raw = TranslationGrading.parse(fenced, src, draft)
        assertEquals("SUBSTANTIVE_ERROR", raw.overall)
        val it = raw.items.single(); assertEquals("lifelong learning", it.sourceSpan); assertEquals("隐私", it.draftSpan); assertEquals("MEANING", it.errorType); assertEquals("H_MEANING_SHIFT", it.hintCode); assertNull(it.freeText)
        val v = CritiqueValidator.validate(raw, src, draft)
        assertEquals(Verdict.SUBSTANTIVE_ERROR, v.overall); assertEquals(0, v.rejected)
        assertFalse(v.issues.joinToString { it.hint + it.draftSpan }.contains("终身学习"))
        // 判了误译却没给条目 → 补一条整句问题，不会变成通过
        val bare = TranslationGrading.parse("{\"overall\":\"SUBSTANTIVE_ERROR\",\"items\":[]}", src, draft)
        assertEquals(Verdict.SUBSTANTIVE_ERROR, CritiqueValidator.validate(bare, src, draft).overall)
        // 模型夹带参考译文到 draftSpan：拦掉，不展示
        val leak = TranslationGrading.parse("{\"overall\":\"SUBSTANTIVE_ERROR\",\"items\":[{\"verdict\":\"SUBSTANTIVE_ERROR\",\"sourceSpan\":\"lifelong learning\",\"draftSpan\":\"终身学习\",\"errorType\":\"OMISSION\",\"hintCode\":\"H_OMISSION\"}]}", src, draft)
        assertEquals("", leak.items.single().draftSpan)
        // 正确 / 可选润色
        assertEquals(Verdict.CORRECT, CritiqueValidator.validate(TranslationGrading.parse("{\"overall\":\"correct\",\"items\":[]}", src, "在当今瞬息万变的世界里，终身学习比以往任何时候都更重要。"), src, "x").overall)
        val pol = TranslationGrading.parse("{\"overall\":\"POLISH_OPTIONAL\",\"items\":[{\"verdict\":\"POLISH_OPTIONAL\",\"sourceSpan\":\"rapidly changing\",\"draftSpan\":\"快速变化\",\"errorType\":\"STYLE\",\"hintCode\":\"H_FLUENCY\"}]}", src, "在快速变化的今天，终身学习比以前更重要。")
        assertEquals(Verdict.POLISH_OPTIONAL, CritiqueValidator.validate(pol, src, "在快速变化的今天，终身学习比以前更重要。").overall)
        // 看不懂的回复：抛错（界面显示错误 + 重试），绝不当作通过
        listOf("", "我觉得翻得不错！", "{\"overall\":", "{\"foo\":1}", "[1,2]").forEach { bad ->
            assertThrows(IllegalStateException::class.java) { TranslationGrading.parse(bad, src, draft) }
        }
        assertEquals("SUBSTANTIVE_ERROR", TranslationGrading.verdictOf("INCORRECT")); assertEquals("CORRECT", TranslationGrading.verdictOf("pass"))
        assertEquals("POLISH_OPTIONAL", TranslationGrading.verdictOf("minor")); assertNull(TranslationGrading.verdictOf("???"))
    }

    private fun server(reply: (RecordedRequest, Int) -> MockResponse): Triple<MockWebServer, AtomicInteger, CopyOnWriteArrayList<String>> {
        val n = AtomicInteger(); val bodies = CopyOnWriteArrayList<String>()
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { val i = n.incrementAndGet(); bodies += request.body?.utf8().orEmpty(); return reply(request, i) } }
        srv.start(); return Triple(srv, n, bodies)
    }
    private fun ok(content: String) = MockResponse.Builder().addHeader("Content-Type", "application/json")
        .body(buildJsonObject { putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", content) } } } }.toString()).build()
    private fun model(srv: MockWebServer, conc: Int = 5, model: String = "deepseek-v4-flash", level: String? = "high", pid: String = "p_" + System.nanoTime()) =
        CheckModel(ConfiguredSenseAi.Target(srv.url("/v1").toString(), "sk-test", model, "deepseek", level, false), pid, conc)
    private val WRONG = "{\"overall\":\"SUBSTANTIVE_ERROR\",\"items\":[{\"verdict\":\"SUBSTANTIVE_ERROR\",\"sourceSpan\":\"lifelong learning has become more important\",\"draftSpan\":\"隐私\",\"errorType\":\"MEANING\",\"hintCode\":\"H_MEANING_SHIFT\"}]}"

    @Test fun obviouslyWrongTranslationIsGradedByRealModelNotPassed() = runBlocking {
        val (srv, n, bodies) = server { _, _ -> ok("\u0060\u0060\u0060json\n" + WRONG + "\n\u0060\u0060\u0060") }
        try {
            val m = model(srv)
            val persisted = ConcurrentHashMap<String, String>()
            val ck = TranslationChecker({ m }, persist = { k, v -> persisted[k] = v }, graderOf = { ChatTranslationGrader(it, policy = noSleep) })
            val g = ck.critique(key, src, "隐私", 1, "Before: Learning never stops.")
            assertFalse(g.simulated); assertFalse(g.cached); assertEquals("deepseek-v4-flash", g.model)
            val v = CritiqueValidator.validate(g.raw, src, "隐私")
            assertEquals(Verdict.SUBSTANTIVE_ERROR, v.overall); assertEquals("隐私", v.issues.single().draftSpan)
            assertEquals(1, n.get())
            val body = Json.parseToJsonElement(bodies.single()).jsonObject
            assertEquals("deepseek-v4-flash", body["model"]!!.jsonPrimitive.content)
            assertEquals("enabled", body["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content); assertEquals("high", body["reasoning_effort"]!!.jsonPrimitive.content)
            val user = body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content
            assertTrue(user.contains("SOURCE:\n" + src)); assertTrue(user.contains("DRAFT:\n隐私")); assertTrue(user.contains("CONTEXT")); assertTrue(user.contains("MODE: sentence"))
            assertTrue(persisted.keys.single().startsWith(TranslationChecker.PREFIX))
            // 逐段 + 第二轮（改译）同样走真实模型
            val pk = DraftKey("a1", 1, Granularity.PARAGRAPH, "p1")
            ck.critique(pk, src, "隐私隐私", 2)
            val user2 = Json.parseToJsonElement(bodies.last()).jsonObject["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content
            assertTrue(user2.contains("MODE: paragraph")); assertTrue(user2.contains("ROUND: 2"))
        } finally { srv.close() }
    }

    @Test fun noModelThrowsNoticeNeverPasses() = runBlocking {
        val ck = TranslationChecker({ null })
        assertThrows(NoTranslateModelException::class.java) { runBlocking { ck.critique(key, src, "隐私", 1) } }
        assertEquals("还没配置翻译批改模型", NoTranslateModelException().message)
        assertThrows(NoTranslateModelException::class.java) { runBlocking { ck.reference(key, src) } }
        // 只有「开发与测试」里开了模拟才用本地替身，并且标明是模拟
        val fake = FakeTranslationAi()
        val sim = TranslationChecker({ null }, simulate = { fake }).critique(key, src, "隐私", 1)
        assertTrue(sim.simulated); assertEquals("本地测试替身", sim.model)
    }

    @Test fun cachedPerUnitDraftAndModelAndDeduped() = runBlocking {
        val (srv, n, _) = server { _, _ -> Thread.sleep(120); ok(WRONG) }
        try {
            val m = model(srv); val persisted = ConcurrentHashMap<String, String>()
            val ck = TranslationChecker({ m }, persist = { k, v -> persisted[k] = v }, graderOf = { ChatTranslationGrader(it, policy = noSleep) })
            // 同一份译文同时点 10 次：只发 1 次请求
            val all = (1..10).map { async(AiDispatch.io) { ck.critique(key, src, "隐私", 1) } }.awaitAll()
            assertEquals(1, n.get()); assertEquals(9, all.count { it.cached })
            assertTrue(ck.critique(key, src, " 隐私 ", 2).cached); assertEquals(1, n.get()) // 改译后再交同样的文字：不重复花 Token
            ck.critique(key, src, "隐私啊", 1); assertEquals(2, n.get())                     // 译文变了才重新批改
            ck.critique(DraftKey("a1", 1, Granularity.SENTENCE, "s2"), src, "隐私", 1); assertEquals(3, n.get()) // 另一句
            ck.critique(key, src, "隐私", 1).let { assertTrue(it.cached) }
            val other = model(srv, model = "deepseek-v4-pro", pid = m.providerId)
            TranslationChecker({ other }, graderOf = { ChatTranslationGrader(it, policy = noSleep) }).critique(key, src, "隐私", 1); assertEquals(4, n.get()) // 换模型
            // 重开 App：从本地存储读回，不再请求
            val reopened = TranslationChecker({ m }, graderOf = { error("不应该再请求") }); reopened.preload(persisted)
            assertTrue(reopened.critique(key, src, "隐私", 1).cached); assertEquals(4, n.get())
            // 参考译文也缓存
            val ref1 = ck.reference(key, src); val ref2 = ck.reference(key, src)
            assertEquals(ref1, ref2); assertEquals(5, n.get())
        } finally { srv.close() }
    }

    @Test fun respectsPerModelConcurrencyAndBacksOffOn429() = runBlocking {
        val inFlight = AtomicInteger(); val peak = AtomicInteger(); val first429 = AtomicInteger()
        val (srv, n, _) = server { _, _ ->
            if (first429.getAndIncrement() == 0) MockResponse.Builder().code(429).addHeader("Retry-After", "0").body("{\"error\":\"rate\"}").build()
            else { val x = inFlight.incrementAndGet(); peak.accumulateAndGet(x, ::maxOf); Thread.sleep(150); inFlight.decrementAndGet(); ok(WRONG) }
        }
        try {
            val m = model(srv, conc = 3)
            val ck = TranslationChecker({ m }, graderOf = { ChatTranslationGrader(it, policy = noSleep) })
            val out = (1..12).map { i -> async(AiDispatch.io) { ck.critique(DraftKey("a1", 1, Granularity.SENTENCE, "s$i"), src, "隐私$i", 1) } }.awaitAll()
            assertEquals(12, out.size); assertTrue(out.all { it.raw.overall == "SUBSTANTIVE_ERROR" })
            assertEquals(3, peak.get()); assertEquals(13, n.get()) // 1 次 429 自动重试
        } finally { srv.close() }
    }

    @Test fun serverErrorSurfacesAndIsNotCached() = runBlocking {
        val (srv, n, _) = server { _, i -> if (i <= 5) MockResponse.Builder().code(500).body("oops").build() else ok("{\"overall\":\"CORRECT\",\"items\":[]}") }
        try {
            val ck = TranslationChecker({ model(srv, pid = "p_err") }, graderOf = { ChatTranslationGrader(it, policy = noSleep) })
            val e = assertThrows(Exception::class.java) { runBlocking { ck.critique(key, src, "隐私", 1) } }
            assertFalse(e is NoTranslateModelException); assertEquals(5, n.get()) // 首次 + 4 次重试
            // 重试：成功后才有结果；失败的那次没有被缓存
            val g = ck.critique(key, src, "隐私", 1); assertFalse(g.cached); assertEquals("CORRECT", g.raw.overall)
        } finally { srv.close() }
    }
}
