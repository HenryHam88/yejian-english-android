package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.GameImageService
import app.yejian.english.ai.config.InMemoryVault
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.game.*
import app.yejian.english.domain.text.ImportDraft
import app.yejian.english.game.GameScreen
import app.yejian.english.game.PlayRequest
import app.yejian.english.ui.*
import app.yejian.english.ui.game.*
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
import java.io.File

/** v1.0.14 拼写游戏：各页面 360dp 深色 / 浅色截图（JVM 上 Robolectric 渲染，不是真机）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1000dp-xhdpi")
class V1014Screens {
    @get:Rule val rule = createComposeRule()

    private val words = listOf(
        GameWord("apple", "苹果", "n.", "She ate an apple after lunch.", true), GameWord("river", "河；江", "n.", "The river runs through the town.", true),
        GameWord("candle", "蜡烛", "n.", "", true), GameWord("ladder", "梯子", "n.", "", false), GameWord("swim", "游泳", "v.", "", true),
        GameWord("freedom", "自由", "n.", "", true), GameWord("quickly", "快地；迅速地", "adv.", "", true), GameWord("although", "虽然；尽管", "conj.", "", false),
        GameWord("umbrella", "雨伞", "n.", "", true), GameWord("bicycle", "自行车", "n.", "", true), GameWord("importance", "重要性", "n.", "", true),
        GameWord("garden", "花园", "n.", "", false), GameWord("whisper", "低语；耳语", "v.", "", true), GameWord("bottle", "瓶子", "n.", "", true),
        GameWord("pencil", "铅笔", "n.", "", true), GameWord("tiger", "老虎", "n.", "", true), GameWord("bridge", "桥", "n.", "", false),
        GameWord("lantern", "灯笼；提灯", "n.", "", true), GameWord("harvest", "收获；收割", "n.", "", true), GameWord("kettle", "水壶", "n.", "", true),
        GameWord("feather", "羽毛", "n.", "", true), GameWord("anchor", "锚", "n.", "", true), GameWord("island", "岛", "n.", "", true),
        GameWord("compass", "指南针", "n.", "", true), GameWord("violin", "小提琴", "n.", "", true), GameWord("glacier", "冰川", "n.", "", true),
        GameWord("helmet", "头盔", "n.", "", true), GameWord("puzzle", "拼图；谜", "n.", "", true), GameWord("orbit", "轨道", "n.", "", true),
        GameWord("pillow", "枕头", "n.", "", true), GameWord("saddle", "马鞍", "n.", "", true), GameWord("wallet", "钱包", "n.", "", true),
        GameWord("thunder", "雷", "n.", "", true), GameWord("carrot", "胡萝卜", "n.", "", true), GameWord("dolphin", "海豚", "n.", "", true))

    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }

    private fun save(name: String, dark: Boolean) {
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("../screenshots").apply { mkdirs() }
        File(dir, name + (if (dark) "-dark" else "-light") + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun shoot(name: String, dark: Boolean, padded: Boolean = true, before: () -> Unit = {}, content: @Composable () -> Unit) {
        rule.setContent { YejianTheme(dark) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) {
            Box(if (padded) Modifier.padding(horizontal = 20.dp) else Modifier) { content() } } } }
        rule.waitForIdle(); before(); save(name, dark)
    }
    private fun waitText(t: String) = rule.waitUntil(30_000) { rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }

    /** 程序画的简单平面图（代替 AI 图）：暖灰底 + 一个圆形主体。 */
    private fun fakeArt(color: Int, size: Int = 240): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        c.drawColor(0xFFE8E5DF.toInt()); val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        c.drawCircle(size / 2f, size / 2f + 8, size * 0.3f, p); p.color = 0xFF5A4A3A.toInt(); c.drawRect(size / 2f - 4, size * 0.12f, size / 2f + 4, size * 0.26f, p)
        return b
    }
    private fun png(b: Bitmap): ByteArray = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    private val artColors = intArrayOf(0xFFC8553D.toInt(), 0xFF4F7C8A.toInt(), 0xFFD9B36A.toInt(), 0xFF8A6F5A.toInt(), 0xFF6E8B5E.toInt(), 0xFF9A6B8F.toInt())

    private fun seedProgress(s: AppState): SavedList {
        val l = s.game.saveList("高考核心词", words, 10, now = 1)
        fun res(stars: Int, score: Int) = GameResult(score, 9, 1, 0, 0.9f, 95_000, stars, true, "CLEARED", 6, 1, emptyList(),
            words.take(8).map { WordOutcome(it.key, it.word, 1, 0) })
        s.game.recordResult(SessionMeta(SessionMeta.MODE_CAMPAIGN, "词单闯关", l.id, 0), res(3, 412), 1_734_000_000_000)
        s.game.recordResult(SessionMeta(SessionMeta.MODE_CAMPAIGN, "词单闯关", l.id, 1), res(2, 356), 1_734_100_000_000)
        s.game.recordResult(SessionMeta(SessionMeta.MODE_FREE, "自由模式"), res(0, 188).copy(cleared = false, outcome = "FAILED", accuracy = 0.55f, wrongWords = words.subList(4, 7)), 1_734_200_000_000)
        return l
    }

    // ———— 游戏页（含底部导航） ————
    private fun hub(dark: Boolean) {
        val s = state(); seedProgress(s)
        shoot("game-hub", dark, padded = false) { AppRoot(s) }
        rule.onNodeWithText("游戏").performClick(); waitText("词单闯关"); save("game-hub", dark)
    }
    @Test fun hubDark() = hub(true)
    @Test fun hubLight() = hub(false)

    // ———— 选词 ————
    private fun picker(dark: Boolean) {
        val s = state(); val l = s.game.saveList("考研词", words, 10)
        s.game.go(GameScreen.Picker("list", listId = l.id))
        shoot("game-word-picker", dark) { GameTab(s) }
        waitText("已选 "); rule.waitUntil(30_000) { rule.onAllNodesWithText("加载中", substring = true).fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("只选生词").performClick(); save("game-word-picker", dark)
    }
    @Test fun pickerDark() = picker(true)
    @Test fun pickerLight() = picker(false)

    // ———— 画不出来的词 ————
    private fun depict(dark: Boolean) {
        val v = listOf(DepictVerdict("a", "freedom", false, "抽象概念，难以画出", true, "自由"), DepictVerdict("b", "quickly", false, "副词，没有具体形象", false, "快地"),
            DepictVerdict("c", "although", false, "连词，没有具体形象", false, "虽然"), DepictVerdict("d", "importance", false, "抽象名词，难以画出", false, "重要性"),
            DepictVerdict("e", "whisper", false, "动作不直观，图上难区分", true, "低语"))
        shoot("game-depict-notice", dark, padded = false) { DepictNotice(v, null, {}, {}, {}) }
    }
    @Test fun depictDark() = depict(true)
    @Test fun depictLight() = depict(false)

    // ———— 开局前补图 ————
    private fun prep(dark: Boolean) {
        val fails = listOf(GameImageService.Failure("k1", "thunder", "模型拒绝生成（内容审核）"), GameImageService.Failure("k2", "orbit", "HTTP 503：服务繁忙，已重试 4 次"))
        shoot("game-pregen-progress", dark, padded = false) { PrepScreen(app.yejian.english.ai.GameImagePipeline.State(app.yejian.english.ai.GameImagePipeline.Stage.DRAW, 30, 30, 12, 30, words = listOf(GameWord("thunder", "雷", "n."), GameWord("orbit", "轨道", "n."))), fails, waiting = false, onSkip = {}, onStart = {}, onBack = {}) }
    }
    @Test fun prepDark() = prep(true)
    @Test fun prepLight() = prep(false)

    // ———— 游戏中（爆裂进行中，下方留出输入法） ————
    private fun play(dark: Boolean) {
        val s = state()
        val ws = words.take(12)
        val bitmaps = Array<Bitmap?>(ws.size) { i -> if (i % 3 == 1) fakeArt(artColors[i % artColors.size], 160) else null }
        val e = GameEngine(ws, GameSettings(accelerate = false, fallSec = 12f, spawnSec = 1.4f, maxOnScreen = 4, imagePct = 100, levelEvery = 20, lives = 3, zhShowExample = true), 11L) { i -> bitmaps[i] != null }
        e.setViewport(720f, 1150f, 88f, 2f)
        repeat(60 * 6) { e.step(1.0 / 60) }
        val f = e.cards.filter { it.active && it.state == GameEngine.CardState.FALLING }.sortedBy { it.seq }
        e.onInput(ws[f[0].word].word); repeat(4) { e.step(1.0 / 60) }; e.onInput(ws[f[1].word].word)
        repeat(7) { e.step(1.0 / 60) }; e.onSubmit("lader")
        repeat(4) { e.step(1.0 / 60) }
        shoot("game-play", dark, padded = false) { GamePlayScreen(s, e, bitmaps, SessionMeta(SessionMeta.MODE_CAMPAIGN, "词单闯关", null, 2), autoRun = false, fakeIme = 270.dp) }
    }
    @Test fun playDark() = play(true)
    @Test fun playLight() = play(false)

    // ———— 结算 ————
    private fun results(dark: Boolean) {
        val s = state(); val l = s.game.saveList("高考核心词", words, 10)
        val r = GameResult(486, 9, 1, 2, 0.75f, 102_000, 2, true, "CLEARED", 6, 1, listOf(words[3], words[6]), emptyList())
        val req = PlayRequest(words.take(10), GamePresets.campaign(1, 10), SessionMeta(SessionMeta.MODE_CAMPAIGN, "词单闯关", l.id, 0))
        shoot("game-results", dark, padded = false) { GameResultsScreen(s, req, r) {} }
        rule.mainClock.advanceTimeBy(4_000); save("game-results", dark)
    }
    @Test fun resultsDark() = results(true)
    @Test fun resultsLight() = results(false)

    // ———— 关卡地图 ————
    private fun map(dark: Boolean) {
        val s = state(); val l = seedProgress(s); s.game.go(GameScreen.Map(l.id))
        shoot("game-level-map", dark) { GameTab(s) }
    }
    @Test fun mapDark() = map(true)
    @Test fun mapLight() = map(false)

    // ———— 自由模式设置 + 自定义预设 ————
    private fun setup(dark: Boolean) {
        val s = state(); s.game.saveCustomPreset("通勤快练", GameSettings(fallSec = 8f, lives = 2, imagePct = 60))
        s.game.go(GameScreen.Setup(words))
        shoot("game-free-setup", dark) { GameTab(s) }
        rule.onNodeWithText("通勤快练").performClick(); save("game-free-setup", dark)
        rule.onNodeWithText("图片卡占比").performScrollTo(); save("game-free-setup-2", dark)
    }
    @Test fun setupDark() = setup(true)
    @Test fun setupLight() = setup(false)

    // ———— 单词配图 ————
    private fun gallery(dark: Boolean) {
        val s = state(); s.gameImageCache.load()
        words.take(11).forEachIndexed { i, w -> s.gameImageCache.put(w, png(fakeArt(artColors[i % artColors.size])), 1000L + i) }
        s.game.go(GameScreen.Gallery)
        shoot("game-gallery", dark) { GameTab(s) }
        rule.waitUntil(10_000) { true }; Thread.sleep(300); shadowOf(Looper.getMainLooper()).idle()
        save("game-gallery", dark)
    }
    @Test fun galleryDark() = gallery(true)
    @Test fun galleryLight() = gallery(false)

    // ———— 我的词单 / 历史 ————
    private fun lists(dark: Boolean) {
        val s = state(); seedProgress(s); s.game.saveList("生词本", words.take(18), 10, now = 0)
        s.game.go(GameScreen.Lists); shoot("game-lists", dark) { GameTab(s) }
        s.game.go(GameScreen.History); rule.waitForIdle(); save("game-history", dark)
    }
    @Test fun listsDark() = lists(true)
    @Test fun listsLight() = lists(false)

    // ———— 文章「练习」里的入口 ————
    private fun practice(dark: Boolean) {
        val s = state()
        val a: Article = s.importArticle(ImportDraft("", "", "Lifelong learning", listOf("In today's rapidly changing world, lifelong learning has become more important than ever before.", "Many adults now return to study in their spare time."), 0)).also { shadowOf(Looper.getMainLooper()).idle() }
        shoot("game-practice-entry", dark) { PracticeTab(s, a, 20.dp) }
        rule.onNodeWithText("开始拼写游戏").performScrollTo(); save("game-practice-entry", dark)
    }
    @Test fun practiceDark() = practice(true)
    @Test fun practiceLight() = practice(false)
}
