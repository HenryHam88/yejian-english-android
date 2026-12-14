package app.yejian.english.domain.lookup

import app.yejian.english.domain.ai.AiSenseRequest
import app.yejian.english.domain.ai.AiSenseResult
import app.yejian.english.domain.ai.SenseAi
import app.yejian.english.domain.dict.LocalLookup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * 缓存键（旧10 补全）：句段版本、区间、语境、模型、提示版本之外，再含表面形、词头与服务 ID，
 * 避免同区间不同词/换服务商串缓存。新字段带默认值，旧持久化键仍可解析。
 */
data class LookupKey(
    val segmentId: String, val versionNo: Int, val start: Int, val end: Int,
    val contextHash: Int, val model: String, val promptVersion: String,
    val surface: String = "", val headword: String = "", val serviceId: String = "",
)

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
 * 点词协调：先同步给出本地 ECDICT 释义（不等网络）；配置了 AI 模型时自动在原位补「本句语境义」。
 * 每次点词生成新 requestId，迟到响应若不属于当前请求则丢弃（防串词）。断网/关闭浮层不排队补发。
 * 缓存有上限并按 LRU 淘汰；同一键的在途请求去重共享，禁止重复计费（旧10）。
 */
class LookupCoordinator(
    private val scope: CoroutineScope,
    private val ai: SenseAi,
    private val isConfigured: () -> Boolean = { true },
    private val autoFetch: () -> Boolean = { true },
    private val store: (LookupKey, AiSenseResult) -> Unit = { _, _ -> },
    private val maxCacheSize: Int = 500,
    private val fetchTimeoutMs: Long = app.yejian.english.ai.AiTimeouts.LOOKUP_MS,
    private val isOnline: () -> Boolean,
) {
    private val cacheLock = Any()
    private val cache = LinkedHashMap<LookupKey, AiSenseResult>(64, 0.75f, true)
    private val inFlight = java.util.concurrent.ConcurrentHashMap<LookupKey, Deferred<Result<AiSenseResult>>>()
    private val calls = java.util.concurrent.atomic.AtomicInteger()
    private val _panel = MutableStateFlow<LookupPanel?>(null)
    val panel: StateFlow<LookupPanel?> = _panel
    private var seq = 0L
    private var job: Job? = null
    val aiCalls: Int get() = calls.get()

    fun keyOf(segmentId: String, versionNo: Int, sentence: String, local: LocalLookup) =
        keyOf(segmentId, versionNo, sentence, local, ai.modelId, ai.promptVersion, ai.serviceId)
    private fun keyOf(segmentId: String, versionNo: Int, sentence: String, local: LocalLookup,
                      modelId: String, promptVersion: String, serviceId: String) =
        LookupKey(segmentId, versionNo, local.start, local.end, sentence.hashCode(), modelId, promptVersion,
            surface = local.surface.lowercase(), headword = local.entry?.headword.orEmpty(), serviceId = serviceId)

    private fun cached(key: LookupKey): AiSenseResult? = synchronized(cacheLock) { cache[key] }

    fun tap(segmentId: String, versionNo: Int, sentence: String, local: LocalLookup): LookupPanel {
        job?.cancel()
        val id = ++seq
        val key = keyOf(segmentId, versionNo, sentence, local)
        val hit = cached(key)
        val state = when {
            hit != null -> AiSenseState.Ready(hit, true)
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
            val r = runCatching { sharedFetch(p.key, p.local, p.sentence) }
            if (r.exceptionOrNull() is CancellationException) throw r.exceptionOrNull() as CancellationException
            val cur = _panel.value
            if (cur == null || cur.requestId != p.requestId) return@launch // 迟到响应丢弃
            r.onSuccess { _panel.value = cur.copy(ai = AiSenseState.Ready(it, false)) }
             .onFailure { _panel.value = cur.copy(ai = AiSenseState.Failed(it.message ?: "AI 补义失败")) }
        }
    }

    /**
     * 在途去重：同键并发只发一次请求，后到者共享同一 Deferred（旧10）。
     * 共享请求挂在 coordinator scope 上，单个点词的取消不连带取消共享请求；带单请求超时（旧12）。
     */
    private suspend fun sharedFetch(key: LookupKey, local: LocalLookup, sentence: String): AiSenseResult {
        cached(key)?.let { return it }
        val deferred = inFlight.computeIfAbsent(key) {
            // 失败装进 Result 经 await 交付，不上抛取消整个 scope（也不新建永不完成的 SupervisorJob）
            scope.async {
                calls.incrementAndGet()
                runCatching {
                    val result = try {
                        withTimeout(fetchTimeoutMs) { ai.contextSense(request(local, sentence)) }
                    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                        throw app.yejian.english.ai.AiHttpException(0, "AI 补义超时（" + fetchTimeoutMs / 1000 + " 秒）")
                    }
                    remember(key, result)
                    result
                }.also { if (it.exceptionOrNull() is CancellationException) throw it.exceptionOrNull() as CancellationException }
            }
        }
        try {
            return deferred.await().getOrThrow()
        } finally {
            inFlight.remove(key, deferred)
        }
    }

    private fun request(local: LocalLookup, sentence: String) = AiSenseRequest(local.surface, local.entry?.headword, sentence, local.entry?.senses?.map { it.id }.orEmpty())

    private fun remember(k: LookupKey, r: AiSenseResult) {
        synchronized(cacheLock) {
            cache[k] = r
            while (cache.size > maxCacheSize) cache.remove(cache.keys.first())
        }
        runCatching { store(k, r) }
    }

    /** 预取：提前把某个词在本句的语境义取好放进缓存（已缓存则跳过）。返回是否真的发了请求。 */
    suspend fun prefetch(segmentId: String, versionNo: Int, sentence: String, local: LocalLookup): Boolean =
        runCatching { prefetchOrThrow(segmentId, versionNo, sentence, local) }.getOrElse { if (it is CancellationException) throw it; true }
    /** 同上，但失败时抛出（批量引擎据此做 429 退避重试）。 */
    suspend fun prefetchOrThrow(segmentId: String, versionNo: Int, sentence: String, local: LocalLookup): Boolean {
        val k = keyOf(segmentId, versionNo, sentence, local)
        if (cached(k) != null || !isConfigured() || !isOnline()) return false
        sharedFetch(k, local, sentence)
        return true
    }
    fun isCached(t: SenseTarget) = cached(keyOf(t.segmentId, t.versionNo, t.sentence, t.local)) != null
    /** 批量统计已缓存数：模型配置只读一次（真机上每次读都要解密密钥），不逐目标重读。 */
    fun countCached(targets: List<SenseTarget>): Int {
        val modelId = ai.modelId; val promptVersion = ai.promptVersion; val serviceId = ai.serviceId
        return targets.count { cached(keyOf(it.segmentId, it.versionNo, it.sentence, it.local, modelId, promptVersion, serviceId)) != null }
    }
    /**
     * 一键解析全篇语境义：跳过已缓存的词，按并发护栏同时请求，429 自动退避，整批有总截止；
     * 每个词完成立即写入缓存（并持久化），中途取消已完成的保留。onProgress(已完成, 本次总数)。
     */
    suspend fun runBatch(targets: List<SenseTarget>, concurrency: Int, policy: app.yejian.english.ai.RetryPolicy = app.yejian.english.ai.RetryPolicy(),
                         onProgress: (Int, Int) -> Unit = { _, _ -> }): app.yejian.english.ai.ConcurrentRunner.Outcome {
        val todo = targets.distinctBy { keyOf(it.segmentId, it.versionNo, it.sentence, it.local) }.filterNot(::isCached)
        val n = java.util.concurrent.atomic.AtomicInteger()
        onProgress(0, todo.size)
        return app.yejian.english.ai.ConcurrentRunner.run(todo, concurrency, policy, onEach = { _, _ -> onProgress(n.incrementAndGet(), todo.size) }) { t ->
            prefetchOrThrow(t.segmentId, t.versionNo, t.sentence, t.local)
        }
    }
    /** 从持久化缓存恢复（超上限时只留最近的）。 */
    fun preload(entries: Map<LookupKey, AiSenseResult>) {
        synchronized(cacheLock) {
            cache.putAll(entries)
            while (cache.size > maxCacheSize) cache.remove(cache.keys.first())
        }
    }

    fun close() { job?.cancel(); job = null; _panel.value = null
        inFlight.values.forEach { it.cancel() }; inFlight.clear() }
    fun cacheSize(): Int = synchronized(cacheLock) { cache.size }
    /** 全量重置（恢复后重载，中18）：清点词缓存与在飞请求，旧释义不复活。 */
    fun clearCache() { job?.cancel(); job = null; synchronized(cacheLock) { cache.clear() }; inFlight.clear() }
}

