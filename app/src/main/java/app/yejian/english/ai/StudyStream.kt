package app.yejian.english.ai

import app.yejian.english.ai.config.ChatRequest
import app.yejian.english.ai.config.ConnTest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

internal fun readChat(lines: Sequence<String>, update: (String) -> Unit): String {
    val result = StringBuilder()
    var finished = false
    var last = 0L
    for (line in lines) {
        if (!line.startsWith("data:")) continue
        val data = line.substringAfter(':').trim()
        if (data.isEmpty()) continue
        if (data == "[DONE]") { finished = true; break }
        val obj = Json.parseToJsonElement(data).jsonObject
        require("error" !in obj)
        val first = obj["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: continue
        if (first["finish_reason"]?.jsonPrimitive?.contentOrNull != null) finished = true
        val part = first["delta"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull ?: continue
        result.append(part)
        val now = System.nanoTime()
        if (last == 0L || now-last > 70_000_000L) { update(result.toString()); last = now }
    }
    check(finished && result.isNotBlank())
    return result.toString()
}

internal class ChatOptionRejected : Exception()
private class StreamUnsupported : Exception()

internal suspend fun studyStream(m: CheckModel, messages: JsonArray, choice: String?, update: (String) -> Unit): String =
    try { requestStudy(m,messages,choice,true,update) }
    catch (_: StreamUnsupported) { requestStudy(m,messages,choice,false,update) }

private suspend fun requestStudy(m: CheckModel, messages: JsonArray, choice: String?, stream: Boolean, update: (String) -> Unit): String =
    ModelGates.run(m.gateKey,m.concurrency,RetryPolicy(maxRetries = 0)) {
        val t = m.target
        val body = studyBody(t,messages,choice,stream)
        val req = Request.Builder().url(ChatRequest.url(t.baseUrl))
            .post(body.toString().toRequestBody("application/json".toMediaType()))
        if (t.key.isNotBlank()) req.header("Authorization","Bearer " + t.key.trim())
        suspendCancellableCoroutine<String> { cont ->
            val call = ConnTest.defaultClient.newCall(req.build())
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { cont.resumeWith(Result.failure(e)) }
                override fun onResponse(call: Call, response: Response) {
                    cont.resumeWith(runCatching {
                        response.use { r ->
                            if (r.code == 400 || r.code == 422) {
                                val reason = r.peekBody(4096).string().lowercase()
                                if (listOf("reasoning_effort","thinking_budget","enable_thinking","thinking.type").any { it in reason })
                                    throw ChatOptionRejected()
                                if (stream && "stream" in reason && listOf("unsupported","not supported","does not support","不支持").any { it in reason })
                                    throw StreamUnsupported()
                            }
                            check(r.isSuccessful)
                            val src = r.body.source()
                            if (!stream || r.header("Content-Type").orEmpty().contains("application/json",true) || src.peek().rangeEquals(0, okio.ByteString.of(123.toByte()))) {
                                Json.parseToJsonElement(r.body.string()).jsonObject.getValue("choices").jsonArray.first()
                                    .jsonObject.getValue("message").jsonObject.getValue("content").jsonPrimitive.contentOrNull!!
                            } else readChat(generateSequence { src.readUtf8Line() },update)
                        }
                    })
                }
            })
        }
    }
