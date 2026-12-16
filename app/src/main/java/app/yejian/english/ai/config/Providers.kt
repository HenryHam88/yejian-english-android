package app.yejian.english.ai.config

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/*
 * AI 模型配置：与 ai-flashcards（lib/services/providers.dart + settings.dart）同一套结构。
 * 服务商（地址 + 密钥 + 模型列表）→ 每个功能选「服务商 + 模型」→ 思考强度按模型家族给出可选档位，没选过就不发任何思考字段。
 */

/** 内置服务商：一点就填好接口地址。Ollama 可以不填密钥。 */
data class ProviderPreset(val kind: String, val name: String, val baseUrl: String, val keyOptional: Boolean = false) {
    companion object {
        val all = listOf(
            ProviderPreset("deepseek", "DeepSeek", "https://api.deepseek.com"),
            ProviderPreset("qwen", "通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1"),
            ProviderPreset("zhipu", "智谱", "https://open.bigmodel.cn/api/paas/v4"),
            ProviderPreset("kimi", "Kimi", "https://api.moonshot.cn/v1"),
            ProviderPreset("doubao", "豆包", "https://ark.cn-beijing.volces.com/api/v3"),
            ProviderPreset("siliconflow", "硅基流动", "https://api.siliconflow.cn/v1"),
            ProviderPreset("openrouter", "OpenRouter", "https://openrouter.ai/api/v1"),
            ProviderPreset("ollama", "Ollama", "http://127.0.0.1:11434/v1", keyOptional = true),
            ProviderPreset("custom", "自定义", "", keyOptional = true),
        )
        fun of(kind: String) = all.firstOrNull { it.kind == kind } ?: all.last()
    }
}

/** 用户添加的一个服务商（密钥另存在 Keystore 里）。 */
@Serializable
data class AiProvider(
    val id: String,
    val kind: String,
    val name: String,
    val baseUrl: String,
    val models: List<String> = emptyList(),
    /** 给模型起的显示名（模型 ID → 名称）。 */
    val modelNames: Map<String, String> = emptyMap(),
) {
    fun labelOf(modelId: String): String = modelNames[modelId]?.trim()?.takeIf { it.isNotEmpty() } ?: modelId
    val isDeepSeek: Boolean get() = kind == "deepseek" || baseUrl.toHttpUrlOrNull()?.host == "api.deepseek.com"
    val keyRef: String get() = "provider_key_" + id
}

/** 功能用哪个模型。providerId / modelId 为空表示跟随通用文本模型。 */
@Serializable
data class ModelChoice(val providerId: String? = null, val modelId: String? = null) {
    val follow: Boolean get() = providerId.isNullOrEmpty() || modelId.isNullOrEmpty()
}

/** 某一档思考强度：id 发给接口，label 显示给用户。 */
data class ReasoningLevel(val id: String, val label: String)
/** 某个模型实际支持的思考档位；不认识的模型为 null（界面隐藏，请求不加字段）。 */
data class ReasoningSpec(val levels: List<ReasoningLevel>, val defaultId: String, val wire: String)

object Reasoning {
    val off = ReasoningLevel("none", "关闭"); val on = ReasoningLevel("enabled", "开启")
    val low = ReasoningLevel("low", "较低"); val medium = ReasoningLevel("medium", "中等"); val high = ReasoningLevel("high", "较高")
    val xhigh = ReasoningLevel("xhigh", "很高"); val max = ReasoningLevel("max", "最高")
    val shortBudget = ReasoningLevel("budget_short", "较短"); val midBudget = ReasoningLevel("budget_mid", "中等"); val longBudget = ReasoningLevel("budget_long", "较长")
    private fun id(model: String) = model.trim().lowercase().replace('_', '-')

