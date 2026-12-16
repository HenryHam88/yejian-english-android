package app.yejian.english.stage14

import app.yejian.english.ai.*
import app.yejian.english.domain.game.*
import app.yejian.english.game.GameCenter
import kotlinx.coroutines.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** v1.0.15：出图检测分批流式、检测与生图并发分开、补中文释义、AI 语音。 */
class V1015Test {
    private fun w(word: String, zh: String = "中文" + word, pos: String = "n.") = GameWord(word, zh, pos)
    private fun tmp(): File = java.nio.file.Files.createTempDirectory("v1015").toFile()
    private val model = CheckModel(ConfiguredSenseAi.Target("http://x", "k", "m", "openai", null, false), "p" + java.util.UUID.randomUUID(), 3)
    private fun imgModel(conc: Int, name: String = "img-" + java.util.UUID.randomUUID()) = ImageModel("http://x", "k", name, "p", conc)
    private fun wordsIn(msgs: JsonArray) = Regex("^\\d+\\. (\\S+)", RegexOption.MULTILINE).findAll(msgs[1].jsonObject["content"]!!.jsonPrimitive.content).map { it.groupValues[1] }.toList()
    private fun reply(ws: List<String>, depictable: (String) -> Boolean = { true }, zh: (String) -> String? = { null }) =
        "{\"items\":[" + ws.mapIndexed { i, x -> "{\"i\":" + (i + 1) + ",\"word\":\"" + x + "\",\"depictable\":" + depictable(x) + ",\"reason\":\"r\"" + (zh(x)?.let { ",\"zh\":\"" + it + "\"" } ?: "") + "}" }.joinToString(",") + "]}"

    private fun pipeline(dir: File, checker: DepictabilityChecker, im: ImageModel?, gen: ImageGenerator, fill: suspend (List<GameWord>) -> List<GameWord> = { it }, saved: MutableMap<String, String> = ConcurrentHashMap()) =
        GameImagePipeline(CoroutineScope(SupervisorJob() + Dispatchers.Default), checker, GameImageService(ImageCache(dir).also { it.load() }, { im }, CoroutineScope(SupervisorJob())),
            { emptyMap() }, {}, { im }, { gen }, RetryPolicy(maxRetries = 0, baseDelayMs = 1, maxDelayMs = 2), fillMeanings = fill, rememberZh = { saved.putAll(it) })

    // ———————— 检测：每批 4 个、并发、超时 ————————

    @Test fun batchIsFourWords() = runBlocking {
        assertEquals(4, Depictability.BATCH)
        val sizes = CopyOnWriteArrayList<Int>()
        val ck = DepictabilityChecker({ model }, callerOf = { _ -> { msgs -> val ws = wordsIn(msgs); sizes += ws.size; reply(ws) } })
        val rep = ck.check((1..10).map { w("noun" + it) })
        assertEquals(listOf(4, 4, 2), sizes.sortedDescending())
        assertEquals(10, rep.verdicts.size)
    }

    @Test fun batchesRespectTextModelConcurrency() = runBlocking {
        val inF = AtomicInteger(); val peak = AtomicInteger()
        val ck = DepictabilityChecker({ model.copy(concurrency = 2) }, callerOf = { m -> { msgs -> ModelGates.run(m.gateKey, m.concurrency) {
            inF.incrementAndGet().also { n -> peak.accumulateAndGet(n) { a, b -> maxOf(a, b) } }; delay(40); inF.decrementAndGet(); reply(wordsIn(msgs)) } } })
        ck.check((1..24).map { w("noun" + it) })
        assertEquals(2, peak.get())
    }

    @Test fun timeoutFallsBackToPosRulesWithReason() = runBlocking {
        val ck = DepictabilityChecker({ model }, callerOf = { _ -> { _ -> delay(5_000); "{}" } }, timeoutMs = 150)
        val t0 = System.currentTimeMillis()
        val rep = ck.check(listOf(w("apple", "苹果"), w("freedom", "自由")))
        assertTrue(System.currentTimeMillis() - t0 < 3_000)
        assertNotNull(rep.modelError); assertTrue(rep.modelError!!.contains("超时"), rep.modelError)
        assertTrue(rep.modelError!!.contains("词性规则"))
        assertEquals(2, rep.verdicts.size)
        assertTrue(rep.verdicts.first { it.word == "apple" }.depictable, "规则兜底：名词可画")
    }

