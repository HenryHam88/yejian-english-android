package app.yejian.english.domain.backup

import app.yejian.english.domain.importer.Hashing
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 备份内容（白名单）：绝不包含 API Key/令牌/认证头/服务配置/调试日志。
 *
 * 安全边界（S4）：白名单在**导出与恢复两侧都复检**（见 [BackupKvPolicy.sanitize]）。
 * 他人备份里塞入的 `ai:book` / `ai:cfg:*` 等服务配置键在恢复时会被丢弃，
 * 不能借恢复把本机已保存的密钥劫持到攻击者服务器；本机原有 AI 配置在恢复时保留不动
 * （恢复不清未覆盖的 kv，见 RoomLocalStore.replaceAll）。
 */
@Serializable
data class BackupPayload(
    val articles: List<String> = emptyList(),
    val cards: List<String> = emptyList(),
    val srs: Map<String, String> = emptyMap(),
    val events: List<String> = emptyList(),
    val drafts: Map<String, String> = emptyMap(),
    val readingPositions: Map<String, String> = emptyMap(),
    val banks: List<String> = emptyList(),
    val strategies: List<String> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val notes: Map<String, String> = emptyMap(),
    val prefs: Map<String, String> = emptyMap(),
    val templates: List<String> = emptyList(),
    val attachments: Map<String, String> = emptyMap(),
    val spaces: List<String> = emptyList(),
    val words: List<String> = emptyList(),
    /** 中17 补齐覆盖：译文缓存 trans:*、点词缓存 sense:*、界面偏好 ui:*、迁移标记 migr:*、lastExport 等白名单 kv。旧备份无此字段。 */
    val extraKv: Map<String, String> = emptyMap(),
    /** 中16 附件清单：每篇非示例文章一条，stored=false 表示原始文件本机未留存（恢复预览如实报缺失数）。 */
    val attachmentManifest: List<AttachmentMeta> = emptyList(),
) {
    fun counts() = BackupCounts(articles.size, cards.size, events.size, banks.size, attachments.values.sumOf { it.length.toLong() * 3 / 4 })
    val missingAttachmentCount: Int get() = attachmentManifest.count { !it.stored }
}

@Serializable data class AttachmentMeta(val articleId: String, val title: String = "", val kind: String = "original-file", val stored: Boolean = false, val bytes: Long = 0, val fileName: String = "")

@Serializable data class BackupCounts(val articles: Int, val cards: Int, val events: Int, val banks: Int, val attachmentBytes: Long)

@Serializable
data class BackupHeader(val format: String, val version: Int, val createdAt: Long, val counts: BackupCounts, val sha256: String,
                        val kdf: String, val iterations: Int, val salt: String, val iv: String, val includesAttachments: Boolean)

/** 密钥形态识别（PrefsFilter 真过滤值用）：命中任一即视为含密钥，不得进备份/恢复。 */
object SecretPatterns {
    val patterns: List<Regex> = listOf(
        Regex("(?i)\\bsk-[A-Za-z0-9_-]{8,}"),
        Regex("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{8,}"),
        Regex("(?i)\\bBasic\\s+[A-Za-z0-9+/=]{12,}"),
        Regex("\\bAKIA[0-9A-Z]{16}\\b"),
        Regex("\\bAIza[0-9A-Za-z_-]{20,}"),
        Regex("\\bgh[pousr]_[A-Za-z0-9]{20,}"),
        Regex("\\bgithub_pat_[A-Za-z0-9_]{20,}"),
        Regex("\\bxox[baprs]-[A-Za-z0-9-]{10,}"),
        Regex("\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{5,}"),
        Regex("(?i)(password|passwd|pwd|secret|api[_-]?key|access[_-]?token|client[_-]?secret|private[_-]?key)\\s*[:=]\\s*\\S+"),
        Regex("(?i)https?://[^/\\s:@]+:[^/\\s@]+@"),
        Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----"),
    )
    fun containsSecret(v: String): Boolean = patterns.any { it.containsMatchIn(v) }
}

