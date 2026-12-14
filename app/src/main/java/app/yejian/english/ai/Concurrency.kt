package app.yejian.english.ai

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

/**
 * 并发护栏（旧7）：单次运行上限 [MAX]，且所有运行共享全局信号量 [GLOBAL_MAX]，
 * 1000 并发不再放行——无论设置里填多大，真实同时在途请求不超过 [GLOBAL_MAX]。
 */
object Concurrency {
    const val MIN = 1
    /** 单次运行并发上限（设置值夹到此）。 */
    const val MAX = 16
    /** 全局同时在途上限（跨所有批量运行共享）。 */
    const val GLOBAL_MAX = 8
    const val DEFAULT = 5
    val PRESETS = listOf(1, 2, 4, 8, 16)
    const val HINT = "1–16，全局同时在途最多 8，遇 429 限流会自动退避重试"
    fun clamp(n: Int): Int = n.coerceIn(MIN, MAX)
    /** 输入框文字 → 并发数（非数字返回 null，超范围夹到 1–16）。 */
    fun parse(s: String): Int? = s.trim().toLongOrNull()?.coerceIn(MIN.toLong(), MAX.toLong())?.toInt()
    fun key(providerId: String, modelId: String) = providerId + "|" + modelId

    /** 全局信号量：ConcurrentRunner 的每个任务都必须先拿到它。 */
    internal val globalSemaphore = Semaphore(GLOBAL_MAX)
}

/** HTTP 失败（带状态码与 Retry-After），供退避重试判断。code = 0 表示网络不通。 */
class AiHttpException(val code: Int, message: String, val retryAfterMs: Long? = null) : IllegalStateException(message)

/** 超时分级（旧12）：按用途分档，禁止一刀切；联网链另有总截止。 */
object AiTimeouts {
    const val CONNECT_MS = 10_000L
    const val LOOKUP_MS = 30_000L
    const val TEXT_MS = 60_000L
    const val OCR_MS = 120_000L
    /** 一次批量/联网链的总截止（毫秒）。 */
    const val BATCH_DEADLINE_MS = 10 * 60_000L

    /** 带总截止执行：超时抛 AiHttpException(0)，已完成的结果由调用方保留。取消原样传播。 */
    suspend fun <T> withDeadline(deadlineMs: Long, what: String = "请求", block: suspend () -> T): T =
        try {
            withTimeout(deadlineMs) { block() }
        } catch (e: TimeoutCancellationException) {
            throw AiHttpException(0, what + "超时（" + deadlineMs / 1000 + " 秒总截止）")
        }
}

object AiDispatch {
    /** 阻塞式 HTTP 调用专用线程池：与全局并发护栏对齐，不再按 1000 并发预留线程。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(Concurrency.GLOBAL_MAX + 24)
    /** OkHttp 异步调度上限与全局护栏对齐（旧值 1024 与护栏矛盾，A 批应把各 client 换到这里）。 */
    fun okDispatcher(): Dispatcher = Dispatcher().apply { maxRequests = Concurrency.GLOBAL_MAX * 2; maxRequestsPerHost = Concurrency.GLOBAL_MAX }
    fun pool(): ConnectionPool = ConnectionPool(Concurrency.GLOBAL_MAX, 5, TimeUnit.MINUTES)

