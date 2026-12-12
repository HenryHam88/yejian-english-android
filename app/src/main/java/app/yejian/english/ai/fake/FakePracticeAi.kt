package app.yejian.english.ai.fake

import app.yejian.english.domain.article.Article
import app.yejian.english.domain.cards.StoredCard
import app.yejian.english.domain.practice.*
import app.yejian.english.domain.translation.ErrorType
import app.yejian.english.domain.translation.Issue

/** 出题测试替身（明确标注：非真实 AI）。每次调用轮换材料，不只调选项顺序。 */
class FakePracticeAi {
    private var round = 0
    private val bank = mapOf(
        "break_down.fail" to listOf("Negotiations between the two clubs broke down over the fee." to "谈判破裂|破裂|没谈拢|谈崩", "Peace talks broke down after a week." to "谈判破裂|破裂|没谈拢|谈崩"),
        "rule_out.exclude" to listOf("Police have not ruled out foul play." to "排除|不排除", "Doctors ruled out a broken bone." to "排除"),
        "pay_rise.1" to listOf("Nurses were promised a pay rise next year." to "加薪|涨工资|涨薪", "She asked her boss for a pay rise." to "加薪|涨工资|涨薪"),
        "agree_on.1" to listOf("The two teams agreed on a new date." to "达成一致|商定|谈妥", "We finally agreed on a price." to "达成一致|商定|谈妥"),
    )
    fun paraphrase(card: StoredCard): ParaphraseQuestion? {
        val sid = card.point.senseId ?: return null
        val list = bank[sid] ?: listOf("This is an AI example using ${card.point.headword}." to card.senseZh.split("，", "；", "（", "）").filter { it.length >= 2 }.joinToString("|").ifEmpty { card.senseZh })
        val (s, ok) = list[round++ % list.size]
        return ParaphraseQuestion("pq:${card.id}:$round", card.point, s, sid, acceptableMeanings = listOf(ok), originCardId = card.id)
    }
    fun errorRetry(issue: Issue, source: String, oldDraft: String): ErrorRetryQuestion {
        val pool = if (issue.hint.contains("否定") || source.contains("neither", true)) listOf("Neither candidate accepted the offer." to "都没有|均未|两人都不|都不", "Neither answer was correct." to "都不|均不")
            else listOf("The meeting broke down after an hour." to "破裂|失败|没谈拢", "Prices rose by 2.5% last year." to "2.5")
        val (s, k) = pool[round++ % pool.size]
        return ErrorRetryQuestion("eq:${issue.id}:$round", issue.errorType, issue.hint, s, source, oldDraft, listOf(k))
    }
    fun reading(a: Article, covered: Set<String>): List<ReadingQuestion> {
        val v = a.current; val out = mutableListOf<ReadingQuestion>(); round++
        val segs = v.paragraphs.filter { it.id in covered }.flatMap { it.segments }
        segs.firstOrNull { it.text.contains("broke down") }?.let { s -> out += ReadingQuestion("rq:d:$round", ReadingType.DETAIL, "What happened to the talks?", listOf("They broke down", "They ended with a deal", "They were never held"), 0,
            mapOf(1 to "原文第二句说谈判破裂，没有达成协议", 2 to "原文说 workers and managers met，会谈举行过"), listOf(s.id), "依据：${s.text}") }
        segs.firstOrNull { it.text.contains("not yet agreed") }?.let { s -> out += ReadingQuestion("rq:i:$round", ReadingType.INFERENCE, "What can we infer about the pay rise?", listOf("It is still undecided", "It has been rejected forever", "It was paid on Friday"), 0,
            mapOf(1 to "only 'not yet'，没有永久拒绝", 2 to "原文没有提到已支付"), listOf(s.id), "依据：${s.text}") }
        if (covered.containsAll(v.paragraphs.map { it.id }) && v.segments.size >= 2)
            out += ReadingQuestion("rq:m:$round", ReadingType.MAIN, "What is the passage mainly about?", listOf("Pay talks that failed and are set to resume", "A strike by managers", "A new law on wages"), 0,
                mapOf(1 to "没有罢工", 2 to "没有提到法律"), listOf(v.segments.first().id, v.segments.last().id), "主旨需综合全文")
        return out
    }
}