object PrefsFilter {
    private val allow = setOf("serif", "size", "lh", "dark", "retention", "web_search", "web_mode", "ocr_provider", "ocr_modes", "ocr_batch", "ocr_concurrency", "ai_concurrency", "auto_sense")
    private val deny = Regex("(?i)key|token|secret|auth|password|endpoint|url|cookie|bearer|^ai:|credential")
    /** 白名单键 + 值真过滤：值含密钥形态、或异常过长（偏好值不应超过 4KB）一律丢弃。 */
    fun safe(prefs: Map<String, String>) = prefs.filter { (k, v) ->
        k in allow && !deny.containsMatchIn(k) && v.length <= 4096 && !SecretPatterns.containsSecret(v)
    }
    fun isAllowedKey(k: String) = k in allow && !deny.containsMatchIn(k)
}

/**
 * 恢复侧 kv 白名单（S4/中17）：只有这些键可以从备份写回本机 kv 表。
 * `ai:*`（ai:book、ai:cfg:*、ai:default:*、ai:task* 等服务配置）永远不在白名单内——
 * 备份恢复不得改动本机 AI 服务配置与密钥绑定；本机原值在恢复时保留（不清未覆盖 kv）。
 */
object BackupKvPolicy {
    private val exactKeys = setOf("auto_sense", "lastExport", "pos:last")
    private val prefixes = listOf("pos:read:", "pos:attempt:", "bank:", "strategy:", "prompt:", "trans:", "sense:", "ui:", "migr:")
    private val denyKey = Regex("(?i)(^ai:|key|token|secret|password|passwd|credential|auth|cookie|bearer|endpoint)")
    private val contentPrefixes = listOf("trans:", "sense:", "bank:", "prompt:", "strategy:", "pos:attempt:")

    fun isRestorableKey(k: String): Boolean {
        if (k.isEmpty() || k.length > 512 || denyKey.containsMatchIn(k)) return false
        if (PrefsFilter.isAllowedKey(k) || k in exactKeys) return true
        return prefixes.any { k.startsWith(it) }
    }
    fun isRestorable(k: String, v: String): Boolean {
        if (!isRestorableKey(k)) return false
        if (contentPrefixes.any { k.startsWith(it) }) return true
        return v.length <= 8192 && !SecretPatterns.containsSecret(v)
    }
    fun filterKv(kv: Map<String, String>): Map<String, String> = kv.filter { (k, v) -> isRestorable(k, v) }

    data class Sanitized(val payload: BackupPayload, val droppedKeys: List<String>)

    fun sanitize(p: BackupPayload): Sanitized {
        val dropped = ArrayList<String>()
        fun mapField(m: Map<String, String>): Map<String, String> = m.filter { (k, v) ->
            isRestorable(k, v).also { if (!it) dropped += k }
        }
        fun listField(list: List<String>, expectPrefix: String): List<String> = list.filter { e ->
            val i = e.indexOf('\u0000')
            if (i < 0) true else {
                val k = e.substring(0, i)
                (k.startsWith(expectPrefix) && isRestorable(k, e.substring(i + 1))).also { if (!it) dropped += k }
            }
        }
        val clean = p.copy(
            prefs = PrefsFilter.safe(p.prefs).also { kept -> dropped += (p.prefs.keys - kept.keys) },
            readingPositions = mapField(p.readingPositions),
            extraKv = mapField(p.extraKv),
            notes = p.notes.filter { (k, _) -> !denyKey.containsMatchIn(k) && !k.startsWith("ai:") },
            banks = listField(p.banks, "bank:"),
            strategies = listField(p.strategies, "strategy:"),
            templates = listField(p.templates, "prompt:"),
            attachments = p.attachments.filterKeys { name ->
                name.isNotBlank() && !name.contains('/') && !name.contains('\\') && !name.contains("..")
            },
        )
        return Sanitized(clean, dropped.distinct())
    }
}

