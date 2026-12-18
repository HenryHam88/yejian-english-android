package app.yejian.english

import app.yejian.english.ai.*
import app.yejian.english.ai.config.ChatRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class Review26ThinkingTest {
    private val msgs = ChatRequest.userText("hello")
    private fun target(id: String) = ConfiguredSenseAi.Target("https://example.org", "",id,"custom",null,false)

    @Test fun levelsFollowModel() {
        assertTrue(chatLevels("deepseek","unknown").isEmpty())
        assertTrue(chatLevels("custom","gpt-5-pro").isEmpty())
        assertTrue(chatLevels("custom","gpt-5.1").none { it.id == "xhigh" })
        assertEquals("none",studyBody(target("gpt-5.4"),msgs,"none",true)["reasoning_effort"]!!.jsonPrimitive.content)
        assertEquals(4096,studyBody(target("qwen3-32b"),msgs,"budget_short",true)["thinking_budget"]!!.jsonPrimitive.int)
        assertEquals("disabled",studyBody(target("kimi-k2.5"),msgs,"none",true)["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(setOf("messages","stream","model"),studyBody(target("unknown"),msgs,null,true).keys)
        assertTrue(runCatching { studyBody(target("unknown"),msgs,"high",true) }.isFailure)
    }

    @Test fun networkUsesSelectedEffortAndStreams() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val t = target("deepseek-flash").copy(baseUrl=server.url("/v1").toString(),level="high")
            val model = CheckModel(t,"test",1)
            for (choice in listOf("low","max","none",null)) {
                server.enqueue(MockResponse.Builder().addHeader("Content-Type","text/event-stream")
                    .body("data: {\"choices\":[{\"delta\":{\"content\":\"OK\"}}]}\n\ndata: [DONE]\n\n").build())
                assertEquals("OK",studyStream(model,msgs,choice) {})
                val body = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
                assertTrue(body.getValue("stream").jsonPrimitive.boolean)
                assertEquals(if (choice=="none") "disabled" else "enabled",body.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
                if (choice=="none") assertFalse("reasoning_effort" in body)
                else assertEquals(choice ?: "high",body.getValue("reasoning_effort").jsonPrimitive.content)
            }
            server.enqueue(MockResponse.Builder().code(400).body("stream not supported").build())
            server.enqueue(MockResponse.Builder().body("""{"choices":[{"message":{"content":"OK"}}]}""").build())
            assertEquals("OK",studyStream(model,msgs,"low") {})
            server.takeRequest()
            val retry = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
            assertFalse(retry.getValue("stream").jsonPrimitive.boolean)
            assertEquals("low",retry.getValue("reasoning_effort").jsonPrimitive.content)
        } finally { server.close() }
    }
}
