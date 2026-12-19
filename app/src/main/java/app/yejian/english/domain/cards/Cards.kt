package app.yejian.english.domain.cards

import app.yejian.english.domain.article.ArticleVersion
import app.yejian.english.domain.article.SpanAnchor
import app.yejian.english.domain.dict.Lemmatizer
import app.yejian.english.domain.dict.LocalDictionary
import app.yejian.english.domain.dict.Tokenizer
import app.yejian.english.domain.dict.WordLookup
import kotlinx.serialization.Serializable

/** 考点：规范词/短语 + 词性 + 稳定义项（与考法分离）。 */
@Serializable
data class TestPoint(val headword: String, val pos: String, val senseId: String?) {
    val key: String get() = "$headword|$pos|${senseId ?: "?"}"
}

/** 考法。 */
@Serializable
enum class CardMode { RECOGNIZE, SPELL }

@Serializable
data class Occurrence(val articleId: String, val anchor: SpanAnchor, val surface: String)

data class Candidate(
    val point: TestPoint,
    val senseZh: String,
    val occurrences: List<Occurrence>,
    val ambiguous: Boolean,
    val aiFocus: Boolean = false,
)

/** 先生成完整可核对候选清单（本地），再叠 AI 重点排序。 */
/** skip：对单词（非短语）词头返回 true 时不作为候选（如基础功能词），避免完整词典把 the/is 也列进来。 */
class CandidateGenerator(private val dict: LocalDictionary, private val skip: (String) -> Boolean = { false }) {
    private val lookup = WordLookup(dict)
    fun generate(articleId: String, v: ArticleVersion, senseHints: Map<String, String> = emptyMap()): List<Candidate> {
        val map = LinkedHashMap<String, MutableList<Occurrence>>()
        val info = HashMap<String, Pair<TestPoint, Pair<String, Boolean>>>()
        for (seg in v.segments) {
            val toks = Tokenizer.tokens(seg.text)
            var i = 0
            while (i < toks.size) {
                val r = lookup.lookupAt(seg.text, i)?.let { x ->
                    // 以功能词开头的“短语”（in autumn、on the tree、after school）在候选里拆回单词
                    if (x.isPhrase && x.entry != null && isFunctionWord(x.entry.headword.substringBefore(' '))) lookup.singleLookup(seg.text, toks[i]) else x }
                val hint = r?.let { senseHints["${seg.id}:${it.start}"] }
                val e = r?.entry?.let { base -> if (hint != null && base.senses.none { it.id == hint }) (if (base.isPhrase) null else dict.lookup(base.headword).firstOrNull { en -> en.senses.any { it.id == hint } }) ?: base else base }
                val tok = toks[i]
                if (r != null && e != null && (e.isPhrase || !(skip(e.headword) || isFunctionWord(tok.text)))) {
                    val sense = e.senses.firstOrNull { it.id == hint } ?: if (e.senses.size == 1) e.senses[0] else null
                    val tp = TestPoint(e.headword, e.pos, sense?.id)
                    info.putIfAbsent(tp.key, tp to ((sense?.zh ?: e.senses.joinToString("；") { it.zh }) to (sense == null)))
                    map.getOrPut(tp.key) { mutableListOf() } += Occurrence(articleId, SpanAnchor(seg.id, r.start, r.end, v.versionNo), r.surface)
                    // skip tokens covered by phrase
                    while (i < toks.size && toks[i].start < r.end) i++
                } else {
                    // 词典没收录的词也列出来（只排除功能词 / 缩写形式 / 单字母），让用户自己决定要不要制卡
                    val w = Lemmatizer.candidates(tok.text).first()
                    if (r?.entry == null && w.length >= 2 && w.all { it.isLetter() } && !isFunctionWord(tok.text) && !skip(w) && !tok.text.contains('\'') && !tok.text.contains('’')) {
                        val tp = TestPoint(w, "", "$w.x.0")
                        info.putIfAbsent(tp.key, tp to (UNKNOWN_GLOSS to false))
                        map.getOrPut(tp.key) { mutableListOf() } += Occurrence(articleId, SpanAnchor(seg.id, tok.start, tok.end, v.versionNo), tok.text)
                    }
                    i++
                }
            }
        }
        return map.map { (k, occ) -> val (tp, s) = info[k]!!; Candidate(tp, s.first, occ, s.second) }
    }