/** 中19 坏行预检：逐行校验 JSON 行可解析且带 id，坏行计数（落库层再逐行 runCatching 跳过）。 */
object BackupRowFilter {
    private val json = Json { ignoreUnknownKeys = true }
    fun validRow(s: String, idField: String = "id"): Boolean = runCatching {
        val o = json.parseToJsonElement(s) as? JsonObject ?: return false
        (o[idField] as? JsonPrimitive)?.content?.isNotBlank() == true
    }.getOrDefault(false)
    fun badRowCounts(p: BackupPayload): Map<String, Int> = mapOf(
        "articles" to p.articles.count { !validRow(it) },
        "cards" to p.cards.count { !validRow(it) },
        "events" to p.events.count { !validRow(it, "eventId") },
        "spaces" to p.spaces.count { !validRow(it) },
    ).filterValues { it > 0 }
}

/** 中22 大小上限：备份文件 / 条目数 / 单条 / 附件。超限明确报错，不全量读爆内存。 */
object BackupLimits {
    const val MAX_BACKUP_BYTES = 256L * 1024 * 1024
    const val MAX_PLAIN_BYTES = 512L * 1024 * 1024
    const val MAX_ROWS_PER_TABLE = 500_000
    const val MAX_TOTAL_ROWS = 2_000_000
    const val MAX_SINGLE_STRING = 32 * 1024 * 1024
    const val MAX_ATTACHMENTS = 10_000
    const val MAX_ATTACHMENT_B64 = 96 * 1024 * 1024
    const val MAX_ATTACHMENTS_TOTAL_B64 = 384L * 1024 * 1024
    const val MAX_KV_ENTRIES = 1_000_000

    fun checkFileSize(bytes: Long) {
        if (bytes > MAX_BACKUP_BYTES) throw BackupException(BackupException.Kind.CORRUPT,
            "备份文件过大（${bytes / 1024 / 1024} MB，上限 ${MAX_BACKUP_BYTES / 1024 / 1024} MB），已拒绝读取")
    }
    fun checkPayload(p: BackupPayload) {
        val tables = listOf(p.articles, p.cards, p.events, p.spaces, p.words, p.banks, p.strategies, p.templates, p.suggestions)
        if (tables.any { it.size > MAX_ROWS_PER_TABLE } || tables.sumOf { it.size } > MAX_TOTAL_ROWS)
            throw BackupException(BackupException.Kind.CORRUPT, "备份条目数超过上限，已拒绝恢复")
        if (p.prefs.size + p.extraKv.size + p.readingPositions.size + p.drafts.size + p.srs.size > MAX_KV_ENTRIES)
            throw BackupException(BackupException.Kind.CORRUPT, "备份键值条目数超过上限，已拒绝恢复")
        if (tables.any { t -> t.any { it.length > MAX_SINGLE_STRING } })
            throw BackupException(BackupException.Kind.CORRUPT, "备份中存在过大的单条记录，已拒绝恢复")
        if (p.attachments.size > MAX_ATTACHMENTS || p.attachments.values.any { it.length > MAX_ATTACHMENT_B64 } ||
            p.attachments.values.sumOf { it.length.toLong() } > MAX_ATTACHMENTS_TOTAL_B64)
            throw BackupException(BackupException.Kind.CORRUPT, "备份附件超过大小上限，已拒绝恢复")
    }
}

/** 口令 CharArray 清零接口（轻微项）：调用方用完即清；codec/exporter 可选自动清（默认不清，避免调用方复用同一数组时被清掉）。 */
object BackupPasswords {
    fun wipe(vararg arrays: CharArray?) { arrays.forEach { it?.fill('\u0000') } }
}

class BackupException(val kind: Kind, msg: String) : Exception(msg) { enum class Kind { WRONG_PASSWORD, CORRUPT, INCOMPATIBLE_VERSION, INSUFFICIENT_SPACE, WRITE_FAILED, RELATION_BROKEN } }

/**
 * PBKDF2WithHmacSHA256 + AES-256-GCM，独立备份口令，不依赖设备 Keystore。
 * 新备份迭代 600k（OWASP 现行建议）；读取兼容旧备份的 210k 等历史迭代数，
 * 但头参数有边界：iterations 须在 [MIN_ITERATIONS, MAX_ITERATIONS]，防伪造头让 PBKDF2 假死。
 */
