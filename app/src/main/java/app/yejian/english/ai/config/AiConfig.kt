package app.yejian.english.ai.config

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 五类独立 AI 能力。 */
enum class Capability(val zh: String) { TEXT("通用文本"), VISION("视觉理解"), OCR("OCR 解析"), IMAGE("生图"), WEB("联网"), TTS("语音") }
enum class EndpointMode { BASE_PLUS_PATH, FULL_ENDPOINT }
enum class ThinkingMode { FOLLOW, OFF, ON }

/** 服务配置（不含密钥本身，只含凭据引用）。 */
@Serializable
data class ServiceConfig(
    val id: String,
    val capability: Capability,
    val name: String,
    val baseUrl: String,
    val path: String = "",
    val mode: EndpointMode = EndpointMode.BASE_PLUS_PATH,
    val model: String = "",
    val credentialRef: String? = null,
    val enabled: Boolean = true,
    val thinking: ThinkingMode = ThinkingMode.FOLLOW,
    val effort: String? = null,
    val advanced: Boolean = false,
    val allowInsecureLoopback: Boolean = false,
    /** 已添加的模型（可一键切换）；model 是当前使用的那个。 */
    val addedModels: List<String> = emptyList(),
) {
    /** 关键字段指纹：变化后旧测试结果失效（需重测）。 */
    val fingerprint: String get() = listOf(baseUrl, path, mode, model, credentialRef, thinking, effort).joinToString("|")
}

class ConfigException(msg: String) : Exception(msg)

/** 地址拼接：同域不同端口 + 路径前缀；完整 Endpoint 模式原样请求，不重复 /v1，不丢前缀，不串端口。 */
object UrlResolver {
    fun resolve(c: ServiceConfig): HttpUrl {
        val raw = if (c.mode == EndpointMode.FULL_ENDPOINT || c.path.isBlank()) c.baseUrl.trim()
        else c.baseUrl.trim().trimEnd('/') + "/" + c.path.trim().trimStart('/')
        val url = raw.toHttpUrlOrNull() ?: throw ConfigException("地址无效：$raw")
        if (url.scheme != "https") {
            val loopback = url.host == "localhost" || url.host == "127.0.0.1" || url.host == "::1"
            if (!(loopback && c.allowInsecureLoopback)) throw ConfigException("默认仅允许 HTTPS（不支持绕过证书校验）")
        }
        return url
    }
    fun hostKey(c: ServiceConfig): String = resolve(c).let { it.host + ":" + it.port }
}

/** 凭据保管：Android 实现基于 Keystore；绑定 主机:端口，跨主机/端口需重新确认。 */
interface CredentialVault {
    fun put(ref: String, secret: String, boundHost: String)
    fun get(ref: String): String?
    fun boundHost(ref: String): String?
    fun rebind(ref: String, host: String)
    fun remove(ref: String)
}

class InMemoryVault : CredentialVault {
    private val m = HashMap<String, Pair<String, String>>()
    override fun put(ref: String, secret: String, boundHost: String) { m[ref] = secret to boundHost }
    override fun get(ref: String) = m[ref]?.first
    override fun boundHost(ref: String) = m[ref]?.second
    override fun rebind(ref: String, host: String) { m[ref]?.let { m[ref] = it.first to host } }
    override fun remove(ref: String) { m.remove(ref) }
}

object Masking { fun mask(s: String?): String = if (s.isNullOrEmpty()) "未设置" else s.take(3) + "••••" + s.takeLast(2) }

sealed interface CredentialCheck { data class Ok(val secret: String) : CredentialCheck; data class NeedsRebind(val from: String, val to: String) : CredentialCheck; data object Missing : CredentialCheck }

fun CredentialVault.checkFor(c: ServiceConfig): CredentialCheck {
    val ref = c.credentialRef ?: return CredentialCheck.Missing
    val s = get(ref) ?: return CredentialCheck.Missing
    val host = UrlResolver.hostKey(c); val bound = boundHost(ref)
    return if (bound != null && bound != host) CredentialCheck.NeedsRebind(bound, host) else CredentialCheck.Ok(s)
}