    @Test fun lowestThinkingLevelPerProvider() {
        assertEquals("none", lowestReasoningLevel("deepseek", "deepseek-v4-flash"))
        assertEquals("minimal", lowestReasoningLevel("openai", "gpt-5"))
        assertEquals("low", lowestReasoningLevel("zhipu", "glm-5.3"))
        assertNull(lowestReasoningLevel("custom", "my-local-model"))
        val body = app.yejian.english.ai.config.ChatRequest.body("deepseek-v4-flash", Depictability.messages(listOf(w("apple"))), "deepseek", lowestReasoningLevel("deepseek", "deepseek-v4-flash"))
        assertTrue(body.toString().contains("disabled"), body.toString())
    }

    // ———————— 流式：一批检测完就开始画 ————————

    @Test fun imagesStartBeforeAllBatchesFinish() = runBlocking {
        val calls = AtomicInteger()
        val ck = DepictabilityChecker({ model.copy(concurrency = 1) }, callerOf = { _ -> { msgs ->
            if (calls.incrementAndGet() > 1) delay(1_500) // 第一批快，后面的批慢
            reply(wordsIn(msgs)) } })
        val drawn = AtomicInteger()
        val p = pipeline(tmp(), ck, imgModel(2), ImageGenerator { drawn.incrementAndGet(); byteArrayOf(1, 2) })
        p.start((1..12).map { w("noun" + it) }, force = false)
        delay(600)
        assertTrue(drawn.get() > 0, "第一批回来后就该开始画")
        assertTrue(p.state.value.checking, "这时后面的批次还没检测完")
        assertTrue(p.state.value.checkDone < 12)
        p.awaitDone()
        assertEquals(12, drawn.get()); assertEquals(12, p.state.value.drawDone); assertEquals(12, p.state.value.checkDone)
        assertEquals(GameImagePipeline.Stage.DONE, p.state.value.stage)
    }

    @Test fun stopCancelsBothStages() = runBlocking {
        val ck = DepictabilityChecker({ model }, callerOf = { _ -> { msgs -> delay(3_000); reply(wordsIn(msgs)) } })
        val drawing = AtomicInteger()
        val p = pipeline(tmp(), ck, imgModel(2), ImageGenerator { drawing.incrementAndGet(); delay(3_000); byteArrayOf(1) })
        p.start((1..8).map { w("noun" + it) }, force = true) // 跳过检测，直接画
        delay(300); assertTrue(drawing.get() > 0)
        p.cancel(); delay(200)
        assertFalse(p.running); assertEquals(GameImagePipeline.Stage.STOPPED, p.state.value.stage)
        val n = drawing.get(); delay(300); assertEquals(n, drawing.get(), "停止后不再画新的")

        val p2 = pipeline(tmp(), ck, imgModel(2), ImageGenerator { byteArrayOf(1) })
        p2.start((1..8).map { w("noun" + it) }, force = false)
        delay(200); assertTrue(p2.state.value.checking)
        p2.cancel(); delay(200)
        assertFalse(p2.running); assertEquals(GameImagePipeline.Stage.STOPPED, p2.state.value.stage)
    }

    /** 检测用通用文本模型的并发，生图用生图模型的并发；就算服务商和模型名一样，两边也不互相占名额。 */
    @Test fun detectionAndDrawingGatesAreSeparate() = runBlocking {
        val shared = "same-model-" + java.util.UUID.randomUUID()
        val tm = model.copy(concurrency = 2, target = model.target.copy(model = shared))
        val im = ImageModel("http://x", "k", shared, tm.providerId, 1)
        assertNotEquals(tm.gateKey, im.gateKey)
        val imgIn = AtomicInteger(); val imgPeak = AtomicInteger()
        val txtIn = AtomicInteger(); val txtPeak = AtomicInteger()
        val ck = DepictabilityChecker({ tm }, callerOf = { m -> { msgs -> ModelGates.run(m.gateKey, m.concurrency) {
            txtIn.incrementAndGet().also { n -> txtPeak.accumulateAndGet(n) { a, b -> maxOf(a, b) } }; delay(120); txtIn.decrementAndGet(); reply(wordsIn(msgs)) } } })
        val p = pipeline(tmp(), ck, im, ImageGenerator { imgIn.incrementAndGet().also { n -> imgPeak.accumulateAndGet(n) { a, b -> maxOf(a, b) } }; delay(150); imgIn.decrementAndGet(); byteArrayOf(1) })
        p.start((1..16).map { w("noun" + it) }, force = false)
        // 生图只有 1 个名额且慢：如果检测排在生图的许可后面，检测并发会掉到 0/1；分开的话检测仍能 2 路同时跑
        delay(200)
        p.awaitDone()
        assertEquals(1, imgPeak.get(), "生图并发 1")
        assertEquals(2, txtPeak.get(), "检测并发 2，没被生图占掉")
        assertEquals(16, p.state.value.drawDone)
    }

