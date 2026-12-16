package app.yejian.english.stage14

import app.yejian.english.ai.*
import app.yejian.english.domain.game.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** v1.0.16：画面说明（scene）解析、带画面说明的生图提示词、文章原句送检测、「用新提示词重画」只在成功时替换。 */
class V1016BriefTest {
    private fun w(word: String, zh: String = "中文" + word, pos: String = "n.", ex: String = "") = GameWord(word, zh, pos, ex)
    private fun tmp(): File = java.nio.file.Files.createTempDirectory("v1016").toFile()
    private val model = CheckModel(ConfiguredSenseAi.Target("http://x", "k", "m", "openai", null, false), "p" + java.util.UUID.randomUUID(), 3)
    private fun imgModel() = ImageModel("http://x", "k", "img-" + java.util.UUID.randomUUID(), "p", 2)
    private val png = byteArrayOf(1, 2, 3, 4)

    @Test fun parseReadsScene() {
        val words = listOf(w("lead", "带领", "v."), w("apple", "苹果"))
        val r = Depictability.parse("""{"items":[{"i":1,"word":"lead","depictable":true,"reason":"动作","scene":"A guide walking ahead of a small group, pointing the way forward; not the metal."},
            {"i":2,"word":"apple","depictable":true,"reason":"水果","brief":"A single red apple."}]}""", words)
        assertEquals("A guide walking ahead of a small group, pointing the way forward; not the metal.", r[0]!!.scene)
        assertEquals("A single red apple.", r[1]!!.scene)
        val v = Depictability.combine(words[0], r[0])
        assertEquals(r[0]!!.scene, v.scene, "画面说明要存进检测结果")
    }

    @Test fun parseWithoutSceneStaysEmptyAndOldPromptIsUsed() {
        val words = listOf(w("apple", "苹果"))
        val r = Depictability.parse("""{"items":[{"i":1,"word":"apple","depictable":true,"reason":"水果"}]}""", words)
        assertTrue(r[0]!!.depictable); assertEquals("", r[0]!!.scene)
        val legacy = Depictability.parse("""{"items":[{"word":"apple","depictable":true}]}""", words)
        assertEquals("", legacy[0]!!.scene)
        val p = ImagePrompt.build(words[0], r[0]!!.scene)
        assertEquals(ImagePrompt.build(words[0]), p, "没有画面说明时用旧提示词")
        assertTrue(p.startsWith("An illustration that shows the meaning \"苹果\""))
    }

    @Test fun sceneIsPersistedWithDepictCache() {
        val v = DepictVerdict("lead|带领", "lead", true, "动作", true, "", "A guide leading a group.")
        val enc = GameKv.encDepict(mapOf(v.key to v))
        assertEquals("A guide leading a group.", GameKv.decDepict(enc)[v.key]!!.scene)
        val old = """{"apple|苹果":{"key":"apple|苹果","word":"apple","depictable":true,"reason":"r","byModel":true}}"""
        assertEquals("", GameKv.decDepict(old)["apple|苹果"]!!.scene, "旧缓存没有 scene 也能读")
    }

    @Test fun promptIncludesBriefAndPosRuleAndKeepsStyle() {
        val brief = "A guide walking ahead of a group, pointing forward; not the metal."
        val verb = ImagePrompt.build(w("lead", "带领", "v."), brief)
        assertTrue(verb.contains(brief)); assertTrue(verb.contains("This is a verb")); assertTrue(verb.endsWith(ImagePrompt.STYLE))
        assertTrue(ImagePrompt.build(w("apple", "苹果", "n."), "A red apple.").contains("draw the object itself"))
        assertTrue(ImagePrompt.build(w("old", "旧的", "adj."), "An old shoe beside a new shoe.").contains("side-by-side contrast"))
        assertTrue(ImagePrompt.build(w("look after", "照顾", "v."), "A nurse caring for a child.").contains("combined meaning"))
        assertTrue(verb.contains("ABSOLUTELY NO text"))
    }

