package app.yejian.english.domain.dict

import kotlinx.serialization.Serializable

@Serializable
data class Sense(val id: String, val zh: String, val en: String = "", val example: String = "")

@Serializable
data class DictEntry(val headword: String, val pos: String, val senses: List<Sense>, val isPhrase: Boolean = false, val phonetic: String = "") {
    val tokens: List<String> get() = headword.split(' ')
}

/** 标准可扩展字典接口：后续接入经授权的完整词典只需实现该接口。 */
interface LocalDictionary {
    val sourceLabel: String
    val isDemoData: Boolean
    fun lookup(lemma: String): List<DictEntry>
    fun phrasesContaining(lemma: String): List<DictEntry>
    fun allEntries(): List<DictEntry>
    /** 词形表里的原形（leaves → leaf、broke → break）；没有时为 null。 */
    fun baseForm(word: String): String? = null
    /** 包含该词元的短语词头（只要词头，不解析释义；查短语时先按词头比对，命中才解析）。 */
    fun phraseHeadwords(lemma: String): List<String> = phrasesContaining(lemma).map { it.headword }.distinct()
    /** 按词头取短语词条（与 phrasesContaining 返回的同一条）。 */
    fun phraseEntry(headword: String): DictEntry? = phrasesContaining(headword.substringBefore(' ')).firstOrNull { it.headword == headword }
}

object Lemmatizer {
    private val irregular = mapOf(
        "broke" to "break", "broken" to "break", "breaks" to "break", "breaking" to "break",
        "went" to "go", "gone" to "go", "was" to "be", "were" to "be", "is" to "be", "are" to "be", "been" to "be", "am" to "be",
        "had" to "have", "has" to "have", "did" to "do", "does" to "do", "done" to "do", "made" to "make", "took" to "take",
        "taken" to "take", "gave" to "give", "given" to "give", "said" to "say", "came" to "come", "got" to "get", "gotten" to "get",
        "ran" to "run", "set" to "set", "put" to "put", "brought" to "bring", "thought" to "think", "found" to "find",
        "rose" to "rise", "risen" to "rise", "rises" to "rise", "fell" to "fall", "fallen" to "fall", "left" to "leave", "paid" to "pay",
        "children" to "child", "women" to "woman", "men" to "man", "people" to "person", "kept" to "keep", "held" to "hold",
        "addressed" to "address", "met" to "meet", "agreed" to "agree", "sides" to "side", "addresses" to "address", "ruled" to "rule", "rules" to "rule", "ruling" to "rule",
    )
    fun candidates(word: String): List<String> {
        val w = word.lowercase().replace('’', '\'').trim('\'').let { if (it.endsWith("'s") && it.length > 3) it.dropLast(2) else it }
        val out = linkedSetOf(w)
        irregular[w]?.let { out += it }
        if (w.endsWith("ies") && w.length > 4) out += w.dropLast(3) + "y"
        if (w.endsWith("es") && w.length > 3) out += w.dropLast(2)
        if (w.endsWith("s") && w.length > 3) out += w.dropLast(1)
        if (w.endsWith("ed") && w.length > 4) { out += w.dropLast(2); out += w.dropLast(1); if (w[w.length - 3] == w[w.length - 4]) out += w.dropLast(3) }
        if (w.endsWith("ing") && w.length > 5) { out += w.dropLast(3); out += w.dropLast(3) + "e"; if (w[w.length - 4] == w[w.length - 5]) out += w.dropLast(4) }
        if (w.endsWith("ly") && w.length > 4) out += w.dropLast(2)
        return out.toList()
    }
}

