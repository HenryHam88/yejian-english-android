package app.yejian.english.stage16

import app.yejian.english.ai.ImageCache
import app.yejian.english.domain.game.*
import app.yejian.english.game.GameCenter
import app.yejian.english.ai.*
import kotlinx.coroutines.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File

/** v1.0.18 选词「随机抽」：不重复、抽完确认洗牌、重启后保留、复习 / 新词比例、优先已有配图、搜索筛选。 */
class V1018DrawTest {
    private val t0 = 1_800_000_000_000L
    private fun words(n: Int, prefix: String = "w") = (1..n).map { GameWord(prefix + it, "义" + it, "n.") }
    private fun deck(ws: List<GameWord>, seed: Long = 7) = WordDraw.sync(null, "bank:x", "初中", ws.map { WordDraw.id(it) }, seed, t0)
    private fun draw(d: DrawDeck, pool: List<GameWord>, n: Int, review: Int = 30, img: Boolean = false, stats: Map<String, SpellStat> = emptyMap(),
                     hasImage: (GameWord) -> Boolean = { false }, selected: Set<String> = emptySet(), now: Long = t0) =
        WordDraw.draw(d, pool, selected, n, review, img, stats, hasImage, now)

    @Test fun noRepeatsUntilExhausted() {
        val ws = words(50)
        var d = deck(ws)
        val seen = ArrayList<String>()
        repeat(5) {
            val r = draw(d, ws, 10, review = 0); d = r.deck
            assertEquals(10, r.picked.size); assertFalse(r.reshuffled)
            seen += r.picked.map { WordDraw.id(it) }
        }
        assertEquals(50, seen.toSet().size, "5 次 × 10 个，整副 50 个都不重复")
        assertEquals(50 to 50, WordDraw.progress(d))
    }

    @Test fun stopUntilExplicitRestart() {
        val ws = words(15)
        val a = draw(deck(ws), ws, 10, review = 0)
        val b = draw(a.deck, ws, 10, review = 0)
        assertEquals(5, b.picked.size)
        assertEquals(15, (a.picked + b.picked).distinct().size)
        assertTrue(draw(b.deck, ws, 1, review = 0).picked.isEmpty())
        val reset = WordDraw.restart(b.deck, setOf("w1"), t0)
        assertEquals(listOf(ws.first()), draw(reset, ws, 10, review = 0).picked)
    }

    @Test fun switchSourcesSaveReloadAndUndo() {
        val junior = words(100)
        val senior = junior.take(80) + words(100, "high")
        val old = deck(junior).copy(drawn = junior.map { it.answer }.toSet())
        val before = WordDraw.shared(listOf(old, old.copy(source = "bank:x+notebook")))
        assertEquals(80, senior.count { it.answer in before.drawn })
        val pool = junior + senior
        val union = WordDraw.extend(before, pool.map { it.answer }.toSet(), t0)
        assertEquals(100 to 200, WordDraw.progress(union))
        for (images in listOf(true, false)) {
            val result = draw(union, pool, 110, 0, images, hasImage = { it in junior })
            assertEquals(100, result.picked.size)
            assertTrue(result.picked.none { it in junior })
            val loaded = WordDraw.shared(listOf(old, WordDraw.decode(WordDraw.encode(result.deck))!!))
            assertEquals(200 to 200, WordDraw.progress(loaded))
            val undone = WordDraw.shared(listOf(old, WordDraw.decode(WordDraw.encode(before))!!))
            assertEquals(100, undone.drawn.size)
        }
    }

    @Test fun selectedSavedAndDifferentSenses() {
        val ws = listOf(GameWord("Book", "书"), GameWord("book", "预订"), GameWord("pen", "笔"))
        val d = deck(ws)
        assertEquals(2, draw(d, ws, 10, 0).picked.size)
        assertEquals(listOf(ws.last()), draw(d, ws, 10, 0, selected = setOf(ws[1].key)).picked)
        val r = WordDraw.draw(d, ws, emptySet(), 10, 0, true, emptyMap(), { it == ws[1] }, t0, setOf("pen"))
        assertEquals(listOf(ws[1]), r.picked)
        val again = WordDraw.draw(r.deck, ws, emptySet(), 1, 0, true, emptyMap(), { it != ws.last() }, t0, allowRepeat = true)
        assertEquals(listOf(ws.last()), again.picked)
        val repeat = WordDraw.draw(again.deck, ws, emptySet(), 3, 0, false, emptyMap(), { false }, t0, allowRepeat = true)
        assertEquals(2, repeat.reused)
    }

    @Test fun persistedAcrossRestart() = runBlocking {
        val store = java.util.concurrent.ConcurrentHashMap<String, String>()
        val ws = words(40)
        fun center(scope: CoroutineScope) = GameCenter(scope, { k, v -> store[k] = v }, GameImageService(ImageCache(java.nio.file.Files.createTempDirectory("d").toFile()), { null }, scope), DepictabilityChecker({ null }))
        val s1 = CoroutineScope(SupervisorJob())
        val c1 = center(s1)
        var d = deck(ws)
        val r1 = draw(d, ws, 10, review = 0); d = r1.deck; c1.saveDeck(d)
        val r2 = draw(d, ws, 10, review = 0); d = r2.deck; c1.saveDeck(d)
        c1.setDrawPrefs(DrawPrefs(reviewPct = 40, preferImages = true, lastCount = 30))
        c1.flushNow()
        s1.cancel()
        val s2 = CoroutineScope(SupervisorJob())
        val c2 = center(s2)
        c2.preload(store.filterKeys { it.startsWith(GameKv.PREFIX) })
        val loaded = c2.deck("bank:x")!!
        assertEquals(d.order, loaded.order); assertEquals(d.drawn, loaded.drawn)
        assertEquals(20 to 40, WordDraw.progress(loaded))
        assertEquals(DrawPrefs(40, true, 30), c2.drawPrefs.value)
        val r3 = draw(loaded, ws, 10, review = 0)
        val before = (r1.picked + r2.picked).map { WordDraw.id(it) }.toSet()
        assertTrue(r3.picked.none { WordDraw.id(it) in before }, "重启后接着抽，不重复")
        c2.resetDraw("bank:x"); c2.flushNow()
        assertNull(c2.deck("bank:x"))
        s2.cancel()
    }

