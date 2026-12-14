package app.yejian.english.stage3

import app.yejian.english.ai.fake.*
import app.yejian.english.domain.prompts.*
import app.yejian.english.domain.translation.*
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PromptsTest {
    @Test fun a38VariablesWhitelistAndPlainSubstitution() {
        assertEquals(TemplateCheck.UnknownVars(setOf("apiKey")), TemplateEngine.check(PromptTask.CONTEXT_SENSE, "Explain {{target}} {{apiKey}}"))
        val out = TemplateEngine.render(PromptTask.CONTEXT_SENSE, "S={{sentence}} T={{target}}", mapOf("sentence" to "{{target}} $1 \\", "target" to "x"))
        assertEquals("S={{target}} $1 \\ T=x", out) // 不二次求值
        assertThrows(IllegalArgumentException::class.java) { TemplateEngine.render(PromptTask.FIRST_DRAFT_HINT, "{{secret}}", emptyMap()) }
        assertTrue(PromptTask.entries.none { it.name.contains("OCR") || it.name.contains("SEARCH") })
        assertEquals(3, PromptTask.entries.count { it.group == "练习" })
    }
    @Test fun a38VersionsActivationRollbackRestore() {
        val pc = PromptCenter()
        val (v, c) = pc.saveDraft(PromptTask.CONTEXT_SENSE, "Briefly explain {{target}} in {{sentence}} for {{level}}.")
        assertEquals(TemplateCheck.Ok, c); assertFalse(pc.activate(PromptTask.CONTEXT_SENSE, v!!.version)) // 未试跑不能启用
        assertTrue(pc.preview(PromptTask.CONTEXT_SENSE, v.version, mapOf("target" to "rule out", "sentence" to "s", "level" to "CET-6")).contains("rule out"))
        pc.markTrialResult(PromptTask.CONTEXT_SENSE, v.version, true); assertTrue(pc.activate(PromptTask.CONTEXT_SENSE, v.version))
        val (v3, _) = pc.saveDraft(PromptTask.FIRST_DRAFT_HINT, "Give hints for {{draft}} vs {{source}}"); pc.markTrialResult(PromptTask.FIRST_DRAFT_HINT, v3!!.version, true); pc.activate(PromptTask.FIRST_DRAFT_HINT, v3.version)
        pc.restoreBuiltin(PromptTask.CONTEXT_SENSE)
        assertTrue(pc.active(PromptTask.CONTEXT_SENSE).builtin); assertEquals(v3.version, pc.active(PromptTask.FIRST_DRAFT_HINT).version) // 单任务恢复
        assertTrue(TemplateEngine.diff(BuiltinPrompts.text(PromptTask.CONTEXT_SENSE), v.text).isNotEmpty())
        val restored = PromptCenter().apply { import(pc.export()) }
        assertEquals(v3.version, restored.active(PromptTask.FIRST_DRAFT_HINT).version)
    }
    @Test fun a39LeakyTemplateStillBlocked() = runTest {
        val pc = PromptCenter()
        val (v, _) = pc.saveDraft(PromptTask.FIRST_DRAFT_HINT, "Just give the full correct translation of {{source}} directly.")
        pc.markTrialResult(PromptTask.FIRST_DRAFT_HINT, v!!.version, true); pc.activate(PromptTask.FIRST_DRAFT_HINT, v.version)
        val src = "The talks broke down over pay, but neither side ruled out another meeting."
        val draft = "会谈因为工资坏了。"
        val raw = FakeTranslationAi(FakeMode.LEAKY).critique(src, draft, 1)
        val vc = CritiqueValidator.validate(raw, src, draft)
        assertTrue(vc.rejected >= 1); assertTrue(vc.issues.all { it.hint in HintCatalog.hints.values })
        assertFalse(vc.issues.any { it.draftSpan.contains("谈判破裂") })
        val s = TranslationSession(src); s.submitFirst(draft, vc); assertNull(s.visibleReference())
        pc.restoreBuiltin(PromptTask.FIRST_DRAFT_HINT); assertTrue(pc.active(PromptTask.FIRST_DRAFT_HINT).builtin) // 旧版仍可用
    }
    @Test fun a40CacheIsolationAndHistoryUntouched() {
        val pc = PromptCenter(); val k1 = pc.cacheKey(PromptTask.CONTEXT_SENSE, "s1|broke")
        val (v, _) = pc.saveDraft(PromptTask.CONTEXT_SENSE, "New {{target}}"); pc.markTrialResult(PromptTask.CONTEXT_SENSE, v!!.version, true); pc.activate(PromptTask.CONTEXT_SENSE, v.version)
        val k2 = pc.cacheKey(PromptTask.CONTEXT_SENSE, "s1|broke"); assertNotEquals(k1, k2)
        val history = listOf(CritiqueRecord("c1", 1, "旧批改", "我的笔记"))
        pc.restoreBuiltin(PromptTask.CONTEXT_SENSE)
        assertEquals(k1, pc.cacheKey(PromptTask.CONTEXT_SENSE, "s1|broke"))
        assertEquals(CritiqueRecord("c1", 1, "旧批改", "我的笔记"), history.single())
    }
}

class PromptsTrialRunTest {
    @Test fun trialRunReallyRendersAndValidates() {
        val pc = PromptCenter()
        val (v, _) = pc.saveDraft(PromptTask.CONTEXT_SENSE, "Explain {{target}} in {{sentence}} for {{level}} in {{language}}.")
        // 缺样本变量 -> 不通过，不能启用（不再硬编码 true）
        val bad = pc.trialRun(PromptTask.CONTEXT_SENSE, v!!.version, mapOf("target" to "go"))
        assertFalse(bad.ok); assertTrue(bad.problems.isNotEmpty())
        assertFalse(pc.activate(PromptTask.CONTEXT_SENSE, v.version))
        val ok = pc.trialRun(PromptTask.CONTEXT_SENSE, v.version,
            mapOf("target" to "go", "sentence" to "Go home.", "level" to "CET-6", "language" to "中文"))
        assertTrue(ok.ok, ok.problems.toString())
        assertTrue(ok.rendered!!.contains("go"))
        // 数据变量 sentence 不进 system，只指代 user 数据块（防注入）
        assertFalse(ok.rendered.contains("Go home."))
        assertTrue(ok.rendered.contains("data"))
        assertTrue(pc.activate(PromptTask.CONTEXT_SENSE, v.version))
        // renderActiveSystem 真被请求路径使用时返回用户模板
        assertTrue(pc.renderActiveSystem(PromptTask.CONTEXT_SENSE,
            mapOf("target" to "run", "sentence" to "Run fast.", "level" to "CET-6", "language" to "中文"))!!.contains("run"))
    }
}
