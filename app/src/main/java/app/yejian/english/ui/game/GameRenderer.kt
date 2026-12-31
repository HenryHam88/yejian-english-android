package app.yejian.english.ui.game

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import app.yejian.english.domain.game.CardKind
import app.yejian.english.domain.game.GameEngine
import app.yejian.english.domain.game.GameText
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * 游戏配色（v1.0.23）：与地基 token（LightYejian / DarkYejian）同值——暖米白纸面、奶油卡、深鼠尾草绿、金/陶土点缀；深色为暖炭。
 * 构造签名保持 (dark) 不变（GameHub 与测试仍按此调用）；字段名保持不变，新增字段只供本文件绘制使用。
 */
class GamePalette(val dark: Boolean) {
    val bg = if (dark) 0xFF211D18.toInt() else 0xFFEDE6DA.toInt()
    val bgAlt = if (dark) 0xFF2A251F.toInt() else 0xFFE6DCC9.toInt()
    val card = if (dark) 0xFF322C24.toInt() else 0xFFFBF8F1.toInt()
    val raised = if (dark) 0xFF3D372C.toInt() else 0xFFFFFDF8.toInt()
    val border = if (dark) 0xFF4A4236.toInt() else 0xFFDDD2BE.toInt()
    val text = if (dark) 0xFFF2EBDD.toInt() else 0xFF22261F.toInt()
    val mut = if (dark) 0xFFBCAE99.toInt() else 0xFF6E6759.toInt()
    val mut2 = if (dark) 0xFF8D7F6B.toInt() else 0xFF9A8F7A.toInt()
    /** 已揭示字母 / 强调文字：浅色深鼠尾草绿，深色用 heroMuted 保对比。 */
    val soft = if (dark) 0xFFB9C8B8.toInt() else 0xFF2E4238.toInt()
    val hero = if (dark) 0xFF2C4034.toInt() else 0xFF2E4238.toInt()
    val sage = if (dark) 0xFF8FAE99.toInt() else 0xFF5F7A68.toInt()
    val clay = if (dark) 0xFFCE9268.toInt() else 0xFFB97A56.toInt()
    val warn = if (dark) 0xFFE09A7E.toInt() else 0xFFB4553A.toInt()
    val red = if (dark) 0xFFF08A76.toInt() else 0xFFB23A2E.toInt()
    val lineIdle = if (dark) 0xFF9A5A4A.toInt() else 0xFFD8A08A.toInt()
    val lineLabel = if (dark) 0xFFCE9268.toInt() else 0xFFA96A52.toInt()
    val gold = if (dark) 0xFFD9B45F.toInt() else 0xFFC9A24B.toInt()
    /** 金色飘字 / 连击横幅文字：在奶油底上够深、暖炭底上够亮。 */
    val bannerText = if (dark) 0xFFE8C87E.toInt() else 0xFF96681F.toInt()
    val bannerBg = if (dark) 0xFF4E4330.toInt() else 0xFFF3E7C8.toInt()
    val goldSoft = if (dark) 0xFF4E4330.toInt() else 0xFFF3E7C8.toInt()
    val sageSoft = if (dark) 0xFF39473C.toInt() else 0xFFDCE5D8.toInt()
    val roseSoft = if (dark) 0xFF4E3833.toInt() else 0xFFF2DDD6.toInt()
    val missBg = if (dark) 0xEB4E3833.toInt() else 0xF5F2DDD6.toInt()
    val missText = if (dark) 0xFFF0A89C.toInt() else 0xFFA8432F.toInt()
    val heartEmpty = if (dark) 0xFF554A3C.toInt() else 0xFFD8CDB8.toInt()
    val shadow = if (dark) 0x73000000 else 0x2B6B5638
    val inputBg = if (dark) 0xFF3D372C.toInt() else 0xFFFFFDF8.toInt()
    val inputBorder = if (dark) 0xFF4A4236.toInt() else 0xFFDDD2BE.toInt()
    val inputBgWrong = if (dark) 0xFF4E3833.toInt() else 0xFFF2DDD6.toInt()
    /** 粒子：0–5 中文卡碎片，6–11 图片卡碎片（金 / 鼠尾草 / 陶土 / 梅 / 石板蓝）。 */
    val particles = if (dark) intArrayOf(0xFFD9B45F.toInt(), 0xFF8FAE99.toInt(), 0xFFCE9268.toInt(), 0xFFB9C8B8.toInt(), 0xFF9A87AB.toInt(), 0xFFE8C87E.toInt(),
        0xFFD9B45F.toInt(), 0xFFF08A76.toInt(), 0xFF8FAE99.toInt(), 0xFFCE9268.toInt(), 0xFF84A3B5.toInt(), 0xFFF2EBDD.toInt())
        else intArrayOf(0xFFC9A24B.toInt(), 0xFF5F7A68.toInt(), 0xFFB97A56.toInt(), 0xFF2E4238.toInt(), 0xFF7D6A8A.toInt(), 0xFFD9B45F.toInt(),
        0xFFC9A24B.toInt(), 0xFFB4553A.toInt(), 0xFF5F7A68.toInt(), 0xFFA9744F.toInt(), 0xFF5E7A8C.toInt(), 0xFFB97A56.toInt())
}

object Ease {
    fun clamp(v: Float, a: Float = 0f, b: Float = 1f) = if (v < a) a else if (v > b) b else v
    fun out(t: Float): Float = 1f - (1f - clamp(t)).pow(3)
    fun outBack(t: Float): Float { val x = clamp(t); val c1 = 1.70158f; val c3 = c1 + 1f; return 1f + c3 * (x - 1f).pow(3) + c1 * (x - 1f).pow(2) }
    fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    fun mix(a: Int, b: Int, t: Float): Int { val k = clamp(t)
        fun ch(s: Int) = (((a shr s) and 0xFF) + ((((b shr s) and 0xFF) - ((a shr s) and 0xFF)) * k)).toInt() and 0xFF
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0) }
    fun alpha(c: Int, a: Float): Int = (((c ushr 24) * clamp(a)).toInt() shl 24) or (c and 0xFFFFFF)
}

