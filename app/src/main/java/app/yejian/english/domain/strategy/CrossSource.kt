package app.yejian.english.domain.strategy

import app.yejian.english.domain.cards.CardMode
import app.yejian.english.domain.cards.TestPoint

/** 学习来源：全局 / 某篇文章 / 某个词库。 */
sealed interface LearnSource { data object Global : LearnSource; data class ArticleSrc(val id: String) : LearnSource; data class BankSrc(val id: String) : LearnSource }

data class SourcePolicy(val modes: Set<CardMode>? = null, val adaptive: Boolean = false)

data class ModeDecision(val point: TestPoint, val modes: Set<CardMode>, val sourceByMode: Map<CardMode, String>, val missingModes: Set<CardMode>)

/**
 * 跨来源策略：每个来源的策略互不覆盖；同一考点同一考法共享一张卡（理解进度复用），
 * 不同考法独立评分；锁定词项与临时单次卡型优先；退出后恢复继承不删历史。
 */
class CrossSourcePolicy {
    var global = SourcePolicy(setOf(CardMode.RECOGNIZE), adaptive = true)
    private val perSource = HashMap<LearnSource, SourcePolicy>()
    private val itemLocks = HashMap<TestPoint, Set<CardMode>>()
    private var sessionOverride: Pair<TestPoint, Set<CardMode>>? = null
    val history = mutableListOf<String>()

    fun setSource(s: LearnSource, p: SourcePolicy) { history += "set $s=$p"; perSource[s] = p }
    fun lock(point: TestPoint, modes: Set<CardMode>) { history += "lock $point=$modes"; itemLocks[point] = modes }
    fun unlock(point: TestPoint) { history += "unlock $point"; itemLocks.remove(point) }
    fun sessionCustom(point: TestPoint, modes: Set<CardMode>) { history += "session $point=$modes"; sessionOverride = point to modes }
    fun endSession() { history += "end session"; sessionOverride = null }

    private fun modesOf(s: LearnSource) = (perSource[s]?.modes ?: global.modes).orEmpty()

    /** 考点在多个来源出现时：取各来源考法的并集，标注来源。 */
    fun decide(point: TestPoint, sources: List<LearnSource>, existingModes: Set<CardMode>): ModeDecision {
        sessionOverride?.takeIf { it.first == point }?.let { return ModeDecision(point, it.second, it.second.associateWith { "本次手动" }, it.second - existingModes) }
        itemLocks[point]?.let { m -> return ModeDecision(point, m, m.associateWith { "锁定词项" }, m - existingModes) }
        val by = LinkedHashMap<CardMode, String>()
        for (s in sources.ifEmpty { listOf(LearnSource.Global) }) for (m in modesOf(s)) by.putIfAbsent(m, label(s))
        return ModeDecision(point, by.keys, by, by.keys - existingModes)
    }
    private fun label(s: LearnSource) = when (s) { LearnSource.Global -> "全局默认"; is LearnSource.ArticleSrc -> "文章 ${s.id}"; is LearnSource.BankSrc -> "词库 ${s.id}" }

    /** 开启“排除旧项”时：已有理解卡的考点不再新建理解卡，但仍提示缺少的考法（如拼写）。 */
    fun excludeOldPrompt(d: ModeDecision): String? = if (d.missingModes.isEmpty()) null else "已学过理解，可新增：" + d.missingModes.joinToString { if (it == CardMode.SPELL) "拼写卡" else "理解卡" }
}
