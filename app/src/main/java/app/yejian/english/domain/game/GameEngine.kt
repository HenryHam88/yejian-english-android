package app.yejian.english.domain.game

import kotlinx.serialization.Serializable
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 拼写游戏的核心引擎（纯 Kotlin，不依赖 Android，JVM 单测覆盖）。
 *
 * 流畅度约定（用户已认可）：
 * - 只按「经过的时间」推进：卡片位置 = 出生后经过的模拟时间 / 下落时长，和帧率无关（60 / 90 / 120Hz 都一样，掉一帧也不会跳）。
 * - 每帧不新建对象：卡片、粒子、加分飘字都在固定容量的对象池 / 数组里复用；step() 里没有任何分配。
 * - 输入只比对屏幕上的那几张卡：答案 → 卡槽 的哈希表。
 * - 分数只有一个来源 [score]：结算页显示的就是它（单测保证二者一致）。
 */
class GameEngine(
    val words: List<GameWord>,
    settings: GameSettings,
    seed: Long = 20261215L,
    /** 第 i 个词有没有已准备好的图（没有就只出中文卡）。只在出卡时调用。 */
    private val hasImage: (Int) -> Boolean = { false },
) {
    val s: GameSettings = settings.sanitized()

    enum class Outcome { CLEARED, FAILED, TIME_UP, QUIT }
    enum class CardState { FALLING, MATCHED, MISSED }

    class Card {
        var active = false; var word = -1; var kind = CardKind.ZH
        var spawnT = 0.0; var fall = 10f; var lane = 0
        var state = CardState.FALLING; var stateRealT = 0.0; var endProgress = 0f
        var hintFirst = false; var seq = 0L
        /** v1.0.21：花分买提示已经显示的字母数。 */
        var hintShown = 0
    }

    // ———— 布局（像素）：界面每次尺寸变化（例如键盘弹出）时调用 setViewport；位置都按进度算，所以尺寸变了卡片也不会跳 ————
    var width = 360f; private set
    var lineY = 560f; private set
    var topPad = 48f; private set
    var density = 1f; private set
    var lanes = 3; private set
    fun setViewport(widthPx: Float, lineYPx: Float, topPx: Float, densityPx: Float) {
        width = widthPx; lineY = lineYPx; topPad = topPx; density = densityPx
        val usable = width - 2 * MARGIN_DP * density
        lanes = floor(usable / ((ZH_W_DP + GAP_DP) * density)).toInt().coerceIn(1, 4)
    }
    fun cardW(c: Card): Float = (if (c.kind == CardKind.IMAGE) IMG_W_DP else ZH_W_DP) * density
    fun cardH(c: Card): Float = (if (c.kind == CardKind.IMAGE) IMG_H_DP else if (s.zhShowExample && hasExample[c.word]) ZH_EX_H_DP else ZH_H_DP) * density
    fun laneX(lane: Int): Float { val m = MARGIN_DP * density; val u = (width - 2 * m) / lanes; return m + u * (lane + 0.5f) }
    fun progress(c: Card): Float = if (c.state == CardState.FALLING) ((simT - c.spawnT) / c.fall).toFloat().coerceIn(0f, 1f) else c.endProgress
    fun cardTop(c: Card): Float { val h = cardH(c); return topPad + progress(c) * (lineY - topPad - h) }

    private val hasExample = BooleanArray(words.size) { s.zhShowExample && GameText.cloze(words[it].example, words[it].word) != null }

    // ———— 时间 ————
    /** 模拟时间（秒）：暂停、升关过场时不走。 */
    var simT = 0.0; private set
    /** 动效时间（秒）：暂停时不走，升关过场时照走。 */
    var realT = 0.0; private set
    var paused = false

    // ———— 分数与状态 ————
    var score = 0; private set
    var combo = 0; private set
    var maxCombo = 0; private set
    var lives = s.lives; private set
    var level = s.startLevel; private set
    var correctInLevel = 0; private set
    var correct = 0; private set
    var missed = 0; private set
    var wrongSubmits = 0; private set
    var hintsBought = 0; private set
    var outcome: Outcome? = null; private set
    var endRealT = 0.0; private set
    val finished: Boolean get() = outcome != null

    // ———— 对象池 ————
    val cards = Array(MAX_SLOTS) { Card() }
    private val answers = HashMap<String, Int>(32)
    private val queue = ArrayDeque<Int>(words.size + 8)
    private val repeatsLeft = IntArray(words.size) { s.repeatWrong }
    val wordCorrect = IntArray(words.size)
    val wordWrong = IntArray(words.size)
    private val mistakes = mutableMapOf<Int, Mistake>()
    private var nextSpawnAt = 0.0
    private var seqNo = 0L
    private var rng = if (seed == 0L) 0x9E3779B97F4A7C15uL.toLong() else seed

    // 粒子（结构数组，零分配）
    val pCount get() = pN
    private var pN = 0
    val px = FloatArray(MAX_PARTICLES); val py = FloatArray(MAX_PARTICLES); val pvx = FloatArray(MAX_PARTICLES); val pvy = FloatArray(MAX_PARTICLES)
    val prot = FloatArray(MAX_PARTICLES); val pvr = FloatArray(MAX_PARTICLES); val psize = FloatArray(MAX_PARTICLES); val plife = FloatArray(MAX_PARTICLES)
    val pborn = DoubleArray(MAX_PARTICLES); val pcolor = IntArray(MAX_PARTICLES); val psquare = BooleanArray(MAX_PARTICLES)
    /** 第 i 个粒子在当前时刻的位置（重力解析解，不逐帧积分）。 */
    fun particleAge(i: Int): Float = (realT - pborn[i]).toFloat()
    fun particleX(i: Int): Float = px[i] + pvx[i] * particleAge(i)
    fun particleY(i: Int): Float { val a = particleAge(i); return py[i] + pvy[i] * a + GRAVITY_DP * density * a * a }

    // 加分飘字
    val fActive = BooleanArray(MAX_FLOATS); val fx = FloatArray(MAX_FLOATS); val fy = FloatArray(MAX_FLOATS); val fborn = DoubleArray(MAX_FLOATS)
    val fValue = IntArray(MAX_FLOATS); val fGold = BooleanArray(MAX_FLOATS)

    // 动效触发时刻（realT；-1 表示没有）
    var wrongAt = -1.0; private set
    var lastPenalty = 0; private set
    var missAt = -1.0; private set
    var missX = 0f; private set
    var missTotalAtEvent = 0; private set
    var lifeLostAt = -1.0; private set
    var lifeLostIndex = -1; private set
    var comboAt = -1.0; private set
    var comboShown = 0; private set
    var levelUpAt = -1.0; private set
    var correctAt = -1.0; private set

    // 事件计数（界面据此放音效 / 震动，不需要回调对象）
    var evCorrect = 0; private set
    var evWrong = 0; private set
    var evMiss = 0; private set
    var evLevel = 0; private set

    val totalWords: Int get() = words.size
    val remainingInQueue: Int get() = queue.size
    val fallingCount: Int get() { var n = 0; for (c in cards) if (c.active && c.state == CardState.FALLING) n++; return n }

    init {
        require(words.isNotEmpty()) { "至少要有 1 个词" }
        order().forEach { queue.addLast(it) }
    }

    private fun nextRand(): Double { var x = rng; x = x xor (x shl 13); x = x xor (x ushr 7); x = x xor (x shl 17); rng = x
        return ((x ushr 11).toDouble() / (1L shl 53).toDouble()) }

    private fun order(): List<Int> {
        val idx = words.indices.toMutableList()
        return when (s.order) {
            WordOrder.LIST -> idx
            WordOrder.SHORT_FIRST -> idx.sortedWith(compareBy({ words[it].word.length }, { it }))
            WordOrder.NEW_FIRST -> { shuffle(idx); idx.sortedBy { if (words[it].isNew) 0 else 1 } }
            WordOrder.RANDOM -> { shuffle(idx); idx }
        }
    }
    private fun shuffle(l: MutableList<Int>) { for (i in l.size - 1 downTo 1) { val j = (nextRand() * (i + 1)).toInt().coerceIn(0, i); val t = l[i]; l[i] = l[j]; l[j] = t } }

    // ———— 难度 ————
    fun fallFor(lv: Int): Float = when {
        s.timer == TimerMode.PER_WORD -> s.perWordSec
        !s.accelerate -> s.fallSec
        else -> max(min(s.minFallSec, s.fallSec), s.fallSec * (1f - s.accelPct / 100f).pow(lv - 1))
    }
    fun spawnFor(lv: Int): Float = if (!s.accelerate) s.spawnSec else max(0.8f, s.spawnSec * (1f - s.accelPct / 100f).pow(lv - 1))
    private fun perLevel(): Int = when (s.levelRule) {
        LevelRule.FIXED -> ceil(words.size / s.fixedLevels.toDouble()).toInt().coerceAtLeast(1)
        else -> s.levelEvery
    }
    private fun canLevelUp(): Boolean = when (s.levelRule) {
        LevelRule.FIXED -> level < s.startLevel + s.fixedLevels - 1
        else -> true
    }
    val inLevelUp: Boolean get() = levelUpAt >= 0 && realT - levelUpAt < LEVEL_FREEZE
    val timeLeft: Double get() = if (s.timer == TimerMode.COUNTDOWN) max(0.0, s.countdownSec - simT) else Double.NaN

    // ———— 每帧推进 ————
    /** 推进 dt 秒（界面用相邻两帧的纳秒差）。一次最多推进 0.1 秒，避免切回前台时卡片瞬移。零分配。 */
    fun step(dtSec: Double) {
        if (paused) return
        val dt = dtSec.coerceIn(0.0, 0.1)
        realT += dt
        cullParticles(); cullFloats()
        for (c in cards) if (c.active && c.state != CardState.FALLING) {
            val age = realT - c.stateRealT
            if ((c.state == CardState.MATCHED && age > MATCH_ANIM) || (c.state == CardState.MISSED && age > MISS_ANIM)) c.active = false
        }
        if (outcome != null) return
        if (inLevelUp) return
        simT += dt
        if (s.timer == TimerMode.COUNTDOWN && simT >= s.countdownSec) { end(Outcome.TIME_UP); return }
        // 碰线 = 漏掉（每张卡都一样算）
        for (i in cards.indices) { val c = cards[i]
            if (c.active && c.state == CardState.FALLING && simT - c.spawnT >= c.fall) { miss(i); if (outcome != null) return }
        }
        // 出卡
        if (fallingCount < s.maxOnScreen && (simT >= nextSpawnAt || fallingCount == 0)) trySpawn()
        if (s.levelRule != LevelRule.ENDLESS && queue.isEmpty() && fallingCount == 0) end(Outcome.CLEARED)
    }

    private fun trySpawn() {
        if (queue.isEmpty()) { if (s.levelRule == LevelRule.ENDLESS) refill() else return }
        // 同一个答案不能同时出两张（输入只能对上一张）
        var pick = -1; var qi = 0
        while (qi < queue.size) { val w = queue[qi]; if (!answers.containsKey(words[w].answer)) { pick = w; break }; qi++ }
        if (pick < 0) return
        val slot = cards.indexOfFirst { !it.active }; if (slot < 0) return
        val kind = if (s.imagePct > 0 && hasImage(pick) && (s.imagePct >= 100 || nextRand() * 100 < s.imagePct)) CardKind.IMAGE else CardKind.ZH
        val lane = chooseLane(kind) ; if (lane < 0) return
        queue.removeAt(qi)
        val c = cards[slot]
        c.active = true; c.word = pick; c.kind = kind; c.spawnT = simT; c.fall = fallFor(level); c.lane = lane
        c.state = CardState.FALLING; c.endProgress = 0f; c.hintFirst = s.hintFirst; c.hintShown = 0; c.seq = ++seqNo
        answers[words[pick].answer] = slot
        nextSpawnAt = simT + spawnFor(level)
    }
    private fun refill() { val idx = words.indices.toMutableList(); shuffle(idx); idx.forEach { queue.addLast(it) } }

    /** 选最空的一列：这一列最近出的卡已经往下走够一张卡的高度才能再出（避免重叠）。 */
    private fun chooseLane(kind: CardKind): Int {
        val needH = ((if (kind == CardKind.IMAGE) IMG_H_DP else ZH_EX_H_DP) + GAP_DP) * density
        var best = -1; var bestClear = -1f; val start = (nextRand() * lanes).toInt()
        for (k in 0 until lanes) { val lane = (start + k) % lanes
            var clear = Float.MAX_VALUE
            for (c in cards) if (c.active && c.state == CardState.FALLING && c.lane == lane) clear = min(clear, cardTop(c) - topPad)
            if (clear > bestClear) { bestClear = clear; best = lane }
        }
        return if (bestClear >= needH) best else -1
    }

    // ———— 输入 ————
    /**
     * 输入框内容变化时调用：和屏幕上任意一张卡的答案相同（忽略大小写和首尾空格）就自动消掉，返回 true（界面清空输入框）。
     */
    fun onInput(text: String): Boolean {
        if (outcome != null || paused) return false
        val k = GameText.norm(text); if (k.isEmpty()) return false
        val slot = answers[k] ?: return false
        match(slot); return true
    }
    /** 按了输入法的「输入 / 完成」：对上就消卡；谁都没对上 = 拼错，扣分 + 抖动。空输入不算。 */
    fun onSubmit(text: String): Boolean {
        if (outcome != null || paused) return false
        if (onInput(text)) return true
        if (GameText.norm(text).isEmpty()) return false
        wrongSubmits++; combo = 0
        val typed = GameText.norm(text).take(64)
        val target = spellingTarget(typed, answers.keys)
        val slot = target?.let { answers[it] }
        if (slot != null) {
            val index = cards[slot].word
            val previous = mistakes[index] ?: Mistake()
            mistakes[index] = Mistake(typed, previous.count + 1)
            wordWrong[index]++
        }
        val pen = min(score, s.penaltyWrong); score -= pen; lastPenalty = pen
        wrongAt = realT; evWrong++
        return false
    }

    private fun match(slot: Int) {
        val c = cards[slot]; val p = progress(c)
        answers.remove(words[c.word].answer)
        c.state = CardState.MATCHED; c.stateRealT = realT; c.endProgress = p
        combo++; maxCombo = max(maxCombo, combo); correct++; correctInLevel++; wordCorrect[c.word]++
        val w = words[c.word].word.count { it.isLetter() }
        var pts = s.pointsCorrect + 2 * w + ((1f - p) * 10f).roundToInt()
        if (s.comboBonus && combo >= 2) pts += min(combo, 10) * 2
        score += pts
        val cx = laneX(c.lane); val top = cardTop(c)
        addFloat(cx, top, pts, combo >= 3)
        burst(cx, top, cardW(c), cardH(c), c.kind)
        correctAt = realT; evCorrect++
        if (combo >= 3 && (combo == 3 || combo == 5 || combo % 10 == 0)) { comboAt = realT; comboShown = combo }
        if (correctInLevel >= perLevel() && canLevelUp() && !(s.levelRule != LevelRule.ENDLESS && queue.isEmpty() && fallingCount == 0)) {
            level++; correctInLevel = 0; levelUpAt = realT; evLevel++
        }
        if (s.levelRule != LevelRule.ENDLESS && queue.isEmpty() && fallingCount == 0) end(Outcome.CLEARED)
    }

    private fun miss(slot: Int) {
        val c = cards[slot]
        answers.remove(words[c.word].answer)
        c.state = CardState.MISSED; c.stateRealT = realT; c.endProgress = 1f
        missed++; combo = 0; wordWrong[c.word]++
        missAt = realT; missX = laneX(c.lane) + cardW(c) / 2; missTotalAtEvent = missed; evMiss++
        if (repeatsLeft[c.word] > 0) { repeatsLeft[c.word]--; queue.addLast(c.word) }
        if (!s.noLose && !s.infiniteLives) { lives--; lifeLostAt = realT; lifeLostIndex = lives
            if (lives <= 0) { lives = 0; end(Outcome.FAILED) } }
    }

    enum class HintResult { OK, OFF, SCORE, NO_CARD, MAX }
    /** 这张卡现在显示了几个字母（「提示首字母」算 1 个）。 */
    fun revealedOf(c: Card): Int = maxOf(c.hintShown, if (c.hintFirst) 1 else 0)
    /** 最多显示到倒数第二个字母。 */
    fun maxReveal(c: Card): Int = (GameText.letterCount(words[c.word].word) - 1).coerceAtLeast(0)
    fun mostUrgentCard(): Card? { var best: Card? = null
        for (c in cards) if (c.active && c.state == CardState.FALLING && (best == null || progress(c) > progress(best))) best = c
        return best }

    /**
     * v1.0.21 花分换提示：离红线最近的卡再多显示一个字母（d → di → dif …），最多到倒数第二个字母；每按一次扣 buyHintCost。
     * 用不了时返回原因，界面给出提示。
     */
    fun buyHintResult(): HintResult {
        if (!s.buyHint || outcome != null || paused) return HintResult.OFF
        val b = mostUrgentCard() ?: return HintResult.NO_CARD
        if (revealedOf(b) >= maxReveal(b)) return HintResult.MAX
        if (score < s.buyHintCost) return HintResult.SCORE
        b.hintShown = revealedOf(b) + 1; b.hintFirst = true; score -= s.buyHintCost; hintsBought++
        return HintResult.OK
    }
    fun buyHint(): Boolean = buyHintResult() == HintResult.OK

    // ———— v1.0.21 读音：朗读时短暂高亮被读的那张卡 ————
    var spokenSeq = -1L; private set
    var spokenAt = -1.0; private set
    fun markSpoken(c: Card) { spokenSeq = c.seq; spokenAt = realT }
    fun spokenGlow(c: Card): Float { if (spokenSeq < 0 || c.seq != spokenSeq) return 0f; val t = (realT - spokenAt).toFloat(); return if (t < 0f || t > SPEAK_HIGHLIGHT_S) 0f else 1f - t / SPEAK_HIGHLIGHT_S * 0.3f }

    /** 离红线最近的卡（读音提示用）。 */
    fun mostUrgent(): GameWord? { var best: Card? = null
        for (c in cards) if (c.active && c.state == CardState.FALLING && (best == null || progress(c) > progress(best))) best = c
        return best?.let { words[it.word] } }

    /** 主动结束（无尽模式 / 中途结束）。 */
    fun quit() { if (outcome == null) end(Outcome.QUIT) }
    private fun end(o: Outcome) { outcome = o; endRealT = realT }

    // ———— 粒子 / 飘字（固定容量、交换删除） ————
    /** 只给性能测试用：在屏幕中间连放 times 次爆裂（每次 BURST 个粒子，总数不超过池子容量）。 */
    internal fun burstForTest(times: Int) { repeat(times) { burst(width / 2, topPad, ZH_W_DP * density, ZH_H_DP * density, CardKind.ZH) } }

    private fun burst(cx: Float, top: Float, w: Float, h: Float, kind: CardKind) {
        val n = min(BURST, MAX_PARTICLES - pN); val d = density
        for (k in 0 until n) { val i = pN++
            val x = cx - w / 2 + nextRand().toFloat() * w; val y = top + nextRand().toFloat() * h
            val ang = kotlin.math.atan2(y - (top + h / 2), x - cx) + (nextRand().toFloat() - 0.5f) * 0.8f
            val sp = (60f + nextRand().toFloat() * 190f) * d
            px[i] = x; py[i] = y; pvx[i] = kotlin.math.cos(ang) * sp; pvy[i] = kotlin.math.sin(ang) * sp - 50f * d
            prot[i] = nextRand().toFloat() * 6.28f; pvr[i] = (nextRand().toFloat() - 0.5f) * 14f
            psize[i] = (2.5f + nextRand().toFloat() * 5f) * d; plife[i] = 0.55f + nextRand().toFloat() * 0.45f
            pborn[i] = realT + BURST_DELAY; pcolor[i] = (nextRand() * 6).toInt().coerceIn(0, 5) + if (kind == CardKind.IMAGE) 6 else 0
            psquare[i] = nextRand() > 0.4
        }
    }
    private fun cullParticles() { var i = 0
        while (i < pN) { if (realT - pborn[i] > plife[i]) { val last = --pN
            if (i != last) { px[i] = px[last]; py[i] = py[last]; pvx[i] = pvx[last]; pvy[i] = pvy[last]; prot[i] = prot[last]; pvr[i] = pvr[last]
                psize[i] = psize[last]; plife[i] = plife[last]; pborn[i] = pborn[last]; pcolor[i] = pcolor[last]; psquare[i] = psquare[last] }
        } else i++ } }
    private fun addFloat(x: Float, y: Float, v: Int, gold: Boolean) {
        var slot = fActive.indexOfFirst { !it }; if (slot < 0) { slot = 0; for (i in 1 until MAX_FLOATS) if (fborn[i] < fborn[slot]) slot = i }
        fActive[slot] = true; fx[slot] = x; fy[slot] = y; fborn[slot] = realT; fValue[slot] = v; fGold[slot] = gold
    }
    private fun cullFloats() { for (i in 0 until MAX_FLOATS) if (fActive[i] && realT - fborn[i] > FLOAT_LIFE) fActive[i] = false }

    // ———— 结果 ————
    val accuracy: Float get() { val n = correct + missed + wrongSubmits; return if (n == 0) 0f else correct.toFloat() / n }
    fun stars(): Int = GameRules.stars(outcome == Outcome.CLEARED, accuracy)
    fun wrongWordIdx(): List<Int> = words.indices.filter { wordWrong[it] > 0 }
    fun result(durationMs: Long = (realT * 1000).toLong()): GameResult = GameResult(
        score = score, correct = correct, missed = missed, wrongSubmits = wrongSubmits, accuracy = accuracy, durationMs = durationMs,
        stars = stars(), cleared = outcome == Outcome.CLEARED, outcome = (outcome ?: Outcome.QUIT).name, maxCombo = maxCombo, level = level,
        mistakes = mistakes.mapKeys { words[it.key].key },
        timedOut = if (outcome == Outcome.TIME_UP) cards.filter { it.active && it.state == CardState.FALLING }.map { words[it.word].key } else emptyList(),
        wrongWords = wrongWordIdx().map { words[it] },
        perWord = words.indices.filter { wordCorrect[it] > 0 || wordWrong[it] > 0 }.map { WordOutcome(words[it].key, words[it].word, wordCorrect[it], wordWrong[it]) })

    // ———— 暂停存档（退出 App 也能「继续」） ————
    fun snapshot(meta: SessionMeta): GameSnapshot = GameSnapshot(
        meta = meta, words = words, settings = s, rng = rng, simT = simT, realT = realT, score = score, combo = combo, maxCombo = maxCombo, lives = lives,
        level = level, correctInLevel = correctInLevel, correct = correct, missed = missed, wrongSubmits = wrongSubmits, hintsBought = hintsBought,
        mistakes = mistakes.toMap(), queue = queue.toList(), repeatsLeft = repeatsLeft.toList(), wordCorrect = wordCorrect.toList(), wordWrong = wordWrong.toList(),
        nextSpawnIn = max(0.0, nextSpawnAt - simT), seq = seqNo,
        cards = cards.filter { it.active && it.state == CardState.FALLING }.sortedBy { it.seq }.map { CardSnap(it.word, it.kind.name, progress(it), it.fall, it.lane, it.hintFirst, it.hintShown) })

    companion object {
        const val MAX_SLOTS = 16
        const val SPEAK_HIGHLIGHT_S = 1.8f
        const val MAX_PARTICLES = 512
        const val MAX_FLOATS = 8
        const val BURST = 46
        const val BURST_DELAY = 0.10
        const val MATCH_ANIM = 0.16
        const val MISS_ANIM = 0.45
        const val FLOAT_LIFE = 1.1
        const val LEVEL_FREEZE = 1.6
        const val GRAVITY_DP = 260f
        const val MARGIN_DP = 8f
        const val GAP_DP = 10f
        const val ZH_W_DP = 104f
        const val ZH_H_DP = 66f
        const val ZH_EX_H_DP = 86f
        const val IMG_W_DP = 96f
        const val IMG_H_DP = 116f

        /** 从存档恢复：卡片按存档时的进度继续往下落。 */
        fun restore(snap: GameSnapshot, hasImage: (Int) -> Boolean = { false }): GameEngine {
            val e = GameEngine(snap.words, snap.settings, 1L, hasImage)
            e.rng = snap.rng; e.simT = snap.simT; e.realT = snap.realT; e.score = snap.score; e.combo = snap.combo; e.maxCombo = snap.maxCombo
            e.lives = snap.lives; e.level = snap.level; e.correctInLevel = snap.correctInLevel; e.correct = snap.correct; e.missed = snap.missed
            e.wrongSubmits = snap.wrongSubmits; e.hintsBought = snap.hintsBought; e.seqNo = snap.seq
            e.queue.clear(); snap.queue.filter { it in snap.words.indices }.forEach { e.queue.addLast(it) }
            snap.repeatsLeft.forEachIndexed { i, v -> if (i < e.repeatsLeft.size) e.repeatsLeft[i] = v }
            snap.wordCorrect.forEachIndexed { i, v -> if (i < e.wordCorrect.size) e.wordCorrect[i] = v }
            e.mistakes.putAll(snap.mistakes)
            snap.wordWrong.forEachIndexed { i, v -> if (i < e.wordWrong.size) e.wordWrong[i] = v }
            e.nextSpawnAt = e.simT + snap.nextSpawnIn
            snap.cards.take(MAX_SLOTS).forEachIndexed { i, cs -> if (cs.word !in snap.words.indices) return@forEachIndexed
                val c = e.cards[i]; c.active = true; c.word = cs.word
                c.kind = if (cs.kind == CardKind.IMAGE.name && hasImage(cs.word)) CardKind.IMAGE else CardKind.ZH
                c.fall = cs.fall; c.spawnT = e.simT - cs.progress * cs.fall; c.lane = cs.lane; c.state = CardState.FALLING; c.hintFirst = cs.hintFirst; c.hintShown = cs.hintShown; c.seq = i.toLong()
                e.answers[snap.words[cs.word].answer] = i }
            return e
        }
    }
}

