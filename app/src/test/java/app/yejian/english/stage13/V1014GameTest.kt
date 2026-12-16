package app.yejian.english.stage13

import app.yejian.english.ai.*
import app.yejian.english.domain.backup.BackupCodec
import app.yejian.english.domain.backup.BackupPayload
import app.yejian.english.domain.game.*
import app.yejian.english.game.GameCenter
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** v1.0.14 拼写游戏：引擎 / 选词与词单 / 出图检测 / 配图缓存 / 进度与历史 / 预设与备份。 */
class V1014GameTest {
    private fun w(word: String, zh: String = "释义", pos: String = "n.", ex: String = "", new: Boolean = true) = GameWord(word, zh, pos, ex, new)
    private val ten = listOf("apple", "river", "candle", "window", "tiger", "bread", "ladder", "pencil", "garden", "bottle").map { w(it, "中文" + it) }
    private fun engine(words: List<GameWord> = ten, s: GameSettings = GameSettings(accelerate = false, fallSec = 10f, spawnSec = 2f, maxOnScreen = 3), seed: Long = 7L) =
        GameEngine(words, s, seed).also { it.setViewport(360f * 3, 1500f, 120f, 3f) }
    private fun GameEngine.run(sec: Double, dt: Double = 1.0 / 60) { var t = 0.0; while (t < sec - 1e-9) { step(dt); t += dt } }
    private fun GameEngine.falling() = cards.filter { it.active && it.state == GameEngine.CardState.FALLING }
    private fun GameEngine.answerOf(c: GameEngine.Card) = words[c.word].word

    // ———————— 引擎 ————————

    @Test fun spawnsFirstCardImmediatelyThenByInterval() {
        val e = engine()
        e.step(1.0 / 60); assertEquals(1, e.fallingCount)
        e.run(1.5); assertEquals(1, e.fallingCount, "间隔 2 秒内不出第二张")
        e.run(0.6); assertEquals(2, e.fallingCount)
    }

    @Test fun fallIsTimeBasedNotFrameBased() {
        val a = engine(); val b = engine()
        a.run(5.0, 1.0 / 60); b.run(5.0, 1.0 / 144)
        val pa = a.progress(a.falling().minBy { it.seq }); val pb = b.progress(b.falling().minBy { it.seq })
        assertEquals(pa, pb, 0.01f)
        assertEquals(0.5f, pa, 0.02f) // fallSec = 10
        // 一帧最多推进 0.1 秒（切回前台不瞬移）
        val c = engine(); c.step(1.0 / 60); val before = c.simT; c.step(5.0); assertEquals(before + 0.1, c.simT, 1e-9)
    }

    @Test fun missesAreCountedConsistently() {
        val s = GameSettings(accelerate = false, fallSec = 3f, spawnSec = 1f, maxOnScreen = 3, lives = 10, repeatWrong = 0)
        val e = engine(ten.take(5), s)
        e.run(30.0)
        assertTrue(e.finished)
        assertEquals(5, e.missed); assertEquals(5, e.evMiss); assertEquals(5, 10 - e.lives)
        val r = e.result()
        assertEquals(5, r.missed); assertEquals(5, r.wrongWords.size); assertEquals(0f, r.accuracy)
        assertEquals(0, r.stars, "全部漏掉不给星")
    }

    @Test fun missedWordRepeatsWhenConfigured() {
        val s = GameSettings(accelerate = false, fallSec = 3f, spawnSec = 1f, lives = 10, repeatWrong = 1)
        val e = engine(ten.take(2), s); e.run(40.0)
        assertEquals(4, e.missed, "每个词漏掉后重出 1 次，也漏掉")
    }

    @Test fun autoClearOnExactMatchIgnoringCaseAndSpaces() {
        val e = engine(); e.step(1.0 / 60)
        val c = e.falling().single(); val ans = e.answerOf(c)
        assertFalse(e.onInput(ans.dropLast(1)))
        assertTrue(e.onInput(" " + ans.uppercase() + " "))
        assertEquals(1, e.correct); assertEquals(GameEngine.CardState.MATCHED, c.state)
        assertTrue(e.score > 0); assertTrue(e.pCount > 0)
    }

