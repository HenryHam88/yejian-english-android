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
            mapOf(Capability.TEXT to "chat/completions", Capability.VISION to "chat/completions", Capability.OCR to "", Capability.WEB to "chat/completions"),
            mapOf(Capability.TEXT to "deepseek-chat", Capability.VISION to "deepseek-chat", Capability.WEB to "deepseek-chat")),
        ServicePreset("ds-relay", "DeepSeek 双端口中转站", "文本走 8443，其它能力走 9443，路径前缀 /proxy/v1", "https://relay.example.com:8443/proxy/v1",
            mapOf(Capability.TEXT to "chat/completions", Capability.VISION to "chat/completions", Capability.OCR to "", Capability.IMAGE to "images/generations", Capability.WEB to "tools/search"),
            mapOf(Capability.TEXT to "deepseek-chat")),
        ServicePreset("openai", "OpenAI 兼容", "任意 /v1 兼容服务", "https://api.openai.com/v1",
            mapOf(Capability.TEXT to "chat/completions", Capability.VISION to "chat/completions", Capability.IMAGE to "images/generations", Capability.WEB to "chat/completions"), emptyMap()),
        ServicePreset("custom", "自定义", "自己填写地址、端口与前缀", "https://", emptyMap(), emptyMap()),
    )
    /** 套用预设：双端口中转站给非文本能力自动换到 9443。 */
    fun apply(p: ServicePreset, c: ServiceConfig): ServiceConfig {
        val base = if (p.id == "ds-relay" && c.capability != Capability.TEXT) p.baseUrl.replace(":8443", ":9443") else p.baseUrl
        return c.copy(baseUrl = base, path = p.paths[c.capability] ?: c.path, model = p.models[c.capability] ?: c.model, mode = EndpointMode.BASE_PLUS_PATH)
    }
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
}