    companion object {
        const val UNKNOWN_GLOSS = "（本地词典未收录，可制卡后让 AI 补释义）"
        /** 只排除冠词、代词、介词、连词、助动词等功能词和缩写形式；实词（season、weather、gradually…）一律保留。 */
        val FUNCTION_WORDS: Set<String> = ("a an the and or but nor if so as at by for from in into of on onto to with without about above after before below between over under up down out off " +
            "than then there here this that these those it its itself i me my mine myself you your yours yourself he him his himself she her hers herself we us our ours ourselves they them their theirs themselves " +
            "be am is are was were been being have has had having do does did done will would shall should can could may might must not no " +
            "what which who whom whose when where why how all any some each every both few more most other such only own same very just also too " +
            "s t ll re ve d m don isn aren wasn weren hasn haven hadn doesn didn won wouldn shan shouldn can't cannot couldn mustn " +
            "because while though although until till since through during against among per via upon unless whether yet oh ok okay").split(" ").filter { it.isNotBlank() }.toSet()
        fun isFunctionWord(token: String): Boolean { val w = token.lowercase().replace('’', '\''); return w.length <= 1 || w in FUNCTION_WORDS || (w.contains('\'') && !w.endsWith("'s")) }
    }

    fun overlayAi(cands: List<Candidate>, ranked: List<String>): List<Candidate> {
        val pos = ranked.withIndex().associate { it.value to it.index }
        return cands.map { it.copy(aiFocus = it.point.key in pos) }
            .sortedWith(compareBy({ pos[it.point.key] ?: Int.MAX_VALUE }))
    }
}

/** 勾选状态：“AI 重点 / 全部” 切换保留勾选，并显示被隐藏的已选数。 */
class SelectionState(var all: List<Candidate>) {
    val selected = linkedSetOf<String>()
    var showAiOnly = true
    fun toggle(key: String) { if (!selected.remove(key)) selected += key }
    fun visible(): List<Candidate> = if (showAiOnly) all.filter { it.aiFocus } else all
    fun hiddenSelectedCount(): Int { val vis = visible().map { it.point.key }.toSet(); return selected.count { it !in vis } }
    fun selectAllVisible() { visible().forEach { selected += it.point.key } }
    /** 全选整篇（当前显示的全部候选）。 */
    fun selectAll(list: List<Candidate>) { list.forEach { selected += it.point.key } }
    /** 仅选生词：清空后只勾 isNew 为 true 的词（未掌握、没有已学卡片）。 */
    fun selectOnly(list: List<Candidate>, isNew: (Candidate) -> Boolean) { selected.clear(); list.filter(isNew).forEach { selected += it.point.key } }
    fun clear() { selected.clear() }
    /** 本段全选 / 取消本段。 */
    fun toggleGroup(list: List<Candidate>) { val keys = list.map { it.point.key }; if (keys.all { it in selected }) selected.removeAll(keys.toSet()) else selected.addAll(keys) }
}

/** 闪卡候选按段分组：每个词归到它第一次出现的段落，段落顺序与原文一致。 */
data class ParagraphGroup(val index: Int, val paragraphId: String, val preview: String, val candidates: List<Candidate>)
object ParagraphGroups {
    fun of(v: ArticleVersion, cands: List<Candidate>): List<ParagraphGroup> {
        val segToPara = HashMap<String, Int>(); v.paragraphs.forEachIndexed { pi, p -> p.segments.forEach { segToPara[it.id] = pi } }
        val by = cands.groupBy { c -> c.occurrences.minOfOrNull { segToPara[it.anchor.segmentId] ?: Int.MAX_VALUE } ?: Int.MAX_VALUE }
        return v.paragraphs.mapIndexedNotNull { pi, p -> by[pi]?.let { list ->
            val text = p.segments.joinToString(" ") { it.text }.trim()
            ParagraphGroup(pi, p.id, if (text.length > 60) text.take(60).trimEnd() + "…" else text, list) } }
    }
}

@Serializable
data class StoredCard(
    val id: String,
    val point: TestPoint,
    val mode: CardMode,
    val senseZh: String,
    val occurrences: List<Occurrence>,
    val createdBatch: String,
    val isDemo: Boolean = false,
    val excluded: Boolean = false,
)