    @Test fun cachedVerdictsCountTowardCheckProgress() = runBlocking {
        val words = (1..8).map { w("noun" + it) }
        val cache = words.take(5).associate { it.key to DepictVerdict(it.key, it.word, true, "ok", byModel = true) }
        val asked = CopyOnWriteArrayList<String>()
        val ck = DepictabilityChecker({ model }, callerOf = { _ -> { msgs -> wordsIn(msgs).also { asked += it }; reply(wordsIn(msgs)) } })
        val dir = tmp()
        val seen = CopyOnWriteArrayList<Int>()
        val p = GameImagePipeline(CoroutineScope(SupervisorJob() + Dispatchers.Default), ck, GameImageService(ImageCache(dir).also { it.load() }, { null }, CoroutineScope(SupervisorJob())),
            { cache }, {}, { null })
        val job = launch { p.state.collect { seen += it.checkDone } }
        p.start(words, force = false); p.awaitDone(); delay(50); job.cancel()
        assertEquals(3, asked.size)
        assertEquals(8, p.state.value.checkTotal); assertEquals(8, p.state.value.checkDone)
    }

    // ———————— 补中文释义 ————————

    @Test fun meaningsFilledInPriorityOrder() {
        val words = listOf(w("apple", ""), w("river", ""), w("candle", ""), w("tiger", ""), w("window", "窗户"), w("bottle", "（本地词典未收录，可制卡后让 AI 补释义）"))
        val out = GameMeanings.fill(words,
            context = { x -> if (x.word == "apple") GameMeanings.Meaning("苹果（本句）") else null },
            card = { l -> if (l in setOf("apple", "river")) GameMeanings.Meaning("闪卡" + l) else null },
            dict = { l -> if (l in setOf("apple", "river", "candle", "bottle")) GameMeanings.Meaning("词典" + l, "n.") else null },
            saved = { l -> if (l == "tiger") "老虎" else null })
        assertEquals("苹果（本句）", out[0].zh)
        assertEquals("闪卡river", out[1].zh)
        assertEquals("词典candle", out[2].zh)
        assertEquals("老虎", out[3].zh)
        assertEquals("窗户", out[4].zh, "已有释义不改")
        assertEquals("词典bottle", out[5].zh, "占位文字当作没有释义")
        assertEquals("n.", out[2].pos)
    }

    @Test fun detectionAsksForMissingMeaningAndSendsPosAndSense() {
        val t = Depictability.userText(listOf(w("apple", "苹果", "n."), w("gloam", "", "v.")))
        assertTrue(t.contains("apple (n.) — 苹果"), t)
        assertTrue(t.contains("gloam (v.) — (no Chinese meaning)"), t)
        assertTrue(Depictability.SYSTEM.contains("\"zh\""))
        val parsed = Depictability.parse("{\"items\":[{\"i\":1,\"word\":\"gloam\",\"depictable\":false,\"reason\":\"抽象\",\"zh\":\"黄昏\"}]}", listOf(w("gloam", "")))
        assertEquals("黄昏", parsed[0]?.zh)
        assertEquals("黄昏", Depictability.combine(w("gloam", ""), parsed[0]).zh)
    }

