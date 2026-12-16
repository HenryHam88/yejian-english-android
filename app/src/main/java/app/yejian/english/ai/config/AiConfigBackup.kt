package app.yejian.english.ai.config

import app.yejian.english.ai.web.SearchKind
import app.yejian.english.ai.web.SearchService
import kotlinx.serialization.json.*
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * AI 配置备份（设置 → 数据 → 配置备份）：导出 / 导入全部 AI 配置。照 ham 的 ai-config-backup 实现：
 * - 文件格式与 ham 相同：{ format, schemaVersion, appVersion, platform, createdAt, keys: { mode, count, kdf, cipher, iv, tag, data }, config }；
 * - 配置里的 Key 一律换成占位符 yejian-secret:<id>；明文 Key 只在 keys.data 的密文里
 *   （AES-256-GCM，密钥 = PBKDF2-SHA256(密码, 16 字节随机盐, 600000 次)，密码至少 6 位）；
 * - 「不导出 API Key」时占位符为 yejian-secret:omitted，导入时沿用本机已有的 Key（没有则留空）；
 * - 导入：先预览，再选「合并」或「全部替换」；所有计算（含解密）在写入前完成，出错时现有配置不变；
 * - 也认 ham 导出的备份（format = ham-ai-config）：渠道 → 服务商，默认 / 视觉 / 翻译 / 生图模型 → 对应功能，搜索服务 → 搜索服务；不支持的部分跳过并在预览里说明。
 * 不含学习数据（文章、生词、卡片、游戏记录等）。纯 Kotlin，可在 JVM 上单测。
 */
object AiConfigBackup {
    const val FORMAT = "yejian-ai-config"
    const val HAM_FORMAT = "ham-ai-config"
    const val SCHEMA_VERSION = 1
    const val KDF_ITERATIONS = 600_000
    const val MIN_PASSWORD = 6
    const val SECRET_PREFIX = "yejian-secret:"
    const val OMITTED = SECRET_PREFIX + "omitted"
    private const val HAM_PREFIX = "ham-secret:"
    private const val HAM_OMITTED = HAM_PREFIX + "omitted"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val rnd = SecureRandom()

    class BackupError(val code: String, message: String) : Exception(message)

    /** 本机当前的全部 AI 配置：配置本体 + 提示词（PromptCenter.export 的行）+ Key（引用 → 明文，只在内存）。 */
    data class Snapshot(val book: AiBookData, val prompts: List<String>, val secrets: Map<String, String>)

