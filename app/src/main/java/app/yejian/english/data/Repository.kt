package app.yejian.english.data

import androidx.room.withTransaction
import app.yejian.english.data.db.*
import app.yejian.english.domain.article.Article
import app.yejian.english.domain.cards.StoredCard
import app.yejian.english.domain.events.LearningEvent
import app.yejian.english.domain.srs.SrsState
import app.yejian.english.domain.space.Space
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** 加载报告（中19）：逐行 decode 跳过的坏行计数与分段错误，供 UI/AppState 上报，不再一行坏数据拖垮启动。 */
data class LoadReport(val skippedRows: Map<String, Int> = emptyMap(), val sectionErrors: Map<String, String> = emptyMap()) {
    val skippedTotal: Int get() = skippedRows.values.sum()
    val hasIssues: Boolean get() = skippedTotal > 0 || sectionErrors.isNotEmpty()
}

/** loadAllSafe 的全量结果（中18/中19）：恢复后 AppState 应以此全量重置内存状态，而不是合并旧状态。 */
data class LoadedData(
    val articles: List<Article>, val spaces: List<Space>,
    val words: List<app.yejian.english.domain.vocab.WordMark>,
    val cards: List<Pair<StoredCard, SrsState>>, val drafts: List<DraftEntity>,
    val events: List<LearningEvent>, val kv: Map<String, String>, val report: LoadReport,
)

/**
 * 本地优先存储：所有学习数据保存在设备 Room 数据库中。
 *
 * S6 数据侧：所有写操作经同一把 Mutex 串行化（旧值不会后落盘覆盖新值、写之间不交错），
 * 错误直接上抛不吞（调用方 launch 处需 try/catch 上报，A 批）；多步写用 [writeTx] 包成一个事务。
 * 构造时传 [db] 才能用真事务；只传 dao 时 writeTx 退化为串行执行（仍串行、错误上抛）。
 * AppState 调用点建议：Repository(db.dao(), db)。
 */
class Repository(private val dao: YejianDao, private val db: YejianDb? = null) {
    private val json = Json { ignoreUnknownKeys = true }
    private val writeMutex = Mutex()
    @Volatile var lastLoadReport: LoadReport = LoadReport(); private set

    private class WriteHeld : AbstractCoroutineContextElement(Key) { companion object Key : CoroutineContext.Key<WriteHeld> }

    /**
     * 串行写：同一时刻只有一个写在执行；已在写临界区内时直接执行（可重入）。异常原样上抛。
     * 注意：不要在 write 块内 launch 新协程再调用写方法（子协程会继承 WriteHeld 临界区标记而跳过互斥）；
     * 需要并发写请把 launch 放到临界区外。
     */
    suspend fun <T> write(block: suspend () -> T): T {
        if (currentCoroutineContext()[WriteHeld] != null) return block()
        return writeMutex.withLock { withContext(WriteHeld()) { block() } }
    }

    /** 串行事务写：block 内的 save 系列/putKv 等与本事务同临界区；有 db 时整段在一个 Room 事务内，异常回滚并上抛。 */
    suspend fun <T> writeTx(block: suspend Repository.() -> T): T = write {
        val database = db
        if (database != null) database.withTransaction { block() } else block()
    }

    // —— 逐行容错加载（中19）：坏行跳过并计数，绝不因一行坏 JSON 崩启动 ——
    private fun <T> decodeRows(name: String, rows: List<String>, skipped: MutableMap<String, Int>, decode: (String) -> T): List<T> {
        val out = ArrayList<T>(rows.size)
        for (r in rows) {
            try { out += decode(r) } catch (e: CancellationException) { throw e }
            catch (e: Exception) { skipped[name] = (skipped[name] ?: 0) + 1 }
        }
        return out
    }

