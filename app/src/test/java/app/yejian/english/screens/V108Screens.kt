package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.config.*
import app.yejian.english.data.Repository
import app.yejian.english.data.db.YejianDb
import app.yejian.english.domain.ai.AiSenseResult
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.dict.Tokenizer
import app.yejian.english.domain.lookup.AiSenseState
import app.yejian.english.domain.lookup.LookupPanel
import app.yejian.english.domain.space.DEFAULT_SPACE_ID
import app.yejian.english.domain.space.Space
import app.yejian.english.domain.text.ImportDraft
import app.yejian.english.domain.vocab.BankStatus
import app.yejian.english.domain.vocab.WordStatus
import app.yejian.english.stage9.V108Test
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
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

/** v1.0.8：真实 AppState（Robolectric 资源 + Room）加载内置词典 / 11 套考试词表；升级旧库；以及 4 个受影响页面的 360dp 截图。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h2000dp-xhdpi")
class V108Screens {
    @get:Rule val rule = createComposeRule()

    private fun await(what: String, cond: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!cond()) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout: $what"); Thread.sleep(50) }
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        await("dict") { s.dictReady.value }; await("loaded") { s.spaces.value.isNotEmpty() }
        return s
    }
    private fun configureAi(s: AppState) {
        val ds = s.aiBook.addPreset(ProviderPreset.all.first { it.kind == "deepseek" })
        s.aiBook.applyFetched(ds.id, listOf("deepseek-v4-flash" to null)); s.setProviderKey(ds.id, "sk-demo-1234567890abcdef")
        s.aiBook.setAssignment(AiUse.TEXT, ModelChoice(ds.id, "deepseek-v4-flash")); s.saveAiBook()
    }
    private fun season(s: AppState): Article = s.importArticle(ImportDraft("", "", V108Test.SEASON_TITLE, V108Test.SEASON, 0)).also { shadowOf(Looper.getMainLooper()).idle() }

    @Test fun freshInstallLoadsEcdictAndAllExamBanks() {
        val s = state()
        assertNull(s.dictError.value)
        val exam = s.banks.banks.values.filter { it.status == BankStatus.BUNDLED }
        assertEquals(11, exam.size); assertTrue(exam.all { it.entries.size > 1000 })
        assertEquals(listOf("CET-4", "CET-6", "TEM-4", "TEM-8", "考研英语", "雅思", "托福", "GRE", "高中", "初中", "SAT"), exam.map { it.name.substringBefore(' ') })
        assertTrue(s.banks.search("cet4", "abandon", null) { app.yejian.english.domain.vocab.LearnState.NOT_IN_CARDS }.isNotEmpty())
        val sent = V108Test.SEASON[0]; val r = s.wordLookup.lookupAt(sent, Tokenizer.tokens(sent).indexOfFirst { it.text == "undoubtedly" })!!
        assertEquals("undoubtedly", r.entry!!.headword); assertTrue(r.sourceLabel.startsWith("ECDICT 开源词典")); assertFalse(r.sourceLabel.contains("自编示例数据"))
        assertEquals("默认书架", s.spaceName(DEFAULT_SPACE_ID))
        val a = season(s); assertTrue(s.candidateGen.generate(a.id, a.current).size >= 40)
    }

    @Test fun upgradeFromExistingDatabaseKeepsDataAndAddsBanks() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val old = Room.databaseBuilder(ctx, YejianDb::class.java, "yejian.db").allowMainThreadQueries().build()
        runBlocking { val repo = Repository(old.dao())
            repo.saveSpace(Space(DEFAULT_SPACE_ID, "收件箱", "未分类与临时导入", -1, 1, 1, true))
            repo.saveSpace(Space("kaoyan", "考研", "", 0, 2, 2, false))
            repo.putKv("bank:mine", "[{\"headword\":\"serendipity\",\"zh\":\"机缘巧合\"}]") }
        old.close()
        val s = state()
        assertEquals("默认书架", s.spaceName(DEFAULT_SPACE_ID)); assertEquals("考研", s.spaceName("kaoyan"))
        await("personal") { s.banks.banks.containsKey("mine") }
        assertEquals(1, s.banks.banks["mine"]!!.entries.size)
        assertEquals(11, s.banks.banks.values.count { it.status == BankStatus.BUNDLED })
        val spaces = runBlocking { Room.databaseBuilder(ctx, YejianDb::class.java, "yejian.db").allowMainThreadQueries().build().let { db -> Repository(db.dao()).loadSpaces().also { db.close() } } }
        assertEquals("默认书架", spaces.first { it.id == DEFAULT_SPACE_ID }.name) // 改名已写回数据库
    }

    /** v1.0.10：阅读页滚动 / 进度刷新时「一键语境义」统计不再全篇重算（记忆化），词汇状态变了才重算；预取在后台线程查词。 */
    @Test fun senseTargetsMemoizedAndMainThreadStaysFree() {
        val s = state(); configureAi(s); val a = season(s)
        val t1 = s.senseTargets(a); assertSame(t1, s.senseTargets(a)); assertTrue(t1.size >= 40)
        val t0 = System.nanoTime(); repeat(200) { s.senseCacheStatus(a) }; val per = (System.nanoTime() - t0) / 1e6 / 200
        assertTrue("senseCacheStatus " + per + " ms", per < 2.0)
        s.markWord("autumn", WordStatus.KNOWN); assertNotSame(t1, s.senseTargets(a))
        val p0 = System.nanoTime(); s.prefetchSenses(a); assertTrue((System.nanoTime() - p0) / 1e6 < 50.0)
    }

    private fun shoot(name: String, dark: Boolean, s: AppState, checks: Array<String> = emptyArray(), content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent { YejianTheme(dark) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) { content() } } }
        rule.waitForIdle()
        for (t in checks) assertTrue("missing node text: $t",
            rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty())
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        assertTrue("screenshot bitmap empty", bmp.width > 0 && bmp.height > 0)
        val dir = File("../screenshots").apply { mkdirs() }
        File(dir, name + (if (dark) "-dark" else "-light") + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun articles(dark: Boolean) { val s = state(); season(s); shoot("articles", dark, s, arrayOf("文章", "学习空间")) { Box(Modifier.padding(horizontal = 20.dp)) { ShelfHome(s, {}, {}, {}) } } }
    @Test fun articlesLight() = articles(false)
    @Test fun articlesDark() = articles(true)

    private fun vocab(dark: Boolean) { val s = state(); shoot("vocab", dark, s, arrayOf("词库", "全局复习", "生词本")) { Box(Modifier.padding(horizontal = 20.dp)) { BanksScreen(s) } } }
    @Test fun vocabLight() = vocab(false)
    @Test fun vocabDark() = vocab(true)

    private fun reader(dark: Boolean) {
        val s = state(); configureAi(s); val a = season(s)
        s.translations.value = mapOf(s.translationKey(a) to listOf(
            "我最喜欢的季节无疑是秋天。夏天结束后，天气渐渐变得凉爽宜人。树上的叶子变成金色和红色，乡村看起来像一幅美丽的画。",
            "秋天，农民收割庄稼，市场上满是新鲜的苹果、梨和南瓜。我喜欢放学后在公园里散步，听脚下落叶清脆的沙沙声。",
            "秋天也提醒我要心怀感恩。我希望这个宁静的季节每年都能再长一点。"))
        val seg = a.current.segments.first { it.text.contains("undoubtedly") }
        val local = s.wordLookup.lookupAt(seg.text, Tokenizer.tokens(seg.text).indexOfFirst { it.text == "undoubtedly" })!!
        val panel = LookupPanel(1, s.lookup.keyOf(seg.id, a.current.versionNo, seg.text, local), local, seg.text,
            AiSenseState.Ready(AiSenseResult("undoubtedly", "毫无疑问地——这里强调“秋天就是我最喜欢的季节”，语气很肯定。", "", null), false))
        shoot("reader-popup", dark, s, arrayOf("一键语境义", "undoubtedly")) { Column { Box(Modifier.height(980.dp)) { ReaderTab(s, a, rememberLazyListState(), 20.dp, false) }
            androidx.compose.material3.HorizontalDivider(); androidx.compose.material3.Surface(color = LocalYejian.current.surface) { LookupPanelContent(s, a, panel) {} } } }
    }
    @Test fun readerLight() = reader(false)
    private fun readerSense(dark: Boolean) {
        val s = state(); configureAi(s); val a = season(s)
        s.senseBatch.value = mapOf(s.translationKey(a) to AppState.SenseBatchState(14, 49, 10, true, 0, 49))
        shoot("reader-sense", dark, s, arrayOf("正在解析语境义")) { Box(Modifier.height(900.dp)) { ReaderTab(s, a, rememberLazyListState(), 20.dp, false) } }
    }
    @Test fun readerSenseLight() = readerSense(false)
    @Test fun readerSenseDark() = readerSense(true)
    @Test fun readerDark() = reader(true)

    private fun cards(dark: Boolean) {
        val s = state(); val a = season(s)
        s.markWord("undoubtedly", WordStatus.MARKED_UNKNOWN)
        shoot("flashcards-candidates", dark, s, arrayOf("候选词")) { CardsTab(s, a, 20.dp) }
    }
    @Test fun cardsLight() = cards(false)
    @Test fun cardsDark() = cards(true)

    private fun flashcard(dark: Boolean) {
        val s = state(); val a = season(s)
        val c = s.candidateGen.generate(a.id, a.current).first { it.point.headword == "undoubtedly" }
        val r = s.commitCards("b1", s.book.plan(listOf(c), app.yejian.english.domain.cards.CardMode.RECOGNIZE), app.yejian.english.domain.cards.CardMode.RECOGNIZE, false)
        val card = s.book.cards[r.created.single()]!!
        val faces = app.yejian.english.domain.cards.CardFaceBuilder.build(card, a.current.segment(card.occurrences[0].anchor.segmentId)!!.text, s.dict, s.dict.full, s.banks.examTags("undoubtedly"))
        shoot("flashcard", dark, s, arrayOf("undoubtedly")) { Column(Modifier.padding(20.dp)) { FlashcardView(s, faces, false) {}; FlashcardView(s, faces, true) {} } }
    }
    @Test fun flashcardLight() = flashcard(false)
    @Test fun flashcardDark() = flashcard(true)
}