/** 思考档位：跟随默认 / 关闭 / 开启·低 / 中 / 高 / 最高。 */
data class ThinkingChoice(val key: String, val label: String, val mode: ThinkingMode, val effort: String?)
object ThinkingChoices {
    val all = listOf(
        ThinkingChoice("follow", "跟随默认", ThinkingMode.FOLLOW, null),
        ThinkingChoice("off", "关闭", ThinkingMode.OFF, null),
        ThinkingChoice("low", "低", ThinkingMode.ON, "low"),
        ThinkingChoice("medium", "中", ThinkingMode.ON, "medium"),
        ThinkingChoice("high", "高", ThinkingMode.ON, "high"),
        ThinkingChoice("max", "最高", ThinkingMode.ON, "max"),
    )
    fun of(mode: ThinkingMode, effort: String?): ThinkingChoice = when (mode) {
        ThinkingMode.FOLLOW -> all[0]; ThinkingMode.OFF -> all[1]
        ThinkingMode.ON -> all.firstOrNull { it.mode == ThinkingMode.ON && it.effort == effort } ?: ThinkingChoice("on", "开启", ThinkingMode.ON, effort)
    }
    fun isDeepSeek(baseUrl: String) = baseUrl.contains("api.deepseek.com")
    /** DeepSeek 官方：low→low，medium/high→high，max→max（api-docs.deepseek.com/guides/thinking_mode）。 */
    fun effective(baseUrl: String, effort: String?): String? = if (!isDeepSeek(baseUrl)) effort else when (effort) {
        null -> "high"; "minimal", "low" -> "low"; "medium", "high", "xhigh" -> "high"; "max", "ultra" -> "max"; else -> effort }
    /** 给用户看的“实际发送/生效”说明。 */
    fun describe(c: ServiceConfig): String = describe(c.baseUrl, c.thinking, c.effort)
    fun describe(baseUrl: String, mode: ThinkingMode, effort: String?): String = when (mode) {
        ThinkingMode.FOLLOW -> "不发送思考参数，按服务默认" + if (isDeepSeek(baseUrl)) "（DeepSeek 默认开启 · high）" else ""
        ThinkingMode.OFF -> "发送 thinking=disabled"
        ThinkingMode.ON -> "发送 thinking=enabled" + (effort?.let { ", reasoning_effort=" + it } ?: "") +
            (effective(baseUrl, effort).takeIf { isDeepSeek(baseUrl) && it != effort }?.let { "（DeepSeek 实际按 " + it + " 执行）" } ?: "")
    }
}

/** 已添加模型列表的纯逻辑（多选添加 / 切换 / 移除）。 */
object ModelList {
    fun all(c: ServiceConfig): List<String> = (c.addedModels + listOfNotNull(c.model.takeIf { it.isNotBlank() })).distinct()
    /** 多选结果即新列表：勾选的保留、取消勾选的移除；当前模型不在列表时改用第一个。 */
    fun applySelection(c: ServiceConfig, selected: List<String>): ServiceConfig {
        val list = selected.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val active = if (c.model in list || list.isEmpty()) c.model else list.first()
        return c.copy(addedModels = list, model = active)
    }
    fun add(c: ServiceConfig, id: String): ServiceConfig { val m = id.trim(); if (m.isEmpty()) return c; return c.copy(addedModels = (all(c) + m).distinct(), model = m) }
    fun switchTo(c: ServiceConfig, id: String): ServiceConfig = c.copy(model = id, addedModels = (all(c) + id).distinct())
    fun remove(c: ServiceConfig, id: String): ServiceConfig { val left = all(c) - id; return c.copy(addedModels = left, model = if (c.model == id) left.firstOrNull().orEmpty() else c.model) }
}

/** 思考模式参数映射：跟随时省略；关闭时不发强度。 */
object ThinkingParams {
    fun map(mode: ThinkingMode, effort: String?): Map<String, Any> = when (mode) {
        ThinkingMode.FOLLOW -> emptyMap()
        ThinkingMode.OFF -> mapOf("thinking" to mapOf("type" to "disabled"))
        ThinkingMode.ON -> buildMap { put("thinking", mapOf("type" to "enabled")); effort?.let { put("reasoning_effort", it) } }
    }
}