class BackupCodec(private val iterations: Int = DEFAULT_ITERATIONS, private val random: SecureRandom = SecureRandom()) {
    companion object {
        const val FORMAT = "yejian-backup"; const val VERSION = 1
        const val DEFAULT_ITERATIONS = 600_000
        const val MIN_ITERATIONS = 1_000
        const val MAX_ITERATIONS = 2_000_000
        private const val MAGIC = "YJBK1\n"
        private const val KDF = "PBKDF2WithHmacSHA256"
    }
    init { require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "iterations 须在 $MIN_ITERATIONS..$MAX_ITERATIONS" } }
    private val json = Json { ignoreUnknownKeys = true }
    private fun key(pw: CharArray, salt: ByteArray, it: Int): SecretKeySpec {
        val spec = PBEKeySpec(pw, salt, it, 256)
        try { return SecretKeySpec(SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded, "AES") }
        finally { spec.clearPassword() }
    }
    private fun b64(b: ByteArray) = java.util.Base64.getEncoder().encodeToString(b)
    private fun unb64(s: String) = java.util.Base64.getDecoder().decode(s)

    fun encode(p: BackupPayload, password: CharArray, now: Long, includeAttachments: Boolean = true, wipePassword: Boolean = false): ByteArray {
        try {
            require(password.size >= 8) { "备份口令至少 8 位" }
            val sanitized = BackupKvPolicy.sanitize(if (includeAttachments) p else p.copy(attachments = emptyMap())).payload
            BackupLimits.checkPayload(sanitized)
            val plain = json.encodeToString(BackupPayload.serializer(), sanitized).toByteArray()
            if (plain.size > BackupLimits.MAX_PLAIN_BYTES) throw BackupException(BackupException.Kind.CORRUPT, "备份内容过大，已拒绝导出")
            val salt = ByteArray(16).also(random::nextBytes); val iv = ByteArray(12).also(random::nextBytes)
            val header = BackupHeader(FORMAT, VERSION, now, sanitized.counts(), Hashing.sha256(plain), KDF, iterations, b64(salt), b64(iv), includeAttachments)
            val headerJson = json.encodeToString(BackupHeader.serializer(), header)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(128, iv)); updateAAD(headerJson.toByteArray()) }
            return (MAGIC + headerJson + "\n").toByteArray() + c.doFinal(plain)
        } finally { if (wipePassword) BackupPasswords.wipe(password) }
    }

    fun readHeader(bytes: ByteArray): Pair<BackupHeader, Int> {
        BackupLimits.checkFileSize(bytes.size.toLong())
        val s = String(bytes, 0, minOf(bytes.size, 8192), Charsets.ISO_8859_1)
        if (!s.startsWith(MAGIC)) throw BackupException(BackupException.Kind.CORRUPT, "不是页间备份文件")
        val nl = s.indexOf('\n', MAGIC.length); if (nl < 0) throw BackupException(BackupException.Kind.CORRUPT, "备份头损坏")
        val hj = String(bytes, MAGIC.length, nl - MAGIC.length, Charsets.UTF_8)
        val h = runCatching { json.decodeFromString(BackupHeader.serializer(), hj) }.getOrElse { throw BackupException(BackupException.Kind.CORRUPT, "备份头损坏") }
        if (h.format != FORMAT) throw BackupException(BackupException.Kind.CORRUPT, "格式不符")
        if (h.version < 1) throw BackupException(BackupException.Kind.CORRUPT, "备份版本无效（${h.version}）")
        if (h.version > VERSION) throw BackupException(BackupException.Kind.INCOMPATIBLE_VERSION, "备份版本 ${h.version} 高于本应用支持的 $VERSION，请先升级")
        if (h.kdf != KDF) throw BackupException(BackupException.Kind.INCOMPATIBLE_VERSION, "备份密钥派生方式不受支持（${h.kdf}）")
        if (h.iterations !in MIN_ITERATIONS..MAX_ITERATIONS)
            throw BackupException(BackupException.Kind.CORRUPT, "备份头迭代次数异常（${h.iterations}），已拒绝")
        val salt = runCatching { unb64(h.salt) }.getOrNull()
        val iv = runCatching { unb64(h.iv) }.getOrNull()
        if (salt == null || salt.size !in 8..64 || iv == null || iv.size !in 12..16)
            throw BackupException(BackupException.Kind.CORRUPT, "备份头盐/IV 异常，已拒绝")
        if (!Regex("^[0-9a-fA-F]{64}$").matches(h.sha256)) throw BackupException(BackupException.Kind.CORRUPT, "备份头校验值异常，已拒绝")
        val c = h.counts
        if (c.articles < 0 || c.cards < 0 || c.events < 0 || c.banks < 0 || c.attachmentBytes < 0 ||
            c.articles > BackupLimits.MAX_ROWS_PER_TABLE || c.cards > BackupLimits.MAX_ROWS_PER_TABLE || c.events > BackupLimits.MAX_ROWS_PER_TABLE)
            throw BackupException(BackupException.Kind.CORRUPT, "备份头计数异常，已拒绝")
        return h to nl + 1
    }

    /** 解码并做恢复白名单复检；返回（头， 已净化 payload， 被丢弃的键）。 */
    fun decodeWithReport(bytes: ByteArray, password: CharArray, wipePassword: Boolean = false): Triple<BackupHeader, BackupPayload, List<String>> {
        try {
            val (h, off) = readHeader(bytes)
            val hj = String(bytes, MAGIC.length, off - 1 - MAGIC.length, Charsets.UTF_8)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(password, unb64(h.salt), h.iterations), GCMParameterSpec(128, unb64(h.iv))); updateAAD(hj.toByteArray()) }
            val plain = try { c.doFinal(bytes, off, bytes.size - off) } catch (e: AEADBadTagException) {
                throw BackupException(BackupException.Kind.WRONG_PASSWORD, "口令错误或文件已损坏") }
            if (plain.size > BackupLimits.MAX_PLAIN_BYTES) throw BackupException(BackupException.Kind.CORRUPT, "备份内容过大，已拒绝恢复")
            if (Hashing.sha256(plain) != h.sha256) throw BackupException(BackupException.Kind.CORRUPT, "完整性校验失败")
            val raw = runCatching { json.decodeFromString(BackupPayload.serializer(), plain.decodeToString()) }.getOrElse { throw BackupException(BackupException.Kind.CORRUPT, "内容损坏") }
            BackupLimits.checkPayload(raw)
            if (raw.counts().copy(attachmentBytes = 0) != h.counts.copy(attachmentBytes = 0)) throw BackupException(BackupException.Kind.CORRUPT, "计数与备份头不一致")
            val sanitized = BackupKvPolicy.sanitize(raw)
            return Triple(h, sanitized.payload, sanitized.droppedKeys)
        } finally { if (wipePassword) BackupPasswords.wipe(password) }
    }

    fun decode(bytes: ByteArray, password: CharArray): Pair<BackupHeader, BackupPayload> =
        decodeWithReport(bytes, password).let { it.first to it.second }
}

