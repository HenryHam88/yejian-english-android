package app.yejian.english.domain.game

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** 选词来源（可多选）。 */
enum class WordSource(val zh: String) { ARTICLE("文章生词"), NOTEBOOK("生词本"), EXAM("考试词表") }

/** 合并多个来源：同一个 key（单词 + 义项）只保留一条，生词标记取「任一来源是生词」。 */
object WordPool {
    fun merge(vararg parts: List<GameWord>): List<GameWord> {
        val m = LinkedHashMap<String, GameWord>()
        parts.forEach { l -> l.forEach { w -> if (w.word.isBlank()) return@forEach
            val old = m[w.key]; m[w.key] = if (old == null) w else old.copy(isNew = old.isNew || w.isNew, example = old.example.ifBlank { w.example }) } }
        return m.values.toList()
    }
}

/** 选词页的勾选状态：逐个勾、搜索、全选（当前筛选结果）、清空、只选生词。顺序按列表原顺序。 */
class WordPicker(all: List<GameWord>) {
    var all: List<GameWord> = all; private set
    val selected = LinkedHashSet<String>()
    var query: String = ""
    fun setAll(list: List<GameWord>) { all = list; val keys = list.map { it.key }.toHashSet(); selected.retainAll(keys) }
    fun visible(): List<GameWord> { val q = query.trim(); if (q.isEmpty()) return all
        return all.filter { it.word.contains(q, true) || it.zh.contains(q) } }
    fun toggle(key: String) { if (!selected.remove(key)) selected += key }
    fun isSelected(key: String) = key in selected
    fun selectAllVisible() { visible().forEach { selected += it.key } }
    fun clear() { selected.clear() }
    fun onlyNew() { selected.clear(); all.filter { it.isNew }.forEach { selected += it.key } }
    fun selectedWords(): List<GameWord> = all.filter { it.key in selected }
    val count: Int get() = selected.size
}

/** 「我的词单」：一组选好的词，可以反复用；闯关时按每关 levelSize 个词分关。 */
@Serializable
data class SavedList(val id: String, val name: String, val words: List<GameWord>, val createdAt: Long = 0, val updatedAt: Long = 0, val levelSize: Int = 10) {
    val levelCount: Int get() = Rounds.levelCount(words.size, levelSize)
}

object Rounds {
    fun levelCount(n: Int, size: Int): Int = if (n <= 0) 0 else (n + size.coerceAtLeast(1) - 1) / size.coerceAtLeast(1)
    /** 第 idx 关（0 起）的词。 */
    fun level(words: List<GameWord>, size: Int, idx: Int): List<GameWord> { val s = size.coerceAtLeast(1)
        return words.drop(idx * s).take(s) }
    /** 每局抽多少个：perRound = 0 表示全部；cursor 让「再来一局」接着抽下一批（抽完从头开始）。 */
    fun batch(words: List<GameWord>, perRound: Int, cursor: Int): Pair<List<GameWord>, Int> {
        if (words.isEmpty()) return emptyList<GameWord>() to 0
        if (perRound <= 0 || perRound >= words.size) return words to 0
        val start = cursor.mod(words.size)
        val out = (0 until perRound).map { words[(start + it) % words.size] }
        return out to (start + perRound) % words.size
    }
}

// ———————————— 进度 ————————————

/** 一个词的拼写记录：连续 masterStreak 局都拼对（且没漏掉）算「拼写掌握」；之后再漏掉会取消掌握。 */
@Serializable
data class SpellStat(val word: String, val correct: Int = 0, val wrong: Int = 0, val streak: Int = 0, val mastered: Boolean = false, val updatedAt: Long = 0)

class SpellBook(var masterStreak: Int = 3) {
    val stats = HashMap<String, SpellStat>()
    fun get(key: String): SpellStat? = stats[key]
    fun isMastered(key: String) = stats[key]?.mastered == true
    /** 记一局的结果，返回变化了的 key。 */
    fun apply(perWord: List<WordOutcome>, now: Long): List<String> {
        perWord.forEach { o -> val old = stats[o.key] ?: SpellStat(o.word)
            val streak = if (o.wrong > 0) 0 else if (o.correct > 0) old.streak + 1 else old.streak
            stats[o.key] = old.copy(correct = old.correct + o.correct, wrong = old.wrong + o.wrong, streak = streak,
                mastered = streak >= masterStreak, updatedAt = now) }
        return perWord.map { it.key }
    }
    fun masteredCount(words: List<GameWord>): Int = words.count { isMastered(it.key) }
    fun encode(): String = GameJson.json.encodeToString(MapSerializer(String.serializer(), SpellStat.serializer()), stats)
    fun load(s: String?) { stats.clear(); if (s.isNullOrBlank()) return
        runCatching { GameJson.json.decodeFromString(MapSerializer(String.serializer(), SpellStat.serializer()), s) }.getOrNull()?.let { stats.putAll(it) } }
}

