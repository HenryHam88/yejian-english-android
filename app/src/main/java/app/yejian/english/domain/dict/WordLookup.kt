package app.yejian.english.domain.dict

data class Token(val text: String, val start: Int, val end: Int)

object Tokenizer {
    private val word = Regex("[A-Za-z]+(?:['’][A-Za-z]+)?")
    fun tokens(s: String): List<Token> = word.findAll(s).map { Token(it.value, it.range.first, it.range.last + 1) }.toList()
}

/** 本地查词结果：短语优先，可切回单词或调边界。 */
data class LocalLookup(
    val surface: String,
    val start: Int,
    val end: Int,
    val entry: DictEntry?,
    val isPhrase: Boolean,
    val alternatives: List<LocalLookup> = emptyList(),
    val sourceLabel: String,
    /** 该词全部词性的词条（中34：查词须全显示多词性，不只第一词性）。为空时回落 entry。 */
    val entries: List<DictEntry> = emptyList(),
) {
    /** 全部词性词条：优先 entries，其次 entry 单条。UI 应遍历此列表渲染并允许选义项。 */
    val allEntries: List<DictEntry> get() = entries.ifEmpty { listOfNotNull(entry) }
    /** (词性, 义项) 全量平铺，供查词面板逐条显示/选择。 */
    val allSenses: List<Pair<String, Sense>> get() = allEntries.flatMap { e -> e.senses.map { e.pos to it } }
}

class WordLookup(private val dict: LocalDictionary) {
    /** 点 tokenIndex 处单词：优先返回覆盖该词的短语（允许中间隔一个词，如 broke the talks down 暂不支持则相邻匹配）。 */
    fun lookupAt(sentence: String, tokenIndex: Int): LocalLookup? {
        val toks = Tokenizer.tokens(sentence)
        val t = toks.getOrNull(tokenIndex) ?: return null
        val single = singleLookup(sentence, t)
        val phrases = findPhrases(sentence, toks, tokenIndex)
        if (phrases.isEmpty()) return single
        val best = phrases.first()
        return best.copy(alternatives = phrases.drop(1) + single)
    }

    fun singleLookup(sentence: String, t: Token): LocalLookup {
        // 取第一个有词条的词元的全部词性词条（address 的 v/n 都要给），entry 仍为首条兼容旧 UI
        val entries = Lemmatizer.candidates(t.text).firstNotNullOfOrNull { l -> dict.lookup(l).takeIf { it.isNotEmpty() } }.orEmpty()
        return LocalLookup(t.text, t.start, t.end, entries.firstOrNull(), false, sourceLabel = dict.sourceLabel, entries = entries)
    }

    /** 调整边界：按用户选择的 token 区间查找（可选短语或单词）。 */
    fun lookupRange(sentence: String, fromToken: Int, toToken: Int): LocalLookup? {
        val toks = Tokenizer.tokens(sentence)
        if (fromToken < 0 || toToken >= toks.size || fromToken > toToken) return null
        if (fromToken == toToken) return singleLookup(sentence, toks[fromToken])
        val span = toks.subList(fromToken, toToken + 1)
        val lemmaSeqs = span.map { Lemmatizer.candidates(it.text) }
        val entry = lemmaSeqs[0].flatMap { dict.phrasesContaining(it) }.distinctBy { it.headword }.filter { it.isPhrase && it.tokens.size == span.size }.firstOrNull { e ->
            e.tokens.indices.all { i -> e.tokens[i] in lemmaSeqs[i] }
        }
        return LocalLookup(sentence.substring(span.first().start, span.last().end), span.first().start, span.last().end, entry, true, sourceLabel = dict.sourceLabel, entries = listOfNotNull(entry))
    }

    private fun findPhrases(sentence: String, toks: List<Token>, idx: Int): List<LocalLookup> {
        val lemmas = Lemmatizer.candidates(toks[idx].text)
        // 性能：先只比对短语词头（"the"/"in" 这类词有 1600+ 个短语），命中后才解析释义，避免每次点词解析上千条
        val heads = lemmas.flatMap { dict.phraseHeadwords(it) }.distinct()
        val found = mutableListOf<LocalLookup>()
        for (h in heads) {
            val ht = h.split(' ')
            val n = ht.size
            for (pos in ht.indices) {
                if (ht[pos] !in lemmas) continue
                val begin = idx - pos
                if (begin < 0 || begin + n > toks.size) continue
                // 词形表说 leaves 的原形是 leaf，就不能当成 leave on 里的 leave
                val ok = (0 until n).all { k -> ht[k] in Lemmatizer.candidates(toks[begin + k].text) &&
                    dict.baseForm(toks[begin + k].text).let { b -> b == null || b == ht[k] || toks[begin + k].text.lowercase() == ht[k] } }
                val e = if (ok) dict.phraseEntry(h) else null
                if (e != null) {
                    val s = toks[begin].start; val en = toks[begin + n - 1].end
                    found += LocalLookup(sentence.substring(s, en), s, en, e, true, sourceLabel = dict.sourceLabel, entries = listOf(e))
                }
            }
        }
        return found.distinctBy { it.start to it.end }.sortedByDescending { it.end - it.start }
    }
}
