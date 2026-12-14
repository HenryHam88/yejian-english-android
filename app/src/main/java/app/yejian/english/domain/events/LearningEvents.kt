package app.yejian.english.domain.events

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Serializable
enum class EventType { CARD_REVIEW, LOOKUP, TRANSLATION_SUBMIT, CARD_CREATED, TRANSLATION_REVISION }

/** 翻译粒度：逐句与逐段真区分，禁止逐段也写死 SENTENCE（S3/中32）。 */
object Granularity {
    const val SENTENCE = "SENTENCE"
    const val PARAGRAPH = "PARAGRAPH"
    fun normalize(g: String?): String? = when (g?.trim()?.uppercase()) {
        SENTENCE -> SENTENCE
        PARAGRAPH -> PARAGRAPH
        else -> null
    }
}

/** 自然日边界：一切「今天到期/按日统计」按本地自然日 + 事件自带 zoneId 算，禁止滚动 24 小时（旧9/中32）。 */
object StudyDay {
    fun zoneOf(zoneId: String?): ZoneId = runCatching { ZoneId.of(zoneId) }.getOrElse { ZoneId.systemDefault() }
    fun localDay(epochMillis: Long, zoneId: String?): LocalDate =
        Instant.ofEpochMilli(epochMillis).atZone(zoneOf(zoneId)).toLocalDate()
    fun startOfDayMillis(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
    /** 今天自然日最后一毫秒（含），供 ReviewScheduler.queue 的 endOfDay 参数。 */
    fun endOfDayMillis(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
}

/** 可去重学习事件：唯一事件ID、首次独立、帮助标记、示例标记、时区时间、撤销关系。新字段均带默认值，旧 JSON 可直接读。 */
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
    /** 翻译粒度 SENTENCE/PARAGRAPH（翻译事件必填，其余 null）。 */
    val granularity: String? = null,
    /** 本次复习是否为重学步（AGAIN 后短间隔）。 */
    val relearn: Boolean = false,
    /** 复习自评 1..4（Rating.v），统计不再由 correct 反推伪造。 */
    val selfRating: Int? = null,
    /** 证据列表可读标签（如词头/句首），缺失时由 summary() 生成，禁止裸 eventId 上屏。 */
    val label: String? = null,
    /** 测试/替身产生的事件，正式统计排除（S3）。 */
    val isTest: Boolean = false,
) {
    /** 按事件自带时区归属的自然日。 */
    val localDay: LocalDate get() = StudyDay.localDay(epochMillis, zoneId)

    /** 可读事件摘要（证据列表用）：日期 · 类型 · 对象 · 结果。 */
    fun summary(): String {
        val kind = when (type) {
            EventType.CARD_REVIEW -> if (relearn) "重学复习" else "复习卡片"
            EventType.LOOKUP -> "点词查义"
            EventType.TRANSLATION_SUBMIT -> if (Granularity.normalize(granularity) == Granularity.PARAGRAPH) "逐段初译" else "逐句初译"
            EventType.TRANSLATION_REVISION -> if (Granularity.normalize(granularity) == Granularity.PARAGRAPH) "逐段改译" else "逐句改译"
            EventType.CARD_CREATED -> "新建闪卡"
        }
        val obj = label?.takeIf { it.isNotBlank() } ?: itemKey
        val res = when {
            undoesEventId != null -> "撤销"
            correct == true -> "答对"
            correct == false -> "答错"
            selfRating != null -> "自评$selfRating"
            else -> ""
        }
        return listOf(localDay.toString(), kind, obj, res).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** 去重冲突时的确定性排序键：同 eventId 内容不一致时与到达顺序无关地选同一条（旧16）。 */
    internal fun canonical(): String =
        listOf(type.name, itemKey, articleId.orEmpty(), firstIndependent.toString(), helped.toString(), isDemo.toString(),
            epochMillis.toString(), zoneId, correct.toString(), undoesEventId.orEmpty(), granularity.orEmpty(),
            relearn.toString(), selfRating.toString(), label.orEmpty(), isTest.toString()).joinToString("|")
}

class LearningEventLog {
    private val events = LinkedHashMap<String, LearningEvent>()

    /**
     * 同 eventId 重复写入幂等（跨入口/重试去重）；内容冲突时保留 canonical 较小者，
     * 结果与写入顺序无关（旧16）。返回是否新增了此前不存在的 eventId。
     */
    fun record(e: LearningEvent): Boolean {
        val old = events[e.eventId]
        if (old == null) { events[e.eventId] = e; return true }
        if (e.canonical() < old.canonical()) events[e.eventId] = e
        return false
    }

    fun all() = events.values.toList()
    /** 全量重置（恢复后重载，中18）：清空内存事件，不合并旧状态。 */
    fun clear() { events.clear() }
    fun byId(eventId: String): LearningEvent? = events[eventId]

    /**
     * 记录一次改译（第二轮）事件——「改译纠正」指标的数据来源（中32，此前 REVISION 事件从未产生）。
     * 调用点（A/UI 批）：翻译页第二轮提交批改后调用，granularity 按当前逐句/逐段模式传真值；
     * 返回实际记录的事件供持久化，重复 eventId 返回 null。
     */
    fun recordRevision(
        itemKey: String, articleId: String?, isDemo: Boolean, correct: Boolean?, granularity: String,
        epochMillis: Long = System.currentTimeMillis(), zoneId: String = ZoneId.systemDefault().id,
        eventId: String = java.util.UUID.randomUUID().toString(), label: String? = null, isTest: Boolean = false,
    ): LearningEvent? {
        val e = LearningEvent(eventId, EventType.TRANSLATION_REVISION, itemKey, articleId, false, false, isDemo,
            epochMillis, zoneId, correct, null, Granularity.normalize(granularity) ?: Granularity.SENTENCE, label = label, isTest = isTest)
        return if (record(e)) e else null
    }

    /** 记录一次初译事件，粒度真区分（调用点同 recordRevision，初译提交处）。 */
    fun recordFirstDraft(
        itemKey: String, articleId: String?, isDemo: Boolean, correct: Boolean?, granularity: String,
        epochMillis: Long = System.currentTimeMillis(), zoneId: String = ZoneId.systemDefault().id,
        eventId: String = java.util.UUID.randomUUID().toString(), label: String? = null, isTest: Boolean = false,
    ): LearningEvent? {
        val e = LearningEvent(eventId, EventType.TRANSLATION_SUBMIT, itemKey, articleId, true, false, isDemo,
            epochMillis, zoneId, correct, null, Granularity.normalize(granularity) ?: Granularity.SENTENCE, label = label, isTest = isTest)
        return if (record(e)) e else null
    }

    /** 被撤销的事件 ID 集合；撤销事件本身被撤销时原事件复活。迭代到不动点，与到达顺序无关。 */
    fun undoneIds(): Set<String> {
        var undone = emptySet<String>()
        while (true) {
            val next = events.values.filter { it.undoesEventId != null && it.eventId !in undone }
                .mapNotNull { it.undoesEventId }.toSet()
            if (next == undone) return undone
            undone = next
        }
    }

    private fun effective(): List<LearningEvent> {
        val undone = undoneIds()
        return events.values.filter { it.undoesEventId == null && it.eventId !in undone && !it.isDemo && !it.isTest }
    }

    /** 正式统计：排除示例/测试/已撤销事件；同一项首次独立只计一次（按时间、ID 定序，与写入顺序无关）。 */
    fun formalReviewCount() = effective().count { it.type == EventType.CARD_REVIEW }
    fun firstIndependentCorrect() = effective()
        .filter { it.firstIndependent && !it.helped && it.correct == true }
        .sortedWith(compareBy({ it.epochMillis }, { it.eventId }))
        .distinctBy { it.itemKey }.size
}