    suspend fun loadArticles(): List<Article> {
        val skipped = HashMap<String, Int>()
        val out = decodeRows("articles", dao.articles().map { it.json }, skipped) { json.decodeFromString<Article>(it) }
        lastLoadReport = lastLoadReport.copy(skippedRows = lastLoadReport.skippedRows + skipped)
        return out
    }
    suspend fun saveArticle(a: Article) = write { dao.upsertArticle(ArticleEntity(a.id, a.title, a.isDemo, json.encodeToString(a), a.createdAt, a.spaceId, a.isPinned, a.readingStatus, a.lastOpenedAt)) }
    suspend fun loadSpaces() = dao.spaces().map { Space(it.id, it.name, it.description, it.sortOrder, it.createdAt, it.updatedAt, it.isDefault, it.isPinned) }
    suspend fun saveSpace(s: Space) = write { dao.upsertSpace(SpaceEntity(s.id, s.name, s.description, s.sortOrder, s.createdAt, s.updatedAt, s.isDefault, s.isPinned)) }
    suspend fun deleteSpace(id: String) = write { dao.deleteSpace(id) }
    /** 删文章并清其 kv 孤儿缓存（译文/阅读进度，中24）。点词缓存 sense:* 键不含文章 id，需另行按 segment 清理或整表修剪。 */
    suspend fun deleteArticle(id: String) = writeTx {
        dao.deleteArticle(id)
        dao.deleteKvByPrefix("trans:$id:")
        dao.deleteKv("pos:read:$id")
    }
    suspend fun loadWords() = dao.words().map { app.yejian.english.domain.vocab.WordMark(it.lemma, it.status, it.updatedAt) }
    suspend fun saveWord(m: app.yejian.english.domain.vocab.WordMark) = write {
        if (m.status == app.yejian.english.domain.vocab.WordStatus.UNKNOWN.name) dao.deleteWord(m.lemma)
        else dao.upsertWord(WordMasteryEntity(m.lemma, m.status, m.updatedAt))
    }
    suspend fun loadCards(): List<Pair<StoredCard, SrsState>> {
        val skipped = HashMap<String, Int>()
        val out = ArrayList<Pair<StoredCard, SrsState>>()
        for (row in dao.cards()) {
            try { out += json.decodeFromString<StoredCard>(row.json) to json.decodeFromString<SrsState>(row.srsJson) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { skipped["cards"] = (skipped["cards"] ?: 0) + 1 }
        }
        lastLoadReport = lastLoadReport.copy(skippedRows = lastLoadReport.skippedRows + skipped)
        return out
    }
    suspend fun saveCard(c: StoredCard, s: SrsState) = write { dao.upsertCard(CardEntity(c.id, json.encodeToString(c), json.encodeToString(s))) }
    suspend fun deleteCard(id: String) = write { dao.deleteCard(id) }
    suspend fun loadDrafts() = dao.drafts()
    suspend fun saveDraft(key: String, text: String, done: Boolean) = write { dao.upsertDraft(DraftEntity(key, text, done)) }
    suspend fun deleteDraft(key: String) = write { dao.deleteDraft(key) }
    suspend fun recordEvent(e: LearningEvent) = write { dao.insertEvent(EventEntity(e.eventId, json.encodeToString(e), e.isDemo, e.epochMillis)) != -1L }
    suspend fun loadEvents(): List<LearningEvent> {
        val skipped = HashMap<String, Int>()
        val out = decodeRows("events", dao.events().map { it.json }, skipped) { json.decodeFromString<LearningEvent>(it) }
        lastLoadReport = lastLoadReport.copy(skippedRows = lastLoadReport.skippedRows + skipped)
        return out
    }
    suspend fun kv() = dao.kv().associate { it.k to it.v }
    suspend fun putKv(k: String, v: String) = write { dao.putKv(KvEntity(k, v)) }
    /** 批量 kv 写（单临界区/事务），替代逐个 launch putKv。 */
    suspend fun putKvAll(entries: Map<String, String>) = writeTx { entries.forEach { (k, v) -> dao.putKv(KvEntity(k, v)) } }

    // —— kv 孤儿清理与分页/按需加载（中24）——
    suspend fun deleteKv(k: String): Int = write { dao.deleteKv(k) }
    /** 按前缀删 kv，返回删除行数。AppState 调用点：删文章后 deleteKvByPrefix("trans:<id>:")（deleteArticle 已内置）、清点词缓存 deleteKvByPrefix("sense:")。 */
    suspend fun deleteKvByPrefix(prefix: String): Int {
        require(prefix.isNotEmpty()) { "prefix 不能为空（会删光 kv）" }
        return write { dao.deleteKvByPrefix(prefix) }
    }
    /** 清某篇文章的全部 kv 缓存（译文、阅读进度）；返回删除行数。 */
    suspend fun deleteArticleCaches(articleId: String): Int = writeTx {
        dao.deleteKvByPrefix("trans:$articleId:") + dao.deleteKv("pos:read:$articleId")
    }
    suspend fun kvCount(): Int = dao.kvCount()
    suspend fun kvPage(limit: Int, offset: Int): Map<String, String> =
        dao.kvPage(limit.coerceIn(1, 5000), offset.coerceAtLeast(0)).associate { it.k to it.v }
    suspend fun kvByPrefix(prefix: String, limit: Int = 1000, offset: Int = 0): Map<String, String> =
        dao.kvByPrefix(prefix, limit.coerceIn(1, 5000), offset.coerceAtLeast(0)).associate { it.k to it.v }
    /**
     * 启动加载（中24）：默认排除体积最大的 sense:* 点词缓存，启动先拿其余 kv；
     * sense 缓存随后用 [kvByPrefix] 分页按需 preload。AppState.loadAll 调用点改用本方法 + 分页补 sense。
     */
    suspend fun kvForStartup(excludePrefix: String = "sense:"): Map<String, String> =
        dao.kvExcludingPrefix(excludePrefix).associate { it.k to it.v }

    /**
     * 全量容错加载（中18/中19）：每段独立兜底，坏行跳过计数、整段失败记 sectionErrors 并给空结果，
     * 不因数据损坏崩启动。恢复完成后 AppState 应调用本方法并**全量重置**内存状态。
     */
    suspend fun loadAllSafe(): LoadedData {
        val skipped = HashMap<String, Int>()
        val errors = HashMap<String, String>()
        suspend fun <T> section(name: String, empty: T, block: suspend () -> T): T =
            try { block() } catch (e: CancellationException) { throw e }
            catch (e: Exception) { errors[name] = e.message ?: e.javaClass.simpleName; empty }
        val articles = section("articles", emptyList<Article>()) {
            decodeRows("articles", dao.articles().map { it.json }, skipped) { json.decodeFromString<Article>(it) }
        }
        val spaces = section("spaces", emptyList<Space>()) { loadSpaces() }
        val words = section("words", emptyList<app.yejian.english.domain.vocab.WordMark>()) { loadWords() }
        val cards = section("cards", emptyList<Pair<StoredCard, SrsState>>()) {
            val out = ArrayList<Pair<StoredCard, SrsState>>()
            for (row in dao.cards()) {
                try { out += json.decodeFromString<StoredCard>(row.json) to json.decodeFromString<SrsState>(row.srsJson) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { skipped["cards"] = (skipped["cards"] ?: 0) + 1 }
            }
            out
        }
        val drafts = section("drafts", emptyList<DraftEntity>()) { loadDrafts() }
        val events = section("events", emptyList<LearningEvent>()) {
            decodeRows("events", dao.events().map { it.json }, skipped) { json.decodeFromString<LearningEvent>(it) }
        }
        // kv 走启动分页口径（中24）：排除 sense: 点词缓存，调用方用 kvByPrefix 分页补载
        val kv = section("kv", emptyMap<String, String>()) { kvForStartup() }
        val report = LoadReport(skipped, errors)
        lastLoadReport = report
        return LoadedData(articles, spaces, words, cards, drafts, events, kv, report)
    }
}
