package app.yejian.english.domain.vocab

import app.yejian.english.domain.dict.Lemmatizer
import app.yejian.english.domain.dict.Tokenizer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 全局词汇掌握状态（跨文章、跨空间共享）。 */
enum class WordStatus(val zh: String) { UNKNOWN("未标记"), LEARNING("学习中"), MARKED_UNKNOWN("不懂"), KNOWN("已掌握");
    companion object { fun parse(s: String?) = entries.firstOrNull { it.name == s } ?: UNKNOWN }
}

@Serializable
data class WordMark(val lemma: String, val status: String, val updatedAt: Long = 0)

/** 阅读筛选：全部 / 隐藏熟词（熟词淡出）/ 只看标记不懂。 */
enum class ReadFilter(val zh: String) { ALL("全部"), HIDE_FAMILIAR("隐藏熟词"), MARKED_ONLY("只看标记不懂") }

/** 一篇文章的“轻负担”概览：总词数（去重）、已熟悉、仍需关注、标记不懂。 */
data class ArticleLoad(val total: Int, val familiar: Int, val markedUnknown: Int, val learning: Int) {
    val remaining: Int get() = total - familiar
    val label: String get() = "本篇 " + total + " 词 · 已掌握 " + familiar + " · 仅剩 " + remaining + " 词需关注"
}

/**
 * 词汇掌握簿：按词元（lemma）记录「认识 / 不懂 / 学习中」。
 * 熟悉 = 用户标记认识，或 FSRS 已掌握的卡片词，或基础功能词；用户的「不懂」标记优先于其它判断。
 */
class WordMasteryBook(initial: Collection<WordMark> = emptyList()) {
    private val map = HashMap<String, WordMark>()
    init { initial.forEach { put(it) } }
    private fun put(m: WordMark) { val k = norm(m.lemma); if (k.isNotEmpty()) map[k] = m.copy(lemma = k) }

    fun load(list: Collection<WordMark>) { map.clear(); list.forEach { put(it) } }
    fun all(): List<WordMark> = map.values.sortedBy { it.lemma }
    val size: Int get() = map.size

    /** 用户显式标记（UNKNOWN 表示清除标记）。返回需要持久化的记录（status 为 UNKNOWN 时表示删除）。 */
    fun mark(word: String, status: WordStatus, now: Long): WordMark {
        val k = keyFor(word); val m = WordMark(k, status.name, now)
        if (status == WordStatus.UNKNOWN) map.remove(k) else map[k] = m
        return m
    }

    /** 已有标记优先按词形还原后的候选匹配（running → run）。 */
    fun explicit(word: String): WordStatus {
        for (c in Lemmatizer.candidates(word)) map[c]?.let { return WordStatus.parse(it.status) }
        return WordStatus.UNKNOWN
    }
    private fun keyFor(word: String): String { val cs = Lemmatizer.candidates(word); return cs.firstOrNull { it in map } ?: norm(word) }

    /**
     * 有效状态：不懂 > 认识 > 已掌握的卡片 / 基础词（视为认识）> 学习中（有卡片或标记学习中）> 未标记。
     * cardLemmas：卡片词元 → 是否 FSRS 已掌握。
     */
    fun effective(word: String, cardLemmas: Map<String, Boolean>): WordStatus {
        val e = explicit(word)
        if (e == WordStatus.MARKED_UNKNOWN || e == WordStatus.KNOWN) return e
        val cands = Lemmatizer.candidates(word)
        if (cands.any { cardLemmas[it] == true } || cands.any { it in BASIC }) return WordStatus.KNOWN
        if (e == WordStatus.LEARNING || cands.any { it in cardLemmas }) return WordStatus.LEARNING
        return WordStatus.UNKNOWN
    }
    fun isFamiliar(word: String, cardLemmas: Map<String, Boolean>) = effective(word, cardLemmas) == WordStatus.KNOWN

    /** 统计一篇文章（按词元去重）。 */
    fun load(text: String, cardLemmas: Map<String, Boolean>): ArticleLoad {
        val lemmas = LinkedHashMap<String, String>()
        Tokenizer.tokens(text).forEach { t -> if (t.text.length >= 2 || t.text.equals("I", true) || t.text.equals("a", true)) { val k = canonical(t.text); if (k !in lemmas) lemmas[k] = t.text } }
        val st = lemmas.values.map { effective(it, cardLemmas) }
        return ArticleLoad(st.size, st.count { it == WordStatus.KNOWN }, st.count { it == WordStatus.MARKED_UNKNOWN }, st.count { it == WordStatus.LEARNING })
    }
    /** 去重用的词元：有标记的候选 > 不规则/基础词候选 > 小写原形。 */
    fun canonical(word: String): String { val cs = Lemmatizer.candidates(word); return cs.firstOrNull { it in map } ?: cs.firstOrNull { it in BASIC } ?: cs.last().takeIf { cs.size > 1 && it.length >= 3 && cs.first().endsWith("s") } ?: cs.first() }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun norm(w: String) = w.lowercase().trim().trim('\'', '’')
        fun encode(m: WordMark) = json.encodeToString(WordMark.serializer(), m)
        fun decode(s: String): WordMark? = runCatching { json.decodeFromString(WordMark.serializer(), s) }.getOrNull()?.takeIf { it.lemma.isNotBlank() }

        /** 基础功能词与极高频词：默认视为熟词，不占用“需关注”名额。 */
        val BASIC: Set<String> = ("a an the and or but if so as at by for from in into of on onto to with without about above after before below between over under " +
            "up down out off than then there here this that these those it its i me my mine you your yours he him his she her hers we us our they them their " +
            "be am is are was were been being have has had do does did done will would shall should can could may might must not no yes " +
            "what which who whom whose when where why how all any some each every both few more most other such only own same very just also too " +
            "one two three first new good great little much many make go get take come see know think say said look want give use find tell ask work " +
            "seem feel try leave call man woman day year time way thing people person world life hand part place case week company " +
            "again still even back now well never always often ever because while though although until since through during against among per via").split(" ").filter { it.isNotBlank() }.toSet()
    }
}

/** 备份中的词汇标记还原：丢弃损坏/未知状态，同一词元保留最新一条。 */
object WordRestore {
    fun fromBackup(lines: List<String>): List<WordMark> = lines.mapNotNull { WordMasteryBook.decode(it) }
        .map { it.copy(lemma = WordMasteryBook.norm(it.lemma)) }
        .filter { it.lemma.isNotEmpty() && WordStatus.parse(it.status) != WordStatus.UNKNOWN && WordStatus.entries.any { s -> s.name == it.status } }
        .groupBy { it.lemma }.map { (_, v) -> v.maxBy { it.updatedAt } }
}
