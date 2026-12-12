package app.yejian.english.data

import app.yejian.english.data.db.*
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.cards.StoredCard
import app.yejian.english.domain.events.LearningEvent
import app.yejian.english.domain.srs.SrsState
import app.yejian.english.domain.space.Space
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 本地优先存储：所有学习数据保存在设备 Room 数据库中。 */
class Repository(private val dao: YejianDao) {
    private val json = Json { ignoreUnknownKeys = true }
    suspend fun loadArticles() = dao.articles().map { json.decodeFromString<Article>(it.json) }
    suspend fun saveArticle(a: Article) = dao.upsertArticle(ArticleEntity(a.id, a.title, a.isDemo, json.encodeToString(a), a.createdAt, a.spaceId, a.isPinned, a.readingStatus, a.lastOpenedAt))
    suspend fun loadSpaces() = dao.spaces().map { Space(it.id, it.name, it.description, it.sortOrder, it.createdAt, it.updatedAt, it.isDefault, it.isPinned) }
    suspend fun saveSpace(s: Space) = dao.upsertSpace(SpaceEntity(s.id, s.name, s.description, s.sortOrder, s.createdAt, s.updatedAt, s.isDefault, s.isPinned))
    suspend fun deleteSpace(id: String) = dao.deleteSpace(id)
    suspend fun deleteArticle(id: String) = dao.deleteArticle(id)
    suspend fun loadWords() = dao.words().map { app.yejian.english.domain.vocab.WordMark(it.lemma, it.status, it.updatedAt) }
    suspend fun saveWord(m: app.yejian.english.domain.vocab.WordMark) = if (m.status == app.yejian.english.domain.vocab.WordStatus.UNKNOWN.name) dao.deleteWord(m.lemma) else dao.upsertWord(WordMasteryEntity(m.lemma, m.status, m.updatedAt))
    suspend fun loadCards() = dao.cards().map { json.decodeFromString<StoredCard>(it.json) to json.decodeFromString<SrsState>(it.srsJson) }
    suspend fun saveCard(c: StoredCard, s: SrsState) = dao.upsertCard(CardEntity(c.id, json.encodeToString(c), json.encodeToString(s)))
    suspend fun deleteCard(id: String) = dao.deleteCard(id)
    suspend fun loadDrafts() = dao.drafts()
    suspend fun saveDraft(key: String, text: String, done: Boolean) = dao.upsertDraft(DraftEntity(key, text, done))
    suspend fun recordEvent(e: LearningEvent) = dao.insertEvent(EventEntity(e.eventId, json.encodeToString(e), e.isDemo, e.epochMillis)) != -1L
    suspend fun loadEvents() = dao.events().map { json.decodeFromString<LearningEvent>(it.json) }
    suspend fun kv() = dao.kv().associate { it.k to it.v }
    suspend fun putKv(k: String, v: String) = dao.putKv(KvEntity(k, v))
}
