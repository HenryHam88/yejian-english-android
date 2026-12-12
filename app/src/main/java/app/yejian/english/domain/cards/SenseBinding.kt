package app.yejian.english.domain.cards

import app.yejian.english.domain.ai.AiSenseResult
import app.yejian.english.domain.dict.DictEntry

/** 收进本文时的义项精确绑定：规范词/短语 + 词性 + 明确 senseId；无法确定则标为待确认义项。 */
data class SenseBinding(val point: TestPoint, val senseZh: String, val needsConfirm: Boolean)

object SenseBinder {
    fun bind(entry: DictEntry, ai: AiSenseResult?, userPicked: String? = null): SenseBinding {
        val id = userPicked?.takeIf { p -> entry.senses.any { it.id == p } }
            ?: ai?.senseId?.takeIf { s -> entry.senses.any { it.id == s } }
            ?: entry.senses.singleOrNull()?.id
        val sense = entry.senses.firstOrNull { it.id == id }
        return SenseBinding(TestPoint(entry.headword, entry.pos, id), sense?.zh ?: entry.senses.joinToString("；") { it.zh }, id == null)
    }
}
