package app.yejian.english.domain.game

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random

/** 全部来源共享本轮抽取记录，按规范化英文拼写去重。 */
@Serializable
data class DrawDeck(val source: String, val label: String = "", val order: List<String> = emptyList(), val drawn: Set<String> = emptySet(),
                    val cycle: Int = 0, val seed: Long = 0, val updatedAt: Long = 0)

/** 随机抽的偏好：复习占比、是否优先已有配图的词、上次抽的个数。 */
@Serializable
data class DrawPrefs(val reviewPct: Int = 30, val preferImages: Boolean = false, val lastCount: Int = 20,
                     val excludeSaved: Boolean = true, val allowRepeat: Boolean = false)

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

    const val SHARED = "shared-v2"

    // 旧版每种组合有自己的记录。写入新版快照后只读快照，避免撤销或洗牌复活旧记录。
    fun shared(decks: Collection<DrawDeck>): DrawDeck {
        decks.firstOrNull { it.source == SHARED }?.let { return it }
        val seen = decks.flatMap { it.drawn }.map(GameText::norm).toSet()
        val order = (decks.flatMap { it.order }.map(GameText::norm) + seen).distinct()
        return DrawDeck(SHARED, "全部来源", order, seen)
    }

    fun extend(deck: DrawDeck, ids: Set<String>, now: Long): DrawDeck =
        sync(deck, SHARED, "全部来源", deck.order + ids, now, now)

    fun restart(deck: DrawDeck, ids: Set<String>, now: Long): DrawDeck =
        deck.copy(order = deck.order.shuffled(Random(now)), drawn = deck.drawn - ids,
            seed = now, updatedAt = now)

    data class Result(val picked: List<GameWord>, val deck: DrawDeck, val review: Int, val fresh: Int,
                      val reshuffled: Boolean = false, val reused: Int = 0)

    /** 先按拼写排除已选和已有词单。复习只取到期词，未达到的配额不挪给另一组。 */
    fun draw(deck: DrawDeck, pool: List<GameWord>, selected: Set<String>, count: Int, reviewPct: Int, preferImages: Boolean,
             stats: Map<String, SpellStat>, hasImage: (GameWord) -> Boolean, now: Long,
             saved: Set<String> = emptySet(), allowRepeat: Boolean = false): Result {
        val n = count.coerceAtLeast(0)
        val wanted = Math.round(n * (reviewPct.coerceIn(0, 100) / 100.0)).toInt()
        val blocked = selected.mapTo(hashSetOf()) { GameText.norm(it.substringBefore('|')) }
        blocked.addAll(saved)
        val candidates = linkedMapOf<String, GameWord>()
        for (word in pool) {
            val key = id(word)
            if (key in blocked) continue
            val old = candidates[key]
            if (old == null || (preferImages && !hasImage(old) && hasImage(word))) candidates[key] = word
        }
        val played = hashMapOf<String, SpellStat>()
        for (stat in stats.values) {
            val key = GameText.norm(stat.word)
            if (stat.correct + stat.wrong > 0 && (played[key]?.updatedAt ?: Long.MIN_VALUE) <= stat.updatedAt)
                played[key] = stat
        }
        val ordered = deck.order.mapNotNull { candidates[it] }
        fun ranked(words: List<GameWord>) = words.sortedWith(
            compareBy<GameWord> { id(it) in deck.drawn }
                .thenBy { preferImages && !hasImage(it) }
                .thenByDescending { played[id(it)]?.wrong ?: 0 })
        val review = ranked(ordered.filter { isReview(played[id(it)], now) }).take(wanted)
        val fresh = ranked(ordered.filter {
            id(it) !in played && (allowRepeat || id(it) !in deck.drawn)
        }).take(n - wanted)
        val picked = review + fresh
        val next = deck.copy(drawn = deck.drawn + picked.map(::id), updatedAt = now)
        val reused = fresh.count { id(it) in deck.drawn }
        return Result(picked, next, review.size, fresh.size - reused, reused = reused)
    }

    fun progress(deck: DrawDeck?): Pair<Int, Int> {
        if (deck == null) return 0 to 0
        val ids = deck.order.toHashSet()
        return deck.drawn.count { it in ids } to ids.size
    }
}

/** 随机抽记忆在 kv 里的键前缀（game: 开头，随游戏数据一起读写）。 */
const val DRAW_PREFIX = "game:draw:"
const val DRAW_PREFS = "game:drawprefs"
