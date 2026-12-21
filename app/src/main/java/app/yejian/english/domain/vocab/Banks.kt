package app.yejian.english.domain.vocab

import app.yejian.english.domain.cards.TestPoint
import kotlinx.serialization.Serializable

enum class BankStatus(val zh: String) { DEMO_SAMPLE("演示样本 · 待接入正式授权词库"), LICENSED("正式授权"), PERSONAL("个人词库"), BUNDLED("开源完整词表 · 已内置") }

@Serializable
data class BankEntry(
    val headword: String, val pos: String = "", val zh: String = "", val example: String = "", val tags: List<String> = emptyList(),
    val note: String = "", val senseId: String? = null, val aiFilled: Set<String> = emptySet(), val needsReview: Set<String> = emptySet(),
    @kotlinx.serialization.Transient val originalSpelling: String = "",
) { val point get() = TestPoint(headword.lowercase(), pos, senseId ?: (headword.lowercase().replace(' ', '_') + "." + pos.ifEmpty { "x" } + "." + zh.hashCode().toUInt().toString(16))) }

data class WordBank(val id: String, val name: String, val source: String, val version: String, val status: BankStatus, val entries: MutableList<BankEntry> = mutableListOf())

/** 标准词库数据包接口：正式授权数据到位后实现此接口替换演示样本。 */
interface BankPackage { val bankId: String; val name: String; val source: String; val version: String; val licensed: Boolean; val bundled: Boolean get() = false; fun entries(): List<BankEntry> }

class DemoExamPackage(override val bankId: String, override val name: String, private val words: List<BankEntry>) : BankPackage {
    override val source = "页间自编演示样本（非官方词表）"
    override val version = "demo-0.1"
    override val licensed = false
    override fun entries() = words
}

enum class LearnState { NOT_IN_CARDS, NEW, LEARNING, MASTERED }

/** 词库成员资格与掌握状态分离；相同考点跨库共享进度。 */
class BankRegistry {
    val banks = LinkedHashMap<String, WordBank>()
    fun install(p: BankPackage) {
        banks[p.bankId] = WordBank(p.bankId, p.name, p.source, p.version, if (p.bundled) BankStatus.BUNDLED else if (p.licensed) BankStatus.LICENSED else BankStatus.DEMO_SAMPLE, p.entries().toMutableList())
        index.remove(p.bankId)
    }
    private val index = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Set<String>>>()
    /** 后台预热考试词表索引（6.7 万词建 HashSet），避免第一次点词时在主线程现建。 */
    fun warm() { runCatching { banks.values.toList().filter { it.status != BankStatus.PERSONAL }.forEach { indexOf(it) } } }
    private fun indexOf(b: WordBank): Set<String> { val cur = index[b.id]; if (cur != null && cur.first == b.entries.size) return cur.second
        val s = b.entries.map { it.headword.lowercase() }.toHashSet(); index[b.id] = b.entries.size to s; return s }
    fun examTags(headword: String): List<String> = banks.values.toList().filter { b -> b.status != BankStatus.PERSONAL && headword.lowercase() in indexOf(b) }.map { it.name.substringBefore(' ') }
    fun search(bankId: String, q: String, state: LearnState? = null, stateOf: (TestPoint) -> LearnState): List<BankEntry> =
        banks[bankId]?.entries.orEmpty().filter { (q.isBlank() || it.headword.contains(q, true) || it.zh.contains(q)) && (state == null || stateOf(it.point) == state) }

    companion object {
        fun withDemoExams(): BankRegistry = BankRegistry().apply {
            fun e(h: String, p: String, zh: String, sid: String? = null) = BankEntry(h, p, zh, senseId = sid)
            install(DemoExamPackage("cet4", "CET-4", listOf(e("discuss", "v", "讨论", "discuss.v.1"), e("manager", "n", "经理", "manager.n.1"), e("meeting", "n", "会议", "meeting.n.1"), e("agree", "v", "同意", "agree.v.1"), e("address", "n", "地址", "address.n.place"))))
            install(DemoExamPackage("cet6", "CET-6", listOf(e("address", "v", "处理，解决（问题）", "address.v.deal"), e("rule out", "phr v", "排除（可能性）", "rule_out.exclude"), e("neither", "det/pron", "（两者）都不", "neither.1"), e("inflation", "n", "通货膨胀", "inflation.n.1"))))
            install(DemoExamPackage("tem4", "TEM-4", listOf(e("break down", "phr v", "（谈判）破裂", "break_down.fail"), e("pay rise", "n", "加薪", "pay_rise.1"), e("agree on", "phr v", "就…达成一致", "agree_on.1"))))
            install(DemoExamPackage("tem8", "TEM-8", listOf(e("address", "v", "处理，解决（问题）", "address.v.deal"), e("concern", "n", "担忧，关切", "concern.n.1"))))
        }
    }
}