    // ───────────── 加解密（与 ham 相同：PBKDF2-SHA256 + AES-256-GCM，tag 单独存） ─────────────
    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
    private fun unb64(s: String) = Base64.getDecoder().decode(s)
    private fun derive(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val k = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, iterations, 256)).encoded
        return SecretKeySpec(k, "AES")
    }
    /** secrets：id → 明文。写成 ham 的 { id: { v, p } }。 */
    fun encryptSecrets(secrets: Map<String, String>, password: String, iterations: Int = KDF_ITERATIONS): JsonObject {
        val salt = ByteArray(16).also { rnd.nextBytes(it) }; val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val plain = buildJsonObject { secrets.forEach { (id, v) -> putJsonObject(id) { put("v", v); put("p", "") } } }.toString()
        val out = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, derive(password, salt, iterations), GCMParameterSpec(128, iv)) }.doFinal(plain.toByteArray())
        val data = out.copyOfRange(0, out.size - 16); val tag = out.copyOfRange(out.size - 16, out.size)
        return buildJsonObject {
            put("mode", "encrypted"); put("count", secrets.size)
            putJsonObject("kdf") { put("name", "pbkdf2-sha256"); put("iterations", iterations); put("salt", b64(salt)) }
            put("cipher", "aes-256-gcm"); put("iv", b64(iv)); put("tag", b64(tag)); put("data", b64(data))
        }
    }
    fun decryptSecrets(keys: JsonObject, password: String): Map<String, String> {
        if (keys.str("mode") != "encrypted") return emptyMap()
        if (password.isEmpty()) throw BackupError("password_required", "这个备份里的 API Key 已加密，请输入导出时设置的密码")
        val kdf = keys["kdf"] as? JsonObject
        val iv = keys.str("iv"); val tag = keys.str("tag"); val data = keys.str("data")
        if (kdf == null || kdf.str("name") != "pbkdf2-sha256" || iv == null || tag == null || data == null) throw BackupError("corrupt", "备份文件里的 Key 数据不完整，文件可能已损坏")
        val text = try {
            val it = kdf["iterations"]?.jsonPrimitive?.intOrNull ?: KDF_ITERATIONS
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, derive(password, unb64(kdf.str("salt") ?: ""), it), GCMParameterSpec(128, unb64(iv))) }
            String(c.doFinal(unb64(data) + unb64(tag)))
        } catch (e: Exception) { throw BackupError("wrong_password", "密码不正确，无法解开备份里的 API Key（现有配置没有任何改动）") }
        return try { (Json.parseToJsonElement(text) as JsonObject).mapNotNull { (k, v) -> (v as? JsonObject)?.str("v")?.let { k to it } }.toMap() }
        catch (e: Exception) { throw BackupError("corrupt", "备份文件里的 Key 数据已损坏") }
    }

    // ───────────── 导出 ─────────────
    data class Section(val key: String, val label: String, val detail: String? = null)
    data class Summary(val sections: List<Section>, val providers: Int, val keys: Int)
    data class Built(val text: String, val keyCount: Int, val sections: List<Section>)

    private fun sectionsOf(b: AiBookData, prompts: List<String>): List<Section> = listOf(
        Section("providers", "模型服务商与 Key", b.providers.size.toString() + " 个服务商"),
        Section("uses", "各功能用的模型（通用文本 / 翻译批改 / 视觉理解 / 生图 / 语音）与思考强度"),
        Section("concurrency", "每个模型的并发数"),
        Section("web", "联网搜索", b.searchServices.size.toString() + " 个搜索服务"),
        Section("ocr", "文档解析 / OCR"),
    ) + (if (prompts.isNotEmpty()) listOf(Section("prompts", "提示词", prompts.count { !it.startsWith("active:") }.toString() + " 个自定义版本")) else emptyList())

    fun summary(s: Snapshot): Summary = Summary(sectionsOf(s.book, s.prompts), s.book.providers.size, s.secrets.count { it.value.isNotBlank() })

    /** password = null：不导出 API Key。 */
    fun build(s: Snapshot, password: String?, appVersion: String, now: java.time.Instant = java.time.Instant.now(), iterations: Int = KDF_ITERATIONS): Built {
        val include = password != null
        if (include && password!!.length < MIN_PASSWORD) throw BackupError("password_too_short", "密码至少 " + MIN_PASSWORD + " 位")
        val secrets = LinkedHashMap<String, String>(); val refs = LinkedHashMap<String, String>()
        s.secrets.filter { it.value.isNotBlank() }.toSortedMap().forEach { (ref, v) ->
            if (include) { val id = "s" + (secrets.size + 1); secrets[id] = v; refs[ref] = SECRET_PREFIX + id } else refs[ref] = OMITTED }
        val keys = if (include && secrets.isNotEmpty()) encryptSecrets(secrets, password!!, iterations)
            else buildJsonObject { put("mode", if (include) "encrypted" else "omitted"); put("count", 0) }
        val doc = buildJsonObject {
            put("format", FORMAT); put("schemaVersion", SCHEMA_VERSION); put("appVersion", appVersion); put("platform", "android"); put("createdAt", now.toString())
            put("keys", keys)
            putJsonObject("config") {
                put("ai-book", json.encodeToJsonElement(AiBookData.serializer(), s.book))
                putJsonObject("prompts") { putJsonArray("lines") { s.prompts.forEach { add(it) } } }
                putJsonObject("keys") { refs.forEach { (k, v) -> put(k, v) } }
            }
        }
        return Built(json.encodeToString(JsonObject.serializer(), doc), secrets.size, sectionsOf(s.book, s.prompts))
    }

    // ───────────── 读取 ─────────────
    /** 解析后的导入内容。null 的部分表示备份里没有（导入时保持本机不变）。keys：引用 → 密文 id（或 OMITTED）。 */
    data class Plan(
        val kind: String, val appVersion: String, val platform: String, val createdAt: String,
        val keysBlock: JsonObject, val keyCount: Int,
        val providers: List<AiProvider>?, val assignments: Map<String, ModelChoice>?, val reasoning: Map<String, String>?,
        val concurrency: Map<String, Int>?, val searchServices: List<SearchService>?, val scalars: AiBookData?,
        val prompts: List<String>?, val keys: Map<String, String>, val notes: List<String> = emptyList(),
    ) { val needsPassword: Boolean get() = keysBlock.str("mode") == "encrypted" && keyCount > 0 }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
    private fun JsonObject.arr(k: String): List<JsonObject> = (this[k] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    fun parse(text: String): Plan {
        val t = text.removePrefix("\uFEFF").trim()
        if (t.isEmpty()) throw BackupError("empty", "文件是空的，不是有效的 AI 配置备份")
        val raw = try { Json.parseToJsonElement(t) } catch (e: Exception) { throw BackupError("not_json", "文件已损坏或不是 JSON 格式，无法读取") }
        val d = raw as? JsonObject ?: throw BackupError("bad_format", "这不是 AI 配置备份文件")
        val fmt = d.str("format")
        if (fmt != FORMAT && fmt != HAM_FORMAT) throw BackupError("bad_format", "这不是 AI 配置备份文件（格式标识不匹配）")
        val sv = (d["schemaVersion"] as? JsonPrimitive)?.intOrNull
        if (sv == null || sv < 1) throw BackupError("corrupt", "备份文件缺少格式版本，文件可能已损坏")
        if (sv > SCHEMA_VERSION) throw BackupError("unsupported_version", "这个备份来自更新的版本（格式版本 " + sv + "），当前版本只支持到 " + SCHEMA_VERSION + "，请先升级再导入")
        val config = d.obj("config") ?: throw BackupError("corrupt", "备份文件缺少配置内容，文件可能已损坏")
        val keys = d.obj("keys")
        if (keys == null || (keys.str("mode") != "encrypted" && keys.str("mode") != "omitted")) throw BackupError("corrupt", "备份文件的 Key 信息不完整，文件可能已损坏")
        val count = if (keys.str("mode") == "encrypted") (keys["count"] as? JsonPrimitive)?.intOrNull ?: 0 else 0
        val meta = arrayOf(d.str("appVersion").orEmpty(), d.str("platform").orEmpty(), d.str("createdAt").orEmpty())
        return if (fmt == FORMAT) parseOwn(config, keys, count, meta) else parseHam(config, keys, count, meta)
    }

    private fun parseOwn(config: JsonObject, keys: JsonObject, count: Int, m: Array<String>): Plan {
        val book = config["ai-book"]?.let { runCatching { json.decodeFromJsonElement(AiBookData.serializer(), it) }.getOrElse { throw BackupError("corrupt", "备份文件里的「AI 配置」不是有效的配置") } }
        val prompts = config.obj("prompts")?.let { (it["lines"] as? JsonArray)?.mapNotNull { e -> (e as? JsonPrimitive)?.content } }
        val refs = config.obj("keys")?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.takeIf { it.startsWith(SECRET_PREFIX) }?.let { k to (if (it == OMITTED) OMITTED else it.removePrefix(SECRET_PREFIX)) } }?.toMap().orEmpty()
        return Plan("own", m[0], m[1], m[2], keys, count, book?.providers, book?.assignments, book?.reasoning, book?.concurrency, book?.searchServices, book, prompts, refs)
    }

    /** ham 的渠道类型里，这个 App 能直接用的（OpenAI 兼容接口）。 */
    private val HAM_TEXT_OK = setOf("openai", "openai-responses", "deepseek", "kimi-api", "zhipu", "doubao-api", "qwen", "minimax", "xiaomi", "siliconflow", "openrouter", "ollama", "custom")
    private val HAM_IMAGE_OK = setOf("openai", "siliconflow", "zhipu", "ark", "custom")
    private fun hamId(id: String) = "p_ham_" + id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(40)
    private fun secretRef(v: String?): String? = when { v == null -> null; v == HAM_OMITTED -> OMITTED; v.startsWith(HAM_PREFIX) -> v.removePrefix(HAM_PREFIX); else -> null }

    private fun parseHam(config: JsonObject, keys: JsonObject, count: Int, m: Array<String>): Plan {
        val notes = ArrayList<String>(); val providers = ArrayList<AiProvider>(); val refs = LinkedHashMap<String, String>()
        val idMap = HashMap<String, String>()
        fun addChannel(c: JsonObject, image: Boolean, reuseKey: (String) -> String?) {
            val name = c.str("name")?.trim().orEmpty().ifEmpty { "未命名渠道" }; val prov = c.str("provider").orEmpty(); val hid = c.str("id") ?: return
            val ok = if (image) prov in HAM_IMAGE_OK else prov in HAM_TEXT_OK
            if (!ok) { notes += "「" + name + "」（" + prov + " 接口）：本 App 只支持 OpenAI 兼容接口，已跳过"; return }
            val base = c.str("baseUrl").orEmpty().trim()
            if (base.isEmpty()) { notes += "「" + name + "」没有接口地址，已跳过"; return }
            val ms = c.arr("models").filter { (it["enabled"] as? JsonPrimitive)?.booleanOrNull != false }
            val models = (ms.mapNotNull { it.str("id")?.trim()?.takeIf { s -> s.isNotEmpty() } } + listOfNotNull(c.str("model")?.trim()?.takeIf { it.isNotEmpty() })).distinct()
            val names = ms.mapNotNull { x -> val id = x.str("id") ?: return@mapNotNull null; val n = x.str("name")?.trim(); if (n.isNullOrEmpty() || n == id) null else id to n }.toMap()
            val kind = Reasoning.kindOfUrl(base)
            val p = AiProvider(hamId(hid), kind, name, base, models, names)
            providers += p; idMap[hid] = p.id
            val ref = secretRef(c.str("apiKey")) ?: c.str("reuseChannelId")?.let(reuseKey)
            if (ref != null) refs[p.keyRef] = ref
        }
        val chFile = config.obj("channels.json")
        chFile?.arr("channels")?.forEach { addChannel(it, false) { null } }
        val textRefs = HashMap(refs)
        val web = config.obj("web-services.json")
        web?.obj("image")?.arr("channels")?.forEach { c -> addChannel(c, true) { reuse -> idMap[reuse]?.let { textRefs["provider_key_" + it] } } }
        // 各功能用的模型
        val asg = LinkedHashMap<String, ModelChoice>()
        fun pick(o: JsonObject?, ch: String = "channelId", mo: String = "modelId"): ModelChoice? { o ?: return null
            val pid = o.str(ch)?.let { idMap[it] } ?: return null; val mid = o.str(mo)?.takeIf { it.isNotBlank() } ?: return null
            return ModelChoice(pid, mid) }
        val st = config.obj("settings.json")
        (pick(st, "agentChannelId", "agentModelId") ?: pick(config.obj("@renderer")?.obj("selectedModel")))?.let { asg[AiUse.TEXT.name] = it }
        st?.obj("visionRelay")?.takeIf { (it["enabled"] as? JsonPrimitive)?.booleanOrNull != false }?.let { pick(it) }?.let { asg[AiUse.VISION.name] = it }
        pick(st?.obj("englishLearning"))?.let { asg[AiUse.TRANSLATE_CHECK.name] = it }
        pick(web?.obj("image")?.obj("defaultModel"))?.let { asg[AiUse.IMAGE.name] = it }
        // 搜索服务
        val search = web?.obj("search")?.arr("services")?.mapNotNull { s ->
            val kind = s.str("kind").orEmpty(); val k = SearchKind.entries.firstOrNull { it.name == kind }
            if (k == null) { notes += "搜索服务「" + (s.str("name") ?: kind) + "」类型不支持，已跳过"; return@mapNotNull null }
            if (k == SearchKind.model || k == SearchKind.custom) { notes += "搜索服务「" + (s.str("name") ?: k.label) + "」（" + k.label + "）格式不同，已跳过"; return@mapNotNull null }
            val id = s.str("id") ?: kind
            secretRef(s.str("key"))?.let { refs["search_key_" + id] = it }
            SearchService(id, kind, (s["enabled"] as? JsonPrimitive)?.booleanOrNull != false, s.str("baseUrl").orEmpty(), s.str("cx").orEmpty(), s.str("name").orEmpty(),
                engines = (s["engines"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(), categories = (s["categories"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty())
        }
        listOf("subagents.json" to "子代理设置", "research/settings.json" to "科研设置", "system-prompts.json" to "提示词（ham 的系统提示词与本 App 的提示词不通用）", "chat-tools.json" to "聊天工具")
            .forEach { (f, label) -> if (config[f] != null) notes += label + "：本 App 没有对应设置，已跳过" }
        return Plan("ham", m[0], m[1], m[2], keys, count, providers.takeIf { chFile != null || it.isNotEmpty() }, asg.takeIf { it.isNotEmpty() }, null, null, search, null, null, refs, notes)
    }

    // ───────────── 预览 ─────────────
    data class ProviderPreview(val name: String, val kind: String, val baseUrl: String, val models: Int, val hasKey: Boolean, val overwrite: Boolean)
    data class Preview(val source: String, val appVersion: String, val platform: String, val createdAt: String, val keysMode: String, val keyCount: Int,
                       val needsPassword: Boolean, val sections: List<Section>, val providers: List<ProviderPreview>, val notes: List<String>)

    private fun match(list: List<AiProvider>, p: AiProvider): AiProvider? = list.firstOrNull { it.id == p.id } ?: p.name.trim().takeIf { it.isNotEmpty() }?.let { n -> list.firstOrNull { it.name.trim() == n } }

    fun preview(plan: Plan, current: Snapshot): Preview {
        val secs = ArrayList<Section>()
        plan.providers?.let { secs += Section("providers", "模型服务商与 Key", it.size.toString() + " 个服务商") }
        if (plan.assignments != null || plan.reasoning != null) secs += Section("uses", "各功能用的模型" + if (plan.reasoning != null) "与思考强度" else "")
        plan.concurrency?.let { secs += Section("concurrency", "每个模型的并发数") }
        plan.searchServices?.let { secs += Section("web", "联网搜索", it.size.toString() + " 个搜索服务") }
        plan.scalars?.let { secs += Section("ocr", "文档解析 / OCR") }
        plan.prompts?.let { secs += Section("prompts", "提示词", it.count { l -> !l.startsWith("active:") }.toString() + " 个自定义版本") }
        val prov = plan.providers.orEmpty().map { p -> val r = plan.keys[p.keyRef]
            ProviderPreview(p.name, ProviderPreset.of(p.kind).name, p.baseUrl, p.models.size, r != null && r != OMITTED, match(current.book.providers, p) != null) }
        return Preview(if (plan.kind == "ham") "HAM" else "页间", plan.appVersion, plan.platform, plan.createdAt, plan.keysBlock.str("mode") ?: "omitted", plan.keyCount, plan.needsPassword, secs, prov, plan.notes)
    }

    // ───────────── 应用 ─────────────
    data class Applied(val snapshot: Snapshot, val providers: Int, val keysImported: Int, val keysKept: Int, val failedKeys: List<String>)

    /** 计算导入后的完整配置（不写入；任何错误都在这里抛出，调用方据此保证现有配置不变）。 */
    fun apply(plan: Plan, current: Snapshot, replace: Boolean, password: String?): Applied {
        val secrets = if (plan.needsPassword) decryptSecrets(plan.keysBlock, password.orEmpty()) else emptyMap()
        val cur = current.book
        // 同名不同 id 的服务商：备份里的 id 改成本机 id（功能选择、并发、思考强度的引用继续有效）
        val remap = HashMap<String, String>()
        plan.providers?.forEach { p -> match(cur.providers, p)?.let { if (it.id != p.id) remap[p.id] = it.id } }
        fun rid(id: String?) = id?.let { remap[it] ?: it }
        fun rkey(k: String) = k.split("|").joinToString("|") { remap[it] ?: it }
        val inProv = plan.providers?.map { it.copy(id = rid(it.id)!!) }
        val providers = when { inProv == null -> cur.providers; replace -> inProv
            else -> cur.providers.map { e -> inProv.firstOrNull { it.id == e.id } ?: e } + inProv.filter { n -> cur.providers.none { it.id == n.id } } }
        fun <V> mergeMap(c: Map<String, V>, i: Map<String, V>?): Map<String, V> = if (i == null) c else if (replace) i else c + i
        val asg = mergeMap(cur.assignments, plan.assignments?.mapValues { (_, v) -> v.copy(providerId = rid(v.providerId)) })
        val reasoning = mergeMap(cur.reasoning, plan.reasoning?.mapKeys { rkey(it.key) })
        val conc = mergeMap(cur.concurrency, plan.concurrency?.mapKeys { rkey(it.key) })
        val inSearch = plan.searchServices?.map { s -> s.copy(providerId = rid(s.providerId).orEmpty()) }
        val search = when { inSearch == null -> cur.searchServices; replace -> inSearch
            else -> cur.searchServices.map { e -> inSearch.firstOrNull { it.id == e.id } ?: e } + inSearch.filter { n -> cur.searchServices.none { it.id == n.id } } }
        val sc = plan.scalars
        var book = cur.copy(providers = providers, assignments = asg, reasoning = reasoning, concurrency = conc, searchServices = search)
        if (sc != null) book = book.copy(ocr = sc.ocr, webSearch = sc.webSearch, webMode = sc.webMode, ocrProvider = sc.ocrProvider, ocrModes = sc.ocrModes,
            ocrBatchPages = sc.ocrBatchPages, ocrConcurrency = sc.ocrConcurrency)
        // 只保留指向存在的服务商的功能选择
        val ids = book.providers.map { it.id }.toSet()
        book = book.copy(assignments = book.assignments.filterValues { it.providerId == null || it.providerId in ids })
        // Key
        var imported = 0; var kept = 0; val failed = ArrayList<String>()
        fun refRemap(ref: String): String = if (ref.startsWith("provider_key_")) "provider_key_" + (remap[ref.removePrefix("provider_key_")] ?: ref.removePrefix("provider_key_")) else ref
        val newSecrets = LinkedHashMap<String, String>()
        val validRefs = book.providers.map { it.keyRef }.toSet() + book.searchServices.map { "search_key_" + it.id } + setOf("ocr_key", "kimi_key")
        current.secrets.forEach { (k, v) -> if (k in validRefs) newSecrets[k] = v }
        plan.keys.forEach { (ref0, sid) -> val ref = refRemap(ref0)
            if (sid == OMITTED) { if (!current.secrets[ref].isNullOrBlank()) kept++ }
            else { val v = secrets[sid]; if (v == null) failed += ref else { newSecrets[ref] = v; imported++ } } }
        val prompts = when { plan.prompts == null -> current.prompts; replace -> plan.prompts; else -> current.prompts + plan.prompts }
        return Applied(Snapshot(book, prompts, newSecrets), book.providers.size, imported, kept, failed)
    }
}