    @Test fun wrongSubmitPenalisesButNeverBelowZero() {
        val e = engine(); e.step(1.0 / 60)
        assertFalse(e.onSubmit("zzz")); assertEquals(0, e.score); assertEquals(1, e.wrongSubmits); assertEquals(1, e.evWrong)
        assertFalse(e.onSubmit("   ")); assertEquals(1, e.wrongSubmits, "空输入不算错")
        e.onInput(e.answerOf(e.falling().single())); val sc = e.score; assertEquals(1, e.combo)
        e.onSubmit("nope"); assertEquals(sc - 9, e.score); assertEquals(0, e.combo)
        assertTrue(e.onSubmit(e.run(2.1).let { e.answerOf(e.falling().first()) }), "按完成键时对上也算对")
    }

    @Test fun comboAddsBonus() {
        val e = engine(s = GameSettings(accelerate = false, fallSec = 20f, spawnSec = 0.5f, maxOnScreen = 4, levelEvery = 100))
        e.run(2.0); val cs = e.falling().sortedBy { it.seq }; assertTrue(cs.size >= 3)
        val pts = IntArray(3); for (i in 0 until 3) { val before = e.score; e.onInput(e.answerOf(cs[i])); pts[i] = e.score - before }
        assertEquals(3, e.combo); assertEquals(3, e.maxCombo)
        // 同样长度的词比较不准，这里只看连击奖励带来的递增趋势（2 连起每次 +min(combo,10)*2）
        assertTrue(pts[2] - (20 + 2 * e.words[cs[2].word].word.length) >= 6)
    }

    @Test fun levelUpAfterEveryNCorrect() {
        val e = engine(s = GameSettings(accelerate = true, fallSec = 20f, spawnSec = 0.5f, maxOnScreen = 4, levelEvery = 3))
        repeat(3) { while (e.falling().isEmpty() || e.inLevelUp) e.step(1.0 / 60); e.onInput(e.answerOf(e.falling().first())) }
        assertEquals(2, e.level); assertEquals(1, e.evLevel); assertTrue(e.inLevelUp)
        assertTrue(e.fallFor(2) < e.fallFor(1), "升关后更快")
        val t = e.simT; e.step(0.05); assertEquals(t, e.simT, "升关动画期间卡片冻结")
    }

    @Test fun starRules() {
        assertEquals(0, GameRules.stars(false, 1f)); assertEquals(3, GameRules.stars(true, 0.95f)); assertEquals(2, GameRules.stars(true, 0.8f))
        assertEquals(1, GameRules.stars(true, 0.6f)); assertEquals(0, GameRules.stars(true, 0.4f))
    }

    /** 结算页分数 == 游戏中最后显示的分数（随机打一局，含答对 / 拼错 / 漏掉 / 买提示）。 */
    @Test fun finalScoreEqualsLiveScore() {
        repeat(20) { seed ->
            val rnd = java.util.Random(seed.toLong())
            val e = engine(seed = seed.toLong(), s = GameSettings(accelerate = true, fallSec = 6f, spawnSec = 1f, maxOnScreen = 4, lives = 5, levelEvery = 3))
            var guard = 0
            while (!e.finished && guard++ < 20_000) {
                e.step(1.0 / 60)
                val f = e.falling()
                if (f.isNotEmpty() && rnd.nextInt(90) == 0) e.onInput(e.answerOf(f.first()))
                if (rnd.nextInt(400) == 0) e.onSubmit("wrongword")
                if (rnd.nextInt(600) == 0) e.buyHint()
            }
            assertTrue(e.finished)
            val live = e.score; val r = e.result()
            assertEquals(live, r.score, "seed " + seed)
            assertEquals(e.correct, r.correct); assertEquals(e.missed, r.missed)
            val center = center(); val h = center.recordResult(SessionMeta(), r, 1L)
            assertEquals(live, h.score)
        }
    }

    @Test fun endlessNeverClearsAndNoLoseKeepsLives() {
        val e = engine(ten.take(3), GameSettings(levelRule = LevelRule.ENDLESS, noLose = true, accelerate = false, fallSec = 2f, spawnSec = 0.5f))
        e.run(60.0)
        assertFalse(e.finished); assertTrue(e.missed > 3, "无尽模式词用完会再来"); assertEquals(3, e.lives)
        e.quit(); assertEquals(GameEngine.Outcome.QUIT, e.outcome)
    }

