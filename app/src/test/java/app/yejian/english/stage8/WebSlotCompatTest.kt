package app.yejian.english.stage8

import app.yejian.english.ai.config.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WebSlotCompatTest {
    @Test fun settingsListsOnlyRealModelSlots() {
        assertEquals(listOf(AiUse.TEXT, AiUse.TRANSLATE_CHECK, AiUse.VISION, AiUse.IMAGE, AiUse.TTS), AiUse.visible)
        assertFalse(AiUse.WEB in AiUse.visible)
    }
    @Test fun oldSavedWebAssignmentStillLoads() {
        val b = AiBook(); val p = b.addPreset(ProviderPreset.all.first { it.kind == "deepseek" })
        b.applyFetched(p.id, listOf("deepseek-flash" to null, "deepseek-search" to null))
        b.setAssignment(AiUse.TEXT, ModelChoice(p.id, "deepseek-flash"))
        b.setAssignment(AiUse.WEB, ModelChoice(p.id, "deepseek-search")) // 旧版本保存的联网模型
        val back = AiBook.decode(AiBook.encode(b))
        assertEquals("deepseek-search", back.resolved(AiUse.WEB).model)
        assertEquals("deepseek-flash", back.resolved(AiUse.TEXT).model)
        assertEquals(1, AiUse.visible.count { back.resolved(it).model.isNotEmpty() && it != AiUse.VISION && it != AiUse.IMAGE && it != AiUse.TRANSLATE_CHECK })
    }
}
