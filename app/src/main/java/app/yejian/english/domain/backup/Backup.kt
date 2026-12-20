package app.yejian.english.domain.backup

import app.yejian.english.domain.importer.Hashing
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** 备份内容（白名单）：绝不包含 API Key/令牌/认证头/服务配置/调试日志/临时缓存/未确认网络任务。 */
@Serializable
data class BackupPayload(
    val articles: List<String> = emptyList(),          // Article JSON（含版本、句段）
    val cards: List<String> = emptyList(),             // StoredCard JSON（含多篇出处）
    val srs: Map<String, String> = emptyMap(),         // cardId -> SrsState JSON（保留真实到期时间）
    val events: List<String> = emptyList(),            // 评分/学习事件
    val drafts: Map<String, String> = emptyMap(),      // 译稿与反馈
    val readingPositions: Map<String, String> = emptyMap(),
    val banks: List<String> = emptyList(),             // 个人词库 + 考试库成员引用及版本
    val strategies: List<String> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val notes: Map<String, String> = emptyMap(),
    val prefs: Map<String, String> = emptyMap(),       // 仅非敏感偏好
    val templates: List<String> = emptyList(),
    val attachments: Map<String, String> = emptyMap(), // 可选附件（base64）
    val spaces: List<String> = emptyList(),            // 学习空间 JSON；旧备份没有此字段 → 文章回落默认空间
    val words: List<String> = emptyList(),             // 全局词汇掌握 JSON（认识 / 不懂）；旧备份没有此字段 → 视为无标记
    val game: List<String> = emptyList(),              // 拼写游戏（词单 / 闯关进度 / 拼写记录 / 历史 / 预设 / 偏好），k\u0000v；旧备份没有此字段 → 视为没玩过。配图是可重画的缓存，不进备份
) {
    fun counts() = BackupCounts(articles.size, cards.size, events.size, banks.size, attachments.values.sumOf { it.length.toLong() * 3 / 4 })
}

@Serializable data class BackupCounts(val articles: Int, val cards: Int, val events: Int, val banks: Int, val attachmentBytes: Long)

@Serializable
data class BackupHeader(val format: String, val version: Int, val createdAt: Long, val counts: BackupCounts, val sha256: String,
                        val kdf: String, val iterations: Int, val salt: String, val iv: String, val includesAttachments: Boolean)

object PrefsFilter {
    private val allow = setOf("serif", "size", "lh", "dark", "retention", "web_search", "web_mode", "ocr_provider", "ocr_modes", "ocr_batch", "ocr_concurrency", "ai_concurrency", "migr:status3")
    private val deny = Regex("(?i)key|token|secret|auth|password|endpoint|url|cookie|bearer|^ai:|credential")
    fun safe(prefs: Map<String, String>) = prefs.filter { (k, v) -> k in allow && !deny.containsMatchIn(k) && !v.contains("sk-") }
}

class BackupException(val kind: Kind, msg: String) : Exception(msg) { enum class Kind { WRONG_PASSWORD, CORRUPT, INCOMPATIBLE_VERSION, INSUFFICIENT_SPACE, WRITE_FAILED, RELATION_BROKEN } }