    /** Retry-After 解析：秒数或 HTTP 日期；夹到 0..60 秒。 */
    fun retryAfterMs(header: String?, nowMs: Long = System.currentTimeMillis()): Long? {
        val h = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        // 先夹秒数再乘 1000：避免超大数乘 1000 溢出成负数后被夹成 0。
        h.toLongOrNull()?.let { return it.coerceIn(0L, 60L) * 1000 }
        val date = runCatching {
            java.time.ZonedDateTime.parse(h, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull() ?: return null
        return (date - nowMs).coerceIn(0, 60_000)
    }
}

/**
 * 重试分级（旧11）：只重试真正瞬时的失败——408/429/5xx、连接类 IOException、离线异常；
 * 401/403/400 等不可重试错误与未知异常一律不重试（不再靠消息正则猜 429）。
 * 429 优先按 Retry-After 等待并加抖动；其余指数退避 + 全抖动。
 */
class RetryPolicy(
    val maxRetries: Int = 3,
    val baseDelayMs: Long = 800,
    val maxDelayMs: Long = 15_000,
    val sleep: suspend (Long) -> Unit = { delay(it) },
    private val jitter: (Long) -> Long = { bound -> if (bound <= 0) 0 else Random.nextLong(bound + 1) },
) {
    fun isTransient(e: Throwable): Boolean = when (e) {
        is CancellationException -> false
        is AiHttpException -> e.code == 0 || e.code == 408 || e.code == 429 || e.code in 500..599
        is SocketTimeoutException, is ConnectException, is SocketException, is EOFException -> true
        is app.yejian.english.domain.ai.AiOfflineException -> true
        is IOException -> false // 其余 IO 错误（如协议/证书类）重试无益
        else -> false
    }

    fun backoff(attempt: Int, e: Throwable): Long {
        val retryAfter = (e as? AiHttpException)?.retryAfterMs
        if (retryAfter != null) return retryAfter + jitter(1_000)
        val cap = minOf(maxDelayMs, baseDelayMs shl attempt.coerceAtMost(10))
        return cap / 2 + jitter(cap / 2)
    }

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

/**
 * 并发执行引擎：单次运行 Semaphore(并发数≤16) + 全局 Semaphore(8) 双重护栏；
 * 每项完成立刻回调（取消/超时时已完成的结果保留）。[deadlineMs] 为整批总截止，超时取消未完成项。
 * 注意：不要在 work 内嵌套调用本引擎（全局许可会被外层占满导致内层等待）。
 */
object ConcurrentRunner {
    data class Outcome(val done: Int, val failed: Int, val lastError: String?, val peak: Int, val timedOut: Boolean = false)

    suspend fun <I> run(
        items: List<I>, concurrency: Int, policy: RetryPolicy = RetryPolicy(),
        onEach: suspend (I, Throwable?) -> Unit = { _, _ -> },
        deadlineMs: Long? = AiTimeouts.BATCH_DEADLINE_MS,
        work: suspend (I) -> Unit,
    ): Outcome {
        if (items.isEmpty()) return Outcome(0, 0, null, 0)
        val sem = Semaphore(Concurrency.clamp(concurrency).coerceAtMost(items.size))
        val done = AtomicInteger(); val failed = AtomicInteger(); val last = AtomicReference<String?>(null)
        val inFlight = AtomicInteger(); val peak = AtomicInteger()
        var timedOut = false
        try {
            val body: suspend CoroutineScope.() -> Unit = {
                items.forEach { item -> launch(AiDispatch.io) { sem.withPermit { Concurrency.globalSemaphore.withPermit {
                    val now = inFlight.incrementAndGet(); peak.accumulateAndGet(now) { a, b -> maxOf(a, b) }
                    val err = try { policy.run { work(item) }; null }
                        catch (e: CancellationException) { inFlight.decrementAndGet(); throw e }
                        catch (e: Throwable) { e }
                    inFlight.decrementAndGet()
                    if (err == null) done.incrementAndGet() else { failed.incrementAndGet(); last.set(err.message ?: err.javaClass.simpleName) }
                    onEach(item, err)
                } } } }
            }
            if (deadlineMs != null) withTimeout(deadlineMs) { coroutineScope(body) } else coroutineScope(body)
        } catch (e: TimeoutCancellationException) {
            timedOut = true
            last.compareAndSet(null, "批量总截止超时，未完成项已取消")
        }
        return Outcome(done.get(), failed.get(), last.get(), peak.get(), timedOut)
    }
}
