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
    override val sourceLabel = "ECDICT 开源词典（MIT）"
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
    /** 词形还原：farmers / crops / trees 这类 ECDICT 里只有“某某的复数”弱条目（没有音标）的，指回原形；listening、feet 这类有独立条目的保留。 */
    fun lemmaOf(word: String): String? { val k = word.lowercase(); val base = forms[k]?.takeIf { it != k && records.containsKey(it) }
        val rec = records[k] ?: return base
        return if (base != null && rec.substringBefore('	').isBlank()) base else k }
    fun phonetic(word: String): String = lemmaOf(word)?.let { records[it]?.substringBefore('\t') }.orEmpty()
    /** 柯林斯星级（0–5，ECDICT 第 3 列）。 */
    fun collins(word: String): Int = lemmaOf(word)?.let { records[it]?.split('\t')?.getOrNull(2)?.toIntOrNull() } ?: 0
    /** 是否牛津 3000 核心词（ECDICT 第 4 列）。 */
    fun oxford(word: String): Boolean = lemmaOf(word)?.let { records[it]?.split('\t')?.getOrNull(3) == "1" } ?: false
    /** 全部词性的释义行（卡片背面用）。 */
    fun definitions(word: String): List<DictEntry> = lemmaOf(word)?.let { parse(it, records[it]!!) }.orEmpty()

    override fun lookup(lemma: String): List<DictEntry> { val k = lemmaOf(lemma) ?: return emptyList(); return parse(k, records[k]!!) }
    override fun phrasesContaining(lemma: String): List<DictEntry> = phraseIndex[lemma.lowercase()].orEmpty().flatMap { k -> parse(k, records[k]!!).take(1) }
    override fun phraseHeadwords(lemma: String): List<String> = phraseIndex[lemma.lowercase()].orEmpty()
    override fun phraseEntry(headword: String): DictEntry? = records[headword]?.let { parse(headword, it).firstOrNull() }
    override fun allEntries(): List<DictEntry> = emptyList() // 6 万词不做全量枚举
    override fun baseForm(word: String): String? = forms[word.lowercase()]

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
        /** 自动识别是否 gzip：打包进 APK 时 aapt 会把 *.gz 资源解压并去掉 .gz 后缀，所以同一份数据可能是压缩的也可能是明文。 */
        fun readTsv(input: InputStream): Sequence<String> {
            val b = java.io.BufferedInputStream(input, 64 * 1024); b.mark(2)
            val m1 = b.read(); val m2 = b.read(); b.reset()
            val src: InputStream = if (m1 == 0x1f && m2 == 0x8b) GZIPInputStream(b, 64 * 1024) else b
            return src.bufferedReader(Charsets.UTF_8).lineSequence()
        }

        fun load(dictTsv: InputStream, formsTsv: InputStream): EcdictDictionary {
            val rec = HashMap<String, String>(80_000)
            readTsv(dictTsv).forEach { line -> if (line.isNotEmpty() && !line.startsWith("#")) { val t = line.indexOf('\t'); if (t > 0) rec.putIfAbsent(line.substring(0, t), line.substring(t + 1)) } }
            val fm = HashMap<String, String>(50_000)
            readTsv(formsTsv).forEach { line -> val t = line.indexOf('\t'); if (t > 0) fm[line.substring(0, t)] = line.substring(t + 1) }
            // 空词典视为加载失败并抛出，禁止静默装上一个查什么都没有的词典（中34）
            require(rec.isNotEmpty()) { "内置词典数据为空，加载失败" }
            return EcdictDictionary(rec, fm)
        }
    }
}

/** 内置词典加载状态：失败必须显式可见，禁止 UI 永显「正在加载」（中34）。 */
sealed interface DictLoadState {
    data object Loading : DictLoadState
    data class Ready(val size: Int) : DictLoadState
    data class Failed(val message: String) : DictLoadState
}