    @Test fun detectionRequestAsksForSceneAndSendsContextSentence() = runBlocking {
        assertTrue(Depictability.SYSTEM.contains("\"scene\""))
        assertTrue(Depictability.SYSTEM.contains("side-by-side contrast"))
        val sent = CopyOnWriteArrayList<String>()
        val ck = DepictabilityChecker({ model }, callerOf = { _ -> { msgs -> sent += msgs[1].jsonObject["content"]!!.jsonPrimitive.content
            """{"items":[{"i":1,"word":"lead","depictable":true,"reason":"动作","scene":"A teacher leading children across a street."}]}""" } })
        val rep = ck.check(listOf(w("lead", "带领", "v.", "The teacher will lead the children across the street.")))
        assertTrue(sent.single().contains("sentence: The teacher will lead the children across the street."), sent.single())
        assertEquals("A teacher leading children across a street.", rep.verdicts.single().scene)
    }

    @Test fun redrawAllReplacesOnlyOnSuccess() = runBlocking {
        val cache = ImageCache(tmp()).also { it.load() }
        val a = w("apple", "苹果"); val b = w("lead", "带领", "v.")
        cache.put(a, byteArrayOf(9)); cache.put(b, byteArrayOf(8))
        val prompts = CopyOnWriteArrayList<String>()
        val svc = GameImageService(cache, { imgModel() }, CoroutineScope(SupervisorJob() + Dispatchers.Default),
            generatorOf = { ImageGenerator { p -> prompts += p; if (p.contains("\"lead\"")) throw IllegalStateException("模型拒绝生成") else png } },
            policy = RetryPolicy(maxRetries = 0, baseDelayMs = 1, maxDelayMs = 2))
        svc.prompt = { x -> ImagePrompt.build(x, if (x.word == "apple") "A red apple." else "") }
        var briefed = 0
        svc.redrawAll(listOf(a, b)) { briefed++ }!!.join()
        assertEquals(1, briefed)
        val rp = svc.redraw.value
        assertFalse(rp.running); assertEquals(2, rp.done); assertEquals(1, rp.replaced); assertEquals(1, rp.failures.size)
        assertArrayEquals(png, cache.bytes(a.key), "成功的换成新图")
        assertArrayEquals(byteArrayOf(8), cache.bytes(b.key), "失败的保留旧图")
        assertTrue(prompts.any { it.contains("A red apple.") })
    }

    @Test fun redrawOneKeepsOldImageOnFailure() = runBlocking {
        val cache = ImageCache(tmp()).also { it.load() }
        val a = w("apple", "苹果"); cache.put(a, byteArrayOf(9))
        val fail = GameImageService(cache, { imgModel() }, CoroutineScope(SupervisorJob()), generatorOf = { ImageGenerator { throw IllegalStateException("x") } },
            policy = RetryPolicy(maxRetries = 0, baseDelayMs = 1, maxDelayMs = 2))
        assertTrue(fail.redrawOne(a).isFailure)
        assertArrayEquals(byteArrayOf(9), cache.bytes(a.key))
        val ok = GameImageService(cache, { imgModel() }, CoroutineScope(SupervisorJob()), generatorOf = { ImageGenerator { png } })
        assertTrue(ok.redrawOne(a).isSuccess)
        assertArrayEquals(png, cache.bytes(a.key))
    }

    @Test fun refreshBriefsAsksCachedWordsAgain() = runBlocking {
        val words = listOf(w("apple", "苹果"))
        val cache = mapOf(words[0].key to DepictVerdict(words[0].key, "apple", true, "ok", byModel = true))
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val ck = DepictabilityChecker({ model }, callerOf = { _ -> { _ -> asked.incrementAndGet(); """{"items":[{"i":1,"word":"apple","depictable":true,"reason":"r","scene":"A red apple."}]}""" } })
        assertEquals("", ck.check(words, cache).verdicts.single().scene); assertEquals(0, asked.get())
        assertEquals("A red apple.", ck.check(words, cache, refreshBriefs = true).verdicts.single().scene); assertEquals(1, asked.get())
    }
}
