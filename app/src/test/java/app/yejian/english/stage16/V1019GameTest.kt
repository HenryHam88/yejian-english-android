package app.yejian.english.stage16

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.text.InputType
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.DepictabilityChecker
import app.yejian.english.ai.GameImagePipeline
import app.yejian.english.ai.GameImageService
import app.yejian.english.ai.config.InMemoryVault
import app.yejian.english.data.GameImageCodec
import app.yejian.english.domain.dict.EcdictDictionary
import app.yejian.english.domain.dict.PrimarySense
import app.yejian.english.domain.game.*
import app.yejian.english.game.PlayRequest
import app.yejian.english.ui.game.*
import app.yejian.english.ui.theme.YejianTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** v1.0.19：游戏卡顿、输入框、结算页键盘、虚词不做图片卡、词典常用义、提示词正则。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class V1019GameTest {
    @get:Rule val rule = createComposeRule()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }
    private val words = listOf("apple" to "苹果", "river" to "河", "candle" to "蜡烛", "ladder" to "梯子", "tiger" to "老虎", "bottle" to "瓶子", "pencil" to "铅笔", "kettle" to "水壶")
        .map { (w, z) -> GameWord(w, z, "n.", "", true) }
    private fun art(): Bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFE8E5DF.toInt()) }

    // ———— 1. 卡顿 ————
    @Test fun bakedCardIsCardSizedWithTransparentCorners() {
        val b = GameImageCodec.bakeCard(art(), 160, 22f)
        assertEquals(160, b.width); assertEquals(160, b.height)
        assertEquals(0, android.graphics.Color.alpha(b.getPixel(0, 0)))
        assertEquals(255, android.graphics.Color.alpha(b.getPixel(80, 80)))
        val png = java.io.ByteArrayOutputStream().also { art().compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val d = GameImageCodec.decodeCard(png, 160, 22f)!!
        assertEquals(160, d.width)
    }

    @Test fun noImageDecodeDuringPlayAndWarmUpDoesNotAdvanceClock() {
        val bitmaps = Array<Bitmap?>(words.size) { i -> if (i % 2 == 0) GameImageCodec.bakeCard(art(), 160, 22f) else null }
        val e = GameEngine(words, GameSettings(accelerate = false, fallSec = 6f, spawnSec = 0.6f, maxOnScreen = 5, imagePct = 100, lives = 9), 7L) { i -> bitmaps[i] != null }
        val r = GameRenderer(e, GamePalette(true), 2f, 2f, bitmaps)
        val out = Bitmap.createBitmap(720, 1200, Bitmap.Config.ARGB_8888); val c = Canvas(out)
        val before = GameImageCodec.decodes.get()
        r.warmFrames = WARM_FRAMES
        repeat(WARM_FRAMES) { r.draw(c, 720f, 1200f) }
        assertEquals(0, r.warmFrames); assertEquals(0.0, e.realT, 0.0)
        repeat(60 * 20) { k -> e.step(1.0 / 60); if (k % 90 == 30) e.mostUrgent()?.let { w -> e.onInput(w.word) }; r.draw(c, 720f, 1200f) }
        assertTrue(e.evCorrect > 0 || e.evMiss > 0)
        assertEquals("玩的过程中不应再解码图片", before, GameImageCodec.decodes.get())
    }

    @Test fun playScreenRecompositionsBounded() {
        val s = state()
        val req = PlayRequest(words, GameSettings(accelerate = false, fallSec = 8f, spawnSec = 1f, imagePct = 0, lives = 9), SessionMeta(SessionMeta.MODE_FREE, "自由模式"))
        GamePerf.playCompositions = 0
        rule.mainClock.autoAdvance = false // 帧循环一直在跑：手动推进时钟
        rule.setContent { YejianTheme(true) { GamePlayRoute(s, req) {} } }
        val t0 = System.currentTimeMillis()
        while (GamePerf.playCompositions == 0) { rule.mainClock.advanceTimeBy(100); Thread.sleep(20); if (System.currentTimeMillis() - t0 > 30_000) fail("没进入游戏") }
        rule.mainClock.advanceTimeBy(1_000)
        val start = GamePerf.playCompositions
        // 后台一直在画图：进度不停变化，不应让正在玩的界面重组
        for (i in 1..40) {
            s.game.images.progress.value = GameImageService.Progress(running = true, done = i, total = 40)
            s.game.prep.state.value = GameImagePipeline.State(GameImagePipeline.Stage.DRAW, 40, 40, i, 40)
            rule.mainClock.advanceTimeBy(50)
        }
        rule.mainClock.advanceTimeBy(3_000)
        val grew = GamePerf.playCompositions - start
        assertTrue("玩的时候重组了 " + grew + " 次", grew <= 3)
    }

    @Test fun sfxPlaysOffMainThread() {
        val sfx = GameSfx(); sfx.prepareAsync()
        val t0 = System.nanoTime(); repeat(50) { sfx.play(GameSfx.Sfx.CORRECT) }
        assertTrue((System.nanoTime() - t0) / 1e6 < 200)
        sfx.release(); sfx.play(GameSfx.Sfx.WRONG) // 释放后再调也不崩
    }

    @Test fun fpsLabelShowsLongestFrame() {
        val l = fpsLabel(58, 60, 2, 9, 41.7, 88.2)
        assertTrue(l.contains("最长 41ms")); assertTrue(l.contains("累计 88ms"))
    }

    // ———— 2. 输入框 ————
    @Test fun inputForcesAsciiEnglishNoSuggestions() {
        val v = EditText(ctx); configureGameInput(v)
        assertTrue(v.imeOptions and EditorInfo.IME_FLAG_FORCE_ASCII != 0)
        assertTrue(v.imeOptions and EditorInfo.IME_FLAG_NO_EXTRACT_UI != 0)
        assertEquals("en", v.imeHintLocales!!.get(0).language)
        assertEquals(InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, v.inputType and InputType.TYPE_MASK_VARIATION)
        assertTrue(v.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0)
        assertFalse(v.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT != 0)
        val info = EditorInfo(); v.onCreateInputConnection(info)
        assertTrue(info.imeOptions and EditorInfo.IME_FLAG_FORCE_ASCII != 0)
    }

    @Test fun delayedClearOnlyWhenUnchanged() {
        val v = EditText(ctx); configureGameInput(v)
        v.setText("lader"); clearIfUnchanged(v, "lader", false); assertEquals("", v.text.toString())
        v.setText("lader"); val was = v.text.toString(); v.setText("ap") // 450ms 内已经开始打下一个词
        clearIfUnchanged(v, was, false); assertEquals("ap", v.text.toString())
        v.setText("lader"); clearIfUnchanged(v, "lader", true); assertEquals("lader", v.text.toString())
    }

    @Test fun matchClearFinishesComposing() {
        val v = EditText(ctx); configureGameInput(v)
        v.setText("apple"); BaseInputConnection.setComposingSpans(v.text)
        assertTrue(BaseInputConnection.getComposingSpanStart(v.text) >= 0)
        clearMatched(v)
        assertEquals("", v.text.toString()); assertEquals(-1, BaseInputConnection.getComposingSpanStart(v.text))
        v.append("b"); assertEquals("b", v.text.toString())
    }

    @Test fun matchingRulesUnchanged() {
        val e = GameEngine(words, GameSettings(accelerate = false, fallSec = 6f, spawnSec = 0.3f, maxOnScreen = 5, imagePct = 0, lives = 9), 3L) { false }
        e.setViewport(720f, 1150f, 88f, 2f); repeat(120) { e.step(1.0 / 60) }
        val w = e.mostUrgent()!!
        assertFalse(e.onInput(w.word.dropLast(1)))
        assertTrue(e.onInput(w.word))
    }

    // ———— 3. 结算页收起键盘 ————
    @Test fun resultsHideKeyboard() {
        val s = state()
        val r = GameResult(100, 4, 1, 1, 0.8f, 30_000, 1, true, "CLEARED", 3, 1, emptyList(), emptyList())
        val req = PlayRequest(words, GamePresets.campaign(1, 8), SessionMeta(SessionMeta.MODE_FREE, "自由模式"))
        var show by mutableStateOf(false)
        var edit: EditText? = null
        rule.setContent { YejianTheme(false) { if (!show) AndroidView({ c -> EditText(c).also { edit = it } }, Modifier.fillMaxSize()) else GameResultsScreen(s, req, r) {} } }
        rule.waitForIdle()
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        rule.runOnUiThread { edit!!.requestFocus(); imm.showSoftInput(edit, 0) }
        assertTrue(shadowOf(imm).isSoftInputVisible)
        show = true; rule.waitForIdle()
        assertFalse(shadowOf(imm).isSoftInputVisible)
    }

    // ———— 4a. 虚词不做图片卡 ————
    @Test fun functionWordsNeverPictureCards() {
        for (x in listOf("else" to "a.", "otherwise" to "adv.", "anyway" to "adv.", "instead" to "adv.", "someone" to "pron.", "everything" to "pron.", "several" to "a.", "whenever" to "conj."))
            assertTrue(x.first, Depictability.ruleNo(GameWord(x.first, "别的", x.second)))
        assertFalse(Depictability.ruleNo(GameWord("apple", "苹果", "n.")))
        val els = GameWord("else", "别的, 其他的", "a.")
        val cachedYes = DepictVerdict(els.key, "else", true, "能画", byModel = true, zh = "别的")
        assertFalse(GameImagePick.allowed(els, cachedYes))
        assertTrue(GameImagePick.allowed(GameWord("apple", "苹果", "n."), null))
        // 检测：缓存里旧的「能画」、已经有图，都盖不过规则
        val rep = runBlocking { DepictabilityChecker({ null }).check(listOf(els, GameWord("apple", "苹果", "n.")), mapOf(els.key to cachedYes), hasImage = { true }) }
        assertFalse(rep.verdicts.first { it.word == "else" }.depictable)
        assertTrue(rep.verdicts.first { it.word == "apple" }.depictable)
    }

    // ———— 4b. 词典常用义 ————
    private val dict by lazy { EcdictDictionary.load(File("src/main/assets/dict/ecdict-core.tsv.gz").inputStream(), File("src/main/assets/dict/forms.tsv.gz").inputStream()) }
    @Test fun primarySenseCommonPos() {
        fun p(w: String) = PrimarySense.pick(dict.lookup(w))!!
        assertEquals("prep", p("along").pos); assertTrue(p("along").senses[0].zh.startsWith("沿着"))
        assertEquals("n", p("past").pos); assertTrue(p("past").senses[0].zh.startsWith("过去"))
        assertEquals("n", p("round").pos); assertTrue(p("round").senses[0].zh.startsWith("圆"))
        assertEquals("n", p("inside").pos); assertTrue(p("inside").senses[0].zh.startsWith("内部"))
        assertEquals("a", p("else").pos); assertTrue(p("else").senses[0].zh.startsWith("别的"))
        assertEquals("n", p("apple").pos)
    }
    @Test fun dictionaryDerivedMeaningUpgradedOthersKept() {
        fun m(e: app.yejian.english.domain.dict.DictEntry?) = e?.let { GameMeanings.Meaning(it.senses[0].zh, it.pos) }
        val first = { l: String -> m(dict.lookup(l).firstOrNull()) }; val prim = { l: String -> m(PrimarySense.pick(dict.lookup(l))) }
        val out = GameMeanings.preferPrimary(listOf(GameWord("along", "平行地, 向前", "adv"), GameWord("along", "向前走", "adv."), GameWord("past", "过去, 昔时, 往事, 早年经历, 过去时", "n"),
            GameWord("inside", "在里面（语境义）", "adv.")), first, prim)
        assertEquals("沿着", out[0].zh); assertEquals("prep", out[0].pos)
        assertEquals("向前走", out[1].zh) // 用户 / 语境义不动
        assertEquals("过去, 昔时, 往事, 早年经历, 过去时", out[2].zh)
        assertEquals("在里面（语境义）", out[3].zh)
    }
    @Test fun appFillsGameMeaningsWithCommonSense() {
        val s = state()
        s.dict.full = dict
        val out = s.fillGameMeanings(listOf(GameWord("along", "", ""), GameWord("along", "平行地, 向前", "adv"), GameWord("round", "", "")))
        assertEquals("沿着", out[0].zh); assertEquals("沿着", out[1].zh); assertTrue(out[2].zh.startsWith("圆"))
    }

    // ———— 5. 提示词：Android 的正则（ICU）不接受没转义的右花括号 ————
    @Test fun noUnescapedClosingBraceInRegexes() {
        val bad = ArrayList<String>()
        val lit = Regex("Regex\\(\"((?:[^\"\\\\]|\\\\.)*)\"")
        File("src/main/java").walkTopDown().filter { it.extension == "kt" }.forEach { f -> f.readLines().forEachIndexed { i, line ->
            lit.findAll(line).forEach { m -> if (hasBareBrace(m.groupValues[1])) bad += f.name + ":" + (i + 1) + " " + m.value } } }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
        assertEquals(setOf("target", "sentence"), app.yejian.english.domain.prompts.TemplateEngine.vars("Explain {{target}} in {{ sentence }}"))
    }
    /** Kotlin 源码里的字符串（\\ 表示一个反斜杠）：字符类外面、不属于 {n,m} 量词的右花括号算「没转义」。 */
    private fun hasBareBrace(src: String): Boolean {
        val s = src.replace("\\\\", "\\"); var i = 0; var inClass = false; var inQuant = false
        while (i < s.length) { val ch = s[i]
            when {
                ch == '\\' -> i++
                inClass -> if (ch == ']') inClass = false
                ch == '[' -> inClass = true
                ch == '{' -> inQuant = true
                ch == '}' -> if (inQuant) inQuant = false else return true
            }
            i++ }
        return false
    }


    // ———— 4. 「抽象词也配图」 ————
    @Test fun abstractToggle() {
        val freedom = GameWord("freedom", "自由", "n."); val reason = GameWord("reason", "理由", "n.")
        val vReason = DepictVerdict(reason.key, "reason", false, "抽象概念，难以画出", byModel = true, zh = "理由")
        assertTrue(Depictability.isAbstract(freedom, null)); assertTrue(Depictability.isAbstract(reason, vReason))
        // 打开（默认）：和以前一样——按检测结论；全部出图时出图
        assertTrue(GameImagePick.allowed(freedom, null, force = true, abstractOk = true))
        // 关掉：抽象词一律中文卡，全部出图也不出
        assertFalse(GameImagePick.allowed(freedom, null, force = true, abstractOk = false))
        assertFalse(GameImagePick.allowed(reason, vReason, force = true, abstractOk = false))
        assertTrue(GameImagePick.allowed(GameWord("apple", "苹果", "n."), null, force = false, abstractOk = false))
        // 虚词：全部出图也不出
        assertFalse(GameImagePick.allowed(GameWord("else", "别的", "a."), null, force = true, abstractOk = true))
        assertEquals(listOf("apple"), GameImagePick.drawable(listOf(GameWord("apple", "苹果", "n."), freedom, GameWord("along", "沿着", "prep.")), emptyMap(), false).map { it.word })
        val s = state(); assertTrue(s.game.prefs.value.abstractImages)
        s.game.updatePrefs { it.copy(abstractImages = false) }
        assertFalse(GameKv.decPrefs(GameKv.encPrefs(s.game.prefs.value)).abstractImages)
    }

    // ———— 9. 开局红心 ————
    @Test fun startLivesApplied() {
        val base = GamePresets.campaign(1, 8)
        assertEquals(base, StartLives.apply(base, StartLives.DEFAULT))
        assertEquals(10, StartLives.apply(base, 10).lives)
        assertEquals(42, StartLives.apply(base, 42).sanitized().lives)
        val inf = StartLives.apply(base, StartLives.INFINITE); assertTrue(inf.infiniteLives)
        // 无限：漏很多个也不结束，心数不变
        val e = GameEngine(words, inf.copy(accelerate = false, fallSec = 2f, spawnSec = 0.5f, maxOnScreen = 5, imagePct = 0, levelEvery = 1000), 9L) { false }
        e.setViewport(720f, 1150f, 88f, 2f); repeat(60 * 30) { e.step(1.0 / 60) }
        assertTrue(e.missed >= 5); assertNotEquals(GameEngine.Outcome.FAILED, e.outcome); assertEquals(inf.lives, e.lives)
        // 1 颗：漏一个就结束
        val e1 = GameEngine(words, StartLives.apply(base, 1).copy(accelerate = false, fallSec = 2f, spawnSec = 0.5f, imagePct = 0), 9L) { false }
        e1.setViewport(720f, 1150f, 88f, 2f); repeat(60 * 10) { e1.step(1.0 / 60) }
        assertTrue(e1.finished); assertEquals(GameEngine.Outcome.FAILED, e1.outcome)
        // 持久化
        val s = state(); assertEquals(StartLives.DEFAULT, s.game.prefs.value.startLives)
        s.game.updatePrefs { it.copy(startLives = StartLives.INFINITE) }
        assertEquals(StartLives.INFINITE, GameKv.decPrefs(GameKv.encPrefs(s.game.prefs.value)).startLives)
        // 画「∞」不崩
        GameRenderer(e, GamePalette(true), 2f, 2f, arrayOfNulls(words.size)).draw(Canvas(Bitmap.createBitmap(720, 1200, Bitmap.Config.ARGB_8888)), 720f, 1200f)
    }
    @Test fun startLivesPickerUi() {
        var v = StartLives.DEFAULT
        rule.setContent { YejianTheme(false) { var x by remember { mutableIntStateOf(v) }; app.yejian.english.ui.game.StartLivesPicker(x) { x = it; v = it } } }
        rule.onNodeWithText("无限").performClick(); rule.waitForIdle(); assertEquals(StartLives.INFINITE, v)
        rule.onNodeWithText("5").performClick(); rule.waitForIdle(); assertEquals(5, v)
        rule.onNodeWithText("自定义").performClick(); rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextReplacement("27"); rule.waitForIdle(); assertEquals(27, v)
        rule.onNode(hasSetTextAction()).performTextReplacement("0"); rule.waitForIdle(); assertEquals(27, v)
    }
}