enum class PlanAction { NEW, REUSE, PENDING }
data class PlanItem(val candidate: Candidate, val action: PlanAction, val existingCardId: String? = null)
data class DedupPlan(val items: List<PlanItem>) {
    val newCount get() = items.count { it.action == PlanAction.NEW }
    val reuseCount get() = items.count { it.action == PlanAction.REUSE }
    val pendingCount get() = items.count { it.action == PlanAction.PENDING }
    val preview get() = "新建 $newCount · 复用 $reuseCount · 待判断 $pendingCount"
}

data class BatchResult(val batchId: String, val created: List<String>, val reusedLinks: List<Pair<String, Occurrence>>, val failed: List<String>)

/** 跨篇去重与批量制卡：幂等、单条重试、本批撤销（不动旧卡历史）。 */
class CardBook(initial: List<StoredCard> = emptyList()) {
    val cards = LinkedHashMap<String, StoredCard>().apply { initial.forEach { put(it.id, it) } }
    private val batches = HashMap<String, BatchResult>()
    internal fun batch(id: String) = batches[id]
    /** 待确认义项的收词（不建卡，等用户在原文确认义项）。 */
    val pending = LinkedHashMap<String, Candidate>()


    fun plan(selected: List<Candidate>, mode: CardMode, isDemo: Boolean = false): DedupPlan = DedupPlan(selected.groupBy { it.point }.values.map { group ->
        val c = group.first().copy(occurrences=group.flatMap { it.occurrences }.distinct())
        val same = cards.values.firstOrNull { it.point == c.point && it.mode == mode && it.isDemo == isDemo && !it.excluded }
        when {
            c.ambiguous || c.point.senseId == null -> PlanItem(c, PlanAction.PENDING)
            same != null -> PlanItem(c, PlanAction.REUSE, same.id)
            else -> PlanItem(c, PlanAction.NEW) // 熟词新义（同词不同义项）视为新考点
        }
    })

    fun commit(batchId: String, plan: DedupPlan, mode: CardMode, failKeys: Set<String> = emptySet(), isDemo: Boolean = false): BatchResult {
        batches[batchId]?.let { return it } // 幂等：重复提交返回同一结果
        val created = mutableListOf<String>(); val links = mutableListOf<Pair<String, Occurrence>>(); val failed = mutableListOf<String>()
        for (item in this.plan(plan.items.map { it.candidate },mode,isDemo).items) {
            if (item.candidate.point.key in failKeys) { failed += item.candidate.point.key; continue }
            when (item.action) {
                PlanAction.NEW -> { val id = "c" + java.util.UUID.randomUUID(); cards[id] = StoredCard(id, item.candidate.point, mode, item.candidate.senseZh, item.candidate.occurrences, batchId, isDemo); created += id }
                PlanAction.REUSE -> { val old = cards[item.existingCardId]!!; val add = item.candidate.occurrences.filter { it !in old.occurrences }
                    cards[old.id] = old.copy(occurrences = old.occurrences + add); add.forEach { links += old.id to it } }
                PlanAction.PENDING -> pending[batchId + "|" + item.candidate.point.key] = item.candidate
            }
        }
        return BatchResult(batchId, created, links, failed).also { batches[batchId] = it }
    }

    fun retry(batchId: String, plan: DedupPlan, mode: CardMode, key: String): BatchResult {
        val prev = batches[batchId] ?: error("unknown batch")
        if (key !in prev.failed) return prev
        val sub = DedupPlan(plan.items.filter { it.candidate.point.key == key })
        batches.remove(batchId)
        val r = commit("$batchId#retry", sub, mode)
        val merged = BatchResult(batchId, prev.created + r.created, prev.reusedLinks + r.reusedLinks, prev.failed - key)
        batches.remove("$batchId#retry"); batches[batchId] = merged
        return merged
    }

    /** 撤销本批：删除本批新建卡，移除本批向旧卡追加的出处；旧卡进度与历史不变。 */
    fun undo(batchId: String) {
        val b = batches.remove(batchId) ?: return
        b.created.forEach { cards.remove(it) }
        pending.keys.filter { it.startsWith("$batchId|") }.forEach { pending.remove(it) }
        b.reusedLinks.forEach { (id, occ) -> cards[id]?.let { c -> cards[id] = c.copy(occurrences = c.occurrences - occ) } }
    }

    /** 排除旧项：本次不再把该旧卡视为复用目标。 */
    fun excludeOld(cardId: String) { cards[cardId]?.let { cards[cardId] = it.copy(excluded = true) } }

    companion object {
        fun lemmaOf(word: String) = Lemmatizer.candidates(word)
    }
}