/** PBKDF2WithHmacSHA256 + AES-256-GCM，独立备份口令，不依赖设备 Keystore。 */
class BackupCodec(private val iterations: Int = 210_000, private val random: SecureRandom = SecureRandom()) {
    companion object { const val FORMAT = "yejian-backup"; const val VERSION = 1; private const val MAGIC = "YJBK1\n" }
    private val json = Json { ignoreUnknownKeys = true }
    private fun key(pw: CharArray, salt: ByteArray, it: Int) = SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pw, salt, it, 256)).encoded, "AES")
    private fun b64(b: ByteArray) = java.util.Base64.getEncoder().encodeToString(b)
    private fun unb64(s: String) = java.util.Base64.getDecoder().decode(s)

    fun encode(p: BackupPayload, password: CharArray, now: Long, includeAttachments: Boolean = true): ByteArray {
        require(password.size >= 8) { "备份口令至少 8 位" }
        val payload = if (includeAttachments) p else p.copy(attachments = emptyMap())
        val plain = json.encodeToString(BackupPayload.serializer(), payload.copy(prefs = PrefsFilter.safe(payload.prefs))).toByteArray()
        val salt = ByteArray(16).also(random::nextBytes); val iv = ByteArray(12).also(random::nextBytes)
        val header = BackupHeader(FORMAT, VERSION, now, payload.counts(), Hashing.sha256(plain), "PBKDF2WithHmacSHA256", iterations, b64(salt), b64(iv), includeAttachments)
        val headerJson = json.encodeToString(BackupHeader.serializer(), header)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(128, iv)); updateAAD(headerJson.toByteArray()) }
        return (MAGIC + headerJson + "\n").toByteArray() + c.doFinal(plain)
    }

    fun readHeader(bytes: ByteArray): Pair<BackupHeader, Int> {
        val s = String(bytes, 0, minOf(bytes.size, 8192), Charsets.ISO_8859_1)
        if (!s.startsWith(MAGIC)) throw BackupException(BackupException.Kind.CORRUPT, "不是页间备份文件")
        val nl = s.indexOf('\n', MAGIC.length); if (nl < 0) throw BackupException(BackupException.Kind.CORRUPT, "备份头损坏")
        val hj = String(bytes, MAGIC.length, nl - MAGIC.length, Charsets.UTF_8)
        val h = runCatching { json.decodeFromString(BackupHeader.serializer(), hj) }.getOrElse { throw BackupException(BackupException.Kind.CORRUPT, "备份头损坏") }
        if (h.format != FORMAT) throw BackupException(BackupException.Kind.CORRUPT, "格式不符")
        if (h.version > VERSION) throw BackupException(BackupException.Kind.INCOMPATIBLE_VERSION, "备份版本 ${h.version} 高于本应用支持的 $VERSION，请先升级")
        return h to nl + 1
    }

    fun decode(bytes: ByteArray, password: CharArray): Pair<BackupHeader, BackupPayload> {
        val (h, off) = readHeader(bytes)
        val hj = String(bytes, MAGIC.length, off - 1 - MAGIC.length, Charsets.UTF_8)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(password, unb64(h.salt), h.iterations), GCMParameterSpec(128, unb64(h.iv))); updateAAD(hj.toByteArray()) }
        val plain = try { c.doFinal(bytes, off, bytes.size - off) } catch (e: AEADBadTagException) {
            throw BackupException(BackupException.Kind.WRONG_PASSWORD, "口令错误或文件已损坏") }
        if (Hashing.sha256(plain) != h.sha256) throw BackupException(BackupException.Kind.CORRUPT, "完整性校验失败")
        val p = runCatching { json.decodeFromString(BackupPayload.serializer(), plain.decodeToString()) }.getOrElse { throw BackupException(BackupException.Kind.CORRUPT, "内容损坏") }
        if (p.counts().copy(attachmentBytes = 0) != h.counts.copy(attachmentBytes = 0)) throw BackupException(BackupException.Kind.CORRUPT, "计数与备份头不一致")
        return h to p
    }
}

/** 备份目标（SAF 文件）：写入在 commit 成功前不得破坏旧备份。 */
interface BackupTarget { val freeBytes: Long; fun write(bytes: ByteArray); fun readBack(): ByteArray }

data class ExportReport(val ok: Boolean, val bytes: Int, val counts: BackupCounts?, val sha256: String?, val verifiedAt: Long?, val error: String? = null)