    @Test fun countdownEndsWithTimeUp() {
        val e = engine(s = GameSettings(timer = TimerMode.COUNTDOWN, countdownSec = 10, noLose = true, accelerate = false, fallSec = 30f))
        e.run(10.5); assertEquals(GameEngine.Outcome.TIME_UP, e.outcome)
    }

    @Test fun pauseFreezesAndSnapshotRoundTripsThroughJson() {
        val e = engine(s = GameSettings(accelerate = true, fallSec = 8f, spawnSec = 1.5f, maxOnScreen = 3, levelEvery = 4, lives = 4))
        e.run(3.0); e.onInput(e.answerOf(e.falling().first())); e.onSubmit("xx"); e.run(1.0)
        e.paused = true; val t = e.simT; e.step(0.05); assertEquals(t, e.simT)
        val snap = e.snapshot(SessionMeta(SessionMeta.MODE_CAMPAIGN, "词单闯关", "l1", 2, 5L))
        val back = GameKv.decSession(GameKv.encSession(snap))!!
        assertEquals(snap, back)
        val r = GameEngine.restore(back).also { it.setViewport(360f * 3, 1500f, 120f, 3f) }
        e.paused = false
        assertEquals(e.score, r.score); assertEquals(e.lives, r.lives); assertEquals(e.fallingCount, r.fallingCount)
        assertEquals(e.falling().sortedBy { it.seq }.map { e.progress(it) }, r.falling().sortedBy { it.seq }.map { r.progress(it) })
        // 恢复后接着玩，两边走得一样
        repeat(300) { e.step(1.0 / 60); r.step(1.0 / 60) }
        assertEquals(e.missed, r.missed); assertEquals(e.score, r.score); assertEquals(e.remainingInQueue, r.remainingInQueue)
    }

    /** 每帧 step：8 张卡 + 300+ 个粒子，平均 < 1 ms（JVM 上测；真机另行用帧率浮层看）。 */
    @Test fun stepIsCheapWith8CardsAnd300Particles() {
        val many = (1..30).map { w("word" + ('a' + it), "词" + it) }
        val e = GameEngine(many, GameSettings(accelerate = false, fallSec = 40f, spawnSec = 0.5f, maxOnScreen = 8, levelRule = LevelRule.ENDLESS, noLose = true), 3L)
        e.setViewport(1080f, 6000f, 120f, 2.75f)
        var g = 0; while (e.fallingCount < 8 && g++ < 10_000) e.step(1.0 / 60)
        assertEquals(8, e.fallingCount)
        // 预热
        repeat(20) { e.burstForTest(7); repeat(60) { e.step(1.0 / 240) } }
        var total = 0L; var steps = 0; var minParticles = Int.MAX_VALUE
        repeat(100) {
            e.burstForTest(7); e.step(1.0 / 240)
            minParticles = minOf(minParticles, e.pCount)
            val t0 = System.nanoTime(); repeat(50) { e.step(1.0 / 240) }; total += System.nanoTime() - t0; steps += 50
        }
        val avgUs = total / steps / 1000.0
        println("step avg = " + avgUs + " µs, cards = " + e.fallingCount + ", min particles = " + minParticles)
        assertTrue(minParticles >= 300, "粒子数 " + minParticles)
        assertTrue(e.fallingCount >= 8)
        assertTrue(avgUs < 1000.0, "平均每帧 " + avgUs + " µs")
    }

    // ———————— 选词 / 词单 / 进度 ————————

    @Test fun wordPoolMergesBySenseAndPickerWorks() {
        val a = listOf(w("Bank", "银行", new = false), w("bank", "河岸"), w("apple", "苹果", new = false))
        val b = listOf(w("bank", "银行；存钱的地方", new = true), w("tiger", "老虎"))
        val pool = WordPool.merge(a, b)
        assertEquals(4, pool.size, "同一拼写不同义项分开；同义项合并")
        assertTrue(pool.first { it.zh == "银行" }.isNew, "合并后只要一处是生词就算生词")
        val p = WordPicker(pool)
        p.onlyNew(); assertEquals(3, p.count)
        p.query = "苹"; assertEquals(1, p.visible().size); p.selectAllVisible(); assertEquals(4, p.count)
        p.clear(); assertEquals(0, p.count); p.toggle(pool[0].key); assertEquals(listOf(pool[0]), p.selectedWords())
        p.setAll(pool.drop(1)); assertEquals(0, p.count, "来源变了，已选里不存在的词去掉")
    }

