package app.yejian.english.ai

import app.yejian.english.domain.ai.AiSenseRequest
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** 协议拼装测试（非真实联调）：中转站不同端口/路径前缀、密钥不进请求体。 */
class OpenAiCompatibleSenseAiTest {
    @Test fun endpointWithPortAndPrefix() {
        assertEquals("https://relay.example.com:8443/openai/v1/chat/completions", OpenAiCompatibleSenseAi("https://relay.example.com:8443/openai/", { "k" }, "m").endpoint())
        assertEquals("https://relay.example.com:9000/v1/chat/completions", OpenAiCompatibleSenseAi("https://relay.example.com:9000/v1", { "k" }, "m").endpoint())
    }
    @Test fun bodyHasModelAndNoKey() {
        val ai = OpenAiCompatibleSenseAi("https://x", { "sk-secret" }, "gpt-x")
        val body = ai.buildBody(AiSenseRequest("broke", "break down", "Talks broke down."))
        assertFalse(body.contains("sk-secret"))
        assertEquals("gpt-x", Json.parseToJsonElement(body).jsonObject["model"]!!.jsonPrimitive.content)
        assertTrue(body.contains("Talks broke down."))
    }
}