class BackupExporter(private val codec: BackupCodec) {
    /** 一致性快照 → 加密 → 写入 → 回读验证通过才报成功。 */
    fun export(snapshot: () -> BackupPayload, password: CharArray, confirm: CharArray, target: BackupTarget, now: Long, includeAttachments: Boolean = true): ExportReport {
        if (!password.contentEquals(confirm)) return ExportReport(false, 0, null, null, null, "两次口令不一致")
        val bytes = runCatching { codec.encode(snapshot(), password, now, includeAttachments) }.getOrElse { return ExportReport(false, 0, null, null, null, it.message) }
        if (target.freeBytes < bytes.size) return ExportReport(false, 0, null, null, null, "空间不足：需要 ${bytes.size} 字节")
        runCatching { target.write(bytes) }.onFailure { return ExportReport(false, 0, null, null, null, "写入失败：${it.message}。目标文件可能不完整，请另选新文件重试。") }
        val back = runCatching { target.readBack() }.getOrNull()
        if (back == null || !back.contentEquals(bytes)) return ExportReport(false, 0, null, null, null, "回读校验失败")
        val (h, _) = runCatching { codec.decode(back, password) }.getOrElse { return ExportReport(false, 0, null, null, null, "回读解密失败") }
        return ExportReport(true, bytes.size, h.counts, h.sha256, now)
    }
}

/** 本机数据库抽象：整库原子替换。 */
interface LocalStore {
    fun validate(p: BackupPayload) {}
    fun checkpoint(): () -> Unit {
        val before = snapshot()
        return { replaceAll(before) }
    }
    val transactional: Boolean get() = false
    fun snapshot(): BackupPayload
    fun isEmpty(): Boolean
    /** 原子替换；实现方需在异常时保证原库不变（事务）。 */
    fun replaceAll(p: BackupPayload)
    val freeBytes: Long
}

data class RestorePreview(val local: BackupCounts, val backup: BackupCounts, val header: BackupHeader, val missingAttachments: Int, val warnings: List<String>)
data class RestoreOutcome(val ok: Boolean, val counts: BackupCounts?, val needsAiReconfig: Boolean, val error: String? = null)

/** v1 整库恢复：不自动合并；先快照可回退；异常回滚；可“回退上一次恢复”。 */
class RestoreManager(private val codec: BackupCodec, private val store: LocalStore) {
    private var staged: BackupPayload? = null
    private var rollbackSnapshot: (() -> Unit)? = null

    fun stage(bytes: ByteArray, password: CharArray): RestorePreview {
        staged = null
        val (h, p) = codec.decode(bytes, password)
        store.validate(p)
        val warnings = mutableListOf<String>()
        val articleIds = p.articles.mapNotNull { Regex("\"id\":\"([^\"]+)\"").find(it)?.groupValues?.get(1) }.toSet()
        val broken = p.cards.count { c -> Regex("\"articleId\":\"([^\"]+)\"").findAll(c).any { it.groupValues[1] !in articleIds } }
        if (broken > 0) warnings += "$broken 张卡的出处文章不在备份中（卡片保留，可重新关联）"
        if (!h.includesAttachments) warnings += "精简备份：不含原始附件，正文与文字卡可正常使用"
        if (store.freeBytes < bytes.size * 3L) throw BackupException(BackupException.Kind.INSUFFICIENT_SPACE, "本机空间不足以完成恢复")
        staged = p
        return RestorePreview(store.snapshot().counts(), p.counts(), h, if (h.includesAttachments) 0 else 1, warnings)
    }

    fun commit(confirmedOverwrite: Boolean): RestoreOutcome {
        val p = staged ?: return RestoreOutcome(false, null, false, "没有待恢复的备份")
        if (!confirmedOverwrite && !store.isEmpty()) return RestoreOutcome(false, null, false, "本机已有数据，需要二次确认")
        val before = runCatching { store.checkpoint() }.getOrElse { return RestoreOutcome(false, null, false, "无法生成回退快照，已停止恢复") }
        return try {
            store.replaceAll(p)
            rollbackSnapshot = before
            staged = null
            RestoreOutcome(true, p.counts(), needsAiReconfig = true)
        } catch (e: Exception) {
            val safe = store.transactional || runCatching { before() }.isSuccess
            RestoreOutcome(false, null, false, if (safe) "恢复中断，已回滚原库" else "恢复中断，回退失败")
        }
    }

    fun undoLastRestore(): Boolean { val s = rollbackSnapshot ?: return false; s(); rollbackSnapshot = null; return true }
}