    fun of(kind: String, model: String): ReasoningSpec? {
        val id = id(model); if (id.isEmpty()) return null
        return when (family(kind, id)) {
            // https://api-docs.deepseek.com/guides/thinking_mode/ ：none / low / high / max
            "deepseek" -> ReasoningSpec(listOf(off, low, high, max), "high", "deepseek")
            "qwen4" -> ReasoningSpec(listOf(off, low, high, xhigh), "high", "qwen_effort")
            "qwen38" -> ReasoningSpec(listOf(off, low, medium, xhigh), "xhigh", "qwen_effort")
            "qwen3" -> ReasoningSpec(listOf(off, shortBudget, midBudget, longBudget), "budget_mid", "qwen_budget")
            "glm53" -> ReasoningSpec(listOf(low, high, max), "max", "glm")
            "glm52" -> ReasoningSpec(listOf(off, high, max), "max", "glm")
            "glm46" -> ReasoningSpec(listOf(off, on), "enabled", "glm_toggle")
            "kimi_k3" -> ReasoningSpec(listOf(low, high, max), "max", "kimi_effort")
            "kimi_k26" -> ReasoningSpec(listOf(off, on), "enabled", "kimi_toggle")
            "doubao21" -> ReasoningSpec(listOf(ReasoningLevel("minimal", "关闭"), low, medium, high), "high", "doubao")
            "doubao20" -> ReasoningSpec(listOf(ReasoningLevel("minimal", "关闭"), low, medium, high), "medium", "doubao")
            "openai" -> ReasoningSpec(listOf(ReasoningLevel("minimal", "关闭"), low, medium, high, xhigh), "medium", "openai")
            else -> null
        }
    }

    private fun family(kind: String, id: String): String? {
        if (kind == "deepseek" || id.contains("deepseek-flash") || id.contains("deepseek-v4") || id.contains("deepseek-reasoner")) return "deepseek"
        if (id.contains("qwen4") || id.contains("qwen-max") && id.contains("4")) return "qwen4"
        if (id.contains("qwen3.8") || id.contains("qwen-3.8") || id.contains("qwen3-8")) return "qwen38"
        if (id.contains("qwen3") || id.contains("qwen-3") || id.contains("qwen2.5") && id.contains("think")) return "qwen3"
        if (id.contains("glm-5.3") || id.contains("glm-5-3") || id.contains("glm5.3")) return "glm53"
        if (id.contains("glm-5.2") || id.contains("glm-5-2") || id.contains("glm5.2")) return "glm52"
        if (id.contains("glm-4.7") || id.contains("glm-4-7")) return null
        if (id.contains("glm-4.6") || id.contains("glm-4-6") || id.contains("glm-5.1") || id.contains("glm-5-1") || Regex("glm-5($|[-.])").containsMatchIn(id)) return "glm46"
        if (id.contains("kimi-k3")) return "kimi_k3"
        if (id.contains("kimi-k2.6") || id.contains("kimi-k2-6") || id.contains("kimi-k2.5")) return "kimi_k26"
        if (id.contains("kimi-k2.7")) return null
        if (id.contains("doubao-seed-2-1") || id.contains("doubao-seed-2.1") || id.contains("seed-evolving")) return "doubao21"
        if (id.contains("doubao-seed-2-0") || id.contains("doubao-seed-2.0") || id.contains("seed-character")) return "doubao20"
        if (id.startsWith("gpt-5") || Regex("(^|[-./])o[1-4]($|[-./])").containsMatchIn(id)) return "openai"
        if (kind == "qwen" && id.contains("qwen")) return "qwen3"
        if (kind == "zhipu" && id.contains("glm")) return "glm46"
        if (kind == "kimi" && id.contains("kimi-k2") && !id.contains("k2.7")) return "kimi_k26"
        if (kind == "doubao" && id.contains("doubao")) return "doubao21"
        return null
    }

