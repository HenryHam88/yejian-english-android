package app.yejian.english.domain.dict

/**
 * v1.0.19：词典释义取「最常用」的那一行，而不是第一行。
 * 根因：ECDICT 的翻译按词性排列（n. → a. → v. → adv. → prep. …），不按常用程度；内置的这份数据里也没有词性频率字段
 * （只有 音标 / 翻译 / 柯林斯星级 / 牛津），所以 along 拿第一行就成了「adv. 平行地, 向前」，常用的「prep. 沿着」排在后面。
 * 规则（保守，只在明显不对时换）：
 * 1. 跳过不能当释义的行：「pass的过去分词」这类词形说明、字母名称、人名、缩写、没有词性的杂项；
 * 2. 第一行是副词、后面有介词义（along / across / around / past / inside / through …）→ 取介词义。介词义才是这类词的常用义；
 * 3. 其余保持第一行（past → n. 过去，round → n. 圆，inside → n. 内部，else → a. 别的）。
 */
object PrimarySense {
    /** 「第一个字母 A」这类字母名称行。 */
    private val LETTER_NAME = Regex("^第[一二三四五六七八九十百零]+个字母")
    private val FORM_OF = Regex("的(过去式|过去分词|现在分词|复数|第三人称单数|比较级|最高级)")
    private fun posTags(pos: String): Set<String> = pos.lowercase().split('/', '&', ' ').map { it.trim().trimEnd('.') }.filter { it.isNotEmpty() }.toSet()
    private fun usable(e: DictEntry): Boolean {
        val zh = e.senses.firstOrNull()?.zh?.trim().orEmpty()
        if (zh.isEmpty() || FORM_OF.containsMatchIn(zh) || LETTER_NAME.containsMatchIn(zh) || zh.contains("人名")) return false
        val p = posTags(e.pos)
        return p.isNotEmpty() && "abbr" !in p
    }
    private fun isAdv(e: DictEntry) = posTags(e.pos).let { it.isNotEmpty() && it.all { t -> t == "adv" || t == "ad" } }
    private fun isPrep(e: DictEntry) = "prep" in posTags(e.pos)

    /** 从一个词的全部释义行里挑常用的那一行；没有可用的就退回第一行。 */
    fun pick(entries: List<DictEntry>): DictEntry? {
        if (entries.isEmpty()) return null
        if (entries.first().isPhrase) return entries.first()
        val ok = entries.filter(::usable)
        val first = ok.firstOrNull() ?: return entries.first()
        if (isAdv(first)) ok.firstOrNull(::isPrep)?.let { return it }
        return first
    }
}
