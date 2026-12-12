package app.yejian.english.ai.config

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** 预设模板（参考 ai-flashcards「添加服务商」与 HAM 渠道预设）：点一下即填好地址与路径，只需填密钥、拉取模型。 */
data class ServicePreset(val id: String, val zh: String, val note: String, val baseUrl: String, val paths: Map<Capability, String>, val models: Map<Capability, String>)

object ServicePresets {
    val all = listOf(
        ServicePreset("deepseek", "DeepSeek 官方", "https://api.deepseek.com", "https://api.deepseek.com",
            mapOf(Capability.TEXT to "chat/completions", Capability.VISION to "chat/completions", Capability.OCR to "v1/tools/ocr", Capability.WEB to "chat/completions"),
            mapOf(Capability.TEXT to "deepseek-flash", Capability.VISION to "deepseek-flash", Capability.WEB to "deepseek-flash")),
        ServicePreset("openai", "OpenAI 兼容", "任意 /v1 兼容服务", "https://api.openai.com/v1",
            mapOf(Capability.TEXT to "chat/completions", Capability.VISION to "chat/completions", Capability.IMAGE to "images/generations", Capability.WEB to "chat/completions"), emptyMap()),
        ServicePreset("custom", "自定义服务", "自由填写地址、端口、路径前缀或完整接口地址", "https://", emptyMap(), emptyMap()),
    )
    fun apply(p: ServicePreset, c: ServiceConfig): ServiceConfig =
        c.copy(baseUrl = p.baseUrl, path = p.paths[c.capability] ?: c.path, model = p.models[c.capability] ?: c.model, mode = EndpointMode.BASE_PLUS_PATH)
}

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
            else -> null } }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
    sealed interface Result { data class Ok(val models: List<String>) : Result; data class Fail(val kind: FailureKind?, val message: String) : Result }
    suspend fun fetch(c: ServiceConfig, vault: CredentialVault, client: OkHttpClient = OkHttpClient()): Result = withContext(Dispatchers.IO) {
        val secret = when (val chk = vault.checkFor(c)) { is CredentialCheck.Ok -> chk.secret; is CredentialCheck.NeedsRebind -> return@withContext Result.Fail(null, "主机或端口变了，请重新输入密钥"); CredentialCheck.Missing -> return@withContext Result.Fail(null, "还没有填写密钥") }
        val url = runCatching { modelsUrl(c) }.getOrElse { return@withContext Result.Fail(null, it.message ?: "地址无效") }
        runCatching { client.newCall(Request.Builder().url(url).header("Authorization", "Bearer " + secret).get().build()).execute().use { r ->
            val body = r.body.string()
            if (!r.isSuccessful) return@use Result.Fail(FailureClassifier.fromHttp(r.code, r.header("Content-Type"), body), "HTTP " + r.code + "，可以手动输入模型名")
            val list = parse(body); if (list.isEmpty()) Result.Fail(FailureKind.STRUCTURE, "没有读到模型，可以手动输入") else Result.Ok(list) } }
            .getOrElse { e -> val k = FailureClassifier.fromException(e); Result.Fail(k, k.zh) }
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
            else -> null } }.filter { it.first.isNotEmpty() && seen.add(it.first) }
    }
    /** 失败时返回 Fail，文字提示可以手动添加。 */
    suspend fun fetchList(baseUrl: String, apiKey: String, client: OkHttpClient = ConnTest.defaultClient): Pair<List<Pair<String, String?>>, String?> = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) return@withContext emptyList<Pair<String, String?>>() to "还没有填写接口地址"
        runCatching {
            val rb = Request.Builder().url(modelsUrlOf(baseUrl)).get().header("Content-Type", "application/json")
            if (apiKey.isNotBlank()) rb.header("Authorization", "Bearer " + apiKey.trim())
            client.newCall(rb.build()).execute().use { r -> val body = r.body.string()
                if (!r.isSuccessful) emptyList<Pair<String, String?>>() to "拉取失败（" + r.code + "）。可以手动添加模型名称"
                else { val l = parseNamed(body); if (l.isEmpty()) l to "接口没有返回模型。可以手动添加模型名称" else l to null } }
        }.getOrElse { emptyList<Pair<String, String?>>() to "拉取失败。可以手动添加模型名称" }
    }
}