    @Test fun roundsSplitLevelsAndBatches() {
        val words = (1..23).map { w("w" + it) }
        assertEquals(3, Rounds.levelCount(23, 10)); assertEquals(3, Rounds.level(words, 10, 2).size)
        val (b1, c1) = Rounds.batch(words, 10, 0); val (b2, c2) = Rounds.batch(words, 10, c1); val (b3, _) = Rounds.batch(words, 10, c2)
        assertEquals(10, b1.size); assertNotEquals(b1, b2); assertEquals(words[20], b3[0], "每局接着上次往后抽")
    }

    @Test fun spellMasteryAndListProgress() {
        val sb = SpellBook(3); val k = ten[0].key
        repeat(2) { sb.apply(listOf(WordOutcome(k, "apple", 1, 0)), 1) }; assertFalse(sb.isMastered(k))
        sb.apply(listOf(WordOutcome(k, "apple", 1, 0)), 2); assertTrue(sb.isMastered(k))
        sb.apply(listOf(WordOutcome(k, "apple", 0, 1)), 3); assertFalse(sb.isMastered(k), "拼错一次掌握清零")
        val sb2 = SpellBook(); sb2.load(sb.encode()); assertEquals(sb.stats, sb2.stats)

        fun res(stars: Int, score: Int) = GameResult(score, 5, 0, 0, 1f, 1000, stars, stars > 0, "CLEARED", 3, 1, emptyList(), emptyList())
        var p = ListProgress("l"); assertTrue(p.unlocked(0)); assertFalse(p.unlocked(1))
        p = p.record(0, res(2, 100)); assertTrue(p.unlocked(1)); assertEquals(1, p.current(3))
        p = p.record(0, res(1, 50)); assertEquals(2, p.stars[0], "保留最好成绩"); assertEquals(100, p.best[0])
        p = p.record(1, res(0, 10)); assertFalse(p.unlocked(2), "0 星不解锁")
    }

    @Test fun centerRecordsHistoryProgressSpellAndPersists() = runBlocking {
        val store = ConcurrentHashMap<String, String>()
        val c = center(store)
        val l = c.saveList("测试", ten, 5, now = 1)
        assertEquals(2, l.levelCount)
        val e = engine(Rounds.level(l.words, 5, 0), GameSettings(accelerate = false, fallSec = 10f, spawnSec = 0.5f, maxOnScreen = 5))
        while (!e.finished) { e.step(1.0 / 60); e.falling().firstOrNull()?.let { e.onInput(e.answerOf(it)) } }
        val r = e.result(); assertEquals(3, r.stars)
        c.recordResult(SessionMeta(SessionMeta.MODE_CAMPAIGN, "词单闯关", l.id, 0), r, 10)
        c.saveSession(e.snapshot(SessionMeta())); c.clearSession()
        c.flushNow()
        val c2 = center(); c2.preload(store)
        assertEquals(1, c2.history.value.size); assertEquals(r.score, c2.history.value[0].score)
        assertEquals(3, c2.progressOf(l.id).stars[0]); assertTrue(c2.progressOf(l.id).unlocked(1))
        assertEquals(listOf(l), c2.lists.value)
        assertNull(c2.session.value)
        assertEquals(5, r.perWord.size)
        c2.setLevelSize(l.id, 10); assertEquals(0, c2.progressOf(l.id).totalStars, "改了每关词数，旧星作废")
    }

    @Test fun batchedWritesCoalesce() = runBlocking {
        val writes = AtomicInteger(); val store = ConcurrentHashMap<String, String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val c = GameCenter(scope, { k, v -> writes.incrementAndGet(); store[k] = v }, imgService(File(tmp(), "x")), DepictabilityChecker({ null }), Dispatchers.Default, 50)
        repeat(30) { i -> c.updatePrefs { it.copy(masterStreak = 1 + i % 5) } }
        delay(400)
        assertEquals(1, writes.get(), "30 次改偏好只写 1 次")
        scope.cancel()
    }

