package app.yejian.english.domain.game

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random

/**
 * 选词页「随机抽」的记忆（v1.0.18）：每个词来源一副洗好的牌。
 * order：这副牌的顺序（按单词小写记，释义后来补上也不变）；drawn：这一轮已经抽过的单词；cycle：洗了第几轮。
 * 每次抽都取还没抽过的词，整副抽完才重新洗牌，所以一轮之内不会重复。全部存在本机，不联网。
 */
@Serializable
data class DrawDeck(val source: String, val label: String = "", val order: List<String> = emptyList(), val drawn: Set<String> = emptySet(),
                    val cycle: Int = 0, val seed: Long = 0, val updatedAt: Long = 0)

/** 随机抽的偏好：复习占比、是否优先已有配图的词、上次抽的个数。 */
@Serializable
data class DrawPrefs(val reviewPct: Int = 30, val preferImages: Boolean = false, val lastCount: Int = 20)

object WordDraw {
    const val DAY_MS = 86_400_000L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun id(w: GameWord): String = GameText.norm(w.word)

    fun encode(d: DrawDeck): String = json.encodeToString(DrawDeck.serializer(), d)
    fun decode(s: String?): DrawDeck? = if (s.isNullOrBlank()) null else runCatching { json.decodeFromString(DrawDeck.serializer(), s) }.getOrNull()
    fun encodePrefs(p: DrawPrefs): String = json.encodeToString(DrawPrefs.serializer(), p)
    fun decodePrefs(s: String?): DrawPrefs = if (s.isNullOrBlank()) DrawPrefs() else runCatching { json.decodeFromString(DrawPrefs.serializer(), s) }.getOrDefault(DrawPrefs())

    /** 复习间隔：按连续拼对次数，1 / 3 / 7 / 14 / 30 天；拼错过（连续为 0）随时可以复习。 */
    fun reviewIntervalMs(streak: Int): Long = when {
        streak <= 0 -> 0L
        streak == 1 -> 1 * DAY_MS
        streak == 2 -> 3 * DAY_MS
        streak == 3 -> 7 * DAY_MS
        streak == 4 -> 14 * DAY_MS
        else -> 30 * DAY_MS
    }

    /** 这个词的拼写记录：先按「单词|释义」，没有就找同一个单词的任意记录（释义后来变了也能对上）。 */
    fun statOf(w: GameWord, stats: Map<String, SpellStat>): SpellStat? {
        stats[w.key]?.let { return it }
        val pre = id(w) + "|"
        return stats.entries.filter { it.key.startsWith(pre) }.maxByOrNull { it.value.updatedAt }?.value
    }

    /** 复习词：玩过、还没到复习时间之外的——拼错过或还没掌握的随时算；连续拼对的到了间隔才重新出现。 */
    fun isReview(st: SpellStat?, now: Long): Boolean {
        if (st == null || st.correct + st.wrong == 0) return false
        if (st.streak <= 0) return true
        return now - st.updatedAt >= reviewIntervalMs(st.streak)
    }

    /** 来源词表变了：保留原顺序里还在的词，新出现的词随机插进还没抽到的部分；已抽记录只留还在的词。 */
    fun sync(deck: DrawDeck?, source: String, label: String, ids: List<String>, seed: Long, now: Long): DrawDeck {
        val all = ids.distinct()
        if (deck == null || deck.order.isEmpty()) {
            return DrawDeck(source, label, all.shuffled(Random(seed)), emptySet(), 0, seed, now)
        }
        val set = all.toHashSet()
        val kept = deck.order.filter { it in set }
        val keptSet = kept.toHashSet()
        val added = all.filter { it !in keptSet }
        val drawn = deck.drawn.filter { it in set }.toSet()
        if (added.isEmpty() && kept.size == deck.order.size) return if (drawn.size == deck.drawn.size && label == deck.label) deck else deck.copy(drawn = drawn, label = label)
        // 还没抽到的位置：从第一个未抽的词开始
        val pendingIdx = kept.indices.filter { kept[it] !in drawn }
        val from = pendingIdx.firstOrNull() ?: kept.size
        val head = kept.take(from); val tail = (kept.drop(from) + added).shuffled(Random(seed xor deck.cycle.toLong()))
        return deck.copy(order = head + tail, drawn = drawn, label = label, updatedAt = now)
    }

    data class Result(val picked: List<GameWord>, val deck: DrawDeck, val review: Int, val fresh: Int, val reshuffled: Boolean,
                      /** 候选不够时从已选 / 本轮已抽过的词里补的个数。 */ val reused: Int = 0)

