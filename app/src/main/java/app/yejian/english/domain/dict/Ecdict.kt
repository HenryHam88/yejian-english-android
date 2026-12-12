package app.yejian.english.domain.dict

import app.yejian.english.domain.vocab.BankEntry
import app.yejian.english.domain.vocab.BankPackage
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * 内置离线英汉词典：ECDICT（MIT，skywind3000/ECDICT）精选约 6 万词 + 考试词表短语。
 * 记录以原始行保存、查询时再解析，避免一次性创建大量对象；词形表把 went/economists 等指回原形。
 */
class EcdictDictionary(private val records: Map<String, String>, private val forms: Map<String, String>) : LocalDictionary {
    override val sourceLabel = "ECDICT 开源英汉词典（MIT）"
    override val isDemoData = false
    val size: Int get() = records.size
    val formCount: Int get() = forms.size
    private val phraseIndex: Map<String, List<String>> by lazy {
        val m = HashMap<String, MutableList<String>>()
        for (k in records.keys) if (' ' in k) k.split(' ').distinct().forEach { t -> m.getOrPut(t) { ArrayList(2) }.add(k) }
        m
    }
    /** 在后台线程预热短语索引，避免首次点词卡顿。 */
    fun warm() { phraseIndex.size }

    fun contains(word: String) = records.containsKey(word.lowercase()) || forms.containsKey(word.lowercase())
    fun lemmaOf(word: String): String? { val k = word.lowercase(); return if (records.containsKey(k)) k else forms[k]?.takeIf { records.containsKey(it) } }
    fun phonetic(word: String): String = lemmaOf(word)?.let { records[it]?.substringBefore('\t') }.orEmpty()

    override fun lookup(lemma: String): List<DictEntry> { val k = lemmaOf(lemma) ?: return emptyList(); return parse(k, records[k]!!) }
    override fun phrasesContaining(lemma: String): List<DictEntry> = phraseIndex[lemma.lowercase()].orEmpty().flatMap { k -> parse(k, records[k]!!).take(1) }
    override fun allEntries(): List<DictEntry> = emptyList() // 6 万词不做全量枚举

    companion object {
        private val POS = Regex("^((?:[a-z]+\\.)(?:\\s*(?:&|/)\\s*[a-z]+\\.)*)\\s*")
        private val KNOWN = setOf("n", "v", "vt", "vi", "adj", "a", "adv", "ad", "prep", "conj", "pron", "num", "art", "int", "interj", "aux", "phr", "abbr")
        /** 一行释义（一个词性）= 一个义项，避免每个词都“义项待确认”。 */
        fun parse(k: String, rec: String): List<DictEntry> {
            val f = rec.split('\t')
            val ph = f.getOrElse(0) { "" }; val tr = f.getOrElse(1) { "" }
            val lines = tr.split(" | ").map { it.trim() }.filter { it.isNotEmpty() }
            val out = lines.mapIndexed { i, l ->
                val m = POS.find(l)
                val pos = m?.groupValues?.get(1)?.replace(" ", "")?.trimEnd('.')?.replace(".&", "/")?.replace("./", "/") ?: ""
                val zh = (if (m != null) l.substring(m.range.last + 1) else l).trim()
                val p = pos.ifEmpty { if (' ' in k) "phr" else "" }
                DictEntry(k, p, listOf(Sense(k.replace(' ', '_') + "." + p.ifEmpty { "x" } + "." + i, zh)), isPhrase = ' ' in k, phonetic = ph)
            }
            return out.sortedBy { e -> if (e.pos.split('/').firstOrNull() in KNOWN) 0 else 1 }
        }
        fun readTsv(input: InputStream, gz: Boolean = true): Sequence<String> = (if (gz) GZIPInputStream(input) else input).bufferedReader(Charsets.UTF_8).lineSequence()

        fun load(dictTsv: InputStream, formsTsv: InputStream): EcdictDictionary {
            val rec = HashMap<String, String>(80_000)
            readTsv(dictTsv).forEach { line -> if (line.isNotEmpty() && !line.startsWith("#")) { val t = line.indexOf('\t'); if (t > 0) rec.putIfAbsent(line.substring(0, t), line.substring(t + 1)) } }
            val fm = HashMap<String, String>(50_000)
            readTsv(formsTsv).forEach { line -> val t = line.indexOf('\t'); if (t > 0) fm[line.substring(0, t)] = line.substring(t + 1) }
            return EcdictDictionary(rec, fm)
        }
    }
}

/** 分层词典：页间自编精修词条优先（含示例短文的细分义项），其余回落到 ECDICT。 */
class LayeredDictionary(private val builtin: LocalDictionary) : LocalDictionary {
    @Volatile var full: EcdictDictionary? = null
    override val sourceLabel: String get() = full?.let { it.sourceLabel + " · " + it.size + " 词" } ?: builtin.sourceLabel
    override val isDemoData: Boolean get() = full == null
    override fun lookup(lemma: String) = builtin.lookup(lemma).ifEmpty { full?.lookup(lemma).orEmpty() }
    override fun phrasesContaining(lemma: String) = (builtin.phrasesContaining(lemma) + full?.phrasesContaining(lemma).orEmpty()).distinctBy { it.headword }
    override fun allEntries() = builtin.allEntries()
}

/** 内置考试词表（开源）：词头来自词表，释义统一取自 ECDICT。 */
data class BundledBankInfo(val id: String, val name: String, val source: String)

object BundledBanks {
    val infos = listOf(
        BundledBankInfo("cet4", "CET-4 大学英语四级", "KyleBing/english-vocabulary（BSD-3）"),
        BundledBankInfo("cet6", "CET-6 大学英语六级", "KyleBing/english-vocabulary（BSD-3）"),
        BundledBankInfo("tem4", "TEM-4 英语专业四级", "mahavivo/english-wordlists 大纲词头 · ECDICT 释义"),
        BundledBankInfo("tem8", "TEM-8 英语专业八级", "mahavivo/english-wordlists 大纲词头 · ECDICT 释义"),
        BundledBankInfo("kaoyan", "考研英语", "KyleBing/english-vocabulary（BSD-3）"),
        BundledBankInfo("ielts", "雅思 IELTS", "ECDICT 标签（MIT）"),
        BundledBankInfo("toefl", "托福 TOEFL", "KyleBing/english-vocabulary（BSD-3）"),
        BundledBankInfo("gre", "GRE", "ECDICT 标签（MIT）"),
        BundledBankInfo("gaozhong", "高中 / 高考", "KyleBing/english-vocabulary（BSD-3）"),
        BundledBankInfo("chuzhong", "初中 / 中考", "KyleBing/english-vocabulary（BSD-3）"),
        BundledBankInfo("sat", "SAT", "KyleBing/english-vocabulary（BSD-3）"),
    )
    fun words(input: InputStream): List<String> = EcdictDictionary.readTsv(input).map { it.trim() }.filter { it.isNotEmpty() }.toList()
}

class BundledExamPackage(private val info: BundledBankInfo, private val words: List<String>, private val dict: LocalDictionary) : BankPackage {
    override val bankId = info.id
    override val name = info.name
    override val source = info.source
    override val version = "2026.12"
    override val licensed = true
    override val bundled = true
    override fun entries(): List<BankEntry> = words.map { w ->
        val e = dict.lookup(w.lowercase()).firstOrNull()
        val s = e?.senses?.firstOrNull()
        BankEntry(e?.headword ?: w, e?.pos.orEmpty(), s?.zh.orEmpty(), senseId = s?.id)
    }
}