/**
 * 整个游戏区一块画布：每帧统一画所有卡片 / 粒子 / 飘字 / 红线 / 连击 / 升关过场。
 * 零分配：画笔、路径、矩形、数字缓冲都复用；每个词的文字（截断后的释义、字母提示）第一次出现时算一次后缓存。
 */
class GameRenderer(private val e: GameEngine, val pal: GamePalette, private val d: Float, private val sp: Float, private val images: Array<Bitmap?>) {
    private val n = e.words.size
    private val zhText = arrayOfNulls<String>(n); private val posText = arrayOfNulls<String>(n)
    private val hintText = arrayOfNulls<String>(n); private val hintFirstText = arrayOfNulls<String>(n); private val clozeText = arrayOfNulls<String>(n)
    // v1.0.21：显示 k 个字母的提示文字（按词缓存）
    private val hintN = Array(n) { HashMap<Int, String>() }
    private val hintSize = FloatArray(n)
    /** 释义排版：一行放不下时先缩小字号（最低 13sp），再放不下就排两行（词性挪到右上角），最后才省略。 */
    private val zhSize = FloatArray(n) { 19f * sp }
    private val zhLine2 = arrayOfNulls<String>(n)
    private val zhPosCorner = BooleanArray(n)

    private val sans = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private val serif = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
    private val serifBold = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; pathEffect = DashPathEffect(floatArrayOf(7 * d, 5 * d), 0f) }
    private val dangerPaint = Paint()
    private var dangerFor = -1f
    var photoBackground = false
    private val bgPaint = Paint()
    private var bgFor = -1f
    private val r = RectF(); private val dst = RectF(); private val clip = Path()
    private val heart = Path().apply { // 单位大小的心形（原型 heartPath，s = 1）
        moveTo(0f, 0.85f); cubicTo(-1.25f, 0.05f, -0.75f, -0.95f, 0f, -0.35f); cubicTo(0.75f, -0.95f, 1.25f, 0.05f, 0f, 0.85f); close() }
    private val star = Path().apply { for (i in 0 until 10) { val a = -PI / 2 + i * PI / 5; val rad = if (i % 2 == 1) 0.45f else 1f
        val x = (kotlin.math.cos(a) * rad).toFloat(); val y = (kotlin.math.sin(a) * rad).toFloat(); if (i == 0) moveTo(x, y) else lineTo(x, y) }; close() }
    private val buf = CharArray(24); private var bn = 0
    private var shownScore = 0f; private var lastT = 0.0
    private var levelLabel = ""; private var levelLabelFor = -1

    companion object { const val GLOW_R = 14f; const val CARD_GLOW_R = 18f }

    // ———— 布局（dp → px） ————
    val statsH = 44f * d
    fun lineY(h: Float) = h - 30f * d

    private fun num(v: Int): Int { bn = 0; var x = v; if (x < 0) { buf[bn++] = '-'; x = -x }
        val start = bn; do { buf[bn++] = ('0' + x % 10); x /= 10 } while (x > 0)
        var i = start; var j = bn - 1; while (i < j) { val t = buf[i]; buf[i] = buf[j]; buf[j] = t; i++; j-- }; return bn }
    private fun put(ch: Char) { buf[bn++] = ch }

    private fun ensureText(i: Int) {
        if (zhText[i] != null) return
        val w = e.words[i]
        tp.typeface = serif; tp.textSize = 11f * sp
        val pos = if (e.s.zhShowPos) shortPos(w.pos) else ""
        posText[i] = pos
        val posW = if (pos.isEmpty()) 0f else tp.measureText(pos) + 5f * d
        tp.typeface = sans; tp.textSize = 19f * sp
        layoutZh(i, GameText.displaySense(w.zh).ifBlank { w.zh.take(8) }, posW)
        hintText[i] = GameText.letterHint(w.word, false); hintFirstText[i] = GameText.letterHint(w.word, true)
        tp.typeface = serif; var s = 12f * sp; tp.textSize = s
        while (tp.measureText(hintText[i]) > (GameEngine.IMG_W_DP - 12f) * d && s > 7f * sp) { s -= 0.5f * sp; tp.textSize = s }
        hintSize[i] = s
        if (e.s.zhShowExample) GameText.cloze(w.example, w.word)?.let { c -> val k = c.indexOf("____")
            val from = max(0, k - 12); val to = min(c.length, k + 18)
            val win = (if (from > 0) "…" else "") + c.substring(from, to).trim() + (if (to < c.length) "…" else "")
            tp.textSize = 10f * sp; tp.typeface = serif; clozeText[i] = ellipsize(win, GameEngine.ZH_W_DP * d - 12f * d) }
    }
    private fun layoutZh(i: Int, text: String, posW: Float) {
        val cw = GameEngine.ZH_W_DP * d
        tp.typeface = sans
        val base = 19f * sp
        tp.textSize = base
        val oneW = cw - 16f * d - posW
        if (tp.measureText(text) <= oneW) { zhText[i] = text; zhSize[i] = base; return }
        var size = base
        val minOne = 13f * sp
        while (size > minOne) { size = max(minOne, size - 0.5f * sp); tp.textSize = size; if (tp.measureText(text) <= oneW) { zhText[i] = text; zhSize[i] = size; return } }
        // 两行：词性放到右上角，释义用卡片内宽
        val twoW = cw - 14f * d
        size = 15f * sp
        val minTwo = 11f * sp
        while (true) {
            tp.textSize = size
            val cut = splitTwo(text, twoW)
            if (cut != null) {
                zhText[i] = text.substring(0, cut); zhLine2[i] = text.substring(cut).trim()
                zhSize[i] = size; zhPosCorner[i] = true; return
            }
            if (size <= minTwo) break
            size = max(minTwo, size - 0.5f * sp)
        }
        tp.textSize = minTwo
        val k = balanceCut(text)
        zhText[i] = text.substring(0, k).trim()
        zhLine2[i] = ellipsize(text.substring(k).trim(), twoW)
        zhSize[i] = minTwo; zhPosCorner[i] = true
    }
    /** 省略号（... / … / ……）当作一个整体，不在中间断开。 */
    private fun isEllipsisChar(ch: Char) = ch == '.' || ch == '…' || ch == '⋯'
    private fun canBreak(text: String, k: Int): Boolean {
        if (k <= 0 || k >= text.length) return false
        return !(isEllipsisChar(text[k - 1]) && isEllipsisChar(text[k]))
    }
    /** 能在当前字号下把 text 分成两行且每行不超宽时，返回第二行起点；否则 null。尽量两行等宽。 */
    private fun splitTwo(text: String, maxW: Float): Int? {
        var best: Int? = null; var bestDiff = Float.MAX_VALUE
        for (k in 1 until text.length) {
            if (!canBreak(text, k)) continue
            val a = tp.measureText(text, 0, k); val b = tp.measureText(text, k, text.length)
            if (a <= maxW && b <= maxW) { val diff = kotlin.math.abs(a - b); if (diff < bestDiff) { bestDiff = diff; best = k } }
        }
        return best
    }
    private fun balanceCut(text: String): Int {
        var best = text.length / 2; var bestDiff = Float.MAX_VALUE
        for (k in 1 until text.length) {
            if (!canBreak(text, k)) continue
            val diff = kotlin.math.abs(tp.measureText(text, 0, k) - tp.measureText(text, k, text.length))
            if (diff < bestDiff) { bestDiff = diff; best = k }
        }
        return best
    }
    private fun ellipsize(s: String, maxW: Float): String { if (tp.measureText(s) <= maxW) return s
        var k = s.length; while (k > 1 && tp.measureText(s, 0, k) + tp.measureText("…") > maxW) k--; return s.substring(0, k) + "…" }
    private fun shortPos(p: String): String = p.trim().split(Regex("[\\s/&,，]+")).firstOrNull { it.isNotBlank() }?.let { if (it.endsWith(".")) it else "$it." }?.take(6).orEmpty()

    /** 开局前预热的帧数：这几帧里游戏时钟不走（见 GamePlayScreen），把所有文字、图形、图片先画一遍（几乎透明）。 */
    var warmFrames = 0
    /** 所有词的文字（截断、字母提示、例句）一次算好：不在卡片第一次出现的那一帧做 measureText 循环。 */
    fun prepareTexts() { for (i in 0 until n) ensureText(i) }

    /**
     * 预热：把这一局要用到的字形（中文释义、字母提示、数字、连击、漏掉、第 N 关…）、心形 / 星形路径、阴影、每张图片都画一次，
     * 透明度只有 2/255（画在正常帧上面，肉眼看不到）。字形进字形缓存、位图上传成纹理、阴影遮罩建好，正式开始后就不会在出卡 / 连击 / 漏词那一帧现做。
     */
    fun warmUp(c: Canvas, w: Float, h: Float) {
        prepareTexts()
        val wa = 2
        var y = statsH + 30f * d; val x0 = 12f * d
        for (i in 0 until n) {
            tp.typeface = sans; tp.textSize = 19f * sp; tp.color = pal.text; tp.alpha = wa; c.drawText(zhText[i]!!, x0, y, tp)
            tp.typeface = serif; tp.textSize = 11f * sp; tp.alpha = wa; if (posText[i]!!.isNotEmpty()) c.drawText(posText[i]!!, x0, y, tp)
            tp.textSize = hintSize[i]; tp.alpha = wa; c.drawText(hintText[i]!!, x0, y, tp); c.drawText(hintFirstText[i]!!, x0, y, tp)
            clozeText[i]?.let { tp.textSize = 10f * sp; tp.alpha = wa; c.drawText(it, x0, y, tp) }
            images.getOrNull(i)?.let { b -> dst.set(x0, y, x0 + 80f * d, y + 80f * d); bmpPaint.alpha = wa; c.drawBitmap(b, null, dst, bmpPaint) }
            y += 4f * d; if (y > h - 60f * d) y = statsH + 30f * d
        }
        bmpPaint.alpha = 255
        val glyphs = "+-×0123456789 分连击漏掉危险线第关下落加快继续加油不会输"
        for ((tf, size) in listOf(serifBold to 20f, serifBold to 16f, serifBold to 18f, serifBold to 12f, sans to 20f, sans to 14f, sans to 44f, Typeface.DEFAULT to 12f, Typeface.DEFAULT to 14f, Typeface.DEFAULT to 10f)) {
            tp.typeface = tf; tp.textSize = size * sp; tp.color = pal.text; tp.alpha = wa; c.drawText(glyphs, x0, h / 2, tp) }
        // 连击横幅 / 卡片阴影 / 光晕（固定半径，遮罩建一次就能复用）
        r.set(x0, h / 2, x0 + 120f * d, h / 2 + 42f * d)
        fill.color = pal.bannerBg; fill.alpha = wa; fill.setShadowLayer(26f * d, 0f, 0f, Ease.alpha(pal.gold, 0.01f)); c.drawRoundRect(r, 21f * d, 21f * d, fill); fill.clearShadowLayer()
        shadowPaint.color = pal.raised; shadowPaint.alpha = wa; shadowPaint.setShadowLayer(18f * d, 0f, 6f * d, Ease.alpha(pal.shadow, 0.01f)); c.drawRoundRect(r, 20f * d, 20f * d, shadowPaint)
        stroke.strokeWidth = 1.5f * d; stroke.color = Ease.alpha(pal.text, 0.01f); stroke.setShadowLayer(CARD_GLOW_R * d, 0f, 0f, Ease.alpha(pal.gold, 0.01f)); c.drawRoundRect(r, 20f * d, 20f * d, stroke); stroke.clearShadowLayer()
        linePaint.strokeWidth = 2f * d; linePaint.color = Ease.alpha(pal.red, 0.01f); linePaint.setShadowLayer(GLOW_R * d, 0f, 0f, Ease.alpha(pal.red, 0.01f)); c.drawLine(x0, h / 2, x0 + 40f * d, h / 2, linePaint); linePaint.clearShadowLayer()
        fill.color = pal.gold; fill.alpha = wa; c.save(); c.translate(x0, h / 2); c.scale(8f * d, 8f * d); c.drawPath(star, fill); c.drawPath(heart, fill); c.restore()
        fill.alpha = 255
    }

    fun draw(c: Canvas, w: Float, h: Float) {
        if (warmFrames > 0) { drawFrame(c, w, h); warmUp(c, w, h); warmFrames--; return }
        drawFrame(c, w, h)
    }

    private fun drawFrame(c: Canvas, w: Float, h: Float) {
        val ly = lineY(h)
        e.setViewport(w, ly, statsH + 8f * d, d)
        val t = e.realT
        val dt = (t - lastT).coerceIn(0.0, 0.1).toFloat(); lastT = t
        shownScore = if (dt <= 0f || kotlin.math.abs(e.score - shownScore) < 0.5f) e.score.toFloat() else shownScore + (e.score - shownScore) * min(1f, dt * 9f)
        if (bgFor != h) { bgFor = h; bgPaint.shader = LinearGradient(0f, 0f, 0f, h, pal.bg, pal.bgAlt, Shader.TileMode.CLAMP) }
        if (!photoBackground) c.drawRect(0f, 0f, w, h, bgPaint)
        drawDanger(c, w, ly)
        var near = 0f
        for (card in e.cards) if (card.active && card.state == GameEngine.CardState.FALLING) {
            val bottom = e.cardTop(card) + e.cardH(card); near = max(near, Ease.clamp((bottom - (ly - 90f * d)) / (90f * d))) }
        drawLine(c, w, ly, near, t)
        for (card in e.cards) if (card.active) drawCard(c, card, ly, t)
        drawParticles(c)
        drawFloats(c, ly, t)
        drawStats(c, w, t)
        drawCombo(c, w, t)
        drawLevelUp(c, w, h, t)
    }

    private fun drawDanger(c: Canvas, w: Float, ly: Float) {
        if (dangerFor != ly) { dangerFor = ly; dangerPaint.shader = LinearGradient(0f, ly - 70f * d, 0f, ly, Ease.alpha(pal.warn, 0f), Ease.alpha(pal.warn, if (pal.dark) 0.16f else 0.13f), Shader.TileMode.CLAMP) }
        c.drawRect(0f, ly - 70f * d, w, ly, dangerPaint)
    }

    private fun drawLine(c: Canvas, w: Float, ly: Float, near: Float, t: Double) {
        val flash = if (e.missAt >= 0) max(0f, 1f - ((t - e.missAt) / 0.7).toFloat()) else 0f
        val pulse = if (near > 0f) (0.5f + 0.5f * sin(t * PI * 2 * 2.2).toFloat()) else 0f
        val inten = max(near * pulse, flash)
        linePaint.strokeWidth = (2f + 1.5f * inten) * d
        linePaint.color = if (inten > 0.05f) Ease.mix(pal.lineIdle, pal.red, inten) else pal.lineIdle
        // v1.0.19：光晕半径固定（半径每帧变 = 每帧重新生成模糊遮罩，会掉帧），只改透明度
        if (inten > 0.05f) linePaint.setShadowLayer(GLOW_R * d, 0f, 0f, Ease.alpha(pal.red, 0.8f * inten)) else linePaint.clearShadowLayer()
        c.drawLine(10f * d, ly, w - 10f * d, ly, linePaint)
        tp.typeface = Typeface.DEFAULT; tp.textSize = 10f * sp; tp.color = if (inten > 0.3f) pal.red else pal.lineLabel
        val lw = tp.measureText("危险线")
        r.set(w - 12f * d - lw - 8f * d, ly + 4f * d, w - 4f * d, ly + 20f * d)
        fill.color = pal.roseSoft; fill.alpha = if (inten > 0.3f) 235 else 190; c.drawRoundRect(r, 8f * d, 8f * d, fill); fill.alpha = 255
        tp.textAlign = Paint.Align.RIGHT
        c.drawText("危险线", w - 12f * d, ly + 15.5f * d, tp); tp.textAlign = Paint.Align.LEFT
    }

    private fun drawCard(c: Canvas, card: GameEngine.Card, ly: Float, t: Double) {
        val i = card.word; ensureText(i)
        val cw = e.cardW(card); val ch = e.cardH(card); val cx = e.laneX(card.lane); var top = e.cardTop(card)
        var scale = 1f; var alpha = Ease.out(((e.simT - card.spawnT) / 0.35).toFloat()); var glow = 0f
        when (card.state) {
            GameEngine.CardState.MATCHED -> { val p = (t - card.stateRealT).toFloat(); if (p > 0.16f) return
                scale = 1f + 0.10f * Ease.out(p / 0.12f); glow = Ease.out(p / 0.12f); alpha = 1f; if (p > 0.10f) alpha *= 1f - (p - 0.10f) / 0.06f }
            GameEngine.CardState.MISSED -> { val p = ((t - card.stateRealT) / 0.45).toFloat(); if (p >= 1f) return; alpha = 1f - p; top += p * 14f * d }
            GameEngine.CardState.FALLING -> { val near = Ease.clamp((top + ch - (ly - 90f * d)) / (90f * d))
                if (near > 0f) glow = -near * (0.5f + 0.5f * sin(t * PI * 2 * 2.2).toFloat()) }
        }
        if (alpha <= 0f) return
        val a = (alpha * 255).toInt().coerceIn(0, 255)
        c.save()
        c.scale(scale, scale, cx, top + ch / 2)
        val x = cx - cw / 2; val rad = 20f * d
        r.set(x, top, x + cw, top + ch)
        shadowPaint.color = pal.raised; shadowPaint.alpha = a; shadowPaint.setShadowLayer(18f * d, 0f, 6f * d, Ease.alpha(pal.shadow, alpha))
        c.drawRoundRect(r, rad, rad, shadowPaint)
        if (glow > 0f) { stroke.strokeWidth = 1.5f * d; stroke.color = Ease.alpha(pal.gold, 0.85f * glow * alpha); stroke.setShadowLayer(CARD_GLOW_R * d, 0f, 0f, Ease.alpha(pal.gold, 0.6f * glow)); c.drawRoundRect(r, rad, rad, stroke); stroke.clearShadowLayer() }
        r.set(x + 0.5f * d, top + 0.5f * d, x + cw - 0.5f * d, top + ch - 0.5f * d)
        stroke.strokeWidth = if (glow < 0f) (1f - glow) * d else d
        stroke.color = if (glow < 0f) Ease.mix(pal.border, pal.red, -glow * 0.9f) else pal.border; stroke.alpha = a
        c.drawRoundRect(r, rad, rad, stroke)
        val shown = e.revealedOf(card)
        val spoken = e.spokenGlow(card)
        if (spoken > 0f) { stroke.strokeWidth = 2.5f * d; stroke.color = pal.sage; stroke.alpha = (a * spoken).toInt().coerceIn(0, 255); c.drawRoundRect(r, rad, rad, stroke); stroke.strokeWidth = d }
        val hint = if (!e.s.hintLetters && shown == 0) null else if (shown <= 0) hintText[i] else if (shown == 1) hintFirstText[i] else hintN[i].getOrPut(shown) { GameText.letterHint(e.words[i].word, shown) }
        // v1.0.21：刚点「读音」读的那张卡短暂加一圈高亮
        if (card.kind == CardKind.ZH) {
            val zh = zhText[i]!!; val pos = posText[i]!!
            val line2 = zhLine2[i]
            if (line2 == null) {
                tp.typeface = sans; tp.textSize = zhSize[i]; val zw = tp.measureText(zh)
                tp.typeface = serif; tp.textSize = 11f * sp; val pw = if (pos.isEmpty()) 0f else tp.measureText(pos) + 5f * d
                val sx = cx - (zw + pw) / 2
                tp.typeface = sans; tp.textSize = zhSize[i]; tp.color = pal.text; tp.alpha = a; c.drawText(zh, sx, top + 30f * d, tp)
                if (pos.isNotEmpty()) { tp.typeface = serifBold; tp.textSize = 11f * sp; tp.color = pal.clay; tp.alpha = a; c.drawText(pos, sx + zw + 5f * d, top + 29f * d, tp) }
            } else {
                tp.typeface = sans; tp.textSize = zhSize[i]; tp.color = pal.text; tp.alpha = a; tp.textAlign = Paint.Align.CENTER
                c.drawText(zh, cx, top + 20f * d, tp)
                c.drawText(line2, cx, top + 34.5f * d, tp)
                tp.textAlign = Paint.Align.LEFT
                if (pos.isNotEmpty() && zhPosCorner[i]) {
                    tp.typeface = serifBold; tp.textSize = 9f * sp; tp.color = pal.clay; tp.alpha = a; tp.textAlign = Paint.Align.RIGHT
                    c.drawText(pos, x + cw - 9f * d, top + 12f * d, tp)
                    tp.textAlign = Paint.Align.LEFT
                }
            }
            if (hint != null) { r.set(x + 10f * d, top + 38f * d, x + cw - 10f * d, top + 60f * d)
                fill.color = pal.sageSoft; fill.alpha = (a * 0.65f).toInt(); c.drawRoundRect(r, 11f * d, 11f * d, fill); fill.alpha = 255
                drawHint(c, hint, shown, cx, top + 53f * d, a, hintSize[i], cw - 28f * d) }
            clozeText[i]?.let { cl -> if (ch > GameEngine.ZH_H_DP * d + 1) { tp.typeface = serif; tp.textSize = 10f * sp; tp.color = pal.mut; tp.alpha = a; tp.textAlign = Paint.Align.CENTER
                c.drawText(cl, cx, top + 73f * d, tp); tp.textAlign = Paint.Align.LEFT } }
        } else {
            val isz = 80f * d; val ix = cx - isz / 2; val iy = top + 8f * d
            // v1.0.19：圆角已经在开局前烤进位图（GameImageCodec.bakeCard），这里不再 clipPath，只画一次位图
            val bmp = images.getOrNull(i)
            if (bmp != null) { dst.set(ix, iy, ix + isz, iy + isz); bmpPaint.alpha = a; c.drawBitmap(bmp, null, dst, bmpPaint) }
            else { r.set(ix, iy, ix + isz, iy + isz); fill.color = pal.sageSoft; fill.alpha = a; c.drawRoundRect(r, 15f * d, 15f * d, fill); fill.alpha = 255
                fill.color = pal.gold; fill.alpha = a; c.save(); c.translate(cx, iy + isz / 2); c.scale(13f * d, 13f * d); c.drawPath(star, fill); c.restore(); fill.alpha = 255 }
            // 书封式双内框：外金线 + 内奶油线（纯绘制，不改图片几何）
            r.set(ix - 3.5f * d, iy - 3.5f * d, ix + isz + 3.5f * d, iy + isz + 3.5f * d)
            stroke.strokeWidth = 1.2f * d; stroke.color = pal.gold; stroke.alpha = (a * 0.8f).toInt(); c.drawRoundRect(r, 17f * d, 17f * d, stroke)
            r.set(ix + 4f * d, iy + 4f * d, ix + isz - 4f * d, iy + isz - 4f * d)
            stroke.strokeWidth = d; stroke.color = pal.raised; stroke.alpha = (a * 0.55f).toInt(); c.drawRoundRect(r, 11f * d, 11f * d, stroke); stroke.alpha = 255
            if (hint != null) { r.set(x + 8f * d, top + 93f * d, x + cw - 8f * d, top + 111f * d)
                fill.color = pal.goldSoft; fill.alpha = (a * 0.85f).toInt(); c.drawRoundRect(r, 9f * d, 9f * d, fill); fill.alpha = 255
                drawHint(c, hint, shown, cx, top + 106f * d, a, hintSize[i], cw - 24f * d) }
        }
        c.restore()
    }

    /** 字母提示：已揭示部分深绿粗体、未揭示占位灰字，两段拼起来居中（只换绘制，提示内容与揭示数不变）。 */
    private fun drawHint(c: Canvas, hint: String, shown: Int, cx: Float, y: Float, a: Int, size: Float, maxW: Float) {
        var cut = 0
        if (shown > 0) { var seen = 0; var idx = 0
            while (idx < hint.length && seen < shown) { val ch = hint[idx]
                if (ch != ' ' && ch != '-' && ch != '\'' && ch != '_') { seen++; cut = idx + 1 }; idx++ } }
        val head = hint.substring(0, cut); val tail = hint.substring(cut)
        tp.textSize = size; tp.textAlign = Paint.Align.LEFT
        tp.typeface = serifBold; val hw = if (head.isEmpty()) 0f else tp.measureText(head)
        tp.typeface = serif; var tw = if (tail.isEmpty()) 0f else tp.measureText(tail)
        var hw2 = hw
        if (hw + tw > maxW && hw + tw > 0f) { tp.textSize = size * maxW / (hw + tw)
            tp.typeface = serifBold; hw2 = if (head.isEmpty()) 0f else tp.measureText(head)
            tp.typeface = serif; tw = if (tail.isEmpty()) 0f else tp.measureText(tail) }
        val x0 = cx - (hw2 + tw) / 2
        if (head.isNotEmpty()) { tp.typeface = serifBold; tp.color = pal.soft; tp.alpha = a; c.drawText(head, x0, y, tp) }
        if (tail.isNotEmpty()) { tp.typeface = serif; tp.color = pal.mut2; tp.alpha = a; c.drawText(tail, x0 + hw2, y, tp) }
    }

    private fun drawParticles(c: Canvas) {
        for (i in 0 until e.pCount) {
            val age = e.particleAge(i); if (age < 0f) continue
            val a = Ease.clamp(1f - age / e.plife[i]); if (a <= 0f) continue
            val x = e.particleX(i); val y = e.particleY(i)
            fill.color = pal.particles[e.pcolor[i]]; fill.alpha = (a * 255).toInt()
            val s = e.psize[i] * (0.6f + 0.4f * a)
            c.save(); c.translate(x, y); c.rotate((e.prot[i] + e.pvr[i] * age) * 57.29578f)
            if (e.psquare[i]) { c.scale(s / 2, s / 2); c.drawPath(star, fill) } else c.drawCircle(0f, 0f, s / 2, fill)
            c.restore()
        }
    }

    private fun drawFloats(c: Canvas, ly: Float, t: Double) {
        tp.typeface = serifBold; tp.textSize = 20f * sp; tp.textAlign = Paint.Align.CENTER
        for (k in 0 until GameEngine.MAX_FLOATS) { if (!e.fActive[k]) continue
            val dt = (t - e.fborn[k]).toFloat(); if (dt < 0f || dt > 1.1f) continue
            val y = max(e.fy[k] - 6f * d - Ease.out(dt / 1.1f) * 30f * d, e.topPad + 18f * d)
            val a = Ease.clamp(if (dt < 0.12f) dt / 0.12f else 1f - Ease.out((dt - 0.55f) / 0.55f))
            val sc = if (dt < 0.18f) Ease.lerp(0.6f, 1.12f, Ease.out(dt / 0.18f)) else Ease.lerp(1.12f, 1f, Ease.out((dt - 0.18f) / 0.15f))
            val len = num(e.fValue[k]); System.arraycopy(buf, 0, buf, 1, len); buf[0] = '+'; val total = len + 1
            c.save(); c.translate(e.fx[k], y); c.scale(sc, sc)
            tp.style = Paint.Style.STROKE; tp.strokeWidth = 5f * d; tp.strokeJoin = Paint.Join.ROUND; tp.color = Ease.alpha(pal.bg or (0xFF shl 24), 0.9f * a)
            c.drawText(buf, 0, total, 0f, 0f, tp)
            tp.style = Paint.Style.FILL; tp.color = if (e.fGold[k]) pal.gold else pal.bannerText; tp.alpha = (a * 255).toInt()
            c.drawText(buf, 0, total, 0f, 0f, tp); c.restore()
        }
        // 拼错扣分
        if (e.wrongAt >= 0 && e.lastPenalty > 0) { val dt = (t - e.wrongAt).toFloat(); if (dt in 0f..1.1f) {
            val a = Ease.clamp(if (dt < 0.1f) dt / 0.1f else 1f - Ease.out((dt - 0.5f) / 0.6f))
            val len = num(e.lastPenalty); System.arraycopy(buf, 0, buf, 1, len); buf[0] = '-'
            tp.textSize = 18f * sp; tp.color = pal.red; tp.alpha = (a * 255).toInt()
            c.drawText(buf, 0, len + 1, 40f * d, ly + 24f * d - Ease.out(dt / 1.1f) * 8f * d, tp) } }
        tp.textAlign = Paint.Align.LEFT
        // 漏掉 N
        if (e.missAt >= 0) { val dt = (t - e.missAt).toFloat(); if (dt in 0f..1.5f) {
            val a = Ease.clamp(if (dt < 0.12f) dt / 0.12f else 1f - Ease.out((dt - 0.9f) / 0.6f))
            bn = 0; "漏掉 ".forEach { put(it) }; val pre = bn; val len = num(e.missTotalAtEvent)
            System.arraycopy(buf, 0, buf, pre, len); for (q in 0 until pre) buf[q] = "漏掉 "[q]; val total = pre + len
            tp.typeface = sans; tp.textSize = 14f * sp; val tw = tp.measureText(buf, 0, total)
            val cx = min(e.missX + tw / 2 + 22f * d, e.width - tw / 2 - 14f * d); val cy = ly - 40f * d - Ease.out(dt / 1.5f) * 18f * d
            r.set(cx - tw / 2 - 12f * d, cy - 15f * d, cx + tw / 2 + 12f * d, cy + 11f * d)
            fill.color = pal.missBg; fill.alpha = (a * ((pal.missBg ushr 24) and 0xFF)).toInt(); c.drawRoundRect(r, 13f * d, 13f * d, fill)
            stroke.strokeWidth = d; stroke.color = Ease.alpha(pal.red, 0.7f * a); c.drawRoundRect(r, 13f * d, 13f * d, stroke)
            tp.color = pal.missText; tp.alpha = (a * 255).toInt(); tp.textAlign = Paint.Align.CENTER; c.drawText(buf, 0, total, cx, cy + 4.5f * d, tp); tp.textAlign = Paint.Align.LEFT } }
    }

    /** 顶栏奶油胶囊底（分数 / 连击 / 红心）：纯绘制，位置与文字不变。 */
    private fun statPill(c: Canvas, left: Float, right: Float) {
        r.set(left, 7f * d, right, 35f * d)
        fill.color = pal.card; fill.alpha = 235; c.drawRoundRect(r, 14f * d, 14f * d, fill); fill.alpha = 255
        stroke.strokeWidth = d; stroke.color = pal.border; stroke.alpha = 255; c.drawRoundRect(r, 14f * d, 14f * d, stroke)
    }

    private fun drawStats(c: Canvas, w: Float, t: Double) {
        val y = 26f * d
        // 分数胶囊
        tp.typeface = serifBold; tp.textSize = 16f * sp
        val len = num(shownScore.toInt()); val sw = tp.measureText(buf, 0, len)
        tp.typeface = Typeface.DEFAULT; tp.textSize = 12f * sp; val fenW = tp.measureText("分")
        statPill(c, 8f * d, 32f * d + sw + 4f * d + fenW + 10f * d)
        fill.color = pal.gold; fill.alpha = 255; c.save(); c.translate(18f * d, y - 5f * d); c.scale(8f * d, 8f * d); c.drawPath(star, fill); c.restore()
        tp.typeface = serifBold; tp.textSize = 16f * sp; tp.color = pal.text; tp.alpha = 255
        c.drawText(buf, 0, len, 32f * d, y, tp)
        tp.typeface = Typeface.DEFAULT; tp.textSize = 12f * sp; tp.color = pal.mut; c.drawText("分", 32f * d + sw + 4f * d, y - 0.5f * d, tp)
        // 连击胶囊
        val cx = w / 2 - 22f * d
        tp.typeface = serifBold; tp.textSize = 16f * sp
        val clen = num(e.combo); System.arraycopy(buf, 0, buf, 1, clen); buf[0] = '×'
        val comboW = tp.measureText(buf, 0, clen + 1)
        statPill(c, cx - 10f * d, cx + 32f * d + comboW + 10f * d)
        tp.typeface = Typeface.DEFAULT; tp.textSize = 12f * sp; tp.color = pal.mut; tp.alpha = 255
        c.drawText("连击", cx, y - 0.5f * d, tp)
        var pop = 1f; if (e.correctAt >= 0) { val p = ((t - e.correctAt) / 0.4).toFloat(); if (p in 0f..1f) pop = 1f + 0.35f * sin(p * PI).toFloat() * (1f - p * 0.3f) }
        tp.typeface = serifBold; tp.textSize = 16f * sp; tp.color = if (e.combo >= 3) pal.bannerText else if (e.combo >= 2) pal.soft else pal.mut
        c.save(); c.translate(cx + 32f * d, y - 5f * d); c.scale(pop, pop); c.drawText(buf, 0, clen + 1, 0f, 5f * d, tp); c.restore()
        // 命
        if (e.s.infiniteLives) { // 无限红心：一颗心 + ∞
            statPill(c, w - 54f * d, w - 8f * d)
            heartAt(c, w - 40f * d, y - 5f * d, 1f, 0f, 0)
            tp.typeface = serifBold; tp.textSize = 17f * sp; tp.color = pal.text; tp.alpha = 255; c.drawText("∞", w - 28f * d, y + 1f * d, tp); return }
        if (e.s.noLose) { tp.typeface = Typeface.DEFAULT; tp.textSize = 12f * sp; val nw = tp.measureText("不会输")
            statPill(c, w - 14f * d - nw - 10f * d, w - 4f * d)
            tp.color = pal.mut; tp.textAlign = Paint.Align.RIGHT; c.drawText("不会输", w - 14f * d, y - 0.5f * d, tp); tp.textAlign = Paint.Align.LEFT; return }
        val total = e.s.lives
        if (total > 5) { // 命多时：一颗心 + ×N
            tp.typeface = serifBold; tp.textSize = 15f * sp
            val l = num(e.lives); System.arraycopy(buf, 0, buf, 1, l); buf[0] = '×'
            statPill(c, w - 66f * d, w - 40f * d + tp.measureText(buf, 0, l + 1) + 10f * d)
            heartAt(c, w - 52f * d, y - 5f * d, 1f, 0f, 0)
            tp.color = pal.text; tp.alpha = 255; c.drawText(buf, 0, l + 1, w - 40f * d, y, tp); return }
        statPill(c, w - 16f * d - (total - 1) * 22f * d - 14f * d, w - 2f * d)
        for (k in 0 until total) { val hx = w - 16f * d - (total - 1 - k) * 22f * d
            if (k < e.lives) heartAt(c, hx, y - 5f * d, 1f, 0f, 0)
            else { stroke.strokeWidth = 1.2f * d; stroke.color = pal.heartEmpty; c.save(); c.translate(hx, y - 5f * d); c.scale(8.2f * d, 8.2f * d); stroke.strokeWidth = 1.2f / 8.2f; c.drawPath(heart, stroke); c.restore()
                if (k == e.lifeLostIndex && e.lifeLostAt >= 0) { val p = Ease.clamp(((t - e.lifeLostAt) / 0.6).toFloat()); if (p < 1f) { heartAt(c, hx, y - 5f * d, 1f - Ease.out(p), p, -1); heartAt(c, hx, y - 5f * d, 1f - Ease.out(p), p, 1) } } }
        }
    }
    /** side = 0 整颗；±1 碎成两半往两边飞。 */
    private fun heartAt(c: Canvas, x: Float, y: Float, alpha: Float, p: Float, side: Int) {
        fill.color = pal.red; fill.alpha = (alpha * 255).toInt()
        c.save()
        if (side != 0) { c.translate(x + side * (2f + p * 7f) * d, y + p * 6f * d); c.rotate(side * p * 0.5f * 57.29578f)
            c.clipRect(if (side < 0) -20f * d else -0.6f * d, -20f * d, if (side < 0) 0.6f * d else 20f * d, 20f * d) } else c.translate(x, y)
        c.scale(8.2f * d, 8.2f * d); c.drawPath(heart, fill); c.restore()
    }

    private fun drawCombo(c: Canvas, w: Float, t: Double) {
        if (e.comboAt < 0) return
        val dur = 1.55f; val dt = (t - e.comboAt).toFloat(); if (dt < 0f || dt > dur) return
        val inP = Ease.outBack(dt / 0.38f); val outP = Ease.clamp((dt - (dur - 0.35f)) / 0.35f)
        val a = Ease.clamp(dt / 0.15f) * (1f - outP); val sc = Ease.lerp(0.6f, 1f, inP) * (1f - 0.08f * outP)
        bn = 0; "连击 ×".forEach { put(it) }; val pre = bn; val l = num(e.comboShown); System.arraycopy(buf, 0, buf, pre, l); for (q in 0 until pre) buf[q] = "连击 ×"[q]
        tp.typeface = sans; tp.textSize = 20f * sp; val tw = tp.measureText(buf, 0, pre + l)
        val bw = tw + 44f * d; val bh = 42f * d
        c.save(); c.translate(w / 2, e.topPad + 34f * d); c.scale(sc, sc)
        r.set(-bw / 2, -bh / 2, bw / 2, bh / 2)
        val glow = 0.55f + 0.25f * sin(dt * 6f)
        fill.color = pal.bannerBg; fill.alpha = (a * 255).toInt(); fill.setShadowLayer(26f * d, 0f, 0f, Ease.alpha(pal.gold, glow * a)); c.drawRoundRect(r, 21f * d, 21f * d, fill); fill.clearShadowLayer()
        stroke.strokeWidth = 1.2f * d; stroke.color = Ease.alpha(pal.gold, 0.75f * a); c.drawRoundRect(r, 21f * d, 21f * d, stroke)
        fill.color = pal.gold; fill.alpha = (a * 255).toInt()
        c.save(); c.translate(-bw / 2 + 16f * d, 0f); c.scale(6f * d, 6f * d); c.drawPath(star, fill); c.restore()
        c.save(); c.translate(bw / 2 - 16f * d, 0f); c.scale(6f * d, 6f * d); c.drawPath(star, fill); c.restore()
        tp.color = pal.bannerText; tp.alpha = (a * 255).toInt(); tp.textAlign = Paint.Align.CENTER; c.drawText(buf, 0, pre + l, d, 7f * d, tp); tp.textAlign = Paint.Align.LEFT
        c.restore()
    }

    private fun drawLevelUp(c: Canvas, w: Float, h: Float, t: Double) {
        if (e.levelUpAt < 0) return
        val dt = (t - e.levelUpAt).toFloat(); val dur = GameEngine.LEVEL_FREEZE.toFloat(); if (dt < 0f || dt > dur) return
        val a = Ease.clamp(min(Ease.out(dt / 0.3f), 1f - Ease.out((dt - (dur - 0.3f)) / 0.3f)))
        fill.color = pal.bg; fill.alpha = (a * 0.82f * 255).toInt(); c.drawRect(0f, 0f, w, h, fill)
        if (levelLabelFor != e.level) { levelLabelFor = e.level; levelLabel = "第 " + e.level + " 关" }
        val sc = Ease.lerp(0.8f, 1f, Ease.outBack(dt / 0.5f))
        c.save(); c.translate(w / 2, h * 0.42f); c.scale(sc, sc)
        tp.typeface = sans; tp.textSize = 44f * sp; tp.color = pal.text; tp.alpha = (a * 255).toInt(); tp.textAlign = Paint.Align.CENTER
        c.drawText(levelLabel, 0f, 0f, tp)
        val lab = if (e.s.accelerate && e.fallFor(e.level) < e.fallFor(e.level - 1) - 0.01f) "下落加快" else "继续加油"
        tp.typeface = Typeface.DEFAULT; tp.textSize = 14f * sp; val lw = tp.measureText(lab); val pw = lw + 44f * d; val py = 22f * d
        r.set(-pw / 2, py, pw / 2, py + 30f * d)
        fill.color = pal.raised; fill.alpha = (a * 255).toInt(); c.drawRoundRect(r, 15f * d, 15f * d, fill)
        stroke.strokeWidth = d; stroke.color = Ease.alpha(pal.gold, 0.7f * a); c.drawRoundRect(r, 15f * d, 15f * d, stroke)
        stroke.color = Ease.alpha(pal.clay, a); stroke.strokeWidth = 1.8f * d; val ax = -pw / 2 + 16f * d
        for (k in 0 until 2) { val yy = py + 11f * d + k * 6f * d; c.drawLine(ax - 4f * d, yy, ax, yy + 4f * d, stroke); c.drawLine(ax, yy + 4f * d, ax + 4f * d, yy, stroke) }
        tp.color = pal.soft; tp.alpha = (a * 255).toInt(); c.drawText(lab, 8f * d, py + 20f * d, tp); tp.textAlign = Paint.Align.LEFT
        c.restore()
    }
}
