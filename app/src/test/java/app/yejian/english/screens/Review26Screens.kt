package app.yejian.english.screens

import androidx.compose.ui.graphics.luminance
import android.app.Application
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.Grant
import app.yejian.english.ChangeSet
import app.yejian.english.Proposal
import app.yejian.english.stamp
import kotlinx.coroutines.runBlocking
import app.yejian.english.domain.importer.*
import app.yejian.english.ai.ocr.*
import app.yejian.english.StudySource
import app.yejian.english.ANALYZE
import app.yejian.english.ai.config.*
import app.yejian.english.domain.game.*
import app.yejian.english.domain.cards.*
import app.yejian.english.domain.article.SpanAnchor
import app.yejian.english.domain.srs.*
import app.yejian.english.domain.prompts.*
import app.yejian.english.game.GameScreen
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

/** 复习、帮助和资料整理的窄屏验收。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class Review26Screens {
    @get:Rule val rule = createComposeRule()

    private val words = listOf(GameWord("apple", "苹果"), GameWord("apply", "申请"), GameWord("develop", "发展"), GameWord("book", "书"), GameWord("banana", "香蕉"), GameWord("internationalization", "国际化"))

    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }
    private fun save(name: String) {
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        File("../screenshots").apply { mkdirs() }
        File("../screenshots", name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun settle(ms: Long = 400) { val t0 = System.currentTimeMillis(); while (System.currentTimeMillis() - t0 < ms) { Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle(); rule.waitForIdle() } }

    private fun render(dark: Boolean, content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent { YejianTheme(dark) {
            androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) {
                Box(Modifier.padding(horizontal = 20.dp)) { content() }
            }
        } }
        settle()
    }

    private fun article(s: AppState, title: String) = s.importArticle(app.yejian.english.domain.text.PasteImporter.prepare("The river bank is green. We are happy.", title)!!)
    @Test fun firstLaunchNavigationAndPaste() {
        val s = state()
        s.online = false
        render(false) { AppRoot(s) }
        for (tab in listOf("文章","词库","游戏","设置","今天")) {
            rule.onNode(hasText(tab) and hasClickAction() and androidx.compose.ui.test.SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Tab
            )).performClick()
            settle(180)
            save("review26-main-"+listOf("今天","文章","词库","游戏","设置").indexOf(tab)+".png")
        }
        rule.onNodeWithText("导入第一篇").performScrollTo().performClick()
            rule.onNodeWithText("普通导入").performClick()
        smartIdle(s)
        rule.onNodeWithText("更多设置").performScrollTo().performClick()
        rule.onNodeWithText("使用旧版导入").performScrollTo().performClick()
        rule.onNodeWithText("英文正文").performScrollTo().performTextInput("The river bank is green.")
        rule.onNodeWithText("导入并开始阅读").performScrollTo().performClick()
        settle(900)
        val id = s.articles.value.single { !it.isDemo }.id
        assertNotNull(state().article(id))
    }

    @Test fun demoDoesNotOfferFormalQueue() {
        val s = state()
        val demo = s.openDemo()
        val o = Occurrence(demo.id, SpanAnchor(demo.current.segments.first().id,0,1,demo.current.versionNo),"A")
        val card = StoredCard("sample", TestPoint("river","n","river"), CardMode.RECOGNIZE,"河流",listOf(o),"b",isDemo=true)
        s.book.cards[card.id] = card
        render(false) { StudyView(s,demo,setOf(card.id),0.dp) {} }
        rule.onNodeWithText("今天到期").assertDoesNotExist()
        rule.onNodeWithText("查看答案").performClick()
        rule.onNodeWithText("良好").performClick()
        settle()
        assertEquals(0,s.events.formalReviewCount())
    }

    @Test fun gameToCardsAndReviewKindsSurviveReload() {
        val s = state()
        s.game.setDrawPrefs(DrawPrefs(lastCount=17))
        kotlinx.coroutines.runBlocking { s.game.flushNow() }
        assertEquals(1,s.addGameWordsToCards(words.take(1)))
        settle()
        val card = s.book.cards.values.single { it.mode == CardMode.SPELL }
        fun rate(r: Rating) = kotlinx.coroutines.runBlocking {
            requireNotNull(s.rate(card.id,r,QueueKind.DUE_TODAY,null,false,false))
        }
        val first = rate(Rating.AGAIN)
        assertSame(first,s.reviewById(requireNotNull(s.reviewId(first))))
        val retry = rate(Rating.GOOD)
        assertTrue(kotlinx.coroutines.runBlocking { s.undoRate(retry) })
        rate(Rating.GOOD)
        rate(Rating.HARD)
        val restored = state()
        assertEquals(17,restored.game.drawPrefs.value.lastCount)
        val rows = restored.statEvents().filter { !it.undone && it.itemId == card.id }
        assertEquals(3,rows.size)
        assertEquals(1,rows.count { it.due })
        assertEquals(1,rows.count { it.relearn })
        assertEquals(1,rows.count { it.firstAttempt && !it.due })
        assertEquals(s.scheduler.state(card.id),restored.scheduler.state(card.id))
    }

    @Test fun campaignEditsOnlyResetChangedLevels() {
        val s = state()
        val game = s.game
        val l = game.saveList("Garden",words,3)
        val meta = SessionMeta(SessionMeta.MODE_CAMPAIGN,"Garden",l.id,1)
        val snap = GameEngine(words.drop(3),GamePresets.campaign(1,3)).snapshot(meta)
        game.saveSession(snap)
        val p = ListProgress(l.id,stars=mapOf(0 to 3,1 to 2))
        game.progress.value = mapOf(l.id to p)
        game.setLevelSize(l.id,3)
        game.renameList(l.id,"Plants")
        assertEquals(p,game.progressOf(l.id))
        assertEquals(snap,game.session.value)
        game.saveList("Plants",words.take(3)+words.drop(3).reversed(),3,id=l.id)
        assertEquals(mapOf(0 to 3),game.progressOf(l.id).stars)
        assertNull(game.session.value)
        game.saveSession(snap)
        game.deleteList(l.id)
        assertNull(game.session.value)
        kotlinx.coroutines.runBlocking { game.flushNow() }
        val restored = state().game
        assertNull(restored.list(l.id))
        assertNull(restored.session.value)
        assertFalse(l.id in restored.progress.value)
    }

    @Test fun translationAndVoidedPracticePersist() {
        val s = state()
        val a = article(s,"River")
        val k = app.yejian.english.domain.translation.DraftKey(a.id,a.current.versionNo,
            app.yejian.english.domain.translation.Granularity.PARAGRAPH,a.current.paragraphs.first().id)
        s.recordTranslation(k,false,false)
        s.recordTranslation(k,false,true)
        s.recordTranslation(k,true,true)
        val attempt = app.yejian.english.domain.practice.PracticeAttempt("a1","q1",
            app.yejian.english.domain.practice.AttemptKind.READING,false,false,true,articleId=a.id)
        s.addAttempt(attempt)
        s.addAttempt(attempt.copy(voided=true))
        assertTrue(s.practiceAttempts.value.single().voided)
        settle(800)
        val restored = state()
        val rows = restored.statEvents().filter { it.articleId == a.id }
        assertTrue(rows.single { it.eventId == "a1" }.voided)
        val grades = rows.filter { it.granularity == "PARAGRAPH" }
        assertEquals(2,grades.size)
        assertEquals(false,grades.single { it.kind.name == "FIRST_DRAFT" }.correct)
        assertEquals(true,grades.single { it.kind.name == "REVISION" }.correct)
    }

    private lateinit var dispatcher: androidx.activity.OnBackPressedDispatcher
    private fun navigation(content: @androidx.compose.runtime.Composable () -> Unit) {
        render(false) {
            dispatcher = requireNotNull(androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            content()
        }
    }
    private fun systemBack() {
        rule.runOnIdle {
            assertTrue("No back handler on this screen",dispatcher.hasEnabledCallbacks())
            dispatcher.onBackPressed()
        }
        settle(250)
    }

    @Test fun bankBackPreservesSearchAndUnsubmittedDraft() {
        val s = state()
        navigation { BanksScreen(s) }
        rule.onNode(hasSetTextAction()).performScrollTo().performTextInput("CET")
        rule.onNodeWithText("导入词表").performScrollTo().performClick()
        rule.onNode(hasSetTextAction()).performScrollTo().performTextInput("river")
        systemBack()
        rule.onNodeWithText("CET").assertExists()
        rule.onNodeWithText("导入词表").performScrollTo().performClick()
        rule.onNodeWithText("river").assertExists()
        rule.onNodeWithText("← 返回词库").performScrollTo().performClick()
        rule.onNodeWithText("CET").assertExists()
    }

    @Test fun nestedSettingsBack() {
        val s = state()
        navigation { SettingsScreen(s) }
        fun open(label: String) { rule.onNodeWithText(label).performScrollTo().performClick(); settle(200) }
        open("提示词")
        open("语境辨义")
        systemBack()
        rule.onNodeWithText("内置模板始终可恢复").assertExists()
        rule.onNodeWithText("← 返回").performScrollTo().performClick()
        open("阅读排版")
        rule.onNodeWithContentDescription("返回设置").performClick()
        for (label in listOf("复习策略","学习小结","数据与备份","语音","AI 模型","文档解析 / OCR")) {
            open(label)
            systemBack()
            rule.onNodeWithText("外观主题").assertExists()
        }
    }

    @Test fun gameBackDismissesSelectionAndReturnsToSource() {
        val s = state()
        val l = s.game.saveList("River",words,3)
        s.game.go(GameScreen.Gallery)
        navigation { GameTab(s) }
        rule.onNodeWithText("多选").performClick()
        systemBack()
        rule.onNodeWithText("多选").assertExists()
        assertEquals(GameScreen.Gallery,s.game.screen.value)
        rule.onNodeWithContentDescription("返回").performClick()
        assertEquals(GameScreen.Hub,s.game.screen.value)
        rule.runOnIdle { s.game.go(GameScreen.Lists) }
        settle()
        rule.onNodeWithText(l.name).performClick()
        settle()
        assertEquals(GameScreen.Map(l.id),s.game.screen.value)
        systemBack()
        assertEquals(GameScreen.Lists,s.game.screen.value)
        systemBack()
        assertEquals(GameScreen.Hub,s.game.screen.value)
    }

    @Test fun studyBackStaysInsideArticle() {
        val s = state()
        s.online = false
        val a = article(s,"River")
        val o = Occurrence(a.id,SpanAnchor(a.current.segments.first().id,10,14,a.current.versionNo),"bank")
        s.book.cards["one"] = StoredCard("one",TestPoint("bank","n","r"),CardMode.RECOGNIZE,"河岸",listOf(o),"b")
        s.openTab = 1
        var exits = 0
        navigation { ArticleScreen(s,a) { exits++ } }
        repeat(2) { i ->
            rule.onNodeWithText("开始学习（1 张）").performScrollTo().performClick()
            rule.onNodeWithText("查看答案").assertExists()
            if (i == 0) systemBack() else rule.onNodeWithContentDescription("返回").performClick()
            rule.onNodeWithText("开始学习（1 张）").assertExists()
            assertEquals(0,exits)
        }
        systemBack()
        assertEquals(1,exits)
        assertTrue(s.scheduler.state("one").isNew)
    }

    @Test fun dialogBackKeepsDraftAndReturnsToCaller() {
        val s = state()
        s.online = false
        render(false) { TodayScreen(s, {}, {}) }
        rule.onNodeWithText("帮助").performClick()
        rule.onNodeWithText("问 AI").performClick()
        rule.onNodeWithText("你想了解什么？").performTextInput("river")
        rule.onNodeWithContentDescription("返回").performClick()
        rule.onNodeWithText("使用说明").assertExists()
        rule.onNodeWithText("问 AI").performClick()
        rule.onNodeWithText("river").assertExists()
        rule.onNodeWithContentDescription("返回").performClick()
        rule.onNodeWithText("关闭").performClick()
        rule.onNode(isDialog()).assertDoesNotExist()
        rule.onNodeWithText("闪卡复习").performClick()
        rule.onNodeWithText("关闭").performClick()
        rule.onNode(isDialog()).assertDoesNotExist()
    }

    @Test fun firstImportSystemAndToolbarCancel() {
        val s = state()
        navigation { AppRoot(s) }
        repeat(2) { i ->
            rule.onNodeWithText("导入第一篇").performScrollTo().performClick()
            rule.onNodeWithText("普通导入").performClick()
            smartIdle(s)
            rule.onNodeWithText("粘贴文字").assertExists()
            if (i == 0) systemBack() else rule.onNodeWithContentDescription("取消导入").performClick()
            rule.onNodeWithText("导入第一篇").assertExists()
            assertTrue(s.articles.value.isEmpty())
        }
    }

    @Test fun taskCenterSeparatesStopsAndPreservesHistory() {
        val s=state()
        val first=s.tasks.begin("测试批次甲")
        val second=s.tasks.begin("测试批次乙")
        var stopped=0
        first.cancel={ stopped++; s.tasks.finish(first,"停止",false) }
        second.cancel={ stopped+=100 }
        navigation { AppRoot(s) }
        rule.onNodeWithText("任务中心 · 2 项待处理").performScrollTo().performClick()
        rule.onAllNodesWithText("停止")[1].performScrollTo().performClick()
        settle()
        assertEquals(1,stopped)
        assertEquals("进行中",second.status)
        rule.onNodeWithText("关闭").performClick()
        rule.onNodeWithText("任务中心 · 1 项待处理").assertExists()
        rule.runOnIdle { s.tasks.finish(second,"已保存") }
        rule.onNodeWithText("任务中心").performClick()
        rule.onNodeWithText("已保存").assertExists()
    }

    @Test fun retryInputSurvivesGameToolbarBack() {
        val s=state()
        val a=article(s,"River")
        val key=app.yejian.english.domain.translation.DraftKey(a.id,a.current.versionNo,
            app.yejian.english.domain.translation.Granularity.SENTENCE,a.current.segments.first().id)
        val issue=app.yejian.english.domain.translation.Issue("id",app.yejian.english.domain.translation.Verdict.SUBSTANTIVE_ERROR,
            "bank","银行",app.yejian.english.domain.translation.ErrorType.MEANING,"看上下文")
        s.editCorrections(key) { listOf(app.yejian.english.domain.article.Correction(key,issue,"River bank.","银行",retry=true)) }
        s.openRetry=true
        settle()
        navigation { AppRoot(s) }
        rule.onNodeWithText("练习").performScrollTo().performClick()
        rule.onNodeWithText("重新翻译这段原文").performScrollTo().performTextInput("河岸")
        rule.onNodeWithText("开始拼写游戏").performScrollTo().performClick()
        settle()
        rule.onNodeWithContentDescription("返回").performClick()
        settle()
        rule.onNodeWithText("河岸").assertExists()
        rule.onNodeWithText("对照上次译文").assertIsEnabled()
    }

    @Test fun practiceDraftSurvivesSpellingAndDoesNotLeakToOtherArticles() {
        val s=state()
        val a=article(s,"River")
        settle()
        val page=practicePage(s,a)
        page.count.intValue=5
        page.diff.value=app.yejian.english.domain.practice.Difficulty.HARD
        page.answers["draft"]=AnswerState().apply { input.value="自己的答案"; picked.value=2; result.value=false }
        navigation { AppRoot(s) }
        rule.onNodeWithText("练习").performScrollTo().performClick()
        rule.onNodeWithText("开始拼写游戏").performScrollTo().performClick()
        settle()
        systemBack()
        rule.onNodeWithText("开始拼写游戏").assertExists()
        val restored=practicePage(s,a)
        assertEquals(5,restored.count.intValue)
        assertEquals(app.yejian.english.domain.practice.Difficulty.HARD,restored.diff.value)
        assertEquals("自己的答案",restored.answers.getValue("draft").input.value)
        assertEquals(2,restored.answers.getValue("draft").picked.value)
        assertEquals(false,restored.answers.getValue("draft").result.value)
        assertTrue(practicePage(s,a.copy(id="other")).answers.isEmpty())
    }

    @Test fun practicePickerReturnsToOriginalArticle() {
        val s = state()
        s.online = false
        val a = article(s,"River")
        settle()
        navigation { AppRoot(s) }
        rule.onNodeWithText("练习").performScrollTo().performClick()
        rule.onNodeWithText("练一下").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("本地示例练习，不调用在线模型").assertExists()
        rule.onNodeWithText("开始拼写游戏").performScrollTo().performClick()
        settle()
        assertEquals(a.id,(s.game.screen.value as GameScreen.Picker).articleId)
        systemBack()
        rule.onNodeWithText("开始拼写游戏").assertExists()
        rule.onNodeWithText("River").assertExists()
        rule.onNodeWithText("本地示例练习，不调用在线模型").assertExists()
        systemBack()
        rule.onNodeWithText("闪卡复习").assertExists()
    }

    @Test fun pickerRetainsFilterAndSelectionAndMapOrigin() {
        val s = state()
        val game = s.game
        val list = game.saveList("Garden",words,3)
        game.go(GameScreen.Lists)
        game.go(GameScreen.Map(list.id))
        game.go(GameScreen.Setup(list.words))
        navigation { GameTab(s) }
        rule.onNodeWithContentDescription("返回").performClick()
        assertEquals(GameScreen.Map(list.id),game.screen.value)
        systemBack()
        assertEquals(GameScreen.Lists,game.screen.value)
        val picker = GameScreen.Picker("free",listId=list.id)
        rule.runOnIdle { game.go(picker) }
        settle(700)
        rule.onNode(hasSetTextAction()).performTextInput("apple")
        rule.onNodeWithText("清空").performClick()
        rule.onNodeWithText("全选").performClick()
        rule.onNodeWithText("下一步（1）").performClick()
        settle()
        assertTrue(game.screen.value is GameScreen.Setup)
        systemBack()
        assertSame(picker,game.screen.value)
        assertEquals("apple",picker.selection?.query)
        assertEquals(1,picker.selection?.count)
        assertTrue(picker.sources?.isEmpty() == true)
        rule.onNodeWithText("下一步（1）").assertExists()
    }

    @Test fun importDraftSurvivesScreenRecreation() {
        val s = state()
        val tester = androidx.compose.ui.test.junit4.StateRestorationTester(rule)
        tester.setContent { YejianTheme(false) { BanksScreen(s) } }
        rule.onNodeWithText("导入词表").performScrollTo().performClick()
        rule.onNode(hasSetTextAction()).performScrollTo().performTextInput("river")
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("river").assertExists()
    }

    @Test fun bankModesRollbackTogetherAndImportCanRetry() {
        val s = state()
        val db = AppState::class.java.getDeclaredField("db").apply { isAccessible=true }.get(s) as app.yejian.english.data.db.YejianDb
        val sql = db.openHelper.writableDatabase
        val c = Candidate(TestPoint("river","n","stream"),"河流",emptyList(),false)
        val groups = CardMode.entries.associateWith { listOf(c) }
        var committed = 0
        sql.execSQL("CREATE TRIGGER reject_second BEFORE INSERT ON cards WHEN (SELECT count(*) FROM cards)>0 BEGIN SELECT RAISE(ABORT,'full'); END")
        try {
            s.commitBankCards(groups) { n,_ -> committed = n }
            settle(800)
            assertEquals(0,committed)
            assertTrue(s.book.cards.isEmpty())
            assertTrue(kotlinx.coroutines.runBlocking { db.dao().cards().isEmpty() && db.dao().events().isEmpty() })
        } finally { sql.execSQL("DROP TRIGGER reject_second") }
        s.commitBankCards(groups) { n,_ -> committed = n }
        settle(800)
        assertEquals(2,committed)
        val preview = app.yejian.english.domain.vocab.WordListParser.preview(listOf(listOf("river","河流")),",",emptyList())
        s.wordImportDraft.value="river,河流"
        sql.execSQL("CREATE TRIGGER reject_bank BEFORE INSERT ON kv WHEN NEW.k='bank:mine' BEGIN SELECT RAISE(ABORT,'full'); END")
        try {
            s.saveImport(preview)
            settle(800)
            assertNotNull(s.bankError.value)
            assertNull(s.bankBatch.value)
            assertEquals("river,河流",s.wordImportDraft.value)
        } finally { sql.execSQL("DROP TRIGGER reject_bank") }
        s.saveImport(preview)
        settle(800)
        assertNotNull(s.bankBatch.value)
        assertEquals("",s.wordImportDraft.value)
        assertEquals(2,state().book.cards.size)
    }

    @Test fun cardCreationLogFailureAndRetry() {
        val s = state()
        val db = AppState::class.java.getDeclaredField("db").apply { isAccessible=true }.get(s) as app.yejian.english.data.db.YejianDb
        val sql = db.openHelper.writableDatabase
        val m = CardMode.RECOGNIZE
        val c = Candidate(TestPoint("river","n","stream"),"河流",emptyList(),false)
        fun add(id: String) = s.commitCards(id,s.book.plan(listOf(c),m),m,false)
        sql.execSQL("CREATE TRIGGER reject_creation BEFORE INSERT ON events BEGIN SELECT RAISE(ABORT, 'write failed'); END")
        try {
            add("one")
            settle(700)
            assertNotNull(s.cardWriteError.value)
            assertTrue(s.book.cards.isEmpty())
            assertTrue(kotlinx.coroutines.runBlocking { db.dao().cards().isEmpty() && db.dao().events().isEmpty() })
        } finally { sql.execSQL("DROP TRIGGER reject_creation") }
        val result = add("one")
        settle()
        val id = result.created.single()
        assertTrue(add("two").created.isEmpty())
        assertEquals(1,s.book.plan(listOf(c),m).reuseCount)
        val reloaded = state()
        assertTrue(id in reloaded.book.cards)
        assertEquals(1,reloaded.events.cardHistory(setOf(id)).size)
        s.undoBatch("one",result)
        settle(700)
        assertTrue(kotlinx.coroutines.runBlocking { db.dao().cards().isEmpty() && db.dao().events().isEmpty() })
    }

    @Test fun restoreSurvivesLeavingPageAndCanUndo() {
        val s = state()
        val original = article(s,"Before")
        settle(700)
        val manager = app.yejian.english.domain.backup.RestoreManager(s.backupCodec,s.localStore)
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            val bytes = s.backupCodec.encode(app.yejian.english.domain.backup.BackupPayload(),
                "test-only-password".toCharArray(),System.currentTimeMillis(),false)
            manager.stage(bytes,"test-only-password".toCharArray())
        }
        var show by androidx.compose.runtime.mutableStateOf(true)
        render(false) { if (show) Column(Modifier.verticalScroll(rememberScrollState())) { BackupSection(s) } }
        rule.runOnIdle { s.applyRestore(manager); show=false }
        fun awaitLoad() {
            val end = System.currentTimeMillis()+15000
            while (s.restoring.value && System.currentTimeMillis()<end) settle(100)
            assertFalse(s.restoring.value)
        }
        awaitLoad()
        assertTrue(s.articles.value.isEmpty())
        assertTrue(s.canUndoRestore.value)
        rule.runOnIdle { show=true }
        rule.onNodeWithText("回退上一次恢复").performScrollTo().performClick()
        rule.onNodeWithText("确认回退").performClick()
        awaitLoad()
        assertNotNull(s.article(original.id))
        assertNotNull(state().article(original.id))
        assertFalse(s.canUndoRestore.value)
    }

    @Test fun helpOffline() {
        val s = state()
        render(false) { TodayScreen(s, {}, {}) }
        save("review26-home.png")
        rule.onNodeWithText("帮助").performClick()
        rule.onNodeWithText("问 AI").performClick()
        rule.onNodeWithText("你想了解什么？").performTextInput("怎么导入？")
        rule.onNodeWithText("发送问题").assertIsNotEnabled()
        rule.onNode(isDialog()).captureToImage().asAndroidBitmap().let { bmp ->
            File("../screenshots/review26-help.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    @Test fun organize() {
        val s = state()
        val a = article(s, "River")
        article(s, "Trees")
        render(false) { SpaceDetailScreen(s, app.yejian.english.domain.space.ALL_SPACES, {}, {}, {}, {}) }
        save("review26-shelf.png")
        rule.onNodeWithText("搜索与筛选").performClick()
        settle()
        rule.onNodeWithText("紧凑视图").performClick()
        rule.onNodeWithText("收起筛选").performClick()
        settle()
        rule.onNodeWithText("批量").performClick()
        rule.onNodeWithText("River").performClick()
        rule.onNodeWithText("已选 1 篇").assertExists()
        rule.onNodeWithText("搜标题、正文、标签或空间").performTextInput("Trees")
        settle()
        rule.onNodeWithText("已选 0 篇").assertExists()
        rule.runOnIdle {
            s.revise(setOf(a.id)) { it.copy(favorite = true, tags = listOf("河流"), archived = true) }
            s.deleteArticles(setOf(a.id))
            assertNull(s.article(a.id))
            s.recover(setOf(a.id))
            assertTrue(s.article(a.id)!!.archived && s.article(a.id)!!.favorite)
            assertEquals(listOf("河流"), s.article(a.id)!!.tags)
        }
    }
    @Test fun reader() {
        val s = state()
        val a = article(s, "A day at the bank")
        render(false) { ArticleScreen(s, a) {} }
        save("review26-reader.png")
    }
    @Test fun thinkingMenuChangesTheOutgoingRequest() {
        val s = state()
        val server = mockwebserver3.MockWebServer()
        server.start()
        try {
            val p = s.aiBook.addPreset(ProviderPreset.of("deepseek"),baseUrl=server.url("/v1").toString())
            s.aiBook.setAssignment(AiUse.TEXT,ModelChoice(p.id,"deepseek-flash"))
            val a = article(s,"Reading")
            val seg = a.current.segments.first()
            val src = StudySource(a.id,a.current.versionNo,seg.id,seg.text)
            server.enqueue(mockwebserver3.MockResponse.Builder().addHeader("Content-Type","text/event-stream")
                .body("""data: {"choices":[{"delta":{"content":"河岸"}}]}

data: [DONE]

""").build())
            render(false) { StudyWindow(s,src,a.id) {} }
            rule.onNodeWithText("流式输出").assertDoesNotExist()
            rule.onNodeWithContentDescription("调整思考程度").performClick()
            rule.onNodeWithText("较低").performClick()
            rule.onNodeWithText("思考 · 较低").assertExists()
            rule.onNodeWithText("讲解整句").performClick()
            settle(1200)
            assertEquals(1,server.requestCount)
            val req = server.takeRequest()
            val raw = req.body!!.utf8()
            assertTrue(raw.contains("\"reasoning_effort\":\"low\""))
            assertTrue(raw.contains("\"stream\":true"))
            assertNull(s.aiBook.reasoningOf(AiUse.TEXT))
            rule.onNodeWithText("河岸").assertExists()
            rule.onNode(isDialog()).captureToImage().asAndroidBitmap().let { bmp ->
                File("../screenshots/review26-thinking.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
            }
        } finally { server.close() }
    }

    @Test fun sameWordAcrossArticlesAndDifferentSenses() {
        val s = state()
        s.online = false
        val a = article(s,"A")
        val b = article(s,"B")
        val first = a.current.segments.first()
        val second = b.current.segments.first()
        val point = TestPoint("bank","n","river")
        val one = StoredCard("one",point,CardMode.RECOGNIZE,"河岸",listOf(Occurrence(a.id,SpanAnchor(first.id,10,14,1),"bank")),"b")
        s.book.cards[one.id] = one
        val source = Occurrence(b.id,SpanAnchor(second.id,10,14,1),"bank")
        val next = Candidate(point,"河岸",listOf(source),false)
        val plan = s.book.plan(listOf(next,next.copy(point=point.copy(senseId="money"),senseZh="银行")),CardMode.RECOGNIZE)
        var open by androidx.compose.runtime.mutableStateOf(true)
        render(false) {
            if (open) CardConfirmation(s,plan,false,{ open = false }) {
                s.commitCards("two",it,CardMode.RECOGNIZE,false)
                open = false
            }
        }
        rule.onNodeWithText("新建 1 张 · 复用 1 张").assertExists()
        rule.onNodeWithText("制卡").performClick()
        settle()
        assertEquals(2,s.book.cards.values.count { it.point.headword == "bank" })
        assertEquals(setOf(a.id,b.id),s.book.cards.getValue("one").occurrences.map { it.articleId }.toSet())
    }

    @Test fun reviewFromTodayAndReadLogAfterRestart() {
        val s = state()
        val card = StoredCard("journal",TestPoint("river","n","river"),CardMode.RECOGNIZE,"河流",emptyList(),"test")
        s.book.cards[card.id] = card
        render(false) { TodayScreen(s,{},{}) }
        rule.onNodeWithText("闪卡复习").performClick()
        rule.onNodeWithText("学习新卡 · 1 张").performClick()
        rule.onNodeWithText("查看答案").performClick()
        rule.onNodeWithText("良好").performClick()
        settle()
        rule.onNodeWithText("本组下次复习",substring=true).assertExists()
        rule.onNodeWithText("完成").performClick()
        settle()
        rule.onNodeWithText("初学 · 良好",substring=true).assertExists()
        rule.onNode(isDialog()).captureToImage().asAndroidBitmap().let { bmp ->
            File("../screenshots/review26-log.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
        rule.onNodeWithText("复习安排").performClick()
        rule.onNodeWithText("river · 河流").assertExists()
        val restored = state()
        val event = restored.events.cardHistory(setOf(card.id)).single()
        assertEquals("GOOD",event.rating)
        assertEquals(restored.scheduler.state(card.id).due,event.nextDue)
    }

    @Test fun createRateUndoAndRelearn() {
        val s = state()
        s.online = false
        val a = s.importArticle(app.yejian.english.domain.text.PasteImporter.prepare("The union. The union.","Union")!!)
        render(false) { CardsTab(s,a,0.dp) }
        settle()
        rule.onNodeWithText("全选当前").performScrollTo().performClick()
        save("review26-card-selection.png")
        rule.onNodeWithText("制卡（已选 1）").assertIsDisplayed().performClick()
        rule.onNodeWithText("制卡").performClick()
        settle()
        rule.onNodeWithText("学习本批新卡 · 1 张").assertIsDisplayed().performClick()
        rule.onNodeWithText("查看答案").assertIsDisplayed().performClick()
        rule.onNodeWithText("工会").assertIsDisplayed()
        save("review26-review-front-to-answer.png")
        rule.onNodeWithText("重来").assertIsDisplayed().performClick()
        settle()
        val id = s.book.cards.values.single { it.point.headword == "union" }.id
        assertEquals(2,s.book.cards.getValue(id).occurrences.size)
        assertFalse(id in s.dueQueue(null,System.currentTimeMillis()))
        rule.onNodeWithText("撤销上一张").performClick()
        settle()
        assertTrue(s.scheduler.state(id).isNew)
        assertTrue(s.events.cardHistory(setOf(id)).none { it.rating != null })
        rule.onNodeWithText("查看答案").performClick()
        rule.onNodeWithText("重来").performClick()
        settle()
        val scheduled = s.scheduler.state(id)
        rule.onNodeWithText("只练忘记的卡片").performClick()
        rule.onNodeWithText("查看答案").performClick()
        rule.onNodeWithText("良好").performClick()
        settle()
        assertEquals(scheduled,s.scheduler.state(id))
    }

    @Test fun spellingDoesNotRevealAnswer() {
        val s = state()
        val card = StoredCard("spell",TestPoint("river","n","river"),CardMode.SPELL,"河流",emptyList(),"b")
        s.book.cards[card.id] = card
        render(false) { StudyView(s,null,emptySet(),0.dp,listOf(card.id),null,true) {} }
        rule.onNodeWithText("river").assertDoesNotExist()
        rule.onNodeWithText("试着拼写，也可以先默想").performTextInput("rivr")
        rule.onNodeWithText("查看答案").performClick()
        rule.onNodeWithText("你的拼写：rivr").assertExists()
        rule.onNodeWithText("river").assertExists()
    }

    @Test fun failedReviewAndUndoDoNotAdvance() {
        val s = state()
        val card = StoredCard("rollback", TestPoint("bank","n","river"), CardMode.RECOGNIZE,"河岸",emptyList(),"test")
        s.book.cards[card.id] = card
        val f = AppState::class.java.getDeclaredField("db").apply { isAccessible = true }
        val db = f.get(s) as app.yejian.english.data.db.YejianDb
        val sql = db.openHelper.writableDatabase
        fun failWrites() = sql.execSQL("CREATE TRIGGER reject_review BEFORE INSERT ON events BEGIN SELECT RAISE(ABORT, 'write failed'); END")
        fun allowWrites() = sql.execSQL("DROP TRIGGER reject_review")
        fun rate() = kotlinx.coroutines.runBlocking { s.rate(card.id,Rating.GOOD,QueueKind.ARTICLE_NEW,null,false,false) }
        val before = s.scheduler.state(card.id)
        val count = s.events.formalReviewCount()
        failWrites()
        try {
            assertNull(rate())
            assertEquals(before,s.scheduler.state(card.id))
            assertEquals(count,s.events.formalReviewCount())
            assertFalse(kotlinx.coroutines.runBlocking { db.dao().cards() }.any { it.id == card.id })
        } finally { allowWrites() }
        val rec = requireNotNull(rate())
        val saved = kotlinx.coroutines.runBlocking { db.dao().cards() }
        failWrites()
        try {
            assertFalse(kotlinx.coroutines.runBlocking { s.undoRate(rec) })
            assertEquals(rec.after,s.scheduler.state(card.id))
            assertEquals(count + 1,s.events.formalReviewCount())
            assertEquals(saved,kotlinx.coroutines.runBlocking { db.dao().cards() })
        } finally { allowWrites() }
        assertTrue(kotlinx.coroutines.runBlocking { s.undoRate(rec) })
        assertEquals(before,s.scheduler.state(card.id))
    }

    @Test fun reviewAndSpellingStaySeparate() {
        val s = state()
        val a = article(s, "River")
        val o = Occurrence(a.id, SpanAnchor(a.current.segments.first().id, 10, 14, a.current.versionNo), "bank")
        val card = StoredCard("river", TestPoint("bank","n","river"), CardMode.RECOGNIZE,"河岸",listOf(o),"b")
        s.book.cards[card.id] = card
        assertEquals("The river bank is green.", s.resolveOccurrence(o))
        assertNull(s.resolveOccurrence(o.copy(surface="green")))
        settle()
        val rec = kotlinx.coroutines.runBlocking { s.rate(card.id, Rating.AGAIN, QueueKind.ARTICLE_NEW, a.id, false, false) }!!
        val engine = GameEngine(words, GamePresets.campaign(1,words.size))
        val saved = engine.snapshot(SessionMeta())
        s.game.saveSession(saved)
        engine.quit()
        s.game.recordResult(SessionMeta("review","闪卡加练"), engine.result())
        assertEquals(saved, s.game.session.value)
        assertEquals(rec.after, s.scheduler.state(card.id))
        assertTrue(kotlinx.coroutines.runBlocking { s.undoRate(rec) })
        assertEquals(0, s.events.formalReviewCount())
        assertFalse(kotlinx.coroutines.runBlocking { s.undoRate(rec) })
        render(true) { StudyView(s, a, setOf(card.id), 0.dp, listOf(card.id), null, true) {} }
        rule.onNodeWithText("原句挖空").performClick()
        rule.onNodeWithText("The river ____ is green.").assertExists()
        save("review26-cloze.png")
        rule.onNodeWithText("The river ____ is green.").performClick()
        rule.onNodeWithText("查看出处 · 1").assertExists()
        rule.onNodeWithText("河岸").assertIsDisplayed()
        rule.onNodeWithText("良好").assertIsDisplayed()
        save("review26-card-answer.png")
    }
    @Test fun overviewIsOptional() {
        val s = state()
        val a = article(s, "River")
        s.preferOverview(true)
        render(true) { ArticleScreen(s,a) {} }
        rule.onNodeWithText("读前概览").assertExists()
        save("review26-overview.png")
        rule.onNodeWithText("进入正文").performClick()
        rule.onNodeWithText("沉浸阅读").performClick()
        rule.onNodeWithText("退出沉浸").performClick()
        rule.onNodeWithText("文章概览").assertExists()
    }
    @Test fun distinctSensesAndSources() {
        val s = state()
        val a = article(s, "River")
        val o = Occurrence(a.id, SpanAnchor(a.current.segments.first().id,10,14,a.current.versionNo), "bank")
        val one = StoredCard("one",TestPoint("bank","n","shore"),CardMode.RECOGNIZE,"河岸",listOf(o),"demo-batch")
        val two = one.copy(id = "two", point = TestPoint("bank","n","money"),senseZh = "银行",occurrences = emptyList())
        s.book.cards[one.id] = one
        s.book.cards[two.id] = two
        s.scheduler.states[two.id] = SrsState(stability = 30.0, reps = 3)
        assertEquals(false, s.cardLemmas()["bank"])
        render(false) { WordHistory(s) {} }
        rule.onNodeWithText("n  河岸").assertExists()
        rule.onNodeWithText("n  银行").assertExists()
        rule.onNode(isDialog()).captureToImage().asAndroidBitmap().let { bmp ->
            File("../screenshots/review26-senses.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
        rule.onNodeWithText("查看原句 · River").performClick()
        rule.onNodeWithText("The river bank is green.").assertExists()
        rule.onNodeWithText("返回词义").performClick()
        assertTrue(s.readerPositions.isEmpty())
    }
    @Test fun taskTargetsCorrectArticle() {
        val s = state()
        val a = article(s, "River")
        val b = article(s, "Another article")
        val key = app.yejian.english.domain.translation.DraftKey(a.id, a.current.versionNo,
            app.yejian.english.domain.translation.Granularity.SENTENCE, a.current.segments.last().id)
        val issue = app.yejian.english.domain.translation.Issue("1",
            app.yejian.english.domain.translation.Verdict.SUBSTANTIVE_ERROR, "happy","",app.yejian.english.domain.translation.ErrorType.OMISSION,"检查漏译")
        s.editCorrections(key) { listOf(app.yejian.english.domain.article.Correction(key,issue,"We are happy.","我们",true)) }
        s.markOpened(b.id)
        var opened = ""
        render(false) { TodayScreen(s,{},{ opened = it }) }
        save("review26-today.png")
        rule.onNodeWithText("待改译文").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(a.id,opened)
            assertEquals(key,s.targetDraft)
            assertEquals(2,s.openTab)
        }
    }
    private fun chatScreenshot(name: String) {
        val s = state()
        val sentence = "Nowadays, many college students spend long hours sitting in the classroom or in front of screens."
        val a = s.importArticle(app.yejian.english.domain.text.PasteImporter.prepare(sentence,"The Importance of Regular Exercise")!!)
        val seg = a.current.segments.first()
        val src = StudySource(a.id, a.current.versionNo, seg.id, seg.text)
        val reply = """**句意**
如今，许多大学生长时间坐在教室里或屏幕前。

## 主干
- **主语**  many college students
- **谓语**  spend
- **宾语**  long hours

**修饰成分**
- Nowadays 表示时间，修饰整个句子。
- **spend + 时间 + doing** 表示花时间做某事。这里的 sitting 说明这些时间是怎么度过的。
  - in the classroom 和 in front of screens 说明坐在哪里。

**易混词义**
这里的 spend 表示花费时间。"""
        s.study.send(src,ANALYZE,false) { reply }
        var opened by androidx.compose.runtime.mutableStateOf(true)
        render(false) { if (opened) StudyWindow(s,src,a.id) { opened = false } }
        rule.onNodeWithText("句意").assertExists()
        rule.onNodeWithText("**句意**").assertDoesNotExist()
        rule.onNode(isDialog()).captureToImage().asAndroidBitmap().let { bmp ->
            File("../screenshots/review26-chat-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
        rule.onNodeWithContentDescription("返回").performClick()
        rule.runOnIdle { opened = true }
        settle()
        rule.onNodeWithText("句意").assertExists()
        rule.onNodeWithContentDescription("AI 学习记录").performClick()
        rule.onNodeWithText(sentence).performClick()
        rule.onNodeWithText("句意").assertExists()
        rule.runOnIdle {
            s.study.send(src,"为什么用 sitting？",true) { payload ->
                check(payload.toString().contains("主干"))
                "这里用 **doing** 表示花时间做某事。"
            }
        }
        settle()
        rule.onNodeWithText("为什么用 sitting？").assertExists()
        rule.runOnIdle { assertEquals(2,s.study.threads[src]?.size) }
        rule.onNodeWithContentDescription("删除本句对话").performClick()
        rule.onNodeWithText("删除").performClick()
        settle()
        rule.runOnIdle { assertTrue(s.study.threads.isEmpty()) }
    }
    @Test fun chatPhone() = chatScreenshot("phone")
    @Config(sdk = [35],qualifiers = "w800dp-h1200dp-xhdpi")
    @Test fun chatTablet() = chatScreenshot("tablet")
    @Test fun studyPersistsAndIsPurged() {
        val s = state()
        val a = article(s,"River")
        val seg = a.current.segments.first()
        val src = StudySource(a.id,a.current.versionNo,seg.id,seg.text)
        s.study.send(src,"为什么？",false) { "因为语境。" }
        settle(700)
        val second = state()
        assertEquals("因为语境。",second.study.threads[src]?.single()?.answer)
        second.deleteArticles(setOf(a.id))
        second.purge(a.id)
        settle(700)
        assertTrue(state().study.threads.isEmpty())
    }
    @Test fun longPlanPreviewAndScopedPin() {
        val s=state()
        val batch=words.mapIndexed { i,w->PlanWord(w,i+1,"测试",1) }
        s.game.savePlan(StudyPlan("a","我的四级计划",rules=PlanRules(size=3)).append(batch))
        s.game.savePlan(StudyPlan("b","独立计划").append(batch))
        render(false){PlanScreen(s,"a")}
        save("review26-plan.png")
        rule.onNodeWithText("继续第 1 关").performScrollTo().performClick()
        settle()
        // 关前预习改版后「加入难词本」收进每个单词的「···」菜单
        // 页面右上也有「更多操作」，这里点第一个单词自己的「···」
        rule.onAllNodes(hasContentDescription("更多操作", substring = true) and !hasContentDescription("更多操作")).onFirst().performClick()
        settle()
        rule.onAllNodesWithText("加入难词本").onFirst().performClick()
        settle()
        assertEquals(1,s.game.plans.value.getValue("a").hardKeys().size)
        assertTrue(s.game.plans.value.getValue("b").hardKeys().isEmpty())
        rule.onNodeWithText("开始第 1 关").performClick()
        settle()
        assertEquals("a",s.game.playing.value?.meta?.listId)
        assertEquals(3,s.game.playing.value?.words?.size)
        assertEquals(0,s.game.images.requests.get())
    }
    @Test fun darkPlanPictureWindowClampsToLastLevel() {
        val s=state()
        render(true) { Column { PictureWindow(s,"scope",2,1){ start,n->
            assertEquals(1,start);assertEquals(1,n)
            words.take(3)
        } } }
        rule.onNodeWithText("分关配图 · 从第 2 关开始").performClick()
        settle()
        rule.onNodeWithText("第 2～2 关",substring=true).assertExists()
        save("review26-plan-images.png")
        assertEquals(0,s.game.images.requests.get())
    }
    @Test fun candidateSelectionAndUndoWithTwoPreviews() {
        val s=state()
        val q=s.redraws
        fun await(check:()->Boolean) {
            val deadline=System.currentTimeMillis()+15000L
            while(!check() && System.currentTimeMillis()<deadline) settle(80)
            assertTrue(q.message.value,check())
        }
        await { q.available.value }
        fun png(color:Int):ByteArray {
            val b=Bitmap.createBitmap(120,120,Bitmap.Config.ARGB_8888)
            b.eraseColor(color)
            val out=java.io.ByteArrayOutputStream()
            b.compress(Bitmap.CompressFormat.PNG,100,out)
            return out.toByteArray()
        }
        val w=words.first()
        val old=png(android.graphics.Color.RED)
        val fresh=png(android.graphics.Color.GREEN)
        val im=s.gameImageCache.putStored(w,old)
        val cfg=app.yejian.english.DrawConfig("sample","local","","")
        val dir=File(ApplicationProvider.getApplicationContext<Application>().filesDir,"redraw-v1").apply {mkdirs()}
        val rows=listOf("one","two").map { id->
            File(dir,"$id.img").writeBytes(fresh)
            app.yejian.english.Redraw(id,im,cfg,"待挑选",time=123L,size=fresh.size.toLong())
        }
        q.flow.value=app.yejian.english.DrawLedger(rows)
        render(false){ RedrawBoard(s,w.key){} }
        rule.onNodeWithText("设为主图").performScrollTo().performClick()
        await { q.undoable.value && q.flow.value.rows.size==1 }
        assertArrayEquals(fresh,s.gameImageCache.bytes(w.key))
        rule.onNodeWithText("撤销").performClick()
        await { !q.undoable.value && q.flow.value.rows.size==2 }
        assertArrayEquals(old,s.gameImageCache.bytes(w.key))
        q.decide(q.flow.value.rows.take(1),"存为备选")
        await { q.flow.value.rows.size==1 }
        assertEquals(1,s.imagePacks.alts.of(w.key).size)
        val remaining=q.flow.value.rows
        s.gameImageCache.putStored(w,old,im.at+100000)
        q.decide(remaining,"设为主图")
        await { q.message.value.contains("跳过 1") }
        assertEquals(remaining,q.flow.value.rows)
        assertArrayEquals(old,s.gameImageCache.bytes(w.key))
    }
    @Test fun darkMultiSourceImportPreview() {
        val s=state()
        s.game.saveList("词单甲",listOf(GameWord("cat","猫"),GameWord("internationalization","国际化")))
        s.game.saveList("词单乙",listOf(GameWord("CAT","猫科"),GameWord("dog","狗")))
        val p=StudyPlan("multi","多词库测试")
        s.game.savePlan(p)
        render(true){ PlanScreen(s,p.id) }
        rule.onNodeWithText("导入单词").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("来源 · ",substring=true).performClick()
        rule.onNodeWithText("清空").performClick()
        rule.onNodeWithText("搜索来源").performTextInput("词单")
        settle()
        rule.onNodeWithText("词单甲").performClick()
        rule.onNodeWithText("词单乙").performClick()
        rule.onNodeWithText("确认选择 2 个来源").performClick()
        settle(800)
        rule.onNodeWithText("去重后 3",substring=true).assertExists()
        rule.onNodeWithText("由难到易").performClick()
        settle()
        rule.onNodeWithText("#1  internationalization",substring=true).assertExists()
        save("review26-multi-dark.png")
        rule.onNodeWithText("Lv.5 ›").performClick()
        settle()
        rule.onNodeWithText("拼写难度估算",substring=true).assertExists()
        rule.onNodeWithText("有效长度 20，基础 Lv.5",substring=true).assertExists()
        save("review26-grade-dark.png")
        rule.onNodeWithContentDescription("返回").performClick()
        settle()
        rule.onNodeWithText("Lv.5 ›").performClick()
        settle()
        rule.onNodeWithText("知道了").performClick()
        settle()
        rule.onNodeWithText("由易到难").performClick()
        settle()
        rule.onNodeWithText("#3  internationalization",substring=true).assertExists()
        rule.onNodeWithText("追加 3 词 · 不生成图片").performClick()
        rule.onNodeWithText("确认导入").performClick()
        settle()
        val result=s.game.plans.value.getValue(p.id)
        assertEquals("internationalization",result.levels.first().last())
        assertEquals(2,result.words.getValue("cat").origins.size)
    }
    @Test fun planDashboardRepeatNavigationAndStage(){
        val s=state()
        val now=System.currentTimeMillis()
        var p=StudyPlan("stats","长期英语").append((1..180).map { PlanWord(GameWord("word$it","词$it"),it,"词库",2) })
        repeat(12){i->
            val outcomes=p.levels[i].map { WordOutcome(it,it,1,0) }
            p=p.record(i,GameResult(100,10,0,0,1f,75000L,3,true,"CLEARED",10,1,emptyList(),outcomes),now)
        }
        s.game.savePlan(p)
        render(true){PlanScreen(s,p.id)}
        settle()
        rule.onNodeWithText("继续第 13 关").assertExists()
        rule.onNodeWithText("待练 2 轮").assertExists()
        save("review26-stats-home.png")
        rule.onNodeWithText("学习数据中心 ›").performClick()
        settle()
        rule.onNodeWithText("新关目标 400%",substring=true).assertExists()
        save("review26-stats-detail.png")
        rule.onNodeWithText("近 30 天").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("基础难度掌握率").performScrollTo()
        rule.onNodeWithText("易错词排行").performScrollTo()
        settle()
        save("review26-stats-grades.png")
        rule.onNodeWithContentDescription("返回").performClick()
        settle()
        rule.onNodeWithText("阶段复习").performScrollTo().performClick()
        settle()
        assertEquals(-2,s.game.playing.value?.meta?.levelIndex)
        assertEquals(20,s.game.playing.value?.words?.size)
    }
    @Test fun newPlanEmptyHintsAndWrongPractice(){
        val s=state()
        val p=StudyPlan("begin","从零开始").append(words.mapIndexed { i,w-> PlanWord(w,i+1,"词单",2) })
        s.game.savePlan(p)
        render(false){PlanScreen(s,p.id)}
        settle()
        rule.onNodeWithText("到期复习").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("暂时没有到期词",substring=true).assertExists()
        rule.onNodeWithText("阶段复习").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("每首次通过",substring=true).assertExists()
        val w=words.first()
        rule.runOnIdle {
            s.game.recordResult(SessionMeta("plan","第 1 关",p.id,0,System.currentTimeMillis()),
                GameResult(0,0,1,0,0f,4000L,0,false,"FAILED",0,1,listOf(w),listOf(WordOutcome(w.key,w.word,0,1))))
        }
        settle()
        rule.onNodeWithText("错词重练").performScrollTo().performClick()
        settle()
        assertEquals(listOf(w.word),s.game.playing.value?.words?.map { it.word })
        assertEquals(-1,s.game.playing.value?.meta?.levelIndex)
    }
    @Test fun largeRouteMapAndListShareProgress(){
        val s=state()
        val stars=(0 until 1005).associateWith { 1+it%3 }
        val p=StudyPlan("route","长线",progress=ListProgress("route",stars=stars),lastStage=1000)
            .append((1..13611).map { PlanWord(GameWord("word$it","词$it"),it,"模拟",2) })
        s.game.savePlan(p)
        render(true){PlanScreen(s,p.id)}
        settle()
        rule.onNodeWithText("关卡地图").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("1006").assertIsDisplayed()
        rule.onNodeWithText("第 21 章",substring=true).assertExists()
        rule.onNodeWithText("阶段复习 · 第 201 轮").assertExists()
        save("review26-route-dark.png")
        rule.onNodeWithText("关卡详情").performClick()
        settle()
        rule.onNodeWithText("开始第 1006 关").assertExists()
        rule.onNodeWithContentDescription("返回").performClick()
        settle()
        rule.onNodeWithText("列表").performClick()
        settle()
        rule.onNodeWithText("第 1006 关",substring=true).assertExists()
        save("review26-route-list.png")
        rule.onNodeWithText("关号、#序号或单词").performTextInput("1362")
        settle()
        rule.onNodeWithText("第 1362 关",substring=true).assertExists()
        rule.onNodeWithText("未解锁").assertIsNotEnabled()
        rule.onNodeWithText("定位当前").performClick()
        settle()
        rule.onNodeWithText("路线图").performClick()
        settle()
        rule.onNodeWithText("开始复习").performClick()
        settle()
        assertEquals(-2,s.game.playing.value?.meta?.levelIndex)
        assertEquals(20,s.game.playing.value?.words?.size)
        assertEquals(1362,s.game.plans.value.getValue(p.id).levels.size)
        assertEquals(stars,s.game.plans.value.getValue(p.id).progress.stars)
    }
    @Test fun routeFilterAndCurrentLevel(){
        val s=state()
        val p=StudyPlan("route","初中",progress=ListProgress("route",
            stars=mapOf(0 to 3,1 to 2,2 to 3),failures=mapOf(3 to 1)))
            .append((1..110).map { PlanWord(GameWord("word$it","词$it"),it,"模拟",2) })
        s.game.savePlan(p)
        render(false){PlanScreen(s,p.id)}
        rule.onNodeWithText("关卡地图").performScrollTo().performClick()
        settle()
        save("review26-route-light.png")
        rule.onNodeWithText("易错").performClick()
        settle()
        rule.onNodeWithText("匹配 1 关",substring=true).assertExists()
        rule.onNodeWithText("4").performClick()
        settle()
        rule.onNodeWithText("开始第 4 关").performClick()
        settle()
        assertEquals(3,s.game.playing.value?.meta?.levelIndex)
        assertEquals(10,s.game.playing.value?.words?.size)
    }
    @Test fun classicRouteDifficultyDark(){
        val s=state()
        render(true){Column { CampaignControls(s,0) }}
        settle()
        rule.onNodeWithText("闯关难度 · ",substring=true).assertIsDisplayed()
        save("review26-classic-difficulty.png")
    }

    @Test @Config(qualifiers="w320dp-h640dp-xhdpi")
    fun smallMapAtChapterBoundary(){
        val s=state()
        val p=StudyPlan("small","小屏",progress=ListProgress("small",
            stars=(0 until 50).associateWith { 3 }),lastStage=45)
            .append((1..620).map { PlanWord(GameWord("word$it","词$it"),it,"模拟",2) })
        s.game.savePlan(p)
        render(true){PlanScreen(s,p.id)}
        rule.onNodeWithText("关卡地图").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("51").assertIsDisplayed()
        rule.onNodeWithText("第 2 章").assertExists()
        save("review26-route-small.png")
        rule.onNodeWithText("开始第 51 关").performClick()
        settle()
        rule.onNodeWithText("开始第 51 关").assertExists()
    }
    @Test fun agentRollbackConflictAndHundredMoves(){
        val s=state()
        render(false){androidx.compose.material3.Text("移动文章验证")}
        val source=Grant(destination="",create=true,limit=100)
        val data=(1..100).map {i->
            val code=i.toString().map {('a'+(it-'0'))}.joinToString("")
            Proposal(title="Entry $i",paragraphs=listOf("The author chose the word $code for this article."),group="January")
        }
        val bad=ChangeSet(grant=source,spaceVersion="",newSpace="Rollback",rows=listOf(data[0],data[0].copy(key="duplicate")))
        val add=ChangeSet(grant=source,spaceVersion="",newSpace="Source",rows=data)
        runBlocking {
            val store=s.agentStore
            assertTrue(runCatching {store.commit(bad,{source})}.isFailure)
            assertFalse(store.recorded(bad.id))
            val ids=store.commit(add,{source})
            assertEquals(100,ids.size)
            assertEquals(ids.toSet(),store.commit(add,{source}).toSet())
            val grant=Grant(destination="default",readable=ids.toSet(),update=true,limit=100)
            val rows=s.articles.value.map {a->
                Proposal(title=a.title,paragraphs=listOf(a.current.fullText),group="February",existing=a.id,version=a.stamp())
            }
            val plan=ChangeSet(grant=grant,spaceVersion=s.spaces.value.single {it.id=="default"}.stamp(),rows=rows)
            store.commit(plan,{grant})
            assertTrue(s.articles.value.all {it.spaceId=="default" && it.sourceInfo!!.group=="February"})
            val stale=plan.copy(id="stale")
            assertTrue(runCatching {store.commit(stale,{grant})}.isFailure)
            assertFalse(store.recorded(stale.id))
            store.undo(plan.id)
            assertEquals(100,s.articles.value.count {it.spaceId!="default" && it.sourceInfo!!.group=="January"})
        }
        val again=state()
        assertFalse(again.spaces.value.any {it.name=="Rollback"})
        assertEquals(100,again.articles.value.size)
    }
    @Test fun agentSensitiveMergeAndUndo(){
        val s=state()
        render(true){androidx.compose.material3.Text("空间合并测试")}
        runBlocking {
            val store=s.agentStore
            val create=Grant(destination="",create=true)
            val initial=ChangeSet(grant=create,spaceVersion="",newSpace="四级",rows=listOf(
                Proposal(title="One",paragraphs=listOf("The first paragraph.")),
                Proposal(title="Two",paragraphs=listOf("The second paragraph."))))
            val ids=store.commit(initial,{create})
            val from=s.spaces.value.first {it.name=="四级"}
            val dest=s.spaces.value.first {it.id=="default"}
            val g=Grant(destination=dest.id,readable=ids.toSet(),writable=setOf(from.id),update=true,remove=true,recycle=true)
            val rows=s.articles.value.map {a->Proposal(title=a.title,paragraphs=listOf(a.current.fullText),version=a.stamp(),existing=a.id)}
            val merge=ChangeSet(grant=g,spaceVersion=dest.stamp(),rows=rows,removeId=from.id,removeStamp=from.stamp())
            assertTrue(runCatching {store.commit(merge,{g})}.isFailure)
            val partial=merge.copy(rows=rows.take(1))
            assertTrue(runCatching {store.commit(partial,{g},confirmed=partial.id)}.isFailure)
            assertFalse(store.recorded(merge.id))
            store.commit(merge,{g},confirmed=merge.id)
            assertFalse(s.spaces.value.contains(from))
            store.undo(merge.id)
            assertTrue(s.spaces.value.contains(from))
            assertTrue(s.articles.value.all {it.spaceId==from.id})
            val trash=ChangeSet(grant=g,spaceVersion=dest.stamp(),rows=rows.map {it.copy(action="trash")})
            store.commit(trash,{g},confirmed=trash.id)
            assertEquals(2,s.trash.value.size)
            store.undo(trash.id,ids.first())
            assertEquals(1,s.trash.value.size)
            store.undo(trash.id)
            assertTrue(s.trash.value.isEmpty())
            assertEquals(2,s.articles.value.size)
        }
    }
    @Test fun agentAddsPagesWithoutReplayingOtherArticles(){
        val s=state()
        render(false){androidx.compose.material3.Text("增量补页测试")}
        smartIdle(s)
        val w=s.sessions
        val sent=mutableListOf<String>()
        rule.runOnIdle {
            s.organizer.testChat={prompt->
                sent.add(prompt)
                when{
                    prompt.contains("只修正这一篇")->"""{"title":"River","group":"June","paragraphs":["Water flows. It flows to the sea."]}"""
                    "paragraphs" in prompt && "Water flows" in prompt->"""{"paragraphs":["Water flows."]}"""
                    "paragraphs" in prompt->"""{"paragraphs":["Birds fly."]}"""
                    "Water flows" in prompt->"""{"summary":"收到第一篇","articles":[{"number":1,"title":"River","body":[2],"other":{"标题":[1]}}]}"""
                    else->"""{"summary":"收到第二篇","articles":[{"number":1,"title":"Birds","body":[2],"other":{"标题":[1]}}]}"""
                }
            }
            w.paste("River\nWater flows.")
            w.send("按原文整理",true)
        }
        agentIdle(s)
        val first=w.current.value.plan!!.rows.single()
        assertEquals(2,sent.size)
        rule.runOnIdle {
            w.paste("Birds\nBirds fly.")
            w.send("再加一篇",true)
        }
        agentIdle(s)
        assertEquals(first,w.current.value.plan!!.rows.first())
        val second=w.current.value.plan!!.rows.last()
        assertEquals(4,sent.size)
        assertTrue(sent.drop(2).none {"Water flows." in it})
        rule.runOnIdle {
            w.edit(w.current.value.copy(focus=first.key))
            w.paste("It flows to the sea.")
            w.send("补到第一篇",true)
        }
        agentIdle(s)
        assertEquals(5,sent.size)
        assertTrue("It flows to the sea." in sent.last() && "Birds fly." !in sent.last())
        assertEquals(second,w.current.value.plan!!.rows.last())
        assertTrue(w.current.value.pendingPages().isEmpty())
        val old=w.current.value
        val index=old.turns.indexOfFirst {it.user}
        assertTrue(index>0)
        rule.runOnIdle {w.fork(index)}
        agentIdle(s)
        assertEquals(old.turns.take(index),w.current.value.turns)
        assertNotEquals(old.id,w.current.value.id)
        assertEquals("按原文整理",w.current.value.draft)
        assertEquals(3,w.current.value.pendingPages().size)
    }
    @Test fun agentBranchFromChatButton(){
        val s=state()
        val w=s.sessions
        render(true){AgentScreen(s,"default",{}){}}
        val old=w.current.value.copy(turns=listOf(app.yejian.english.Turn(false,"添加了材料"),app.yejian.english.Turn(true,"保留标题")))
        rule.runOnIdle {w.edit(old)}
        settle(250)
        rule.runOnIdle {w.fork(0)}
        settle(500)
        assertEquals(old.id,w.current.value.id)
        assertTrue(w.alert.value.isNotEmpty())
        rule.onNodeWithText("编辑并新建分支").performClick()
        rule.onNodeWithText("创建分支").performScrollTo().performClick()
        agentIdle(s)
        assertNotEquals(old.id,w.current.value.id)
        assertEquals("保留标题",w.current.value.draft)
        assertEquals(old.turns.take(1),w.current.value.turns)
        assertTrue(w.current.value.grant.readable.isEmpty())
    }
    @Test fun agentRecoveryDoesNotRepeatUncertainRequest(){
        val s=state()
        render(false){androidx.compose.material3.Text("未决请求测试")}
        smartIdle(s)
        val w=s.sessions
        val saved=w.current.value.copy(resumeAllowed=true,runId="ticket",pending="organize",
            runningRemote=true,inFlight=setOf("pending-ocr"))
        rule.runOnIdle {w.edit(saved);w.switch()}
        agentIdle(s)
        val restored=state()
        var calls=0
        restored.organizer.testChat={calls++;error("must not call")}
        runBlocking {restored.sessions.resumeSaved(saved.id,"ticket")}
        assertEquals(0,calls)
        assertEquals("",restored.sessions.current.value.runId)
        assertTrue(restored.sessions.current.value.turns.last().text.contains("可能已计费"))
    }
    private fun agentIdle(s:AppState){
        val start=System.currentTimeMillis()
        do {
            shadowOf(Looper.getMainLooper()).idleFor(40,java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(20)
            if(System.currentTimeMillis()-start>30000)fail(s.sessions.busy.value)
        }while(s.sessions.busy.value.isNotEmpty())
        settle(180)
        assertEquals("",s.sessions.alert.value)
    }
    @Test fun agentCreateReadReopenUndo(){
        val s=state()
        render(true){ImportScreen(s,"default",{}){}}
        rule.onNodeWithText("AI 对话导入").performClick()
        settle()
        rule.onNodeWithText("想整理什么资料？").assertExists()
        save("review26-agent.png")
        val w=s.sessions
        smartIdle(s)
        rule.runOnIdle {
            s.organizer.testChat={q->if("paragraphs" in q)"""{"paragraphs":["Time is a valuable resource."]}""" else
                """{"summary":"发现一篇文章","suggestedSpace":"阅读练习","articles":[{"number":1,"title":"Time","group":"June","body":[2,3],"other":{"标题":[1],"题目":[4]}}]}"""}
            w.grant(w.current.value.grant.copy(destination="",create=true))
            w.paste("Time\nTime is a\nvaluable resource.\n1. What is valuable?")
        }
        rule.onNodeWithText("发送").performClick()
        rule.onNodeWithText("确认发送").performScrollTo().performClick()
        agentIdle(s)
        assertTrue(s.articles.value.isEmpty())
        rule.onNodeWithText("查看整理结果 · 1 篇").performClick()
        settle()
        save("review26-agent-result.png")
        rule.onNodeWithText("核对入库 · 1 篇").performClick()
        rule.onNodeWithText("确认写入书架").performScrollTo().performClick()
        agentIdle(s)
        val a=s.articles.value.single()
        assertEquals("Time",a.title)
        assertEquals("阅读练习",s.spaces.value.single {it.id==a.spaceId}.name)
        assertEquals("June",a.sourceInfo!!.group)
        assertEquals("1. What is valuable?",a.sourceInfo!!.attachments["题目"])
        val restored=state()
        assertEquals(a,restored.articles.value.single())
        val id=w.current.value.id
        rule.runOnIdle {restored.sessions.switch(id)}
        agentIdle(restored)
        val op=restored.sessions.current.value.receipts.single().id
        rule.runOnIdle {restored.sessions.undo(op)}
        agentIdle(restored)
        assertTrue(restored.articles.value.isEmpty())
        assertEquals(a.id,restored.trash.value.single().id)
    }
    private fun smartIdle(s:AppState){
        val start=System.currentTimeMillis()
        do {
            shadowOf(Looper.getMainLooper()).idleFor(40,java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(20)
            if(System.currentTimeMillis()-start>25000)fail(s.organizer.busy.value)
        }while(s.organizer.busy.value.isNotEmpty())
        settle(140)
    }
    @Test fun smartUiPasteCorrectSaveRestartUndo(){
        val s=state()
        render(true){ ImportScreen(s,"default",{}){} }
        rule.onNodeWithText("普通导入").performClick()
        rule.onNodeWithText("导入学习资料").assertExists()
        smartIdle(s)
        save("review26-smart-home.png")
        rule.onNodeWithText("粘贴文字").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("资料名称").performTextInput("四级真题")
        rule.onAllNodes(hasSetTextAction())[1].performTextInput("Unit 1\nPassage One\nThe green river flows.\nQuestions\n1. Why?\n答案 A\nPassage Two\nMy school is small.")
        rule.onNodeWithText("添加资料").performScrollTo().performClick()
        smartIdle(s)
        rule.onNodeWithText("开始整理").performScrollTo().performClick()
        smartIdle(s)
        assertEquals(2,s.organizer.draft.value.rows.size)
        save("review26-smart-preview.png")
        rule.onAllNodes(hasText("阅读全文",substring=true)).onFirst().performScrollTo().performClick()
        settle()
        rule.onNodeWithText("返回预览").performClick()
        settle()
        rule.onNodeWithText("调整内容").performClick()
        settle()
        rule.onAllNodesWithText("编辑分篇").onFirst().performScrollTo().performClick()
        settle()
        save("review26-smart-edit.png")
        rule.onNodeWithText("应用修改").performClick()
        settle()
        rule.onNodeWithText("确认导入 2 篇").performClick()
        settle()
        smartIdle(s)
        val result=s.articles.value.filter {it.sourceInfo?.batch==s.organizer.draft.value.id}
        assertEquals(s.organizer.notice.value,2,result.size)
        assertTrue(result.all {it.sourceInfo?.group=="Unit 1"})
        assertEquals("大学英语四级",s.spaceName(result.first().spaceId))
        val other=state()
        assertEquals(2,other.articles.value.count {it.sourceInfo?.group=="Unit 1"})
        rule.runOnIdle { s.setReadProgress(result.first().id,.5f) }
        rule.onNodeWithText("撤销本批").performClick()
        settle()
        rule.onNodeWithText("确认撤销").performClick()
        smartIdle(s)
        assertNotNull(s.article(result.first().id))
        assertNull(s.article(result.last().id))
        assertTrue(s.trash.value.any {it.id==result.last().id})
    }
    @Test fun smartImageBudgetRetryAndRestart(){
        val s=state()
        render(false) { androidx.compose.material3.Text("智能导入流程测试") }
        val w=s.organizer
        smartIdle(s)
        val files=(1..3).map { k->
            val name=Hashing.sha256("file"+k)
            w.files.file(name).writeBytes(android.util.Base64.decode(TestAssets.redTrianglePngBase64,android.util.Base64.DEFAULT))
            SmartPage(name,"test$k.png",1,scan=true,image=true)
        }
        val fake=app.yejian.english.ai.fake.FakeOcrService()
        w.testOcr=fake
        rule.runOnIdle { w.edit(SmartDraft(pages=files,prefs=ImportPrefs(budget=1)));w.process() }
        smartIdle(s)
        assertEquals(w.notice.value+" free="+w.free+" pages="+w.draft.value.pages.map {it.error},1,fake.uploads.size)
        assertEquals(2,w.draft.value.pages.count { it.pending })
        val s2=state()
        val w2=s2.organizer
        smartIdle(s2)
        assertEquals(1,w2.draft.value.calls)
        w2.testOcr=fake
        rule.runOnIdle {w2.edit(w2.draft.value.copy(prefs=ImportPrefs()));w2.process()}
        smartIdle(s2)
        assertEquals(3,fake.uploads.size)
        assertFalse(w2.draft.value.pages.any {it.pending})
    }
    @Test fun smartModelValidationAndCache(){
        val s=state()
        render(false) { androidx.compose.material3.Text("智能导入流程测试") }
        val w=s.organizer
        smartIdle(s)
        var n=0
        w.testChat={ n++;if(n==1)"""{"blocks":[]}""" else """{"blocks":[[0,"正文","River","Unit 1","English","环境",2]]}""" }
        rule.runOnIdle {
            w.edit(SmartDraft(pages=listOf(SmartPage("a","demo",1,"A river.")),prefs=ImportPrefs(cloud=true)))
            w.process()
        }
        smartIdle(s)
        assertTrue(w.draft.value.rows.isEmpty())
        repeat(2){rule.runOnIdle { w.process() };smartIdle(s)}
        assertEquals(2,n)
        assertEquals("English",w.draft.value.rows.single().space)
        assertEquals("A river.",w.draft.value.rows.single().paragraphs().single())
    }
    @Test fun smartTransactionRollsBackThenCanRetry(){
        val s=state()
        render(false) { androidx.compose.material3.Text("智能导入流程测试") }
        val w=s.organizer
        smartIdle(s)
        rule.runOnIdle { w.paste("事务验证","Passage One\nFirst.\nPassage Two\nSecond.") }
        smartIdle(s)
        rule.runOnIdle { w.process() }
        smartIdle(s)
        val f=AppState::class.java.getDeclaredField("db").apply {isAccessible=true}
        val db=(f.get(s) as app.yejian.english.data.db.YejianDb).openHelper.writableDatabase
        db.execSQL("CREATE TRIGGER reject_second BEFORE INSERT ON articles WHEN NEW.title='Passage Two' BEGIN SELECT RAISE(ABORT,'reject'); END")
        rule.runOnIdle { w.save() }
        smartIdle(s)
        assertFalse(w.draft.value.saved)
        val reloaded=state()
        assertFalse(reloaded.spaces.value.any {it.name=="事务验证"})
        assertFalse(reloaded.articles.value.any {it.sourceInfo?.batch==w.draft.value.id})
        db.execSQL("DROP TRIGGER reject_second")
        rule.runOnIdle { w.save() }
        smartIdle(s)
        assertTrue(w.notice.value,w.draft.value.saved)
        assertEquals(2,state().articles.value.count {it.sourceInfo?.batch==w.draft.value.id})
    }
    @Test fun smartTrialRespectsConsentAndPause(){
        val s=state()
        render(false) { androidx.compose.material3.Text("智能导入流程测试") }
        val w=s.organizer
        smartIdle(s)
        val name=Hashing.sha256("demo")
        w.files.file(name).writeBytes(android.util.Base64.decode(TestAssets.redTrianglePngBase64,android.util.Base64.DEFAULT))
        val fake=app.yejian.english.ai.fake.FakeOcrService()
        w.testOcr=fake
        var calls=0
        w.testChat={calls++;kotlinx.coroutines.delay(30000);""}
        val prefs=ImportPrefs(cloud=true,summary="other")
        rule.runOnIdle { w.edit(SmartDraft(pages=listOf(SmartPage(name,"demo.png",1,scan=true,image=true)),prefs=prefs));w.process(true) }
        smartIdle(s)
        assertEquals(1,fake.uploads.size)
        assertEquals(0,calls)
        assertTrue(w.draft.value.rows.isEmpty())
        rule.runOnIdle {w.process()}
        val start=System.currentTimeMillis()
        while(calls==0 && System.currentTimeMillis()-start<5000)settle(100)
        rule.runOnIdle {w.pause()}
        smartIdle(s)
        assertEquals(1,calls)
        assertFalse(w.draft.value.pages.single().pending)
        w.testChat={calls++;"""{"blocks":[[0,"正文","Demo"]]}"""}
        rule.runOnIdle {w.process(true)}
        smartIdle(s)
        assertEquals(2,calls)
        assertEquals(1,fake.uploads.size)
        assertTrue(w.draft.value.rows.isEmpty())
        assertFalse(w.draft.value.saved)
    }
    @Test fun smartFileSelectionAndDedup(){
        val s=state()
        render(false) { androidx.compose.material3.Text("智能导入流程测试") }
        val w=s.organizer
        smartIdle(s)
        val ctx=ApplicationProvider.getApplicationContext<Application>()
        val source=File(ctx.cacheDir,"book.txt").apply {writeText("Chapter 1\nThis is a school.\nChapter 2\nA river flows.")}
        val png=File(ctx.cacheDir,"figure.png").apply {writeBytes(android.util.Base64.decode(TestAssets.redTrianglePngBase64,android.util.Base64.DEFAULT))}
        val uris=listOf(source,png,source.copyTo(File(ctx.cacheDir,"copy.txt"),true)).map {android.net.Uri.fromFile(it)}
        rule.runOnIdle {w.importUris(uris)}
        smartIdle(s)
        val d=w.draft.value
        assertEquals(d.warnings.toString(),2,d.pages.size)
        assertEquals(1,d.pages.count {it.pending})
        assertTrue(d.warnings.any {it.contains("相同文件")})
        rule.runOnIdle {w.edit(d.copy(pages=d.pages.map {it.copy(exclude=it.image)}));w.process()}
        smartIdle(s)
        assertEquals(2,w.draft.value.rows.size)
        assertEquals(0,w.draft.value.calls)
    }
    @Test fun repairKeepsReadingProgressAndCardContextAfterReload(){
        val s=state()
        render(false){androidx.compose.material3.Text("修复断句")}
        val w=s.organizer
        smartIdle(s)
        rule.runOnIdle {w.paste("Birds","Birds fly over\nlarge rivers.")}
        smartIdle(s)
        rule.runOnIdle {w.process()}
        smartIdle(s)
        val row=w.draft.value.rows.single()
        rule.runOnIdle {
            w.changeRows(listOf(row.copy(parts=row.parts.map {it.copy(boundary="分段")})))
            w.save()
        }
        smartIdle(s)
        val a=s.articles.value.single {it.title=="Birds"}
        assertEquals(2,a.current.segments.size)
        val o=Occurrence(a.id,SpanAnchor(a.current.segments.last().id,0,5,1),"large")
        rule.runOnIdle {s.setReadProgress(a.id,.5f);w.reset()}
        smartIdle(s)
        rule.runOnIdle {w.existing(setOf(a.id))}
        smartIdle(s)
        rule.runOnIdle {w.process()}
        smartIdle(s)
        val old=w.draft.value.rows.single()
        assertFalse(old.repair)
        rule.runOnIdle {w.changeRows(listOf(old.copy(repair=true)));w.save()}
        smartIdle(s)
        assertTrue(w.notice.value,w.draft.value.saved)
        val loaded=state()
        assertEquals(2,loaded.article(a.id)!!.versions.size)
        assertEquals(a.current,loaded.article(a.id)!!.versions.first())
        assertEquals("Birds fly over large rivers.",loaded.resolveOccurrence(o))
        assertEquals(.5f,loaded.readProgress.value.getValue(a.id),.001f)
    }

    @Test fun paperCoversAndThemeContrast() {
        assertEquals(app.yejian.english.R.drawable.paper_clock, app.yejian.english.ui.coverFor("WORK and time"))
        assertEquals(app.yejian.english.R.drawable.paper_city, app.yejian.english.ui.coverFor("The Future of Cities"))
        assertEquals(app.yejian.english.R.drawable.paper_kyoto, app.yejian.english.ui.coverFor("京都"))
        for (c in listOf(app.yejian.english.ui.theme.LightYejian, app.yejian.english.ui.theme.DarkYejian)) {
            for ((fg,bg) in listOf(c.text to c.bg, c.text2 to c.bg, c.primary to c.selection,
                c.onPrimary to c.primary, c.onHero to c.hero, c.primary to c.bg)) {
                val a = fg.luminance()
                val b = bg.luminance()
                check((maxOf(a,b)+.05f)/(minOf(a,b)+.05f) >= 4.5f)
            }
        }
    }
    @Test fun paperLibraryToReader() {
        val s = state()
        s.online = false
        val work = article(s, "Why Do Americans Work So Much?")
        article(s, "A Day in Kyoto")
        article(s, "The Future of Cities")
        s.markOpened(work.id)
        navigation { AppRoot(s) }
        settle()
        save("review26-paper-today.png")
        rule.onNodeWithText("文章").performClick()
        settle()
        save("review26-paper-shelf.png")
        rule.onNodeWithText("搜索与筛选").performClick()
        rule.onNodeWithText("搜标题、正文、标签或空间").performTextInput("Kyoto")
        settle()
        rule.onNodeWithText("A Day in Kyoto").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("逐句精读").assertExists()
    }

}