    @Test fun customPresetsPersistAndBackupRoundTrip() = runBlocking {
        val store = ConcurrentHashMap<String, String>()
        val c = center(store)
        val p = c.saveCustomPreset("我的快速", GameSettings(fallSec = 6f, lives = 2, imagePct = 80))
        c.updatePrefs { it.copy(sound = false, fpsOverlay = true, freePresetId = p.id) }
        c.flushNow()
        val c2 = center(); c2.preload(store)
        assertEquals(listOf(p), c2.customPresets.value); assertEquals(4, c2.allPresets().size)
        assertFalse(c2.prefs.value.sound); assertTrue(c2.prefs.value.fpsOverlay); assertEquals(p.id, c2.prefs.value.freePresetId)

        // 备份：game 字段 k\u0000v 往返
        val payload = BackupPayload(game = store.map { (k, v) -> k + "\u0000" + v })
        val codec = BackupCodec(1000)
        val (_, back) = codec.decode(codec.encode(payload, "password1".toCharArray(), 1), "password1".toCharArray())
        val restored = back.game.associate { it.substringBefore("\u0000") to it.substringAfter("\u0000") }
        val c3 = center(); c3.preload(restored)
        assertEquals(listOf(p), c3.customPresets.value)
        // 旧备份没有 game 字段 → 正常读出，当作没玩过
        val legacy = Json { ignoreUnknownKeys = true }.decodeFromString(BackupPayload.serializer(), "{\"articles\":[],\"cards\":[],\"prefs\":{\"theme\":\"dark\"}}")
        assertTrue(legacy.game.isEmpty()); assertEquals("dark", legacy.prefs["theme"])
        val c4 = center(); c4.preload(emptyMap()); assertTrue(c4.lists.value.isEmpty()); assertEquals(GamePrefs(), c4.prefs.value)
    }

    @Test fun corruptStoredGameDataFallsBackSafely() {
        val c = center(); c.preload(mapOf(GameKv.PREFS to "{oops", GameKv.HIST to "[1,2", GameKv.LIST + "a" to "nope", GameKv.SESSION to "{}"))
        assertEquals(GamePrefs(), c.prefs.value); assertTrue(c.history.value.isEmpty()); assertTrue(c.lists.value.isEmpty()); assertNull(c.session.value)
    }

    // ———————— 出图检测 ————————

    private val dw = listOf(w("apple", "苹果"), w("freedom", "自由"), w("swim", "游泳", "v."))

    @Test fun depictabilityParsesFencedAndMessyJson() {
        val fenced = "\u0060\u0060\u0060json\n{\"items\":[{\"i\":1,\"word\":\"apple\",\"depictable\":true,\"reason\":\"水果\"},{\"i\":2,\"word\":\"freedom\",\"depictable\":false,\"reason\":\"抽象\"},]}\n\u0060\u0060\u0060"
        val m = Depictability.parse(fenced, dw)
        assertEquals(true, m[0]?.depictable); assertEquals(false, m[1]?.depictable); assertEquals("抽象", m[1]?.reason)
        val arr = Depictability.parse("好的：[{\"word\":\"swim\",\"ok\":\"yes\"},{\"word\":\"apple\",\"drawable\":\"是\"}] 以上", dw)
        assertEquals(true, arr[2]?.depictable); assertEquals(true, arr[0]?.depictable)
        val obj = Depictability.parse("{\"apple\": true, \"freedom\": {\"depictable\": false, \"reason\": \"抽象概念\"}}", dw)
        assertEquals(true, obj[0]?.depictable); assertEquals("抽象概念", obj[1]?.reason)
        val broken = Depictability.parse("{\"items\":[{\"i\":1,\"depictable\":true}, {\"i\":3,\"depictable\":false,\"reason\":\"x\" ", dw)
        assertEquals(true, broken[0]?.depictable, "截断的 JSON 尽量逐条取")
        assertTrue(Depictability.parse("抱歉，我无法回答", dw).isEmpty())
        assertTrue(Depictability.parse("", dw).isEmpty())
    }

