package app.yejian.english.stage18

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.config.InMemoryVault
import app.yejian.english.domain.game.Depictability
import app.yejian.english.domain.game.GameText
import app.yejian.english.domain.game.GameWord
import app.yejian.english.domain.game.ImagePrompt
import app.yejian.english.domain.game.ImagePromptTemplate
import app.yejian.english.domain.prompts.PromptTask
import app.yejian.english.domain.prompts.TemplateEngine
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** v1.0.21：生图提示词整段可编辑；内置模板与 v1.0.20 逐字节一致；自定义写实模板原样发出。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V1021StyleTest {
    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }
    @After fun reset() { ImagePrompt.styleProvider = { ImagePromptTemplate.BUILTIN } }

    /** v1.0.20 的 ImagePrompt.build / legacy / posRule 原样复刻。 */
    private val Q = 34.toChar().toString()
    private fun v1020PosRule(w: GameWord): String {
        val ps = Depictability.posSet(w.pos); val phrase = w.word.trim().contains(' ')
        return when {
            phrase -> "This is a phrase: show the combined meaning of the whole phrase, not the separate words."
            Depictability.Pos.ADJ in ps && Depictability.Pos.N !in ps -> "This is an adjective: show a side-by-side contrast that makes the quality obvious (for example old versus new)."
            Depictability.Pos.V in ps && Depictability.Pos.N !in ps -> "This is a verb: show one figure clearly in the middle of doing this action; the action is the focus."
            Depictability.Pos.N in ps -> "This is a noun: draw the object itself; do not add people unless the word is a person or a role."
            else -> ""
        }
    }
    private fun v1020(w: GameWord, scene: String, style: String): String {
        val brief = scene.trim()
        if (brief.isNotEmpty()) {
            val sense = GameText.sense(w.zh); val pos = w.pos.trim(); val rule = v1020PosRule(w)
            return "An illustration: " + brief + (if (brief.endsWith(".")) " " else ". ") +
                "It shows the English word " + Q + w.word.trim() + Q + " in exactly the sense " + Q + sense + Q + " (Chinese)" + (if (pos.isNotEmpty()) ", part of speech $pos" else "") + ", and not any other sense of the word. " +
                (if (rule.isNotEmpty()) rule + " " else "") + "If the idea is abstract, show a widely understood symbol or visual metaphor for it." + " " +
                "Do not write the word or any other text in the picture. " + style
        }
        val sense = GameText.sense(w.zh); val pos = w.pos.trim()
        return "An illustration that shows the meaning " + Q + sense + Q + " (Chinese)" + (if (pos.isNotEmpty()) ", part of speech $pos" else "") +
            ", i.e. the English word " + Q + w.word.trim() + Q + " in exactly this sense and not any other sense of the word. " +
            "Show it as a concrete, instantly recognizable picture" + (if (Depictability.posSet(pos).contains(Depictability.Pos.V)) " of someone or something clearly doing this action" else "") +
            ". Do not write the word or any other text in the picture. " + style
    }
    private val words = listOf(
        GameWord("apple", "苹果", "n."), GameWord("apple", "苹果", ""), GameWord("speak", "说", "v."), GameWord("speak", "说；说话", "vt."),
        GameWord("old", "旧的", "adj."), GameWord("look after", "照顾", "v."), GameWord("quickly", "快地", "adv."), GameWord("run", "跑", "n./v."),
        GameWord("bank", "银行；河岸", "n"), GameWord("lead", "带领", "verb"))
    private val scenes = listOf("", "  ", "A red apple on a table.", "A red apple on a table", "A guide leading a group; not the metal")

    @Test fun builtinTemplateIsByteIdenticalToV1020() {
        ImagePrompt.styleProvider = { ImagePromptTemplate.BUILTIN }
        var n = 0
        for (w in words) for (sc in scenes) { assertEquals("$w / $sc", v1020(w, sc, ImagePrompt.STYLE), ImagePrompt.build(w, sc)); n++ }
        assertEquals(words.size * scenes.size, n)
        assertEquals(ImagePromptTemplate.BUILTIN, app.yejian.english.domain.prompts.BuiltinPrompts.text(PromptTask.GAME_IMAGE_STYLE))
    }

    private val realistic = "Style: ultra-realistic photograph, natural lighting, real textures, shot on a DSLR."
    private fun realisticTemplate(): String = ImagePromptTemplate.BUILTIN
        .replace("An illustration", "An image")
        .replace(" {{style}}", "")
        .let { t ->
            val sec = ImagePromptTemplate.parse(t)
            var out = t
            // 画风放到最前面
            out = out.replace(sec[ImagePromptTemplate.SCENE]!!, "{{style}} " + sec[ImagePromptTemplate.SCENE]!!)
            out = out.replace(sec[ImagePromptTemplate.LEGACY]!!, "{{style}} " + sec[ImagePromptTemplate.LEGACY]!!)
            out
        }
        .replace(ImagePrompt.STYLE, realistic)

    @Test fun customRealisticTemplateIsSentExactlyAsRendered() {
        val s = state(); val t = PromptTask.GAME_IMAGE_STYLE
        val tpl = realisticTemplate()
        assertFalse(tpl, tpl.contains("illustration", true))
        val (v, _) = s.prompts.saveAsNewPrompt(t, "写实照片", tpl)
        assertTrue(s.prompts.active(t).builtin) // 保存 ≠ 启用
        assertEquals("需先试运行通过", s.prompts.tryActivate(t, v!!.version))
        s.prompts.markTrialResult(t, v.version, true); assertNull(s.prompts.tryActivate(t, v.version))
        for (sc in listOf("", "A girl speaking.")) for (w in listOf(GameWord("speak", "说", "v."), GameWord("apple", "苹果", "n."))) {
            val sent = s.game.images.prompt(w.copy()).let { ImagePrompt.build(w, sc) }
            assertEquals(ImagePromptTemplate.render(tpl, w, sc), sent)
            assertTrue(sent, sent.startsWith(realistic))
            assertFalse(sent, sent.contains("illustration", true))
        }
    }

    @Test fun legacyStyleOnlyVersionsKeepWorkingAndLeadWithStyle() {
        val s = state(); val t = PromptTask.GAME_IMAGE_STYLE
        val (v, _) = s.prompts.saveAsNewPrompt(t, "", "Style: watercolor, no text.")
        s.prompts.markTrialResult(t, v!!.version, true); assertNull(s.prompts.tryActivate(t, v.version))
        val w = GameWord("apple", "苹果", "n.")
        val p = ImagePrompt.build(w, "A red apple.")
        assertTrue(p, p.startsWith("Style: watercolor, no text. An image: A red apple."))
        assertFalse(p, p.contains("illustration", true))
        assertTrue(ImagePrompt.build(w).startsWith("Style: watercolor, no text. An image that shows"))
        // 展开后的完整模板渲染结果相同
        assertEquals(p, ImagePromptTemplate.render(ImagePromptTemplate.editable(v.text), w, "A red apple."))
    }

    @Test fun requiredVarsForImageTemplate() {
        val t = PromptTask.GAME_IMAGE_STYLE
        assertEquals(setOf("word"), TemplateEngine.missingRequired(t, "@@有画面说明\nhello {{style}}"))
        assertTrue(TemplateEngine.missingRequired(t, "photo of {{sense}}").isEmpty())
        assertTrue(TemplateEngine.missingRequired(t, "Style: watercolor").isEmpty())
        assertTrue(TemplateEngine.check(t, "{{word}} {{foo}}") is app.yejian.english.domain.prompts.TemplateCheck.UnknownVars)
    }

    @Test fun detectionSystemTextIsSentVerbatim() {
        val s = state(); val t = PromptTask.GAME_DETECT
        val custom = "Judge words for a realistic photo. Reply JSON."
        val (v, _) = s.prompts.saveAsNewPrompt(t, "", custom); s.prompts.markTrialResult(t, v!!.version, true); assertNull(s.prompts.tryActivate(t, v.version))
        val msgs = Depictability.messages(listOf(GameWord("apple", "苹果", "n."))).toString()
        assertTrue(msgs, msgs.contains(custom))
        assertEquals(2, Depictability.messages(listOf(GameWord("apple", "苹果", "n."))).size)
    }
}