    @Test fun modelMeaningSavedAndUsedForImages() = runBlocking {
        val saved = ConcurrentHashMap<String, String>()
        val prompts = CopyOnWriteArrayList<String>()
        val ck = DepictabilityChecker({ model }, callerOf = { _ -> { msgs -> val ws = wordsIn(msgs); reply(ws, zh = { "义" + it }) } })
        val p = pipeline(tmp(), ck, imgModel(2), ImageGenerator { prompts += it; byteArrayOf(1) }, saved = saved)
        p.start(listOf(w("apple", "苹果"), w("gloam", "")), force = false); p.awaitDone()
        assertEquals("义gloam", saved["gloam"]); assertNull(saved["apple"], "本来有释义的不覆盖")
        val g = p.state.value.words.first { it.word == "gloam" }
        assertEquals("义gloam", g.zh)
        assertTrue(prompts.any { it.contains("义gloam") }, prompts.toString())
        assertTrue(ImagePrompt.build(g).contains("义gloam"))
        // 下次：以前模型补的释义直接用
        assertEquals("义gloam", GameMeanings.fill(listOf(w("gloam", "")), { null }, { null }, { null }, { l -> saved[l] })[0].zh)
    }

    @Test fun savedListWordsGetMeaningsWhenUsed() = runBlocking {
        val store = ConcurrentHashMap<String, String>()
        val c = GameCenter(CoroutineScope(SupervisorJob() + Dispatchers.Default), { k, v -> store[k] = v },
            GameImageService(ImageCache(tmp()).also { it.load() }, { null }, CoroutineScope(SupervisorJob())), DepictabilityChecker({ null }))
        c.meaningFiller = { ws -> GameMeanings.fill(ws, { null }, { null }, { l -> if (l == "lantern") GameMeanings.Meaning("灯笼", "n.") else null }, { null }) }
        val l = c.saveList("旧词单", listOf(w("lantern", ""), w("apple", "苹果")))
        val filled = c.meaningFiller(l.words)
        assertEquals("灯笼", filled[0].zh); assertEquals("apple", filled[1].word)
    }

    // ———————— AI 语音 ————————

    private fun tts(ds: Boolean, voice: String = "") = TtsModel("https://api.deepseek.com", "k", if (ds) "tts" else "gpt-4o-mini-tts", "prov", if (ds) "deepseek" else "openai", voice, 2)

    @Test fun ttsRequestBuildingBothFormats() {
        val d = tts(true, "tide")
        assertEquals("https://api.deepseek.com/v1/tools/tts", TtsRequest.url(d))
        assertEquals("https://api.deepseek.com/v1/tools/tts", TtsRequest.deepseekUrl("https://api.deepseek.com/v1"))
        val db = Json.parseToJsonElement(TtsRequest.body(d, "hello")).jsonObject
        assertEquals("hello", db["text"]!!.jsonPrimitive.content); assertEquals("tide", db["voice_id"]!!.jsonPrimitive.content); assertEquals("pcm", db["format"]!!.jsonPrimitive.content)
        assertEquals("stella", Json.parseToJsonElement(TtsRequest.body(tts(true), "x")).jsonObject["voice_id"]!!.jsonPrimitive.content)
        val o = tts(false, "nova").copy(baseUrl = "https://api.openai.com/v1")
        assertEquals("https://api.openai.com/v1/audio/speech", TtsRequest.url(o))
        val ob = Json.parseToJsonElement(TtsRequest.body(o, "hi")).jsonObject
        assertEquals("gpt-4o-mini-tts", ob["model"]!!.jsonPrimitive.content); assertEquals("hi", ob["input"]!!.jsonPrimitive.content)
        assertEquals("nova", ob["voice"]!!.jsonPrimitive.content); assertEquals("wav", ob["response_format"]!!.jsonPrimitive.content)
        assertTrue(TtsRequest.explain(400, "", true).contains("审核"))
    }

