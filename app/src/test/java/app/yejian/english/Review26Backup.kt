package app.yejian.english

import android.app.Application
import app.yejian.english.domain.importer.SourceInfo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.data.RoomLocalStore
import app.yejian.english.data.db.YejianDb
import app.yejian.english.data.db.KvEntity
import app.yejian.english.domain.article.*
import app.yejian.english.domain.backup.BackupPayload
import app.yejian.english.domain.cards.*
import app.yejian.english.domain.srs.*
import app.yejian.english.domain.translation.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Review26Backup {
    @Test fun smartSourcesAndCardAnchorsSurviveRestore(){
        val app=ApplicationProvider.getApplicationContext<Application>()
        val db=Room.inMemoryDatabaseBuilder(app,YejianDb::class.java).allowMainThreadQueries().build()
        try {
            val store=RoomLocalStore(db,app.filesDir)
            val meta=SourceInfo(batch="test",group="Unit 2",pages=listOf("Book · 3"),attachments=mapOf("答案" to "A"),original="River bank.")
            val a=ArticleFactory.create("a","River",listOf("River bank."),false,0L).copy(sourceInfo=meta)
            val card=StoredCard("c",TestPoint("bank","n","r"),CardMode.RECOGNIZE,"河岸",
                listOf(Occurrence("a",SpanAnchor("s0001",6,10,1),"bank")),"b")
            val payload=BackupPayload(articles=listOf(Json.encodeToString(Article.serializer(),a)),cards=listOf(Json.encodeToString(StoredCard.serializer(),card)))
            store.replaceAll(payload)
            store.replaceAll(store.snapshot())
            val out=store.snapshot()
            assertEquals(a,Json.decodeFromString(Article.serializer(),out.articles.single()))
            assertEquals(payload.cards,out.cards)
        } finally {db.close()}
    }
    @Test fun replaceTwiceAndRollbackMalformedArchive() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, YejianDb::class.java).allowMainThreadQueries().build()
        try {
            val store = RoomLocalStore(db,app.filesDir)
            val key = DraftKey("a",1,Granularity.SENTENCE,"s0001")
            val issue = Issue("id", Verdict.SUBSTANTIVE_ERROR, "bank","银行",ErrorType.MEANING,"看上下文")
            val error = Correction(key, issue, "River bank.", "河银行", retry = true)
            val article = ArticleFactory.create("a","River",listOf("River bank."),false,0L,"missing")
                .copy(archived = true, favorite = true, trashedAt = 42L, tags = listOf("河"), corrections = listOf(error))
            val card = StoredCard("c",TestPoint("bank","n","r"), CardMode.RECOGNIZE,"河岸",
                listOf(Occurrence("a", SpanAnchor("s0001",6,10,1),"bank")), "b")
            val payload = BackupPayload(
                articles = listOf(Json.encodeToString(Article.serializer(),article)),
                cards = listOf(Json.encodeToString(StoredCard.serializer(),card)),
                srs = mapOf("c" to Json.encodeToString(SrsState.serializer(), SrsState(reps = 2, due = 123456L))),
                drafts = mapOf(Json.encodeToString(DraftKey.serializer(),key) to "0草稿"),
                readingPositions = mapOf("pos:anchor:a:1" to "1,20","pos:overview" to "true"))
            store.replaceAll(payload)
            store.replaceAll(store.snapshot())
            assertTrue(runCatching { store.replaceAll(payload.copy(articles = listOf("{"))) }.isFailure)
            assertTrue(runCatching { store.replaceAll(payload.copy(srs=mapOf("c" to "{"))) }.isFailure)
            val privateRows = listOf("ai:book", "trans:a:1", "game:session", "migr:status3")
                .map { KvEntity(it, "1") }
            db.dao().insertKv(privateRows)
            val undo = store.checkpoint()
            assertEquals(mapOf("migr:status3" to "1"),store.snapshot().prefs)
            store.replaceAll(BackupPayload())
            undo()
            assertTrue(db.dao().kvSync().containsAll(privateRows))
            val out = store.snapshot()
            assertEquals(article.copy(spaceId="default"),Json.decodeFromString(Article.serializer(),out.articles.single()))
            assertEquals(payload.drafts, out.drafts)
            assertEquals(payload.readingPositions,out.readingPositions)
            assertEquals(payload.srs,out.srs)
            assertEquals(payload.cards,out.cards)
        } finally { db.close() }
    }
}
