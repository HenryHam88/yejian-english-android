package app.yejian.english.data.db

import androidx.room.*

@Entity(tableName = "articles") data class ArticleEntity(@PrimaryKey val id: String, val title: String, val isDemo: Boolean, val json: String, val createdAt: Long)
@Entity(tableName = "cards") data class CardEntity(@PrimaryKey val id: String, val json: String, val srsJson: String)
@Entity(tableName = "drafts") data class DraftEntity(@PrimaryKey val key: String, val text: String, val done: Boolean)
@Entity(tableName = "events") data class EventEntity(@PrimaryKey val eventId: String, val json: String, val isDemo: Boolean, val at: Long)
@Entity(tableName = "kv") data class KvEntity(@PrimaryKey val k: String, val v: String)

@Dao interface YejianDao {
    @Query("SELECT * FROM articles ORDER BY createdAt DESC") suspend fun articles(): List<ArticleEntity>
    @Upsert suspend fun upsertArticle(a: ArticleEntity)
    @Query("DELETE FROM articles WHERE id = :id") suspend fun deleteArticle(id: String)
    @Query("SELECT * FROM cards") suspend fun cards(): List<CardEntity>
    @Upsert suspend fun upsertCard(c: CardEntity)
    @Query("DELETE FROM cards WHERE id = :id") suspend fun deleteCard(id: String)
    @Query("SELECT * FROM drafts") suspend fun drafts(): List<DraftEntity>
    @Upsert suspend fun upsertDraft(d: DraftEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertEvent(e: EventEntity): Long
    @Query("SELECT * FROM events") suspend fun events(): List<EventEntity>
    @Query("SELECT * FROM kv") suspend fun kv(): List<KvEntity>
    @Upsert suspend fun putKv(e: KvEntity)

    // —— 整库备份/恢复（在后台线程同步调用，事务内原子替换）——
    @Query("SELECT * FROM articles") fun articlesSync(): List<ArticleEntity>
    @Query("SELECT * FROM cards") fun cardsSync(): List<CardEntity>
    @Query("SELECT * FROM drafts") fun draftsSync(): List<DraftEntity>
    @Query("SELECT * FROM events") fun eventsSync(): List<EventEntity>
    @Query("SELECT * FROM kv") fun kvSync(): List<KvEntity>
    @Query("DELETE FROM articles") fun clearArticles()
    @Query("DELETE FROM cards") fun clearCards()
    @Query("DELETE FROM drafts") fun clearDrafts()
    @Query("DELETE FROM events") fun clearEvents()
    @Query("DELETE FROM kv") fun clearKv()
    @Insert fun insertArticles(a: List<ArticleEntity>)
    @Insert fun insertCards(a: List<CardEntity>)
    @Insert fun insertDrafts(a: List<DraftEntity>)
    @Insert fun insertEvents(a: List<EventEntity>)
    @Insert fun insertKv(a: List<KvEntity>)
}

@Database(entities = [ArticleEntity::class, CardEntity::class, DraftEntity::class, EventEntity::class, KvEntity::class], version = 1, exportSchema = false)
abstract class YejianDb : RoomDatabase() { abstract fun dao(): YejianDao }
