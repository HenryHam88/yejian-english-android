package app.yejian.english

import app.yejian.english.domain.game.*
import app.yejian.english.domain.prompts.*
import org.junit.Assert.*
import org.junit.Test

class Review25PictureTest {
    @Test fun renderBothPaths() {
        for (choice in PicturePresets.styles) {
            for ((word, zh) in listOf("bank" to "银行", "bank" to "河岸", "take off" to "起飞", "bat" to "蝙蝠")) {
                for (scene in listOf("", "A visible clue.")) {
                    val prompt = ImagePromptTemplate.render(choice.text, GameWord(word, zh), scene)
                    assertTrue(zh in prompt && word in prompt && scene in prompt)
                    assertFalse("{{" in prompt || "@@" in prompt)
                    if (zh == "河岸") assertFalse("银行" in prompt)
                    if (choice.title == "写实摄影") assertFalse(prompt.contains("illustration", true))
                }
            }
        }
    }

    @Test fun switchAndReload() {
        val pc = PromptCenter()
        for (t in listOf(PromptTask.GAME_DETECT, PromptTask.GAME_IMAGE_STYLE)) {
            val options = PicturePresets.choices(t)
            repeat(2) { for (p in options) {
                assertNull(PicturePresets.use(pc, t, p))
                assertEquals(p.text, pc.active(t).text)
            } }
            assertEquals(options.size + 1, pc.versions(t).size)
            val copy = PromptCenter().apply { import(pc.export()) }
            assertEquals(options.last().text, copy.active(t).text)
        }
    }

    @Test fun ambiguousRepliesAreNotCachedAgainstTheFirstWord() {
        val batch = listOf(GameWord("bank","银行"), GameWord("bank","河岸"), GameWord("apple", "苹果"))
        val raw = """[{"word":"bank","depictable":true,"scene":"river"},{"word":"apple","depictable":true}]"""
        assertEquals(setOf(2), Depictability.parse(raw, batch).keys)
        val duplicate = """[{"i":1,"word":"bank","depictable":true},{"i":1,"word":"bank","depictable":false}]"""
        assertTrue(Depictability.parse(duplicate, batch).isEmpty())
        val mismatch = """[{"i":1,"word":"apple","depictable":true}]"""
        assertTrue(Depictability.parse(mismatch, batch).isEmpty())
    }

    @Test fun homographsKeepDistinctScenes() {
        val words = listOf(GameWord("bank","银行"), GameWord("bank","河岸"))
        val raw = """{"items":[{"i":2,"word":"bank","depictable":true,"scene":"river"},{"i":1,"word":"bank","depictable":true,"scene":"teller"}]}"""
        val parsed = Depictability.parse(raw, words)
        assertEquals("teller", parsed[0]?.scene)
        assertEquals("river", parsed[1]?.scene)
    }
}