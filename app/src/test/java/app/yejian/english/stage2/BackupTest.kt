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
    @Test fun relationWarnings() {
        val p = BackupPayload(articles = listOf("{\"id\":\"a1\"}"), cards = listOf("{\"id\":\"c\",\"articleId\":\"gone\"}"))
        val pv = RestoreManager(codec, MemStore()).stage(codec.encode(p, pw, 1, includeAttachments = false), pw)
        assertTrue(pv.warnings.any { it.contains("重新关联") }); assertTrue(pv.warnings.any { it.contains("精简备份") })
    }
}
