package app.yejian.english.data

import app.yejian.english.data.db.*
import app.yejian.english.domain.backup.BackupPayload
import app.yejian.english.domain.backup.LocalStore
import app.yejian.english.domain.backup.PrefsFilter
import java.io.File

/** Room 整库快照与原子替换（事务失败自动回滚原库）。需在后台线程调用。 */
class RoomLocalStore(private val db: YejianDb, private val dataDir: File) : LocalStore {
    private val dao = db.dao()
    override val freeBytes: Long get() = dataDir.usableSpace
    override fun isEmpty() = dao.articlesSync().none { !it.isDemo } && dao.cardsSync().isEmpty()
    override fun snapshot(): BackupPayload {
        val kv = dao.kvSync().associate { it.k to it.v }
        return BackupPayload(
            articles = dao.articlesSync().map { it.json },
            cards = dao.cardsSync().map { it.json },
            srs = dao.cardsSync().associate { it.id to it.srsJson },
            events = dao.eventsSync().map { it.json },
            drafts = dao.draftsSync().associate { it.key to (if (it.done) "1" else "0") + it.text },
            readingPositions = kv.filterKeys { it.startsWith("pos:") },
            banks = kv.filterKeys { it.startsWith("bank:") }.map { (k, v) -> k + "\u0000" + v },
            strategies = kv.filterKeys { it.startsWith("strategy:") }.map { (k, v) -> k + "\u0000" + v },
            templates = kv.filterKeys { it.startsWith("prompt:") }.map { (k, v) -> k + "\u0000" + v },
            prefs = PrefsFilter.safe(kv),
        )
    }
    override fun replaceAll(p: BackupPayload) = db.runInTransaction {
        dao.clearArticles(); dao.clearCards(); dao.clearDrafts(); dao.clearEvents(); dao.clearKv()
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        dao.insertArticles(p.articles.map { j -> val a = json.decodeFromString(app.yejian.english.domain.article.Article.serializer(), j); ArticleEntity(a.id, a.title, a.isDemo, j, a.createdAt) })
        dao.insertCards(p.cards.map { j -> val c = json.decodeFromString(app.yejian.english.domain.cards.StoredCard.serializer(), j); CardEntity(c.id, j, p.srs[c.id] ?: "{}") })
        dao.insertDrafts(p.drafts.map { (k, v) -> DraftEntity(k, v.drop(1), v.startsWith("1")) })
        dao.insertEvents(p.events.map { j -> val e = json.decodeFromString(app.yejian.english.domain.events.LearningEvent.serializer(), j); EventEntity(e.eventId, j, e.isDemo, e.epochMillis) })
        val kv = p.prefs + p.readingPositions + (p.banks + p.strategies + p.templates).associate { it.substringBefore("\u0000") to it.substringAfter("\u0000") }
        dao.insertKv(kv.map { KvEntity(it.key, it.value) })
    }
}
