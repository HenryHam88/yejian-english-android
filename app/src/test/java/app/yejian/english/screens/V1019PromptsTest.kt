package app.yejian.english.screens

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.config.InMemoryVault
import app.yejian.english.domain.prompts.PromptTask
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.YejianTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** v1.0.19：设置 → 提示词：点开每个任务、插变量、改模板、保存、试运行、启用、回滚、恢复内置都不闪退。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1000dp-xhdpi")
class V1019PromptsTest {
    @get:Rule val rule = createComposeRule()
    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }

    @Test fun everyTaskOpensAndEdits() {
        val s = state()
        rule.setContent { YejianTheme(false) { AppRoot(s) } }
        rule.onNodeWithText("设置").performClick(); rule.waitForIdle()
        rule.onNodeWithText("提示词").performScrollTo().performClick(); rule.waitForIdle()
        for (t in PromptTask.entries) {
            rule.onNodeWithText(t.zh).performScrollTo().performClick(); rule.waitForIdle()
            rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput(" more"); rule.waitForIdle()
            t.vars.firstOrNull()?.let { v -> rule.onNodeWithText("{{" + v + "}}").performScrollTo().performClick(); rule.waitForIdle() }
            rule.onNodeWithText("保存为新版本").performScrollTo().performClick(); rule.waitForIdle()
            rule.onNodeWithText("试运行（替身）").performScrollTo().performClick(); rule.waitForIdle()
            rule.onNodeWithText("启用").performScrollTo().performClick(); rule.waitForIdle()
            assertFalse(t.name + " " + s.prompts.customPrompts(t).map { p -> p.versions.map { it.version.toString() + ":" + it.validated + ":" + app.yejian.english.domain.prompts.TemplateEngine.check(t, it.text) + app.yejian.english.domain.prompts.TemplateEngine.missingRequired(t, it.text) } }, s.prompts.active(t).builtin)
            rule.onAllNodesWithText("回滚到此").onLast().performScrollTo().performClick(); rule.waitForIdle()
            rule.onNodeWithText("恢复内置").performScrollTo().performClick(); rule.waitForIdle()
            assertTrue(s.prompts.active(t).builtin)
            rule.onNodeWithText("← 返回").performScrollTo().performClick(); rule.waitForIdle()
        }
    }
    @Test fun tapFieldChipsHelpAndReload() {
        val s = state()
        rule.setContent { YejianTheme(true) { AppRoot(s) } }
        rule.onNodeWithText("设置").performClick(); rule.waitForIdle()
        rule.onNodeWithText("提示词").performScrollTo().performClick(); rule.waitForIdle()
        rule.onAllNodesWithContentDescription("说明", substring = true).onFirst().performClick(); rule.waitForIdle()
        rule.onNodeWithText(PromptTask.CONTEXT_SENSE.zh).performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("精讲").performClick(); rule.waitForIdle()
        val f = rule.onAllNodes(hasSetTextAction()).onFirst()
        f.performClick(); rule.waitForIdle()
        f.performTextInputSelection(androidx.compose.ui.text.TextRange(10, 3)); rule.waitForIdle()
        rule.onNodeWithText("{{level}}").performScrollTo().performClick(); rule.waitForIdle()
        f.performTextReplacement("Explain {{target}} in {{sentence}}"); rule.waitForIdle()
        rule.onNodeWithText("保存为新版本").performScrollTo().performClick(); rule.waitForIdle()
        f.performTextReplacement(""); rule.waitForIdle()
        f.performTextReplacement("bad {{nope}}"); rule.waitForIdle()
    }
    /** 用户说的「进提示词页随便快速乱点就闪退」：固定种子随机连点所有按钮 / 选项 / 任务（含双击、刚保存就返回），同时后台线程不停导入导出（模拟启动加载和配置备份）。 */
    @Test fun randomRapidTapsDoNotCrash() {
        val s = state()
        rule.setContent { YejianTheme(false) { AppRoot(s) } }
        rule.onNodeWithText("设置").performClick(); rule.waitForIdle()
        fun enter() { rule.onNodeWithText("提示词").performScrollTo().performClick(); rule.waitForIdle() }
        enter()
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val bg = Thread { while (!stop.get()) { runCatching { val l = s.prompts.export(); s.prompts.import(l); s.aiSnapshot() }.onFailure { if (it is ConcurrentModificationException) throw it }; Thread.sleep(1) } }
        val bgErr = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        bg.setUncaughtExceptionHandler { _, e -> bgErr.set(e) }; bg.start()
        val rnd = java.util.Random(19); var clicks = 0; val seen = HashSet<String>()
        try {
            repeat(400) { step ->
                if (rule.onAllNodesWithText("提示词").fetchSemanticsNodes().isNotEmpty() && rule.onAllNodesWithText("← 返回").fetchSemanticsNodes().isEmpty()) enter()
                // 输入框本身不点：Robolectric 没有真实 Surface，双击输入框弹出的放大镜在 JVM 上收起时会空指针（真机不会），这里只往里打字
                val clickable = hasClickAction() and !hasSetTextAction()
                val nodes = rule.onAllNodes(clickable).fetchSemanticsNodes()
                if (nodes.isEmpty()) return@repeat
                val n = nodes[rnd.nextInt(nodes.size)]
                val label = (n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString() ?: "")
                if (label.contains("设置") && step % 7 != 0) return@repeat
                val node = rule.onAllNodes(clickable)[nodes.indexOf(n)]
                runCatching { node.performClick(); clicks++; seen += label; if (rnd.nextInt(4) == 0) node.performClick() }
                if (rnd.nextInt(6) == 0) runCatching { rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput(if (rnd.nextBoolean()) " {{target}}" else "x") }
                if (rnd.nextInt(8) == 0) listOf("保存为新版本", "试运行（替身）", "启用", "回滚到此", "恢复内置", "← 返回").shuffled(rnd).forEach { l ->
                    runCatching { rule.onAllNodesWithText(l).fetchSemanticsNodes().let { ns -> if (ns.isNotEmpty()) rule.onAllNodesWithText(l)[rnd.nextInt(ns.size)].performClick() } } }
                if (step % 10 == 0) rule.waitForIdle()
            }
            rule.waitForIdle()
        } finally { stop.set(true); bg.join(5_000) }
        println("random taps: " + clicks + " · distinct " + seen.size + " · " + seen.take(40))
        assertTrue(clicks > 250); assertTrue(seen.size > 15)
        assertNull(bgErr.get())
        PromptTask.entries.forEach { assertNotNull(s.prompts.active(it)) }
    }

    // ———— 10. 自定义提示词 ————
    @Test fun customPromptsModel() {
        val pc = app.yejian.english.domain.prompts.PromptCenter(); val t = PromptTask.CONTEXT_SENSE
        val blank = pc.createPrompt(t, "考试版", fromBuiltin = false); assertEquals("", blank.text)
        val copy = pc.createPrompt(t, "", fromBuiltin = true); assertEquals(app.yejian.english.domain.prompts.BuiltinPrompts.text(t), copy.text); assertEquals("我的提示词 2", copy.name)
        val (v2, _) = pc.saveVersion(t, blank.promptId, "Explain {{target}} briefly.")
        pc.markTrialResult(t, v2!!.version, true)
        val msg = pc.tryActivate(t, v2.version)!!; assertTrue(msg, msg.contains("{{sentence}}")); assertTrue(pc.active(t).builtin)
        val (v3, _) = pc.saveVersion(t, blank.promptId, "Explain {{target}} in {{sentence}}.")
        assertEquals("需先试运行通过", pc.tryActivate(t, v3!!.version))
        pc.markTrialResult(t, v3.version, true); assertNull(pc.tryActivate(t, v3.version)); assertEquals(v3.version, pc.active(t).version)
        assertEquals(2, pc.customPrompts(t).size); assertEquals(3, pc.customPrompts(t).first { it.id == blank.promptId }.versions.size)
        assertTrue(pc.rename(t, blank.promptId, "精简版")); assertEquals("精简版", pc.active(t).name)
        assertFalse(pc.deleteVersion(t, pc.builtin(t).version)) // 内置删不掉
        assertTrue(pc.deleteVersion(t, v3.version)); assertTrue(pc.active(t).builtin) // 删掉正在用的 → 回内置
        assertNull(pc.tryActivate(t, pc.builtin(t).version))
        assertTrue(pc.deletePrompt(t, copy.promptId)); assertEquals(1, pc.customPrompts(t).size)
        // 导出 / 导入（配置备份也走这一套）保留名字和分组
        val back = app.yejian.english.domain.prompts.PromptCenter().apply { import(pc.export()) }
        assertEquals("精简版", back.customPrompts(t).single().name)
        // 游戏的检测 / 画风
        assertTrue(PromptTask.GAME_DETECT in PromptTask.entries); assertTrue(pc.active(PromptTask.GAME_DETECT).text.contains("depictable"))
        assertTrue(pc.active(PromptTask.GAME_IMAGE_STYLE).text.contains("flat vector"))
    }

    @Test fun gamePromptsDriveDetectionAndStyle() {
        val s = state(); val t = PromptTask.GAME_DETECT
        val (v, _) = s.prompts.saveAsNewPrompt(t, "", "Judge each word. Reply JSON {\"items\":[]}"); s.prompts.markTrialResult(t, v!!.version, true); assertNull(s.prompts.tryActivate(t, v.version))
        val msgs = app.yejian.english.domain.game.Depictability.messages(listOf(app.yejian.english.domain.game.GameWord("apple", "苹果", "n.")))
        assertTrue(msgs.toString().contains("Judge each word"))
        val (st, _) = s.prompts.saveAsNewPrompt(PromptTask.GAME_IMAGE_STYLE, "", "Style: watercolor, no text."); s.prompts.markTrialResult(PromptTask.GAME_IMAGE_STYLE, st!!.version, true); s.prompts.tryActivate(PromptTask.GAME_IMAGE_STYLE, st.version)
        assertTrue(app.yejian.english.domain.game.ImagePrompt.build(app.yejian.english.domain.game.GameWord("apple", "苹果", "n."), "").contains("watercolor"))
        s.prompts.restoreBuiltin(t); s.prompts.restoreBuiltin(PromptTask.GAME_IMAGE_STYLE)
    }

    @Test fun customPromptsUi() {
        val s = state()
        rule.setContent { YejianTheme(false) { AppRoot(s) } }
        rule.onNodeWithText("设置").performClick(); rule.waitForIdle()
        rule.onNodeWithText("提示词").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText(PromptTask.CONTEXT_SENSE.zh).performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("新建（空白）").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("确定").performScrollTo().performClick(); rule.waitForIdle()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("Explain {{target}} only."); rule.waitForIdle()
        rule.onNodeWithText("缺少必需的变量", substring = true).assertExists()
        rule.onNodeWithText("保存为新版本").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("试运行（替身）").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("启用").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("不能启用：缺少必需的变量", substring = true).assertExists()
        assertTrue(s.prompts.active(PromptTask.CONTEXT_SENSE).builtin)
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("Explain {{target}} in {{sentence}}."); rule.waitForIdle()
        rule.onNodeWithText("保存为新版本").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("试运行（替身）").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("启用").performScrollTo().performClick(); rule.waitForIdle()
        assertFalse(s.prompts.active(PromptTask.CONTEXT_SENSE).builtin); assertEquals("我的提示词 1", s.prompts.active(PromptTask.CONTEXT_SENSE).name)
        rule.onNodeWithText("改名").performScrollTo().performClick(); rule.waitForIdle()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("考试版"); rule.onNodeWithText("确定").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals("考试版", s.prompts.active(PromptTask.CONTEXT_SENSE).name)
        rule.onNodeWithText("删除这条").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("确认删除").performScrollTo().performClick(); rule.waitForIdle()
        assertTrue(s.prompts.active(PromptTask.CONTEXT_SENSE).builtin)
        rule.onNodeWithText("← 返回").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText(PromptTask.GAME_DETECT.zh).performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("这一项没有变量", substring = true).assertExists()
    }
}
