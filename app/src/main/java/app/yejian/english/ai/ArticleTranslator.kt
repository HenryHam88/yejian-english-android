package app.yejian.english.ai

import app.yejian.english.ai.config.ChatRequest
import app.yejian.english.ai.config.ConnTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** 全文翻译：逐段请求，已缓存的段落跳过；某段失败不影响其它段，下次只补翻失败的段落。 */
object ArticleTranslation {
    data class Result(val list: List<String?>, val requested: Int, val failures: Int, val lastError: String?)
    suspend fun run(paragraphs: List<String>, cached: List<String?>?, translate: suspend (String) -> String,
                    onParagraph: (List<String?>, Int) -> Unit = { _, _ -> }): Result {
        val out = MutableList(paragraphs.size) { i -> cached?.getOrNull(i)?.takeIf { it.isNotBlank() } }
        var requested = 0; var failures = 0; var lastError: String? = null; var done = out.count { it != null }
        onParagraph(out.toList(), done)
        for (i in paragraphs.indices) {
            if (out[i] != null || paragraphs[i].isBlank()) continue
            requested++
            runCatching { translate(paragraphs[i]).trim() }
                .onSuccess { if (it.isNotEmpty()) { out[i] = it; done++ } else { failures++; lastError = "模型没有返回译文" } }
                .onFailure { failures++; lastError = it.message ?: "翻译失败" }
            onParagraph(out.toList(), done)
        }
        return Result(out.toList(), requested, failures, lastError)
    }
}

/** 用「通用文本」模型翻译一段英文（标准 chat/completions；思考强度按用户所选档位）。 */
class ChatParagraphTranslator(private val t: ConfiguredSenseAi.Target, private val client: OkHttpClient = ConnTest.defaultClient) {
    suspend fun translate(paragraph: String): String {
        val msgs = buildJsonArray {
            addJsonObject { put("role", "system"); put("content", SYSTEM) }
            addJsonObject { put("role", "user"); put("content", paragraph) }
        }
        val body = ChatRequest.body(t.model, msgs, t.kind, t.level)
        val text = withContext(Dispatchers.IO) {
            val rb = Request.Builder().url(ChatRequest.url(t.baseUrl)).post(body.toString().toRequestBody("application/json".toMediaType()))
            if (t.key.isNotBlank()) rb.header("Authorization", "Bearer " + t.key.trim())
            try { client.newCall(rb.build()).execute().use { r -> val s = r.body.string(); if (!r.isSuccessful) throw IllegalStateException(ConnTest.explain(r.code, s).message); s } }
            catch (e: IOException) { throw IllegalStateException("网络连不上，稍后再试") }
        }
        return runCatching { Json.parseToJsonElement(text).jsonObject["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content }
            .getOrElse { throw IllegalStateException("模型返回的内容看不懂") }.trim()
    }
    companion object {
        const val SYSTEM = "Translate the user's English paragraph into natural, faithful Simplified Chinese for a Chinese English learner. Keep names, numbers and meaning exact. Output ONLY the Chinese translation, no notes."
    }
}

/** 闪卡「AI 重点」：把候选词发给通用文本模型，让它挑出对中国学习者最值得学的词（真实模型，不是本地规则）。 */
class ChatRankAi(private val t: ConfiguredSenseAi.Target, private val client: OkHttpClient = ConnTest.defaultClient) {
    suspend fun rank(headwords: List<String>, articleText: String): List<String> {
        if (headwords.isEmpty()) return emptyList()
        val msgs = buildJsonArray {
            addJsonObject { put("role", "system"); put("content", "You help a Chinese English learner pick vocabulary to study from an article. From the given candidate list pick the 8-20 most useful, non-trivial words or phrases for an intermediate learner (exam-relevant, likely unknown). Reply ONLY a JSON array of strings copied exactly from the list, most important first.") }
            addJsonObject { put("role", "user"); put("content", "Article:\n" + articleText.take(4000) + "\n\nCandidates: " + headwords.joinToString(", ")) }
        }
        val body = ChatRequest.body(t.model, msgs, t.kind, t.level)
        val text = withContext(Dispatchers.IO) {
            val rb = Request.Builder().url(ChatRequest.url(t.baseUrl)).post(body.toString().toRequestBody("application/json".toMediaType()))
            if (t.key.isNotBlank()) rb.header("Authorization", "Bearer " + t.key.trim())
            client.newCall(rb.build()).execute().use { r -> val s = r.body.string(); if (!r.isSuccessful) throw IllegalStateException(ConnTest.explain(r.code, s).message); s }
        }
        val content = Json.parseToJsonElement(text).jsonObject["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
        return parse(content, headwords)
    }
    companion object {
        fun parse(content: String, headwords: List<String>): List<String> {
            val raw = content.substring(content.indexOf('[').coerceAtLeast(0), (content.lastIndexOf(']') + 1).takeIf { it > 0 } ?: content.length)
            val set = headwords.associateBy { it.lowercase() }
            return runCatching { Json.parseToJsonElement(raw).jsonArray.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase()?.trim()?.let(set::get) }.distinct() }.getOrDefault(emptyList())
        }
    }
}
