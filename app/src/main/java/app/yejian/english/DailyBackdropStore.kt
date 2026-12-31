package app.yejian.english

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

data class DailyPhotoMeta(
    val startdate: String,
    val url: String,
    val title: String,
    val copyright: String = "",
)

data class DailyPhotoState(
    val bitmap: ImageBitmap? = null,
    val title: String = "",
    val index: Int = 0,
    val total: Int = 0,
    val fallbackIndex: Int = 0,
    val loading: Boolean = false,
)

/**
 * 每日精选摄影背景缓存与轮换（联网每日自动更新 + 本地磁盘缓存 + 离线内置图无缝兜底）。
 */
class DailyBackdropStore(
    cacheRoot: File,
    private val scope: CoroutineScope,
    private val client: OkHttpClient = defaultClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val todayProvider: () -> LocalDate = { LocalDate.now() },
    private val endpoints: List<Pair<String, String>> = listOf(
        BING_CN_URL to BING_CN_HOST,
        BING_GLOBAL_URL to BING_GLOBAL_HOST,
    ),
    private val decodeBitmap: (File) -> ImageBitmap? = ::decodeSampledImageBitmap,
) {
    private val dir = File(cacheRoot, "daily-backdrop")
    private val metaFile = File(dir, "meta.json")
    private val mutex = Mutex()

    private val _state = MutableStateFlow(DailyPhotoState())
    val state: StateFlow<DailyPhotoState> = _state.asStateFlow()

    private var cachedDay: String = ""
    private var items: List<DailyPhotoMeta> = emptyList()
    private var activeIndex: Int = 0
    private var loadedFromDisk = false

    fun refreshIfNeeded() {
        scope.launch { refreshIfNeededSuspend() }
    }

    suspend fun refreshIfNeededSuspend() {
        mutex.withLock {
            val todayKey = dayKey(todayProvider())
            if (!loadedFromDisk) {
                loadMetaFromDisk()
                loadedFromDisk = true
                hydrateActiveBitmapLocked()
            }
            if (cachedDay == todayKey && items.isNotEmpty()) {
                if (_state.value.bitmap == null) {
                    ensureAndEmitActiveLocked()
                }
                return
            }

            _state.update { it.copy(loading = true) }
            val fetched = withContext(ioDispatcher) { fetchRemoteList() }
            if (fetched.isNotEmpty()) {
                val isNewDay = cachedDay != todayKey
                items = fetched
                cachedDay = todayKey
                activeIndex = if (isNewDay) 0 else activeIndex.coerceIn(0, items.lastIndex)
                saveMetaToDisk()
                ensureAndEmitActiveLocked()
            } else {
                // 离线或接口失败：静默保留已有缓存或回退本地内置摄影图
                if (items.isNotEmpty() && _state.value.bitmap == null) {
                    hydrateActiveBitmapLocked()
                }
                _state.update {
                    it.copy(
                        total = items.size,
                        index = if (items.isEmpty()) 0 else activeIndex.coerceIn(0, items.lastIndex),
                        loading = false,
                    )
                }
            }
        }
    }

    fun nextPhoto() {
        scope.launch { nextPhotoSuspend() }
    }

    suspend fun nextPhotoSuspend() {
        mutex.withLock {
            if (!loadedFromDisk) {
                loadMetaFromDisk()
                loadedFromDisk = true
            }
            if (items.isEmpty()) {
                _state.update {
                    it.copy(
                        fallbackIndex = nextIndex(it.fallbackIndex, LOCAL_FALLBACK_COUNT),
                        loading = false,
                    )
                }
                return
            }
            activeIndex = nextIndex(activeIndex, items.size)
            saveMetaToDisk()
            _state.update { it.copy(loading = true) }
            ensureAndEmitActiveLocked()
        }
    }

    private suspend fun hydrateActiveBitmapLocked() {
        if (items.isEmpty()) return
        val idx = activeIndex.coerceIn(0, items.lastIndex)
        val item = items[idx]
        val file = imageFileFor(item)
        if (file.isFile && file.length() > 0L) {
            val bmp = withContext(ioDispatcher) { runCatching { decodeBitmap(file) }.getOrNull() }
            if (bmp != null) {
                _state.update {
                    it.copy(
                        bitmap = bmp,
                        title = item.title,
                        index = idx,
                        total = items.size,
                        loading = false,
                    )
                }
            }
        }
    }

    private suspend fun ensureAndEmitActiveLocked() {
        if (items.isEmpty()) {
            _state.update { it.copy(loading = false) }
            return
        }
        val idx = activeIndex.coerceIn(0, items.lastIndex)
        val item = items[idx]
        val file = imageFileFor(item)
        val bmp = withContext(ioDispatcher) {
            if (!file.isFile || file.length() == 0L) {
                downloadToFile(item.url, file)
                pruneOldImages()
            }
            if (file.isFile && file.length() > 0L) {
                runCatching { decodeBitmap(file) }.getOrNull()
            } else {
                null
            }
        }
        _state.update { prev ->
            prev.copy(
                bitmap = bmp ?: prev.bitmap,
                title = if (bmp != null) item.title else prev.title,
                index = idx,
                total = items.size,
                fallbackIndex = if (bmp == null) nextIndex(prev.fallbackIndex, LOCAL_FALLBACK_COUNT) else prev.fallbackIndex,
                loading = false,
            )
        }
    }

    private fun fetchRemoteList(): List<DailyPhotoMeta> {
        for ((url, host) in endpoints) {
            val body = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "YejianEnglish/1.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else resp.body?.string()
                }
            }.getOrNull()
            if (!body.isNullOrBlank()) {
                val parsed = parseBingJson(body, host)
                if (parsed.isNotEmpty()) return parsed
            }
        }
        return emptyList()
    }

    private fun downloadToFile(url: String, dest: File): Boolean = runCatching {
        dir.mkdirs()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "YejianEnglish/1.0")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching false
            val bytes = resp.body?.bytes() ?: return@runCatching false
            if (bytes.isEmpty()) return@runCatching false
            val tmp = File(dir, dest.name + ".tmp")
            tmp.writeBytes(bytes)
            if (dest.exists()) dest.delete()
            tmp.renameTo(dest)
        }
    }.getOrDefault(false)

    private fun imageFileFor(meta: DailyPhotoMeta): File {
        val safeName = meta.startdate.replace(Regex("[^0-9A-Za-z_-]"), "").ifBlank {
            Math.floorMod(meta.url.hashCode(), 100_000).toString()
        }
        return File(dir, "$safeName.jpg")
    }

    private fun pruneOldImages() {
        runCatching {
            val jpgs = dir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") } ?: return
            if (jpgs.size <= MAX_CACHED_IMAGES) return
            jpgs.sortedByDescending { it.lastModified() }
                .drop(MAX_CACHED_IMAGES)
                .forEach { it.delete() }
        }
    }

    private fun loadMetaFromDisk() {
        runCatching {
            if (!metaFile.isFile) return
            val root = Json.parseToJsonElement(metaFile.readText()).jsonObject
            cachedDay = root["fetchedDay"]?.jsonPrimitive?.contentOrNull.orEmpty()
            activeIndex = root["activeIndex"]?.jsonPrimitive?.intOrNull ?: 0
            val arr = root["items"]?.jsonArray ?: JsonArray(emptyList())
            items = arr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val startdate = obj["startdate"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val url = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val copyright = obj["copyright"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (url.isBlank()) null else DailyPhotoMeta(startdate, url, title, copyright)
            }
            if (items.isNotEmpty()) {
                activeIndex = activeIndex.coerceIn(0, items.lastIndex)
            } else {
                activeIndex = 0
            }
        }
    }

    private fun saveMetaToDisk() {
        runCatching {
            dir.mkdirs()
            val payload = buildJsonObject {
                put("fetchedDay", cachedDay)
                put("activeIndex", activeIndex)
                put("items", buildJsonArray {
                    for (item in items) {
                        add(buildJsonObject {
                            put("startdate", item.startdate)
                            put("url", item.url)
                            put("title", item.title)
                            put("copyright", item.copyright)
                        })
                    }
                })
            }.toString()
            metaFile.writeText(payload)
        }
    }

    companion object {
        const val BING_CN_HOST = "https://cn.bing.com"
        const val BING_GLOBAL_HOST = "https://www.bing.com"
        const val BING_CN_URL = "$BING_CN_HOST/HPImageArchive.aspx?format=js&idx=0&n=8&mkt=zh-CN"
        const val BING_GLOBAL_URL = "$BING_GLOBAL_HOST/HPImageArchive.aspx?format=js&idx=0&n=8&mkt=en-US"
        const val MAX_CACHED_IMAGES = 10
        const val LOCAL_FALLBACK_COUNT = 6

        private val DAY_FMT = DateTimeFormatter.ofPattern("yyyyMMdd")

        fun dayKey(date: LocalDate = LocalDate.now()): String = date.format(DAY_FMT)

        fun nextIndex(current: Int, total: Int): Int {
            if (total <= 0) return 0
            return Math.floorMod(current + 1, total)
        }

        fun dailyRotationIndex(dayOfYear: Int, total: Int): Int {
            if (total <= 0) return 0
            return Math.floorMod(dayOfYear, total)
        }

        fun normalizeBingUrl(rawUrl: String, baseHost: String = BING_CN_HOST): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) {
                return trimmed
            }
            val cleanHost = baseHost.trimEnd('/')
            return if (trimmed.startsWith("/")) "$cleanHost$trimmed" else "$cleanHost/$trimmed"
        }

        fun parseBingJson(json: String, baseHost: String = BING_CN_HOST): List<DailyPhotoMeta> {
            if (json.isBlank()) return emptyList()
            return runCatching {
                val root = Json.parseToJsonElement(json).jsonObject
                val arr = root["images"]?.jsonArray ?: return@runCatching emptyList()
                arr.mapNotNull { el ->
                    val obj = el as? JsonObject ?: return@mapNotNull null
                    val rawUrl = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val url = normalizeBingUrl(rawUrl, baseHost)
                    if (url.isBlank()) return@mapNotNull null
                    val startdate = obj["startdate"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val copyright = obj["copyright"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val rawTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val title = rawTitle.ifBlank {
                        copyright.substringBefore("(").trim()
                    }
                    DailyPhotoMeta(
                        startdate = startdate.ifBlank { Math.floorMod(url.hashCode(), 100_000).toString() },
                        url = url,
                        title = title,
                        copyright = copyright,
                    )
                }
            }.getOrDefault(emptyList())
        }

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()

        private fun decodeSampledImageBitmap(file: File): ImageBitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            val maxDim = 1366
            while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
        }
    }
}
