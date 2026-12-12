package app.yejian.english.stage3

import app.yejian.english.ai.config.*
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ModelCatalogTest {
    @Test fun fetchModelsDualPortWithPrefixAndParseVariants() = runBlocking {
        val seen = mutableListOf<String>()
        fun srv(body: String) = MockWebServer().apply { dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse {
            seen += request.url.encodedPath + "@" + request.url.port + "|" + request.headers["Authorization"]
            return MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build() } }; start() }
        val a = srv("""{"object":"list","data":[{"id":"deepseek-chat"},{"id":"deepseek-reasoner"},{"id":"deepseek-chat"}]}""")
        val b = srv("""{"models":[{"name":"ocr-1"}]}""")
        val vault = InMemoryVault()
        val ca = ServiceConfig("t", Capability.TEXT, "t", "http://localhost:" + a.port + "/proxy/v1", "chat/completions", credentialRef = "k", allowInsecureLoopback = true)
        val cb = ServiceConfig("o", Capability.OCR, "o", "http://localhost:" + b.port + "/proxy/v1/chat/completions", mode = EndpointMode.FULL_ENDPOINT, credentialRef = "k2", allowInsecureLoopback = true)
        vault.put("k", "sk-aaa111", UrlResolver.hostKey(ca)); vault.put("k2", "sk-bbb222", UrlResolver.hostKey(cb))
        assertEquals(ModelCatalog.Result.Ok(listOf("deepseek-chat", "deepseek-reasoner")), ModelCatalog.fetch(ca, vault))
        assertEquals(ModelCatalog.Result.Ok(listOf("ocr-1")), ModelCatalog.fetch(cb, vault))
        assertEquals("/proxy/v1/models@" + a.port + "|Bearer sk-aaa111", seen[0])
        assertEquals("/proxy/v1/models@" + b.port + "|Bearer sk-bbb222", seen[1])
        assertTrue(ModelCatalog.fetch(ca.copy(credentialRef = "none"), vault) is ModelCatalog.Result.Fail)
        a.close(); b.close()
    }
    @Test fun parseArraysAndPresets() {
        assertEquals(listOf("a", "b"), ModelCatalog.parse("""["a","b","a"]"""))
        assertEquals(emptyList<String>(), ModelCatalog.parse("<html>"))
        assertEquals(listOf("deepseek", "openai", "custom"), ServicePresets.all.map { it.id })
        val custom = ServiceConfig("i", Capability.IMAGE, "i", "https://api.example.com:9443/v1", "images/generations")
        assertEquals("https://api.example.com:9443/v1/images/generations", UrlResolver.resolve(custom).toString())
        val oai = ServicePresets.apply(ServicePresets.all.first { it.id == "openai" }, ServiceConfig("t", Capability.TEXT, "t", "https://x"))
        assertEquals("https://api.openai.com/v1/chat/completions", UrlResolver.resolve(oai).toString())
    }
}