    /** 把用户选的档位写进请求体。没选过（level 为 null）或模型不认识时，请求保持原样：不加 thinking、不加 reasoning_effort。 */
    fun apply(body: MutableMap<String, JsonElement>, kind: String, model: String, level: String?) {
        val spec = of(kind, model) ?: return
        if (level == null || spec.levels.none { it.id == level }) return
        val enabled = buildJsonObject { put("type", "enabled") }; val disabled = buildJsonObject { put("type", "disabled") }
        when (spec.wire) {
            "deepseek", "glm" -> if (level == "none") body["thinking"] = disabled else { body["thinking"] = enabled; body["reasoning_effort"] = JsonPrimitive(level) }
            "qwen_effort" -> if (level == "none") body["enable_thinking"] = JsonPrimitive(false) else { body["enable_thinking"] = JsonPrimitive(true); body["reasoning_effort"] = JsonPrimitive(level) }
            "qwen_budget" -> if (level == "none") body["enable_thinking"] = JsonPrimitive(false) else { body["enable_thinking"] = JsonPrimitive(true)
                body["thinking_budget"] = JsonPrimitive(when (level) { "budget_short" -> 4096; "budget_long" -> 32768; else -> 16384 }) }
            "glm_toggle", "kimi_toggle" -> body["thinking"] = if (level == "none") disabled else enabled
            "kimi_effort", "doubao", "openai" -> body["reasoning_effort"] = JsonPrimitive(level)
        }
    }

    /** 按接口地址识别内置服务商。 */
    fun kindOfUrl(baseUrl: String): String {
        val host = baseUrl.trim().toHttpUrlOrNull()?.host?.lowercase().orEmpty()
        return when {
            host == "api.deepseek.com" -> "deepseek"
            host.contains("dashscope.aliyuncs.com") -> "qwen"
            host.contains("open.bigmodel.cn") || host.contains("api.z.ai") -> "zhipu"
            host.contains("moonshot.cn") || host.contains("kimi.com") -> "kimi"
            host.contains("volces.com") -> "doubao"
            host.contains("siliconflow.cn") -> "siliconflow"
            host.contains("openrouter.ai") -> "openrouter"
            host == "127.0.0.1" || host == "localhost" -> "ollama"
            else -> "custom"
        }
    }
}

