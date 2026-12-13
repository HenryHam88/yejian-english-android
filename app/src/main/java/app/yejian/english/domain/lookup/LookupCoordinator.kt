package app.yejian.english.domain.lookup

import app.yejian.english.domain.ai.AiSenseRequest
import app.yejian.english.domain.ai.AiSenseResult
import app.yejian.english.domain.ai.SenseAi
import app.yejian.english.domain.dict.LocalLookup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** 缓存键：(句段版本, 区间, 语境, 模型, 提示版本)。 */
data class LookupKey(val segmentId: String, val versionNo: Int, val start: Int, val end: Int, val contextHash: Int, val model: String, val promptVersion: String)

enum class ConsentDecision { ALLOW_ONCE, REMEMBER_SERVICE, LOCAL_ONLY }

/** 首次 AI 补义授权：允许本次 / 记住此服务 / 仅本地；可撤销，换服务需重新确认。 */
class ConsentManager {
    private var rememberedService: String? = null
    private var localOnly = false
    private val onceGranted = mutableSetOf<Long>()
    fun needsPrompt(serviceId: String): Boolean = !localOnly && rememberedService != serviceId
    fun decide(serviceId: String, d: ConsentDecision, requestId: Long) {
        when (d) {
            ConsentDecision.ALLOW_ONCE -> onceGranted += requestId
            ConsentDecision.REMEMBER_SERVICE -> { rememberedService = serviceId; localOnly = false }
            ConsentDecision.LOCAL_ONLY -> { localOnly = true; rememberedService = null }
        }
    }
    fun mayCall(serviceId: String, requestId: Long): Boolean = !localOnly && (rememberedService == serviceId || requestId in onceGranted)
    fun revoke() { rememberedService = null; localOnly = false; onceGranted.clear() }
    val isLocalOnly get() = localOnly
    val remembered get() = rememberedService
}

sealed interface AiSenseState {
    data object Idle : AiSenseState
    /** 还没配置「通用文本」模型：一行提示 + 去设置。 */
    data object NotConfigured : AiSenseState
    /** 用户关了「点词自动查语境义」：只显示一个「AI 翻译」按钮。 */
    data object Manual : AiSenseState
    data object Loading : AiSenseState
    data class Ready(val result: AiSenseResult, val fromCache: Boolean) : AiSenseState
    data class Failed(val message: String) : AiSenseState
}

data class LookupPanel(val requestId: Long, val key: LookupKey, val local: LocalLookup, val sentence: String, val ai: AiSenseState)

/**
 * 点词协调：先同步给出本地 ECDICT 释义（不等网络）；配置了 AI 模型时自动在原位补「本句语境义」，不再弹授权确认。
 * 每次点词生成新 requestId，迟到响应若不属于当前请求则丢弃（防串词）。断网/关闭浮层不排队补发。
 * 结果按 (句段版本, 区间, 语境, 模型, 提示版本) 缓存；store 可把缓存持久化，prefetch 可提前取好，点词时即时显示。
 */
class LookupCoordinator(
    private val scope: CoroutineScope,
    private val ai: SenseAi,
    private val isConfigured: () -> Boolean = { true },
    private val autoFetch: () -> Boolean = { true },
    private val store: (LookupKey, AiSenseResult) -> Unit = { _, _ -> },
    private val isOnline: () -> Boolean,
) {
    private val cache = HashMap<LookupKey, AiSenseResult>()
    private val _panel = MutableStateFlow<LookupPanel?>(null)
    val panel: StateFlow<LookupPanel?> = _panel
    private var seq = 0L
    private var job: Job? = null
    var aiCalls = 0; private set

    fun keyOf(segmentId: String, versionNo: Int, sentence: String, local: LocalLookup) =
        LookupKey(segmentId, versionNo, local.start, local.end, sentence.hashCode(), ai.modelId, ai.promptVersion)

    fun tap(segmentId: String, versionNo: Int, sentence: String, local: LocalLookup): LookupPanel {
        job?.cancel()
        val id = ++seq
        val key = keyOf(segmentId, versionNo, sentence, local)
        val cached = cache[key]
        val state = when {
            cached != null -> AiSenseState.Ready(cached, true)
            !isConfigured() -> AiSenseState.NotConfigured
            !autoFetch() -> AiSenseState.Manual
            else -> AiSenseState.Loading
        }
        val p = LookupPanel(id, key, local, sentence, state)
        _panel.value = p
        if (state is AiSenseState.Loading) fetch(p)
        return p
    }

    /** 手动模式下的「AI 翻译」，或失败后重试。 */
    fun requestAi() {
        val p = _panel.value ?: return
        if (!isConfigured()) { _panel.value = p.copy(ai = AiSenseState.NotConfigured); return }
        val loading = p.copy(ai = AiSenseState.Loading); _panel.value = loading; fetch(loading)
    }

    /** 词典晚于点词加载完成时，用新的本地结果替换（AI 状态保留）。 */
    fun replaceLocal(local: LocalLookup) { val p = _panel.value ?: return; _panel.value = p.copy(local = local) }

    private fun fetch(p: LookupPanel) {
        if (!isOnline()) { _panel.value = p.copy(ai = AiSenseState.Failed("离线：已显示本地释义，不会排队补发")); return }
        job = scope.launch {
            aiCalls++
            val r = runCatching { ai.contextSense(request(p.local, p.sentence)) }
            val cur = _panel.value
            r.onSuccess { remember(p.key, it) }
            if (cur == null || cur.requestId != p.requestId) return@launch // 迟到响应丢弃
            r.onSuccess { _panel.value = cur.copy(ai = AiSenseState.Ready(it, false)) }
             .onFailure { _panel.value = cur.copy(ai = AiSenseState.Failed(it.message ?: "AI 补义失败")) }
        }
    }

    private fun request(local: LocalLookup, sentence: String) = AiSenseRequest(local.surface, local.entry?.headword, sentence, local.entry?.senses?.map { it.id }.orEmpty())
    private fun remember(k: LookupKey, r: AiSenseResult) { cache[k] = r; runCatching { store(k, r) } }

    /** 预取：提前把某个词在本句的语境义取好放进缓存（已缓存则跳过）。返回是否真的发了请求。 */
    suspend fun prefetch(segmentId: String, versionNo: Int, sentence: String, local: LocalLookup): Boolean {
        val k = keyOf(segmentId, versionNo, sentence, local)
        if (k in cache || !isConfigured() || !isOnline()) return false
        aiCalls++
        runCatching { ai.contextSense(request(local, sentence)) }.onSuccess { remember(k, it) }
        return true
    }
    /** 从持久化缓存恢复。 */
    fun preload(entries: Map<LookupKey, AiSenseResult>) { cache.putAll(entries) }

    fun close() { job?.cancel(); job = null; _panel.value = null }
    fun cacheSize() = cache.size
}

/** 语境义缓存的持久化键（存在本机 kv 表；不含任何密钥）。 */
object SenseCache {
    const val PREFIX = "sense:"
    fun kvKey(k: LookupKey) = PREFIX + listOf(k.segmentId, k.versionNo, k.start, k.end, k.contextHash, k.model, k.promptVersion).joinToString("|")
    fun parse(s: String): LookupKey? { val p = s.removePrefix(PREFIX).split("|"); if (p.size != 7) return null
        return runCatching { LookupKey(p[0], p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(), p[5], p[6]) }.getOrNull() }
}
