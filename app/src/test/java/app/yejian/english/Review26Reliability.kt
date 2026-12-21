package app.yejian.english

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.ai.ImageModel
import app.yejian.english.ai.ImageCache
import app.yejian.english.ai.ImageGenerator
import app.yejian.english.ai.GameImageService
import app.yejian.english.ai.DepictabilityChecker
import app.yejian.english.ai.GameImagePipeline
import app.yejian.english.data.RoomLocalStore
import app.yejian.english.data.db.*
import app.yejian.english.domain.article.*
import app.yejian.english.domain.backup.*
import app.yejian.english.domain.cards.*
import app.yejian.english.domain.game.GameWord
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class Review26Reliability {
    private val context get()=ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db:YejianDb
    private lateinit var store:RoomLocalStore
    private val article=ArticleFactory.create("a","A",listOf("A red apple."),false,0L,"default")
    private val card=StoredCard("c",TestPoint("apple","n","fruit"),CardMode.RECOGNIZE,"苹果",emptyList(),"b")
    private val archive=BackupPayload(
        articles=listOf(Json.encodeToString(Article.serializer(),article)),
        cards=listOf(Json.encodeToString(StoredCard.serializer(),card)),
        drafts=mapOf("k" to "0abc"), prefs=mapOf("migr:status3" to "1"))
    @Before fun setup() {
        db=Room.inMemoryDatabaseBuilder(context,YejianDb::class.java).allowMainThreadQueries().build()
        store=RoomLocalStore(db,context.filesDir)
        store.replaceAll(archive)
        db.dao().insertKv(listOf(KvEntity("ai:book","private"),KvEntity("game:session","private"),KvEntity("trans:a:1","private")))
    }
    @After fun close() { db.close() }

    private fun reject(p:BackupPayload) {
        val original=store.snapshot()
        val local=db.dao().kvSync().toSet()
        assertTrue(runCatching { store.replaceAll(p) }.isFailure)
        assertEquals(original,store.snapshot())
        assertEquals(local,db.dao().kvSync().toSet())
    }

    @Test fun brokenSchedule() = reject(archive.copy(srs=mapOf("c" to "{")))
    @Test fun nullSchedule() = reject(archive.copy(srs=mapOf("c" to "null")))
    @Test fun wrongScheduleType() = reject(archive.copy(srs=mapOf("c" to "[]")))
    @Test fun invalidDue() = reject(archive.copy(srs=mapOf("c" to """{"due":"bad"}""")))
    @Test fun invalidCard() = reject(archive.copy(cards=listOf("{")))
    @Test fun invalidEvent() = reject(archive.copy(events=listOf("{")))
    @Test fun duplicateCard() = reject(archive.copy(cards=archive.cards+archive.cards))
    @Test fun duplicateArticle() = reject(archive.copy(articles=archive.articles+archive.articles))
    @Test fun oldArchiveMissingSchedule() { assertEquals("{}",db.dao().cardsSync().single().srsJson) }
    @Test fun futureScheduleField() {
        store.replaceAll(archive.copy(srs=mapOf("c" to """{"future":true}""")))
        assertTrue(db.dao().cardsSync().single().srsJson.contains("future"))
    }
    @Test fun migrationMarkerRetained() { assertEquals("1",store.snapshot().prefs["migr:status3"]) }
    @Test fun portableBackupExcludesPrivateData() {
        assertFalse(store.snapshot().toString().contains("private"))
    }
    @Test fun undoAfterMultipleReplacements() {
        val old=store.snapshot()
        val undo=store.checkpoint()
        store.replaceAll(BackupPayload())
        store.replaceAll(archive.copy(cards=emptyList()))
        undo()
        assertEquals(old,store.snapshot())
        assertEquals(3,db.dao().kvSync().count { it.v=="private" })
    }
    @Test fun interruptedUndoIsAtomicAndRetryable() {
        val undo=store.checkpoint()
        store.replaceAll(BackupPayload())
        val sql=db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER full BEFORE INSERT ON kv BEGIN SELECT RAISE(ABORT,'full'); END")
        assertTrue(runCatching { undo() }.isFailure)
        assertTrue(db.dao().cardsSync().isEmpty())
        sql.execSQL("DROP TRIGGER full")
        undo()
        assertEquals("c",db.dao().cardsSync().single().id)
    }
    private fun failWrite(table:String) {
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_write BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT,'full'); END")
        reject(archive)
    }
    @Test fun failedArticleWrite()=failWrite("articles")
    @Test fun failedCardWrite()=failWrite("cards")
    @Test fun failedDraftWrite()=failWrite("drafts")
    @Test fun failedSettingsWrite()=failWrite("kv")
    @Test fun failedSpaceWrite()=failWrite("spaces")

    private val scope=CoroutineScope(Dispatchers.Unconfined+SupervisorJob())
    @After fun cleanup() { scope.cancel() }
    @Test fun pendingWorkRestartsAsInterruptedWithoutText() {
        val board=StudyTasks(context,scope)
        board.begin("全文翻译 · 不保留原文标题")
        val restored=StudyTasks(context,scope).items.single()
        assertEquals("未完成",restored.status)
        assertEquals("全文翻译",restored.name)
        assertNull(restored.retry)
    }
    @Test fun completedItemsAreNotResubmitted() {
        val board=StudyTasks(context,scope)
        board.finish(board.begin("任务"),"完成")
        assertTrue(StudyTasks(context,scope).items.isEmpty())
    }
    @Test fun activeItemsSurviveHistoryPruning() {
        val board=StudyTasks(context,scope)
        val first=board.begin("长任务")
        repeat(30) { board.finish(board.begin("短任务"),"完成") }
        assertTrue(first in board.items)
        assertTrue(board.items.size<=21)
    }
    @Test fun failedTaskCannotStopNextOne() {
        val board=StudyTasks(context,scope)
        val old=board.begin("任务")
        old.cancel={ fail() }
        board.finish(old,"停止",false)
        assertNull(old.cancel)
        assertNotEquals(old.id,board.begin("任务").id)
    }
    @Test fun resetClearsPreviousWork() {
        val board=StudyTasks(context,scope)
        board.begin("任务")
        board.reset()
        assertTrue(board.items.isEmpty())
        assertTrue(StudyTasks(context,scope).items.isEmpty())
    }
    @Test fun comparisonWaitsForConfirmation() {
        val board=StudyTasks(context,scope)
        val work=board.begin("重画")
        board.pending=work
        board.finish(work,"对比",pending=true)
        assertEquals("等待确认",work.status)
        board.clearComparison()
        assertEquals("最近完成",work.status)
    }
    private fun queueCase(cancelFirst:Boolean, cancelSecond:Boolean)=runBlocking {
        val gate=CompletableDeferred<Unit>()
        val board=StudyTasks(context,scope)
        val cache=ImageCache(java.io.File(context.cacheDir,"images-"+java.util.UUID.randomUUID()))
        val model=ImageModel("","test","local","fake",1)
        val images=GameImageService(cache,{model},scope)
        val pipeline=GameImagePipeline(scope,DepictabilityChecker({null}),images,{emptyMap()},{},{model},
            generatorOf={ImageGenerator { gate.await(); byteArrayOf(1,2,3) }})
        val a=GameWord("apple","苹果")
        val b=GameWord("banana","香蕉")
        val one=board.enqueue(pipeline,listOf(a),true,true,"one")
        assertSame(one,board.enqueue(pipeline,listOf(a),true,true,"one"))
        val two=board.enqueue(pipeline,listOf(b),true,true,"two")
        assertEquals("排队中",two.item.detail)
        if(cancelSecond) two.cancel()
        if(cancelFirst) { one.cancel(); withTimeout(10000) { one.job.join() } }
        gate.complete(Unit)
        withTimeout(10000) { one.job.join(); two.job.join() }
        assertEquals(!cancelFirst,cache.get(a.key)!=null)
        assertEquals(!cancelSecond,cache.get(b.key)!=null)
        cache.dir.deleteRecursively()
        Unit
    }
    @Test fun stopWaitingBatch()=queueCase(false,true)
    @Test fun stopRunningBatch()=queueCase(true,false)
    @Test fun runBatchesInOrder()=queueCase(false,false)
    @Test fun segmentedPlanBackupRestore() {
        val plan=app.yejian.english.domain.game.StudyPlan("big","large")
        val packed=app.yejian.english.domain.game.PlanCodec.encode(plan)
        val key="game:plan:big"
        val backup=archive.copy(game=listOf(key+"\u0000"+packed))
        store.replaceAll(backup)
        assertEquals(backup.game,store.snapshot().game)
        val value="xyz123".repeat(400000)
        db.dao().clearKv()
        db.dao().insertKv(app.yejian.english.data.PlanStorage.split(key,value))
        assertEquals(key+"\u0000"+value,store.snapshot().game.single())
        runBlocking { db.dao().removePlanParts(app.yejian.english.data.PlanStorage.prefix(key)) }
        assertEquals(1,db.dao().kvSync().size)
    }
}