/** 干净的 chat/completions 请求体：只有 model / messages / stream（+ 可选 max_tokens），思考字段只在用户选过档位时按服务商约定加入。 */
object ChatRequest {
    fun url(baseUrl: String): String { val b = baseUrl.trim().trimEnd('/'); return if (b.endsWith("/chat/completions")) b else "$b/chat/completions" }
    fun body(model: String, messages: JsonArray, kind: String = "custom", level: String? = null, maxTokens: Int? = null, limitKey: String = "max_tokens",
             stream: Boolean = false, json: Boolean = false, temperature: Double? = null): JsonObject {
        val m = LinkedHashMap<String, JsonElement>()
        m["model"] = JsonPrimitive(model.trim()); m["messages"] = messages
        temperature?.let { m["temperature"] = JsonPrimitive(it) }
        maxTokens?.let { m[limitKey] = JsonPrimitive(it) }
        m["stream"] = JsonPrimitive(stream)
        if (json) m["response_format"] = buildJsonObject { put("type", "json_object") }
        Reasoning.apply(m, kind, model, level)
        return JsonObject(m)
    }
    fun userText(text: String) = buildJsonArray { addJsonObject { put("role", "user"); put("content", text) } }
    fun userWithImage(text: String, pngBase64: String) = buildJsonArray { addJsonObject { put("role", "user"); putJsonArray("content") {
        addJsonObject { put("type", "text"); put("text", text) }
        addJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", "data:image/png;base64,$pngBase64") } } } } }
}

/** 本 App 的功能：通用文本是主模型（不能为空）；视觉 / 翻译批改 / 联网可以跟随它。OCR 单独用 DeepSeek OCR。 */
enum class AiUse(val cap: Capability, val title: String, val intro: String, val canFollow: Boolean) {
    TEXT(Capability.TEXT, "通用文本", "点词补义、制卡、出题。", false),
    /** 「翻译」页批改你的初译 / 改译。默认跟随通用文本；旧版保存的配置里没有这一项 → 跟随通用文本。 */
    TRANSLATE_CHECK(Capability.TEXT, "翻译批改", "批改你在「翻译」页写的初译和改译，标出误译、漏译的位置（不直接给答案）。默认跟随通用文本模型。", true),
    VISION(Capability.VISION, "视觉理解", "看图、版面理解。默认跟随通用文本模型（需要模型能看图）。", true),
    WEB(Capability.WEB, "联网", "需要上网查资料时用的模型（例如 deepseek-flash 或服务商提供的联网模型）。默认跟随通用文本模型。", true),
    IMAGE(Capability.IMAGE, "生图", "生成配图（images/generations）。需要单独选一个生图模型。", false),
    /** 「语音」：AI 朗读发音。单独选服务商和模型；没配置时用手机系统的发音。 */
    TTS(Capability.TTS, "语音", "朗读单词、例句和文章（AI 语音合成）。需要单独选一个语音模型；没配置时用手机系统的发音。", false);
    companion object {
        /** 设置页里能单独选模型的用途。联网用「搜索服务」配置，不再有单独的联网模型；旧版保存的联网模型选择仍能读取、不报错。 */
        val visible: List<AiUse> = entries.filter { it != WEB }
    }
}

/** 某个功能实际用的接口。 */
data class ResolvedModel(val providerId: String?, val kind: String, val baseUrl: String, val model: String, val level: String?, val follow: Boolean)

/** OCR：DeepSeek OCR（官方 /v1/tools/ocr）。密钥留空时用 DeepSeek 服务商的密钥。 */
@Serializable
data class OcrSettings(val baseUrl: String = "https://api.deepseek.com/v1", val ownKey: Boolean = false,
                       val kimiBaseUrl: String = "https://api.moonshot.cn/v1", val kimiOwnKey: Boolean = false)

/** 文档解析方式（与 ai-flashcards 的 OcrProvider 一致）。 */
enum class OcrProvider(val zh: String, val formats: String, val word: Boolean) {
    deepseek("DeepSeek OCR", "PDF、Word、图片（扫描版也能识别）", true),
    kimi("Kimi 文件解析", "PDF、Word", true),
    local("本地提取文字层（免费）", "仅 PDF 文字层（不支持扫描版与 Word）", false);
}
object OcrModes { const val TEXT = "text_recognition"; const val RICH = "rich_layout_recognition" }

/** 全部 AI 配置（持久化为一个 JSON）。与 ai-flashcards 的 providers / assignments / reasoning 对应。 */
@Serializable
data class AiBookData(
    val providers: List<AiProvider> = emptyList(),
    val assignments: Map<String, ModelChoice> = emptyMap(),
    val reasoning: Map<String, String> = emptyMap(),
    val ocr: OcrSettings = OcrSettings(),
    /** AI 联网搜索总开关（默认开）与模式：deep 深度搜索 / normal 普通搜索。 */
    val webSearch: Boolean = true,
    val webMode: String = "deep",
    val ocrProvider: String = "deepseek",
    val ocrModes: List<String> = listOf(OcrModes.TEXT),
    val ocrBatchPages: Int = 30,
    /** 搜索服务链（ham 同款，按顺序，失败自动换下一个）。密钥存在 Keystore：search_key_<id>。 */
    val searchServices: List<app.yejian.english.ai.web.SearchService> = app.yejian.english.ai.web.SearchService.defaults,
    /** 每个模型独立的并发数（键：服务商 id|模型 id；1–1000，没设过用默认 5）。 */
    val concurrency: Map<String, Int> = emptyMap(),
    /** 文档解析 / OCR 的并发数（1–1000）。 */
    val ocrConcurrency: Int = app.yejian.english.ai.Concurrency.DEFAULT,
)

class AiBook(var data: AiBookData = AiBookData()) {
    val providers get() = data.providers
    fun providerById(id: String?) = providers.firstOrNull { it.id == id }
    fun upsertProvider(p: AiProvider) { data = data.copy(providers = if (providers.any { it.id == p.id }) providers.map { if (it.id == p.id) p else it } else providers + p) }

    fun addPreset(preset: ProviderPreset, name: String? = null, baseUrl: String? = null, now: Long = System.currentTimeMillis()): AiProvider {
        val p = AiProvider("p_" + preset.kind + "_" + now.toString(36), preset.kind, name?.trim()?.takeIf { it.isNotEmpty() } ?: preset.name, baseUrl ?: preset.baseUrl,
            if (preset.kind == "deepseek") listOf("deepseek-flash", "deepseek-v4-pro") else emptyList())
        upsertProvider(p)
        if (assignment(AiUse.TEXT).follow && p.models.isNotEmpty()) setAssignment(AiUse.TEXT, ModelChoice(p.id, p.models.first()))
        return p
    }
    fun renameProvider(id: String, name: String) { providerById(id)?.let { if (name.isNotBlank()) upsertProvider(it.copy(name = name.trim())) } }
    fun setBaseUrl(id: String, url: String) { providerById(id)?.let { p -> val u = url.trim(); upsertProvider(p.copy(baseUrl = u, kind = if (p.kind == "custom" || p.kind != Reasoning.kindOfUrl(u) && ProviderPreset.of(p.kind).baseUrl != u) Reasoning.kindOfUrl(u) else p.kind)) } }

    /** 拉取结果：接口返回的全部模型替换列表；起过的昵称保留。 */
    fun applyFetched(id: String, list: List<Pair<String, String?>>) { val p = providerById(id) ?: return
        val ids = list.map { it.first }.distinct()
        val names = p.modelNames.filterKeys { it in ids }.toMutableMap()
        list.forEach { (m, n) -> if (!n.isNullOrBlank() && n != m && m !in names) names[m] = n }
        upsertProvider(p.copy(models = ids, modelNames = names)) }
    fun addModel(id: String, model: String, nick: String = "") { val p = providerById(id) ?: return; val m = model.trim(); if (m.isEmpty()) return
        val names = p.modelNames.toMutableMap(); if (nick.isBlank() || nick.trim() == m) names.remove(m) else names[m] = nick.trim()
        upsertProvider(p.copy(models = if (m in p.models) p.models else p.models + m, modelNames = names)) }

    fun removeModel(providerId: String, modelId: String) {
        val p = providerById(providerId) ?: return
        val np = p.copy(models = p.models - modelId, modelNames = p.modelNames - modelId); upsertProvider(np)
        AiUse.entries.forEach { u -> val c = assignment(u); if (c.providerId == providerId && c.modelId == modelId)
            setAssignment(u, if (u == AiUse.TEXT && np.models.isNotEmpty()) ModelChoice(providerId, np.models.first()) else ModelChoice()) }
    }
    fun removeProvider(id: String) {
        data = data.copy(providers = providers.filter { it.id != id })
        AiUse.entries.forEach { u -> if (assignment(u).providerId == id) {
            val next = providers.firstOrNull { it.models.isNotEmpty() }
            setAssignment(u, if (u == AiUse.TEXT && next != null) ModelChoice(next.id, next.models.first()) else ModelChoice()) } }
    }

    fun assignment(u: AiUse): ModelChoice = data.assignments[u.name] ?: if (u == AiUse.TEXT) providers.firstOrNull { it.models.isNotEmpty() }?.let { ModelChoice(it.id, it.models.first()) } ?: ModelChoice() else ModelChoice()
    fun setAssignment(u: AiUse, c: ModelChoice) { data = data.copy(assignments = if (c.follow && u.canFollow) data.assignments - u.name else data.assignments + (u.name to c)) }

    private fun rKey(u: AiUse, providerId: String, model: String) = u.name + "|" + providerId + "|" + model
    fun reasoningOf(u: AiUse): String? { val r = resolved(u); val pid = r.providerId ?: return null
        val src = if (r.follow) AiUse.TEXT else u; return data.reasoning[rKey(src, pid, r.model)] }
    fun setReasoning(u: AiUse, providerId: String, model: String, level: String?) {
        val k = rKey(u, providerId, model); data = data.copy(reasoning = if (level.isNullOrEmpty()) data.reasoning - k else data.reasoning + (k to level)) }

    fun resolved(u: AiUse): ResolvedModel {
        var c = assignment(u); val follow = c.follow && u.canFollow
        if (follow) c = assignment(AiUse.TEXT)
        val p = providerById(c.providerId)
        val model = c.modelId?.takeIf { it.isNotEmpty() } ?: p?.models?.firstOrNull().orEmpty()
        val src = if (follow) AiUse.TEXT else u
        val level = p?.let { data.reasoning[rKey(src, it.id, model)] }
        return ResolvedModel(p?.id, p?.kind ?: "custom", p?.baseUrl.orEmpty(), if (p == null) "" else model, level, follow)
    }

    /** DeepSeek OCR 用哪份密钥：单独填了用自己的，否则用默认（通用文本）模型所在服务商的密钥。 */
    fun ocrKeyRef(): String? = if (data.ocr.ownKey) "ocr_key" else (providerById(assignment(AiUse.TEXT).providerId) ?: providers.firstOrNull { it.isDeepSeek })?.keyRef
    fun kimiKeyRef(): String? = if (data.ocr.kimiOwnKey) "kimi_key" else providers.firstOrNull { it.kind == "kimi" || it.baseUrl.contains("moonshot") }?.keyRef
    val ocrProvider: OcrProvider get() = runCatching { OcrProvider.valueOf(data.ocrProvider) }.getOrDefault(OcrProvider.deepseek)
    val ocrModes: List<String> get() = listOf(OcrModes.TEXT, OcrModes.RICH).filter { it in data.ocrModes }.ifEmpty { listOf(OcrModes.TEXT) }
    val webMode: String get() = if (data.webMode == "normal") "normal" else "deep"
    fun setWebSearch(on: Boolean) { data = data.copy(webSearch = on) }
    fun setWebMode(m: String) { data = data.copy(webMode = if (m == "normal") "normal" else "deep") }
    fun setOcrProvider(p: OcrProvider) { data = data.copy(ocrProvider = p.name) }
    /** 至少保留一种模式；返回是否生效。 */
    fun setOcrMode(mode: String, on: Boolean): Boolean { val l = ocrModes.toMutableList(); if (on) { if (mode !in l) l += mode } else l.remove(mode)
        if (l.isEmpty()) return false; data = data.copy(ocrModes = listOf(OcrModes.TEXT, OcrModes.RICH).filter { it in l }); return true }
    fun concurrencyOf(providerId: String?, modelId: String): Int = data.concurrency[app.yejian.english.ai.Concurrency.key(providerId.orEmpty(), modelId)]?.let(app.yejian.english.ai.Concurrency::clamp) ?: app.yejian.english.ai.Concurrency.DEFAULT
    fun setConcurrency(providerId: String, modelId: String, n: Int) { data = data.copy(concurrency = data.concurrency + (app.yejian.english.ai.Concurrency.key(providerId, modelId) to app.yejian.english.ai.Concurrency.clamp(n))) }
    /** 某个用途实际用的模型的并发数（跟随通用文本时用通用文本模型的）。 */
    fun concurrencyFor(u: AiUse): Int { val r = resolved(u); return concurrencyOf(r.providerId, r.model) }
    val ocrConcurrency: Int get() = app.yejian.english.ai.Concurrency.clamp(data.ocrConcurrency)
    fun setOcrConcurrency(n: Int) { data = data.copy(ocrConcurrency = app.yejian.english.ai.Concurrency.clamp(n)) }
    fun setOcrBatchPages(n: Int) { data = data.copy(ocrBatchPages = n.coerceIn(10, 200)) }

    /** 兼容旧代码：为每个功能生成一个 ServiceConfig（只用于展示与 OCR 解析）。 */
    fun toServiceConfigs(): List<ServiceConfig> {
        val out = AiUse.entries.mapNotNull { u -> val r = resolved(u); if (r.providerId == null || r.model.isEmpty()) null else
            ServiceConfig("use-" + u.name.lowercase(), u.cap, providerById(r.providerId)!!.name, r.baseUrl,
                if (u == AiUse.IMAGE) "images/generations" else if (r.baseUrl.trimEnd('/').endsWith("/chat/completions")) "" else "chat/completions",
                model = r.model, credentialRef = providerById(r.providerId)!!.keyRef, allowInsecureLoopback = true) }
        val ocr = ocrKeyRef()?.let { ref -> ServiceConfig("use-ocr", Capability.OCR, "DeepSeek OCR", data.ocr.baseUrl, "", credentialRef = ref) }
        return out + listOfNotNull(ocr)
    }

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun decode(s: String?): AiBook = AiBook(s?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(AiBookData.serializer(), it) }.getOrNull() } ?: AiBookData())
        fun encode(b: AiBook): String = json.encodeToString(AiBookData.serializer(), b.data)

        /** 旧版「五能力配置」迁移：同一地址合并为一个服务商，模型进列表，功能指向它。返回（新配置，旧密钥引用 → 新服务商密钥引用）。 */
        fun migrate(old: List<ServiceConfig>): Pair<AiBook, Map<String, String>> {
            val b = AiBook(); val keyMap = LinkedHashMap<String, String>()
            fun root(c: ServiceConfig): String { var u = c.baseUrl.trim().trimEnd('/'); listOf("/chat/completions", "/images/generations", "/tools/search", "/tools/ocr").forEach { u = u.removeSuffix(it) }; return u }
            old.filter { it.capability != Capability.OCR && it.baseUrl.isNotBlank() }.forEachIndexed { i, c ->
                val r = root(c)
                val p = b.providers.firstOrNull { it.baseUrl == r } ?: AiProvider("p_m" + i, Reasoning.kindOfUrl(r), ProviderPreset.of(Reasoning.kindOfUrl(r)).name.let { if (it == "自定义") c.name else it }, r).also { b.upsertProvider(it) }
                val models = (p.models + c.addedModels + listOfNotNull(c.model.takeIf { it.isNotBlank() })).distinct()
                b.upsertProvider(p.copy(models = models))
                c.credentialRef?.let { if (!keyMap.containsKey(it)) keyMap[it] = p.keyRef }
                val u = AiUse.entries.firstOrNull { it.cap == c.capability }
                if (u != null && c.model.isNotBlank() && b.data.assignments[u.name] == null) b.setAssignment(u, ModelChoice(p.id, c.model))
            }
            old.firstOrNull { it.capability == Capability.OCR }?.let { o -> b.data = b.data.copy(ocr = OcrSettings(if (o.baseUrl.isBlank()) "https://api.deepseek.com" else root(o).removeSuffix("/v1"), ownKey = o.credentialRef != null))
                o.credentialRef?.let { keyMap[it + "#ocr"] = "ocr_key" } }
            return b to keyMap
        }
    }
}

/** 并发设置的偏好 / 备份格式：每行「服务商 id|模型 id=并发数」，读回时夹到 1–1000。 */
object ConcurrencyKv {
    fun encode(m: Map<String, Int>): String = m.entries.joinToString("\n") { it.key + "=" + it.value }
    fun decode(s: String): Map<String, Int> = s.lines().mapNotNull { line -> val i = line.lastIndexOf('='); if (i <= 0) null else line.substring(i + 1).trim().toIntOrNull()?.let { line.substring(0, i) to app.yejian.english.ai.Concurrency.clamp(it) } }.toMap()
}
