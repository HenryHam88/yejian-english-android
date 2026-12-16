package app.yejian.english.stage15

import app.yejian.english.ai.*
import app.yejian.english.domain.game.*
import app.yejian.english.game.GameCenter
import kotlinx.coroutines.*
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * v1.0.17 省请求：用假服务器数实际发出的请求（检测 = chat/completions，生图 = images/generations）。
 * 同一批词再点一次预生成 = 0 请求；补释义后不重画；超时只重发超时的词；规则能定的词不发。
 */
class V1017RequestCountTest {
    private fun tmp(): File = java.nio.file.Files.createTempDirectory("v1017").toFile()

    private fun words(): List<GameWord> {
        val out = ArrayList<GameWord>()
        (1..60).forEach { out += GameWord("noun" + it, "名" + it, "n.") }
        (1..10).forEach { out += GameWord("bare" + it, "", "n.") }
        listOf("the", "and", "of", "therefore", "however", "because", "although", "which").forEach { out += GameWord(it, "", "") }
        listOf("quickly", "slowly", "really2", "often2", "quite2", "rather2", "nearly2").forEach { out += GameWord(it, "副", "adv.") }
        return out
    }

    class Ctx(val modelGivesZh: Boolean, val imgFailFirst: Int = 0, val imgStatus: Int = 503) {
        val chat = AtomicInteger(); val img = AtomicInteger(); val chatWords = CopyOnWriteArrayList<String>()
        @Volatile var chatDelayMs = 0L
        val srv = MockWebServer()
        fun start() { srv.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse {
            val body = request.body?.utf8() ?: ""
            if (request.url.encodedPath.contains("images")) {
                val n = img.incrementAndGet()
                if (n <= imgFailFirst) return MockResponse.Builder().code(imgStatus).body("{\"error\":\"busy\"}").build()
                return MockResponse.Builder().addHeader("Content-Type", "application/json").body("{\"data\":[{\"b64_json\":\"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8//8/AwAFAAE=\"}]}").build()
            }
            chat.incrementAndGet()
            val user = Regex(""""content":"(WORDS:[^"]*)"""").find(body)?.groupValues?.get(1) ?: body
            val ws = Regex("""(\d+)\. (\S+)""").findAll(user.replace("\\n", "\n")).map { it.groupValues[2] }.toList()
            chatWords += ws
            if (chatDelayMs > 0) Thread.sleep(chatDelayMs)
            val content = "{\"items\":[" + ws.mapIndexed { i, x -> "{\"i\":" + (i + 1) + ",\"word\":\"" + x + "\",\"depictable\":true,\"reason\":\"r\"" + (if (modelGivesZh) ",\"zh\":\"义" + x + "\"" else "") + "}" }.joinToString(",") + "]}"
            val esc = content.replace("\"", "\\\"")
            return MockResponse.Builder().addHeader("Content-Type", "application/json").body("{\"choices\":[{\"message\":{\"content\":\"" + esc + "\"}}]}").build()
        } }; srv.start() }
    }

    private val FUNCTIONS = setOf("the", "and", "of", "therefore", "however", "because", "although", "which")

    data class Step(val label: String, val chat: Int, val sent: List<String>, val img: Int, val cached: Int, val have: Int, val total: Int, val zh: Map<String, String> = emptyMap())

