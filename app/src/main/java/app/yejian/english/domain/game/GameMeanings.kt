package app.yejian.english.domain.game

/**
 * 给拼写游戏的词补中文释义。顺序：文章里已存的本句语境义 → 闪卡 / 生词本释义 → 离线词典（连词性）→ 以前检测时模型补的释义。
 * 已有释义的词不改（保留它自己的义项）；「（本地词典未收录…）」这种占位文字当作没有释义。
 */
object GameMeanings {
    fun missing(zh: String): Boolean { val s = zh.trim(); return s.isEmpty() || s.startsWith("（本地词典未收录") }

    /** zh: 释义；pos: 词典词性（词本身没有词性时才用）。 */
    data class Meaning(val zh: String, val pos: String = "")

    fun fill(words: List<GameWord>, context: (GameWord) -> Meaning?, card: (String) -> Meaning?, dict: (String) -> Meaning?, saved: (String) -> String?): List<GameWord> =
        words.map { w ->
            if (!missing(w.zh)) return@map w
            val lemma = GameText.norm(w.word)
            val m = context(w)?.takeIf { !missing(it.zh) } ?: card(lemma)?.takeIf { !missing(it.zh) } ?: dict(lemma)?.takeIf { !missing(it.zh) }
                ?: saved(lemma)?.takeIf { !missing(it) }?.let { Meaning(it) }
                ?: return@map if (w.zh.isEmpty()) w else w.copy(zh = "")
            w.copy(zh = m.zh.trim(), pos = w.pos.ifBlank { m.pos.trim() })
        }

    /**
     * v1.0.19：词的释义正好是词典的第一行（说明是词典自动带出来的，不是文章语境义、也不是自己改过的）→ 换成常用义那一行。
     * first / primary：按原形查词典第一行 / 常用行。词性也一起换（原来的词性就是第一行的词性或为空时）。
     */
    fun preferPrimary(words: List<GameWord>, first: (String) -> Meaning?, primary: (String) -> Meaning?): List<GameWord> = words.map { w ->
        if (missing(w.zh)) return@map w
        val l = GameText.norm(w.word)
        val f = first(l) ?: return@map w
        if (w.zh.trim() != f.zh.trim()) return@map w
        val p = primary(l)?.takeIf { !missing(it.zh) && it.zh.trim() != f.zh.trim() } ?: return@map w
        fun np(s: String) = s.lowercase().replace(".", "").replace(" ", "")
        w.copy(zh = p.zh.trim(), pos = if (w.pos.isBlank() || np(w.pos) == np(f.pos)) p.pos.trim() else w.pos)
    }

    /** 模型补的释义写回：只补原来没有释义的词。 */
    fun applyModel(words: List<GameWord>, zhByWord: Map<String, String>): List<GameWord> = words.map { w ->
        if (!missing(w.zh)) w else zhByWord[GameText.norm(w.word)]?.takeIf { !missing(it) }?.let { w.copy(zh = it.trim()) } ?: w
    }
}
