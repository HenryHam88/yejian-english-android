package app.yejian.english.ai.config

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import app.yejian.english.ai.HttpLimits
import app.yejian.english.ai.executeCancellableText
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** 模型列表拉取（GET {base}/models）。仿 ai-flashcards ModelCatalog：去掉尾部 /chat/completions，兼容 data/models/纯数组。 */
object ModelCatalog {
    fun modelsUrl(c: ServiceConfig): HttpUrl {
        var b = (if (c.mode == EndpointMode.FULL_ENDPOINT) c.baseUrl else c.baseUrl).trim().trimEnd('/')
        listOf("/chat/completions", "/images/generations", "/tools/search", "/tools/ocr").forEach { if (b.endsWith(it)) b = b.removeSuffix(it) }
        return UrlResolver.resolve(c.copy(baseUrl = b.trimEnd('/') + "/models", path = "", mode = EndpointMode.FULL_ENDPOINT))
    }
    fun parse(body: String): List<String> {
        val j = runCatching { Json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val arr = when (j) { is JsonArray -> j; is JsonObject -> (j["data"] ?: j["models"]) as? JsonArray; else -> null } ?: return emptyList()
        return arr.mapNotNull { x -> when (x) {
            is JsonObject -> (x["id"] ?: x["name"] ?: x["model"])?.jsonPrimitive?.contentOrNull
            is JsonPrimitive -> x.contentOrNull
            else -> null } }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(HttpLimits.MODEL_LIST_MAX)
    }
    sealed interface Result { data class Ok(val models: List<String>) : Result; data class Fail(val kind: FailureKind?, val message: String) : Result }
    suspend fun fetch(c: ServiceConfig, vault: CredentialVault, client: OkHttpClient = ConnTest.defaultClient): Result {
        val secret = when (val chk = vault.checkFor(c)) { is CredentialCheck.Ok -> chk.secret; is CredentialCheck.NeedsRebind -> return Result.Fail(null, "主机或端口变了，请重新输入密钥"); CredentialCheck.Missing -> return Result.Fail(null, "还没有填写密钥") }
        val url = runCatching { modelsUrl(c) }.getOrElse { return Result.Fail(null, it.message ?: "地址无效") }
        return try {
            val r = client.executeCancellableText(Request.Builder().url(url).header("Authorization", "Bearer " + secret).get().build())
            if (!r.isSuccessful) Result.Fail(FailureClassifier.fromHttp(r.code, r.contentType, r.body), "HTTP " + r.code + "，可以手动输入模型名")
            else { val list = parse(r.body); if (list.isEmpty()) Result.Fail(FailureKind.STRUCTURE, "没有读到模型，可以手动输入") else Result.Ok(list) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { val k = FailureClassifier.fromException(e); Result.Fail(k, k.zh) }
    }

    /** ai-flashcards 同款：GET {base}/models（去掉尾部 /chat/completions），返回（模型 ID，接口给的显示名）。 */
    fun modelsUrlOf(baseUrl: String): String { var b = baseUrl.trim().trimEnd('/'); listOf("/chat/completions", "/images/generations").forEach { b = b.removeSuffix(it) }; return b.trimEnd('/') + "/models" }
    fun parseNamed(body: String): List<Pair<String, String?>> {
        val j = runCatching { Json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val arr = when (j) { is JsonArray -> j; is JsonObject -> (j["data"] ?: j["models"]) as? JsonArray; else -> null } ?: return emptyList()
        val seen = HashSet<String>()
        return arr.mapNotNull { x -> when (x) {
            is JsonObject -> { val id = (x["id"]?.jsonPrimitive?.contentOrNull ?: x["name"]?.jsonPrimitive?.contentOrNull ?: x["model"]?.jsonPrimitive?.contentOrNull)?.trim()
                val n = (x["display_name"] ?: x["displayName"] ?: (if (x["id"] != null) x["name"] else null))?.jsonPrimitive?.contentOrNull?.trim()
                id?.let { it to n?.takeIf { s -> s.isNotEmpty() && s != it && s.length <= 80 && (s.contains(' ') || Regex("[\\u4e00-\\u9fff]").containsMatchIn(s)) } } }
            is JsonPrimitive -> x.contentOrNull?.trim()?.let { it to null }
            else -> null } }.filter { it.first.isNotEmpty() && seen.add(it.first) }.take(HttpLimits.MODEL_LIST_MAX)
    }
    /** 失败时返回 Fail，文字提示可以手动添加。 */
    /** ham FetchModelsResult：成功与否、一句提示（「成功获取 N 个模型」或归一化错误）、模型列表、以及带用时 / 状态码的测试结果。 */
    data class FetchModelsResult(val success: Boolean, val message: String, val models: List<Pair<String, String?>>, val result: ConnResult)

    /** 与 ham 相同的模型列表地址：DeepSeek 用 {origin}/models，Kimi 用 {origin}/v1/models，其余 OpenAI 兼容 {base}/models。 */
    fun modelsUrlFor(kind: String, baseUrl: String): String {
        val u = baseUrl.trim().toHttpUrlOrNull()
        val origin = u?.let { it.scheme + "://" + it.host + (if (it.port != okhttp3.HttpUrl.defaultPort(it.scheme)) ":" + it.port else "") }
        return when {
            origin != null && (kind == "deepseek" || u.host == "api.deepseek.com") -> "$origin/models"
            origin != null && (kind == "kimi" || u.host == "api.moonshot.cn" || u.host == "api.moonshot.ai") -> "$origin/v1/models"
            else -> modelsUrlOf(baseUrl)
        }
    }

    suspend fun fetchModels(baseUrl: String, apiKey: String, kind: String = "custom", client: OkHttpClient = ConnTest.defaultClient): FetchModelsResult {
        ConnTest.checkUrl(baseUrl)?.let { return FetchModelsResult(false, it, emptyList(), ConnTest.finish(ConnResult(false, it), 0, null)) }
        val url = modelsUrlFor(kind, baseUrl)
        val t0 = System.nanoTime()
        fun ms() = (System.nanoTime() - t0) / 1_000_000
        return try {
            val rb = Request.Builder().url(url).get()
            if (apiKey.isNotBlank()) rb.header("Authorization", "Bearer " + apiKey.trim())
            val r = client.executeCancellableText(rb.build()); val body = r.body
            run {
                if (!r.isSuccessful) {
                    val type = ChannelTestError.classifyHttpStatus(r.code, body)
                    val detail = ChannelTestError.summarizeDetail(ChannelTestError.extractErrorMessage(body))
                    val msg = type.label + " (" + r.code + ")" + (detail?.let { "：$it" } ?: "") + "。可以手动添加模型名称"
                    FetchModelsResult(false, msg, emptyList(), ConnResult(false, msg, r.code, url, type, ms(), detail))
                } else {
                    val l = parseNamed(body).sortedBy { it.first.lowercase() }
                    if (l.isEmpty()) FetchModelsResult(false, "接口没有返回模型。可以手动添加模型名称", l, ConnResult(false, "接口没有返回模型", r.code, url, ChannelTestErrorType.unknown, ms()))
                    else FetchModelsResult(true, "成功获取 " + l.size + " 个模型", l, ConnResult(true, "成功获取 " + l.size + " 个模型", r.code, url, null, ms()))
                }
            }
} catch (e: CancellationException) { throw e } catch (e: Exception) { val n = ConnTest.network(e).copy(target = url, latencyMs = ms()); FetchModelsResult(false, n.errorLabel + "：" + n.message, emptyList(), n) }
    }

    suspend fun fetchList(baseUrl: String, apiKey: String, client: OkHttpClient = ConnTest.defaultClient): Pair<List<Pair<String, String?>>, String?> {
        if (baseUrl.isBlank()) return emptyList<Pair<String, String?>>() to "还没有填写接口地址"
        val r = fetchModels(baseUrl, apiKey, "custom", client); return r.models to (if (r.success) null else r.message)
    }
}
