package app.yejian.english

import android.app.Application
import androidx.room.withTransaction
import app.yejian.english.domain.importer.*
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import app.yejian.english.ai.fake.*
import app.yejian.english.data.Repository
import app.yejian.english.data.db.YejianDb
import app.yejian.english.domain.article.*
import app.yejian.english.domain.cards.*
import app.yejian.english.domain.demo.DemoArticle
import app.yejian.english.domain.dict.*
import app.yejian.english.ai.config.checkFor
import app.yejian.english.domain.events.*
import app.yejian.english.domain.lookup.*
import app.yejian.english.domain.srs.*
import app.yejian.english.domain.suggestion.*
import app.yejian.english.domain.text.ImportDraft
import app.yejian.english.domain.translation.*
import app.yejian.english.ui.theme.ReadingPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.util.UUID

/** 「AI 重点」缓存在 kv 里的前缀。 */
private const val FOCUS_PREFIX = "focus:"

/** 应用状态容器（阶段 1）：AI 使用明确标注的本地测试替身，尚未接入真实服务。 */
class AppState(ctx: Application) : AndroidViewModel(ctx) {
    val tasks = StudyTasks(ctx,viewModelScope)
    val dailyBackdrop = DailyBackdropStore(ctx.cacheDir, viewModelScope, context = ctx, durableRoot = ctx.filesDir)
    private val db = Room.databaseBuilder(ctx, YejianDb::class.java, "yejian.db").addMigrations(app.yejian.english.data.db.MIGRATION_1_2, app.yejian.english.data.db.MIGRATION_2_3, app.yejian.english.data.db.MIGRATION_3_4).build()
    private val repo = Repository(db.dao())
    val localStore = app.yejian.english.data.RoomLocalStore(db, ctx.filesDir)
    val docReader = app.yejian.english.data.DocumentReader(ctx)
    private val fakeOcr = app.yejian.english.ai.fake.FakeOcrService()
    /** 已在「AI 服务 → OCR」填好密钥时走真实 DeepSeek 官方 OCR（/v1/tools/ocr）；否则用本地模拟替身并明确标注。 */
    val ocr: app.yejian.english.ai.ocr.OcrService get() = when (aiBook.ocrProvider) {
        app.yejian.english.ai.config.OcrProvider.local -> app.yejian.english.ai.ocr.LocalTextOnlyOcr()
        app.yejian.english.ai.config.OcrProvider.kimi -> kimiKey().takeIf { it.isNotBlank() }?.let { k -> app.yejian.english.ai.ocr.KimiFileService(aiBook.data.ocr.kimiBaseUrl, { k }) } ?: fakeOcr
        else -> ocrKey().takeIf { it.isNotBlank() }?.let { k -> app.yejian.english.ai.ocr.ConfiguredOcr(app.yejian.english.ai.ocr.DeepSeekOcrService(app.yejian.english.ai.ocr.OcrEndpoint.normalize(aiBook.data.ocr.baseUrl), { k }), { aiBook.ocrModes }) } ?: fakeOcr
    }
    val banks = app.yejian.english.domain.vocab.BankRegistry()
    /** 内置词典 / 考试词表加载完成后为 true。 */
    val dictReady = MutableStateFlow(false)
    /** 设置的二级页面全屏显示（隐藏底部导航），与 ai-flashcards 一致。 */
    val settingsSubPage = MutableStateFlow(false)
    var bankImporter = app.yejian.english.domain.vocab.PersonalBankImporter(banks)
    var policy = app.yejian.english.domain.strategy.CrossSourcePolicy()
        private set
    val backupCodec = app.yejian.english.domain.backup.BackupCodec()
    val lastExport = MutableStateFlow<String?>(null)
    val banksVersion = MutableStateFlow(0)
    // —— 阶段 3 ——
    val vault: app.yejian.english.ai.config.CredentialVault = app.yejian.english.data.KeystoreVault(ctx)
    val aiCenter = app.yejian.english.ai.config.AiConfigCenter()
    /** AI 模型配置（与 ai-flashcards 同一结构：服务商 → 模型 → 功能分配 → 思考强度）。 */
    val aiBook = app.yejian.english.ai.config.AiBook()
    private fun hostKeyOf(url: String): String = url.trim().toHttpUrlOrNull()?.let { it.host + ":" + it.port } ?: ""
    fun providerKey(id: String): String = aiBook.providerById(id)?.let { vault.get(it.keyRef) }.orEmpty()
    fun setProviderKey(id: String, key: String) { val p = aiBook.providerById(id) ?: return
        if (key.isBlank()) vault.remove(p.keyRef) else vault.put(p.keyRef, key.trim(), hostKeyOf(p.baseUrl)); providerTests.remove(id); saveAiBook() }
    fun ocrKey(): String = aiBook.ocrKeyRef()?.let { vault.get(it) }.orEmpty()
    fun setOcrKey(key: String) { if (key.isBlank()) { vault.remove("ocr_key"); aiBook.data = aiBook.data.copy(ocr = aiBook.data.ocr.copy(ownKey = false)) }
        else { vault.put("ocr_key", key.trim(), hostKeyOf(aiBook.data.ocr.baseUrl)); aiBook.data = aiBook.data.copy(ocr = aiBook.data.ocr.copy(ownKey = true)) }; saveAiBook() }
    /** 改了服务商地址后，密钥跟着绑定到新主机（用户自己改的地址）。 */
    fun setProviderBaseUrl(id: String, url: String) { aiBook.setBaseUrl(id, url); providerTests.remove(id); aiBook.providerById(id)?.let { p -> if (vault.get(p.keyRef) != null) vault.rebind(p.keyRef, hostKeyOf(p.baseUrl)) }; saveAiBook() }
    fun kimiKey(): String = aiBook.kimiKeyRef()?.let { vault.get(it) }.orEmpty()
    fun setKimiKey(key: String) { if (key.isBlank()) { vault.remove("kimi_key"); aiBook.data = aiBook.data.copy(ocr = aiBook.data.ocr.copy(kimiOwnKey = false)) }
        else { vault.put("kimi_key", key.trim(), hostKeyOf(aiBook.data.ocr.kimiBaseUrl)); aiBook.data = aiBook.data.copy(ocr = aiBook.data.ocr.copy(kimiOwnKey = true)) }; saveAiBook() }
    /** 联网开关 / 模式、文档解析方式 / 模式 / 每批页数是普通偏好（不含地址与密钥），单独存键，进备份。 */
    fun prefKvOf(b: app.yejian.english.ai.config.AiBook): Map<String, String> = mapOf("web_search" to b.data.webSearch.toString(), "web_mode" to b.webMode,
        "ocr_provider" to b.ocrProvider.name, "ocr_modes" to b.ocrModes.joinToString(","), "ocr_batch" to b.data.ocrBatchPages.toString(),
        "ocr_concurrency" to b.ocrConcurrency.toString(), "ai_concurrency" to app.yejian.english.ai.config.ConcurrencyKv.encode(b.data.concurrency))
    fun applyPrefKv(b: app.yejian.english.ai.config.AiBook, kv: Map<String, String>) {
        kv["web_search"]?.toBooleanStrictOrNull()?.let { b.setWebSearch(it) }; kv["web_mode"]?.let { b.setWebMode(it) }
        kv["ocr_provider"]?.let { p -> runCatching { b.setOcrProvider(app.yejian.english.ai.config.OcrProvider.valueOf(p)) } }
        kv["ocr_modes"]?.let { m -> b.data = b.data.copy(ocrModes = m.split(",").filter { it.isNotBlank() }) }
        kv["ocr_batch"]?.toIntOrNull()?.let { b.setOcrBatchPages(it) }
        kv["ocr_concurrency"]?.toIntOrNull()?.let { b.setOcrConcurrency(it) }
        kv["ai_concurrency"]?.let { s -> b.data = b.data.copy(concurrency = b.data.concurrency + app.yejian.english.ai.config.ConcurrencyKv.decode(s)) }
    }
    fun saveAiBook() { syncAiCenter(); aiVersion.value++; val s = app.yejian.english.ai.config.AiBook.encode(aiBook); val pk = prefKvOf(aiBook)
        viewModelScope.launch { repo.putKv("ai:book", s); pk.forEach { (k, v) -> repo.putKv(k, v) } } }
    private fun syncAiCenter() { aiCenter.all().forEach { aiCenter.remove(it.id) }
        aiBook.toServiceConfigs().forEach { aiCenter.upsert(it); aiCenter.setCapabilityDefault(it.capability, it.id) } }
    suspend fun testUse(u: app.yejian.english.ai.config.AiUse, imagePngBase64: String? = null): app.yejian.english.ai.config.ConnResult {
        val r = aiBook.resolved(u); val p = aiBook.providerById(r.providerId) ?: return app.yejian.english.ai.config.ConnResult(false, "还没选模型")
        val key = providerKey(p.id); val opt = app.yejian.english.ai.config.ProviderPreset.of(p.kind).keyOptional
        return when (u) {
            app.yejian.english.ai.config.AiUse.IMAGE -> app.yejian.english.ai.config.ConnTest.image(r.baseUrl, key, r.model)
            app.yejian.english.ai.config.AiUse.TTS -> testTts()
            app.yejian.english.ai.config.AiUse.VISION -> app.yejian.english.ai.config.ConnTest.llm(r.baseUrl, key, r.model, opt, imagePngBase64)
            else -> app.yejian.english.ai.config.ConnTest.llm(r.baseUrl, key, r.model, opt)
        }
    }
    suspend fun testModel(providerId: String, model: String): app.yejian.english.ai.config.ConnResult { val p = aiBook.providerById(providerId) ?: return app.yejian.english.ai.config.ConnResult(false, "服务商不存在")
        return app.yejian.english.ai.config.ConnTest.llm(p.baseUrl, providerKey(p.id), model, app.yejian.english.ai.config.ProviderPreset.of(p.kind).keyOptional) }
    /** 最近一次测试结果（服务商卡片 / 用途卡片上直接显示），密钥或地址改动后清掉。 */
    val providerTests = androidx.compose.runtime.mutableStateMapOf<String, app.yejian.english.ai.config.ConnResult>()
    val useTests = androidx.compose.runtime.mutableStateMapOf<String, app.yejian.english.ai.config.ConnResult>()
    /** 服务商卡片上的「测试连接」：优先测通用文本正在用的模型，其次第一个模型；还没有模型时探测模型列表接口。 */
    suspend fun testProvider(providerId: String): app.yejian.english.ai.config.ConnResult {
        val p = aiBook.providerById(providerId) ?: return app.yejian.english.ai.config.ConnResult(false, "服务商不存在")
        val opt = app.yejian.english.ai.config.ProviderPreset.of(p.kind).keyOptional
        val text = aiBook.resolved(app.yejian.english.ai.config.AiUse.TEXT)
        val model = if (text.providerId == p.id && text.model.isNotEmpty()) text.model else p.models.firstOrNull()
        return if (model == null) app.yejian.english.ai.config.ConnTest.modelsProbe(p.baseUrl, providerKey(p.id), opt)
        else app.yejian.english.ai.config.ConnTest.llm(p.baseUrl, providerKey(p.id), model, opt)
    }
    // ===== 联网搜索 / 网页抓取（ham web-tools 同款） =====
    val searchTests = androidx.compose.runtime.mutableStateMapOf<String, app.yejian.english.ai.config.ConnResult>()
    val providerFetch = androidx.compose.runtime.mutableStateMapOf<String, app.yejian.english.ai.config.ConnResult>()
    val fetchTest = MutableStateFlow<app.yejian.english.ai.config.ConnResult?>(null)
    fun searchKey(id: String): String = vault.get("search_key_" + id).orEmpty()
    fun setSearchKey(id: String, key: String) { val s = aiBook.data.searchServices.firstOrNull { it.id == id } ?: return
        if (key.isBlank()) vault.remove("search_key_" + id) else vault.put("search_key_" + id, key.trim(), hostKeyOf(if (s.baseUrl.isNotBlank()) s.baseUrl else "https://" + s.k.site.substringBefore('/')))
        searchTests.remove(id) }
    // ———— 配置备份（v1.0.19）：导出 / 导入全部 AI 配置 ————
    /** 本机当前的全部 AI 配置（Key 只在内存里）。 */
    fun aiSnapshot(): app.yejian.english.ai.config.AiConfigBackup.Snapshot {
        val refs = aiBook.providers.map { it.keyRef } + aiBook.data.searchServices.map { "search_key_" + it.id } + listOf("ocr_key", "kimi_key")
        return app.yejian.english.ai.config.AiConfigBackup.Snapshot(aiBook.data, prompts.export(), refs.distinct().mapNotNull { r -> vault.get(r)?.takeIf { it.isNotBlank() }?.let { r to it } }.toMap())
    }
    private fun keyHostOf(ref: String, b: app.yejian.english.ai.config.AiBookData): String = when {
        ref.startsWith("provider_key_") -> hostKeyOf(b.providers.firstOrNull { it.keyRef == ref }?.baseUrl.orEmpty())
        ref.startsWith("search_key_") -> b.searchServices.firstOrNull { "search_key_" + it.id == ref }?.let { s -> hostKeyOf(if (s.baseUrl.isNotBlank()) s.baseUrl else "https://" + s.k.site.substringBefore('/')) }.orEmpty()
        ref == "ocr_key" -> hostKeyOf(b.ocr.baseUrl); ref == "kimi_key" -> hostKeyOf(b.ocr.kimiBaseUrl); else -> "" }
    private fun writeAiSnapshot(s: app.yejian.english.ai.config.AiConfigBackup.Snapshot, old: Map<String, String>, force: Boolean = false) {
        (old.keys - s.secrets.keys).forEach { vault.remove(it) }
        s.secrets.forEach { (ref, v) -> if (force || old[ref] != v) vault.put(ref, v, keyHostOf(ref, s.book)) }
        aiBook.data = s.book.copy(ocr = s.book.ocr.copy(ownKey = !s.secrets["ocr_key"].isNullOrBlank(), kimiOwnKey = !s.secrets["kimi_key"].isNullOrBlank()))
        prompts.reset(); prompts.import(s.prompts)
    }
    /**
     * 导入：先把本机现有配置备份到 ai:before-import（Key 另存为 before_import:<引用>，仍在 Keystore 里），再整体写入；
     * 写入中途出错 → 恢复成导入前的样子并抛出（现有配置不变）。
     */
    fun applyAiImport(applied: app.yejian.english.ai.config.AiConfigBackup.Applied) {
        val before = aiSnapshot()
        val bak = app.yejian.english.ai.config.AiConfigBackup.build(before, null, BuildConfig.VERSION_NAME).text
        before.secrets.forEach { (r, v) -> runCatching { vault.put("before_import:" + r, v, keyHostOf(r, before.book)) } }
        try { writeAiSnapshot(applied.snapshot, before.secrets) }
        catch (e: Exception) { runCatching { writeAiSnapshot(before, applied.snapshot.secrets + before.secrets, force = true) }; throw Exception("写入配置失败，现有配置没有改动：" + (e.message ?: e.javaClass.simpleName)) }
        providerTests.clear(); searchTests.clear()
        saveAiBook(); savePrompts()
        viewModelScope.launch { repo.putKv("ai:before-import", bak); repo.putKv("ai:before-import-at", System.currentTimeMillis().toString()) }
    }
    fun setSearchServices(list: List<app.yejian.english.ai.web.SearchService>) { aiBook.data = aiBook.data.copy(searchServices = list); saveAiBook() }
    /** 官方 DeepSeek 服务商的密钥（只给官方地址的 DeepSeek 搜索 / 抓取复用）。 */
    fun officialDeepSeekKey(): String = aiBook.providers.filter { it.kind == "deepseek" && app.yejian.english.ai.web.WebTools.isOfficialDeepSeekBase(it.baseUrl.ifBlank { null }) }
        .map { providerKey(it.id) }.firstOrNull { it.isNotBlank() }.orEmpty()
    fun resolvedSearchKey(s: app.yejian.english.ai.web.SearchService): String =
        if (s.k == app.yejian.english.ai.web.SearchKind.deepseek) app.yejian.english.ai.web.WebTools.resolveDeepSeekKey(searchKey(s.id), s.baseUrl.ifBlank { null }, officialDeepSeekKey()) else searchKey(s.id)
    /** 当前生效的搜索链：已启用且配置完整的服务，按设置顺序。 */
    /** 联网模型：接口地址和密钥取自所选服务商。 */
    fun resolvedService(s: app.yejian.english.ai.web.SearchService): Pair<app.yejian.english.ai.web.SearchService, String> =
        if (s.k == app.yejian.english.ai.web.SearchKind.model && s.providerId.isNotEmpty()) { val p = aiBook.providerById(s.providerId); s.copy(baseUrl = p?.baseUrl.orEmpty()) to (p?.let { providerKey(it.id) }.orEmpty()) }
        else s to resolvedSearchKey(s)
    fun searchChain(): List<Pair<app.yejian.english.ai.web.SearchService, String>> = aiBook.data.searchServices.filter { it.enabled }.map { resolvedService(it) }.filter { (s, k) ->
        when (s.k) {
            app.yejian.english.ai.web.SearchKind.searxng -> s.baseUrl.isNotBlank()
            app.yejian.english.ai.web.SearchKind.custom -> s.baseUrl.isNotBlank() && s.custom != null && (s.custom.keyIn == "none" || k.isNotBlank())
            app.yejian.english.ai.web.SearchKind.model -> s.baseUrl.isNotBlank() && s.modelId.isNotBlank()
            app.yejian.english.ai.web.SearchKind.google -> k.isNotBlank() && s.cx.isNotBlank()
            else -> k.isNotBlank()
        } }
    suspend fun webSearch(query: String, count: Int = 8) = app.yejian.english.ai.web.WebTools.searchChain(searchChain(), query, count)
    private fun deepseekFetchEndpoint(): Pair<String, String?> { val s = aiBook.data.searchServices.firstOrNull { it.k == app.yejian.english.ai.web.SearchKind.deepseek }
        return (s?.let { resolvedSearchKey(it) } ?: officialDeepSeekKey()) to s?.baseUrl?.ifBlank { null } }
    suspend fun webFetch(url: String): app.yejian.english.ai.web.FetchedPage { val (k, b) = deepseekFetchEndpoint(); return app.yejian.english.ai.web.WebTools.fetchPage(url, k, b) }
    /** 网页链接导入：抓取（本机 → DeepSeek 抓取）并提取英文段落，返回（标题，段落，来源说明）。 */
    suspend fun importFromUrl(url: String): Triple<String, List<String>, String> {
        val page = webFetch(url)
        val (t, ps) = app.yejian.english.domain.importer.WebArticle.extract(page.title, page.url, page.content)
            ?: throw IllegalStateException("没有在这个网页里找到英文正文段落（可能需要登录、是图片或视频页面）。可以复制正文后用「粘贴文本」导入")
        return Triple(t, ps, if (page.via == "local") "本机抓取" else "DeepSeek 抓取")
    }
    /** SearXNG「拉取」：读取站点的引擎与分类。 */
    suspend fun pullSearxng(id: String): String { val s = aiBook.data.searchServices.firstOrNull { it.id == id } ?: return "服务不存在"
        return try { val (e, c) = app.yejian.english.ai.web.WebTools.pullSearxngConfig(s.baseUrl, searchKey(id)); updateSearchService(id) { it.copy(availEngines = e, availCategories = c) }; "拉取到 " + e.size + " 个引擎、" + c.size + " 个分类" }
        catch (e: app.yejian.english.ai.web.WebToolError) { "拉取失败：" + e.message } }
    /** 联网模型（自定义地址）「拉取」：读取 /models。 */
    suspend fun pullSearchModels(id: String): String { val s = aiBook.data.searchServices.firstOrNull { it.id == id } ?: return "服务不存在"
        return try { val l = app.yejian.english.ai.web.WebTools.pullModelList(s.baseUrl, searchKey(id)); updateSearchService(id) { it.copy(availModels = l) }; "拉取到 " + l.size + " 个模型" }
        catch (e: app.yejian.english.ai.web.WebToolError) { "拉取失败：" + e.message } }
    suspend fun testSearch(id: String): app.yejian.english.ai.config.ConnResult { val s = aiBook.data.searchServices.firstOrNull { it.id == id } ?: return app.yejian.english.ai.config.ConnResult(false, "服务不存在")
        val (svc, key) = resolvedService(s); return app.yejian.english.ai.web.WebTools.testService(svc, key) }
    fun updateSearchService(id: String, f: (app.yejian.english.ai.web.SearchService) -> app.yejian.english.ai.web.SearchService) { setSearchServices(aiBook.data.searchServices.map { if (it.id == id) f(it) else it }); searchTests.remove(id) }
    suspend fun testFetch(): app.yejian.english.ai.config.ConnResult { val (k, b) = deepseekFetchEndpoint(); return app.yejian.english.ai.web.WebTools.testFetch(k, b) }
    suspend fun testOcr() = app.yejian.english.ai.config.ConnTest.deepseekOcr(aiBook.data.ocr.baseUrl, ocrKey(), aiBook.ocrModes.first())
    suspend fun testKimi() = app.yejian.english.ai.config.ConnTest.kimiFile(aiBook.data.ocr.kimiBaseUrl, kimiKey())
    val prompts = app.yejian.english.domain.prompts.PromptCenter().also { pc ->
        // v1.0.19：游戏的「出图检测」「配图画风」也走提示词页（取当前生效的版本，取不到就是内置）
        app.yejian.english.domain.game.Depictability.systemProvider = { pc.active(app.yejian.english.domain.prompts.PromptTask.GAME_DETECT).text }
        app.yejian.english.domain.game.ImagePrompt.styleProvider = { pc.active(app.yejian.english.domain.prompts.PromptTask.GAME_IMAGE_STYLE).text }
    }
    val practiceAi = app.yejian.english.ai.fake.FakePracticeAi()
    val practiceAttempts = MutableStateFlow<List<app.yejian.english.domain.practice.PracticeAttempt>>(emptyList())
    val aiVersion = MutableStateFlow(0)
    val taskThinking = HashMap<String, app.yejian.english.ai.config.ThinkingMode>()
    val taskEffort = HashMap<String, String>()
    fun setTaskThinkingChoice(task: String, ch: app.yejian.english.ai.config.ThinkingChoice) {
        taskThinking[task] = ch.mode; if (ch.effort != null) taskEffort[task] = ch.effort else taskEffort.remove(task); aiVersion.value++
        viewModelScope.launch { repo.putKv("ai:taskthink:" + task, ch.mode.name); repo.putKv("ai:taskeffort:" + task, ch.effort ?: "") } }
    fun removeAiConfig(id: String) { aiCenter.remove(id); aiVersion.value++; viewModelScope.launch { repo.putKv("ai:cfg:" + id, "") } }
    fun setCapabilityDefault(cap: app.yejian.english.ai.config.Capability, id: String) { aiCenter.setCapabilityDefault(cap, id); aiVersion.value++; viewModelScope.launch { repo.putKv("ai:default:" + cap.name, id) } }
    fun setTaskOverride(task: String, id: String?) { if (id == null) aiCenter.clearTaskDefault(task) else aiCenter.setTaskDefault(task, id); aiVersion.value++; viewModelScope.launch { repo.putKv("ai:task:" + task, id ?: "") } }
    fun setTaskThinking(task: String, m: app.yejian.english.ai.config.ThinkingMode) { taskThinking[task] = m; aiVersion.value++; viewModelScope.launch { repo.putKv("ai:taskthink:" + task, m.name) } }
    var openTab = 0
    private var tts: android.speech.tts.TextToSpeech? = null
    /** 本机系统 TTS 发音（不联网、不外发）。 */
    @Volatile private var ttsReady = false
    @Volatile private var ttsPending: String? = null
    /** 系统朗读初始化结果：null 还没出结果，true 可用，false 设备没有可用的发音引擎。 */
    @Volatile private var ttsInitOk: Boolean? = null
    @Volatile private var ttsLang = 0
    private val ttsDone = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<Boolean>>()
    private fun ensureTts(): android.speech.tts.TextToSpeech = tts ?: android.speech.tts.TextToSpeech(getApplication()) { st ->
        if (st == android.speech.tts.TextToSpeech.SUCCESS) tts?.let { e ->
            ttsLang = runCatching { e.setLanguage(java.util.Locale.US) }.getOrDefault(0); ttsReady = true; ttsInitOk = true
            e.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { id?.let { ttsDone.remove(it)?.complete(true) } }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { id?.let { ttsDone.remove(it)?.complete(false) } }
                override fun onError(id: String?, code: Int) { id?.let { ttsDone.remove(it)?.complete(false) } }
                override fun onStop(id: String?, interrupted: Boolean) { id?.let { ttsDone.remove(it)?.complete(false) } }
            })
            ttsPending?.let { p -> ttsPending = null; e.speak(p, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "w") } }
        else { ttsInitOk = false; ttsPending = null } }.also { tts = it }
    /** 预热发音引擎：查词浮层弹出动画结束后再初始化（构造 TextToSpeech 在部分机型上要几百毫秒），点发音时即刻出声。 */
    fun warmTts() { runCatching { ensureTts() } }
    private fun systemSpeak(text: String, speed: Float) { val t = ensureTts(); runCatching { t.setSpeechRate(speed) }
        if (ttsReady) t.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "w") else ttsPending = text }

    // ===== AI 语音（「语音」用途）；没配置 / 失败 / 没网时回退系统发音 =====
    val ttsCache = app.yejian.english.ai.TtsCache(java.io.File(ctx.filesDir, "tts-cache"))
    val ttsPrefs = MutableStateFlow(app.yejian.english.ai.TtsPrefs())
    /** v1.0.22：播放出口（测试可换成替身）。PCM WAV 用 AudioTrack 直接播，其它格式用 MediaPlayer。 */
    @Volatile var audioSink: app.yejian.english.ai.AudioSink = app.yejian.english.ai.AndroidAudioSink(getApplication())
    private fun toast(msg: String) { android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(getApplication(), msg, android.widget.Toast.LENGTH_SHORT).show() } }
    /** 最近一次朗读的文字：播放失败时用系统朗读读它（以前读的是空字符串，所以没声音也没提示）。 */
    @Volatile private var lastSpeakText = ""
    private fun playFile(f: java.io.File, onDone: () -> Unit) {
        val text = lastSpeakText
        val err = audioSink.play(f, ttsPrefs.value.speed) { e ->
            if (e != null) { systemSpeak(text, ttsPrefs.value.speed); toast("语音播放出错（" + e + "），已用系统朗读") }
            onDone()
        }
        if (err != null) { systemSpeak(text, ttsPrefs.value.speed); toast("语音播放失败：" + err + "，已用系统朗读"); onDone(); return }
        ttsSpeaker.markAudible()
        if (audioSink.mediaVolumeZero()) toast("媒体音量为 0，请调高媒体音量")
    }
    private fun stopFile() { audioSink.stop() }
    val ttsSpeaker = app.yejian.english.ai.TtsSpeaker(ttsCache, { ttsModel() }, { online },
        playFile = { f, d -> playFile(f, d) }, stopFile = { stopFile() },
        systemSpeak = { t, s -> android.os.Handler(android.os.Looper.getMainLooper()).post { systemSpeak(t, s) } },
        systemStop = { android.os.Handler(android.os.Looper.getMainLooper()).post { tts?.stop(); ttsPending = null } },
        missingReason = { if (ttsPrefs.value.service == "system") null else "未配置语音，已用系统朗读" },
        notify = { msg -> android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(getApplication(), msg, android.widget.Toast.LENGTH_SHORT).show() } })

    /** 「测试语音」：合成一句英文短句并播放。 */
    suspend fun testTts(): app.yejian.english.ai.config.ConnResult = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val m = ttsModel() ?: return@withContext app.yejian.english.ai.config.ConnResult(false, "还没选语音模型")
        val t0 = System.currentTimeMillis()
        runCatching { app.yejian.english.ai.HttpTtsSynthesizer(m).synthesize("Hello! This is a short test of the voice.") }
            .fold({ bytes -> val f = ttsCache.put("Hello! This is a short test of the voice.", m, bytes)
                lastSpeakText = "Hello! This is a short test of the voice."
                val perr = audioSink.play(f, ttsPrefs.value.speed) { e -> if (e != null) toast("语音播放出错（" + e + "）") }
                if (perr != null) return@withContext app.yejian.english.ai.config.ConnResult(false, "已合成 " + (bytes.size / 1024) + " KB 语音，但播放失败：" + perr, 200, app.yejian.english.ai.TtsRequest.url(m), latencyMs = System.currentTimeMillis() - t0)
                ttsSpeaker.markAudible()
                app.yejian.english.ai.config.ConnResult(true, "可以用，已合成并开始播放 " + (bytes.size / 1024) + " KB 语音" + (if (audioSink.mediaVolumeZero()) "（媒体音量为 0，请调高媒体音量）" else ""), 200, app.yejian.english.ai.TtsRequest.url(m), latencyMs = System.currentTimeMillis() - t0) },
                { e -> val timedOut = generateSequence<Throwable>(e) { it.cause }.any { it is java.io.InterruptedIOException }
                app.yejian.english.ai.config.ConnResult(false, if (timedOut) "等了 90 秒没有回应（超时），检查接口地址和网络" else e.message ?: "语音合成失败", (e as? app.yejian.english.ai.AiHttpException)?.code, app.yejian.english.ai.TtsRequest.url(m),
                    errorType = if (timedOut) app.yejian.english.ai.config.ChannelTestErrorType.timeout else null) })
    }
    private fun playTestAudio(f: java.io.File) { playFile(f) {} }

    /** 「语音」实际用的模型。会取密钥，请在后台线程调用。 */
    private fun hostOf(url: String) = runCatching { java.net.URI(url.trim()).host ?: "" }.getOrDefault("")
    fun voiceKey(v: app.yejian.english.ai.VoiceService): String = vault.get(v.keyRef).orEmpty()
    fun setVoiceKey(v: app.yejian.english.ai.VoiceService, key: String) { if (key.isBlank()) vault.remove(v.keyRef) else vault.put(v.keyRef, key.trim(), hostOf(v.baseUrl)) }

    /** 「语音」实际用的模型。会取密钥，请在后台线程调用。试听、读音、连接测试、文章 / 闪卡发音都用这一个。 */
    fun ttsModel(): app.yejian.english.ai.TtsModel? {
        val p = ttsPrefs.value
        if (p.service == "system") return null
        val v = p.ttsServices.firstOrNull { it.id == p.ttsServiceId } ?: return null
        val ds = v.deepseek
        if (v.model.isEmpty() && !ds) return null
        val model = v.model.ifEmpty { "tts" }
        val voice = if (ds) p.deepseekVoice else p.openAiVoice
        return app.yejian.english.ai.TtsModel(v.baseUrl, voiceKey(v), model, v.id, v.kind, voice, aiBook.concurrencyOf(v.id, model), v.name)
    }
    fun ttsChoice(): Pair<String, String>? = ttsPrefs.value.let { p -> if (p.service == "system") null else p.ttsServices.firstOrNull { it.id == p.ttsServiceId }?.let { it.id to it.model } }

    /** v1.0.22：一次性迁移旧配置到「语音」页自己的服务列表（独立副本，含密钥）。 */
    fun migrateVoiceServices() {
        var p = ttsPrefs.value
        if (p.voiceMigrated) return
        fun copyOf(prov: app.yejian.english.ai.config.AiProvider, model: String, prefix: String): app.yejian.english.ai.VoiceService {
            val ds = app.yejian.english.ai.TtsRequest.isDeepSeek(prov.kind, prov.baseUrl)
            val v = app.yejian.english.ai.VoiceService(prefix + "_" + prov.id, if (ds) "deepseek" else "openai", prov.name, prov.baseUrl, model)
            val k = providerKey(prov.id); if (k.isNotBlank()) setVoiceKey(v, k)
            return v
        }
        // 朗读：旧「AI 模型 → 语音」分配，或 v1.0.21 语音页选的服务商
        val oldTtsId = p.ttsProviderId.ifEmpty { aiBook.resolved(app.yejian.english.ai.config.AiUse.TTS).providerId.orEmpty() }
        val oldTtsModel = if (p.ttsProviderId.isNotEmpty()) p.ttsModel else aiBook.resolved(app.yejian.english.ai.config.AiUse.TTS).model
        aiBook.providerById(oldTtsId)?.let { prov -> val v = copyOf(prov, oldTtsModel, "vt"); p = p.copy(ttsServices = p.ttsServices + v, ttsServiceId = v.id) }
        // 识别：v1.0.21 选的服务商
        aiBook.providerById(p.asrProviderId)?.let { prov -> val v = copyOf(prov, p.asrModel, "va"); p = p.copy(asrServices = p.asrServices + v, asrServiceId = v.id) }
        setTtsPrefs(p.copy(voiceMigrated = true))
    }
    fun ttsConfigured(): Boolean = aiBook.resolved(app.yejian.english.ai.config.AiUse.TTS).let { it.providerId != null && (it.model.isNotEmpty() || app.yejian.english.ai.TtsRequest.isDeepSeek(it.kind, it.baseUrl)) }
    fun ttsIsDeepSeek(): Boolean = aiBook.resolved(app.yejian.english.ai.config.AiUse.TTS).let { it.providerId != null && app.yejian.english.ai.TtsRequest.isDeepSeek(it.kind, it.baseUrl) }
    fun setTtsPrefs(p: app.yejian.english.ai.TtsPrefs) { ttsPrefs.value = p; viewModelScope.launch { repo.putKv("tts:prefs", kotlinx.serialization.json.Json.encodeToString(app.yejian.english.ai.TtsPrefs.serializer(), p)) } }

    /** v1.0.22：识别用的服务，来自「语音」页自己的识别服务列表。会取密钥，后台线程调用。 */
    fun asrModel(): app.yejian.english.ai.AsrModel? {
        val p = ttsPrefs.value
        if (p.asrService == "system") return null
        val v = p.asrServices.firstOrNull { it.id == p.asrServiceId } ?: return null
        if (v.deepseek != (p.asrService == "deepseek")) return null
        return app.yejian.english.ai.AsrModel(v.baseUrl, voiceKey(v), v.model, v.id, v.deepseek, 2)
    }
    suspend fun asrTranscribe(wav: ByteArray): Result<String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val m = asrModel() ?: return@withContext Result.failure(IllegalStateException("请先选择服务商"))
        runCatching { app.yejian.english.ai.ModelGates.run(m.gateKey, m.concurrency) { app.yejian.english.ai.HttpAsrClient(m).transcribe(wav) } }
    }

    /** 所有发音按钮都走这里：再点一次停止当前朗读。 */
    fun speak(text: String) { lastSpeakText = text; viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { ttsSpeaker.speak(text, ttsPrefs.value.speed) } }
    fun stopSpeak() { ttsSpeaker.stop() }
    /** v1.0.22：游戏里提前合成屏幕上卡片的读音，点「读音」时直接从缓存播放。 */
    fun prefetchSpeech(words: List<String>) { viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { for (w in words.distinct()) runCatching { ttsSpeaker.prefetch(w) } } }
    /**
     * v1.0.21 游戏「读音」：和文章 / 闪卡发音、设置「试听一句」走同一个 ttsSpeaker（同一个「语音」配置：服务商 / 音色 / 语速，同一份缓存）。
     * 没配置或配置的语音失败而改用系统朗读时，回调一句简短反馈。全部在后台线程，不阻塞游戏。
     */
    fun speakGame(text: String, onFallback: (String) -> Unit) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val before = ttsSpeaker.fallbacks.get()
            lastSpeakText = text
            ttsSpeaker.speak(text, ttsPrefs.value.speed)
            if (ttsSpeaker.fallbacks.get() != before) {
                val configured = runCatching { ttsModel() }.getOrNull() != null
                val msg = if (!configured) "未配置语音，已用系统朗读" else if (!online) "没有网络，已用系统朗读" else "语音服务失败，已用系统朗读"
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onFallback(msg) }
            }
        }
    }
    /**
     * 关前预习「听单词 / 连续听」：和其它发音按钮走同一个 ttsSpeaker（同一个「语音」配置：服务商 / 音色 / 语速，同一份缓存），
     * 没配置、没网或失败时回退系统朗读。与 speak 不同的是会等这一段读完再返回，连续听才能一个接一个读。
     * 再点一次停止由调用方负责（调用 stopSpeak）。返回 null 表示正常读完或被停止；否则返回给用户看的问题说明。
     */
    suspend fun speakAwait(text: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val t = text.trim(); if (t.isEmpty()) return@withContext null
        val my = previewGen.incrementAndGet()
        ttsSpeaker.stop()
        val done = kotlinx.coroutines.CompletableDeferred<String?>()
        previewWait = done
        var usedSystem = false
        val m = runCatching { ttsModel() }.getOrNull()
        var file: java.io.File? = null
        var aiProblem: String? = null
        if (m != null) {
            file = runCatching { ttsCache.get(t, m) }.getOrNull()
            if (file == null) {
                if (!online) aiProblem = "没有网络"
                else runCatching { app.yejian.english.ai.HttpTtsSynthesizer(m).synthesize(t) }
                    .onSuccess { b -> file = ttsCache.put(t, m, b) }
                    .onFailure { aiProblem = "语音服务失败" }
            }
        }
        if (my != previewGen.get()) return@withContext null
        val f = file
        if (f != null) {
            lastSpeakText = t
            val err = audioSink.play(f, ttsPrefs.value.speed) { e -> if (e != null) done.complete("play-error") else done.complete(null) }
            if (err != null) done.complete("play-error")
            val r = done.await()
            if (r == "play-error" && my == previewGen.get()) { usedSystem = true }
            else return@withContext r
        } else usedSystem = true
        if (!usedSystem) return@withContext null
        if (my != previewGen.get()) return@withContext null
        val problem = systemSpeakAwait(t, ttsPrefs.value.speed)
        if (problem != null) return@withContext problem
        null
    }
    private val previewGen = java.util.concurrent.atomic.AtomicLong()
    /** 停止关前预习的朗读（单个或连续）。 */
    @Volatile private var previewWait: kotlinx.coroutines.CompletableDeferred<String?>? = null
    fun stopPreviewSpeak() {
        previewGen.incrementAndGet(); stopSpeak(); runCatching { tts?.stop() }
        previewWait?.complete(null); ttsDone.values.forEach { it.complete(true) }
    }

    /** 系统朗读并等它读完。没有可用引擎、缺少英文语音或朗读出错时返回说明。 */
    private suspend fun systemSpeakAwait(text: String, speed: Float): String? {
        val e = runCatching { ensureTts() }.getOrNull() ?: return "无法启动系统朗读，请在系统设置中检查文字转语音。"
        val t0 = System.currentTimeMillis()
        while (ttsInitOk == null && System.currentTimeMillis() - t0 < 6000) kotlinx.coroutines.delay(50)
        if (ttsInitOk != true) return "这台设备没有可用的发音引擎，请在系统「设置 → 文字转语音」中安装或启用。"
        if (ttsLang == android.speech.tts.TextToSpeech.LANG_MISSING_DATA || ttsLang == android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED)
            return "系统朗读缺少英文语音，请在系统「设置 → 文字转语音」中安装英语语音数据。"
        runCatching { e.setSpeechRate(speed) }
        val id = "preview-" + System.nanoTime()
        val d = kotlinx.coroutines.CompletableDeferred<Boolean>()
        ttsDone[id] = d
        val code = e.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, id)
        if (code != android.speech.tts.TextToSpeech.SUCCESS) { ttsDone.remove(id); return "系统朗读没有开始，请检查系统文字转语音设置。" }
        val ok = kotlinx.coroutines.withTimeoutOrNull(20_000) { d.await() }
        ttsDone.remove(id)
        return if (ok == false) "系统朗读出错，请检查系统文字转语音设置。" else null
    }

    private fun speakSystemOnly(text: String) { val t = ensureTts()
        if (ttsReady) t.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "w") else ttsPending = text }
    override fun onCleared() { tts?.shutdown(); super.onCleared() }
    val studyMinutes = MutableStateFlow(15)
    fun chooseMinutes(n: Int) {
        studyMinutes.value = n
        viewModelScope.launch { repo.putKv("pos:minutes", n.toString()) }
    }
    val overview = MutableStateFlow(false)
    fun preferOverview(on: Boolean) {
        overview.value = on
        viewModelScope.launch { repo.putKv("pos:overview", on.toString()) }
    }
    var targetDraft: DraftKey? = null
    internal val practicePages=mutableMapOf<String,app.yejian.english.ui.PracticePage>()
    var openRetry = false
    var practiceKind: String? = null
    val readProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val readerPositions = mutableMapOf<String, Pair<Int,Int>>()
    fun rememberReading(key: String, index: Int, offset: Int) {
        if (readerPositions[key] == (index to offset)) return
        readerPositions[key] = index to offset
        viewModelScope.launch { repo.putKv("pos:anchor:" + key, "$index,$offset") }
    }
    fun dueQueue(source: Set<String>?, now: Long): List<String> {
        val cards = app.yejian.english.domain.space.SpaceScope.cardsIn(book.cards.values.filter { !it.isDemo && !it.excluded }, source)
        return scheduler.queue(QueueKind.DUE_TODAY, cards.map { it.id }, emptySet(), now, endOfToday(now))
    }
    fun endOfToday(now: Long) = java.time.Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        .plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
    fun resolveOccurrence(o: Occurrence): String? {
        val source=article(o.articleId) ?: return null
        if(source.sourceInfo?.repairedVersion==source.current.versionNo && source.current.versionNo>o.anchor.versionNo && source.current.lineage.isNotEmpty()){
            val mapped=app.yejian.english.domain.article.ArticleEditor.remap(source,o.anchor,o.surface)
            if(mapped!=null)source.current.segment(mapped.segmentId)?.let {return it.text}
        }
        val v = source.versions.firstOrNull { it.versionNo == o.anchor.versionNo } ?: return null
        val sentence = v.segment(o.anchor.segmentId)?.text ?: return null
        val (start, end) = o.anchor.start to o.anchor.end
        return sentence.takeIf { start >= 0 && end in (start + 1)..it.length && it.substring(start, end).equals(o.surface, true) }
    }
    val lastOpened = MutableStateFlow<String?>(null)
    fun setReadProgress(id: String, f: Float) { if ((readProgress.value[id] ?: -1f) == f) return; readProgress.value = readProgress.value + (id to f); viewModelScope.launch { repo.putKv("pos:read:" + id, f.toString()) } }
    /** 打开文章：记住“上次”，并更新最近打开时间；未开始 → 学习中。 */
    fun markOpened(id: String) { lastOpened.value = id; viewModelScope.launch { repo.putKv("pos:last", id) }
        article(id)?.let { updateArticle(app.yejian.english.domain.space.Shelf.opened(it, System.currentTimeMillis())) } }
    // —— 书架 / 批量管理 ——
    fun shelf(): List<app.yejian.english.domain.space.ShelfSummary> { val now = System.currentTimeMillis()
        val due = scheduler.queue(QueueKind.DUE_TODAY, book.cards.values.filter { !it.isDemo && !it.excluded }.map { it.id }, emptySet(), now, endOfToday(now)).toSet()
        return app.yejian.english.domain.space.Shelf.summaries(spaceBook, articles.value.filterNot { it.archived }, due, book.cards.values.filter { !it.isDemo && !it.excluded }) }
    fun dueCount(articleIds: Set<String>?): Int { val now = System.currentTimeMillis()
        return scheduler.queue(QueueKind.DUE_TODAY, app.yejian.english.domain.space.SpaceScope.cardsIn(book.cards.values.filter { !it.isDemo && !it.excluded }, articleIds).map { it.id }, emptySet(), now, endOfToday(now)).size }
    val trash = MutableStateFlow<List<Article>>(emptyList())
    val storageWarning = MutableStateFlow<String?>(null)
    private val articleLock = kotlinx.coroutines.sync.Mutex()
    internal val studyJump = MutableStateFlow<StudySource?>(null)
    internal val study = StudyLog(this, viewModelScope, articleLock,
        persist = { turn -> repo.putKv(turn.storageKey, kotlinx.serialization.json.Json.encodeToString(StudyTurn.serializer(),turn)) },
        remove = { turns -> db.withTransaction { turns.forEach { db.dao().removeEntry(it.storageKey) } } })
    private fun commitArticles(after: () -> Unit = {}, block: suspend () -> Unit) {
        viewModelScope.launch {
            articleLock.withLock {
                try { db.withTransaction { block() }; after() }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) {
                    val saved = repo.loadArticles()
                    articles.value = saved.filter { it.trashedAt == null }
                    trash.value = saved.filter { it.trashedAt != null }
                    spaceBook.load(repo.loadSpaces()); refreshSpaces()
                    storageWarning.value = "写入失败，已重新读取本机文章，请检查存储空间。"
                }
            }
        }
    }
    fun revise(ids: Set<String>, edit: (Article) -> Article) {
        writeArticles(articles.value.filter { it.id in ids }.map(edit))
    }
    fun recover(ids: Set<String>) {
        val restored = trash.value.filter { it.id in ids }.map { it.copy(spaceId = spaceBook.resolve(it.spaceId), trashedAt = null) }
        trash.value = trash.value.filterNot { it.id in ids }
        articles.value = restored + articles.value
        commitArticles { restored.forEach { repo.saveArticle(it) } }
    }
    fun purge(id: String) {
        if (trash.value.none { it.id == id }) return
        trash.value = trash.value.filterNot { it.id == id }
        val keys = drafts.drafts.keys.filter { it.articleId == id }
        val cards = book.cards.values.filter { c -> c.occurrences.any { it.articleId == id } }
            .map { c -> c.copy(occurrences = c.occurrences.filterNot { it.articleId == id }) }
        commitArticles(after = {
            study.forgetArticle(id)
            cards.forEach { saved ->
                book.cards[saved.id]?.let { current -> book.cards[saved.id] = current.copy(occurrences = current.occurrences.filterNot { it.articleId == id }) }
            }
            cardsVersion.value++
            keys.forEach { drafts.drafts.remove(it); drafts.completed.remove(it) }
            draftFailures.value = draftFailures.value.filterNot { it.articleId == id }.toSet()
            readProgress.value -= id
            readerPositions.keys.removeAll { it.startsWith(id + ":") }
            translations.value = translations.value.filterKeys { !it.startsWith(id + ":") }
        }) {
            repo.deleteArticle(id)
            keys.forEach { db.dao().deleteDraftKey(kotlinx.serialization.json.Json.encodeToString(DraftKey.serializer(), it)) }
            cards.forEach { repo.saveCard(it, scheduler.state(it.id)) }
            repo.kv().filter { (k,v) -> k.startsWith("pos:study:$id:") || k == "pos:read:$id" || k.startsWith("pos:anchor:$id:") ||
                k.startsWith("trans:$id:") || (k == "pos:last" && v == id) }.keys.forEach { db.dao().removeEntry(it) }
        }
    }
    private fun writeArticles(changed: List<Article>) { if (changed.isEmpty()) return; val m = changed.associateBy { it.id }
        articles.value = articles.value.map { m[it.id] ?: it }; commitArticles { changed.forEach { repo.saveArticle(it) } } }
    fun setStatus(ids: Set<String>, s: app.yejian.english.domain.space.ReadingStatus) = writeArticles(app.yejian.english.domain.space.Shelf.setStatus(articles.value, ids, s))
    fun toggleArticlePin(id: String) { article(id)?.let { writeArticles(listOf(app.yejian.english.domain.space.Shelf.togglePin(it))) } }
    fun moveArticles(ids: Set<String>, to: String): Int { val ch = spaceBook.moveAll(articles.value, ids, to); writeArticles(ch); refreshSpaces(); return ch.size }
    /** 批量删除文章（闪卡与复习记录是全局的，保留）。 */
    fun deleteArticles(ids: Set<String>): Int {
        val now = System.currentTimeMillis()
        val gone = articles.value.filter { it.id in ids }.map { it.copy(trashedAt = now) }
        gone.forEach { removed ->
            practicePages.remove(translationKey(removed))
            stopSenseBatch(removed)
            translationJobs[translationKey(removed)]?.cancel()
            tasks.grades.keys.filter { it.articleId==removed.id }.forEach { tasks.grades.remove(it)?.job?.cancel() }
        }
        articles.value = articles.value.filterNot { it.id in ids }
        trash.value = gone + trash.value
        if (lastOpened.value in ids) lastOpened.value = null
        commitArticles { gone.forEach { repo.saveArticle(it) } }
        return gone.size
    }
    fun toggleSpacePin(id: String) { spaceBook.togglePin(id, System.currentTimeMillis())?.let { s -> viewModelScope.launch { repo.saveSpace(s) }; refreshSpaces() } }
    fun describeSpace(id: String, d: String): app.yejian.english.domain.space.SpaceResult { val r = spaceBook.describe(id, d, System.currentTimeMillis())
        if (r is app.yejian.english.domain.space.SpaceResult.Ok) { viewModelScope.launch { repo.saveSpace(r.space) }; refreshSpaces() }; return r }
    // —— 全局词汇掌握（跨文章 / 跨空间）——
    val wordBook = app.yejian.english.domain.vocab.WordMasteryBook()
    val wordsVersion = MutableStateFlow(0)
    val readFilter = MutableStateFlow(app.yejian.english.domain.vocab.ReadFilter.ALL)
    fun setReadFilter(f: app.yejian.english.domain.vocab.ReadFilter) { readFilter.value = f; viewModelScope.launch { repo.putKv("ui:readfilter", f.name) } }
    fun markWord(word: String, s: app.yejian.english.domain.vocab.WordStatus) { val m = wordBook.mark(word, s, System.currentTimeMillis()); wordsVersion.value++; viewModelScope.launch { repo.saveWord(m) } }
    /** 卡片词元 → 是否 FSRS 已掌握（稳定度 > 21 天）。 */
    fun cardLemmas(): Map<String, Boolean> { val m = HashMap<String, Boolean>()
        book.cards.values.filter { !it.excluded && !it.isDemo }.forEach { c -> val k = c.point.headword.lowercase(); m[k] = (m[k] ?: true) && scheduler.state(c.id).stability > 21 }; return m }
    fun articleLoad(a: Article) = wordBook.load(a.current.fullText, cardLemmas())
    // —— 学习空间 ——
    val spaceBook = app.yejian.english.domain.space.SpaceBook()
    val spaces = MutableStateFlow<List<app.yejian.english.domain.space.Space>>(emptyList())
    val selectedSpace = MutableStateFlow(app.yejian.english.domain.space.ALL_SPACES)
    private fun refreshSpaces() { spaces.value = spaceBook.all(); if (selectedSpace.value != app.yejian.english.domain.space.ALL_SPACES && !spaceBook.exists(selectedSpace.value)) selectSpace(app.yejian.english.domain.space.ALL_SPACES) }
    fun selectSpace(id: String) { selectedSpace.value = if (id == app.yejian.english.domain.space.ALL_SPACES || spaceBook.exists(id)) id else app.yejian.english.domain.space.ALL_SPACES
        viewModelScope.launch { repo.putKv("ui:space", selectedSpace.value) } }
    fun spaceName(id: String) = if (id == app.yejian.english.domain.space.ALL_SPACES) "全部空间" else spaceBook.get(id)?.name ?: app.yejian.english.domain.space.INBOX_NAME
    fun createSpace(name: String): app.yejian.english.domain.space.SpaceResult { val r = spaceBook.create(name, System.currentTimeMillis())
        if (r is app.yejian.english.domain.space.SpaceResult.Ok) { viewModelScope.launch { repo.saveSpace(r.space) }; refreshSpaces() }; return r }
    fun renameSpace(id: String, name: String): app.yejian.english.domain.space.SpaceResult { val r = spaceBook.rename(id, name, System.currentTimeMillis())
        if (r is app.yejian.english.domain.space.SpaceResult.Ok) { viewModelScope.launch { repo.saveSpace(r.space) }; refreshSpaces() }; return r }
    /** 删除自定义空间：先把文章改归默认空间并落库，再删空间（中途中断也不会丢文章）。 */
    fun deleteSpace(id: String): app.yejian.english.domain.space.SpaceResult? {
        val (err, moved) = spaceBook.delete(id, articles.value, System.currentTimeMillis()); if (err != null) return err
        val ids = moved.map { it.id }.toSet(); articles.value = articles.value.map { a -> moved.firstOrNull { it.id == a.id } ?: a }
        commitArticles { moved.forEach { repo.saveArticle(it) }; repo.deleteSpace(id) }; refreshSpaces(); return null }
    fun moveArticle(articleId: String, toSpace: String) { val a = article(articleId) ?: return; val n = spaceBook.move(a, toSpace) ?: return; updateArticle(n); refreshSpaces() }
    fun spaceSummaries(): List<app.yejian.english.domain.space.SpaceSummary> { val now = System.currentTimeMillis()
        val due = scheduler.queue(QueueKind.DUE_TODAY, book.cards.values.filter { !it.isDemo && !it.excluded }.map { it.id }, emptySet(), now, endOfToday(now)).toSet()
        return spaceBook.summaries(articles.value.filter { !it.isDemo }, due, book.cards.values.filter { !it.isDemo && !it.excluded }) }
    fun scopeArticles(): List<Article> = app.yejian.english.domain.space.SpaceScope.articlesIn(articles.value, selectedSpace.value)
    fun scopeArticleIds(): Set<String>? = app.yejian.english.domain.space.SpaceScope.articleIds(articles.value, selectedSpace.value)
    fun editCorrections(k: DraftKey, edit: (List<app.yejian.english.domain.article.Correction>) -> List<app.yejian.english.domain.article.Correction>) {
        revise(setOf(k.articleId)) { item ->
            if (item.current.versionNo == k.versionNo) item.copy(corrections = edit(item.corrections)) else item
        }
    }
    fun saveAiConfig(c: app.yejian.english.ai.config.ServiceConfig) { aiCenter.upsert(c); aiVersion.value++
        viewModelScope.launch { repo.putKv("ai:cfg:" + c.id, kotlinx.serialization.json.Json.encodeToString(app.yejian.english.ai.config.ServiceConfig.serializer(), c)) } }
    fun savePrompts() { val lines = runCatching { prompts.export() }.getOrElse { return }
        viewModelScope.launch { runCatching { repo.putKv("prompt:center", kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), lines)) } } }
    fun saveStrategies() { viewModelScope.launch { repo.putKv("strategy:policy", policy.export().joinToString("\n")) } }
    fun addAttempt(a: app.yejian.english.domain.practice.PracticeAttempt) { practiceAttempts.value = practiceAttempts.value.filterNot { it.id == a.id } + a
        viewModelScope.launch { repo.putKv("pos:attempt:" + a.id, kotlinx.serialization.json.Json.encodeToString(app.yejian.english.domain.practice.PracticeAttempt.serializer(), a)) } }
    fun statEvents(): List<app.yejian.english.domain.stats.StatEvent> {
        val zone = java.time.ZoneId.systemDefault()
        val log = events.all()
        val undoneIds = log.mapNotNullTo(HashSet()) { it.undoesEventId }
        val priorRatings = mutableMapOf<String, String?>()
        val fromLog = log.sortedBy { it.epochMillis }.map { e -> val day = java.time.Instant.ofEpochMilli(e.epochMillis).atZone(zone).toLocalDate()
            val undone = e.eventId in undoneIds || e.undoesEventId != null
            val relearn = !e.firstIndependent && priorRatings[e.itemKey] == Rating.AGAIN.name
            if (!undone && !e.isDemo && e.type == EventType.CARD_REVIEW) priorRatings[e.itemKey] = e.rating
            when (e.type) {
                EventType.CARD_REVIEW -> app.yejian.english.domain.stats.StatEvent(e.eventId, app.yejian.english.domain.stats.StatKind.CARD_REVIEW, e.itemKey, day, firstAttempt = e.firstIndependent, helped = e.helped,
                    selfRating = Rating.entries.find { it.name == e.rating }?.v ?: (if (e.correct == true) 3 else 1), isDemo = e.isDemo, undone = undone, relearn = relearn, due = !e.firstIndependent && !relearn, articleId = e.articleId)
                EventType.TRANSLATION_SUBMIT -> app.yejian.english.domain.stats.StatEvent(e.eventId, if (e.revision) app.yejian.english.domain.stats.StatKind.REVISION else app.yejian.english.domain.stats.StatKind.FIRST_DRAFT, e.itemKey, day, correct = e.correct, granularity = e.granularity ?: "SENTENCE", isDemo = e.isDemo, articleId = e.articleId)
                else -> null
            } }.filterNotNull()
        val fromPractice = practiceAttempts.value.map { p -> val day = java.time.Instant.ofEpochMilli(p.epochMillis).atZone(zone).toLocalDate()
            val kind = when (p.kind) { app.yejian.english.domain.practice.AttemptKind.NEW_SENTENCE -> app.yejian.english.domain.stats.StatKind.NEW_SENTENCE
                app.yejian.english.domain.practice.AttemptKind.ERROR_RETEST -> app.yejian.english.domain.stats.StatKind.ERROR_RETEST
                app.yejian.english.domain.practice.AttemptKind.READING -> app.yejian.english.domain.stats.StatKind.READING
                else -> app.yejian.english.domain.stats.StatKind.CARD_REVIEW }
            app.yejian.english.domain.stats.StatEvent(p.id, kind, p.questionId, day, firstAttempt = p.firstAttempt, helped = p.helped, correct = p.correct, readingType = p.readingType?.name, fullCoverage = p.fullCoverage, voided = p.voided, articleId = p.articleId) }
        return fromLog + fromPractice
    }
    val dict = LayeredDictionary(BuiltinDictionary())
    val wordLookup = WordLookup(dict)
    /** 候选词：只排除功能词（CandidateGenerator.FUNCTION_WORDS）和单字母；熟词由「隐藏熟词」筛选处理。 */
    val candidateGen = CandidateGenerator(dict) { w -> w.length <= 1 }
    /** 内置词典加载失败的原因（不再静默吞掉）。 */
    val dictError = MutableStateFlow<String?>(null)
    /** 测试 / 截图用：直接从任意来源加载（比如 src/main/assets）。 */
    fun installBundled(l: DictAssets.Loaded) {
        dict.full = l.dict
        val full = l.dict
        app.yejian.english.domain.game.Depictability.dictPos = { w -> full.definitions(w).takeIf { it.isNotEmpty() }?.joinToString(" ") { it.pos } }
        l.banks.forEach { (p, entries) -> banks.install(object : app.yejian.english.domain.vocab.BankPackage by p { override fun entries() = entries }) }
        dictError.value = l.errors.takeIf { it.isNotEmpty() }?.joinToString("；")
        dictReady.value = true; banksVersion.value++
        // 词典晚于点词加载完成：把已打开浮层里的本地结果换成 ECDICT 的
        lookup.panel.value?.let { p -> if (p.local.entry == null) { val ti = Tokenizer.tokens(p.sentence).indexOfFirst { it.start == p.local.start }
            if (ti >= 0) wordLookup.lookupAt(p.sentence, ti)?.let { lookup.replaceLocal(it) } } }
    }
    /** 后台加载内置 ECDICT 词典与 11 套考试词表（约 3MB 压缩数据，不阻塞首屏）。 */
    private suspend fun loadBundledDict() {
        val am = getApplication<Application>().assets
        val loaded = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { DictAssets.loadAll({ am.open(it) }, BuiltinDictionary()) } }
            .onFailure { dictError.value = "内置词典加载失败：" + (it.message ?: it.javaClass.simpleName); android.util.Log.e("yejian", "dict load failed", it) }.getOrNull() ?: return
        installBundled(loaded)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { banks.warm() }
    }
    val fakeSense = FakeSenseAi()
    /** 点词补义：配置了通用文本模型时走真实模型（开启 AI 联网搜索时先走搜索链 / 深度搜索读网页），否则用本地替身。 */
    /** 「通用文本」模型（没配置时为 null）。 */
    fun textTarget(): app.yejian.english.ai.ConfiguredSenseAi.Target? {
        val r = aiBook.resolved(app.yejian.english.ai.config.AiUse.TEXT); val p = aiBook.providerById(r.providerId)
        return if (p == null || r.model.isEmpty()) null else app.yejian.english.ai.ConfiguredSenseAi.Target(r.baseUrl, providerKey(p.id), r.model, r.kind, aiBook.reasoningOf(app.yejian.english.ai.config.AiUse.TEXT), aiBook.data.webSearch && searchChain().isNotEmpty())
    }
    val senseAi = app.yejian.english.ai.ConfiguredSenseAi(fakeSense, target = { textTarget() }, webContext = { q -> webContextFor(q) })
    /** 是否可以用 AI（配置了通用文本模型，或在「开发与测试」里开了模拟）。 */
    fun aiConfigured(): Boolean = senseAi.isLive || senseAi.mode != app.yejian.english.ai.fake.FakeMode.NORMAL
    /** 点词时自动查「本句语境义」（默认开）；关掉后浮层只有一个「AI 翻译」按钮。 */
    val autoSense = MutableStateFlow(true)
    fun setAutoSense(on: Boolean) { autoSense.value = on; viewModelScope.launch { repo.putKv("auto_sense", on.toString()) } }
    /** 从文章页跳到「设置 → AI 模型」。 */
    val goAiSettings = MutableStateFlow(false)
    val goVoiceSettings = MutableStateFlow(false)
    /** 联网资料：AI 联网搜索开启时走搜索链；深度搜索再读取前两条结果的网页正文。 */
    suspend fun webContextFor(query: String): app.yejian.english.ai.web.WebContext? = if (!aiBook.data.webSearch) null
        else app.yejian.english.ai.web.WebAugment.gather(query, aiBook.webMode == "deep", { q, n -> webSearch(q, n) }, { u -> webFetch(u) })
    /** 本地测试替身：只在「开发与测试」里开了模拟（模式不是 NORMAL）时用于翻译批改，并明确标注为模拟。 */
    val translationAi = FakeTranslationAi()
    // ===== 翻译批改（「翻译」页的初译 / 改译）：用「翻译批改」用途的模型（默认跟随通用文本），真实请求，不再本地假装通过 =====
    fun translateCheckSimulated(): Boolean = translationAi.mode != FakeMode.NORMAL
    /** 只看配置（不读密钥），界面用来决定是否显示「还没配置翻译批改模型」。 */
    fun translateCheckConfigured(): Boolean = aiBook.resolved(app.yejian.english.ai.config.AiUse.TRANSLATE_CHECK).let { it.providerId != null && it.model.isNotEmpty() }
    fun translateCheckLabel(): String { val r = aiBook.resolved(app.yejian.english.ai.config.AiUse.TRANSLATE_CHECK); return aiBook.providerById(r.providerId)?.labelOf(r.model) ?: r.model }
    /** 「翻译批改」实际用的模型（没配置时为 null）。会取密钥，请在后台线程调用。 */
    fun translateCheckModel(): app.yejian.english.ai.CheckModel? {
        val u = app.yejian.english.ai.config.AiUse.TRANSLATE_CHECK
        val r = aiBook.resolved(u); val p = aiBook.providerById(r.providerId) ?: return null
        if (r.model.isEmpty()) return null
        return app.yejian.english.ai.CheckModel(app.yejian.english.ai.ConfiguredSenseAi.Target(r.baseUrl, providerKey(p.id), r.model, r.kind, aiBook.reasoningOf(u), false),
            p.id, aiBook.concurrencyOf(p.id, r.model), p.labelOf(r.model))
    }
    val translationChecker = app.yejian.english.ai.TranslationChecker(
        model = { kotlinx.coroutines.withContext(app.yejian.english.ai.AiDispatch.io) { translateCheckModel() } },
        simulate = { if (translateCheckSimulated()) translationAi else null },
        persist = { k, v -> viewModelScope.launch { repo.putKv(k, v) } })
    val rankAi = FakeRankAi()
    /** 「AI 重点」：配置了通用文本模型时由真实模型挑选；没配置时为空（不再用本地规则冒充 AI）。返回候选 key。 */
    /** 「AI 重点」结果缓存：文章 id + 版本 + 正文和候选词的摘要 → 模型挑出的词（v1.0.17：文章没改就不再请求）。 */
    val focusCache = app.yejian.english.ai.FocusCache { k, v -> viewModelScope.launch { repo.putKv(FOCUS_PREFIX + k, kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), v)) } }
    fun focusKey(articleId: String, versionNo: Int, cands: List<Candidate>, text: String): String =
        app.yejian.english.ai.FocusCache.key(articleId, versionNo, cands.map { it.point.headword }, text)
    /** key 不为空时先查缓存；refresh = 「重新生成」（忽略缓存再问一次，成功才覆盖）。请求失败不缓存。 */
    suspend fun rankFocus(cands: List<Candidate>, text: String, key: String? = null, refresh: Boolean = false): List<String> {
        val picked = focusCache.get(key, refresh) {
            val t = textTarget() ?: return@get null
            runCatching { app.yejian.english.ai.ChatRankAi(t).rank(cands.map { it.point.headword }.distinct(), text) }.getOrNull()
        }
        return picked.flatMap { h -> cands.filter { it.point.headword == h }.map { it.point.key } }
    }
    var online = true
    // ===== 请求统计（设置 → 请求统计）：合并 1 秒内的多次计数再写 kv =====
    @Volatile private var reqStatsPending: String? = null
    @Volatile private var reqStatsJob: kotlinx.coroutines.Job? = null
    init {
        app.yejian.english.ai.RequestStats.persist = { s -> reqStatsPending = s
            if (reqStatsJob?.isActive != true) reqStatsJob = viewModelScope.launch { kotlinx.coroutines.delay(1_000); reqStatsPending?.let { repo.putKv(app.yejian.english.ai.RequestStats.KV, it) } } }
    }
    val lookup = LookupCoordinator(viewModelScope, senseAi, isConfigured = { aiConfigured() }, autoFetch = { autoSense.value },
        store = { k, r -> viewModelScope.launch { repo.putKv(SenseCache.kvKey(k), kotlinx.serialization.json.Json.encodeToString(app.yejian.english.domain.ai.AiSenseResult.serializer(), r)) } }) { online }
    // ===== AI 全文翻译（逐段，按文章版本缓存，不重复花 Token） =====
    val translations = MutableStateFlow<Map<String, List<String?>>>(emptyMap())
    val translating = MutableStateFlow<Map<String, Pair<Int, Int>>>(emptyMap())
    val translateError = MutableStateFlow<Map<String, String>>(emptyMap())
    val showTranslation = MutableStateFlow<Set<String>>(emptySet())
    fun translationKey(a: Article) = a.id + ":" + a.current.versionNo
    private val translationJobs = mutableMapOf<String, kotlinx.coroutines.Job>()
    var paragraphTranslator: (suspend (String) -> String)? = null
    /** 开始 / 继续翻译整篇；没配置 AI 模型时返回 false（界面提示去设置）。已缓存的段落不再请求。 */
    fun translateArticle(a: Article): Boolean {
        val tr = paragraphTranslator ?: textTarget()?.let { t -> val x = app.yejian.english.ai.ChatParagraphTranslator(t); x::translate } ?: return false
        val k = translationKey(a); if (k in translating.value) return true
        val paras = a.current.paragraphs.map { p -> p.segments.joinToString(" ") { it.text } }
        showTranslation.value = showTranslation.value + k; translateError.value = translateError.value - k
        translating.value = translating.value + (k to (0 to paras.size))
        val task = tasks.begin("全文翻译 · " + a.title,k)
        task.cancel = { translationJobs[k]?.cancel() }
        translationJobs[k] = viewModelScope.launch {
            try {
            val out = app.yejian.english.ai.ArticleTranslation.run(paras, translations.value[k], tr, onParagraph = { list, done ->
                task.detail = "$done / ${paras.size}"
                    translations.value = translations.value + (k to list); translating.value = translating.value + (k to (done to paras.size)) },
                concurrency = aiBook.concurrencyFor(app.yejian.english.ai.config.AiUse.TEXT))
            if (article(a.id)?.current?.versionNo != a.current.versionNo) return@launch
            if (out.failures > 0) translateError.value = translateError.value + (k to ("有 " + out.failures + " 段没翻译成功：" + out.lastError + "。再点一次只补翻失败的段落。"))
            repo.putKv("trans:$k", kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), out.list.map { it ?: "" }))
                tasks.finish(task, "完成 ${paras.size-out.failures} / ${paras.size}",out.failures==0)
                if(out.failures>0) task.retry={ article(a.id)?.takeIf { translationKey(it)==k }?.let { translateArticle(it) } }
            } catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(_:Exception) { translateError.value=translateError.value+(k to "翻译或保存失败，请重试") }
            finally {
                if(task.status=="进行中") tasks.finish(task,"已停止或保存失败，请检查译文",false)
                translating.value = translating.value - k
                translationJobs.remove(k)
            }
        }
        return true
    }
    // ===== 一键解析全篇语境义（按通用文本模型的并发数并发，结果逐个写入缓存） =====
    data class SenseBatchState(val done: Int, val total: Int, val concurrency: Int, val running: Boolean, val cached: Int, val all: Int, val failed: Int = 0, val error: String? = null)
    val senseBatch = MutableStateFlow<Map<String, SenseBatchState>>(emptyMap())
    private val senseJobs = HashMap<String, kotlinx.coroutines.Job>()
    /** 文章里要解析的词：所有没掌握的实词（熟词 / 已掌握跳过），同一句同一个词只算一次。 */
    private var targetsMemo: Pair<String, List<SenseTarget>>? = null
    /** 记忆化：同一篇文章版本 + 词汇 / 卡片版本 + 词典状态不变时直接复用（阅读页滚动、进度刷新时不再全篇重算）。 */
    fun senseTargets(a: Article): List<SenseTarget> { val memoKey = translationKey(a) + "|" + wordsVersion.value + "|" + cardsVersion.value + "|" + dict.ready
        targetsMemo?.let { (mk, t) -> if (mk == memoKey) return t }
        return computeSenseTargets(a).also { targetsMemo = memoKey to it } }
    private fun computeSenseTargets(a: Article): List<SenseTarget> { val lem = cardLemmas()
        return SenseBatch.targets(a.current.segments, a.current.versionNo, wordLookup) { w -> wordBook.effective(w, lem) != app.yejian.english.domain.vocab.WordStatus.KNOWN } }
    /** (已缓存, 总数)。 */
    fun senseCacheStatus(a: Article): Pair<Int, Int> { val t = senseTargets(a); return lookup.countCached(t) to t.size }
    fun startSenseBatch(a: Article): Boolean {
        if (!aiConfigured()) return false
        val k = translationKey(a); if (senseJobs[k]?.isActive == true) return true
        val targets = senseTargets(a); val n = aiBook.concurrencyFor(app.yejian.english.ai.config.AiUse.TEXT)
        val cached0 = lookup.countCached(targets)
        senseBatch.value = senseBatch.value + (k to SenseBatchState(0, targets.size - cached0, n, true, cached0, targets.size))
        val task=tasks.begin("语境义 · "+a.title,k)
        task.cancel={ stopSenseBatch(a) }
        senseJobs[k] = viewModelScope.launch {
            var out: app.yejian.english.ai.ConcurrentRunner.Outcome? = null
            // 进度节流：高并发时每秒可能完成上百个词，界面最多约 10 次/秒刷新（最后一个一定刷新）
            var lastEmit = 0L
            try { out = lookup.runBatch(targets, n) { done, total -> val now = System.nanoTime()
                if (done == 0 || done >= total || now - lastEmit >= 100_000_000L) { lastEmit = now; task.detail="$done / $total"; senseBatch.value = senseBatch.value + (k to SenseBatchState(done, total, n, true, cached0 + done, targets.size)) } } }
            catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(_:Exception) { tasks.finish(task,"解析中断",false) }
            finally { val cached = lookup.countCached(targets)
                tasks.finish(task,"已缓存 $cached / ${targets.size}",out!=null && out.failed==0)
                senseBatch.value = senseBatch.value + (k to SenseBatchState(cached - cached0, targets.size - cached0, n, false, cached, targets.size, out?.failed ?: 0,
                    out?.lastError?.let { e -> "有 " + out.failed + " 个词没解析成功：" + e + "。再点一次只补没成功的。" })) }
        }
        return true
    }
    fun stopSenseBatch(a: Article) { senseJobs[translationKey(a)]?.cancel() }
    fun toggleTranslation(a: Article) { val k = translationKey(a); showTranslation.value = if (k in showTranslation.value) showTranslation.value - k else showTranslation.value + k }
    /** 预取：文章里标了「不懂」的词，提前取好本句语境义（最多 12 个），点词时即时显示。 */
    fun prefetchSenses(a: Article) { if (!aiConfigured() || !autoSense.value) return
        // 先在主线程挑出标了「不懂」的词（只查哈希表，很快）；查词典 / 短语放到后台线程，不阻塞打开文章
        val marked = a.current.segments.flatMap { seg -> Tokenizer.tokens(seg.text).withIndex().filter { (_, t) -> wordBook.effective(t.text, emptyMap()) == app.yejian.english.domain.vocab.WordStatus.MARKED_UNKNOWN }.map { (ti, _) -> seg to ti } }
        if (marked.isEmpty()) return
        val versionNo = a.current.versionNo
        viewModelScope.launch { var n = 0
            for ((seg, ti) in marked) {
                if (n >= 12) return@launch
                val local = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { wordLookup.lookupAt(seg.text, ti) } ?: continue
                if (lookup.prefetch(seg.id, versionNo, seg.text, local)) n++ } } }
    // ===== 单词拼写游戏 =====
    val gameImageCache = app.yejian.english.ai.ImageCache(java.io.File(ctx.filesDir, "game-images")) { app.yejian.english.data.GameImageCodec.transcode(it) }
    val redraws by lazy { RedrawQueue(this, ctx.filesDir, viewModelScope) }
    /** v1.0.20 配图包导出 / 导入、回收站、备选图、对比换图。 */
    val imagePacks: app.yejian.english.ai.pack.ImagePacks by lazy {
        app.yejian.english.ai.pack.ImagePacks(gameImageCache, ctx.filesDir, ctx.cacheDir, BuildConfig.VERSION_NAME, styleInfo = {
            val v = prompts.active(app.yejian.english.domain.prompts.PromptTask.GAME_IMAGE_STYLE)
            (if (v.builtin) "内置" else v.name.ifBlank { "我的提示词" }) to ("GAME_IMAGE_STYLE@v" + v.version + if (v.builtin) "-builtin" else "")
        }, compress = { app.yejian.english.data.GameImageCodec.compressForPack(it) }, dims = { app.yejian.english.data.GameImageCodec.dims(it) })
    }
    val game = app.yejian.english.game.GameCenter(viewModelScope, { k, v ->
        if(k.startsWith("game:plan:")) db.withTransaction {
            val storage=app.yejian.english.data.PlanStorage
            db.dao().removePlanParts(storage.prefix(k))
            storage.split(k,v).forEach { db.dao().putKv(it) }
        } else repo.putKv(k,v)
    },
        app.yejian.english.ai.GameImageService(gameImageCache, { gameImageModel() }, viewModelScope),
        app.yejian.english.ai.DepictabilityChecker({ kotlinx.coroutines.withContext(app.yejian.english.ai.AiDispatch.io) { gameTextModel() } }),
        imageModel = { gameImageModel() },
        clock = app.yejian.english.domain.game.TrustedClock(
            wallClock = { System.currentTimeMillis() },
            elapsedClock = { android.os.SystemClock.elapsedRealtime() },
            bootCountProvider = { runCatching { android.provider.Settings.Global.getInt(ctx.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1) },
            networkFetcher = { app.yejian.english.domain.game.NetworkTimeFetcher.fetchEpochMs() },
        )).also { it.meaningFiller = { w -> fillGameMeanings(w) }; it.prep.onManualImage = { imagePacks.changed() } }
    /** 只看配置（不读密钥）：有没有选「生图」模型。 */
    fun gameImageConfigured(): Boolean = aiBook.resolved(app.yejian.english.ai.config.AiUse.IMAGE).let { it.providerId != null && it.model.isNotEmpty() }
    fun gameImageLabel(): String { val r = aiBook.resolved(app.yejian.english.ai.config.AiUse.IMAGE); return aiBook.providerById(r.providerId)?.labelOf(r.model) ?: r.model }
    /** 「生图」实际用的模型。会取密钥，请在后台线程调用。 */
    fun gameImageModel(): app.yejian.english.ai.ImageModel? {
        val r = aiBook.resolved(app.yejian.english.ai.config.AiUse.IMAGE); val p = aiBook.providerById(r.providerId) ?: return null
        if (r.model.isEmpty()) return null
        return app.yejian.english.ai.ImageModel(r.baseUrl, providerKey(p.id), r.model, p.id, aiBook.concurrencyOf(p.id, r.model), p.labelOf(r.model))
    }
    fun gameTextConfigured(): Boolean = aiBook.resolved(app.yejian.english.ai.config.AiUse.TEXT).let { it.providerId != null && it.model.isNotEmpty() }
    /** 出图检测用「通用文本」模型（思考档位、并发都按它自己的设置）。会取密钥，请在后台线程调用。 */
    fun gameTextModel(): app.yejian.english.ai.CheckModel? {
        val u = app.yejian.english.ai.config.AiUse.TEXT
        val r = aiBook.resolved(u); val p = aiBook.providerById(r.providerId) ?: return null
        if (r.model.isEmpty()) return null
        return app.yejian.english.ai.CheckModel(app.yejian.english.ai.ConfiguredSenseAi.Target(r.baseUrl, providerKey(p.id), r.model, r.kind, aiBook.reasoningOf(u), false),
            p.id, aiBook.concurrencyOf(p.id, r.model), p.labelOf(r.model))
    }
    /**
     * 补中文释义：文章里已存的本句语境义 → 闪卡 / 生词本释义 → 离线词典（连词性）→ 以前检测时模型补的释义。
     * articleIds：优先用这些文章的语境义；为空时看所有文章。后台线程调用。
     */
    fun fillGameMeanings(words: List<app.yejian.english.domain.game.GameWord>, articleIds: List<String> = emptyList()): List<app.yejian.english.domain.game.GameWord> {
        if (words.none { app.yejian.english.domain.game.GameMeanings.missing(it.zh) }) return words
        val ctx = HashMap<String, app.yejian.english.domain.game.GameMeanings.Meaning>()
        val arts = (articleIds.mapNotNull { article(it) } + articles.value.filter { it.id !in articleIds })
        for (a in arts) for (t in senseTargets(a)) {
            val r = lookup.cachedSense(t) ?: continue
            if (r.contextMeaningZh.isBlank()) continue
            val heads = listOfNotNull(r.headword.takeIf { it.isNotBlank() }, t.local.entry?.headword, t.local.surface).map { it.trim().lowercase() }
            heads.forEach { h -> ctx.putIfAbsent(h, app.yejian.english.domain.game.GameMeanings.Meaning(r.contextMeaningZh)) }
        }
        val cardZh = HashMap<String, app.yejian.english.domain.game.GameMeanings.Meaning>()
        book.cards.values.filter { !it.excluded && !app.yejian.english.domain.game.GameMeanings.missing(it.senseZh) }.forEach { c -> cardZh.putIfAbsent(c.point.headword.lowercase(), app.yejian.english.domain.game.GameMeanings.Meaning(c.senseZh, c.point.pos)) }
        fun meaningOf(e: app.yejian.english.domain.dict.DictEntry?) = e?.senses?.firstOrNull()?.zh?.let { app.yejian.english.domain.game.GameMeanings.Meaning(it, e.pos) }
        // v1.0.19：存下来的释义就是词典第一行（词典来的，不是语境义 / 自己改的）→ 换成常用义（along：平行地 → 沿着）
        val fixed = app.yejian.english.domain.game.GameMeanings.preferPrimary(words,
            first = { l -> meaningOf(dict.lookup(l).firstOrNull()) },
            primary = { l -> meaningOf(app.yejian.english.domain.dict.PrimarySense.pick(dict.lookup(l))) })
        return app.yejian.english.domain.game.GameMeanings.fill(fixed,
            context = { w -> ctx[w.word.trim().lowercase()] },
            card = { l -> cardZh[l] },
            dict = { l -> meaningOf(app.yejian.english.domain.dict.PrimarySense.pick(dict.lookup(l))) },
            saved = { l -> game.savedZh(l) })
    }
    /** 选词来源：某篇文章里还没掌握的词 + 这篇文章的闪卡词（后台线程算）。 */

    suspend fun gameWordsFromArticle(articleId: String): List<app.yejian.english.domain.game.GameWord> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val a = article(articleId) ?: return@withContext emptyList()
        val lem = cardLemmas(); val mastered = masteredHeadwords()
        val segs = a.current.segments
        fun sentenceOf(surface: String) = segs.firstOrNull { it.text.contains(surface) }?.text.orEmpty()
        val cards = book.cards.values.filter { !it.excluded && it.occurrences.any { o -> o.articleId == a.id } }.map { c ->
            app.yejian.english.domain.game.GameWord(c.point.headword, c.senseZh, c.point.pos, c.occurrences.firstOrNull { it.articleId == a.id }?.let(::resolveOccurrence).orEmpty(), c.point.headword !in mastered, "闪卡") }
        val cands = candidateGen.generate(a.id, a.current).filter { it.senseZh.isNotBlank() && wordBook.effective(it.point.headword, lem) != app.yejian.english.domain.vocab.WordStatus.KNOWN }.map { c ->
            app.yejian.english.domain.game.GameWord(c.point.headword, c.senseZh, c.point.pos, c.occurrences.firstOrNull { it.articleId == a.id }?.let(::resolveOccurrence).orEmpty(), c.point.headword !in mastered, "文章") }
        fillGameMeanings(app.yejian.english.domain.game.WordPool.merge(cards, cands), listOf(a.id))
    }
    /** 生词本：标了「不懂 / 学习中」的词 + 全部闪卡词。 */
    suspend fun gameWordsNotebook(): List<app.yejian.english.domain.game.GameWord> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val mastered = masteredHeadwords()
        val marks = wordBook.all().filter { it.status == app.yejian.english.domain.vocab.WordStatus.MARKED_UNKNOWN.name || it.status == app.yejian.english.domain.vocab.WordStatus.LEARNING.name }.mapNotNull { m ->
            val e = app.yejian.english.domain.dict.PrimarySense.pick(dict.lookup(m.lemma)) ?: return@mapNotNull null
            val s = e.senses.firstOrNull() ?: return@mapNotNull null
            app.yejian.english.domain.game.GameWord(e.headword, s.zh, e.pos, s.example, true, "生词本") }
        val cards = book.cards.values.filter { !it.excluded && !it.isDemo }.map { c -> app.yejian.english.domain.game.GameWord(c.point.headword, c.senseZh, c.point.pos, "", c.point.headword !in mastered, "闪卡") }
        fillGameMeanings(app.yejian.english.domain.game.WordPool.merge(marks, cards))
    }
    /** 考试词表：只抽还没掌握的词。 */
    suspend fun gameWordsExam(bankId: String): List<app.yejian.english.domain.game.GameWord> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val b = banks.banks[bankId] ?: return@withContext emptyList(); val mastered = masteredHeadwords(); val lem = cardLemmas()
        b.entries.filter { it.zh.isNotBlank() && it.headword.lowercase() !in mastered && wordBook.effective(it.headword, lem) != app.yejian.english.domain.vocab.WordStatus.KNOWN }
            .map { app.yejian.english.domain.game.GameWord(it.headword, it.zh, it.pos, it.example, true, b.name.substringBefore(' ')) }.let { fillGameMeanings(it) }
    }
    fun gameBanks(): List<Pair<String, String>> = banks.banks.values.filter { it.entries.isNotEmpty() }.map { it.id to it.name.substringBefore(' ').substringBefore('（') }
    /** 闪卡里 FSRS 已掌握（stability > 21）的词头。 */
    private fun masteredHeadwords(): Set<String> = book.cards.values.filterNot { it.isDemo || it.excluded }.groupBy { it.point.headword }.filter { (_, cs) -> cs.all { scheduler.state(it.id).let { s -> !s.isNew && s.stability > 21 } } }.keys
    /** 错词一键加进闪卡（拼写卡，和考试词表同一个考点编号，已有的只复用不重复建）。返回加入 / 复用的张数。 */
    fun addGameWordsToCards(words: List<app.yejian.english.domain.game.GameWord>): Int {
        if (words.isEmpty()) return 0
        val cands = words.distinctBy { it.key }.map { w -> val pt = app.yejian.english.domain.vocab.BankEntry(w.word.trim().lowercase(), w.pos, w.zh).point
            Candidate(pt, w.zh, emptyList(), false) }
        val plan = book.plan(cands, CardMode.SPELL)
        val r = commitCards("game-" + UUID.randomUUID().toString().take(8), plan, CardMode.SPELL, false)
        return r.created.size + plan.reuseCount
    }
    val scheduler = ReviewScheduler()
    var book = CardBook()
    val drafts = DraftStore()
    var events = LearningEventLog(); private set
    val suggestions = SuggestionGate { }

    val articles = MutableStateFlow<List<Article>>(emptyList())
    val cardsVersion = MutableStateFlow(0)
    val reviewClock = MutableStateFlow(System.currentTimeMillis())
    fun refreshReviewTime() { reviewClock.value = System.currentTimeMillis() }
    val loaded = MutableStateFlow(false)
    val dark = MutableStateFlow<Boolean?>(null)
    val prefs = MutableStateFlow(ReadingPrefs())
    val retention = MutableStateFlow(0.9)

    val loadError = MutableStateFlow<String?>(null)
    private var loading = false
    fun startLoading() {
        if (loading || loaded.value) return
        loading = true
        loadError.value = null
        viewModelScope.launch {
            try { loadAll() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { loadError.value = "读取学习数据失败，请检查设备存储空间后重试。" }
            finally { loading = false }
        }
    }

    init { startLoading(); viewModelScope.launch { loadBundledDict() }
        // 后台预热 Keystore：提前解密已保存的密钥，点词 / 一键语境义时不再在主线程跨进程解密
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { (vault as? app.yejian.english.data.KeystoreVault)?.warm() } } }

    val restoring = MutableStateFlow(false)
    val restoreMessage = MutableStateFlow<String?>(null)
    val canUndoRestore = MutableStateFlow(false)
    private var rollback: app.yejian.english.domain.backup.RestoreManager? = null

    // A restore belongs to the app, even if the settings page is recreated.
    fun applyRestore(staged: app.yejian.english.domain.backup.RestoreManager? = null) {
        if (restoring.value || loading) return
        val manager = staged ?: rollback ?: return
        if (sessions.busy.value.isNotBlank() || (smartWorker.isInitialized() && organizer.busy.value.isNotBlank()) || redraws.blockRestore || tasks.items.any { it.status=="进行中" || it.status=="等待确认" } || savingCards.value > 0 || bankSaving.value || translating.value.isNotEmpty() ||
            senseBatch.value.values.any { it.running } || game.prep.running) {
            restoreMessage.value = "请先处理任务中心的进行中任务和待确认配图，再重试。"
            return
        }
        restoring.value = true
        restoreMessage.value = null
        viewModelScope.launch {
            var replaced = false
            try {
                articleLock.withLock {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            game.flushNow()
                            if (staged != null) {
                                val outcome = manager.commit(confirmedOverwrite = true)
                                check(outcome.ok)
                                "恢复完成，已重新加载学习数据。请重新配置 AI 服务。"
                            } else {
                                check(manager.undoLastRestore())
                                "已回退上一次恢复。"
                            }
                        }
                        replaced = true
                        sessions.afterRestore()
                        tasks.reset()
                        rollback = staged
                        canUndoRestore.value = rollback != null
                        game.go(app.yejian.english.game.GameScreen.Hub)
                        wordImportDraft.value = ""
                        loadAll()
                        restoreMessage.value = result
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) {
                if (replaced) {
                    loaded.value = false
                    loadError.value = "数据已替换，但重新读取失败。请检查存储空间后重试。"
                } else restoreMessage.value = "操作未完成，请检查备份内容和存储空间。"
            } finally { restoring.value = false }
        }
    }

    val wordImportDraft = MutableStateFlow("")
    suspend fun loadAll() {
        studyJump.value = null
        study.reset()
        spaceBook.load(repo.loadSpaces()); spaceBook.ensureDefault(System.currentTimeMillis())?.let { repo.saveSpace(it) }
        spaceBook.migrateDefaultName(System.currentTimeMillis())?.let { repo.saveSpace(it) } // 收件箱 → 默认书架（id 不变）
        translationJobs.values.toList().forEach { it.cancel() }
        senseJobs.values.toList().forEach { it.cancel() }
        showTranslation.value = emptySet()
        translateError.value = emptyMap()
        practicePages.clear()
        targetDraft = null; openRetry = false; practiceKind = null
        val rawArticles = repo.loadArticles()
        val priorSpaces = rawArticles.associate { it.id to it.spaceId }
        trash.value = rawArticles.filter { it.trashedAt != null }
        articles.value = spaceBook.sanitize(rawArticles.filter { it.trashedAt == null })
        articles.value.filter { a -> priorSpaces[a.id] != a.spaceId }.forEach { repo.saveArticle(it) }
        wordBook.load(repo.loadWords())
        val cs = repo.loadCards()
        scheduler.reset(); reviewEvents.clear(); draftFailures.value = emptySet(); drafts.drafts.clear(); drafts.completed.clear()
        events = LearningEventLog()
        book = CardBook(cs.map { it.first }); cs.forEach { scheduler.states[it.first.id] = it.second }
        repo.loadDrafts().forEach { d -> runCatching { kotlinx.serialization.json.Json.decodeFromString<DraftKey>(d.key) }.getOrNull()?.let { k -> drafts.save(k, d.text); if (d.done) drafts.markDone(k) } }
        repo.loadEvents().forEach { events.record(it) }
        val kv = repo.kv()
        study.restore(kv)
        setRetention(kv["retention"]?.toDoubleOrNull()?.takeIf { it in 0.7..0.99 } ?: 0.9, persist = false)
        prefs.value = ReadingPrefs(kv["serif"]?.toBoolean() ?: true, kv["size"]?.toIntOrNull() ?: 21, kv["lh"]?.toFloatOrNull() ?: 1.65f)
        selectedSpace.value = kv["ui:space"] ?: app.yejian.english.domain.space.ALL_SPACES
        autoSense.value = kv["auto_sense"]?.toBooleanStrictOrNull() ?: true
        readFilter.value = app.yejian.english.domain.vocab.ReadFilter.ALL
        ttsPrefs.value = app.yejian.english.ai.TtsPrefs()
        policy = app.yejian.english.domain.strategy.CrossSourcePolicy()
        prompts.reset()
        beforeImport = null
        bankBatch.value = null
        bankError.value = null
        bankImporter = app.yejian.english.domain.vocab.PersonalBankImporter(banks)
        tasks.grades.clear()
        translations.value = kv.filterKeys { it.startsWith("trans:") }.mapNotNull { (k, v) -> runCatching { k.removePrefix("trans:") to kotlinx.serialization.json.Json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), v).map { it.ifBlank { null } } }.getOrNull() }.toMap()
        focusCache.preload(kv.filterKeys { it.startsWith(FOCUS_PREFIX) }.mapNotNull { (k, v) -> if (v.isBlank()) null else runCatching { k.removePrefix(FOCUS_PREFIX) to kotlinx.serialization.json.Json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), v) }.getOrNull() }.toMap())
        if (app.yejian.english.ai.RequestStats.counters.value.isEmpty()) app.yejian.english.ai.RequestStats.load(kv[app.yejian.english.ai.RequestStats.KV])
        translationChecker.preload(kv.filterKeys { it.startsWith(app.yejian.english.ai.TranslationChecker.PREFIX) || it.startsWith(app.yejian.english.ai.TranslationChecker.REF_PREFIX) })
        lookup.preload(kv.filterKeys { it.startsWith(SenseCache.PREFIX) }.mapNotNull { (k, v) -> val key = SenseCache.parse(k) ?: return@mapNotNull null
            runCatching { key to kotlinx.serialization.json.Json.decodeFromString(app.yejian.english.domain.ai.AiSenseResult.serializer(), v) }.getOrNull() }.toMap())
        refreshSpaces()
        dark.value = kv["dark"]?.toBooleanStrictOrNull()
        lastExport.value = kv["lastExport"]
        studyMinutes.value = kv["pos:minutes"]?.toIntOrNull()?.takeIf { it in listOf(5,15,30) } ?: 15
        overview.value = kv["pos:overview"].toBoolean()
        readProgress.value = emptyMap()
        readerPositions.clear()
        kv.filterKeys { it.startsWith("pos:anchor:") }.forEach { (key, raw) ->
            val coords = raw.split(",").mapNotNull { it.toIntOrNull() }
            if (coords.size == 2) readerPositions[key.removePrefix("pos:anchor:")] = coords[0] to coords[1]
        }
        kv.filterKeys { it.startsWith("pos:read:") }.forEach { (k, x) -> x.toFloatOrNull()?.let { readProgress.value = readProgress.value + (k.removePrefix("pos:read:") to it) } }
        lastOpened.value = kv["pos:last"]
        kv["ui:readfilter"]?.let { f -> runCatching { readFilter.value = app.yejian.english.domain.vocab.ReadFilter.valueOf(f) } }
        // v3 升级：一次性按旧阅读进度推断阅读状态
        if (kv["migr:status3"] == null) { writeArticles(app.yejian.english.domain.space.Shelf.inferLegacyStatus(articles.value, readProgress.value)); repo.putKv("migr:status3", "1") }
        aiCenter.all().forEach { aiCenter.remove(it.id) }
        aiBook.data = app.yejian.english.ai.config.AiBook().data
        taskThinking.clear()
        taskEffort.clear()
        kv.filterKeys { it.startsWith("ai:cfg:") }.values.filter { it.isNotBlank() }.forEach { v -> runCatching { aiCenter.upsert(kotlinx.serialization.json.Json.decodeFromString(app.yejian.english.ai.config.ServiceConfig.serializer(), v)) } }
        kv["prompt:center"]?.let { v -> runCatching { prompts.import(kotlinx.serialization.json.Json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), v)) } }
        kv["strategy:policy"]?.let { v -> runCatching { policy.import(v.lines().filter { it.isNotBlank() }) } }
        practiceAttempts.value = kv.filterKeys { it.startsWith("pos:attempt:") }.values.mapNotNull { v -> runCatching { kotlinx.serialization.json.Json.decodeFromString(app.yejian.english.domain.practice.PracticeAttempt.serializer(), v) }.getOrNull() }
        // AI 模型配置：新结构优先；旧版五能力配置一次性迁移为「服务商 + 模型」
        val bookRaw = kv["ai:book"]
        if (!bookRaw.isNullOrBlank()) aiBook.data = app.yejian.english.ai.config.AiBook.decode(bookRaw).data
        else if (aiCenter.all().isNotEmpty()) {
            val (nb, keyMap) = app.yejian.english.ai.config.AiBook.migrate(aiCenter.all())
            aiBook.data = nb.data
            keyMap.forEach { (old, new) -> val oldRef = old.removeSuffix("#ocr"); vault.get(oldRef)?.let { secret ->
                val host = if (new == "ocr_key") hostKeyOf(aiBook.data.ocr.baseUrl) else hostKeyOf(aiBook.providers.firstOrNull { it.keyRef == new }?.baseUrl.orEmpty())
                if (vault.get(new) == null) vault.put(new, secret, host) } }
            repo.putKv("ai:book", app.yejian.english.ai.config.AiBook.encode(aiBook))
        }
        applyPrefKv(aiBook, kv)
        syncAiCenter()
        kv.filterKeys { it.startsWith("ai:task:") }.forEach { (k, id) -> if (id.isNotBlank()) aiCenter.setTaskDefault(k.removePrefix("ai:task:"), id) }
        kv.filterKeys { it.startsWith("ai:taskeffort:") }.forEach { (k, v) -> if (v.isNotBlank()) taskEffort[k.removePrefix("ai:taskeffort:")] = v }
        kv.filterKeys { it.startsWith("ai:taskthink:") }.forEach { (k, m) -> runCatching { taskThinking[k.removePrefix("ai:taskthink:")] = app.yejian.english.ai.config.ThinkingMode.valueOf(m) } }
        aiVersion.value++
        banks.banks.entries.removeAll { it.value.status == app.yejian.english.domain.vocab.BankStatus.PERSONAL }
        kv.filterKeys { it.startsWith("bank:") }.forEach { (k, v) -> runCatching {
            val entries = kotlinx.serialization.json.Json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(app.yejian.english.domain.vocab.BankEntry.serializer()), v)
            val id = k.removePrefix("bank:")
            banks.banks[id] = app.yejian.english.domain.vocab.WordBank(id, if (id == "mine") "我的词库" else id, "用户导入", "1", app.yejian.english.domain.vocab.BankStatus.PERSONAL, entries.toMutableList())
        } }
        kv.filterKeys { it.startsWith("strategy:bank:") }.forEach { (k, v) -> policy.setSource(app.yejian.english.domain.strategy.LearnSource.BankSrc(k.removePrefix("strategy:bank:")), app.yejian.english.domain.strategy.SourcePolicy(v.split(",").filter { it.isNotEmpty() }.mapNotNull { name -> CardMode.entries.find { it.name == name } }.toSet())) }
        banksVersion.value++
        game.preload(kv.filterKeys { it.startsWith(app.yejian.english.domain.game.GameKv.PREFIX) })
        kv["tts:prefs"]?.let { s -> runCatching { kotlinx.serialization.json.Json.decodeFromString(app.yejian.english.ai.TtsPrefs.serializer(), s) }.getOrNull()?.let { ttsPrefs.value = it } }
        runCatching { migrateVoiceServices() }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { gameImageCache.load(); redraws.open() } }
        wordsVersion.value++
        cardsVersion.value++
        loaded.value = true
    }

    fun retryGameSave() {
        viewModelScope.launch {
            try { game.flushNow() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { game.writeFailed.value = true }
        }
    }

    val bankSaving = MutableStateFlow(false)
    val bankBatch = MutableStateFlow<app.yejian.english.domain.vocab.ImportBatch?>(null)
    val bankError = MutableStateFlow<String?>(null)
    private var beforeImport: app.yejian.english.domain.vocab.WordBank? = null
    fun saveImport(preview: app.yejian.english.domain.vocab.ParsePreview?) {
        if (bankSaving.value || restoring.value || (preview == null && bankBatch.value == null)) return
        val work=tasks.begin(if(preview==null) "撤销导入" else "个人词库导入")
        bankSaving.value = true
        bankError.value = null
        val originalDraft = wordImportDraft.value
        viewModelScope.launch {
            try {
                articleLock.withLock {
                    val original = banks.banks["mine"]
                    val temp = app.yejian.english.domain.vocab.BankRegistry()
                    original?.let { temp.banks["mine"] = it.copy(entries = it.entries.toMutableList()) }
                    val importer = app.yejian.english.domain.vocab.PersonalBankImporter(temp)
                    val batch = preview?.let { importer.commit("wl:" + UUID.randomUUID(), "mine", it) }
                    val next = if (preview != null) temp.banks["mine"] else beforeImport
                    val encoded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(app.yejian.english.domain.vocab.BankEntry.serializer()), next?.entries.orEmpty())
                    }
                    if(next==null) db.dao().removeEntry("bank:mine") else repo.putKv("bank:mine", encoded)
                    if (next == null) banks.banks.remove("mine") else banks.banks["mine"] = next
                    beforeImport = if (preview != null) original else null
                    bankBatch.value = batch
                    if (preview != null && wordImportDraft.value == originalDraft) wordImportDraft.value = ""
                    banksVersion.value++
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { bankError.value = "保存失败，词库未变更，请检查存储空间后重试。" }
            finally { bankSaving.value = false; tasks.finish(work,bankError.value ?: "已保存",bankError.value==null) }
        }
    }
    fun setBankModes(id: String, modes: Set<CardMode>) { policy.setSource(app.yejian.english.domain.strategy.LearnSource.BankSrc(id), app.yejian.english.domain.strategy.SourcePolicy(modes)); viewModelScope.launch { repo.putKv("strategy:bank:$id", modes.joinToString(",")) }; banksVersion.value++ }
    fun learnState(p: TestPoint): app.yejian.english.domain.vocab.LearnState {
        val ids = book.cards.values.filter { !it.isDemo && !it.excluded && it.point.headword == p.headword && it.point.pos == p.pos && (p.senseId == null || it.point.senseId == p.senseId) }.map { it.id }
        if (ids.isEmpty()) return app.yejian.english.domain.vocab.LearnState.NOT_IN_CARDS
        val s = ids.map { scheduler.state(it) }
        return when { s.all { it.isNew } -> app.yejian.english.domain.vocab.LearnState.NEW; s.all { it.stability > 21 } -> app.yejian.english.domain.vocab.LearnState.MASTERED; else -> app.yejian.english.domain.vocab.LearnState.LEARNING }
    }
    fun markExported(info: String) { lastExport.value = info; viewModelScope.launch { repo.putKv("lastExport", info) } }

    fun article(id: String) = articles.value.firstOrNull { it.id == id }


    internal val agentStore by lazy { AgentStore(this,db,repo,articleLock){refreshSpaces()} }
    internal val sessions by lazy { AgentSessions(this,getApplication(),viewModelScope) }
    private val smartWorker=lazy { SmartOrganizer(this,getApplication(),viewModelScope) }
    val organizer by smartWorker

    suspend fun saveOrganized(d:SmartDraft):List<Article> = articleLock.withLock {
        val before=articles.value
        val removed=trash.value
        val prior=spaces.value
        val shelf=app.yejian.english.domain.space.SpaceBook(prior)
        val changed=linkedMapOf<String,Article>()
        check((before+removed).none { it.sourceInfo?.batch==d.id }){"这批文章已保存"}
        require(d.pages.none {it.pending || (!it.exclude && it.error.isNotBlank())}){"请处理失败页或明确跳过"}
        val rows=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default){
            SmartRules.verify(d)
            SmartRules.match(d.rows,before+removed)
        }
        check(rows.map { it.duplicate }==d.rows.map { it.duplicate }){"书架已变化，请重新查重"}
        val now=System.currentTimeMillis()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default){
            rows.forEachIndexed { i,row->
                if(!row.ready())return@forEachIndexed
                require(row.title.isNotBlank() && row.space.trim().length in 1..20 && row.paragraphs().isNotEmpty()){"请补全标题、正文和空间名（最多20字）"}
                val dest=shelf.all().firstOrNull { it.name.equals(row.space.trim(),true) } ?:
                    (shelf.create(row.space,now) as? app.yejian.english.domain.space.SpaceResult.Ok)?.space
                    ?: error("空间名称不可用，请在预览中修改")
                val oldId=if(row.existing.isNotBlank())row.existing else if(row.action in listOf("新版本","关联"))row.duplicate else ""
                val old=before.firstOrNull { it.id==oldId }
                require(oldId.isEmpty() || old!=null && oldId !in changed){"目标文章不存在或被同时修改"}
                val info=row.info(d.id,i).copy(savedSpace=dest.id,savedTitle=row.title.trim(),savedGroup=row.group.trim())
                val a=when {
                    old!=null && row.existing.isNotBlank()-> {
                        check(SmartRules.fingerprint(old.current.fullText)==SmartRules.fingerprint(row.parts.joinToString(" "){it.text})){"已有文章已更新，请重新选择"}
                        val base=if(row.repair)app.yejian.english.domain.importer.ReadingFlow.repaired(old,row.paragraphs()) else old
                        base.copy(spaceId=dest.id,sourceInfo=(old.sourceInfo ?: info.copy(batch="",original="")).copy(group=row.group,topic=row.topic,difficulty=row.grade,repairedVersion=if(base!==old)base.current.versionNo else old.sourceInfo?.repairedVersion ?: 0))
                    }
                    old!=null && row.action=="关联"->{
                        require(old.spaceId==dest.id && row.group.isNotBlank()){"关联仅适用于原空间内的分组"}
                        val meta=old.sourceInfo ?: info.copy(batch="",original="",group="")
                        old.copy(sourceInfo=meta.copy(links=(meta.links+row.group).distinct()))
                    }
                    old!=null->{
                        val v=ArticleFactory.create(old.id,old.title,row.paragraphs(),false,now).current
                        old.copy(versions=old.versions+v.copy(versionNo=old.current.versionNo+1),sourceInfo=info.copy(batch=""),spaceId=dest.id)
                    }
                    else->ArticleFactory.create(UUID.randomUUID().toString(),row.title.trim(),row.paragraphs(),false,now-i,dest.id).copy(sourceInfo=info)
                }
                require(a.current.segments.isNotEmpty()){"正文为空"}
                require(kotlinx.serialization.json.Json.encodeToString(Article.serializer(),a).toByteArray().size<1500000){"单篇内容太大，请在段落处分篇"}
                changed[a.id]=a
            }
        }
        check(changed.isNotEmpty()){"没有待保存文章"}
        check(before===articles.value && removed===trash.value && prior===spaces.value){"资料已变化，请重新确认"}
        val added=shelf.all().filter { x->prior.none { it.id==x.id } }
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable){
            db.withTransaction {
                added.forEach { repo.saveSpace(it) }
                changed.values.forEach { repo.saveArticle(it) }
            }
            spaceBook.load(spaceBook.all()+added)
            refreshSpaces()
            articles.value=changed.values.toList()+articles.value.filterNot { it.id in changed }
        }
        changed.values.toList()
    }

    suspend fun undoOrganized(batch:String):Int=articleLock.withLock {
        require(batch.isNotEmpty())
        val learned=events.all().mapNotNull { it.articleId }.toSet()+
            book.cards.values.flatMap { c->c.occurrences.map { it.articleId } }+drafts.drafts.keys.map { it.articleId }
        val gone=articles.value.filter { a->
            a.sourceInfo?.batch==batch && a.sourceInfo.savedTitle==a.title && a.sourceInfo.savedSpace==a.spaceId &&
            a.sourceInfo.savedGroup==a.sourceInfo.group && a.sourceInfo.links.isEmpty() && a.id !in learned && a.lastOpenedAt==0L &&
            a.id !in readProgress.value && a.versions.size==1 && a.readingStatus=="UNREAD" &&
            !a.favorite && !a.archived && !a.isPinned && a.corrections.isEmpty() && a.tags.isEmpty()
        }.map { it.copy(trashedAt=System.currentTimeMillis()) }
        val ids=gone.map {it.id}.toSet()
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable){
            db.withTransaction { gone.forEach {repo.saveArticle(it)} }
            articles.value=articles.value.filterNot {it.id in ids}
            trash.value=gone+trash.value
        }
        gone.size
    }

    suspend fun importDocument(d: ImportDraft, target: String): Article = articleLock.withLock {
        val a = ArticleFactory.create(UUID.randomUUID().toString(), d.title, d.paragraphs, false, System.currentTimeMillis(), spaceBook.resolve(target))
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            repo.saveArticle(a)
            articles.value = listOf(a) + articles.value
        }
        a
    }
    fun importArticle(d: ImportDraft, isDemo: Boolean = false, spaceId: String = app.yejian.english.domain.space.DEFAULT_SPACE_ID): Article {
        val a = ArticleFactory.create(UUID.randomUUID().toString(), d.title, d.paragraphs, isDemo, System.currentTimeMillis(), spaceBook.resolve(spaceId))
        articles.value = listOf(a) + articles.value
        commitArticles { repo.saveArticle(a) }
        return a
    }
    fun openDemo(): Article = articles.value.firstOrNull { it.isDemo } ?: run {
        if (trash.value.any { it.id == "demo" }) { recover(setOf("demo")); return article("demo")!! }
        val a = ArticleFactory.create("demo", DemoArticle.TITLE, DemoArticle.PARAGRAPHS, true, System.currentTimeMillis())
        articles.value = articles.value + a; commitArticles { repo.saveArticle(a) }; a
    }
    fun updateArticle(a: Article) {
        val prior = article(a.id) ?: return
        val changed = prior.current.versionNo != a.current.versionNo
        if (changed) {
            readProgress.value -= a.id
            practicePages.remove(translationKey(prior))
            translationJobs[translationKey(prior)]?.cancel()
            stopSenseBatch(prior)
            tasks.grades.keys.filter { it.articleId==a.id && it.versionNo!=a.current.versionNo }
                .forEach { tasks.grades.remove(it)?.job?.cancel() }
        }
        articles.value = articles.value.map { if (it.id == a.id) a else it }
        commitArticles {
            repo.saveArticle(a)
            if (changed) db.dao().removeEntry("pos:read:" + a.id)
        }
    }

    val cardWriteError = MutableStateFlow<String?>(null)
    val cardFailures = MutableStateFlow(0)
    val savingCards = MutableStateFlow(0)
    fun commitCards(batchId: String, plan: DedupPlan, mode: CardMode, isDemo: Boolean, saved: () -> Unit = {}): BatchResult {
        book.batch(batchId)?.let { return it }
        val r = book.commit(batchId,plan,mode,isDemo=isDemo)
        saveCardBatches(listOf(r), isDemo, saved)
        return r
    }

    fun commitBankCards(grouped: Map<CardMode,List<Candidate>>, saved: (Int,Int) -> Unit) {
        if (restoring.value || savingCards.value > 0) return
        val plans = grouped.mapValues { (mode, words) -> book.plan(words, mode) }
        val results = plans.map { (mode, plan) -> book.commit("bank:" + UUID.randomUUID(),plan,mode) }
        saveCardBatches(results,false) { saved(results.sumOf { it.created.size },plans.values.sumOf { it.reuseCount }) }
    }

    private fun saveCardBatches(results: List<BatchResult>, isDemo: Boolean, saved: () -> Unit) {
        val owner = book
        val ids = results.flatMap { r -> r.created + r.reusedLinks.map { it.first } }.distinct()
        if (ids.isEmpty()) { saved(); return }
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault().id
        val created = results.flatMap { it.created }.map { id ->
            val source = owner.cards[id]?.occurrences?.firstOrNull { article(it.articleId) != null }
            LearningEvent("create:$id",EventType.CARD_CREATED,id,source?.articleId,false,false,isDemo,now,zone)
        }
        val changes = ids.map { owner.cards.getValue(it) }
        val work=tasks.begin("闪卡制卡")
        savingCards.value++
        viewModelScope.launch {
            var persisted=false
            try {
                articleLock.withLock {
                    if (owner !== book) return@withLock
                    val rows = changes.filter { it.id in owner.cards }.map { it to scheduler.state(it.id) }
                    db.withTransaction {
                        rows.forEach { (card,srs) -> repo.saveCard(card,srs) }
                        created.forEach { check(repo.recordEvent(it)) }
                    }
                    persisted=true
                    created.forEach { events.record(it) }
                    cardsVersion.value++
                    if(!isDemo) work.cards=results.flatMap { it.created }
                    tasks.finish(work,"新建 ${created.size} · 新增出处 ${results.sumOf { it.reusedLinks.size }}")
                    saved()
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) {
                if(persisted) {
                    cardWriteError.value="已保存，请重新打开闪卡查看。"
                    tasks.finish(work,"已保存")
                    return@launch
                }
                results.asReversed().forEach { owner.undo(it.batchId) }
                cardFailures.value++
                cardWriteError.value = "本批制卡未保存，已撤回本批变更。请检查存储空间后重新制卡。"
                cardsVersion.value++
            } finally { savingCards.value--; if(work.status=="进行中") tasks.finish(work,"未保存，请重新制卡",false) }
        }
        cardsVersion.value++
    }

    fun undoBatch(batchId: String, r: BatchResult) {
        val owner = book
        viewModelScope.launch {
            articleLock.withLock {
                if (book !== owner || owner.batch(batchId) != r) return@withLock
                if (r.created.any { !scheduler.state(it).isNew }) {
                    cardWriteError.value = "本批已有学习记录，已保留卡片和排期。"
                    return@withLock
                }
                val changed = r.reusedLinks.groupBy({ it.first },{ it.second }).mapNotNull { (id,links) ->
                    owner.cards[id]?.let { it.copy(occurrences=it.occurrences-links.toSet()) to scheduler.state(id) }
                }
                try {
                    db.withTransaction {
                        r.created.forEach { repo.deleteCard(it); db.dao().deleteEvent("create:$it") }
                        changed.forEach { (card,srs) -> repo.saveCard(card,srs) }
                    }
                    owner.undo(batchId)
                    r.created.forEach { events.removeCreation(it) }
                    cardsVersion.value++
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { cardWriteError.value = "无法撤销，本批卡片和记录已保留。" }
            }
        }
    }

    internal fun reviewId(rec: ReviewRecord) = reviewEvents[rec]?.eventId
    internal fun reviewById(id: String) = reviewEvents.entries.firstOrNull { it.value.eventId == id }?.key
    private val reviewEvents = java.util.IdentityHashMap<ReviewRecord, LearningEvent>()

    private suspend fun persistReview(event: LearningEvent, snapshot: SrsState): Boolean {
        val card = book.cards[event.itemKey] ?: return false
        return try {
            db.withTransaction {
                repo.saveCard(card, snapshot)
                check(repo.recordEvent(event))
            }
            events.record(event)
            true
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { false }
    }

    suspend fun rate(cardId: String, r: Rating, kind: QueueKind, articleId: String?, isDemo: Boolean, helped: Boolean): ReviewRecord? {
        if (kind == QueueKind.FREE_PRACTICE) return null
        return articleLock.withLock {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                val now = System.currentTimeMillis()
                val before = scheduler.state(cardId)
                val rec = ReviewRecord(cardId,before,scheduler.fsrs.review(before,r,now),r,now)
                val event = LearningEvent(UUID.randomUUID().toString(),EventType.CARD_REVIEW,cardId,articleId,
                    before.isNew,helped,isDemo,now,ZoneId.systemDefault().id,r != Rating.AGAIN,
                    rating=r.name,nextDue=rec.after.due)
                if (!persistReview(event,rec.after)) return@withContext null
                scheduler.commit(rec)?.let { reviewEvents.remove(it) }
                reviewEvents[rec] = event
                cardsVersion.value++
                rec
            }
        }
    }

    suspend fun undoRate(rec: ReviewRecord): Boolean = articleLock.withLock {
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            val prior = reviewEvents[rec] ?: return@withContext false
            if (!scheduler.canUndo(rec)) return@withContext false
            val undo = prior.copy(eventId=UUID.randomUUID().toString(),undoesEventId=prior.eventId,
                epochMillis=System.currentTimeMillis(),zoneId=ZoneId.systemDefault().id,
                correct=null,firstIndependent=false,helped=false,rating=null,nextDue=null)
            if (!persistReview(undo,rec.before)) return@withContext false
            scheduler.undoIfCurrent(rec)
            reviewEvents.remove(rec)
            cardsVersion.value++
            true
        }
    }

    internal fun recordTranslation(key: DraftKey, revision: Boolean, correct: Boolean) {
        val a = article(key.articleId) ?: return
        if (a.isDemo) return
        val item = "${a.id}:${key.versionNo}:${key.granularity}:${key.unitId}"
        record(EventType.TRANSLATION_SUBMIT, item, a.id, false, correct, first = !revision,
            idKey = "translation:$item:$revision", granularity = key.granularity.name, revision = revision)
    }

    fun record(type: EventType, item: String, articleId: String?, isDemo: Boolean, correct: Boolean?, helped: Boolean = false, first: Boolean = false, undoes: String? = null, idKey: String? = null, granularity: String? = null, revision: Boolean = false) {
        val e = LearningEvent(idKey ?: UUID.randomUUID().toString(), type, item, articleId, first, helped, isDemo, System.currentTimeMillis(), ZoneId.systemDefault().id, correct, undoes, granularity=granularity, revision=revision)
        require(type != EventType.CARD_REVIEW)
        if (events.record(e)) viewModelScope.launch { repo.recordEvent(e) }
    }

    val draftFailures = MutableStateFlow<Set<DraftKey>>(emptySet())
    fun saveDraft(k: DraftKey, text: String) {
        drafts.save(k,text)
        viewModelScope.launch {
            articleLock.withLock {
                if (drafts.drafts[k] != text) return@withLock
                try {
                    repo.saveDraft(kotlinx.serialization.json.Json.encodeToString(DraftKey.serializer(),k),text,k in drafts.completed)
                    draftFailures.value -= k
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { draftFailures.value += k }
            }
        }
    }
    fun markDone(k: DraftKey) { drafts.markDone(k); saveDraft(k, drafts.get(k)) }

    fun setRetention(v: Double, persist: Boolean = true) { retention.value = v; scheduler.fsrs = Fsrs(v); if (persist) viewModelScope.launch { repo.putKv("retention", v.toString()) } }
    fun setPrefs(p: ReadingPrefs) { prefs.value = p; viewModelScope.launch { repo.putKv("serif", p.serif.toString()); repo.putKv("size", p.sizeSp.toString()); repo.putKv("lh", p.lineHeight.toString()) } }
    fun setDark(v: Boolean?) { dark.value = v; viewModelScope.launch { repo.putKv("dark", v.toString()) } }
}