    private class Env(val ctx: Ctx, timeoutMs: Long = 30_000) {
        val base = ctx.srv.url("/v1").toString()
        val model = CheckModel(ConfiguredSenseAi.Target(base, "k", "m", "openai", null, false), "p" + java.util.UUID.randomUUID(), 5)
        val ck = DepictabilityChecker({ model }, timeoutMs = timeoutMs)
        val im = ImageModel(base, "k", "img-" + java.util.UUID.randomUUID(), "p", 100)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cache = ImageCache(java.nio.file.Files.createTempDirectory("v1017").toFile()).also { it.load() }
        val svc = GameImageService(cache, { im }, scope, policy = RetryPolicy.images(sleep = {}))
        val c = GameCenter(scope, { _, _ -> }, svc, ck, imageModel = { im })
        val dictOn = AtomicBoolean(true)
        val steps = ArrayList<Step>()
        init { c.meaningFiller = { ws -> GameMeanings.fill(ws, { null }, { null }, { l -> if (dictOn.get() && l.matches(Regex("bare[1-5]"))) GameMeanings.Meaning("裸" + l, "n.") else null }, { l -> c.savedZh(l) }) } }
        suspend fun run(label: String, list: List<GameWord>, force: Boolean): Step {
            val c0 = ctx.chat.get(); val i0 = ctx.img.get(); val w0 = ctx.chatWords.size
            c.prep.start(list, force); c.prep.awaitDone(); delay(30)
            val filled = c.meaningFiller(list)
            val s = Step(label, ctx.chat.get() - c0, ctx.chatWords.drop(w0), ctx.img.get() - i0, cache.count, list.size - svc.missing(filled).size, list.size, c.prep.state.value.words.associate { it.word to it.zh })
            steps += s; return s
        }
        fun close(name: String) { println(name); steps.forEach { println("  " + it.label + ": check req +" + it.chat + " (words " + it.sent.size + "), image req +" + it.img + ", cached images=" + it.cached + ", UI 已有图 " + it.have + "/" + it.total) }
            scope.cancel(); ctx.srv.close() }
    }

    private suspend fun standard(name: String, force: Boolean, givesZh: Boolean, imgFailFirst: Int = 0): Env {
        val e = Env(Ctx(givesZh, imgFailFirst).also { it.start() })
        val ws = words()
        e.run("1 pregen on map", ws, force)
        e.run("2 pregen again", ws, force)
        e.run("3 start level 1 (20 words)", ws.take(20), force)
        e.run("4 pregen again", ws, force)
        e.run("5 start level 1 again", ws.take(20), force)
        e.run("6 start level 2", ws.drop(20).take(20), force)
        return e
    }

    @Test fun scenarioA_modelGivesZh_rerunSendsNothing() = runBlocking {
        val e = standard("A force=false, model gives zh", false, true)
        val first = e.steps[0]
        // 没有释义的功能词第一次为了拿中文释义发一次；已有释义的副词（规则能定）不发
        assertEquals(8, first.sent.count { it in FUNCTIONS }, "没有释义的功能词第一次发一次，拿中文释义: " + first.sent + " chat=" + first.chat)
        assertTrue(first.sent.none { it in setOf("quickly", "slowly") }, "已有释义、规则能定的词不发")
        assertEquals(78, first.sent.size); assertEquals(20, first.chat); assertEquals(70, first.img)
        val zh = first.zh.filterKeys { it in FUNCTIONS }
        assertEquals(8, zh.size); zh.forEach { (w, z) -> assertEquals("义" + w, z, w + " 功能词拿到模型给的中文释义") }
        e.steps.drop(1).forEach { assertEquals(0, it.chat, it.label); assertEquals(0, it.img, it.label) }
        assertEquals(70, e.steps[1].have, "已有图按补完释义后的 key 算")
        e.close("A force=false, model gives zh")
    }

    @Test fun scenarioB_modelGivesNoZh_rerunSendsNothing() = runBlocking {
        val e = standard("B force=false, model gives no zh", false, false)
        e.steps.drop(1).forEach { assertEquals(0, it.chat, it.label); assertEquals(0, it.img, it.label) }
        assertEquals(70, e.steps[0].img)
        e.close("B force=false, model gives no zh")
    }

    @Test fun ruleSettledWordWithoutMeaning_sentOnceThenCachedWithMeaning() = runBlocking {
        val e = Env(Ctx(true).also { it.start() })
        val ws = listOf(GameWord("the", "", ""), GameWord("of", "", ""), GameWord("because", "", ""), GameWord("quickly", "", "adv."),
            GameWord("and", "和", ""), GameWord("apple", "苹果", "n."))
        val s1 = e.run("1 first pregen", ws, false)
        assertEquals(setOf("the", "of", "because", "quickly", "apple"), s1.sent.toSet(), "没有释义的规则词第一次发一次；已有释义的 and、能画的 apple 各按原规则")
        assertTrue(s1.sent.contains("apple"))
        val st = e.c.prep.state.value.words.associateBy { it.word }
        listOf("the", "of", "because", "quickly").forEach { assertEquals("义" + it, st[it]!!.zh, it + " 拿到释义") }
        listOf("the", "of", "because", "quickly").forEach { assertEquals("义" + it, e.c.savedZh(it), it + " 释义已保存，别处也能显示") }
        val v = e.c.depictCache()["the|"]!!
        assertFalse(v.depictable, "规则判定保留：功能词不出图"); assertFalse(v.provisional)
        val s2 = e.run("2 pregen again", ws, false)
        val s3 = e.run("3 pregen again (words as stored, no meaning)", ws, false)
        assertEquals(0, s2.chat); assertEquals(0, s3.chat); assertEquals(0, s2.img); assertEquals(0, s3.img)
        e.close("I rule-settled words without meaning")
    }

