package app.yejian.english.ui.game

import app.yejian.english.domain.game.GameWord

/** 单元测试用来走开局时补释义的合并逻辑（和 GamePlayRoute 用的是同一个函数）。 */
internal fun mergeMeaningsForTest(words: List<GameWord>, filled: List<GameWord>): List<GameWord> = mergeMeanings(words, filled)