/** 备份目标（SAF 文件等）：写入在 commit 成功前不得破坏旧备份。 */
interface BackupTarget { val freeBytes: Long; fun write(bytes: ByteArray); fun readBack(): ByteArray }

/**
 * 支持原子替换的目标（中20）：先写临时文件、落盘后再替换，失败不截断旧备份。
 * UI 批的 SAF 目标应实现此接口（或改用 [FileBackupTarget] 落到应用目录再分享）；
 * 未实现的目标导出失败时文案会如实说明旧备份可能已被截断，不再假称未改动。
 */
interface AtomicBackupTarget : BackupTarget {
    fun writeAtomically(bytes: ByteArray)
}

/** 文件备份目标：同目录临时文件 + fsync + rename 原子替换；freeBytes 为真实可用空间。 */
class FileBackupTarget(private val file: File) : AtomicBackupTarget {
    override val freeBytes: Long get() = runCatching {
        val dir = file.absoluteFile.parentFile ?: File(".")
        java.nio.file.Files.getFileStore(dir.toPath()).usableSpace
    }.getOrDefault(0L)
    override fun write(bytes: ByteArray) = writeAtomically(bytes)
    override fun writeAtomically(bytes: ByteArray) {
        val dir = file.absoluteFile.parentFile ?: File(".")
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp-" + System.nanoTime())
        try {
            FileOutputStream(tmp).use { out -> out.write(bytes); out.flush(); out.fd.sync() }
            try {
                java.nio.file.Files.move(tmp.toPath(), file.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
        } finally { if (tmp.exists()) tmp.delete() }
    }
    override fun readBack(): ByteArray {
        BackupLimits.checkFileSize(file.length())
        return file.readBytes()
    }
}

data class ExportReport(val ok: Boolean, val bytes: Int, val counts: BackupCounts?, val sha256: String?, val verifiedAt: Long?, val error: String? = null,
                        val oldBackupPreserved: Boolean = true)

class BackupExporter(private val codec: BackupCodec) {
    /** 一致性快照 → 加密 → 原子写入（目标支持时）→ 回读验证通过才报成功。 */
    fun export(snapshot: () -> BackupPayload, password: CharArray, confirm: CharArray, target: BackupTarget, now: Long, includeAttachments: Boolean = true,
               wipePasswords: Boolean = false): ExportReport {
        try {
            if (!password.contentEquals(confirm)) return ExportReport(false, 0, null, null, null, "两次口令不一致")
            val bytes = runCatching { codec.encode(snapshot(), password, now, includeAttachments) }.getOrElse { return ExportReport(false, 0, null, null, null, it.message) }
            if (target.freeBytes < bytes.size) return ExportReport(false, 0, null, null, null, "空间不足：需要 ${bytes.size} 字节，可用 ${target.freeBytes} 字节")
            val atomic = target is AtomicBackupTarget
            runCatching { if (atomic) target.writeAtomically(bytes) else target.write(bytes) }.onFailure {
                return ExportReport(false, 0, null, null, null,
                    if (atomic) "写入失败：${it.message}（旧备份未改动）"
                    else "写入失败：${it.message}（该保存位置不支持原子替换，旧备份可能已被截断，请重新导出）",
                    oldBackupPreserved = atomic)
            }
            val back = runCatching { target.readBack() }.getOrNull()
            if (back == null || back.size > BackupLimits.MAX_BACKUP_BYTES || !back.contentEquals(bytes))
                return ExportReport(false, 0, null, null, null, "回读校验失败", oldBackupPreserved = false)
            val (h, _) = runCatching { codec.decode(back, password) }.getOrElse { return ExportReport(false, 0, null, null, null, "回读解密失败", oldBackupPreserved = false) }
            return ExportReport(true, bytes.size, h.counts, h.sha256, now)
        } finally { if (wipePasswords) BackupPasswords.wipe(password, confirm) }
    }
}

/** replaceAll 落库报告（中19）：坏行跳过计数、被白名单丢弃的键、保留的本机 kv 数。 */
data class ReplaceReport(val skippedRows: Map<String, Int> = emptyMap(), val droppedKeys: List<String> = emptyList(), val preservedKv: Int = 0) {
    val skippedTotal: Int get() = skippedRows.values.sum()
}

/** 本机数据库抽象：整库原子替换。 */
interface LocalStore {
    fun snapshot(): BackupPayload
    fun isEmpty(): Boolean
    /**
     * 原子替换；实现方需在异常时保证原库不变（事务）。
     * 恢复侧必须再做 kv 白名单复检，且不清未被备份覆盖的本机 kv（尤其 ai:* 服务配置保留）。
     * 中18：replaceAll 返回即已提交，调用方（AppState）随后应全量重载内存状态
     * （Repository.loadAllSafe() 或重新 snapshot()），不得只合并旧内存状态。
     */
    fun replaceAll(p: BackupPayload)
    val freeBytes: Long
    val lastReplaceReport: ReplaceReport? get() = null
    fun preservedAiKeys(): Set<String> = emptySet()
    fun rollbackStore(): RollbackStore? = null
}

/** 中21 回退快照持久化：恢复前快照落文件，离页/旋转/杀进程后仍可回退。 */
interface RollbackStore {
    fun save(p: BackupPayload)
    fun load(): BackupPayload?
    fun clear()
    fun exists(): Boolean
}

/**
 * 回退快照文件存储：JSON 明文存应用私有目录（与数据库同等保护级别，不含密钥——快照本身已过白名单），
 * 临时文件 + rename 原子写；读取时再做白名单复检与大小上限校验。
 */
class FileRollbackStore(private val file: File) : RollbackStore {
    private val json = Json { ignoreUnknownKeys = true }
    override fun save(p: BackupPayload) {
        val clean = BackupKvPolicy.sanitize(p).payload
        BackupLimits.checkPayload(clean)
        val bytes = json.encodeToString(BackupPayload.serializer(), clean).toByteArray()
        val dir = file.absoluteFile.parentFile ?: File("."); dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp-" + System.nanoTime())
        try {
            FileOutputStream(tmp).use { out -> out.write(bytes); out.flush(); out.fd.sync() }
            try {
                java.nio.file.Files.move(tmp.toPath(), file.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
        } finally { if (tmp.exists()) tmp.delete() }
    }
    override fun load(): BackupPayload? {
        if (!file.exists()) return null
        if (file.length() > BackupLimits.MAX_PLAIN_BYTES) return null
        val p = runCatching { json.decodeFromString(BackupPayload.serializer(), file.readText()) }.getOrNull() ?: return null
        return runCatching { BackupLimits.checkPayload(p); BackupKvPolicy.sanitize(p).payload }.getOrNull()
    }
    override fun clear() { runCatching { file.delete() } }
    override fun exists(): Boolean = file.exists() && file.length() > 0
}

/** 给 UI 批的附件文案接口（中16）：如实说明原件是否在备份里、缺失几份。 */
object BackupText {
    fun attachmentNote(p: BackupPayload, includesAttachments: Boolean): String {
        val missing = p.missingAttachmentCount
        val stored = p.attachments.size
        return when {
            !includesAttachments && missing > 0 -> "精简备份：不含原始附件（${missing} 篇文章的原件本机未留存），正文与文字卡可正常使用"
            !includesAttachments -> "精简备份：不含原始附件，正文与文字卡可正常使用"
            missing > 0 && stored > 0 -> "包含 $stored 份附件原件；另有 $missing 篇文章的原始文件本机未留存，恢复后只有正文"
            missing > 0 -> "原始文件本机未留存（$missing 篇文章），备份只有正文与学习数据，恢复后无原件"
            stored > 0 -> "包含 $stored 份附件原件"
            else -> "无附件"
        }
    }
}

data class RestorePreview(val local: BackupCounts, val backup: BackupCounts, val header: BackupHeader, val missingAttachments: Int, val warnings: List<String>,
                          val droppedKeys: List<String> = emptyList(),
                          val attachmentNote: String = "")
data class RestoreOutcome(val ok: Boolean, val counts: BackupCounts?, val needsAiReconfig: Boolean, val error: String? = null,
                          val skippedRows: Int = 0,
                          val warnings: List<String> = emptyList())

/**
 * v1 整库恢复：不自动合并；先快照可回退（持久化到文件，中21）；异常回滚；可“回退上一次恢复”。
 * [rollbackStore] 不传时尝试用 store.rollbackStore()；都没有则仅内存回退（旧行为）。
 */
class RestoreManager(private val codec: BackupCodec, private val store: LocalStore,
                     private val rollbackStore: RollbackStore? = store.rollbackStore()) {
    private var staged: BackupPayload? = null
    private var stagedDropped: List<String> = emptyList()
    private var rollbackSnapshot: BackupPayload? = null
    private val json = Json { ignoreUnknownKeys = true }

    /** 递归收集 JsonElement 里所有 key == "articleId" 的字符串值（不再用正则抠字段：转义/空白/嵌套都能正确解析）。 */
    private fun collectArticleIds(el: JsonElement, out: MutableSet<String>) {
        when (el) {
            is JsonObject -> for ((k, v) in el) {
                if (k == "articleId") {
                    val s = (v as? JsonPrimitive)?.takeIf { it.isString }?.content
                    if (s != null) out += s
                }
                collectArticleIds(v, out)
            }
            is JsonArray -> el.forEach { collectArticleIds(it, out) }
            else -> Unit
        }
    }

    fun stage(bytes: ByteArray, password: CharArray, wipePassword: Boolean = false): RestorePreview {
        BackupLimits.checkFileSize(bytes.size.toLong())
        val (h, p, dropped) = codec.decodeWithReport(bytes, password, wipePassword)
        val warnings = mutableListOf<String>()
        val articleIds = p.articles.mapNotNull { row ->
            runCatching {
                val o = json.parseToJsonElement(row) as? JsonObject
                val id = (o?.get("id") as? JsonPrimitive)?.takeIf { it.isString }?.content
                id?.takeIf { it.isNotEmpty() }
            }.getOrNull()
        }.toSet()
        // 解析失败的行按「不算断链」处理（保守），不产生误报。
        val broken = p.cards.count { row ->
            val refs = HashSet<String>()
            val parsed = runCatching { collectArticleIds(json.parseToJsonElement(row), refs); true }.getOrDefault(false)
            parsed && refs.any { it !in articleIds }
        }
        if (broken > 0) warnings += "$broken 张卡的出处文章不在备份中（卡片保留，可重新关联）"
        val note = BackupText.attachmentNote(p, h.includesAttachments)
        if (!h.includesAttachments || p.missingAttachmentCount > 0) warnings += note
        if (dropped.isNotEmpty()) warnings += "备份中 ${dropped.size} 项不允许恢复的配置已被丢弃（${dropped.take(5).joinToString("、")}${if (dropped.size > 5) " 等" else ""}）；AI 服务配置不会被备份改动"
        val bad = BackupRowFilter.badRowCounts(p)
        if (bad.isNotEmpty()) warnings += "备份中有 ${bad.values.sum()} 行损坏数据，恢复时将跳过（${bad.entries.joinToString("、") { it.key + " " + it.value + " 行" }}）"
        if (store.freeBytes < bytes.size * 3L) throw BackupException(BackupException.Kind.INSUFFICIENT_SPACE, "本机空间不足以完成恢复")
        staged = p; stagedDropped = dropped
        val missing = if (h.includesAttachments) p.missingAttachmentCount else maxOf(1, p.missingAttachmentCount)
        return RestorePreview(store.snapshot().counts(), p.counts(), h, missing, warnings, dropped, note)
    }

    fun commit(confirmedOverwrite: Boolean): RestoreOutcome {
        val p = staged ?: return RestoreOutcome(false, null, false, "没有待恢复的备份")
        if (!store.isEmpty() && !confirmedOverwrite) return RestoreOutcome(false, null, false, "本机已有数据，需要二次确认")
        val before = runCatching { store.snapshot() }.getOrElse { return RestoreOutcome(false, null, false, "无法生成回退快照，已停止恢复") }
        rollbackSnapshot = before
        val rs = rollbackStore
        if (rs != null) {
            runCatching { rs.save(before) }.getOrElse {
                return RestoreOutcome(false, null, false, "无法保存回退快照，已停止恢复：${it.message}")
            }
        }
        val aiPreserved = store.preservedAiKeys().isNotEmpty()
        return try {
            store.replaceAll(p); staged = null
            val report = store.lastReplaceReport
            val warns = ArrayList<String>()
            if (stagedDropped.isNotEmpty()) warns += "已丢弃 ${stagedDropped.size} 项不允许恢复的配置"
            if ((report?.skippedTotal ?: 0) > 0) warns += "已跳过 ${report!!.skippedTotal} 行损坏数据"
            RestoreOutcome(true, p.counts(), needsAiReconfig = !aiPreserved, skippedRows = report?.skippedTotal ?: 0, warnings = warns)
        } catch (e: Exception) {
            runCatching { store.replaceAll(before) }
            RestoreOutcome(false, null, false, "恢复中断，已回滚原库：${e.message}")
        }
    }

    /** 是否有可回退的恢复（内存或持久化文件）。UI 按钮显隐用它，不要常驻显示。 */
    fun hasRollback(): Boolean = rollbackSnapshot != null || (rollbackStore?.exists() == true)

    fun undoLastRestore(): Boolean {
        val s = rollbackSnapshot ?: rollbackStore?.load() ?: return false
        store.replaceAll(BackupKvPolicy.sanitize(s).payload)
        rollbackSnapshot = null
        runCatching { rollbackStore?.clear() }
        return true
    }

    fun clearRollback() { rollbackSnapshot = null; runCatching { rollbackStore?.clear() } }
}
