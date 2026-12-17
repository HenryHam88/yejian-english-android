package app.yejian.english.domain.game

import kotlinx.serialization.Serializable

@Serializable enum class EntryMode(val title: String) { FIRST("首次预习"), ALWAYS("每次预习"), DIRECT("直接开始") }
@Serializable enum class Difficulty(val title: String) { AUTO("随关卡"), EASY("轻松"), NORMAL("标准"), HARD("挑战"), CUSTOM("自定义") }

fun GamePrefs.levelRules(index: Int, count: Int): GameSettings {
    val normal = GamePresets.campaign(1, count)
    val rules = when (difficulty) {
        Difficulty.AUTO -> GamePresets.campaign(index + 1, count)
        Difficulty.EASY -> normal.copy(fallSec = 19f, spawnSec = 5f, maxOnScreen = 1, lives = 5)
        Difficulty.NORMAL -> normal.copy(fallSec = 12f, spawnSec = 3.5f, imagePct = 30, hintFirst = false)
        Difficulty.HARD -> normal.copy(fallSec = 7f, spawnSec = 2f, maxOnScreen = 4, lives = 2, imagePct = 55, hintFirst = false)
        Difficulty.CUSTOM -> return customLevel.sanitized().copy(levelRule = LevelRule.FIXED, fixedLevels = 1,
            levelEvery = count, perRound = 0, accelerate = false, startLevel = 1)
    }
    return StartLives.apply(rules, startLives)
}

fun mistakeSettings(s: GameSettings) = s.copy(levelRule = LevelRule.FIXED, fixedLevels = 1,
    startLevel = 1, perRound = 0, infiniteLives = true, timer = TimerMode.NONE, hintLetters = true,
    hintFirst = true, hintSpeak = true, buyHint = true, buyHintCost = 0, accelerate = false,
    fallSec = 25f, spawnSec = 3f, maxOnScreen = 1, repeatWrong = 1, imagePct = 0)

@Serializable data class Mistake(val typed: String = "", val count: Int = 0)

private fun extra(long: String, short: String): Char? {
    if (long.length != short.length + 1) return null
    val i = short.indices.firstOrNull { long[it] != short[it] } ?: short.length
    return long[i].takeIf { long.removeRange(i, i + 1) == short }
}

fun spellingReason(typed: String, answer: String): String? {
    extra(typed, answer)?.let { return "多写了 $it" }
    extra(answer, typed)?.let { return "漏写了 $it" }
    if (typed.length != answer.length) return null
    val diffs = typed.indices.filter { typed[it] != answer[it] }
    if (diffs.size == 1) return "第 ${diffs.first() + 1} 位应为 ${answer[diffs.first()]}"
    if (diffs.size == 2 && typed[diffs[0]] == answer[diffs[1]] && typed[diffs[1]] == answer[diffs[0]]) return "字母顺序颠倒"
    return null
}

// 多张卡时只将唯一的一步编辑候选作为可能目标。歧义输入不影响某个具体词的掌握记录。
fun spellingTarget(typed: String, answers: Set<String>): String? =
    answers.singleOrNull() ?: answers.singleOrNull { spellingReason(typed, it) != null }

