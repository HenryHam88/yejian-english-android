package app.yejian.english.domain.srs

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class Rating(val v: Int, val zh: String) { AGAIN(1, "重来"), HARD(2, "困难"), GOOD(3, "良好"), EASY(4, "简单") }

@Serializable
data class SrsState(
    val stability: Double = 0.0,
    val difficulty: Double = 0.0,
    val reps: Int = 0,
    val lapses: Int = 0,
    val lastReview: Long? = null,
    val due: Long? = null,
    /** 同日重学步进：0=不在重学中，1/2=AGAIN 后的短间隔步（中33）。旧数据缺失默认 0。 */
    val step: Int = 0,
) {
    val isNew get() = reps == 0

    /**
     * 损坏状态校验修复：NaN/负数/越界/时间倒挂一律夹回合法范围，绝不让坏状态把调度算崩或卡死在短间隔。
     * 新卡（reps=0）归一为全零；已学卡 stability 至少 0.1、difficulty 夹 1..10、lapses 不超过 reps。
     */
    fun sanitized(now: Long): SrsState {
        if (reps <= 0) return SrsState()
        val s = stability.takeIf { it.isFinite() }?.coerceIn(0.1, 36500.0) ?: 0.1
        val d = difficulty.takeIf { it.isFinite() && it > 0 }?.coerceIn(1.0, 10.0) ?: 5.0
        val last = lastReview?.coerceAtMost(now)
        val dueFixed = due?.takeIf { it > 0 } ?: last?.plus(Fsrs.DAY) ?: now
        return copy(stability = s, difficulty = d, lapses = lapses.coerceIn(0, reps), lastReview = last, due = dueFixed, step = step.coerceIn(0, 2))
    }
}

/** FSRS-5 本地调度（默认权重），默认 90% 目标保留率，可调。含同日复习（短间隔重学步进 + 短期稳定性公式 w17/w18）。 */
class Fsrs(val desiredRetention: Double = 0.9, private val w: DoubleArray = DEFAULT_W, private val maxIntervalDays: Int = 36500) {
    init { require(desiredRetention in 0.7..0.99) }
    companion object {
        val DEFAULT_W = doubleArrayOf(0.40255, 1.18385, 3.173, 15.69105, 7.1949, 0.5345, 1.4604, 0.0046, 1.54575, 0.1192, 1.01925,
            1.9395, 0.11, 0.29605, 2.2698, 0.2315, 2.9898, 0.51655, 0.6621)
        private const val DECAY = -0.5
        private val FACTOR = 0.9.pow(1 / DECAY) - 1
        const val DAY = 86_400_000L
        /** AGAIN 后重学步间隔（分钟）：第 1 步 1 分钟，第 2 步起 10 分钟。 */
        val RELEARN_STEP_MINUTES = listOf(1L, 10L)
    }

    fun retrievability(elapsedDays: Double, s: Double) = (1 + FACTOR * elapsedDays / s).pow(DECAY)
    fun intervalDays(s: Double): Int = min(maxIntervalDays, max(1, (s / FACTOR * (desiredRetention.pow(1 / DECAY) - 1)).roundToInt()))
    private fun initS(r: Rating) = max(w[r.v - 1], 0.1)
    private fun initD(r: Rating) = clampD(w[4] - exp(w[5] * (r.v - 1)) + 1)
    private fun clampD(d: Double) = min(max(d, 1.0), 10.0)
    private fun nextD(d: Double, r: Rating): Double {
        val delta = -w[6] * (r.v - 3)
        val dp = d + delta * (10 - d) / 9
        return clampD(w[7] * initD(Rating.EASY) + (1 - w[7]) * dp)
    }
    private fun recallS(d: Double, s: Double, rr: Double, r: Rating): Double {
        val hard = if (r == Rating.HARD) w[15] else 1.0
        val easy = if (r == Rating.EASY) w[16] else 1.0
        return s * (1 + exp(w[8]) * (11 - d) * s.pow(-w[9]) * (exp((1 - rr) * w[10]) - 1) * hard * easy)
    }
    private fun forgetS(d: Double, s: Double, rr: Double) = min(s, w[11] * d.pow(-w[12]) * ((s + 1).pow(w[13]) - 1) * exp((1 - rr) * w[14]))

    /** FSRS-5 同日（短期）稳定性：S' = S·exp(w17·(r-3+w18))。GOOD/EASY 增长、AGAIN 收缩，不再困在原地。 */
    private fun shortTermS(s: Double, r: Rating): Double = max(0.1, s * exp(w[17] * (r.v - 3 + w[18])))

    fun review(raw: SrsState, r: Rating, now: Long): SrsState {
        val st = raw.sanitized(now)
        if (st.isNew) {
            val s = initS(r); val d = initD(r)
            return if (r == Rating.AGAIN)
                SrsState(s, d, 1, 0, now, now + RELEARN_STEP_MINUTES[0] * 60_000L, step = 1)
            else SrsState(s, d, 1, 0, now, now + intervalDays(s) * DAY, step = 0)
        }
        val elapsed = max(0.0, (now - (st.lastReview ?: now)).toDouble() / DAY)
        val sameDay = elapsed < 1.0
        val nd = nextD(st.difficulty, r)
        val s = when {
            sameDay -> shortTermS(st.stability, r)
            r == Rating.AGAIN -> forgetS(st.difficulty, st.stability, retrievability(elapsed, st.stability))
            else -> recallS(st.difficulty, st.stability, retrievability(elapsed, st.stability), r)
        }.coerceIn(0.1, 36500.0)
        val lapses = st.lapses + if (r == Rating.AGAIN && !sameDay) 1 else 0
        return when {
            r == Rating.AGAIN -> {
                val step = min(st.step + 1, RELEARN_STEP_MINUTES.size)
                SrsState(s, nd, st.reps + 1, lapses, now, now + RELEARN_STEP_MINUTES[step - 1] * 60_000L, step = step)
            }
            r == Rating.HARD && st.step > 0 ->
                SrsState(s, nd, st.reps + 1, lapses, now, now + RELEARN_STEP_MINUTES.last() * 60_000L, step = st.step)
            else -> SrsState(s, nd, st.reps + 1, lapses, now, now + intervalDays(s) * DAY, step = 0)
        }
    }
    fun preview(st: SrsState, now: Long) = Rating.entries.associateWith { review(st, it, now) }
}