object GameRules {
    /** 星级：没通关 0 星；通关后正确率 ≥ 90% 三星、≥ 75% 两星、≥ 60% 一星，更低 0 星（不解锁下一关）。 */
    fun stars(cleared: Boolean, accuracy: Float): Int = when { !cleared -> 0; accuracy >= 0.9f -> 3; accuracy >= 0.75f -> 2; accuracy >= 0.6f -> 1; else -> 0 }
}

@Serializable data class WordOutcome(val key: String, val word: String, val correct: Int, val wrong: Int)

@Serializable
data class GameResult(
    val score: Int, val correct: Int, val missed: Int, val wrongSubmits: Int, val accuracy: Float, val durationMs: Long,
    val stars: Int, val cleared: Boolean, val outcome: String, val maxCombo: Int, val level: Int,
    val wrongWords: List<GameWord>, val perWord: List<WordOutcome>,
    val mistakes: Map<String, Mistake> = emptyMap(), val timedOut: List<String> = emptyList(),
)

/** 这一局是怎么开的（用来「继续」「重新开始」「下一关」）。 */
@Serializable
data class SessionMeta(val mode: String = MODE_FREE, val title: String = "自由模式", val listId: String? = null, val levelIndex: Int = 0,
                       val startedAt: Long = 0, val batchCursor: Int = 0) {
    companion object { const val MODE_FREE = "free"; const val MODE_CAMPAIGN = "campaign"; const val MODE_WRONG = "wrong" }
}

@Serializable data class CardSnap(val word: Int, val kind: String, val progress: Float, val fall: Float, val lane: Int, val hintFirst: Boolean = false, val hintShown: Int = 0)

@Serializable
data class GameSnapshot(
    val meta: SessionMeta, val words: List<GameWord>, val settings: GameSettings, val rng: Long, val simT: Double, val realT: Double,
    val score: Int, val combo: Int, val maxCombo: Int, val lives: Int, val level: Int, val correctInLevel: Int,
    val correct: Int, val missed: Int, val wrongSubmits: Int, val hintsBought: Int = 0,
    val queue: List<Int>, val repeatsLeft: List<Int>, val wordCorrect: List<Int>, val wordWrong: List<Int>,
    val nextSpawnIn: Double, val seq: Long = 0, val cards: List<CardSnap>, val mistakes: Map<Int, Mistake> = emptyMap(),
)
