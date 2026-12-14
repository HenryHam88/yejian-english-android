package app.yejian.english.data

import android.os.StatFs
import app.yejian.english.data.db.*
import app.yejian.english.domain.backup.AttachmentMeta
import app.yejian.english.domain.backup.BackupKvPolicy
import app.yejian.english.domain.backup.BackupLimits
import app.yejian.english.domain.backup.BackupPayload
import app.yejian.english.domain.backup.FileRollbackStore
import app.yejian.english.domain.backup.LocalStore
import app.yejian.english.domain.backup.PrefsFilter
import app.yejian.english.domain.backup.ReplaceReport
import app.yejian.english.domain.backup.RollbackStore
import app.yejian.english.domain.space.Space
import app.yejian.english.domain.space.SpaceRestore
import java.io.File

/** 真实可用空间（中20）：StatFs 查询，失败回退 File.usableSpace。UI 批导出目标的 freeBytes 应改用这里/ localStore.freeBytes，不要写 Long.MAX_VALUE。 */
object StorageSpace {
    fun freeBytes(dir: File): Long = runCatching {
        val path = if (dir.exists()) dir else dir.absoluteFile.parentFile ?: dir
        StatFs(path.absolutePath).availableBytes
    }.getOrElse { runCatching { dir.usableSpace }.getOrDefault(0L) }
}

/**
 * Room 整库快照与原子替换（事务失败自动回滚原库）。需在后台线程调用。
 *
 * - S6：snapshot 在一个读事务内一致读（导出快照不再跨写交错）。
 * - S4/中17：replaceAll 恢复侧再做 kv 白名单复检（ai:book 等注入键丢弃），
 *   且不清未被备份覆盖的本机 kv——本机 AI 服务配置（ai:*）等原样保留；
 *   仅修剪指向已不存在文章的 trans:/pos:read: 孤儿缓存。
 * - 中16：snapshot 真填 attachments/attachmentManifest。原始文件约定存于
 *   filesDir/attachments/<articleId>__<文件名>；本机未留存原件的文章在清单中标 stored=false，
 *   恢复预览据此如实报缺失数（BackupText.attachmentNote）。
 * - 中19：逐行 decode runCatching 跳过坏行并计数（lastReplaceReport），不因一行坏数据整库回滚。
 * - 中18：replaceAll 返回即事务已提交；调用方随后须全量重载（Repository.loadAllSafe）。
 */
class RoomLocalStore(private val db: YejianDb, private val dataDir: File) : LocalStore {
    private val dao = db.dao()
    private val attachmentsDir = File(dataDir, "attachments")
    @Volatile private var report: ReplaceReport? = null
    override val lastReplaceReport: ReplaceReport? get() = report
    override val freeBytes: Long get() = StorageSpace.freeBytes(dataDir)
    override fun isEmpty() = dao.articlesSync().none { !it.isDemo } && dao.cardsSync().isEmpty()
    override fun preservedAiKeys(): Set<String> =
        runCatching { dao.kvSync().map { it.k }.filter { it.startsWith("ai:") }.toSet() }.getOrDefault(emptySet())
    override fun rollbackStore(): RollbackStore = FileRollbackStore(File(dataDir, "rollback-snapshot.json"))

