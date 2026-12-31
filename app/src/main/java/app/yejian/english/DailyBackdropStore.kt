package app.yejian.english

import android.content.Context
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID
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
    val photos: List<BackdropPhoto> = emptyList(),
    val current: BackdropPhoto? = null,
    val date: LocalDate = LocalDate.now(),
    val pinned: Boolean = false,
) {
    /** Slot 0 is the primary photo. Every secondary slot differs from the primary photo. */
    fun photoForSlot(slot: Int): BackdropPhoto {
        val localBase = DailyBackdropStore.dailyRotationIndex(date.dayOfYear + fallbackIndex, LocalBackdrops.all.size)
        val primary = current ?: LocalBackdrops.photo(localBase)
        if (slot == 0) return primary

        if (photos.isNotEmpty() && (primary.localKey.isBlank() || pinned)) {
            val primaryPos = photos.indexOfFirst { it.id == primary.id }
            val start = if (primaryPos >= 0) primaryPos else index
            val candidates = photos.indices
                .map { photos[Math.floorMod(start + 1 + it, photos.size)] }
                .distinctBy { it.id }
                .filter { it.id != primary.id }
            if (candidates.isNotEmpty()) {
                return candidates[Math.floorMod(slot - 1, candidates.size)]
            }
        }
        val locals = LocalBackdrops.all.map { it.photo() }
        val primaryLocal = locals.indexOfFirst { it.id == primary.id }
        val start = if (primaryLocal >= 0) primaryLocal else localBase
        val candidates = (1 until locals.size).map { locals[Math.floorMod(start + it, locals.size)] }
            .filter { it.id != primary.id }
        return candidates[Math.floorMod(slot - 1, candidates.size)]
    }

    fun fallbackForSlot(slot: Int): BackdropPhoto {
        val selected = photoForSlot(slot)
        if (selected.localKey.isNotBlank()) return selected
        val localBase = DailyBackdropStore.dailyRotationIndex(date.dayOfYear + fallbackIndex, LocalBackdrops.all.size)
        return LocalBackdrops.photo(localBase + slot)
    }
}