/**
 * 一次评分可撤销：保存前一状态快照，并绑定本次评分的事件 ID（旧严重6）。
 * 调用方（AppState.rate，A 批）须先生成 eventId 传入 scheduler.rate，并用同一 ID 记录 LearningEvent；
 * 撤销时用 rec.eventId 作为 undoesEventId，逐级回退各自撤自己的事件，不再用全局 lastEventId。
 */
data class ReviewRecord(
    val cardId: String,
    val before: SrsState,
    val after: SrsState,
    val rating: Rating,
    val at: Long,
    val eventId: String = java.util.UUID.randomUUID().toString(),
)

enum class QueueKind { DUE_TODAY, ARTICLE_NEW, ARTICLE_DUE, FREE_PRACTICE }

class ReviewScheduler(var fsrs: Fsrs = Fsrs()) {
    val states = HashMap<String, SrsState>()
    private val history = ArrayDeque<ReviewRecord>()

    fun state(id: String): SrsState = (states[id] ?: SrsState()).let { if (it.isNew) it else it.sanitized(System.currentTimeMillis()) }

    /** 自由练习不改排期：直接返回 null。[eventId] 与学习事件同 ID 绑定（见 ReviewRecord）。 */
    fun rate(cardId: String, r: Rating, now: Long, kind: QueueKind, eventId: String = java.util.UUID.randomUUID().toString()): ReviewRecord? {
        if (kind == QueueKind.FREE_PRACTICE) return null
        val before = state(cardId).sanitized(now)
        val after = fsrs.review(before, r, now)
        states[cardId] = after
        return ReviewRecord(cardId, before, after, r, now, eventId).also { history.addLast(it) }
    }

    /** 逐级撤销：每次撤最近一次评分，返回的记录带它自己的 eventId。 */
    fun undoLast(): ReviewRecord? { val rec = history.removeLastOrNull() ?: return null; states[rec.cardId] = rec.before; return rec }
    val historySize: Int get() = history.size
    /** 全量重置（恢复后重载，中18）：清排期状态与撤销历史。 */
    fun clear() { states.clear(); history.clear() }

    /**
     * 队列：今天到期 / 本文新卡 / 本文到期 / 自由练习。
     * 到期队列同时看 now 与自然日末（endOfDay 由调用方按本地时区算，见 StudyDay.endOfDayMillis）：
     * 已到点（due<=now）的排最前，今天稍后到点的随后；未来日期的卡不进队列。
     */
    fun queue(kind: QueueKind, cardIds: Collection<String>, articleCardIds: Set<String>, now: Long, endOfDay: Long): List<String> = when (kind) {
        QueueKind.DUE_TODAY -> cardIds.filter { val s = state(it); !s.isNew && (s.due ?: Long.MAX_VALUE) <= endOfDay }
            .sortedWith(compareBy({ (state(it).due ?: Long.MAX_VALUE) > now }, { state(it).due ?: Long.MAX_VALUE }))
        QueueKind.ARTICLE_NEW -> cardIds.filter { it in articleCardIds && state(it).isNew }
        QueueKind.ARTICLE_DUE -> cardIds.filter { it in articleCardIds && !state(it).isNew && (state(it).due ?: Long.MAX_VALUE) <= endOfDay }
            .sortedWith(compareBy({ (state(it).due ?: Long.MAX_VALUE) > now }, { state(it).due ?: Long.MAX_VALUE }))
        QueueKind.FREE_PRACTICE -> cardIds.filter { it in articleCardIds }
    }

    /** 现在真正到点可复习的卡（due<=now），含 AGAIN 后短间隔到点的重学卡。 */
    fun dueNow(cardIds: Collection<String>, now: Long): List<String> =
        cardIds.filter { val s = state(it); !s.isNew && (s.due ?: Long.MAX_VALUE) <= now }.sortedBy { state(it).due }
}

/**
 * 一组复习的队列推进（中33）：AGAIN 的卡在本组内回队（排到队尾再见），不再快照冻结到下一组。
 * UI 批 StudyView 应以本队列推进，评分仍走 ReviewScheduler.rate。
 */
class StudyQueue(initial: List<String>) {
    private val queue = ArrayDeque(initial.distinct())
    private val doneStack = ArrayDeque<Pair<String, Rating>>()
    val remaining: Int get() = queue.size
    fun current(): String? = queue.firstOrNull()
    fun snapshot(): List<String> = queue.toList()

    /** 评完当前卡后推进；返回下一张（无则 null）。AGAIN 回队到队尾，组内只剩它时留在原地再评。 */
    fun advance(rating: Rating): String? {
        val cur = queue.removeFirstOrNull() ?: return null
        doneStack.addLast(cur to rating)
        if (rating == Rating.AGAIN) queue.addLast(cur)
        return queue.firstOrNull()
    }

    /** 撤销一次推进：把上一张放回队首（若它曾回队，先从队尾摘掉）。 */
    fun undoAdvance(): String? {
        val (id, rating) = doneStack.removeLastOrNull() ?: return null
        if (rating == Rating.AGAIN) queue.remove(id)
        queue.addFirst(id)
        return id
    }
}