    @Test fun posHeuristics() {
        assertTrue(Depictability.heuristic(w("the", "这", "art.")) is Depictability.Heur.No)
        assertTrue(Depictability.heuristic(w("quickly", "快地", "adv.")) is Depictability.Heur.No)
        assertTrue(Depictability.heuristic(w("although", "虽然", "conj.")) is Depictability.Heur.No)
        assertTrue(Depictability.heuristic(w("slowly", "慢慢地", "")) is Depictability.Heur.No)
        assertFalse(Depictability.heuristic(w("butterfly", "蝴蝶", "")) is Depictability.Heur.No)
        assertEquals(Depictability.Heur.Likely(false, "抽象名词，难以画出"), Depictability.heuristic(w("importance", "重要性", "n.")))
        assertTrue((Depictability.heuristic(w("apple", "苹果", "n.")) as Depictability.Heur.Likely).depictable)
        // 规则说不能画的，模型说能画也不画；其余以模型为准
        assertFalse(Depictability.combine(w("the", "这", "art."), Depictability.ModelItem("the", true, "")).depictable)
        assertFalse(Depictability.combine(w("apple", "苹果"), Depictability.ModelItem("apple", false, "歧义")).depictable)
        assertFalse(Depictability.needsModel(w("of", "的", "prep.")))
    }

    @Test fun checkerBatchesSkipsCachedAndFallsBack() = runBlocking {
        val words = (1..85).map { w("noun" + it, "东西" + it) } + w("quickly", "快地", "adv.")
        val calls = AtomicInteger()
        val model = CheckModel(app.yejian.english.ai.ConfiguredSenseAi.Target("http://x", "k", "m", "openai", null, false), "p", 3)
        val ck = DepictabilityChecker({ model }, callerOf = { _ ->
            { msgs ->
                calls.incrementAndGet()
                val user = msgs.toString(); val n = Regex("noun\\d+").findAll(user).count()
                "{\"items\":[" + (1..n).joinToString(",") { "{\"i\":" + it + ",\"depictable\":" + (it % 2 == 0) + ",\"reason\":\"r\"}" } + "]}"
            } })
        val rep = ck.check(words)
        assertEquals(22, calls.get(), "85 个要问的词，每批 4 → 22 次；副词不问模型")
        assertTrue(rep.usedModel); assertNull(rep.modelError)
        assertEquals(86, rep.verdicts.size); assertFalse(rep.verdicts.last().depictable)
        assertTrue(rep.notDepictable.any { it.word == "quickly" && it.reason.contains("副词") })
        val cache = rep.verdicts.associateBy { it.key }
        val again = ck.check(words, cache); assertEquals(22, calls.get(), "模型结论缓存后不再问"); assertEquals(rep.verdicts, again.verdicts)

        val failing = DepictabilityChecker({ model }, callerOf = { { _ -> throw AiHttpException(500, "服务器错误") } }).check(dw)
        assertNotNull(failing.modelError); assertFalse(failing.usedModel); assertEquals(3, failing.verdicts.size)
        val none = DepictabilityChecker({ null }).check(dw)
        assertTrue(none.modelError!!.contains("没配置")); assertTrue(none.verdicts.first { it.word == "apple" }.depictable)
    }

    // ———————— 出图提示词 ————————

    @Test fun imagePromptForbidsTextAndPinsSense() {
        val bankMoney = w("bank", "银行", "n."); val bankRiver = w("bank", "河岸；堤", "n.")
        val p1 = ImagePrompt.build(bankMoney); val p2 = ImagePrompt.build(bankRiver)
        listOf(p1, p2).forEach { p ->
            assertTrue(p.contains("NO text", ignoreCase = false) || p.contains("no text", ignoreCase = true))
            assertTrue(p.contains("no letters", ignoreCase = true)); assertTrue(p.contains("Do not write the word"))
            assertTrue(p.contains("single", ignoreCase = true)); assertTrue(p.contains("#E8E5DF"))
        }
        assertTrue(p1.contains("银行")); assertTrue(p2.contains("河岸")); assertNotEquals(p1, p2)
        assertTrue(ImagePrompt.build(w("swim", "游泳", "v.")).contains("doing this action"))
        assertNotEquals(bankMoney.key, bankRiver.key, "缓存按 拼写 + 义项 区分")
        assertEquals(GameText.key("Bank ", "银行"), bankMoney.key)
    }

    // ———————— 配图缓存 / 生成 ————————