/** 语境义缓存的持久化键（存在本机 kv 表；不含任何密钥）。v2 含表面形/词头/服务，字段 URL 编码防分隔符串键；旧 7 字段键仍可解析。 */
object SenseCache {
    const val PREFIX = "sense:"
    private const val V2 = "sense:v2:"
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
    private fun dec(s: String) = java.net.URLDecoder.decode(s, "UTF-8")
    fun kvKey(k: LookupKey) = V2 + listOf(k.segmentId, k.versionNo.toString(), k.start.toString(), k.end.toString(),
        k.contextHash.toString(), k.model, k.promptVersion, k.surface, k.headword, k.serviceId).joinToString("|") { enc(it) }
    fun parse(s: String): LookupKey? {
        if (s.startsWith(V2)) {
            val p = s.removePrefix(V2).split("|")
            if (p.size != 10) return null
            return runCatching {
                val d = p.map { dec(it) }
                LookupKey(d[0], d[1].toInt(), d[2].toInt(), d[3].toInt(), d[4].toInt(), d[5], d[6], d[7], d[8], d[9])
            }.getOrNull()
        }
        val p = s.removePrefix(PREFIX).split("|"); if (p.size != 7) return null
        return runCatching { LookupKey(p[0], p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(), p[5], p[6]) }.getOrNull()
    }
    /** kv 里是否为语境义缓存键（新旧格式都算）。 */
    fun isCacheKey(s: String) = s.startsWith(PREFIX)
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
