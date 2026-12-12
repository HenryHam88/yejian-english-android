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
    data object NeedsConsent : AiSenseState
    data object LocalOnly : AiSenseState
    data object Loading : AiSenseState
    data class Ready(val result: AiSenseResult, val fromCache: Boolean) : AiSenseState
    data class Failed(val message: String) : AiSenseState
}

data class LookupPanel(val requestId: Long, val key: LookupKey, val local: LocalLookup, val sentence: String, val ai: AiSenseState)

/**
 * 点词协调：先同步给出本地结果（不等网络），AI 异步原位补义；
 * 每次点词生成新 requestId，迟到响应若不属于当前请求则丢弃（防串词）。
 * 断网/关闭浮层不排队补发。
 */
class LookupCoordinator(
    private val scope: CoroutineScope,
    private val ai: SenseAi,
    private val consent: ConsentManager,
    private val isOnline: () -> Boolean,
) {
    private val cache = HashMap<LookupKey, AiSenseResult>()
    private val _panel = MutableStateFlow<LookupPanel?>(null)
    val panel: StateFlow<LookupPanel?> = _panel
    private var seq = 0L
    private var job: Job? = null
    var aiCalls = 0; private set

    fun tap(segmentId: String, versionNo: Int, sentence: String, local: LocalLookup): LookupPanel {
        job?.cancel()
        val id = ++seq
        val key = LookupKey(segmentId, versionNo, local.start, local.end, sentence.hashCode(), ai.modelId, ai.promptVersion)
        val cached = cache[key]
        val state = when {
            cached != null -> AiSenseState.Ready(cached, true)
            consent.isLocalOnly -> AiSenseState.LocalOnly
            consent.needsPrompt(ai.serviceId) -> AiSenseState.NeedsConsent
            else -> AiSenseState.Loading
        }
        val p = LookupPanel(id, key, local, sentence, state)
        _panel.value = p
        if (state is AiSenseState.Loading) fetch(p)
        return p
    }

    fun answerConsent(d: ConsentDecision) {
        val p = _panel.value ?: return
        consent.decide(ai.serviceId, d, p.requestId)
        if (d == ConsentDecision.LOCAL_ONLY) { _panel.value = p.copy(ai = AiSenseState.LocalOnly); return }
        val loading = p.copy(ai = AiSenseState.Loading)
        _panel.value = loading
        fetch(loading)
    }

    private fun fetch(p: LookupPanel) {
        if (!consent.mayCall(ai.serviceId, p.requestId)) { _panel.value = p.copy(ai = AiSenseState.NeedsConsent); return }
        if (!isOnline()) { _panel.value = p.copy(ai = AiSenseState.Failed("离线：已显示本地释义，不会排队补发")); return }
        job = scope.launch {
            aiCalls++
            val r = runCatching { ai.contextSense(AiSenseRequest(p.local.surface, p.local.entry?.headword, p.sentence, p.local.entry?.senses?.map { it.id }.orEmpty())) }
            val cur = _panel.value
            if (cur == null || cur.requestId != p.requestId) return@launch // 迟到响应丢弃
            r.onSuccess { cache[p.key] = it; _panel.value = cur.copy(ai = AiSenseState.Ready(it, false)) }
             .onFailure { _panel.value = cur.copy(ai = AiSenseState.Failed(it.message ?: "AI 补义失败")) }
        }
    }

    fun close() { job?.cancel(); job = null; _panel.value = null }
    fun cacheSize() = cache.size
}
