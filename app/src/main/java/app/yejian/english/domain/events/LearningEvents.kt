package app.yejian.english.domain.events

import kotlinx.serialization.Serializable

@Serializable
enum class EventType { CARD_REVIEW, LOOKUP, TRANSLATION_SUBMIT, CARD_CREATED }

/** 可去重学习事件：唯一事件ID、首次独立、帮助标记、示例标记、时区时间、撤销关系。 */
@Serializable
data class LearningEvent(
    val eventId: String,
    val type: EventType,
    val itemKey: String,
    val articleId: String?,
    val firstIndependent: Boolean,
    val helped: Boolean,
    val isDemo: Boolean,
    val epochMillis: Long,
    val zoneId: String,
    val correct: Boolean? = null,
    val undoesEventId: String? = null,
    val rating: String? = null,
    val nextDue: Long? = null,
    val granularity: String? = null,
    val revision: Boolean = false,
)

class LearningEventLog {
    private val events = LinkedHashMap<String, LearningEvent>()
    /** 同 eventId 重复写入幂等（跨入口/重试去重）。 */
    fun record(e: LearningEvent): Boolean { if (e.eventId in events) return false; events[e.eventId] = e; return true }
    internal fun removeCreation(id: String) { events.remove("create:$id") }
    fun all() = events.values.toList()
    private fun effective(): List<LearningEvent> {
        val undone = events.values.mapNotNull { it.undoesEventId }.toSet()
        return events.values.filter { it.undoesEventId == null && it.eventId !in undone && !it.isDemo }
    }
    /** 正式统计：排除示例、已撤销事件；同一项首次独立只计一次。 */
    fun cardHistory(ids: Set<String>): List<LearningEvent> = effective()
        .filter { it.itemKey in ids && it.type in setOf(EventType.CARD_CREATED,EventType.CARD_REVIEW) }
        .sortedByDescending { it.epochMillis }
    fun formalReviewCount() = effective().count { it.type == EventType.CARD_REVIEW }
    fun firstIndependentCorrect() = effective().filter { it.firstIndependent && !it.helped && it.correct == true }.distinctBy { it.itemKey }.size
}
