package app.yejian.english.domain.game

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 单词拼写游戏的基础数据（纯 Kotlin，可在 JVM 上单测）。
 * 一个词 = 单词 + 义项（中文释义）。图片缓存、进度、错词都按 key = 单词|释义 记录，所以 bat（蝙蝠）和 bat（球棒）互不干扰。
 */
@Serializable
data class GameWord(
    val word: String,
    val zh: String,
    val pos: String = "",
    val example: String = "",
    /** 是否算「生词」（还没掌握）：选词页「只选生词」用。 */
    val isNew: Boolean = true,
    /** 来源标签（文章 / 生词本 / 考试词表名），只用于显示。 */
    val source: String = "",
) {
    val answer: String get() = GameText.norm(word)
    val key: String get() = GameText.key(word, zh)
}

object GameText {
    fun norm(s: String): String = s.trim().lowercase().replace('’', '\'')
    /** 释义只取第一条（；，; , 之前）作为义项，长度限制，保证同一义项的 key 稳定。 */
    fun sense(zh: String): String = zh.trim().split('；', ';', '，', ',', '\n').firstOrNull { it.isNotBlank() }?.trim()?.take(24).orEmpty()
    /** 卡片上显示的释义：同样只取第一条，但不截到 24 字（sense 的 24 字上限只为 key 稳定，显示不该因此丢字）。 */
    fun displaySense(zh: String): String = zh.trim().split('；', ';', '，', ',', '\n').firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    fun key(word: String, zh: String): String = norm(word) + "|" + sense(zh)
    /** 字母个数提示：apple → "_ _ _ _ _"；短语里的空格显示为两个空格，连字符原样。 */
    fun letterHint(word: String, firstLetter: Boolean): String = letterHint(word, if (firstLetter) 1 else 0)
    /** v1.0.21：显示前 [revealed] 个字母（空格、连字符、撇号不算字母，原样显示）：difficult 显示 3 个 → "d i f _ _ _ _ _ _ _"。 */
    fun letterHint(word: String, revealed: Int): String {
        val w = word.trim(); val sb = StringBuilder(); var seen = 0
        w.forEachIndexed { i, ch ->
            if (i > 0) sb.append(' ')
            val sep = ch == ' ' || ch == '-' || ch == '\''
            if (sep) sb.append(ch) else { sb.append(if (seen < revealed) ch.lowercaseChar() else '_'); seen++ }
        }
        return sb.toString()
    }
    /** 能提示的字母数（不含空格、连字符、撇号）。 */
    fun letterCount(word: String): Int = word.trim().count { it != ' ' && it != '-' && it != '\'' }
    /** 例句挖空：把例句里这个词（含常见词形变化）换成 ____。找不到这个词时返回 null（不显示，免得露题）。 */
    fun cloze(example: String, word: String): String? {
        val w = word.trim(); if (example.isBlank() || w.isEmpty()) return null
        val stem = if (w.length > 4 && w.endsWith("e")) w.dropLast(1) else w
        val re = Regex("(?i)\\b" + Regex.escape(stem) + "[a-z]*\\b")
        if (!re.containsMatchIn(example)) return null
        return re.replace(example, "____")
    }
}

/** 升关方式：每答对 N 个升一关 / 固定关数（把词平均分成几关）/ 无尽（词用完循环）。 */
@Serializable enum class LevelRule(val zh: String) { EVERY_N("每答对 N 个升一关"), FIXED("固定关数"), ENDLESS("无尽") }
/** 计时：不限时 / 整局倒计时 / 每个词单独限时（= 卡片从顶落到线的时间）。 */
@Serializable enum class TimerMode(val zh: String) { NONE("不限时"), COUNTDOWN("倒计时"), PER_WORD("每词限时") }
@Serializable enum class WordOrder(val zh: String) { RANDOM("随机"), LIST("按列表顺序"), NEW_FIRST("生词优先"), SHORT_FIRST("短词优先") }

