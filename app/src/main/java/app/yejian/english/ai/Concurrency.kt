package app.yejian.english.ai

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** 每个模型独立的并发数：1–1000（参考 ai-flashcards 的「并发数」卡片；那里是全局一个值，这里按 服务商 + 模型 分开）。 */
object Concurrency {
    const val MIN = 1
    const val MAX = 1000
    const val DEFAULT = 5
    val PRESETS = listOf(1, 5, 10, 20, 50, 100)
    const val HINT = "1–1000，遇 429 限流会自动退避重试"
    fun clamp(n: Int): Int = n.coerceIn(MIN, MAX)
    /** 输入框文字 → 并发数（非数字返回 null，超范围夹到 1–1000）。 */
    fun parse(s: String): Int? = s.trim().toLongOrNull()?.coerceIn(MIN.toLong(), MAX.toLong())?.toInt()
    fun key(providerId: String, modelId: String) = providerId + "|" + modelId
}

/**
 * 每个模型一把共享的 Semaphore（键：服务商 id|模型 id），许可数 = 该模型的并发设置（1–1000）。
 * 同一个模型被多个功能同时调用（例如翻译批改 + 语境义）时也不会超出用户设定的并发；改了并发数后下一次取用即按新值。
 */
object ModelGates {
    private val gates = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Semaphore>>()
    fun of(key: String, concurrency: Int): Semaphore { val n = Concurrency.clamp(concurrency)
        return gates.compute(key) { _, old -> if (old != null && old.first == n) old else n to Semaphore(n) }!!.second }
    /** 在该模型的并发许可内执行（每次重试单独占许可，退避等待期间不占位）。 */
    suspend fun <T> run(key: String, concurrency: Int, policy: RetryPolicy = RetryPolicy(), block: suspend () -> T): T =
        policy.run { of(key, concurrency).withPermit { block() } }
}

/** HTTP 失败（带状态码与 Retry-After），供退避重试判断。code = 0 表示网络不通。 */
class AiHttpException(val code: Int, message: String, val retryAfterMs: Long? = null) : IllegalStateException(message)

object AiDispatch {
    /** 阻塞式 HTTP 调用专用：不受 Dispatchers.IO 默认 64 线程上限影响，真正的并发上限由各模型的 Semaphore 控制。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(Concurrency.MAX + 24)
    /** OkHttp 默认 maxRequests = 64、maxRequestsPerHost = 5（只限制异步 enqueue）；全部调到 1024，避免高并发被悄悄卡在 5。 */
    fun okDispatcher(): Dispatcher = Dispatcher().apply { maxRequests = 1024; maxRequestsPerHost = 1024 }
    fun pool(): ConnectionPool = ConnectionPool(64, 5, TimeUnit.MINUTES)
    fun retryAfterMs(header: String?): Long? = header?.trim()?.toLongOrNull()?.let { (it * 1000).coerceIn(0, 60_000) }
}

/** 429 / 5xx / 网络抖动时指数退避重试（有 Retry-After 时按它等）。 */
class RetryPolicy(val maxRetries: Int = 4, val baseDelayMs: Long = 800, val maxDelayMs: Long = 15_000, val sleep: suspend (Long) -> Unit = { delay(it) },
                  /** 自定义「哪些错误可以重试」；null = 默认规则（429 / 5xx / 网络抖动）。 */
                  val retryIf: ((Throwable) -> Boolean)? = null) {
    companion object {
        /**
         * 生图专用：只有 429 / 503（服务商明确说「忙，稍后再来」，这次没画）才重试，而且最多一次，按 Retry-After 等；
         * 超时、下载失败、其他错误都不自动重试（服务端可能已经画了、扣了费）。
         */
        fun images(sleep: suspend (Long) -> Unit = { delay(it) }): RetryPolicy =
            RetryPolicy(maxRetries = 1, baseDelayMs = 2_000, maxDelayMs = 15_000, sleep = sleep, retryIf = { e -> e is AiHttpException && (e.code == 429 || e.code == 503) })
    }
    fun isTransient(e: Throwable): Boolean = retryIf?.invoke(e) ?: when (e) {
        is AiHttpException -> e.code == 0 || e.code == 408 || e.code == 429 || e.code >= 500
        is IOException, is app.yejian.english.domain.ai.AiOfflineException -> true
        else -> (e.message ?: "").let { m -> Regex("\\b(429|50[0-9])\\b").containsMatchIn(m) || m.contains("请求过快") }
    }
    fun backoff(attempt: Int, e: Throwable): Long = (e as? AiHttpException)?.retryAfterMs
        ?: (baseDelayMs shl attempt.coerceAtMost(10)).coerceAtMost(maxDelayMs) + (0..(baseDelayMs / 4).toInt()).random()
    suspend fun <T> run(block: suspend () -> T): T {
        var attempt = 0
        while (true) {
            try { return block() } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                if (attempt >= maxRetries || !isTransient(e)) throw e
                sleep(backoff(attempt, e)); attempt++
            }
        }
    }
}

/** 并发执行引擎：Semaphore(并发数) 控制同时在途的请求；每项完成立刻回调（取消时已完成的结果保留）。 */
object ConcurrentRunner {
    data class Outcome(val done: Int, val failed: Int, val lastError: String?, val peak: Int)
    suspend fun <I> run(items: List<I>, concurrency: Int, policy: RetryPolicy = RetryPolicy(), onEach: suspend (I, Throwable?) -> Unit = { _, _ -> },
                        work: suspend (I) -> Unit): Outcome {
        if (items.isEmpty()) return Outcome(0, 0, null, 0)
        val sem = Semaphore(Concurrency.clamp(concurrency).coerceAtMost(items.size))
        val done = AtomicInteger(); val failed = AtomicInteger(); val last = AtomicReference<String?>(null)
        val inFlight = AtomicInteger(); val peak = AtomicInteger()
        coroutineScope {
            items.forEach { item -> launch(AiDispatch.io) { sem.withPermit {
                val now = inFlight.incrementAndGet(); peak.accumulateAndGet(now) { a, b -> maxOf(a, b) }
                val err = try { policy.run { work(item) }; null } catch (e: CancellationException) { inFlight.decrementAndGet(); throw e } catch (e: Throwable) { e }
                inFlight.decrementAndGet()
                if (err == null) done.incrementAndGet() else { failed.incrementAndGet(); last.set(err.message ?: err.javaClass.simpleName) }
                onEach(item, err)
            } } }
        }
        return Outcome(done.get(), failed.get(), last.get(), peak.get())
    }
}