/** 词单闯关进度：每关星星、最高分、最高关。 */
@Serializable
data class ListProgress(val listId: String, val stars: Map<Int, Int> = emptyMap(), val best: Map<Int, Int> = emptyMap(), val bestScore: Int = 0, val bestLevel: Int = 0,
    val bestAccuracy: Map<Int, Float> = emptyMap(), val failures: Map<Int, Int> = emptyMap()) {
    fun record(levelIdx: Int, r: GameResult): ListProgress {
        val st = maxOf(stars[levelIdx] ?: 0, r.stars)
        val won = r.cleared && r.stars > 0
        return copy(bestAccuracy = if (r.cleared) bestAccuracy + (levelIdx to maxOf(bestAccuracy[levelIdx] ?: 0f, r.accuracy)) else bestAccuracy,
            failures = if (r.outcome == "QUIT") failures else failures + (levelIdx to if (won) 0 else (failures[levelIdx] ?: 0) + 1),
            stars = stars + (levelIdx to st), best = best + (levelIdx to maxOf(best[levelIdx] ?: 0, r.score)),
            bestScore = maxOf(bestScore, r.score), bestLevel = if (r.cleared) maxOf(bestLevel, levelIdx + 1) else bestLevel)
    }
    /** 第 1 关总是开着；过了上一关（≥1 星）解锁下一关。 */
    fun unlocked(idx: Int): Boolean = idx == 0 || (stars[idx - 1] ?: 0) > 0
    /** 当前关：第一个还没过的已解锁关；全过了就是最后一关。 */
    fun current(levelCount: Int): Int { for (i in 0 until levelCount) if ((stars[i] ?: 0) == 0 && unlocked(i)) return i; return (levelCount - 1).coerceAtLeast(0) }
    val totalStars: Int get() = stars.values.sum()
}

/** 历史记录：每局的分数、正确率、用时、错词。 */
@Serializable
data class HistoryEntry(val id: String, val at: Long, val mode: String, val title: String, val score: Int, val accuracy: Float, val durationMs: Long,
                        val stars: Int, val cleared: Boolean, val correct: Int, val missed: Int, val wrongWords: List<String> = emptyList(), val level: Int = 1)

/** 游戏偏好（音效 / 震动 / 帧率浮层 / 强制全部出图 / 掌握标准）。 */
@Serializable
data class GamePrefs(val sound: Boolean = true, val haptics: Boolean = true, val fpsOverlay: Boolean = false, val forceImages: Boolean = false,
                     val masterStreak: Int = 3, val freePresetId: String = "standard", val freeSettings: GameSettings = GamePresets.STANDARD.settings,
                     val freeCursor: Int = 0,
                     /** v1.0.19「抽象词也配图」：默认开（和以前一样）；关掉后抽象词用中文卡。 */ val abstractImages: Boolean = true,
                     /** v1.0.19 开局红心：0 = 按模式默认（以前的行为），-1 = 无限，1–99 = 固定条数。 */ val startLives: Int = 0,
                     val entry: EntryMode = EntryMode.FIRST, val difficulty: Difficulty = Difficulty.AUTO,
                     val customLevel: GameSettings = GamePresets.campaign(1, 10), val autoRead: Boolean = false)

/**
 * 游戏的全部持久化数据都存在 kv 表里（键以 game: 开头），进备份。
 * 键：game:list:<id> 词单；game:prog:<id> 闯关进度；game:spell 拼写记录；game:hist 历史；game:presets 自定义预设；
 * game:prefs 偏好；game:session 暂停存档；game:depict 出图检测结果缓存。
 */
object GameKv {
    const val PREFIX = "game:"
    const val LIST = "game:list:"
    const val PROG = "game:prog:"
    const val SPELL = "game:spell"
    const val HIST = "game:hist"
    const val PRESETS = "game:presets"
    const val PREFS = "game:prefs"
    const val SESSION = "game:session"
    const val DEPICT = "game:depict"
    const val HISTORY_CAP = 300
    private val j get() = GameJson.json
    fun encList(l: SavedList) = j.encodeToString(SavedList.serializer(), l)
    fun decList(s: String) = runCatching { j.decodeFromString(SavedList.serializer(), s) }.getOrNull()
    fun encProg(p: ListProgress) = j.encodeToString(ListProgress.serializer(), p)
    fun decProg(s: String) = runCatching { j.decodeFromString(ListProgress.serializer(), s) }.getOrNull()
    fun encHist(h: List<HistoryEntry>) = j.encodeToString(ListSerializer(HistoryEntry.serializer()), h.takeLast(HISTORY_CAP))
    fun decHist(s: String?) = if (s.isNullOrBlank()) emptyList() else runCatching { j.decodeFromString(ListSerializer(HistoryEntry.serializer()), s) }.getOrDefault(emptyList())
    fun encPresets(p: List<GamePreset>) = j.encodeToString(ListSerializer(GamePreset.serializer()), p)
    fun decPresets(s: String?) = if (s.isNullOrBlank()) emptyList() else runCatching { j.decodeFromString(ListSerializer(GamePreset.serializer()), s) }.getOrDefault(emptyList())
    fun encPrefs(p: GamePrefs) = j.encodeToString(GamePrefs.serializer(), p)
    fun decPrefs(s: String?) = if (s.isNullOrBlank()) GamePrefs() else runCatching { j.decodeFromString(GamePrefs.serializer(), s) }.getOrDefault(GamePrefs())
    fun encSession(s: GameSnapshot) = j.encodeToString(GameSnapshot.serializer(), s)
    fun decSession(s: String?) = if (s.isNullOrBlank()) null else runCatching { j.decodeFromString(GameSnapshot.serializer(), s) }.getOrNull()
    fun encDepict(m: Map<String, DepictVerdict>) = j.encodeToString(MapSerializer(String.serializer(), DepictVerdict.serializer()), m)
    fun decDepict(s: String?) = if (s.isNullOrBlank()) emptyMap() else runCatching { j.decodeFromString(MapSerializer(String.serializer(), DepictVerdict.serializer()), s) }.getOrDefault(emptyMap())
}
