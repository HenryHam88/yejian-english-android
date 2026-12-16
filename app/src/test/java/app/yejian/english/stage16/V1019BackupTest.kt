package app.yejian.english.stage16

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.config.*
import app.yejian.english.ai.config.AiConfigBackup.BackupError
import app.yejian.english.ai.web.SearchService
import app.yejian.english.domain.prompts.PromptTask
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** v1.0.19：配置备份（导出 / 导入全部 AI 配置，照 ham）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V1019BackupTest {
    private val it1 = 1000
    private fun book() = AiBookData(
        providers = listOf(AiProvider("p_ds", "deepseek", "DeepSeek", "https://api.deepseek.com", listOf("deepseek-flash", "deepseek-v4-pro")),
            AiProvider("p_sf", "siliconflow", "硅基流动", "https://api.siliconflow.cn/v1", listOf("Kolors"))),
        assignments = mapOf("TEXT" to ModelChoice("p_ds", "deepseek-flash"), "IMAGE" to ModelChoice("p_sf", "Kolors")),
        reasoning = mapOf("TEXT|p_ds|deepseek-flash" to "high"), concurrency = mapOf("p_sf|Kolors" to 12),
        searchServices = listOf(SearchService("deepseek", "deepseek"), SearchService("bocha", "bocha")), ocrConcurrency = 7, webMode = "normal")
    private fun snap() = AiConfigBackup.Snapshot(book(), listOf("""{"task":"CONTEXT_SENSE","version":2,"text":"Explain {{target}} in {{sentence}}","builtin":false,"validated":true}""", "active:CONTEXT_SENSE=2"),
        mapOf("provider_key_p_ds" to "sk-ds-secret-1", "provider_key_p_sf" to "sk-sf-secret-2", "search_key_deepseek" to "sk-search-3"))
    private fun empty() = AiConfigBackup.Snapshot(AiBookData(), emptyList(), emptyMap())
    private fun res(n: String) = javaClass.classLoader!!.getResource("v1019/" + n)!!.readText()

    @Test fun exportHasNoPlaintextKeysAndRoundTrips() {
        val b = AiConfigBackup.build(snap(), "correct horse", "1.0.19", iterations = it1)
        assertEquals(3, b.keyCount)
        listOf("sk-ds-secret-1", "sk-sf-secret-2", "sk-search-3").forEach { assertFalse(b.text.contains(it)) }
        assertTrue(b.text.contains("\"aes-256-gcm\"")); assertTrue(b.text.contains("pbkdf2-sha256"))
        val plan = AiConfigBackup.parse(b.text)
        assertTrue(plan.needsPassword)
        val pv = AiConfigBackup.preview(plan, empty())
        assertEquals(2, pv.providers.size); assertTrue(pv.providers.all { !it.overwrite && it.hasKey })
        val a = AiConfigBackup.apply(plan, empty(), replace = true, password = "correct horse")
        assertEquals(book(), a.snapshot.book)
        assertEquals(snap().secrets, a.snapshot.secrets)
        assertEquals(snap().prompts, a.snapshot.prompts)
        assertEquals(3, a.keysImported)
    }

    @Test fun exportWithoutKeysKeepsLocalKeys() {
        val b = AiConfigBackup.build(snap(), null, "1.0.19")
        assertEquals(0, b.keyCount); assertFalse(b.text.contains("sk-ds-secret-1")); assertTrue(b.text.contains(AiConfigBackup.OMITTED))
        val plan = AiConfigBackup.parse(b.text); assertFalse(plan.needsPassword)
        val local = AiConfigBackup.Snapshot(AiBookData(providers = listOf(AiProvider("p_ds", "deepseek", "DeepSeek", "https://api.deepseek.com"))), emptyList(), mapOf("provider_key_p_ds" to "sk-local"))
        val a = AiConfigBackup.apply(plan, local, replace = false, password = null)
        assertEquals("sk-local", a.snapshot.secrets["provider_key_p_ds"]); assertNull(a.snapshot.secrets["provider_key_p_sf"])
        assertEquals(1, a.keysKept); assertEquals(0, a.keysImported)
    }

    @Test fun passwordRules() {
        try { AiConfigBackup.build(snap(), "12345", "1.0.19", iterations = it1); fail() } catch (e: BackupError) { assertEquals("password_too_short", e.code) }
        val plan = AiConfigBackup.parse(AiConfigBackup.build(snap(), "123456", "1.0.19", iterations = it1).text)
        try { AiConfigBackup.apply(plan, empty(), false, "wrong-one"); fail() } catch (e: BackupError) { assertEquals("wrong_password", e.code); assertTrue(e.message!!.contains("现有配置没有任何改动")) }
        try { AiConfigBackup.apply(plan, empty(), false, ""); fail() } catch (e: BackupError) { assertEquals("password_required", e.code) }
        assertEquals(6, AiConfigBackup.MIN_PASSWORD); assertTrue(AiConfigBackup.KDF_ITERATIONS >= 600_000)
    }

    @Test fun badFiles() {
        listOf("" to "empty", "not json" to "not_json", "[]" to "bad_format", """{"format":"x"}""" to "bad_format",
            """{"format":"yejian-ai-config","schemaVersion":9,"config":{},"keys":{"mode":"omitted"}}""" to "unsupported_version",
            """{"format":"yejian-ai-config","schemaVersion":1,"keys":{"mode":"omitted"}}""" to "corrupt").forEach { (t, code) ->
            try { AiConfigBackup.parse(t); fail(t) } catch (e: BackupError) { assertEquals(t, code, e.code) } }
    }

    @Test fun mergeVersusReplace() {
        val imported = AiConfigBackup.Snapshot(AiBookData(providers = listOf(AiProvider("p_other_id", "deepseek", "DeepSeek", "https://api.deepseek.com", listOf("deepseek-v4-pro"))),
            assignments = mapOf("TEXT" to ModelChoice("p_other_id", "deepseek-v4-pro")), concurrency = mapOf("p_other_id|deepseek-v4-pro" to 30)), emptyList(), mapOf("provider_key_p_other_id" to "sk-new"))
        val plan = AiConfigBackup.parse(AiConfigBackup.build(imported, "pw1234", "1.0.19", iterations = it1).text)
        val pv = AiConfigBackup.preview(plan, snap()); assertTrue(pv.providers.single().overwrite)
        val m = AiConfigBackup.apply(plan, snap(), replace = false, password = "pw1234").snapshot
        // 同名服务商：沿用本机 id，整条覆盖；其他服务商、设置保留
        assertEquals(listOf("p_ds", "p_sf"), m.book.providers.map { it.id })
        assertEquals(listOf("deepseek-v4-pro"), m.book.providers[0].models)
        assertEquals(ModelChoice("p_ds", "deepseek-v4-pro"), m.book.assignments["TEXT"]); assertEquals(ModelChoice("p_sf", "Kolors"), m.book.assignments["IMAGE"])
        assertEquals(30, m.book.concurrency["p_ds|deepseek-v4-pro"]); assertEquals(12, m.book.concurrency["p_sf|Kolors"])
        assertEquals("sk-new", m.secrets["provider_key_p_ds"]); assertEquals("sk-sf-secret-2", m.secrets["provider_key_p_sf"])
        assertEquals(snap().prompts, m.prompts)
        val r = AiConfigBackup.apply(plan, snap(), replace = true, password = "pw1234").snapshot
        assertEquals(listOf("p_ds"), r.book.providers.map { it.id })
        assertNull(r.book.assignments["IMAGE"]); assertNull(r.book.concurrency["p_sf|Kolors"])
        assertNull(r.secrets["provider_key_p_sf"]); assertEquals("sk-new", r.secrets["provider_key_p_ds"])
    }

    @Test fun hamEncryptedBackupImports() {
        val plan = AiConfigBackup.parse(res("ham-backup-encrypted.json"))
        assertEquals("ham", plan.kind); assertTrue(plan.needsPassword)
        val pv = AiConfigBackup.preview(plan, empty())
        assertEquals("HAM", pv.source); assertEquals("windows", pv.platform); assertEquals(6, pv.keyCount)
        assertEquals(listOf("DeepSeek", "通义", "硅基生图"), pv.providers.map { it.name })
        assertTrue(pv.notes.any { it.contains("Claude") }); assertTrue(pv.notes.any { it.contains("通义万相") }); assertTrue(pv.notes.any { it.contains("子代理") })
        try { AiConfigBackup.apply(plan, empty(), false, "nope"); fail() } catch (e: BackupError) { assertEquals("wrong_password", e.code) }
        val a = AiConfigBackup.apply(plan, empty(), false, "ham-pass-123").snapshot
        val ds = a.book.providers.first { it.name == "DeepSeek" }
        assertEquals("deepseek", ds.kind); assertEquals(listOf("deepseek-flash", "deepseek-v4-pro"), ds.models); assertEquals("flash", ds.modelNames["deepseek-flash"])
        assertEquals("sk-ham-ds-111", a.secrets[ds.keyRef])
        val qw = a.book.providers.first { it.name == "通义" }; val img = a.book.providers.first { it.name == "硅基生图" }
        assertEquals("sk-qwen-333", a.secrets[qw.keyRef]); assertEquals("sk-img-555", a.secrets[img.keyRef])
        assertEquals(ModelChoice(ds.id, "deepseek-flash"), a.book.assignments["TEXT"])
        assertEquals(ModelChoice(qw.id, "qwen-vl-max"), a.book.assignments["VISION"])
        assertEquals(ModelChoice(ds.id, "deepseek-v4-pro"), a.book.assignments["TRANSLATE_CHECK"])
        assertEquals(ModelChoice(img.id, "Kwai-Kolors/Kolors"), a.book.assignments["IMAGE"])
        assertEquals("sk-search-444", a.secrets["search_key_deepseek-1"])
        assertTrue(a.book.searchServices.any { it.id == "tavily-1" && !it.enabled })
        assertFalse(a.secrets.values.any { it.startsWith("sk-ant") || it == "sk-wan-666" })
    }

    @Test fun hamBackupWithoutKeys() {
        val plan = AiConfigBackup.parse(res("ham-backup-nokeys.json"))
        assertFalse(plan.needsPassword)
        val a = AiConfigBackup.apply(plan, empty(), false, null)
        assertEquals(3, a.snapshot.book.providers.size); assertTrue(a.snapshot.secrets.isEmpty())
    }

    // ———— AppState：导入失败时现有配置不变；导入前自动备份 ————
    private class FlakyVault(val failOn: String) : CredentialVault {
        val inner = InMemoryVault(); var armed = false
        override fun put(ref: String, secret: String, boundHost: String) { if (armed && ref == failOn) throw IllegalStateException("Keystore 写入失败"); inner.put(ref, secret, boundHost) }
        override fun get(ref: String) = inner.get(ref); override fun boundHost(ref: String) = inner.boundHost(ref)
        override fun rebind(ref: String, host: String) = inner.rebind(ref, host); override fun remove(ref: String) = inner.remove(ref)
    }
    private fun state(v: CredentialVault): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, v)
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }

    @Test fun failedImportLeavesConfigUnchanged() {
        val v = FlakyVault("provider_key_p_sf"); val s = state(v)
        s.aiBook.data = book(); v.put("provider_key_p_ds", "sk-old", ""); s.prompts.reset()
        val before = s.aiSnapshot()
        val plan = AiConfigBackup.parse(AiConfigBackup.build(snap().copy(secrets = mapOf("provider_key_p_ds" to "sk-new", "provider_key_p_sf" to "sk-sf")), "pw1234", "1.0.19", iterations = it1).text)
        val applied = AiConfigBackup.apply(plan, before, replace = true, password = "pw1234")
        v.armed = true
        try { s.applyAiImport(applied); fail() } catch (e: Exception) { assertTrue(e.message!!.contains("现有配置没有改动")) }
        assertEquals(before.book, s.aiBook.data); assertEquals("sk-old", v.get("provider_key_p_ds")); assertNull(v.get("provider_key_p_sf"))
        assertTrue(s.prompts.active(PromptTask.CONTEXT_SENSE).builtin)
        // 成功的导入：写入新配置，旧 Key 另存一份
        v.armed = false
        s.applyAiImport(applied)
        assertEquals("sk-new", v.get("provider_key_p_ds")); assertEquals("sk-sf", v.get("provider_key_p_sf")); assertEquals("sk-old", v.get("before_import:provider_key_p_ds"))
        assertEquals(2, s.prompts.active(PromptTask.CONTEXT_SENSE).version)
        assertEquals(book().providers, s.aiBook.data.providers)
    }
}