    override fun snapshot(): BackupPayload {
        // 一致读：全部表在同一事务内读取。
        val snap = db.runInTransaction(java.util.concurrent.Callable {
            SnapshotRows(dao.articlesSync(), dao.spacesSync(), dao.wordsSync(), dao.cardsSync(),
                dao.eventsSync(), dao.draftsSync(), dao.kvSync())
        })
        val kv = snap.kv.associate { it.k to it.v }
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        // 附件：扫描原件目录真打包（有存才打包），清单逐篇如实标注。
        val storedFiles = attachmentsDir.listFiles()?.filter { it.isFile }.orEmpty()
        val attachments = LinkedHashMap<String, String>()
        var totalB64 = 0L
        for (f in storedFiles) {
            if (attachments.size >= BackupLimits.MAX_ATTACHMENTS) break
            if (f.length() > BackupLimits.MAX_ATTACHMENT_B64 * 3L / 4) continue
            val b64 = runCatching { java.util.Base64.getEncoder().encodeToString(f.readBytes()) }.getOrNull() ?: continue
            if (totalB64 + b64.length > BackupLimits.MAX_ATTACHMENTS_TOTAL_B64) break
            attachments[f.name] = b64; totalB64 += b64.length
        }
        val manifest = snap.articles.filter { !it.isDemo }.map { a ->
            val mine = storedFiles.filter { it.name.startsWith(a.id + "__") }
            if (mine.isEmpty()) AttachmentMeta(a.id, a.title, stored = false)
            else AttachmentMeta(a.id, a.title, stored = mine.any { it.name in attachments },
                bytes = mine.sumOf { it.length() }, fileName = mine.first().name)
        }
        return BackupPayload(
            articles = snap.articles.map { it.json },
            spaces = snap.spaces.map { json.encodeToString(Space.serializer(), Space(it.id, it.name, it.description, it.sortOrder, it.createdAt, it.updatedAt, it.isDefault, it.isPinned)) },
            words = snap.words.map { app.yejian.english.domain.vocab.WordMasteryBook.encode(app.yejian.english.domain.vocab.WordMark(it.lemma, it.status, it.updatedAt)) },
            cards = snap.cards.map { it.json },
            srs = snap.cards.associate { it.id to it.srsJson },
            events = snap.events.map { it.json },
            drafts = snap.drafts.associate { it.key to (if (it.done) "1" else "0") + it.text },
            readingPositions = kv.filterKeys { it.startsWith("pos:") },
            banks = kv.filterKeys { it.startsWith("bank:") }.map { (k, v) -> k + "\u0000" + v },
            strategies = kv.filterKeys { it.startsWith("strategy:") }.map { (k, v) -> k + "\u0000" + v },
            templates = kv.filterKeys { it.startsWith("prompt:") }.map { (k, v) -> k + "\u0000" + v },
            prefs = PrefsFilter.safe(kv),
            attachments = attachments,
            // 中17：译文/点词缓存、界面偏好、迁移标记等一并进备份（白名单内）。
            extraKv = BackupKvPolicy.filterKv(kv.filterKeys { k ->
                k.startsWith("trans:") || k.startsWith("sense:") || k.startsWith("ui:") ||
                    k.startsWith("migr:") || k == "lastExport"
            }),
            attachmentManifest = manifest,
        )
    }

    private data class SnapshotRows(
        val articles: List<ArticleEntity>, val spaces: List<SpaceEntity>, val words: List<WordMasteryEntity>,
        val cards: List<CardEntity>, val events: List<EventEntity>, val drafts: List<DraftEntity>, val kv: List<KvEntity>,
    )

