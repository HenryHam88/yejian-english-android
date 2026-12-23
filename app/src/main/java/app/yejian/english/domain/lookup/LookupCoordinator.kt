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
    private val cache = java.util.concurrent.ConcurrentHashMap<LookupKey, AiSenseResult>()
    private val calls = java.util.concurrent.atomic.AtomicInteger()
    private val _panel = MutableStateFlow<LookupPanel?>(null)
    val panel: StateFlow<LookupPanel?> = _panel
    private var seq = 0L
    private var job: Job? = null
    val aiCalls: Int get() = calls.get()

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
            calls.incrementAndGet()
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
    suspend fun prefetch(segmentId: String, versionNo: Int, sentence: String, local: LocalLookup): Boolean =
        runCatching { prefetchOrThrow(segmentId, versionNo, sentence, local) }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; true }
    /** 同上，但失败时抛出（批量引擎据此做 429 退避重试）。 */
    suspend fun prefetchOrThrow(segmentId: String, versionNo: Int, sentence: String, local: LocalLookup): Boolean {
        val k = keyOf(segmentId, versionNo, sentence, local)
        if (cache.containsKey(k) || !isConfigured() || !isOnline()) return false
        calls.incrementAndGet()
        remember(k, ai.contextSense(request(local, sentence)))
        return true
    }
    fun isCached(t: SenseTarget) = cache.containsKey(keyOf(t.segmentId, t.versionNo, t.sentence, t.local))
    /** 已存的本句语境义（只读缓存，不发请求）；没有返回 null。 */
    fun cachedSense(t: SenseTarget): app.yejian.english.domain.ai.AiSenseResult? = cache[keyOf(t.segmentId, t.versionNo, t.sentence, t.local)]
    /** 批量统计已缓存数：模型 / 提示版本只取一次（每次取都会解析当前模型配置）。 */
    fun countCached(targets: List<SenseTarget>): Int { if (targets.isEmpty()) return 0; val m = ai.modelId; val pv = ai.promptVersion
        return targets.count { t -> cache.containsKey(LookupKey(t.segmentId, t.versionNo, t.local.start, t.local.end, t.sentence.hashCode(), m, pv)) } }
    /**
     * 一键解析全篇语境义：跳过已缓存的词，按模型并发数（1–1000）同时请求，429 自动退避；
     * 每个词完成立即写入缓存（并持久化），中途取消已完成的保留。onProgress(已完成, 本次总数)。
     */
    suspend fun runBatch(targets: List<SenseTarget>, concurrency: Int, policy: app.yejian.english.ai.RetryPolicy = app.yejian.english.ai.RetryPolicy(),
                         onProgress: (Int, Int) -> Unit = { _, _ -> }): app.yejian.english.ai.ConcurrentRunner.Outcome {
        val model=ai.modelId
        val version=ai.promptVersion
        val todo=targets.filterNot {t->cache.containsKey(LookupKey(t.segmentId,t.versionNo,t.local.start,t.local.end,t.sentence.hashCode(),model,version))}
        val n = java.util.concurrent.atomic.AtomicInteger()
        onProgress(0, todo.size)
        return app.yejian.english.ai.ConcurrentRunner.run(todo, concurrency, policy, onEach = { _, _ -> onProgress(n.incrementAndGet(), todo.size) }) { t ->
            prefetchOrThrow(t.segmentId, t.versionNo, t.sentence, t.local)
        }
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

/** 批量语境义的一个目标：某句里的某个词（或短语）。 */
data class SenseTarget(val segmentId: String, val versionNo: Int, val sentence: String, val local: LocalLookup)

object SenseBatch {
    /** 收集文章里要解析的词：跳过功能词与 include 返回 false 的（如已掌握 / 熟词）；同一句里同一个词只算一次。 */
    fun targets(segments: List<app.yejian.english.domain.article.Segment>, versionNo: Int, lookup: app.yejian.english.domain.dict.WordLookup, include: (String) -> Boolean): List<SenseTarget> {
        val seen = HashSet<String>(); val out = ArrayList<SenseTarget>()
        for (seg in segments) {
            val toks = app.yejian.english.domain.dict.Tokenizer.tokens(seg.text)
            for ((i, t) in toks.withIndex()) {
                if (app.yejian.english.domain.cards.CandidateGenerator.isFunctionWord(t.text) || !include(t.text)) continue
                val local = lookup.lookupAt(seg.text, i) ?: continue
                val head = (local.entry?.headword ?: t.text).lowercase()
                if (!seen.add(seg.id + "|" + head) || !seen.add(seg.id + "@" + local.start + ":" + local.end)) continue
                out += SenseTarget(seg.id, versionNo, seg.text, local)
            }
        }
        return out
    }
}