/** 测试状态。 */
enum class TestStatus(val zh: String) { UNTESTED("未测试"), RUNNING("测试中"), PASSED("通过"), PARTIAL("部分通过"), FAILED("失败"), UNVERIFIED("未证实"), CANCELLED("已取消"), NEEDS_RETEST("需重测") }
data class TestRecord(val status: TestStatus, val fingerprint: String, val detail: String = "", val subItems: Map<String, TestStatus> = emptyMap())

/** 配置中心：多套配置、草稿隔离、任务级覆盖、共享配置影响提示、测试结果随指纹失效。 */
class AiConfigCenter {
    val configs = LinkedHashMap<String, ServiceConfig>()
    private val capabilityDefault = HashMap<Capability, String>()
    private val taskDefault = HashMap<String, String>()
    private val tests = HashMap<String, TestRecord>()
    private val drafts = HashMap<String, ServiceConfig>()
    val taskUses = HashMap<String, MutableSet<String>>() // configId -> tasks

    fun all(): List<ServiceConfig> = configs.values.toList()
    fun taskDefaultOf(task: String): String? = taskDefault[task]
    fun clearTaskDefault(task: String) { taskDefault.remove(task)?.let { id -> taskUses[id]?.remove(task) } }
    fun capabilityDefaultOf(cap: Capability): String? = capabilityDefault[cap]
    fun remove(id: String) { configs.remove(id); tests.remove(id); capabilityDefault.entries.removeIf { it.value == id }; taskDefault.entries.removeIf { it.value == id } }
    fun upsert(c: ServiceConfig) { configs[c.id] = c; if (capabilityDefault[c.capability] == null) capabilityDefault[c.capability] = c.id }
    fun setCapabilityDefault(cap: Capability, id: String) { capabilityDefault[cap] = id }
    fun setTaskDefault(task: String, id: String) { taskDefault[task] = id; taskUses.getOrPut(id) { mutableSetOf() } += task }
    /** 修改共享配置前提示受影响任务。 */
    fun affectedTasks(id: String): Set<String> = taskUses[id].orEmpty() + configs[id]?.let { c -> if (capabilityDefault[c.capability] == id) setOf("${c.capability.zh}默认") else emptySet() }.orEmpty()

    /** 优先级：本次指定 → 任务默认 → 能力默认 → 服务默认。 */
    fun resolve(cap: Capability, task: String?, oneOff: String? = null): ServiceConfig? =
        listOfNotNull(oneOff, task?.let { taskDefault[it] }, capabilityDefault[cap], configs.values.firstOrNull { it.capability == cap && it.enabled }?.id)
            .firstNotNullOfOrNull { configs[it]?.takeIf { c -> c.enabled && c.capability == cap } }

    fun copyAddress(fromId: String, newId: String, cap: Capability): ServiceConfig { val f = configs[fromId]!!; val c = f.copy(id = newId, capability = cap, name = f.name + " 副本"); upsert(c); return c }

    fun editDraft(c: ServiceConfig) { drafts[c.id] = c }
    fun draft(id: String) = drafts[id]
    fun commitDraft(id: String) { drafts.remove(id)?.let { configs[id] = it } }

    fun recordTest(id: String, rec: TestRecord, isDraft: Boolean = false) { if (!isDraft) tests[id] = rec }
    fun status(id: String): TestRecord {
        val c = configs[id] ?: return TestRecord(TestStatus.UNTESTED, "")
        val t = tests[id] ?: return TestRecord(TestStatus.UNTESTED, c.fingerprint)
        return if (t.fingerprint != c.fingerprint) t.copy(status = TestStatus.NEEDS_RETEST) else t
    }
}

/** 基础/高级模式字段可见性：不支持的字段隐藏或解释，不做无效开关。 */
object FieldVisibility {
    fun fields(cap: Capability, advanced: Boolean): List<String> {
        val base = mutableListOf("名称", "地址", "密钥")
        if (cap != Capability.OCR) base += "模型"
        if (advanced) { base += listOf("路径/完整 Endpoint", "超时"); if (cap == Capability.TEXT) base += listOf("思考模式", "思考强度") }
        return base
    }
}