    /**
     * 抽 [count] 个词。
     * [pool]：当前来源（搜索 / 筛选之后）的词；[sourceIds]：这个来源的全部单词（进度按它算）。
     * 候选 = pool 里还没勾选的词。先按复习占比取到期复习的词，其余取牌堆里还没抽过的新词；复习词不够就用新词补。
     * [preferImages]：有配图的词排前面（复习、新词各自内部）。
     * 牌堆里的新词用完（整个来源抽完）就自动重新洗牌；搜索后的候选不够时，才从本轮已抽过的词里补。
     */
    fun draw(deck: DrawDeck, pool: List<GameWord>, selected: Set<String>, count: Int, reviewPct: Int, preferImages: Boolean,
             stats: Map<String, SpellStat>, hasImage: (GameWord) -> Boolean, now: Long, seed: Long = now): Result {
        val n = count.coerceAtLeast(0)
        var d = deck
        var reshuffled = false
        val cands = pool.distinctBy { id(it) }.filter { it.key !in selected }
        if (n == 0 || cands.isEmpty()) return Result(emptyList(), d, 0, 0, false)
        val pos = HashMap<String, Int>().also { m -> d.order.forEachIndexed { i, x -> m[x] = i } }
        fun deckOrder(list: List<GameWord>) = list.sortedBy { pos[id(it)] ?: Int.MAX_VALUE }
        fun imgFirst(list: List<GameWord>) = if (!preferImages) list else list.filter(hasImage) + list.filterNot(hasImage)
        val picked = ArrayList<GameWord>()
        val pickedIds = HashSet<String>()

        val reviewAll = cands.filter { isReview(statOf(it, stats), now) }
        val reviewWant = Math.round(n * reviewPct.coerceIn(0, 100) / 100.0).toInt()
        // 复习词：优先本轮还没抽过的，其次错得多的
        val reviewSorted = imgFirst(reviewAll.sortedWith(compareBy<GameWord> { id(it) in d.drawn }.thenByDescending { statOf(it, stats)?.wrong ?: 0 }.thenBy { pos[id(it)] ?: Int.MAX_VALUE }))
        val reviewPick = reviewSorted.take(minOf(reviewWant, n))
        reviewPick.forEach { picked += it; pickedIds += id(it) }
        val reviewCount = reviewPick.size

        var reused = 0
        val drawnNow = HashSet(d.drawn)
        /** 中途重新洗牌之前抽出的词：属于上一轮，不计入新一轮的已抽。 */
        val prevCycle = HashSet<String>()
        fun isNewWord(w: GameWord) = statOf(w, stats).let { it == null || it.correct + it.wrong == 0 }
        // 新词：按牌堆顺序取还没抽过的；整副牌抽完就自动重新洗牌，接着抽
        while (picked.size < n) {
            val fresh = imgFirst(deckOrder(cands.filter { id(it) !in drawnNow && id(it) !in pickedIds && isNewWord(it) }))
            for (w in fresh) { if (picked.size >= n) break; if (pickedIds.add(id(w))) { picked += w; drawnNow += id(w) } }
            if (picked.size >= n) break
            val sourceDone = d.order.isNotEmpty() && d.order.all { it in drawnNow }
            if (!sourceDone) break
            val ns = seed + d.cycle + 1
            d = d.copy(order = d.order.shuffled(Random(ns)), drawn = emptySet(), cycle = d.cycle + 1, seed = ns, updatedAt = now)
            drawnNow.clear(); prevCycle += pickedIds
            reshuffled = true
        }
        // 还不够（例如搜索后剩下的都抽过了）：用没到期的已玩词、本轮抽过的词补，尽量不重复
        if (picked.size < n) {
            val rest = imgFirst(deckOrder(cands.filter { id(it) !in pickedIds }).sortedBy { id(it) in drawnNow })
            for (w in rest) { if (picked.size >= n) break; if (pickedIds.add(id(w))) { picked += w; drawnNow += id(w); reused++ } }
        }
        drawnNow += pickedIds - prevCycle
        d = d.copy(drawn = drawnNow, updatedAt = now)
        return Result(picked, d, reviewCount, picked.size - reviewCount - reused, reshuffled, reused)
    }

    /** 进度：这个来源这一轮已抽 / 总数。 */
    fun progress(deck: DrawDeck?): Pair<Int, Int> = if (deck == null) 0 to 0 else deck.drawn.count { it in deck.order.toHashSet() } to deck.order.size
}

/** 随机抽记忆在 kv 里的键前缀（game: 开头，随游戏数据一起读写）。 */
const val DRAW_PREFIX = "game:draw:"
const val DRAW_PREFS = "game:drawprefs"