    override fun replaceAll(raw: BackupPayload) {
        // 恢复侧白名单复检（纵深防御）：即使调用方绕过 BackupCodec，ai:book 等也写不进来。
        val sanitized = BackupKvPolicy.sanitize(raw)
        val p = sanitized.payload
        BackupLimits.checkPayload(p)
        val skipped = HashMap<String, Int>()
        fun skip(table: String) { skipped[table] = (skipped[table] ?: 0) + 1 }
        var preserved = 0
        db.runInTransaction {
            val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            val existingKv = dao.kvSync().associate { it.k to it.v }
            dao.clearSpaces(); dao.clearWords(); dao.clearArticles(); dao.clearCards(); dao.clearDrafts(); dao.clearEvents()
            val sp = SpaceRestore.fromBackup(p.spaces, System.currentTimeMillis())
            if (p.spaces.size > sp.size + 1) repeat(p.spaces.size - sp.size - 1) { skip("spaces") }
            dao.insertSpaces(sp.map { SpaceEntity(it.id, it.name, it.description, it.sortOrder, it.createdAt, it.updatedAt, it.isDefault, it.isPinned) })
            val known = sp.map { it.id }.toSet()
            dao.insertWords(app.yejian.english.domain.vocab.WordRestore.fromBackup(p.words).map { WordMasteryEntity(it.lemma, it.status, it.updatedAt) })
            val articleRows = ArrayList<ArticleEntity>()
            for (j in p.articles) {
                val row = runCatching {
                    val a0 = json.decodeFromString(app.yejian.english.domain.article.Article.serializer(), j)
                    val ok = a0.spaceId in known
                    val a = if (ok) a0 else a0.copy(spaceId = "default")
                    ArticleEntity(a.id, a.title, a.isDemo, if (ok) j else json.encodeToString(app.yejian.english.domain.article.Article.serializer(), a), a.createdAt, a.spaceId, a.isPinned, a.readingStatus, a.lastOpenedAt)
                }.getOrNull()
                if (row == null) skip("articles") else articleRows += row
            }
            dao.insertArticles(articleRows.distinctBy { it.id })
            val articleIds = articleRows.map { it.id }.toSet()
            val cardRows = ArrayList<CardEntity>()
            for (j in p.cards) {
                val row = runCatching {
                    val c = json.decodeFromString(app.yejian.english.domain.cards.StoredCard.serializer(), j)
                    // srs 坏行不丢卡：回退空状态
                    val srs = p.srs[c.id]?.takeIf { runCatching { json.decodeFromString(app.yejian.english.domain.srs.SrsState.serializer(), it) }.isSuccess } ?: "{}"
                    CardEntity(c.id, j, srs)
                }.getOrNull()
                if (row == null) skip("cards") else cardRows += row
            }
            dao.insertCards(cardRows.distinctBy { it.id })
            dao.insertDrafts(p.drafts.map { (k, v) -> DraftEntity(k, v.drop(1), v.startsWith("1")) })
            val eventRows = ArrayList<EventEntity>()
            for (j in p.events) {
                val row = runCatching {
                    val e = json.decodeFromString(app.yejian.english.domain.events.LearningEvent.serializer(), j)
                    EventEntity(e.eventId, j, e.isDemo, e.epochMillis)
                }.getOrNull()
                if (row == null) skip("events") else eventRows += row
            }
            dao.insertEvents(eventRows.distinctBy { it.eventId })
            // kv：只写白名单内键；未被备份覆盖的本机 kv 保留（不清），备份值覆盖同名键。
            val restoredKv = LinkedHashMap<String, String>()
            restoredKv += BackupKvPolicy.filterKv(p.prefs)
            restoredKv += BackupKvPolicy.filterKv(p.readingPositions)
            restoredKv += BackupKvPolicy.filterKv(p.extraKv)
            for (e in p.banks + p.strategies + p.templates) {
                val i = e.indexOf('\u0000')
                if (i < 0) { skip("kv"); continue } // 领域导出行不直接落 kv（防整行 JSON 成为键）
                val k = e.substring(0, i); val v = e.substring(i + 1)
                if (BackupKvPolicy.isRestorable(k, v)) restoredKv[k] = v else skip("kv")
            }
            val kept = existingKv.filter { (k, _) ->
                if (k in restoredKv) false
                else when {
                    // 指向已不存在文章的译文/阅读进度孤儿修剪；其余（含 ai:*）一律保留。
                    k.startsWith("trans:") -> k.removePrefix("trans:").substringBefore(':') in articleIds
                    k.startsWith("pos:read:") -> k.removePrefix("pos:read:") in articleIds
                    else -> true
                }
            }
            preserved = kept.size
            dao.clearKv()
            dao.insertKv((kept + restoredKv).map { KvEntity(it.key, it.value) })
        }
        // 附件原件写回（事务成功后；文件名已在 sanitize 中去路径穿越）。
        if (p.attachments.isNotEmpty()) {
            runCatching { attachmentsDir.mkdirs() }
            for ((name, b64) in p.attachments) {
                runCatching {
                    val bytes = java.util.Base64.getDecoder().decode(b64)
                    val tmp = File(attachmentsDir, name + ".tmp-" + System.nanoTime())
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(File(attachmentsDir, name))) { tmp.copyTo(File(attachmentsDir, name), overwrite = true); tmp.delete() }
                }
            }
        }
        report = ReplaceReport(skipped, sanitized.droppedKeys, preserved)
    }

    /** 中18 恢复后重读接口：replaceAll 已提交后重新一致读快照，供调用方核对/全量重置内存。 */
    fun readAfterReplace(): BackupPayload = snapshot()
}
