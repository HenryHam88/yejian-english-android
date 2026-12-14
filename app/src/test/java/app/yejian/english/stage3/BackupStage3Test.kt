package app.yejian.english.stage3

import app.yejian.english.domain.backup.*
import app.yejian.english.domain.cards.CardMode
import app.yejian.english.domain.cards.TestPoint
import app.yejian.english.domain.prompts.*
import app.yejian.english.domain.strategy.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class BackupStage3Test {
    @Test fun strategiesLocksTemplatesBackedUpSecretsNot() {
        val pol = CrossSourcePolicy(); pol.setSource(LearnSource.ArticleSrc("a1"), SourcePolicy(setOf(CardMode.RECOGNIZE))); pol.lock(TestPoint("address", "v", "address.v.deal"), setOf(CardMode.SPELL))
        val pc = PromptCenter(); val (v, _) = pc.saveDraft(PromptTask.CONTEXT_SENSE, "Explain {{target}}"); pc.markTrialResult(PromptTask.CONTEXT_SENSE, v!!.version, true); pc.activate(PromptTask.CONTEXT_SENSE, v.version)
        val payload = BackupPayload(strategies = pol.export(), templates = pc.export(), prefs = mapOf("ai:text:baseUrl" to "https://relay:8443", "credential:text" to "sk-abc123456", "serif" to "true"))
        val codec = BackupCodec(1000); val (_, back) = codec.decode(codec.encode(payload, "password1".toCharArray(), 1), "password1".toCharArray())
        assertEquals(setOf("serif"), back.prefs.keys)
        val pol2 = CrossSourcePolicy(); pol2.import(back.strategies)
        assertEquals(setOf(CardMode.SPELL), pol2.decide(TestPoint("address", "v", "address.v.deal"), emptyList(), emptySet()).modes)
        assertEquals(setOf(CardMode.RECOGNIZE), pol2.decide(TestPoint("x", "n", "x"), listOf(LearnSource.ArticleSrc("a1")), emptySet()).modes)
        val pc2 = PromptCenter(); pc2.import(back.templates); assertEquals("Explain {{target}}", pc2.active(PromptTask.CONTEXT_SENSE).text)
    }

    @Test fun prefsFilterReallyFiltersSecretValuesAndExtraKvWhitelist() {
        val kv = mapOf("serif" to "true", "size" to "sk-1234567890abcdef", "dark" to "password=hunter2",
            "web_mode" to "https://user:pass@evil.example.com", "retention" to "0.9")
        assertEquals(setOf("serif", "retention"), PrefsFilter.safe(kv).keys)
        val payload = BackupPayload(
            extraKv = mapOf("trans:a1:1" to "[\"译文\"]", "sense:s|1|0|1|2|m|v" to "{}",
                "ui:space" to "default", "migr:status3" to "1", "ai:book" to "{}", "ai:task:TEXT" to "x"),
            prefs = kv)
        val codec = BackupCodec(1000)
        val (_, back, _) = codec.decodeWithReport(codec.encode(payload, "password1".toCharArray(), 1), "password1".toCharArray())
        assertEquals(setOf("trans:a1:1", "sense:s|1|0|1|2|m|v", "ui:space", "migr:status3"), back.extraKv.keys)
        assertEquals(setOf("serif", "retention"), back.prefs.keys)
        // 手工构造的注入 payload 在 sanitize（decode/落库同一路径）被丢弃并报告
        assertTrue(BackupKvPolicy.sanitize(payload).droppedKeys.contains("ai:book"))
    }
}
