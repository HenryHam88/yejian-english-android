package app.yejian.english.domain.game

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

@Serializable
data class TrustedTimeState(
    val netEpochMs: Long = 0L,
    val netElapsedMs: Long = 0L,
    val maxTrustedMs: Long = 0L,
    val bootCount: Int = -1,
    val verifiedBoot: Boolean = false,
)

data class ClockReading(
    val epochMs: Long,
    val trusted: Boolean,
)

/**
 * Trusted wall clock backed by a network timestamp anchor + monotonic uptime.
 * - While the device has not rebooted since the last network sync, elapsed time is derived
 *   from (netEpochMs + elapsedMs - netElapsedMs), ignoring manual system clock changes.
 * - After an offline reboot, falls back to the device clock clamped to at least maxTrustedMs,
 *   and marks readings as unverified so forward-tampered reviews can be reverted on next sync.
 */
class TrustedClock(
    private val wallClock: () -> Long = { System.currentTimeMillis() },
    private val elapsedClock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val bootCountProvider: () -> Int = { -1 },
    val networkFetcher: (suspend () -> Long?)? = null,
) {
    @Volatile
    private var state: TrustedTimeState = TrustedTimeState()

    @Volatile
    private var lastSyncElapsedMs: Long = Long.MIN_VALUE

    @Synchronized
    fun snapshot(): TrustedTimeState = state

    @Synchronized
    fun restore(saved: TrustedTimeState?) {
        if (saved == null) return
        val curElapsed = elapsedClock()
        val curBoot = bootCountProvider()
        val rebooted = isRebooted(saved, curElapsed, curBoot)
        state = if (rebooted) saved.copy(verifiedBoot = false) else saved
    }

    @Synchronized
    fun now(): ClockReading {
        val wall = wallClock()
        val elapsed = elapsedClock()
        val boot = bootCountProvider()
        val s = state
        if (s.netEpochMs > 0L && s.verifiedBoot && !isRebooted(s, elapsed, boot)) {
            val delta = (elapsed - s.netElapsedMs).coerceAtLeast(0L)
            val computed = maxOf(s.netEpochMs + delta, s.maxTrustedMs)
            if (computed > s.maxTrustedMs) {
                state = s.copy(maxTrustedMs = computed)
            }
            return ClockReading(computed, trusted = true)
        }
        // Rebooted while offline or never synced yet: cannot trust uptime anchor.
        if (s.verifiedBoot) {
            state = s.copy(verifiedBoot = false)
        }
        val clamped = if (s.maxTrustedMs > 0L && wall < s.maxTrustedMs) s.maxTrustedMs else wall
        return ClockReading(clamped, trusted = false)
    }

    @Synchronized
    fun onNetworkTime(netEpochMs: Long): TrustedTimeState {
        if (netEpochMs <= 0L) return state
        val elapsed = elapsedClock()
        val boot = bootCountProvider()
        val next = TrustedTimeState(
            netEpochMs = netEpochMs,
            netElapsedMs = elapsed,
            maxTrustedMs = maxOf(state.maxTrustedMs, netEpochMs),
            bootCount = boot,
            verifiedBoot = true,
        )
        state = next
        lastSyncElapsedMs = elapsed
        return next
    }

    fun shouldSync(minIntervalMs: Long = 5 * 60_000L): Boolean {
        val s = state
        if (!s.verifiedBoot || s.netEpochMs <= 0L) return true
        val elapsed = elapsedClock()
        if (lastSyncElapsedMs == Long.MIN_VALUE || elapsed < lastSyncElapsedMs) return true
        return elapsed - lastSyncElapsedMs >= minIntervalMs
    }

    suspend fun syncFromNetwork(force: Boolean = false): Long? {
        val fetcher = networkFetcher ?: return null
        if (!force && !shouldSync()) return null
        val netMs = runCatching { fetcher() }.getOrNull() ?: return null
        if (netMs <= 0L) return null
        onNetworkTime(netMs)
        return netMs
    }

    private fun isRebooted(s: TrustedTimeState, curElapsed: Long, curBoot: Int): Boolean {
        if (s.bootCount >= 0 && curBoot >= 0 && curBoot != s.bootCount) return true
        if (curElapsed < s.netElapsedMs) return true
        return false
    }

    companion object {
        const val KV_KEY = "game:trusted_time"
        fun encode(state: TrustedTimeState): String =
            GameJson.json.encodeToString(TrustedTimeState.serializer(), state)
        fun decode(raw: String?): TrustedTimeState? =
            if (raw.isNullOrBlank()) null
            else runCatching { GameJson.json.decodeFromString(TrustedTimeState.serializer(), raw) }.getOrNull()
    }
}

object NetworkTimeFetcher {
    private val endpoints = listOf(
        "https://www.baidu.com",
        "https://www.qq.com",
        "https://www.aliyun.com",
        "https://www.cloudflare.com",
        "https://connectivitycheck.gstatic.com/generate_204",
    )

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    suspend fun fetchEpochMs(): Long? = withContext(Dispatchers.IO) {
        for (url in endpoints) {
            val ms = fetchFromUrl(url)
            if (ms != null && ms > 1_577_836_800_000L) return@withContext ms
        }
        null
    }

    private fun fetchFromUrl(url: String): Long? = runCatching {
        val req = Request.Builder().url(url).head().build()
        client.newCall(req).execute().use { resp ->
            val dateHeader = resp.header("Date") ?: return@use null
            ZonedDateTime.parse(dateHeader, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }
    }.getOrNull()
}