/** 分层词典：页间自编精修词条优先（含示例短文的细分义项），其余回落到 ECDICT。 */
class LayeredDictionary(private val builtin: LocalDictionary) : LocalDictionary {
    @Volatile var full: EcdictDictionary? = null
        set(value) { field = value; if (value != null) loadState = DictLoadState.Ready(value.size) }
    @Volatile var loadState: DictLoadState = DictLoadState.Loading
        private set
    /** 加载失败时调用（AppState.loadBundledDict 的 onFailure 应接这里，A 批），sourceLabel 随之变为失败提示。 */
    fun markFailed(message: String) { if (full == null) loadState = DictLoadState.Failed(message) }
    override val sourceLabel: String get() = when (val st = loadState) {
        is DictLoadState.Ready -> full?.let { it.sourceLabel + " · " + it.size + " 词" } ?: "ECDICT 开源词典"
        is DictLoadState.Failed -> "内置词典加载失败（仅精修词条可用）：" + st.message
        DictLoadState.Loading -> "ECDICT 开源词典（正在加载…）"
    }
    override val isDemoData: Boolean get() = false
    val ready: Boolean get() = full != null
    override fun lookup(lemma: String) = builtin.lookup(lemma).ifEmpty { full?.lookup(lemma).orEmpty() }
    override fun phrasesContaining(lemma: String) = (builtin.phrasesContaining(lemma) + full?.phrasesContaining(lemma).orEmpty()).distinctBy { it.headword }
    override fun allEntries() = builtin.allEntries()
    override fun baseForm(word: String) = full?.baseForm(word)
    override fun phraseHeadwords(lemma: String) = (builtin.phraseHeadwords(lemma) + full?.phraseHeadwords(lemma).orEmpty()).distinct()
    override fun phraseEntry(headword: String) = builtin.phraseEntry(headword) ?: full?.phraseEntry(headword)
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

/**
 * 打开内置词典资源。根因记录（v1.0.8）：源码里是 dict 目录下的 .gz 文件，但 AGP/aapt2 打包 APK 时会把 .gz 资源解压并去掉后缀
 * （APK 里实际是 assets/dict/ecdict-core.tsv、bank-cet4.txt ...），旧代码按 .gz 名字打开 → FileNotFoundException 被吞掉，
 * 词典和 11 套考试词表全部没加载。这里两个名字都试，内容是否压缩由 readTsv 自动识别。
 */
object DictAssets {
    const val DICT = "dict/ecdict-core.tsv"
    const val FORMS = "dict/forms.tsv"
    fun bank(id: String) = "dict/bank-$id.txt"
    fun open(opener: (String) -> InputStream, path: String): InputStream {
        val plain = path.removeSuffix(".gz")
        return runCatching { opener(plain) }.getOrElse { first -> runCatching { opener("$plain.gz") }.getOrElse { throw java.io.FileNotFoundException("$plain（也试了 $plain.gz）：" + first.message) } }
    }
    class Loaded(val dict: EcdictDictionary, val banks: List<Pair<BankPackage, List<BankEntry>>>, val errors: List<String>)
    /** 读取词典 + 全部考试词表；单个词表失败不影响其它（错误写进 errors，不再静默）。 */
    /** Result 版：失败不抛，调用方据此 markFailed 并提示，禁止永 loading（中34）。 */
    fun loadAllResult(opener: (String) -> InputStream, builtin: LocalDictionary): Result<Loaded> =
        runCatching { loadAll(opener, builtin) }

    fun loadAll(opener: (String) -> InputStream, builtin: LocalDictionary): Loaded {
        val full = open(opener, DICT).use { d -> open(opener, FORMS).use { f -> EcdictDictionary.load(d, f) } }
        full.warm()
        val layered = LayeredDictionary(builtin).also { it.full = full }
        val errors = mutableListOf<String>()
        val banks = BundledBanks.infos.mapNotNull { info -> runCatching {
            val p = BundledExamPackage(info, open(opener, bank(info.id)).use { BundledBanks.words(it) }, layered); p to p.entries()
        }.onFailure { errors += info.id + "：" + it.message }.getOrNull() }
        return Loaded(full, banks, errors)
    }
}