    @Test fun reviewAndNewMix() {
        val ws = words(100)
        val stats = HashMap<String, SpellStat>()
        // 20 个拼错过 / 没掌握 → 可复习；10 个连续拼对且刚练过 → 暂不出现；其余没玩过 → 新词
        ws.take(20).forEach { stats[it.key] = SpellStat(it.word, correct = 1, wrong = 2, streak = 0, mastered = false, updatedAt = t0) }
        ws.drop(20).take(10).forEach { stats[it.key] = SpellStat(it.word, correct = 6, wrong = 0, streak = 4, mastered = true, updatedAt = t0) }
        val reviewIds = ws.take(20).map { WordDraw.id(it) }.toSet()
        val masteredIds = ws.drop(20).take(10).map { WordDraw.id(it) }.toSet()
        val r = draw(deck(ws), ws, 20, review = 30, stats = stats)
        assertEquals(20, r.picked.size)
        assertEquals(6, r.picked.count { WordDraw.id(it) in reviewIds }, "30% 复习 = 6 个")
        assertEquals(14, r.picked.count { WordDraw.id(it) !in reviewIds })
        assertTrue(r.picked.none { WordDraw.id(it) in masteredIds }, "刚连续拼对的掌握词不出现")
        // 过了间隔（连续 4 次 → 14 天）后重新出现在复习里
        val later = draw(deck(ws), ws, 30, review = 100, stats = stats, now = t0 + 15 * WordDraw.DAY_MS)
        assertTrue(later.picked.any { WordDraw.id(it) in masteredIds }, "到了复习时间会重新出现")
        // 复习不足不挪用新词
        val few = HashMap<String, SpellStat>().also { it[ws[0].key] = SpellStat(ws[0].word, wrong = 1, updatedAt = t0) }
        val r2 = draw(deck(ws), ws, 10, review = 50, stats = few)
        assertEquals(6, r2.picked.size); assertEquals(1, r2.review)
        assertEquals(1, draw(deck(ws), ws, 10, review = 100, stats = few).picked.size)
        // 占比可调
        val r3 = draw(deck(ws), ws, 20, review = 50, stats = stats)
        assertEquals(10, r3.picked.count { WordDraw.id(it) in reviewIds })
    }

    @Test fun prefersWordsWithCachedImages() {
        val ws = words(60)
        val cache = ImageCache(java.nio.file.Files.createTempDirectory("img").toFile()).also { it.load() }
        // 10 个有图：其中 5 个画的时候还没有释义（旧 key），后来补上了释义 → 仍要认出来
        ws.take(5).forEach { cache.put(it, byteArrayOf(1, 2, 3)) }
        ws.drop(5).take(5).forEach { cache.put(it.copy(zh = ""), byteArrayOf(1, 2, 3)) }
        val withImg = ws.take(10).map { WordDraw.id(it) }.toSet()
        val r = draw(deck(ws), ws, 10, review = 0, img = true, hasImage = { cache.hasFor(it) })
        assertEquals(10, r.picked.size)
        assertEquals(10, r.picked.count { WordDraw.id(it) in withImg }, "优先抽已有配图的词（补释义前后的 key 都算）")
        val r2 = draw(deck(ws), ws, 12, review = 0, img = true, hasImage = { cache.hasFor(it) })
        assertEquals(10, r2.picked.count { WordDraw.id(it) in withImg })
    }

    @Test fun poolFilteredBySearchSkipsDrawn() {
        val ws = words(30, "apple") + words(30, "pear")
        var d = deck(ws)
        val apples = ws.filter { it.word.startsWith("apple") }
        val a = draw(d, apples, 10, review = 0); d = a.deck
        val b = draw(d, apples, 10, review = 0); d = b.deck
        assertTrue(b.picked.none { it in a.picked })
        assertTrue((a.picked + b.picked).all { it.word.startsWith("apple") }, "只从搜索结果里抽")
        // 搜索结果里的 apple 都抽完了，但整个来源没抽完：不重洗整副，也不补已抽词
        val c = draw(d, apples, 15, review = 0); d = c.deck
        assertEquals(10, c.picked.size); assertFalse(c.reshuffled); assertEquals(0, c.reused)
        assertEquals(0, d.cycle)
        // 已勾选的词不会再抽
        val sel = ws.filter { it.word.startsWith("pear") }.take(25).map { it.key }.toSet()
        val e = draw(d, ws.filter { it.word.startsWith("pear") }, 5, review = 0, selected = sel)
        assertEquals(5, e.picked.size); assertTrue(e.picked.none { it.key in sel })
    }

    @Test fun sourceChangesKeepOrder() {
        val ws = words(20)
        var d = deck(ws)
        d = draw(d, ws, 5, review = 0).deck
        val more = ws + words(5, "new")
        val s = WordDraw.sync(d, "bank:x", "初中", more.map { WordDraw.id(it) }, 3, t0)
        assertEquals(25, s.order.size); assertEquals(d.drawn, s.drawn)
        assertEquals(d.order.filter { it in d.drawn }, s.order.filter { it in d.drawn })
    }
}