/** 一局的全部可调参数。所有字段都有默认值：旧版保存的设置缺字段也能读。 */
@Serializable
data class GameSettings(
    val levelRule: LevelRule = LevelRule.EVERY_N,
    val levelEvery: Int = 10,
    val fixedLevels: Int = 3,
    val startLevel: Int = 1,
    /** 第 1 关一张卡从顶落到线的秒数。 */
    val fallSec: Float = 12f,
    /** 出卡间隔（秒）。 */
    val spawnSec: Float = 4f,
    val accelerate: Boolean = true,
    /** 每升一关下落时间缩短的百分比。 */
    val accelPct: Int = 8,
    /** 最快：下落时间不低于这个秒数。 */
    val minFallSec: Float = 5f,
    val maxOnScreen: Int = 3,
    val lives: Int = 3,
    val noLose: Boolean = false,
    /** v1.0.19 无限红心：漏词不扣心，顶栏显示 ♥ ∞。 */
    val infiniteLives: Boolean = false,
    val timer: TimerMode = TimerMode.NONE,
    val countdownSec: Int = 180,
    val perWordSec: Float = 10f,
    /** 图片卡占比（0–100）。没有图的词一律出中文卡。 */
    val imagePct: Int = 30,
    val zhShowPos: Boolean = true,
    val zhShowExample: Boolean = false,
    val hintLetters: Boolean = true,
    val hintFirst: Boolean = false,
    val hintSpeak: Boolean = true,
    val buyHint: Boolean = true,
    val buyHintCost: Int = 10,
    val order: WordOrder = WordOrder.RANDOM,
    /** 漏掉 / 拼错的词这一局里再出现几次（0 = 不重出）。 */
    val repeatWrong: Int = 1,
    val pointsCorrect: Int = 20,
    val penaltyWrong: Int = 9,
    val comboBonus: Boolean = true,
    /** 每局从词单里抽几个（0 = 全部）。 */
    val perRound: Int = 0,
) {
    fun sanitized(): GameSettings = copy(
        levelEvery = levelEvery.coerceIn(1, 1000), fixedLevels = fixedLevels.coerceIn(1, 100), startLevel = startLevel.coerceIn(1, 50),
        fallSec = fallSec.coerceIn(2f, 40f), spawnSec = spawnSec.coerceIn(0.5f, 20f), accelPct = accelPct.coerceIn(0, 50),
        minFallSec = minFallSec.coerceIn(1.5f, 40f), maxOnScreen = maxOnScreen.coerceIn(1, 8), lives = lives.coerceIn(1, 99),
        countdownSec = countdownSec.coerceIn(10, 3600), perWordSec = perWordSec.coerceIn(2f, 60f), imagePct = imagePct.coerceIn(0, 100),
        buyHintCost = buyHintCost.coerceIn(0, 500), repeatWrong = repeatWrong.coerceIn(0, 5), pointsCorrect = pointsCorrect.coerceIn(1, 500),
        penaltyWrong = penaltyWrong.coerceIn(0, 500), perRound = perRound.coerceAtLeast(0))
}

@Serializable
data class GamePreset(val id: String, val name: String, val settings: GameSettings, val builtin: Boolean = false)

object GamePresets {
    val EASY = GamePreset("easy", "轻松", GameSettings(fallSec = 15f, spawnSec = 4.5f, accelPct = 5, minFallSec = 8f, maxOnScreen = 2, lives = 5, hintFirst = true, imagePct = 20, penaltyWrong = 5), true)
    val STANDARD = GamePreset("standard", "标准", GameSettings(), true)
    val CHALLENGE = GamePreset("challenge", "挑战", GameSettings(fallSec = 9f, spawnSec = 2.6f, accelPct = 10, minFallSec = 3.5f, maxOnScreen = 4, lives = 3, hintLetters = true, imagePct = 50, pointsCorrect = 26, penaltyWrong = 12), true)
    val builtins = listOf(EASY, STANDARD, CHALLENGE)

    /**
     * 词单闯关第 [level] 关（从 1 开始）的设置：越往后下落越快、提示越少、图片卡越多。
     * 每关就是一局：把这一关的词全部拼完算通关（关内不再升关）。
     */
    fun campaign(level: Int, levelSize: Int, base: GameSettings = STANDARD.settings): GameSettings {
        val l = level.coerceAtLeast(1)
        val speed = Math.pow(0.94, (l - 1).toDouble()).toFloat()
        return base.copy(levelRule = LevelRule.FIXED, fixedLevels = 1, startLevel = 1, levelEvery = levelSize,
            fallSec = (13f * speed).coerceAtLeast(5f), spawnSec = (4f * speed).coerceAtLeast(1.5f), accelerate = false, minFallSec = 5f,
            maxOnScreen = when { l <= 2 -> 2; l <= 8 -> 3; else -> 4 }, lives = 3, noLose = false, timer = TimerMode.NONE,
            imagePct = (15 + (l - 1) * 8).coerceAtMost(70), hintLetters = l <= 12, hintFirst = l <= 3,
            order = WordOrder.RANDOM, repeatWrong = 1, perRound = 0)
    }
}

/** 本局用哪种题卡。 */
enum class CardKind { ZH, IMAGE }

object GameJson { val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false } }

/** v1.0.19 开局红心（GamePrefs.startLives）：0 = 按模式默认，-1 = 无限，1–99 = 固定条数。只在开新局时套用，续玩沿用存档里的设置。 */
object StartLives {
    const val DEFAULT = 0; const val INFINITE = -1
    val CHOICES = listOf(1, 3, 5, 10)
    fun apply(s: GameSettings, v: Int): GameSettings = when {
        v == DEFAULT -> s
        v < 0 -> s.copy(infiniteLives = true)
        else -> s.copy(lives = v.coerceIn(1, 99), infiniteLives = false)
    }
    fun label(v: Int): String = when { v == DEFAULT -> "按模式默认"; v < 0 -> "无限"; else -> v.toString() + " 颗" }
}
