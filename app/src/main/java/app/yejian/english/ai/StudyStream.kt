package app.yejian.english.ai

import app.yejian.english.ai.config.ChatRequest
import app.yejian.english.ai.config.ConnTest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class ChatOptionRejected : Exception()
private class StreamUnsupported : Exception()

internal class StudyHttpException(val statusCode: Int, val detail: String = "") :
    IOException("HTTP $statusCode" + if (detail.isNotBlank()) ": $detail" else "")

internal class StudyTruncatedException(val reason: String = "length") :
    IOException("Model output truncated ($reason)")

internal class StudyStreamException(val code: String, val detail: String = "") :
    IOException(if (detail.isNotBlank()) "$code: $detail" else code)

/**
 * Dedicated client for agent/study generation calls with longer timeouts suitable for
 * reasoning models and full-article organization, leaving ConnTest.defaultClient untouched.
 */
internal val studyClient: OkHttpClient by lazy {
    ConnTest.defaultClient.newBuilder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(300, TimeUnit.SECONDS)
        .build()
}

private fun checkFinishReason(finishReason: String?) {
    when (finishReason?.trim()?.lowercase().orEmpty()) {
        "length", "max_tokens" -> throw StudyTruncatedException(finishReason!!.trim())
        "content_filter" -> throw StudyStreamException("content_filter")
    }
}

internal fun readChat(lines: Sequence<String>, update: (String) -> Unit): String {
    val result = StringBuilder()
    var done = false
    var finishReason: String? = null
    var last = 0L
    for (line in lines) {
        if (!line.startsWith("data:")) continue
        val data = line.substringAfter(':').trim()
        if (data.isEmpty()) continue
        if (data == "[DONE]") { done = true; break }
        val obj = Json.parseToJsonElement(data).jsonObject
        if ("error" in obj) throw StudyStreamException("stream_error", ConnTest.detail(data))
        val first = obj["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: continue
        val fr = first["finish_reason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (fr.isNotEmpty()) finishReason = fr
        val part = first["delta"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull ?: continue
        result.append(part)
        val now = System.nanoTime()
        if (last == 0L || now - last > 70_000_000L) { update(result.toString()); last = now }
    }
    checkFinishReason(finishReason)
    if (result.isBlank()) throw StudyStreamException("empty")
    if (!done && finishReason.isNullOrEmpty()) throw StudyStreamException("incomplete")
    return result.toString()
}

internal fun readChatResponseJson(rawBody: String): String {
    val obj = Json.parseToJsonElement(rawBody).jsonObject
    if ("error" in obj) throw StudyStreamException("response_error", ConnTest.detail(rawBody))
    val first = obj["choices"]?.jsonArray?.firstOrNull()?.jsonObject
        ?: throw StudyStreamException("empty")
    val fr = first["finish_reason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    checkFinishReason(fr)
    val content = first["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
    if (content.isNullOrBlank()) throw StudyStreamException("empty")
    return content
}

internal suspend fun studyStream(m: CheckModel, messages: JsonArray, choice: String?, update: (String) -> Unit): String =
    try { requestStudy(m, messages, choice, true, update) }
    catch (_: StreamUnsupported) { requestStudy(m, messages, choice, false, update) }

private suspend fun requestStudy(
    m: CheckModel,
    messages: JsonArray,
    choice: String?,
    stream: Boolean,
    update: (String) -> Unit,
    client: OkHttpClient = studyClient
): String =
    ModelGates.run(m.gateKey, m.concurrency, RetryPolicy(maxRetries = 0)) {
        val t = m.target
        val body = studyBody(t, messages, choice, stream)
        val req = Request.Builder().url(ChatRequest.url(t.baseUrl))
            .post(body.toString().toRequestBody("application/json".toMediaType()))
        if (t.key.isNotBlank()) req.header("Authorization", "Bearer " + t.key.trim())
        suspendCancellableCoroutine<String> { cont ->
            val call = client.newCall(req.build())
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { cont.resumeWith(Result.failure(e)) }
                override fun onResponse(call: Call, response: Response) {
                    cont.resumeWith(runCatching {
                        response.use { r ->
                            if (r.code == 400 || r.code == 422) {
                                val reason = r.peekBody(4096).string().lowercase()
                                if (listOf("reasoning_effort", "thinking_budget", "enable_thinking", "thinking.type").any { it in reason })
                                    throw ChatOptionRejected()
                                if (stream && "stream" in reason && listOf("unsupported", "not supported", "does not support", "不支持").any { it in reason })
                                    throw StreamUnsupported()
                            }
                            if (!r.isSuccessful) {
                                val detail = runCatching { ConnTest.detail(r.peekBody(4096).string()) }.getOrDefault("")
                                throw StudyHttpException(r.code, detail)
                            }
                            val src = r.body.source()
                            if (!stream || r.header("Content-Type").orEmpty().contains("application/json", true) || src.peek().rangeEquals(0, okio.ByteString.of(123.toByte()))) {
                                readChatResponseJson(r.body.string())
                            } else readChat(generateSequence { src.readUtf8Line() }, update)
                        }
                    })
                }
            })
        }
    }
