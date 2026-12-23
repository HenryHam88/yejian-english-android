package app.yejian.english.data.db

import androidx.room.*

@Entity(tableName = "articles", indices = [Index("spaceId")])
data class ArticleEntity(@PrimaryKey val id: String, val title: String, val isDemo: Boolean, val json: String, val createdAt: Long, @ColumnInfo(defaultValue = "'default'") val spaceId: String = "default",
    @ColumnInfo(defaultValue = "0") val isPinned: Boolean = false, @ColumnInfo(defaultValue = "'UNREAD'") val readingStatus: String = "UNREAD", @ColumnInfo(defaultValue = "0") val lastOpenedAt: Long = 0L)
@Entity(tableName = "spaces") data class SpaceEntity(@PrimaryKey val id: String, val name: String, val description: String, val sortOrder: Int, val createdAt: Long, val updatedAt: Long, val isDefault: Boolean, @ColumnInfo(defaultValue = "0") val isPinned: Boolean = false)
/** 全局词汇掌握：词元 → 状态（KNOWN / MARKED_UNKNOWN / LEARNING）。 */
@Entity(tableName = "word_mastery") data class WordMasteryEntity(@PrimaryKey val lemma: String, val status: String, val updatedAt: Long)
@Entity(tableName = "cards") data class CardEntity(@PrimaryKey val id: String, val json: String, val srsJson: String)
@Entity(tableName = "drafts") data class DraftEntity(@PrimaryKey val key: String, val text: String, val done: Boolean)
@Entity(tableName = "events") data class EventEntity(@PrimaryKey val eventId: String, val json: String, val isDemo: Boolean, val at: Long)
@Entity(tableName = "kv") data class KvEntity(@PrimaryKey val k: String, val v: String)

@Entity(tableName="agent_log",primaryKeys=["op","item"])
data class AgentEntry(val op:String,val item:String,val snapshot:String,val afterHash:String,val created:Long)

@Dao interface YejianDao {
    @Insert suspend fun appendAgent(entry:AgentEntry)
    @Query("SELECT * FROM agent_log WHERE op=:op") suspend fun receipt(op:String):List<AgentEntry>
    @Query("DELETE FROM agent_log") fun invalidateAgents()

    @Query("SELECT * FROM articles ORDER BY createdAt DESC") suspend fun articles(): List<ArticleEntity>
    @Upsert suspend fun upsertArticle(a: ArticleEntity)
    @Query("DELETE FROM articles WHERE id = :id") suspend fun deleteArticle(id: String)
    @Query("SELECT * FROM spaces") suspend fun spaces(): List<SpaceEntity>
    @Upsert suspend fun upsertSpace(s: SpaceEntity)
    @Query("DELETE FROM spaces WHERE id = :id AND isDefault = 0") suspend fun deleteSpace(id: String)
    @Query("SELECT * FROM word_mastery") suspend fun words(): List<WordMasteryEntity>
    @Upsert suspend fun upsertWord(w: WordMasteryEntity)
    @Query("DELETE FROM word_mastery WHERE lemma = :lemma") suspend fun deleteWord(lemma: String)
    @Query("SELECT * FROM word_mastery") fun wordsSync(): List<WordMasteryEntity>
    @Query("DELETE FROM word_mastery") fun clearWords()
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun insertWords(a: List<WordMasteryEntity>)
    @Query("SELECT * FROM cards") suspend fun cards(): List<CardEntity>
    @Upsert suspend fun upsertCard(c: CardEntity)
    @Query("DELETE FROM cards WHERE id = :id") suspend fun deleteCard(id: String)
    @Query("SELECT * FROM drafts") suspend fun drafts(): List<DraftEntity>
    @Upsert suspend fun upsertDraft(d: DraftEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertEvent(e: EventEntity): Long
    @Query("DELETE FROM events WHERE eventId = :eventId") suspend fun deleteEvent(eventId: String)
    @Query("SELECT * FROM events") suspend fun events(): List<EventEntity>
    @Query("SELECT * FROM kv") suspend fun kv(): List<KvEntity>
    @Upsert suspend fun putKv(e: KvEntity)
    @Query("DELETE FROM kv WHERE substr(k,1,length(:prefix)) = :prefix") suspend fun removePlanParts(prefix:String)

    // —— 整库备份/恢复（在后台线程同步调用，事务内原子替换）——
    @Query("SELECT * FROM articles") fun articlesSync(): List<ArticleEntity>
    @Query("SELECT * FROM cards") fun cardsSync(): List<CardEntity>
    @Query("SELECT * FROM drafts") fun draftsSync(): List<DraftEntity>
    @Query("SELECT * FROM events") fun eventsSync(): List<EventEntity>
    @Query("SELECT * FROM kv") fun kvSync(): List<KvEntity>
    @Query("SELECT * FROM spaces") fun spacesSync(): List<SpaceEntity>
    @Query("DELETE FROM spaces") fun clearSpaces()
    @Insert fun insertSpaces(a: List<SpaceEntity>)
    @Query("DELETE FROM articles") fun clearArticles()
    @Query("DELETE FROM cards") fun clearCards()
    @Query("DELETE FROM drafts WHERE `key` = :key") suspend fun deleteDraftKey(key: String)
    @Query("DELETE FROM kv WHERE k = :key") suspend fun removeEntry(key: String)
    @Query("DELETE FROM drafts") fun clearDrafts()
    @Query("DELETE FROM events") fun clearEvents()
    @Query("DELETE FROM kv") fun clearKv()
    @Insert fun insertArticles(a: List<ArticleEntity>)
    @Insert fun insertCards(a: List<CardEntity>)
    @Insert fun insertDrafts(a: List<DraftEntity>)
    @Insert fun insertEvents(a: List<EventEntity>)
    @Insert fun insertKv(a: List<KvEntity>)
}

@Database(entities = [ArticleEntity::class, SpaceEntity::class, WordMasteryEntity::class, CardEntity::class, DraftEntity::class, EventEntity::class, KvEntity::class, AgentEntry::class], version = 4, exportSchema = false)
abstract class YejianDb : RoomDatabase() { abstract fun dao(): YejianDao }
