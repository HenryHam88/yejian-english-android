package app.yejian.english.domain.srs

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.ln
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
) { val isNew get() = reps == 0 }

/** FSRS-5 本地调度（默认权重），默认 90% 目标保留率，可调。 */
class Fsrs(val desiredRetention: Double = 0.9, private val w: DoubleArray = DEFAULT_W, private val maxIntervalDays: Int = 36500) {
    init { require(desiredRetention in 0.7..0.99) }
    companion object {
        val DEFAULT_W = doubleArrayOf(0.40255, 1.18385, 3.173, 15.69105, 7.1949, 0.5345, 1.4604, 0.0046, 1.54575, 0.1192, 1.01925,
            1.9395, 0.11, 0.29605, 2.2698, 0.2315, 2.9898, 0.51655, 0.6621)
        private const val DECAY = -0.5
        private val FACTOR = 0.9.pow(1 / DECAY) - 1
        const val DAY = 86_400_000L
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

    fun review(st: SrsState, r: Rating, now: Long): SrsState {
        val (s, d) = if (st.isNew) initS(r) to initD(r) else {
            val elapsed = max(0.0, (now - (st.lastReview ?: now)).toDouble() / DAY)
            val rr = retrievability(elapsed, st.stability)
            val nd = nextD(st.difficulty, r)
            (if (r == Rating.AGAIN) forgetS(st.difficulty, st.stability, rr) else recallS(st.difficulty, st.stability, rr, r)) to nd
        }
        val days = if (r == Rating.AGAIN) 0 else intervalDays(s)
        val due = if (r == Rating.AGAIN) now + 10 * 60_000L else now + days * DAY
        return SrsState(s, d, st.reps + 1, st.lapses + if (r == Rating.AGAIN && !st.isNew) 1 else 0, now, due)
    }
    fun preview(st: SrsState, now: Long) = Rating.entries.associateWith { review(st, it, now) }
}

/** 一次评分可撤销：保存前一状态快照。 */
data class ReviewRecord(val cardId: String, val before: SrsState, val after: SrsState, val rating: Rating, val at: Long)

enum class QueueKind { DUE_TODAY, ARTICLE_NEW, ARTICLE_DUE, FREE_PRACTICE }

class ReviewScheduler(var fsrs: Fsrs = Fsrs()) {
    val states = HashMap<String, SrsState>()
    companion object { const val UNDO_LIMIT = 100 }
    private val history = ArrayDeque<ReviewRecord>()

    fun state(id: String) = states[id] ?: SrsState()

    /** 自由练习不改排期：直接返回 null。 */
    fun rate(cardId: String, r: Rating, now: Long, kind: QueueKind): ReviewRecord? {
        if (kind == QueueKind.FREE_PRACTICE) return null
        val before = state(cardId)
        val after = fsrs.review(before, r, now)
        return ReviewRecord(cardId, before, after, r, now).also { commit(it) }
    }
    internal fun commit(rec: ReviewRecord): ReviewRecord? {
        states[rec.cardId] = rec.after
        history.addLast(rec)
        return if (history.size > UNDO_LIMIT) history.removeFirst() else null
    }
    fun reset() { history.clear(); states.clear() }
    internal fun canUndo(expected: ReviewRecord) =
        history.lastOrNull() === expected && states[expected.cardId] == expected.after
    fun undoIfCurrent(expected: ReviewRecord): Boolean {
        if (!canUndo(expected)) return false
        return undoLast() != null
    }
    fun undoLast(): ReviewRecord? { val rec = history.removeLastOrNull() ?: return null; states[rec.cardId] = rec.before; return rec }

    // 日计划可提前显示当天的长间隔复习，短时重学必须等到计时结束。
    private fun dueForReview(id: String, now: Long, endOfDay: Long): Boolean {
        val s = state(id)
        val due = s.due ?: return false
        if (s.isNew) return false
        val short = s.lastReview?.let { due - it < 86_400_000L } == true
        return due <= (if (short) now else endOfDay)
    }

    /** 队列：今天到期 / 本文新卡 / 本文到期 / 自由练习。 */
    fun queue(kind: QueueKind, cardIds: Collection<String>, articleCardIds: Set<String>, now: Long, endOfDay: Long): List<String> = when (kind) {
        QueueKind.DUE_TODAY -> cardIds.filter { dueForReview(it,now,endOfDay) }.sortedBy { state(it).due }
        QueueKind.ARTICLE_NEW -> cardIds.filter { it in articleCardIds && state(it).isNew }
        QueueKind.ARTICLE_DUE -> cardIds.filter { it in articleCardIds && !state(it).isNew && (state(it).due ?: 0) <= endOfDay }
        QueueKind.FREE_PRACTICE -> cardIds.filter { it in articleCardIds }
    }
}
