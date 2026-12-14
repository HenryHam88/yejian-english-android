package app.yejian.english.ai

import app.yejian.english.ai.config.ChatRequest
import app.yejian.english.ai.config.ConnTest
import app.yejian.english.domain.ai.AiNotConfiguredException
import app.yejian.english.domain.ai.AiOfflineException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import java.io.IOException

/** 响应体超过上限（防异常服务商/中间人用超大响应打爆内存）。 */
class AiResponseTooLargeException(val limitBytes: Int) : IllegalStateException("服务返回内容过大（超过 ${limitBytes / 1024} KB 上限），已中止读取")

object HttpLimits {
    /** 普通 chat/搜索/测试响应上限。 */
    const val JSON_BYTES = 2 * 1024 * 1024
    /** OCR 整页/整批文本上限（比普通 JSON 大，但仍有界）。 */
    const val OCR_BYTES = 16 * 1024 * 1024
    /** 模型列表最多保留条数。 */
    const val MODEL_LIST_MAX = 500
}

/** 有界读取响应体：先探 limit+1 字节，超限抛 [AiResponseTooLargeException]，不全量读入。 */
fun ResponseBody.readLimited(limitBytes: Int = HttpLimits.JSON_BYTES): String {
    val src = source()
    src.request(limitBytes.toLong() + 1)
    val buf = src.buffer
    if (buf.size > limitBytes) throw AiResponseTooLargeException(limitBytes)
    val charset = contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
    return buf.readString(charset)
}

data class HttpTextResult(val code: Int, val body: String, val retryAfter: String? = null, val contentType: String? = null) {
    val isSuccessful: Boolean get() = code in 200..299
}

/**
 * 可取消的阻塞 HTTP 执行（S7）：
 * - 协程取消时 invokeOnCancellation 立刻 call.cancel()，不再等读超时；
 * - 取消引发的 IOException 还原为 CancellationException 上抛，绝不转成连接失败/可重试错误；
 * - 强制 followSslRedirects=false，禁止 https→http 降级重定向把密钥/正文转投明文（中29）；
 * - 响应体有界读取（中27）。
 */
suspend fun OkHttpClient.executeCancellableText(request: Request, limitBytes: Int = HttpLimits.JSON_BYTES): HttpTextResult {
    val safeClient = if (followRedirects || followSslRedirects) newBuilder().followRedirects(false).followSslRedirects(false).build() else this
    val call = safeClient.newCall(request)
    // enqueue + invokeOnCancellation：取消立刻 call.cancel()。
    // （旧写法把 invokeOnCompletion 注册在 withContext 子 Job 上，子 Job 阻塞在 execute 里永不完成，取消传不进去。）
    return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) {
                if (cont.isCancelled) return
                cont.resumeWith(Result.failure(
                    if (call.isCanceled()) CancellationException("请求已取消").also { it.initCause(e) } else e))
            }
            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                val result = runCatching {
                    response.use { r -> HttpTextResult(r.code, r.body.readLimited(limitBytes), r.header("Retry-After"), r.header("Content-Type")) }
                }
                if (cont.isActive) cont.resumeWith(result)
            }
        })
    }
}

/** runCatching 的不吞取消版：CancellationException 原样上抛，其余返回 Result。 */
inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try { Result.success(block()) } catch (e: CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }

/**
 * 通用文本模型 chat/completions 客户端（翻译批改/出题/点词/全文翻译/排序共用）。
 * target 为 null（未配置/无密钥）时抛 [AiNotConfiguredException]，绝不替身冒充。
 */
class ChatClient(
    private val target: () -> ConfiguredSenseAi.Target?,
    private val client: OkHttpClient = ConnTest.defaultClient,
    private val notConfiguredMessage: String = AiNotConfiguredException().message ?: "还没有配置 AI 模型",
) {
    fun requireTarget(): ConfiguredSenseAi.Target = target() ?: throw AiNotConfiguredException(notConfiguredMessage)
    val isConfigured: Boolean get() = target() != null

    /** 发一轮 system+user，返回模型文本内容。HTTP 失败抛 AiHttpException，断网抛 AiOfflineException，取消原样上抛。 */
    suspend fun chat(system: String, user: String, json: Boolean = false): String {
        val t = requireTarget()
        val msgs = buildJsonArray {
            addJsonObject { put("role", "system"); put("content", system) }
            addJsonObject { put("role", "user"); put("content", user) }
        }
        val body = ChatRequest.body(t.model, msgs, t.kind, t.level, json = json)
        val rb = Request.Builder().url(ChatRequest.url(t.baseUrl))
            .post(body.toString().toRequestBody("application/json".toMediaType()))
        if (t.key.isNotBlank()) rb.header("Authorization", "Bearer " + t.key.trim())
        val r = try {
            client.executeCancellableText(rb.build())
        } catch (e: CancellationException) { throw e }
        catch (e: AiResponseTooLargeException) { throw e }
        catch (e: IOException) { currentCoroutineContext().ensureActive(); throw AiOfflineException() }
        if (!r.isSuccessful) throw AiHttpException(r.code, ConnTest.explain(r.code, r.body).message, AiDispatch.retryAfterMs(r.retryAfter))
        return extractContent(r.body) ?: throw IllegalStateException("模型返回的内容看不懂（没有可读的回复文本）")
    }

    companion object {
        /**
         * 从 chat/completions 响应里取回复文本：兼容 content 为字符串、多模态 content 数组
         * （[{type:"text",text:"..."}] / [{type:"output_text",text:"..."}]），全程无 !! 强解。
         */
        fun extractContent(body: String): String? {
            val root = runCatchingCancellable { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
            val choices = root["choices"] as? JsonArray ?: return null
            val first = choices.firstOrNull() as? JsonObject ?: return null
            val message = first["message"] as? JsonObject ?: (first["delta"] as? JsonObject) ?: return null
            return when (val content = message["content"]) {
                is JsonPrimitive -> content.contentOrNull
                is JsonArray -> content.mapNotNull { part ->
                    val o = part as? JsonObject ?: return@mapNotNull (part as? JsonPrimitive)?.contentOrNull
                    val type = (o["type"] as? JsonPrimitive)?.contentOrNull
                    if (type == null || type == "text" || type == "output_text") (o["text"] as? JsonPrimitive)?.contentOrNull else null
                }.joinToString("").takeIf { it.isNotEmpty() }
                else -> null
            }
        }

        /** 从模型文本里截取第一个 JSON 对象（容忍代码围栏与前后废话）；截不到返回 null。 */
        fun jsonObjectOf(content: String): JsonObject? {
            val raw = content.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val start = raw.indexOf('{'); val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return runCatchingCancellable { Json.parseToJsonElement(raw.substring(start, end + 1)) as? JsonObject }.getOrNull()
        }

        fun jsonArrayOf(content: String): JsonArray? {
            val raw = content.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val start = raw.indexOf('['); val end = raw.lastIndexOf(']')
            if (start < 0 || end <= start) return null
            return runCatchingCancellable { Json.parseToJsonElement(raw.substring(start, end + 1)) as? JsonArray }.getOrNull()
        }
    }
}