    private fun tmp(): File = java.nio.file.Files.createTempDirectory("game-img").toFile()
    private fun imgModel(conc: Int) = ImageModel("http://x", "k", "img-" + java.util.UUID.randomUUID(), "p", conc)
    private fun imgService(dir: File, model: ImageModel? = null, gen: ImageGenerator = ImageGenerator { byteArrayOf(1, 2, 3) }) =
        GameImageService(ImageCache(dir).also { it.load() }, { model }, CoroutineScope(SupervisorJob() + Dispatchers.Default), { gen },
            RetryPolicy(maxRetries = 1, baseDelayMs = 1, maxDelayMs = 2))

    @Test fun cacheReusesImagesAcrossRunsAndRestarts() = runBlocking {
        val dir = tmp(); val m = imgModel(2)
        val s = imgService(dir, m)
        val p = s.ensure(ten.take(4)); assertEquals(4, p.generated); assertEquals(4, s.requests.get()); assertEquals("已画 4/4", p.label)
        s.ensure(ten.take(4)); assertEquals(4, s.requests.get(), "画过的词不再请求")
        val s2 = imgService(dir, m) // 重启：从磁盘读索引
        assertTrue(s2.cache.has(ten[0].key)); assertEquals(4, s2.cache.count)
        s2.ensure(ten.take(5)); assertEquals(1, s2.requests.get(), "只补画缺的 1 张")
        assertTrue(s2.cache.totalBytes() > 0)
        s2.cache.delete(ten[0].key); assertFalse(s2.cache.has(ten[0].key)); s2.cache.clear(); assertEquals(0, s2.cache.count)
    }

    @Test fun failuresAreListedPerWordNeverSilentlySkipped() = runBlocking {
        val s = imgService(tmp(), imgModel(3), ImageGenerator { p -> if (p.contains("\"tiger\"")) throw AiHttpException(400, "模型拒绝生成（内容审核）") else byteArrayOf(9) })
        val p = s.ensure(ten.take(6))
        assertEquals(5, p.generated); assertEquals(1, p.failures.size)
        assertEquals("tiger", p.failures[0].word); assertTrue(p.failures[0].reason.contains("拒绝"))
        assertEquals(5, p.done); assertEquals(6, p.total)
        val none = imgService(tmp(), null).ensure(ten.take(3))
        assertTrue(none.noModel); assertEquals(3, none.failures.size); assertTrue(none.failures.all { it.reason.contains("生图模型") })
    }

    @Test fun perModelConcurrencyIsHonoured() = runBlocking {
        val inFlight = AtomicInteger(); val peak = AtomicInteger()
        val gen = ImageGenerator { inFlight.incrementAndGet().also { n -> peak.accumulateAndGet(n) { a, b -> maxOf(a, b) } }; delay(40); inFlight.decrementAndGet(); byteArrayOf(1) }
        val s = imgService(tmp(), imgModel(2), gen)
        val words = (1..10).map { w("thing" + it, "物" + it) }
        val p = s.ensure(words)
        assertEquals(10, p.generated); assertTrue(peak.get() <= 2, "峰值 " + peak.get()); assertEquals(2, peak.get()); assertTrue(p.peak <= 2)
    }

    @Test fun transientErrorsRetryWithBackoff() = runBlocking {
        val n = AtomicInteger()
        val s = imgService(tmp(), imgModel(1), ImageGenerator { if (n.incrementAndGet() == 1) throw AiHttpException(429, "rate") else byteArrayOf(1) })
        val p = s.ensure(ten.take(1)); assertEquals(1, p.generated); assertEquals(2, n.get())
    }

    @Test fun backgroundPregenerationPublishesProgress() = runBlocking {
        val s = imgService(tmp(), imgModel(2), ImageGenerator { delay(20); byteArrayOf(1) })
        val job = s.pregenerate(ten); assertSame(job, s.pregenerate(ten), "已经在跑就不重复开")
        job.join()
        val p = s.progress.value; assertFalse(p.running); assertEquals(10, p.done); assertEquals("已画 10/10", p.label)
    }

    private fun center(store: MutableMap<String, String> = ConcurrentHashMap()) =
        GameCenter(CoroutineScope(SupervisorJob() + Dispatchers.Default), { k, v -> store[k] = v }, imgService(tmp()), DepictabilityChecker({ null }), Dispatchers.Default, 60_000)
}