    @Test fun scenarioC_forceDrawsOnceAndCountsAll() = runBlocking {
        val e = standard("C force=true", true, true)
        assertEquals(70, e.steps[0].img); assertEquals(0, e.steps[0].chat)
        e.steps.drop(1).forEach { assertEquals(0, it.img, it.label) }
        assertEquals(70, e.steps[1].have, "已有图 70/70（v1.0.19：虚词含副词始终不出图）")
        e.close("C force=true (skip detection)")
    }

    @Test fun scenarioE_503RetriedOnceOnly() = runBlocking {
        val e = Env(Ctx(true, imgFailFirst = 10).also { it.start() })
        val ws = words()
        val s1 = e.run("1 pregen on map", ws, true)
        assertEquals(80, s1.img, "前 10 个 503 各重试一次"); assertEquals(70, s1.cached)
        assertEquals(GameImageService.DrawCounts(requests = 80, ok = 70, failed = 0, retries = 10, charged = 0), e.c.prep.state.value.counts)
        val s2 = e.run("2 pregen again", ws, true)
        assertEquals(0, s2.img)
        e.close("E force=true, first 10 image calls 503 (retry once)")
    }

    @Test fun scenarioF_meaningFilledLater_noRedraw() = runBlocking {
        val e = Env(Ctx(false).also { it.start() })
        e.dictOn.set(false)
        val ws = words()
        e.run("1 pregen (no meanings yet)", ws, true)
        e.dictOn.set(true)
        val s2 = e.run("2 pregen after meanings available", ws, true)
        val s3 = e.run("3 pregen again", ws, true)
        assertEquals(70, e.steps[0].img)
        assertEquals(0, s2.img, "补上释义后把旧图挪到新 key，不重画"); assertEquals(0, s3.img)
        assertEquals(70, s2.cached, "没有重复的图"); assertEquals(70, s2.have)
        assertTrue(e.cache.has("bare1|裸bare1")); assertFalse(e.cache.has("bare1|"))
        e.close("F force=true, meanings become available later")
    }

    @Test fun scenarioG_timeoutsOnlyResendTimedOutWords() = runBlocking {
        val ctx = Ctx(true).also { it.start() }; ctx.chatDelayMs = 400
        val e = Env(ctx, timeoutMs = 100)
        val ws = words() + (1..8).map { GameWord("adj" + it, "形" + it, "adj.") }
        val s1 = e.run("1 detection times out", ws, false)
        assertTrue(s1.chat > 0); assertEquals(70, s1.img, "名词按规则先画（形容词规则判不能画）")
        val s2 = e.run("2 detection still slow", ws, false)
        assertEquals(setOf("adj1", "adj2", "adj3", "adj4", "adj5", "adj6", "adj7", "adj8") + FUNCTIONS, s2.sent.toSet(), "只重发上次超时、还没图的词，以及超时没拿到释义的功能词")
        assertEquals(4, s2.chat); assertEquals(0, s2.img)
        ctx.chatDelayMs = 0
        val s3 = e.run("3 detection fast again", ws, false)
        assertEquals(4, s3.chat, "8 个形容词 + 8 个功能词"); assertEquals(8, s3.img, "模型判能画 → 画出来")
        val s4 = e.run("4 pregen again", ws, false)
        assertEquals(0, s4.chat); assertEquals(0, s4.img)
        e.close("G force=false, detection times out")
    }
}