/** 每日精选摄影：每日联网更新、多图磁盘缓存、内置图片离线兜底。 */
class DailyBackdropStore(
    cacheRoot: File,
    private val scope: CoroutineScope,
    private val client: OkHttpClient = defaultDailyBackdropClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val todayProvider: () -> LocalDate = { LocalDate.now() },
    private val endpoints: List<Pair<String, String>> = listOf(
        BING_CN_URL to BING_CN_HOST,
        BING_GLOBAL_URL to BING_GLOBAL_HOST,
    ),
    private val decodeBitmap: ((File) -> ImageBitmap?)? = null,
    context: Context? = null,
    durableRoot: File = context?.filesDir ?: File(cacheRoot.parentFile ?: cacheRoot, cacheRoot.name + "-saved-backdrops"),
    localImageBytes: ((BackdropPhoto) -> ByteArray)? = null,
) {
    private val appContext = context?.applicationContext ?: context
    private val dir = File(cacheRoot, "daily-backdrop")
    private val metaFile = File(dir, "meta.json")
    private val pinnedDir = File(durableRoot, "pinned-backdrop")
    private val pinnedMeta = File(pinnedDir, "current.json")
    private val mutex = Mutex()
    private val fileLock = Any()
    private val snapshotLock = Any()

    val favoriteStore = FavoriteBackdropStore(File(durableRoot, "favorite-backdrops")) { photo ->
        when {
            localImageBytes != null -> localImageBytes(photo)
            appContext != null -> BackdropImages.localBytes(appContext, photo)
            else -> throw IOException("无法读取内置图片")
        }
    }
    val favorites = favoriteStore.favorites

    private val _state = MutableStateFlow(DailyPhotoState(date = todayProvider()))
    val state: StateFlow<DailyPhotoState> = _state.asStateFlow()
    private val _photos = MutableStateFlow<List<BackdropPhoto>>(emptyList())
    val photos: StateFlow<List<BackdropPhoto>> = _photos.asStateFlow()

    private var cachedDay = ""
    private var offlineDay = ""
    @Volatile private var items: List<DailyPhotoMeta> = emptyList()
    private var activeIndex = 0
    private var fallbackIndex = 0
    private var loadedFromDisk = false
    private var pinned: BackdropPhoto? = null

    private val jobLock = Any()
    private var prefetchJob: Job? = null
    private var prefetchRunning = false
    private var prefetchPending = false
    @Volatile private var lastPrefetchFailure = 0L

    private val memory = object {
        private val maxBytes = 20L * 1024 * 1024
        private var used = 0L
        private val map = LinkedHashMap<String, ImageBitmap>(16, 0.75f, true)
        private fun cost(b: ImageBitmap) = maxOf(1L, b.width.toLong() * b.height.toLong() * 4L)
        @Synchronized fun get(key: String): ImageBitmap? = map[key]
        @Synchronized fun put(key: String, value: ImageBitmap) {
            map.remove(key)?.let { used -= cost(it) }
            val c = cost(value)
            if (c > maxBytes) return
            map[key] = value
            used += c
            val it = map.entries.iterator()
            while (used > maxBytes && it.hasNext()) {
                val e = it.next()
                used -= cost(e.value)
                it.remove()
            }
        }
        @Synchronized fun removePrefix(prefix: String) {
            val it = map.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.key.startsWith(prefix)) {
                    used -= cost(e.value)
                    it.remove()
                }
            }
        }
    }

    private fun memoryKey(photo: BackdropPhoto, thumbnail: Boolean): String =
        (photo.file?.absolutePath ?: ("resource:" + photo.localKey)) + if (thumbnail) "#thumb" else "#full"

    fun cachedBitmap(photo: BackdropPhoto, thumbnail: Boolean = false): ImageBitmap? =
        memory.get(memoryKey(photo, thumbnail))

    suspend fun loadBitmap(photo: BackdropPhoto, thumbnail: Boolean = false): ImageBitmap? {
        cachedBitmap(photo, thumbnail)?.let { return it }
        return withContext(ioDispatcher) { decodeLocked(photo, thumbnail) }
    }

    private val decodeLock = Mutex()

    private suspend fun decodeLocked(photo: BackdropPhoto, thumbnail: Boolean): ImageBitmap? {
        cachedBitmap(photo, thumbnail)?.let { return it }
        return decodeLock.withLock {
            cachedBitmap(photo, thumbnail) ?: safeDecode(photo, thumbnail)
        }
    }

    private fun safeDecode(photo: BackdropPhoto, thumbnail: Boolean): ImageBitmap? {
        val key = memoryKey(photo, thumbnail)
        memory.get(key)?.let { return it }
        val bmp = try {
            val f = photo.file
            when {
                f != null -> {
                    if (!f.isFile) null
                    else if (decodeBitmap != null) decodeBitmap.invoke(f)
                    else BackdropImages.decode(f, if (thumbnail) 480 else 1366)
                }
                photo.localKey.isNotBlank() && appContext != null ->
                    BackdropImages.decodeResource(appContext, photo.localRes, if (thumbnail) 480 else 1366)
                else -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
        if (bmp != null) memory.put(key, bmp)
        return bmp
    }

    fun photoForSlot(slot: Int): BackdropPhoto = state.value.photoForSlot(slot)

    fun refreshIfNeeded() {
        scope.launch { refreshIfNeededSuspend() }
    }

    fun loadSaved() {
        scope.launch(ioDispatcher) {
            try { favoriteStore.list() } catch (_: Exception) {}
        }
    }

    private fun ensureDisk() {
        if (loadedFromDisk) return
        loadMetaFromDisk()
        loadPinned()
        runCatching { favoriteStore.list() }
        loadedFromDisk = true
        publish(loading = false)
    }

    suspend fun refreshIfNeededSuspend() = withContext(ioDispatcher) {
        mutex.withLock {
            try {
                ensureDisk()
                val today = todayProvider()
                val todayKey = dayKey(today)
                if (cachedDay == todayKey && items.isNotEmpty()) {
                    val active = items.getOrNull(activeIndex)
                    if (active != null && !exists(imageFileFor(active)) && canRetry()) {
                        download(active)
                    }
                    publish(loading = false)
                    schedulePrefetch()
                    return@withLock
                }

                _state.update { it.copy(loading = true) }
                val fetched = fetchRemoteList().distinctBy { imageFileFor(it).name }.take(8)
                if (fetched.isNotEmpty()) {
                    val isNewDay = cachedDay != todayKey
                    synchronized(fileLock) {
                        items = fetched
                        cachedDay = todayKey
                        offlineDay = ""
                        activeIndex = if (isNewDay) 0 else activeIndex.coerceIn(0, items.lastIndex)
                        if (isNewDay) fallbackIndex = 0
                        manualLocal = false
                        saveMetaToDisk()
                        pruneOldImages()
                    }
                    lastPrefetchFailure = 0L
                    if (!exists(imageFileFor(items[activeIndex]))) {
                        if (!download(items[activeIndex])) lastPrefetchFailure = System.currentTimeMillis()
                    }
                    publish(loading = false)
                    schedulePrefetch(force = true)
                } else {
                    // 离线时也按日期轮换已有缓存，同时保留重新联网后获取当天图片的机会。
                    if (offlineDay != todayKey) {
                        if (items.isNotEmpty()) {
                            val previous = parseDay(offlineDay.ifBlank { cachedDay })
                            val elapsed = if (previous == null) 1 else ChronoUnit.DAYS.between(previous, today).toInt()
                            if (elapsed > 0) activeIndex = Math.floorMod(activeIndex + elapsed, items.size)
                            offlineDay = todayKey
                            saveMetaToDisk()
                        }
                        fallbackIndex = 0
                    }
                    publish(loading = false)
                    if (items.isNotEmpty() && items.any { !exists(imageFileFor(it)) }) {
                        // Do not start eight downloads immediately after the metadata request failed.
                        lastPrefetchFailure = System.currentTimeMillis()
                    }
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(loading = false) }
                throw e
            } catch (_: Exception) {
                runCatching { publish(loading = false) }
                _state.update { it.copy(loading = false) }
            }
        }
    }

    private fun canRetry(): Boolean =
        lastPrefetchFailure == 0L || System.currentTimeMillis() - lastPrefetchFailure > 30_000L

    private fun schedulePrefetch(force: Boolean = false) {
        val snapshot = items
        if (snapshot.none { !exists(imageFileFor(it)) }) return
        if (!force && !canRetry()) return
        synchronized(jobLock) {
            if (prefetchRunning) {
                if (force) prefetchPending = true
                return
            }
            prefetchRunning = true
            prefetchJob = scope.launch(ioDispatcher) {
                var completedNormally = false
                try {
                    var again = true
                    while (again) {
                        try {
                            prefetchMissing()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            lastPrefetchFailure = System.currentTimeMillis()
                        }
                        synchronized(jobLock) {
                            again = prefetchPending
                            prefetchPending = false
                            if (!again) {
                                prefetchRunning = false
                                completedNormally = true
                            }
                        }
                    }
                } finally {
                    if (!completedNormally) synchronized(jobLock) {
                        prefetchRunning = false
                        prefetchPending = false
                    }
                }
            }
        }
    }

    private fun prefetchMissing() {
        val snapshot = items
        for (item in snapshot) {
            if (items !== snapshot) return
            if (exists(imageFileFor(item))) continue
            if (!download(item)) {
                lastPrefetchFailure = System.currentTimeMillis()
                // Continue with other images only if the network is otherwise usable.
                if (!networkResponsive) return
            } else {
                publish(loading = _state.value.loading)
            }
        }
    }

    suspend fun awaitPrefetch() {
        while (true) {
            val job = synchronized(jobLock) { prefetchJob } ?: return
            job.join()
            if (synchronized(jobLock) { prefetchJob === job }) return
        }
    }

    fun nextPhoto() {
        scope.launch { nextPhotoSuspend() }
    }

    suspend fun nextPhotoSuspend() = withContext(ioDispatcher) {
        mutex.withLock {
            try {
                ensureDisk()
                val wasPinned = pinned
                if (wasPinned != null) {
                    clearPinned()
                    val pos = items.indexOfFirst { onlineId(it) == wasPinned.id }
                    if (pos >= 0) activeIndex = pos
                }
                if (items.isEmpty()) {
                    fallbackIndex = nextIndex(fallbackIndex, LOCAL_FALLBACK_COUNT)
                    publish(loading = false)
                    return@withLock
                }

                _state.update { it.copy(loading = true) }
                val wanted = nextIndex(activeIndex, items.size)
                val item = items[wanted]
                val ok = exists(imageFileFor(item)) || (canRetry() && download(item).also {
                    if (!it && !networkResponsive) lastPrefetchFailure = System.currentTimeMillis()
                })
                if (ok) {
                    activeIndex = wanted
                } else {
                    // 离线时依次切换已缓存的图片；没有其他缓存则切换内置图片。
                    val cached = items.indices.map { Math.floorMod(wanted + it, items.size) }
                        .filter { exists(imageFileFor(items[it])) }
                    if (cached.any { it != activeIndex }) {
                        activeIndex = cached.first { it != activeIndex }
                        manualLocal = false
                    } else {
                        manualLocal = true
                        fallbackIndex = nextIndex(fallbackIndex, LOCAL_FALLBACK_COUNT)
                    }
                }
                if (ok) manualLocal = false
                saveMetaToDisk()
                publish(loading = false)
            } catch (e: CancellationException) {
                _state.update { it.copy(loading = false) }
                throw e
            } catch (_: Exception) {
                runCatching { publish(loading = false) }
                _state.update { it.copy(loading = false) }
            }
        }
    }

    private var manualLocal = false

    suspend fun toggleFavorite(photo: BackdropPhoto): Boolean = withContext(ioDispatcher) {
        synchronized(fileLock) { favoriteStore.toggle(photo) }
    }

    suspend fun removeFavorite(id: String): Boolean = withContext(ioDispatcher) {
        synchronized(fileLock) { favoriteStore.remove(id) }
    }

    suspend fun imageBytes(photo: BackdropPhoto): ByteArray = withContext(ioDispatcher) {
        synchronized(fileLock) { favoriteStore.bytesOf(photo) }
    }

    suspend fun setPrimary(photo: BackdropPhoto): Boolean = withContext(ioDispatcher) {
        mutex.withLock {
            try {
                ensureDisk()
                val bytes = synchronized(fileLock) { favoriteStore.bytesOf(photo) }
                val ext = if (photo.mime == "image/webp") "webp" else "jpg"
                val dest = File(pinnedDir, UUID.randomUUID().toString() + "." + ext)
                writeBackdropFile(dest, bytes)
                val saved = photo.copy(file = dest)
                val bmp = safeDecode(saved, false)
                if (bmp == null && decodeBitmap == null) {
                    dest.delete()
                    throw IOException("无法读取图片")
                }
                val json = buildJsonObject {
                    put("id", saved.id)
                    put("title", saved.title)
                    put("copyright", saved.copyright)
                    put("file", dest.name)
                    put("localKey", saved.localKey)
                    put("mime", saved.mime)
                }
                try {
                    writeBackdropFile(pinnedMeta, json.toString().toByteArray(Charsets.UTF_8))
                } catch (e: Exception) {
                    dest.delete()
                    throw e
                }
                pinned = saved
                manualLocal = false
                pinnedDir.listFiles()?.filter { it.isFile && it.name != pinnedMeta.name && it != dest }?.forEach { it.delete() }
                publish(loading = false)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
    }

    suspend fun resumeDailyRotation() = withContext(ioDispatcher) {
        mutex.withLock {
            ensureDisk()
            clearPinned()
            manualLocal = false
            publish(loading = false)
        }
    }

    private fun loadPinned() {
        runCatching {
            if (!pinnedMeta.isFile) return
            val o = Json.parseToJsonElement(pinnedMeta.readText()).jsonObject
            fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull.orEmpty()
            val name = s("file")
            if (name.isBlank() || File(name).name != name) return
            val f = File(pinnedDir, name)
            if (exists(f) && s("id").isNotBlank()) {
                pinned = BackdropPhoto(s("id"), s("title"), s("copyright"), f, s("localKey"), s("mime").ifBlank { "image/jpeg" })
            }
        }
    }

    private fun clearPinned() {
        if (pinnedMeta.exists() && !pinnedMeta.delete()) throw IOException("无法恢复每日更新")
        val old = pinned
        pinned = null
        old?.file?.delete()
    }

    private fun publish(loading: Boolean) {
        synchronized(snapshotLock) {
            val list = items
            val available = list.mapNotNull { m -> imageFileFor(m).takeIf { exists(it) }?.let { toPhoto(m, it) } }
            val today = todayProvider()
            var primary: BackdropPhoto? = pinned
            var primaryBitmap: ImageBitmap? = primary?.let { safeDecode(it, false) }
            if (primary != null && primaryBitmap == null) primary = null

            if (primary == null && !manualLocal && list.isNotEmpty()) {
                val idx = activeIndex.coerceIn(0, list.lastIndex)
                val active = available.firstOrNull { it.id == onlineId(list[idx]) }
                if (active != null) {
                    primaryBitmap = safeDecode(active, false)
                    if (primaryBitmap != null) primary = active
                }
                if (primary == null) {
                    for (candidate in available) {
                        val b = safeDecode(candidate, false)
                        if (b != null) {
                            primary = candidate
                            primaryBitmap = b
                            break
                        }
                    }
                }
            }
            if (primary == null) {
                primary = LocalBackdrops.photo(DailyBackdropStore.dailyRotationIndex(today.dayOfYear + fallbackIndex, LOCAL_FALLBACK_COUNT))
                primaryBitmap = safeDecode(primary, false)
            }
            _photos.value = available
            _state.value = DailyPhotoState(
                bitmap = primaryBitmap,
                title = primary.title,
                index = if (list.isEmpty()) 0 else activeIndex.coerceIn(0, list.lastIndex),
                total = list.size,
                fallbackIndex = fallbackIndex,
                loading = loading,
                photos = available,
                current = primary,
                date = today,
                pinned = pinned != null,
            )
        }
    }

    private fun fetchRemoteList(): List<DailyPhotoMeta> {
        for ((url, host) in endpoints) {
            val body = runCatching {
                val req = Request.Builder().url(url).header("User-Agent", "YejianEnglish/1.0").build()
                client.newCall(req).execute().use { resp -> if (!resp.isSuccessful) null else resp.body?.string() }
            }.getOrNull()
            if (!body.isNullOrBlank()) {
                val parsed = parseBingJson(body, host)
                if (parsed.isNotEmpty()) return parsed
            }
        }
        return emptyList()
    }

    @Volatile private var networkResponsive = true

    private fun download(item: DailyPhotoMeta): Boolean {
        val dest = imageFileFor(item)
        synchronized(downloadLock) {
            if (exists(dest)) return true
            val smaller = preferredDownloadUrl(item.url)
            var bytes = fetchImage(smaller)
            if (bytes == null && smaller != item.url && networkResponsive) bytes = fetchImage(item.url)
            if (bytes == null) return false
            return try {
                synchronized(fileLock) {
                    writeBackdropFile(dest, bytes)
                    memory.removePrefix(dest.absolutePath + "#")
                    pruneOldImages()
                }
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private val downloadLock = Any()

    private fun fetchImage(url: String): ByteArray? {
        return try {
            val req = Request.Builder().url(url).header("User-Agent", "YejianEnglish/1.0").build()
            client.newCall(req).execute().use { resp ->
                networkResponsive = true
                if (!resp.isSuccessful) return@use null
                val body = resp.body ?: return@use null
                if (body.contentLength() > MAX_IMAGE_BYTES) return@use null
                val out = java.io.ByteArrayOutputStream()
                body.byteStream().use { input ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        if (out.size() > MAX_IMAGE_BYTES) return@use null
                    }
                }
                val bytes = out.toByteArray()
                if (bytes.isEmpty()) return@use null
                if (decodeBitmap == null) {
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use null
                }
                bytes
            }
        } catch (_: IOException) {
            networkResponsive = false
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun exists(f: File) = f.isFile && f.length() > 0L

    private fun onlineId(meta: DailyPhotoMeta) = "bing-" + imageFileFor(meta).name.removeSuffix(".jpg")

    private fun toPhoto(meta: DailyPhotoMeta, file: File) =
        BackdropPhoto(onlineId(meta), meta.title, meta.copyright, file)

    private fun imageFileFor(meta: DailyPhotoMeta): File {
        val safeName = meta.startdate.replace(Regex("[^0-9A-Za-z_-]"), "").ifBlank {
            Math.floorMod(meta.url.hashCode(), 100_000).toString()
        }
        return File(dir, "$safeName.jpg")
    }

    private fun pruneOldImages() {
        synchronized(fileLock) {
            runCatching {
                val jpgs = dir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") } ?: return
                if (jpgs.size <= MAX_CACHED_IMAGES) return
                val protected = items.map { imageFileFor(it).name }.toSet()
                jpgs.sortedWith(
                    compareByDescending<File> { it.name in protected }.thenByDescending { it.lastModified() }
                ).drop(MAX_CACHED_IMAGES).forEach {
                    it.delete()
                    memory.removePrefix(it.absolutePath + "#")
                }
            }
        }
    }

    private fun loadMetaFromDisk() {
        runCatching {
            if (!metaFile.isFile) return
            val root = Json.parseToJsonElement(metaFile.readText()).jsonObject
            cachedDay = root["fetchedDay"]?.jsonPrimitive?.contentOrNull.orEmpty()
            offlineDay = root["offlineDay"]?.jsonPrimitive?.contentOrNull.orEmpty()
            activeIndex = root["activeIndex"]?.jsonPrimitive?.intOrNull ?: 0
            val arr = root["items"]?.jsonArray ?: JsonArray(emptyList())
            items = arr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val startdate = obj["startdate"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val url = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val copyright = obj["copyright"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (url.isBlank()) null else DailyPhotoMeta(startdate, url, title, copyright)
            }.distinctBy { imageFileFor(it).name }.take(8)
            activeIndex = if (items.isNotEmpty()) activeIndex.coerceIn(0, items.lastIndex) else 0
        }
    }

    private fun saveMetaToDisk() {
        runCatching {
            val payload = buildJsonObject {
                put("fetchedDay", cachedDay)
                put("offlineDay", offlineDay)
                put("activeIndex", activeIndex)
                put("items", buildJsonArray {
                    for (item in items) add(buildJsonObject {
                        put("startdate", item.startdate)
                        put("url", item.url)
                        put("title", item.title)
                        put("copyright", item.copyright)
                    })
                })
            }.toString()
            app.yejian.english.writeBackdropFile(metaFile, payload.toByteArray(Charsets.UTF_8))
        }
    }

    companion object {
        const val BING_CN_HOST = "https://cn.bing.com"
        const val BING_GLOBAL_HOST = "https://www.bing.com"
        const val BING_CN_URL = "$BING_CN_HOST/HPImageArchive.aspx?format=js&idx=0&n=8&mkt=zh-CN"
        const val BING_GLOBAL_URL = "$BING_GLOBAL_HOST/HPImageArchive.aspx?format=js&idx=0&n=8&mkt=en-US"
        const val MAX_CACHED_IMAGES = 10
        const val LOCAL_FALLBACK_COUNT = 6
        private const val MAX_IMAGE_BYTES = 12 * 1024 * 1024

        private val DAY_FMT = DateTimeFormatter.ofPattern("yyyyMMdd")

        fun dayKey(date: LocalDate = LocalDate.now()): String = date.format(DAY_FMT)
        private fun parseDay(value: String): LocalDate? = runCatching { LocalDate.parse(value, DAY_FMT) }.getOrNull()

        fun nextIndex(current: Int, total: Int): Int {
            if (total <= 0) return 0
            return Math.floorMod(current + 1, total)
        }

        fun dailyRotationIndex(dayOfYear: Int, total: Int): Int {
            if (total <= 0) return 0
            return Math.floorMod(dayOfYear, total)
        }

        fun preferredDownloadUrl(url: String): String =
            if (url.startsWith(BING_CN_HOST + "/") || url.startsWith(BING_GLOBAL_HOST + "/"))
                url.replace("1920x1080.jpg", "1366x768.jpg")
            else url

        fun normalizeBingUrl(rawUrl: String, baseHost: String = BING_CN_HOST): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) return trimmed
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

    }
}

private fun defaultDailyBackdropClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .build()