/** 页间内置基础词典：自编演示数据，覆盖示例短文与常用短语；非完整授权词典。 */
class BuiltinDictionary : LocalDictionary {
    override val sourceLabel = "页间内置精修词条"
    override val isDemoData = false
    private val entries: List<DictEntry> = listOf(
        DictEntry("break down", "phr v", listOf(
            Sense("break_down.fail", "（谈判、关系等）破裂，失败", "to fail, of talks or a relationship"),
            Sense("break_down.machine", "（机器、车辆）出故障，抛锚", "to stop working, of a machine or vehicle"),
            Sense("break_down.cry", "情绪失控，哭起来", "to lose control of feelings")), isPhrase = true),
        DictEntry("break", "v", listOf(Sense("break.v.1", "打破，弄坏", "to separate into pieces"), Sense("break.v.2", "违反（规定）", "to fail to keep a rule"))),
        DictEntry("rule out", "phr v", listOf(Sense("rule_out.exclude", "排除（可能性）", "to say something is not possible")), isPhrase = true),
        DictEntry("rule", "n", listOf(Sense("rule.n.1", "规则，规定", "an official instruction"))),
        DictEntry("neither", "det/pron", listOf(Sense("neither.1", "（两者）都不", "not either of two"))),
        DictEntry("pay rise", "n", listOf(Sense("pay_rise.1", "加薪", "an increase in wages")), isPhrase = true),
        DictEntry("pay", "n", listOf(Sense("pay.n.1", "工资，报酬", "money received for work"))),
        DictEntry("rise", "n", listOf(Sense("rise.n.1", "增加，上涨", "an increase"))),
        DictEntry("address", "v", listOf(
            Sense("address.v.deal", "处理，解决（问题）", "to deal with a problem"),
            Sense("address.v.speak", "向…讲话，致辞", "to speak to a group"))),
        DictEntry("address", "n", listOf(Sense("address.n.place", "地址", "where someone lives"))),
        DictEntry("union", "n", listOf(Sense("union.n.1", "工会", "an organization of workers"))),
        DictEntry("talks", "n", listOf(Sense("talks.n.1", "会谈，谈判", "formal discussions"))),
        DictEntry("strike", "n", listOf(Sense("strike.n.1", "罢工", "a refusal to work"))),
        DictEntry("inflation", "n", listOf(Sense("inflation.n.1", "通货膨胀", "a general rise in prices"))),
        DictEntry("offer", "n", listOf(Sense("offer.n.1", "提议，报价", "a proposal"))),
        DictEntry("demand", "n", listOf(Sense("demand.n.1", "要求", "a firm request"))),
        DictEntry("concern", "n", listOf(Sense("concern.n.1", "担忧，关切", "a feeling of worry"))),
        DictEntry("side", "n", listOf(Sense("side.n.party", "（争论的）一方", "one group in a dispute"))),
        DictEntry("expert", "n", listOf(Sense("expert.n.1", "专家", "a person with special knowledge"))),
        DictEntry("economist", "n", listOf(Sense("economist.n.1", "经济学家", "an expert in economics"))),
        DictEntry("agreement", "n", listOf(Sense("agreement.n.1", "协议", "an arrangement accepted by all sides"))),
        DictEntry("further", "adj", listOf(Sense("further.adj.1", "进一步的，更多的", "more; additional"))),
        DictEntry("mechanic", "n", listOf(Sense("mechanic.n.1", "机修工", "a person who repairs vehicles"))),
        DictEntry("highway", "n", listOf(Sense("highway.n.1", "公路", "a main road"))),
        DictEntry("hope", "n", listOf(Sense("hope.n.1", "希望", "a feeling of expectation"))),
        DictEntry("warn", "v", listOf(Sense("warn.v.1", "警告", "to tell someone of danger"))),
        DictEntry("percent", "n", listOf(Sense("percent.n.1", "百分之…", "per hundred"))),
        DictEntry("worker", "n", listOf(Sense("worker.n.1", "工人，员工", "a person who works"))),
        DictEntry("agree to", "phr v", listOf(Sense("agree_to.1", "同意（做某事）", "to say you will do something")), isPhrase = true),
        DictEntry("agree on", "phr v", listOf(Sense("agree_on.1", "就…达成一致", "to reach a shared decision about")), isPhrase = true),
        DictEntry("agree", "v", listOf(Sense("agree.v.1", "同意，赞成", "to have the same opinion"))),
        DictEntry("manager", "n", listOf(Sense("manager.n.1", "经理，管理者", "a person who manages"))),
        DictEntry("discuss", "v", listOf(Sense("discuss.v.1", "讨论", "to talk about"))),
        DictEntry("meeting", "n", listOf(Sense("meeting.n.1", "会议", "an occasion when people meet"))),
        DictEntry("following", "adj", listOf(Sense("following.adj.1", "接下来的，下一个", "next"))),
        DictEntry("yet", "adv", listOf(Sense("yet.adv.1", "（否定句）还，尚", "until now"))),
        DictEntry("set up", "phr v", listOf(Sense("set_up.1", "建立，设立", "to establish")), isPhrase = true),
        DictEntry("carry out", "phr v", listOf(Sense("carry_out.1", "执行，实施", "to do a task")), isPhrase = true),
    )
    private val byLemma = entries.filter { !it.isPhrase }.groupBy { it.headword }
    private val phrasesByToken = entries.filter { it.isPhrase }.flatMap { e -> e.tokens.map { it to e } }.groupBy({ it.first }, { it.second })
    override fun lookup(lemma: String) = byLemma[lemma].orEmpty()
    override fun phrasesContaining(lemma: String) = phrasesByToken[lemma].orEmpty()
    override fun allEntries() = entries
}