    private fun wav(dataLen: Int, declaredData: Int = dataLen): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val d = java.io.DataOutputStream(out)
        fun le32(v: Int) { d.writeByte(v and 0xff); d.writeByte((v shr 8) and 0xff); d.writeByte((v shr 16) and 0xff); d.writeByte((v shr 24) and 0xff) }
        fun le16(v: Int) { d.writeByte(v and 0xff); d.writeByte((v shr 8) and 0xff) }
        d.writeBytes("RIFF"); le32(36 + declaredData); d.writeBytes("WAVE")
        d.writeBytes("fmt "); le32(16); le16(1); le16(1); le32(8000); le32(16000); le16(2); le16(16)
        d.writeBytes("data"); le32(declaredData); d.write(ByteArray(dataLen))
        return out.toByteArray()
    }

    @Test fun cutOffBodyIsFailure() {
        HttpTtsSynthesizer.checkComplete(wav(1000))
        assertThrows(TtsException::class.java) { HttpTtsSynthesizer.checkComplete(wav(400, declaredData = 1000)) }
        assertThrows(TtsException::class.java) { HttpTtsSynthesizer.checkComplete(ByteArray(3)) }
    }

    private class Harness(val cache: TtsCache, model: TtsModel?, val synth: TtsSynthesizer, online: Boolean = true) {
        val played = CopyOnWriteArrayList<String>(); val system = CopyOnWriteArrayList<String>(); val notes = CopyOnWriteArrayList<String>()
        var stops = 0
        val speaker = TtsSpeaker(cache, { model }, { online }, playFile = { f, _ -> played += f.name }, stopFile = { stops++ },
            systemSpeak = { t, _ -> system += t }, systemStop = {}, notify = { notes += it }, synthOf = { synth }, policy = RetryPolicy(maxRetries = 0, baseDelayMs = 1))
    }

    @Test fun cacheHitAvoidsNetwork() = runBlocking {
        val m = tts(true, "stella"); val cache = TtsCache(tmp())
        val n = AtomicInteger()
        val h = Harness(cache, m, TtsSynthesizer { n.incrementAndGet(); wav(100) })
        h.speaker.speak("apple"); assertEquals(1, n.get()); assertEquals(1, h.played.size)
        h.speaker.stop()
        h.speaker.speak("apple"); assertEquals(1, n.get(), "第二次直接用缓存"); assertEquals(2, h.played.size)
        h.speaker.speak("river"); assertEquals(2, n.get())
        assertEquals(2, cache.count()); assertTrue(cache.totalBytes() > 0)
        // 换音色 → 另存一份
        val h2 = Harness(cache, m.copy(voice = "tide"), TtsSynthesizer { n.incrementAndGet(); wav(100) })
        h2.speaker.speak("apple"); assertEquals(3, n.get())
        cache.clear(); assertEquals(0, cache.count())
    }

    @Test fun fallbackToSystemTtsAndReasonOnce() = runBlocking {
        val cache = TtsCache(tmp())
        val none = Harness(cache, null, TtsSynthesizer { wav(10) })
        none.speaker.speak("apple"); assertEquals(listOf("apple"), none.system); assertTrue(none.notes.isEmpty(), "没配置不算失败，不提示")
        val fail = Harness(cache, tts(true), TtsSynthesizer { throw AiHttpException(503, "语音服务暂时不可用（503）") })
        fail.speaker.speak("apple"); fail.speaker.speak("river")
        assertEquals(listOf("apple", "river"), fail.system); assertEquals(1, fail.notes.size, "原因只提示一次")
        val off = Harness(cache, tts(true), TtsSynthesizer { wav(10) }, online = false)
        off.speaker.speak("apple"); assertEquals(listOf("apple"), off.system); assertTrue(off.notes[0].contains("网络"))
    }

    @Test fun tappingAgainStopsCurrentAudio() = runBlocking {
        val h = Harness(TtsCache(tmp()), tts(true), TtsSynthesizer { wav(10) })
        h.speaker.speak("apple"); assertTrue(h.speaker.speaking)
        h.speaker.speak("apple"); assertTrue(h.speaker.speaking)
        h.speaker.markAudible() // 已经出声
        val before = h.stops
        h.speaker.speak("apple")
        assertFalse(h.speaker.speaking); assertTrue(h.stops > before); assertEquals(1, h.played.size)
    }

    @Test fun ttsConcurrencyHonoured() = runBlocking {
        val inF = AtomicInteger(); val peak = AtomicInteger()
        val m = tts(false).copy(concurrency = 2, providerId = "p" + java.util.UUID.randomUUID())
        val synth = TtsSynthesizer { inF.incrementAndGet().also { n -> peak.accumulateAndGet(n) { a, b -> maxOf(a, b) } }; delay(40); inF.decrementAndGet(); wav(10) }
        val cache = TtsCache(tmp())
        coroutineScope { (1..8).map { i -> async(Dispatchers.Default) {
            TtsSpeaker(cache, { m }, { true }, { _, _ -> }, {}, { _, _ -> }, {}, {}, synthOf = { synth }, policy = RetryPolicy(maxRetries = 0)).speak("text" + i) } }.awaitAll() }
        assertTrue(peak.get() <= 2, "峰值 " + peak.get()); assertEquals(8, cache.count())
        assertTrue(m.gateKey.startsWith("tts|"))
    }

    // ———————— 复核：已缓存的词计入「检测 x/y」；旧词单 / 旧存档补释义 ————————

    @Test fun cachedVerdictsShowInCheckProgressBeforeRemainingBatchesFinish() = runBlocking {
        val words = (1..8).map { w("noun" + it) } + w("noun1")
        val cache = words.take(5).associate { it.key to DepictVerdict(it.key, it.word, false, "抽象", byModel = true) }
        val gate = CompletableDeferred<Unit>()
        val asked = CopyOnWriteArrayList<String>()
        val ck = DepictabilityChecker({ model }, callerOf = { _ -> { msgs -> wordsIn(msgs).also { asked += it }; gate.await(); reply(wordsIn(msgs)) } })
        val p = GameImagePipeline(CoroutineScope(SupervisorJob() + Dispatchers.Default), ck, GameImageService(ImageCache(tmp()).also { it.load() }, { null }, CoroutineScope(SupervisorJob())),
            { cache }, {}, { null })
        p.start(words, force = false)
        withTimeout(10_000) { while (p.state.value.checkDone < 5) delay(10) }
        val mid = p.state.value
        assertTrue(p.running, "剩下的批次还被挡住，检测应该还没结束")
        assertEquals(8, mid.checkTotal, "重复的词只算一次")
        assertEquals(5, mid.checkDone, "已缓存的 5 个词要先计入「检测 5/8」")
        assertEquals("检测 5/8", mid.checkLabel)
        assertEquals(5, mid.notDepictable.size)
        assertTrue(mid.notDepictable.all { it.zh.isNotBlank() }, "缓存的结果也要带上释义")
        gate.complete(Unit); p.awaitDone()
        assertEquals(3, asked.size)
        assertEquals(8, p.state.value.checkDone)
    }

    @Test fun cachedCheckResultsGetWordMeaningWhenTheyHaveNone() = runBlocking {
        val words = listOf(w("freedom", "自由"))
        val cache = mapOf(words[0].key to DepictVerdict(words[0].key, "freedom", false, "抽象", byModel = true, zh = ""))
        val rep = DepictabilityChecker({ null }).check(words, cache)
        assertEquals("自由", rep.verdicts.single().zh)
    }

    @Test fun savedListAndResumedSessionGetMeaningsBeforeDetection() = runBlocking {
        val filler: suspend (List<GameWord>) -> List<GameWord> = { ws -> GameMeanings.fill(ws, { null }, { null },
            { l -> if (l == "lantern") GameMeanings.Meaning("灯笼", "n.") else null }, { l -> if (l == "kettle") "水壶" else null }) }
        // 旧词单里的一关：单词没有释义
        val oldList = listOf(w("lantern", ""), w("apple", "苹果"), w("lantern", ""))
        val sent = CopyOnWriteArrayList<String>()
        val ck = DepictabilityChecker({ model }, callerOf = { _ -> { msgs -> sent += msgs[1].jsonObject["content"]!!.jsonPrimitive.content; reply(wordsIn(msgs)) } })
        val p = GameImagePipeline(CoroutineScope(SupervisorJob() + Dispatchers.Default), ck, GameImageService(ImageCache(tmp()).also { it.load() }, { null }, CoroutineScope(SupervisorJob())),
            { emptyMap() }, {}, { null }, fillMeanings = filler)
        p.start(oldList, force = false); p.awaitDone()
        assertEquals(2, p.state.value.checkTotal, "补释义后重复的词合并")
        assertEquals("灯笼", p.state.value.words.first { it.word == "lantern" }.zh)
        assertTrue(sent.isNotEmpty() && sent.any { it.contains("lantern (n.) — 灯笼") }, sent.toString())
        // 旧存档（续玩）里的词：开局时同样补释义，再并回这一局
        val resumed = listOf(w("kettle", ""), w("river", "河"))
        val merged = app.yejian.english.ui.game.mergeMeaningsForTest(resumed, filler(resumed))
        assertEquals("水壶", merged[0].zh); assertEquals("河", merged[1].zh)
        assertEquals("水壶", app.yejian.english.ui.game.noticeWithMeanings(listOf(DepictVerdict("k", "kettle", false, "r")), merged)[0].zh)
    }
}
