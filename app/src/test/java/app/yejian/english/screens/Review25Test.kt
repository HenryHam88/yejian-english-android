package app.yejian.english.screens

import app.yejian.english.domain.game.*
import app.yejian.english.ui.game.galleryItems
import app.yejian.english.ai.CachedImage
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class Review25Test {
    @Test fun oldSettingsAndCustom() {
        val old = GameKv.decPrefs("""{"startLives":5}""")
        assertEquals(5, old.levelRules(0, 5).lives)
        assertTrue(old.levelRules(8, 5).fallSec < old.levelRules(0, 5).fallSec)
        val prefs = old.copy(difficulty = Difficulty.CUSTOM, customLevel = GameSettings(fallSec = 21f, lives = 2))
        val custom = GameKv.decPrefs(GameKv.encPrefs(prefs)).levelRules(8, 3)
        assertEquals(21f, custom.fallSec)
        assertEquals(2, custom.lives)
        assertEquals(3, custom.levelEvery)
        assertEquals(TimerMode.NONE, mistakeSettings(custom).timer)
        assertTrue(mistakeSettings(custom).infiniteLives)
    }

    @Test fun spelling() {
        assertEquals("多写了 e", spellingReason("develope", "develop"))
        assertEquals("漏写了 o", spellingReason("develp", "develop"))
        assertEquals("字母顺序颠倒", spellingReason("aplpe", "apple"))
        assertNull(spellingTarget("bat", setOf("cat", "hat")))
        assertEquals("cat", spellingTarget("cta", setOf("cat", "dog")))
    }

    @Test fun errorSavedAcrossPause() {
        val word = GameWord("apple", "苹果")
        val engine = GameEngine(listOf(word), GameSettings(), 7L)
        repeat(10) { engine.step(.1) }
        engine.onSubmit("aple")
        val snap = GameKv.decSession(GameKv.encSession(engine.snapshot(SessionMeta())))!!
        val restored = GameEngine.restore(snap)
        assertEquals("aple", restored.result().mistakes[word.key]?.typed)
        assertEquals(1, restored.result().perWord.single().wrong)
        assertEquals(0, restored.result().missed)
    }

    @Test fun galleryFilters() {
        val a = CachedImage("a", "Apple", "苹果", at = 1L)
        val b = CachedImage("b", "apply", "申请", at = 2L)
        fun find(q: String, keys: Set<String>? = null, mastery: Int = 0, sort: Int = 0) =
            galleryItems(listOf(a, b), q, keys, mastery, sort) { it == "a" }
        assertEquals(listOf(b, a), find(" APP "))
        assertEquals(listOf(a), find("果"))
        assertEquals(listOf(b), find("", setOf("b")))
        assertTrue(find("果", mastery = 2).isEmpty())
        assertEquals(listOf(a, b), find("", sort = 2))
    }
}
