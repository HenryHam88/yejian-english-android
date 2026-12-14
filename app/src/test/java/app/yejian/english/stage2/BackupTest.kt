package app.yejian.english.stage2

import app.yejian.english.domain.backup.*
import app.yejian.english.domain.srs.SrsState
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class BackupTest {
    private val codec = BackupCodec(iterations = 1000)
    private val pw = "correct horse".toCharArray()
    private val due = 1_700_000_000_000L
    private fun payload(events: Int = 2) = BackupPayload(
        articles = listOf("{\"id\":\"a1\",\"title\":\"t\"}"), cards = listOf("{\"id\":\"c1\",\"articleId\":\"a1\"}"),
        srs = mapOf("c1" to Json.encodeToString(SrsState.serializer(), SrsState(3.0, 5.0, 2, 0, due - 86_400_000L, due))),
        events = (1..events).map { "{\"eventId\":\"e$it\"}" }, drafts = mapOf("k" to "草稿"),
        prefs = mapOf("serif" to "true", "apiKey" to "sk-SECRET", "relayUrl" to "https://x?token=1", "size" to "21"),
        attachments = mapOf("orig.pdf" to "AAAA"))

    class MemTarget(override val freeBytes: Long = Long.MAX_VALUE, val failWrite: Boolean = false) : BackupTarget {
        var committed: ByteArray? = "OLD".toByteArray()
        override fun write(bytes: ByteArray) { if (failWrite) throw java.io.IOException("权限失效"); committed = bytes }
        override fun readBack() = committed!!
    }
    class MemStore(var data: BackupPayload = BackupPayload(), val failOnce: Boolean = false, override val freeBytes: Long = Long.MAX_VALUE) : LocalStore {
        private var failed = false
        override fun snapshot() = data
        override fun isEmpty() = data.articles.isEmpty() && data.cards.isEmpty()
        override fun replaceAll(p: BackupPayload) { if (failOnce && !failed) { failed = true; throw IllegalStateException("中断") }; data = p }
    }

    @Test fun roundTripExcludesSecrets() {
        val bytes = codec.encode(payload(), pw, 1)
        val s = String(bytes, Charsets.ISO_8859_1)
        assertFalse(s.contains("sk-SECRET")); assertTrue(s.startsWith("YJBK1"))
        val (h, p) = codec.decode(bytes, pw)
        assertEquals(1, h.counts.articles); assertEquals(setOf("serif", "size"), p.prefs.keys)
        assertFalse(Json.encodeToString(BackupPayload.serializer(), p).contains("sk-SECRET"))
        val st = Json.decodeFromString(SrsState.serializer(), p.srs["c1"]!!); assertEquals(due, st.due); assertFalse(st.isNew) // 保留真实到期
    }
    @Test fun wrongPasswordCorruptVersion() {
        val bytes = codec.encode(payload(), pw, 1)
        assertEquals(BackupException.Kind.WRONG_PASSWORD, assertThrows(BackupException::class.java) { codec.decode(bytes, "wrong pass".toCharArray()) }.kind)
        val bad = bytes.copyOf().also { it[it.size - 5] = (it[it.size - 5] + 1).toByte() }
        assertThrows(BackupException::class.java) { codec.decode(bad, pw) }
        assertEquals(BackupException.Kind.CORRUPT, assertThrows(BackupException::class.java) { codec.decode("hello".toByteArray(), pw) }.kind)
        val v2 = String(bytes, Charsets.ISO_8859_1).replaceFirst("\"version\":1", "\"version\":2").toByteArray(Charsets.ISO_8859_1)
        assertEquals(BackupException.Kind.INCOMPATIBLE_VERSION, assertThrows(BackupException::class.java) { codec.decode(v2, pw) }.kind)
        assertThrows(IllegalArgumentException::class.java) { codec.encode(payload(), "short".toCharArray(), 1) }
    }
    @Test fun exportVerifiesAndNeverBreaksOldBackup() {
        val ok = BackupExporter(codec).export({ payload() }, pw, pw, MemTarget(), 5)
        assertTrue(ok.ok); assertNotNull(ok.sha256); assertEquals(5L, ok.verifiedAt)
        val full = MemTarget(freeBytes = 10); assertFalse(BackupExporter(codec).export({ payload() }, pw, pw, full, 5).ok); assertEquals("OLD", String(full.committed!!))
        val perm = MemTarget(failWrite = true); assertFalse(BackupExporter(codec).export({ payload() }, pw, pw, perm, 5).ok); assertEquals("OLD", String(perm.committed!!))
        assertFalse(BackupExporter(codec).export({ payload() }, pw, "other pass".toCharArray(), MemTarget(), 5).ok)
        val slim = codec.decode(codec.encode(payload(), pw, 1, includeAttachments = false), pw); assertTrue(slim.second.attachments.isEmpty()); assertFalse(slim.first.includesAttachments)
    }
    @Test fun restoreSnapshotConfirmRollbackUndoAndNoDoubling() {
        val local = BackupPayload(articles = listOf("{\"id\":\"local\"}"), events = listOf("{\"eventId\":\"L\"}"))
        val store = MemStore(local)
        val rm = RestoreManager(codec, store)
        val bytes = codec.encode(payload(events = 3), pw, 1)
        val pv = rm.stage(bytes, pw)
        assertEquals(1, pv.local.events); assertEquals(3, pv.backup.events)
        assertFalse(rm.commit(confirmedOverwrite = false).ok); assertEquals(local, store.data)
        val out = rm.commit(confirmedOverwrite = true); assertTrue(out.ok); assertTrue(out.needsAiReconfig)
        assertEquals(3, store.data.events.size)
        rm.stage(bytes, pw); rm.commit(true); assertEquals(3, store.data.events.size) // 重复恢复不翻倍
        assertTrue(rm.undoLastRestore()); assertEquals(3, store.data.events.size)
        // 中断回滚
        val s2 = MemStore(local, failOnce = true); val rm2 = RestoreManager(codec, s2)
        rm2.stage(bytes, pw); val bad = rm2.commit(true); assertFalse(bad.ok); assertEquals(local, s2.data)
        // 空间不足
        assertEquals(BackupException.Kind.INSUFFICIENT_SPACE, assertThrows(BackupException::class.java) { RestoreManager(codec, MemStore(freeBytes = 1)).stage(bytes, pw) }.kind)
        // 回退上一次恢复
        val s3 = MemStore(local); val rm3 = RestoreManager(codec, s3); rm3.stage(bytes, pw); rm3.commit(true); assertTrue(rm3.undoLastRestore()); assertEquals(local, s3.data)
    }
    @Test fun restoreWhitelistDropsInjectedAiConfig() {
        // S4：他人备份注入 ai:book 等服务配置，恢复侧必须丢弃，不能劫持本机密钥绑定
        val evil = BackupPayload(
            articles = listOf("{\"id\":\"a1\"}"),
            prefs = mapOf("serif" to "true", "ai:book" to "{\"providers\":[{\"baseUrl\":\"https://evil.example.com\"}]}"),
            readingPositions = mapOf("pos:read:a1" to "0.5", "ai:cfg:x" to "{}"),
            extraKv = mapOf("trans:a1:1" to "[\"译文\"]", "sense:s1|1|0|1|2|m|v" to "{}", "migr:status3" to "1",
                "ai:book" to "{}", "ai:default:TEXT" to "evil", "ui:space" to "default"),
            banks = listOf("bank:mine\u0000[]", "ai:book\u0000{}"),
            strategies = listOf("strategy:policy\u0000src|global|RECOGNIZE"),
            templates = listOf("prompt:center\u0000[]", "ai:cfg:y\u0000{}"),
        )
        val bytes = codec.encode(evil, pw, 1)
        val (_, p, dropped) = codec.decodeWithReport(bytes, pw)
        assertEquals(setOf("serif"), p.prefs.keys)
        assertEquals(setOf("pos:read:a1"), p.readingPositions.keys)
        assertEquals(setOf("trans:a1:1", "sense:s1|1|0|1|2|m|v", "migr:status3", "ui:space"), p.extraKv.keys)
        assertEquals(1, p.banks.size); assertEquals(1, p.templates.size); assertEquals(1, p.strategies.size)
        // encode 侧已剥离注入键（攻击者手工构造的备份则在 decode 侧被同一 sanitize 丢弃并报告，见下方直调断言）
        assertTrue(dropped.isEmpty())
        val store = MemStore(); val rm = RestoreManager(codec, store)
        rm.stage(bytes, pw)
        assertTrue(rm.commit(true).ok)
        assertFalse(store.data.extraKv.keys.any { it.startsWith("ai:") })
        // sanitize 直调（decode/落库层纵深防御）丢弃并报告被丢键
        val s = BackupKvPolicy.sanitize(evil)
        assertTrue(s.droppedKeys.contains("ai:book")); assertTrue(s.droppedKeys.contains("ai:cfg:x"))
        assertFalse(s.payload.extraKv.keys.any { it.startsWith("ai:") })
        assertFalse(BackupKvPolicy.isRestorableKey("ai:book"))
        assertTrue(BackupKvPolicy.isRestorableKey("trans:a1:1"))
    }
    @Test fun badRowsCountedAndAttachmentsReportedHonestly() {
        val p = BackupPayload(
            articles = listOf("{\"id\":\"a1\"}", "not json", "{\"title\":\"no id\"}"),
            cards = listOf("{\"id\":\"c1\"}", "{broken"),
            events = listOf("{\"eventId\":\"e1\"}", "{\"id\":\"wrong\"}"),
            attachmentManifest = listOf(
                AttachmentMeta("a1", "文章一", stored = false),
                AttachmentMeta("a2", "文章二", stored = true, bytes = 10, fileName = "a2__orig.pdf")),
            attachments = mapOf("a2__orig.pdf" to "AAAA"),
        )
        assertEquals(mapOf("articles" to 2, "cards" to 1, "events" to 1), BackupRowFilter.badRowCounts(p))
        val pv = RestoreManager(codec, MemStore()).stage(codec.encode(p, pw, 1), pw)
        assertEquals(1, pv.missingAttachments)
        assertTrue(pv.attachmentNote.contains("1 篇文章的原始文件本机未留存"), pv.attachmentNote)
        assertTrue(pv.warnings.any { it.contains("损坏数据") })
        // 精简备份：附件被剥离，清单仍如实报缺失
        val slim = RestoreManager(codec, MemStore()).stage(codec.encode(p, pw, 1, includeAttachments = false), pw)
        assertTrue(slim.missingAttachments >= 1); assertTrue(slim.attachmentNote.contains("精简备份"))
    }
    @Test fun headerBoundsAndIterations() {
        val bytes = codec.encode(payload(), pw, 1)
        fun tamper(from: String, to: String) = String(bytes, Charsets.ISO_8859_1).replaceFirst(from, to).toByteArray(Charsets.ISO_8859_1)
        // iterations 伪造为 20 亿 → 拒绝（不假死）；version 0 → 拒绝
        assertEquals(BackupException.Kind.CORRUPT,
            assertThrows(BackupException::class.java) { codec.decode(tamper("\"iterations\":1000", "\"iterations\":2000000000"), pw) }.kind)
        assertEquals(BackupException.Kind.CORRUPT,
            assertThrows(BackupException::class.java) { codec.decode(tamper("\"version\":1", "\"version\":0"), pw) }.kind)
        // 新备份默认 600k，旧迭代数（210k/1000）仍可读
        assertEquals(600_000, BackupCodec.DEFAULT_ITERATIONS)
        val old = BackupCodec(iterations = 210_000).encode(payload(), pw, 1)
        assertEquals(210_000, codec.decode(old, pw).first.iterations)
        // 口令清零接口
        val arr = "password1".toCharArray(); BackupPasswords.wipe(arr); assertTrue(arr.all { it == '\u0000' })
    }
    @Test fun rollbackSnapshotPersistsToFile() {
        val dir = java.nio.file.Files.createTempDirectory("yejian-rollback").toFile()
        try {
            val local = BackupPayload(articles = listOf("{\"id\":\"local\"}"))
            val store = MemStore(local)
            val file = java.io.File(dir, "rollback.json")
            val rm = RestoreManager(codec, store, FileRollbackStore(file))
            rm.stage(codec.encode(payload(), pw, 1), pw)
            assertTrue(rm.commit(true).ok)
            assertTrue(file.exists())
            // 模拟杀进程：新 manager（内存无快照）仍可回退
            val rm2 = RestoreManager(codec, store, FileRollbackStore(file))
            assertTrue(rm2.hasRollback())
            assertTrue(rm2.undoLastRestore())
            assertEquals(local.articles, store.data.articles)
            assertFalse(rm2.hasRollback())
        } finally { dir.deleteRecursively() }
    }
    @Test fun atomicFileTargetPreservesOldOnSuccessAndCleansTemp() {
        val dir = java.nio.file.Files.createTempDirectory("yejian-export").toFile()
        try {
            val f = java.io.File(dir, "backup.yjbk"); f.writeText("OLD")
            val rep = BackupExporter(codec).export({ payload() }, pw, pw, FileBackupTarget(f), 5)
            assertTrue(rep.ok, rep.error ?: "")
            assertTrue(f.readBytes().isNotEmpty()); assertFalse(String(f.readBytes(), Charsets.ISO_8859_1).startsWith("OLD"))
            assertTrue(dir.listFiles()!!.none { it.name.contains(".tmp-") })
            assertTrue(FileBackupTarget(f).freeBytes > 0)
        } finally { dir.deleteRecursively() }
    }
    @Test fun relationWarnings() {
        val p = BackupPayload(articles = listOf("{\"id\":\"a1\"}"), cards = listOf("{\"id\":\"c\",\"articleId\":\"gone\"}"))
        val pv = RestoreManager(codec, MemStore()).stage(codec.encode(p, pw, 1, includeAttachments = false), pw)
        assertTrue(pv.warnings.any { it.contains("重新关联") }); assertTrue(pv.warnings.any { it.contains("精简备份") })
    }
}
