package app.yejian.english.data

import app.yejian.english.data.db.*
import app.yejian.english.domain.backup.BackupPayload
import app.yejian.english.domain.backup.LocalStore
import app.yejian.english.domain.backup.PrefsFilter
import app.yejian.english.domain.space.Space
import app.yejian.english.domain.space.SpaceRestore
import java.io.File

/** Room 整库快照与原子替换（事务失败自动回滚原库）。需在后台线程调用。 */
class RoomLocalStore(private val db: YejianDb, private val dataDir: File) : LocalStore {
    private val dao = db.dao()
    override val freeBytes: Long get() = dataDir.usableSpace
    override fun isEmpty() = dao.articlesSync().none { !it.isDemo } && dao.cardsSync().isEmpty()
    override fun snapshot(): BackupPayload = db.runInTransaction(java.util.concurrent.Callable {
        val savedCards = dao.cardsSync()
        val kv = dao.kvSync().associate { it.k to it.v }
        BackupPayload(
            articles = dao.articlesSync().map { it.json },
            spaces = dao.spacesSync().map { kotlinx.serialization.json.Json.encodeToString(app.yejian.english.domain.space.Space.serializer(), Space(it.id, it.name, it.description, it.sortOrder, it.createdAt, it.updatedAt, it.isDefault, it.isPinned)) },
            words = dao.wordsSync().map { app.yejian.english.domain.vocab.WordMasteryBook.encode(app.yejian.english.domain.vocab.WordMark(it.lemma, it.status, it.updatedAt)) },
            cards = savedCards.map { it.json },
            srs = savedCards.associate { it.id to it.srsJson },
            events = dao.eventsSync().map { it.json },
            drafts = dao.draftsSync().associate { it.key to (if (it.done) "1" else "0") + it.text },
            readingPositions = kv.filterKeys { it.startsWith("pos:") },
            banks = kv.filterKeys { it.startsWith("bank:") }.map { (k, v) -> k + "\u0000" + v },
            strategies = kv.filterKeys { it.startsWith("strategy:") }.map { (k, v) -> k + "\u0000" + v },
            templates = kv.filterKeys { it.startsWith("prompt:") }.map { (k, v) -> k + "\u0000" + v },
            prefs = PrefsFilter.safe(kv),
            game = kv.filterKeys { it.startsWith(app.yejian.english.domain.game.GameKv.PREFIX) && it != app.yejian.english.domain.game.GameKv.SESSION && kv[it].orEmpty().isNotBlank() }.map { (k, v) -> k + "\u0000" + v },
        )
    })
    override fun replaceAll(p: BackupPayload) = db.runInTransaction {
        dao.clearSpaces(); dao.clearWords(); dao.clearArticles(); dao.clearCards(); dao.clearDrafts(); dao.clearEvents(); dao.clearKv()
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val sp = SpaceRestore.fromBackup(p.spaces, System.currentTimeMillis())
        dao.insertSpaces(sp.map { SpaceEntity(it.id, it.name, it.description, it.sortOrder, it.createdAt, it.updatedAt, it.isDefault, it.isPinned) })
        val known = sp.map { it.id }.toSet()
        dao.insertWords(app.yejian.english.domain.vocab.WordRestore.fromBackup(p.words).map { WordMasteryEntity(it.lemma, it.status, it.updatedAt) })
        dao.insertArticles(p.articles.map { j -> val a0 = json.decodeFromString(app.yejian.english.domain.article.Article.serializer(), j); val ok = a0.spaceId in known; val a = if (ok) a0 else a0.copy(spaceId = "default"); ArticleEntity(a.id, a.title, a.isDemo, if (ok) j else json.encodeToString(app.yejian.english.domain.article.Article.serializer(), a), a.createdAt, a.spaceId, a.isPinned, a.readingStatus, a.lastOpenedAt) })
        dao.insertCards(p.cards.map { j -> val c = json.decodeFromString(app.yejian.english.domain.cards.StoredCard.serializer(), j); CardEntity(c.id, j, p.srs[c.id] ?: "{}") })
        dao.insertDrafts(p.drafts.map { (k, v) -> DraftEntity(k, v.drop(1), v.startsWith("1")) })
        dao.insertEvents(p.events.map { j -> val e = json.decodeFromString(app.yejian.english.domain.events.LearningEvent.serializer(), j); EventEntity(e.eventId, j, e.isDemo, e.epochMillis) })
        val kv = p.prefs + p.readingPositions + (p.banks + p.strategies + p.templates + p.game.filter { it.startsWith(app.yejian.english.domain.game.GameKv.PREFIX) }).associate { it.substringBefore("\u0000") to it.substringAfter("\u0000") }
        dao.insertKv(kv.map { KvEntity(it.key, it.value) })
    }
}
