package app.yejian.english.domain.cards

import app.yejian.english.domain.dict.EcdictDictionary
import app.yejian.english.domain.dict.LocalDictionary

/**
 * 一张闪卡的正反面（参考 ai-flashcards 的复习页：点击卡片翻面，翻开后四档评分）。
 * 正面：词 + 音标 + 发音 + 文章原句（目标词高亮，可做挖空）；背面：ECDICT 全部词性释义 + 柯林斯星级 / 考试标签 + 本句语境义。
 */
data class CardFront(val word: String, val phonetic: String, val sentence: String, val hlStart: Int, val hlEnd: Int) {
    /** 挖空版原句（拼写卡用）。 */
    val cloze: String get() = if (hlStart in 0..hlEnd && hlEnd <= sentence.length && hlEnd > hlStart) sentence.substring(0, hlStart) + "_".repeat((hlEnd - hlStart).coerceIn(3, 12)) + sentence.substring(hlEnd) else sentence
}
data class CardBack(val definitions: List<Pair<String, String>>, val tags: List<String>, val contextZh: String, val note: String)
data class CardFaces(val front: CardFront, val back: CardBack)

object CardFaceBuilder {
    fun build(card: StoredCard, sentence: String?, dict: LocalDictionary, full: EcdictDictionary?, examTags: List<String>, contextZh: String? = null): CardFaces {
        val occ = card.occurrences.firstOrNull()
        val s = sentence ?: occ?.surface ?: card.point.headword
        val ok = sentence != null && occ != null && occ.anchor.end <= s.length && occ.anchor.start < occ.anchor.end
        val w = card.point.headword
        val entries = full?.definitions(w)?.takeIf { it.isNotEmpty() } ?: dict.lookup(w)
        val phonetic = full?.phonetic(w)?.takeIf { it.isNotBlank() } ?: entries.firstOrNull()?.phonetic.orEmpty()
        val defs = entries.flatMap { en -> en.senses.map { (en.pos.ifBlank { "" }) to it.zh } }.filter { it.second.isNotBlank() }.distinct() // 全部词性释义全显示，不截断（中34）
        val tags = buildList {
            full?.collins(w)?.takeIf { it > 0 }?.let { add("柯林斯 " + "★".repeat(it)) }
            if (full?.oxford(w) == true) add("牛津 3000")
            addAll(examTags)
        }
        val ctx = (contextZh?.takeIf { it.isNotBlank() } ?: card.senseZh.takeIf { it != CandidateGenerator.UNKNOWN_GLOSS }.orEmpty()).takeIf { c -> defs.none { it.second == c } }.orEmpty()
        return CardFaces(CardFront(w, phonetic.trim('/').let { if (it.isBlank()) "" else "/$it/" }, s, if (ok) occ!!.anchor.start else -1, if (ok) occ!!.anchor.end else -1),
            CardBack(defs.ifEmpty { listOf("" to card.senseZh) }, tags, ctx, (if (card.occurrences.size > 1) "在 " + card.occurrences.size + " 处出现过" else "")))
    }
}
