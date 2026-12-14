package app.yejian.english

import android.app.Application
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
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.util.UUID

/**
 * 应用状态容器。AI 接线（批次A）：翻译批改/练习出题/点词/排序/全文翻译均接「通用文本」真实模型；
 * 仅模拟模式（FakeMode != NORMAL，开发与测试）才用测试替身并以 *IsFake 标记供 UI 明示；
 * 未配置（无模型或无密钥）时抛 AiNotConfiguredException，禁止替身冒充。
 * 统计隔离接口（给 Stats/UI 批）：PracticeAttempt.isDemo、LearningEvent.isDemo（record 时替身/示例自动打标）、
 * AiSenseResult.isFake/webUsed、translationIsFake/practiceIsFake/senseIsFake/ocrIsFake/isSimulationMode。
 */
class AppState(ctx: Application) : AndroidViewModel(ctx) {
    private val appContext = ctx.applicationContext
    private val db = Room.databaseBuilder(ctx, YejianDb::class.java, "yejian.db").addMigrations(app.yejian.english.data.db.MIGRATION_1_2, app.yejian.english.data.db.MIGRATION_2_3).build()
    private val repo = Repository(db.dao(), db)
    val localStore = app.yejian.english.data.RoomLocalStore(db, ctx.filesDir)
    val docReader = app.yejian.english.data.DocumentReader(ctx)
    /** 落盘失败上报（S6）：写库异常不再崩 App/沉默，UI 顶部横幅显示，可关闭。 */
    val writeError = MutableStateFlow<String?>(null)
    /** Keystore 解密失败上报（中23）：errorListener 接到这里，UI 提示重新填写密钥。 */
    val vaultError = MutableStateFlow<String?>(null)
    /** 统一串行写入口（S6）：所有 fire-and-forget 落盘走这里，try/catch 上报不崩；Repository 内部 Mutex 串行。 */
    private fun launchWrite(what: String = "保存", block: suspend () -> Unit) {
        viewModelScope.launch {
            try { block() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                android.util.Log.e("yejian", "write failed: $what", e)
                writeError.value = what + "失败：" + (e.message ?: e.javaClass.simpleName) + "（数据可能未落盘，请重试或导出备份）"
            }
        }
    }
    /** 导入 PDF/Word 的原始文件暂存（中16）：入库时落 filesDir/attachments/<articleId>__<文件名>，备份据此打包原件。 */
    @Volatile private var pendingAttachment: Pair<String, ByteArray>? = null
    fun stageAttachment(fileName: String, bytes: ByteArray) { pendingAttachment = fileName to bytes }
    fun clearStagedAttachment() { pendingAttachment = null }
    /** 把暂存原件落到附件目录（文件名去路径穿越）；无暂存则无操作。更新已有文章版本时也可调。 */
    fun storeStagedAttachment(articleId: String) {
        val (name, bytes) = pendingAttachment ?: return; pendingAttachment = null
        val safe = name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^A-Za-z0-9._\\-\\u4e00-\\u9fff]"), "_").ifBlank { "original" }
        launchWrite("保存附件原件") { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val dir = java.io.File(appContext.filesDir, "attachments").apply { mkdirs() }
            val tmp = java.io.File(dir, articleId + "__" + safe + ".tmp-" + System.nanoTime())
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(java.io.File(dir, articleId + "__" + safe))) { tmp.copyTo(java.io.File(dir, articleId + "__" + safe), overwrite = true); tmp.delete() }
        } }
    }
    private val fakeOcr = app.yejian.english.ai.fake.FakeOcrService()
    /** 是否在模拟模式（开发与测试）：只有此时才允许测试替身。senseAi 初始化后求值。 */
    val isSimulationMode: Boolean get() = senseAi.isFakeMode
    val ocrIsFake: Boolean get() = ocr is app.yejian.english.ai.fake.FakeOcrService
    val ocrConfigured: Boolean get() = ocr !is app.yejian.english.ai.ocr.UnconfiguredOcrService
    /**
     * OCR 服务（中9）：有密钥走真实服务；无密钥且非模拟模式返回 UnconfiguredOcrService，
     * recognize 明确抛 AiNotConfiguredException，不再静默换模拟替身把假文本入库。
     * 模拟模式才用 FakeOcrService（ocrIsFake=true，UI 须明示）。
     */
    val ocr: app.yejian.english.ai.ocr.OcrService get() = when (aiBook.ocrProvider) {
        app.yejian.english.ai.config.OcrProvider.local -> app.yejian.english.ai.ocr.LocalTextOnlyOcr()
        app.yejian.english.ai.config.OcrProvider.kimi -> kimiKey().takeIf { it.isNotBlank() }?.let { k -> app.yejian.english.ai.ocr.KimiFileService(aiBook.data.ocr.kimiBaseUrl, { k }) }
            ?: if (isSimulationMode) fakeOcr else app.yejian.english.ai.ocr.UnconfiguredOcrService("还没有配置 Kimi 密钥")
        else -> ocrKey().takeIf { it.isNotBlank() }?.let { k -> app.yejian.english.ai.ocr.ConfiguredOcr(app.yejian.english.ai.ocr.DeepSeekOcrService(app.yejian.english.ai.ocr.OcrEndpoint.normalize(aiBook.data.ocr.baseUrl), { k }), { aiBook.ocrModes }) }
            ?: if (isSimulationMode) fakeOcr else app.yejian.english.ai.ocr.UnconfiguredOcrService("还没有配置 OCR 密钥")
    }
    /** ocr 的别名（任务清单口径名）。 */
    val ocrService: app.yejian.english.ai.ocr.OcrService get() = ocr
    val banks = app.yejian.english.domain.vocab.BankRegistry()
    /** 内置词典 / 考试词表加载完成后为 true。 */
    val dictReady = MutableStateFlow(false)
    /** 设置的二级页面全屏显示（隐藏底部导航），与 ai-flashcards 一致。 */
    val settingsSubPage = MutableStateFlow(false)
    val bankImporter = app.yejian.english.domain.vocab.PersonalBankImporter(banks)
    val policy = app.yejian.english.domain.strategy.CrossSourcePolicy()
    val backupCodec = app.yejian.english.domain.backup.BackupCodec()
    val lastExport = MutableStateFlow<String?>(null)
    val banksVersion = MutableStateFlow(0)
    // —— 阶段 3 ——
    val vault: app.yejian.english.ai.config.CredentialVault = app.yejian.english.data.KeystoreVault(ctx).also { kv ->
        kv.errorListener = { _, msg -> vaultError.value = msg }
    }
    val aiCenter = app.yejian.english.ai.config.AiConfigCenter()
    /** AI 模型配置（与 ai-flashcards 同一结构：服务商 → 模型 → 功能分配 → 思考强度）。 */
    val aiBook = app.yejian.english.ai.config.AiBook()
    private fun hostKeyOf(url: String): String = url.trim().toHttpUrlOrNull()?.let { it.host.lowercase() + ":" + it.port } ?: ""
    /** 主机变化待确认（S5）：改地址后密钥不自动跟随绑定，UI 弹确认后调 confirmHostChange 才 rebind；cancelHostChange 恢复旧地址。 */
    data class PendingHostChange(val providerId: String, val oldUrl: String, val newUrl: String, val oldHost: String, val newHost: String)
    val pendingHostChange = MutableStateFlow<PendingHostChange?>(null)
    fun confirmHostChange() { val p = pendingHostChange.value ?: return
        aiBook.providerById(p.providerId)?.let { vault.rebind(it.keyRef, hostKeyOf(p.newUrl)) }
        pendingHostChange.value = null; providerTests.remove(p.providerId); saveAiBook() }
    fun cancelHostChange() { val p = pendingHostChange.value ?: return
        if (p.oldUrl.isNotBlank()) aiBook.setBaseUrl(p.providerId, p.oldUrl)
        pendingHostChange.value = null; providerTests.remove(p.providerId); saveAiBook() }
    /**
     * 可用密钥：绑定主机与当前地址 host:port 精确一致才返回；不一致（改过地址未确认）返回空并挂 pendingHostChange，
     * 绝不把密钥发往未确认的新主机（统一 resolveTarget 校验，S5）。
     */
    fun providerKey(id: String): String { val p = aiBook.providerById(id) ?: return ""
        val secret = vault.get(p.keyRef) ?: return ""
        val bound = vault.boundHost(p.keyRef); val current = hostKeyOf(p.baseUrl)
        // current 为空（地址解析不出 host）也视为不匹配：绝不放行密钥
        if (bound != null && bound.isNotEmpty() && bound != current) {
            if (current.isNotEmpty() && (pendingHostChange.value?.providerId != id || pendingHostChange.value?.newUrl != p.baseUrl))
                pendingHostChange.value = PendingHostChange(id, "", p.baseUrl, bound, current)
            return ""
        }
        return secret }
    /** 是否存有密钥（不论主机绑定），供 UI 区分「没填」与「主机变化待确认」。 */
    fun hasProviderKey(id: String): Boolean = aiBook.providerById(id)?.let { vault.get(it.keyRef) != null } ?: false
    fun setProviderKey(id: String, key: String) { val p = aiBook.providerById(id) ?: return
        if (key.isBlank()) vault.remove(p.keyRef) else vault.put(p.keyRef, key.trim(), hostKeyOf(p.baseUrl)); providerTests.remove(id); saveAiBook() }
    /** OCR 密钥（S5）：ocrKeyRef 已保证同主机同服务商精确匹配才复用；再校验绑定主机与 OCR 地址一致。 */
    fun ocrKey(): String { val ref = aiBook.ocrKeyRef() ?: return ""
        val secret = vault.get(ref) ?: return ""
        val bound = vault.boundHost(ref); val current = hostKeyOf(aiBook.data.ocr.baseUrl)
        return if (bound != null && bound.isNotEmpty() && bound != current) "" else secret }
    fun setOcrKey(key: String) { if (key.isBlank()) { vault.remove("ocr_key"); aiBook.data = aiBook.data.copy(ocr = aiBook.data.ocr.copy(ownKey = false)) }
        else { vault.put("ocr_key", key.trim(), hostKeyOf(aiBook.data.ocr.baseUrl)); aiBook.data = aiBook.data.copy(ocr = aiBook.data.ocr.copy(ownKey = true)) }; saveAiBook() }
    /**
     * 改服务商地址（S5）：不再逐字自动 rebind 密钥。主机变化且已有密钥时挂 pendingHostChange，
     * 密钥在确认前不可用（providerKey 返回空）；UI 确认后 confirmHostChange 才绑定新主机。
     */
    fun setProviderBaseUrl(id: String, url: String) { val before = aiBook.providerById(id) ?: return
        val oldUrl = before.baseUrl; aiBook.setBaseUrl(id, url); providerTests.remove(id)
        val p = aiBook.providerById(id) ?: return
        val bound = vault.boundHost(p.keyRef); val current = hostKeyOf(p.baseUrl)
        if (vault.get(p.keyRef) != null && bound != null && bound.isNotEmpty() && current.isNotEmpty() && bound != current)
            pendingHostChange.value = PendingHostChange(id, oldUrl, p.baseUrl, bound, current)
        else if (pendingHostChange.value?.providerId == id) pendingHostChange.value = null
        saveAiBook() }
    fun kimiKey(): String { val ref = aiBook.kimiKeyRef() ?: return ""
        val secret = vault.get(ref) ?: return ""
        val bound = vault.boundHost(ref); val current = hostKeyOf(aiBook.data.ocr.kimiBaseUrl)
        return if (bound != null && bound.isNotEmpty() && bound != current) "" else secret }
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
        launchWrite("保存 AI 配置") { repo.putKvAll(mapOf("ai:book" to s) + pk) } }
    private fun syncAiCenter() { aiCenter.all().forEach { aiCenter.remove(it.id) }
        aiBook.toServiceConfigs().forEach { aiCenter.upsert(it); aiCenter.setCapabilityDefault(it.capability, it.id) } }
    suspend fun testUse(u: app.yejian.english.ai.config.AiUse, imagePngBase64: String? = null, imageConfirmed: Boolean = false): app.yejian.english.ai.config.ConnResult {
        val r = aiBook.resolved(u); val p = aiBook.providerById(r.providerId) ?: return app.yejian.english.ai.config.ConnResult(false, "还没选模型")
        val key = providerKey(p.id); val opt = app.yejian.english.ai.config.ProviderPreset.of(p.kind).keyOptional
        return when (u) {
            app.yejian.english.ai.config.AiUse.IMAGE -> app.yejian.english.ai.config.ConnTest.image(r.baseUrl, key, r.model, confirmed = imageConfirmed) // 生图真实计费，UI 确认后传 true（中14）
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
    fun searchKey(id: String): String { val secret = vault.get("search_key_" + id) ?: return ""
        val svc = aiBook.data.searchServices.firstOrNull { it.id == id } ?: return secret
        val bound = vault.boundHost("search_key_" + id)
        val current = hostKeyOf(if (svc.baseUrl.isNotBlank()) svc.baseUrl else "https://" + svc.k.site.substringBefore('/'))
        return if (bound != null && bound.isNotEmpty() && bound != current) "" else secret }
    fun setSearchKey(id: String, key: String) { val s = aiBook.data.searchServices.firstOrNull { it.id == id } ?: return
        if (key.isBlank()) vault.remove("search_key_" + id) else vault.put("search_key_" + id, key.trim(), hostKeyOf(if (s.baseUrl.isNotBlank()) s.baseUrl else "https://" + s.k.site.substringBefore('/')))
        searchTests.remove(id) }
    fun setSearchServices(list: List<app.yejian.english.ai.web.SearchService>) { aiBook.data = aiBook.data.copy(searchServices = list); saveAiBook() }
    /** 官方 DeepSeek 服务商的密钥（只给官方地址的 DeepSeek 搜索 / 抓取复用）。 */
    /** 官方 DeepSeek 密钥：kind=deepseek 且主机精确等于 api.deepseek.com 才算官方（S5，不用子串/endsWith）。 */
    fun officialDeepSeekKey(): String = aiBook.providers.filter { it.isDeepSeek }
        .map { providerKey(it.id) }.firstOrNull { it.isNotBlank() }.orEmpty()
    fun resolvedSearchKey(s: app.yejian.english.ai.web.SearchService): String {
        if (s.k != app.yejian.english.ai.web.SearchKind.deepseek) return searchKey(s.id)
        val own = searchKey(s.id); if (own.isNotBlank()) return own
        // 只有搜索地址为空（默认官方）或主机精确为官方时，才复用官方服务商密钥
        val host = s.baseUrl.trim().takeIf { it.isNotEmpty() }?.toHttpUrlOrNull()?.host?.lowercase()
        return if (s.baseUrl.isBlank() || host == "api.deepseek.com") officialDeepSeekKey() else ""
    }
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
    val prompts = app.yejian.english.domain.prompts.PromptCenter()
    /** 提示词中心接线（中1）：请求路径 system 提示词取用户启用模板渲染（数据变量只进 user 数据块）。 */
    val promptProvider: app.yejian.english.ai.PromptProvider = { task, values -> prompts.renderActiveSystem(task, values) }
    /** 真试运行（中1）：真渲染+结构校验，ok 才可启用；UI 调此函数，不要再硬编码 structureOk=true。 */
    fun trialRunPrompt(task: app.yejian.english.domain.prompts.PromptTask, version: Int, sample: Map<String, String>): app.yejian.english.domain.prompts.PromptCenter.TrialResult =
        prompts.trialRun(task, version, sample).also { savePrompts() }
    /** 练习出题（S2）：真实模型出题+内容校验；模拟模式才替身（practiceIsFake 明示）。 */
    val practiceAi = app.yejian.english.ai.ConfiguredPracticeAi(app.yejian.english.ai.fake.FakePracticeAi(), { senseAi.mode }, { textTarget() }, promptProvider = promptProvider)
    val practiceIsFake: Boolean get() = practiceAi.isFake
    val practiceAttempts = MutableStateFlow<List<app.yejian.english.domain.practice.PracticeAttempt>>(emptyList())
    val aiVersion = MutableStateFlow(0)
    val taskThinking = HashMap<String, app.yejian.english.ai.config.ThinkingMode>()
    val taskEffort = HashMap<String, String>()
    fun setTaskThinkingChoice(task: String, ch: app.yejian.english.ai.config.ThinkingChoice) {
        taskThinking[task] = ch.mode; if (ch.effort != null) taskEffort[task] = ch.effort else taskEffort.remove(task); aiVersion.value++
        launchWrite { repo.putKv("ai:taskthink:" + task, ch.mode.name); repo.putKv("ai:taskeffort:" + task, ch.effort ?: "") } }
    fun removeAiConfig(id: String) { aiCenter.remove(id); aiVersion.value++; launchWrite { repo.putKv("ai:cfg:" + id, "") } }
    fun setCapabilityDefault(cap: app.yejian.english.ai.config.Capability, id: String) { aiCenter.setCapabilityDefault(cap, id); aiVersion.value++; launchWrite { repo.putKv("ai:default:" + cap.name, id) } }
    fun setTaskOverride(task: String, id: String?) { if (id == null) aiCenter.clearTaskDefault(task) else aiCenter.setTaskDefault(task, id); aiVersion.value++; launchWrite { repo.putKv("ai:task:" + task, id ?: "") } }
    fun setTaskThinking(task: String, m: app.yejian.english.ai.config.ThinkingMode) { taskThinking[task] = m; aiVersion.value++; launchWrite { repo.putKv("ai:taskthink:" + task, m.name) } }
    var openTab = 0
    private var tts: android.speech.tts.TextToSpeech? = null
    /** 本机系统 TTS 发音（不联网、不外发）。 */
    @Volatile private var ttsReady = false
    @Volatile private var ttsPending: String? = null
    private fun ensureTts(): android.speech.tts.TextToSpeech = tts ?: android.speech.tts.TextToSpeech(getApplication()) { st ->
        if (st == android.speech.tts.TextToSpeech.SUCCESS) tts?.let { it.language = java.util.Locale.US; ttsReady = true
            ttsPending?.let { p -> ttsPending = null; it.speak(p, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "w") } } }.also { tts = it }
    /** 预热发音引擎：查词浮层弹出动画结束后再初始化（构造 TextToSpeech 在部分机型上要几百毫秒），点发音时即刻出声。 */
    fun warmTts() { runCatching { ensureTts() } }
    fun speak(text: String) { val t = ensureTts()
        if (ttsReady) t.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "w") else ttsPending = text }
    override fun onCleared() { tts?.shutdown(); runCatching { lookup.close() }; runCatching { db.close() }; super.onCleared() }
    val readProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val lastOpened = MutableStateFlow<String?>(null)
    fun setReadProgress(id: String, f: Float) { if ((readProgress.value[id] ?: -1f) == f) return; readProgress.value = readProgress.value + (id to f); launchWrite { repo.putKv("pos:read:" + id, f.toString()) } }
    /** 打开文章：记住“上次”，并更新最近打开时间；未开始 → 学习中。 */
    fun markOpened(id: String) { lastOpened.value = id; launchWrite { repo.putKv("pos:last", id) }
        article(id)?.let { updateArticle(app.yejian.english.domain.space.Shelf.opened(it, System.currentTimeMillis())) } }
    // —— 书架 / 批量管理 ——
    fun shelf(): List<app.yejian.english.domain.space.ShelfSummary> { val now = System.currentTimeMillis()
        val due = scheduler.queue(QueueKind.DUE_TODAY, book.cards.values.filter { !it.isDemo }.map { it.id }, emptySet(), now, StudyDay.endOfDayMillis(now)).toSet()
        return app.yejian.english.domain.space.Shelf.summaries(spaceBook, articles.value, due, book.cards.values.filter { !it.isDemo }) }
    fun dueCount(articleIds: Set<String>?): Int { val now = System.currentTimeMillis()
        return scheduler.queue(QueueKind.DUE_TODAY, app.yejian.english.domain.space.SpaceScope.cardsIn(book.cards.values.filter { !it.isDemo }, articleIds).map { it.id }, emptySet(), now, StudyDay.endOfDayMillis(now)).size }
    private fun writeArticles(changed: List<Article>) { if (changed.isEmpty()) return; val m = changed.associateBy { it.id }
        articles.value = articles.value.map { m[it.id] ?: it }; launchWrite { changed.forEach { repo.saveArticle(it) } } }
    fun setStatus(ids: Set<String>, s: app.yejian.english.domain.space.ReadingStatus) = writeArticles(app.yejian.english.domain.space.Shelf.setStatus(articles.value, ids, s))
    fun toggleArticlePin(id: String) { article(id)?.let { writeArticles(listOf(app.yejian.english.domain.space.Shelf.togglePin(it))) } }
    fun moveArticles(ids: Set<String>, to: String): Int { val ch = spaceBook.moveAll(articles.value, ids, to); writeArticles(ch); refreshSpaces(); return ch.size }
    /** 批量删除文章（闪卡与复习记录是全局的，保留）。 */
    fun deleteArticles(ids: Set<String>): Int { val (keep, gone) = app.yejian.english.domain.space.Shelf.remove(articles.value, ids); articles.value = keep
        readProgress.value = readProgress.value - gone; if (lastOpened.value in gone) lastOpened.value = null
        launchWrite { repo.writeTx { gone.forEach { repo.deleteArticle(it) } }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                java.io.File(appContext.filesDir, "attachments").listFiles()
                    ?.filter { f -> gone.any { f.name.startsWith(it + "__") } }?.forEach { it.delete() } } }
        refreshSpaces(); return gone.size }
    fun toggleSpacePin(id: String) { spaceBook.togglePin(id, System.currentTimeMillis())?.let { s -> launchWrite { repo.saveSpace(s) }; refreshSpaces() } }
    fun describeSpace(id: String, d: String): app.yejian.english.domain.space.SpaceResult { val r = spaceBook.describe(id, d, System.currentTimeMillis())
        if (r is app.yejian.english.domain.space.SpaceResult.Ok) { launchWrite { repo.saveSpace(r.space) }; refreshSpaces() }; return r }
    // —— 全局词汇掌握（跨文章 / 跨空间）——
    val wordBook = app.yejian.english.domain.vocab.WordMasteryBook()
    val wordsVersion = MutableStateFlow(0)
    val readFilter = MutableStateFlow(app.yejian.english.domain.vocab.ReadFilter.ALL)
    fun setReadFilter(f: app.yejian.english.domain.vocab.ReadFilter) { readFilter.value = f; launchWrite { repo.putKv("ui:readfilter", f.name) } }
    fun markWord(word: String, s: app.yejian.english.domain.vocab.WordStatus) { val m = wordBook.mark(word, s, System.currentTimeMillis()); wordsVersion.value++; launchWrite { repo.saveWord(m) } }
    /** 卡片词元 → 是否 FSRS 已掌握（稳定度 > 21 天）。 */
    fun cardLemmas(): Map<String, Boolean> { val m = HashMap<String, Boolean>()
        book.cards.values.filter { !it.excluded }.forEach { c -> val k = c.point.headword.lowercase(); m[k] = (m[k] ?: false) || scheduler.state(c.id).stability > 21 }; return m }
    fun articleLoad(a: Article) = wordBook.load(a.current.fullText, cardLemmas())
    // —— 学习空间 ——
    val spaceBook = app.yejian.english.domain.space.SpaceBook()
    val spaces = MutableStateFlow<List<app.yejian.english.domain.space.Space>>(emptyList())
    val selectedSpace = MutableStateFlow(app.yejian.english.domain.space.ALL_SPACES)
    private fun refreshSpaces() { spaces.value = spaceBook.all(); if (selectedSpace.value != app.yejian.english.domain.space.ALL_SPACES && !spaceBook.exists(selectedSpace.value)) selectSpace(app.yejian.english.domain.space.ALL_SPACES) }
    fun selectSpace(id: String) { selectedSpace.value = if (id == app.yejian.english.domain.space.ALL_SPACES || spaceBook.exists(id)) id else app.yejian.english.domain.space.ALL_SPACES
        launchWrite { repo.putKv("ui:space", selectedSpace.value) } }
    fun spaceName(id: String) = if (id == app.yejian.english.domain.space.ALL_SPACES) "全部空间" else spaceBook.get(id)?.name ?: app.yejian.english.domain.space.INBOX_NAME
    fun createSpace(name: String): app.yejian.english.domain.space.SpaceResult { val r = spaceBook.create(name, System.currentTimeMillis())
        if (r is app.yejian.english.domain.space.SpaceResult.Ok) { launchWrite { repo.saveSpace(r.space) }; refreshSpaces() }; return r }
    fun renameSpace(id: String, name: String): app.yejian.english.domain.space.SpaceResult { val r = spaceBook.rename(id, name, System.currentTimeMillis())
        if (r is app.yejian.english.domain.space.SpaceResult.Ok) { launchWrite { repo.saveSpace(r.space) }; refreshSpaces() }; return r }
    /** 删除自定义空间：先把文章改归默认空间并落库，再删空间（中途中断也不会丢文章）。 */
    fun deleteSpace(id: String): app.yejian.english.domain.space.SpaceResult? {
        val (err, moved) = spaceBook.delete(id, articles.value, System.currentTimeMillis()); if (err != null) return err
        val ids = moved.map { it.id }.toSet(); articles.value = articles.value.map { a -> moved.firstOrNull { it.id == a.id } ?: a }
        launchWrite { repo.writeTx { moved.forEach { repo.saveArticle(it) }; repo.deleteSpace(id) } }; refreshSpaces(); return null }
    fun moveArticle(articleId: String, toSpace: String) { val a = article(articleId) ?: return; val n = spaceBook.move(a, toSpace) ?: return; updateArticle(n); refreshSpaces() }
    fun spaceSummaries(): List<app.yejian.english.domain.space.SpaceSummary> { val now = System.currentTimeMillis()
        val due = scheduler.queue(QueueKind.DUE_TODAY, book.cards.values.filter { !it.isDemo }.map { it.id }, emptySet(), now, StudyDay.endOfDayMillis(now)).toSet()
        return spaceBook.summaries(articles.value.filter { !it.isDemo }, due, book.cards.values.filter { !it.isDemo }) }
    fun scopeArticles(): List<Article> = app.yejian.english.domain.space.SpaceScope.articlesIn(articles.value, selectedSpace.value)
    fun scopeArticleIds(): Set<String>? = app.yejian.english.domain.space.SpaceScope.articleIds(articles.value, selectedSpace.value)
    /** 错题本（S3）：去重、kv 持久化、可删除。UI 请用 addRetryIssues/removeRetryIssue，不要直接改 value。 */
    val retryIssues = MutableStateFlow<List<Triple<app.yejian.english.domain.translation.Issue, String, String>>>(emptyList())
    private fun retryKey(t: Triple<app.yejian.english.domain.translation.Issue, String, String>) =
        t.second + "|" + t.first.sourceSpan + "|" + t.first.errorType.name + "|" + t.first.hint
    private fun persistRetryIssues() { val arr = kotlinx.serialization.json.buildJsonArray { retryIssues.value.forEach { (issue, src, draft) ->
            add(kotlinx.serialization.json.buildJsonObject {
                put("issue", kotlinx.serialization.json.Json.encodeToJsonElement(app.yejian.english.domain.translation.Issue.serializer(), issue))
                put("source", kotlinx.serialization.json.JsonPrimitive(src)); put("draft", kotlinx.serialization.json.JsonPrimitive(draft)) }) } }
        launchWrite { repo.putKv("retry:issues", arr.toString()) } }
    /** 加入错题（按原文+错误片段+错因去重，重复点不重复加）。返回实际新增条数。 */
    fun addRetryIssues(items: List<Triple<app.yejian.english.domain.translation.Issue, String, String>>): Int {
        val seen = retryIssues.value.map { retryKey(it) }.toMutableSet()
        val fresh = items.filter { seen.add(retryKey(it)) }
        if (fresh.isNotEmpty()) { retryIssues.value = retryIssues.value + fresh; persistRetryIssues() }
        return fresh.size }
    fun removeRetryIssue(issueId: String, source: String) {
        val next = retryIssues.value.filterNot { it.first.id == issueId && it.second == source }
        if (next.size != retryIssues.value.size) { retryIssues.value = next; persistRetryIssues() } }
    fun clearRetryIssues() { if (retryIssues.value.isNotEmpty()) { retryIssues.value = emptyList(); persistRetryIssues() } }
    fun saveAiConfig(c: app.yejian.english.ai.config.ServiceConfig) { aiCenter.upsert(c); aiVersion.value++
        launchWrite { repo.putKv("ai:cfg:" + c.id, kotlinx.serialization.json.Json.encodeToString(app.yejian.english.ai.config.ServiceConfig.serializer(), c)) } }
    fun savePrompts() { launchWrite { repo.putKv("prompt:center", kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), prompts.export())) } }
    fun saveStrategies() { launchWrite { repo.putKv("strategy:policy", policy.export().joinToString("\n")) } }
    /** 作答落盘（S3）：替身出题/示例文作答自动打 isDemo 标，统计层据此隔离。 */
    fun addAttempt(a: app.yejian.english.domain.practice.PracticeAttempt) {
        val marked = if (a.isDemo || practiceIsFake || (a.articleId != null && article(a.articleId)?.isDemo == true)) a.copy(isDemo = true) else a
        practiceAttempts.value = practiceAttempts.value + marked
        launchWrite { repo.putKv("pos:attempt:" + marked.id, kotlinx.serialization.json.Json.encodeToString(app.yejian.english.domain.practice.PracticeAttempt.serializer(), marked)) } }
    fun statEvents(): List<app.yejian.english.domain.stats.StatEvent> {
        // 中32：唯一映射 StatEvent.fromLearningEvent（粒度真值/REVISION/自评/时区），不再手写写死 SENTENCE
        val undone = events.undoneIds()
        val fromLog = events.all().mapNotNull { app.yejian.english.domain.stats.StatEvent.fromLearningEvent(it, undone) }
        val zone = java.time.ZoneId.systemDefault()
        val fromPractice = practiceAttempts.value.map { p -> val day = java.time.Instant.ofEpochMilli(p.epochMillis).atZone(zone).toLocalDate()
            val kind = when (p.kind) { app.yejian.english.domain.practice.AttemptKind.NEW_SENTENCE -> app.yejian.english.domain.stats.StatKind.NEW_SENTENCE
                app.yejian.english.domain.practice.AttemptKind.ERROR_RETEST -> app.yejian.english.domain.stats.StatKind.ERROR_RETEST
                app.yejian.english.domain.practice.AttemptKind.READING -> app.yejian.english.domain.stats.StatKind.READING
                else -> app.yejian.english.domain.stats.StatKind.CARD_REVIEW }
            app.yejian.english.domain.stats.StatEvent(p.id, kind, p.questionId, day, firstAttempt = p.firstAttempt, helped = p.helped, correct = p.correct, readingType = p.readingType?.name, fullCoverage = p.fullCoverage, voided = p.voided, articleId = p.articleId, isDemo = p.isDemo) }
        return fromLog + fromPractice
    }
    /** 统计「到期」真集合（中32）：FSRS 现在真到点的非示例卡，传 StatsEngine.due(dueCardIds=)。 */
    fun dueCardIdsNow(articleIds: Set<String>? = null): List<String> = scheduler.dueNow(app.yejian.english.domain.space.SpaceScope.cardsIn(book.cards.values.filter { !it.isDemo && !it.excluded }, articleIds).map { it.id }, System.currentTimeMillis())
    val dict = LayeredDictionary(BuiltinDictionary())
    val wordLookup = WordLookup(dict)
    /** 候选词：只排除功能词（CandidateGenerator.FUNCTION_WORDS）和单字母；熟词由「隐藏熟词」筛选处理。 */
    val candidateGen = CandidateGenerator(dict) { w -> w.length <= 1 }
    /** 内置词典加载失败的原因（不再静默吞掉）。 */
    val dictError = MutableStateFlow<String?>(null)
    /** 测试 / 截图用：直接从任意来源加载（比如 src/main/assets）。 */
    fun installBundled(l: DictAssets.Loaded) {
        dict.full = l.dict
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
            .onFailure { dict.markFailed(it.message ?: it.javaClass.simpleName); dictError.value = "内置词典加载失败：" + (it.message ?: it.javaClass.simpleName); android.util.Log.e("yejian", "dict load failed", it) }.getOrNull() ?: return
        installBundled(loaded)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { banks.warm() }
    }
    val fakeSense = FakeSenseAi()
    /**
     * 「通用文本」真实模型目标（中12）：必须有服务商+模型+密钥（Ollama/自定义等 keyOptional 除外），
     * 且密钥绑定主机与当前地址精确一致（providerKey 已校验）；否则为 null，上层抛 AiNotConfiguredException。
     */
    fun textTarget(): app.yejian.english.ai.ConfiguredSenseAi.Target? {
        val r = aiBook.resolved(app.yejian.english.ai.config.AiUse.TEXT); val p = aiBook.providerById(r.providerId) ?: return null
        if (r.model.isEmpty() || r.baseUrl.isBlank()) return null
        // 统一 resolveTarget 校验（安全批 EndpointGuard）：明文非本机/userinfo 等非法地址不发请求
        runCatching { app.yejian.english.ai.config.EndpointGuard.resolveTarget(r.baseUrl, "chat/completions") }.getOrElse { return null }
        val key = providerKey(p.id)
        if (key.isBlank() && !app.yejian.english.ai.config.ProviderPreset.of(p.kind).keyOptional) return null
        return app.yejian.english.ai.ConfiguredSenseAi.Target(r.baseUrl, key, r.model, r.kind,
            aiBook.reasoningOf(app.yejian.english.ai.config.AiUse.TEXT), aiBook.data.webSearch && searchChain().isNotEmpty())
    }
    val senseAi = app.yejian.english.ai.ConfiguredSenseAi(fakeSense, target = { textTarget() }, webContext = { q -> webContextFor(q) },
        promptProvider = promptProvider,
        promptVersionProvider = { "sense-v3|tpl" + prompts.active(app.yejian.english.domain.prompts.PromptTask.CONTEXT_SENSE).version })
    val senseIsFake: Boolean get() = senseAi.isFakeMode
    /** 最近一次点词联网状态（中10，UI 显示）：lastWeb 非空=真用了联网资料；lastWebError 非空=联网失败原因。 */
    val lastWeb: app.yejian.english.ai.web.WebContext? get() = senseAi.lastWeb
    val lastWebError: String? get() = senseAi.lastWebError
    val lastWebUsed: Boolean get() = senseAi.lastWebUsed
    /** 是否已配置真实 AI（中12/中13：必须有密钥；模拟模式不算已配置）。 */
    fun aiConfigured(): Boolean = senseAi.isLive
    /** AI 功能可用（真实已配置，或模拟模式替身；UI 明示替身时用 translationIsFake 等标记）。 */
    fun aiUsable(): Boolean = aiConfigured() || isSimulationMode
    /** 点词时自动查「本句语境义」（默认开）；关掉后浮层只有一个「AI 翻译」按钮。 */
    val autoSense = MutableStateFlow(true)
    fun setAutoSense(on: Boolean) { autoSense.value = on; launchWrite { repo.putKv("auto_sense", on.toString()) } }
    /** 从文章页跳到「设置 → AI 模型」。 */
    val goAiSettings = MutableStateFlow(false)
    /** 联网资料（中10）：失败返回 GatherOutcome(null, 原因)，不再沉默冒充联网版。 */
    suspend fun webContextFor(query: String): app.yejian.english.ai.web.WebAugment.GatherOutcome =
        if (!aiBook.data.webSearch) app.yejian.english.ai.web.WebAugment.GatherOutcome(null, "联网搜索未开启")
        else app.yejian.english.ai.web.WebAugment.gatherOutcome(query, aiBook.webMode == "deep", { q, n -> webSearch(q, n) }, { u -> webFetch(u) })
    /** 翻译批改（S1）：真实模型；模拟模式才替身（translationIsFake 明示）；未配置抛 AiNotConfiguredException。 */
    val translationAi = app.yejian.english.ai.ConfiguredTranslationAi(FakeTranslationAi(), { senseAi.mode }, { senseAi.mode = it }, { textTarget() }, promptProvider = promptProvider)
    val translationIsFake: Boolean get() = translationAi.isFake
    /** AI 重点排序结果缓存（中11）：键=文章内容+候选哈希，kv 持久化，进页不重复计费。 */
    val rankCache = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    private fun rankCacheKey(cands: List<Candidate>, text: String): String {
        val raw = text + "|" + cands.map { it.point.headword }.distinct().sorted().joinToString(",")
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return "rank:" + digest.joinToString("") { "%02x".format(it) }.take(32)
    }
    /** 在途 AI 重点请求去重：同一内容哈希并发的多次调用共用一次网络请求。 */
    private val rankInFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<List<String>>>()
    /**
     * 「AI 重点」（中11）：真实模型挑选，结果按内容哈希缓存（内存+kv）；
     * 未配置抛 AiNotConfiguredException、请求失败抛错，与「AI 没挑出重点」（空列表）明确区分，不再伪装。
     */
    private suspend fun computeRankFocus(key: String, cands: List<Candidate>, text: String): List<String> {
        val t = textTarget() ?: throw app.yejian.english.domain.ai.AiNotConfiguredException("还没有配置 AI 模型，无法 AI 重点排序：请到「设置 → AI 模型」添加服务商、填密钥并选择通用文本模型")
        val picked = app.yejian.english.ai.ChatRankAi(t, promptProvider = promptProvider).rank(cands.map { it.point.headword }.distinct(), text)
        rankCache.value = rankCache.value + (key to picked)
        launchWrite { repo.putKv(key, kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), picked)) }
        return picked.flatMap { h -> cands.filter { it.point.headword == h }.map { it.point.key } }
    }
    suspend fun rankFocus(cands: List<Candidate>, text: String): List<String> {
        val key = rankCacheKey(cands, text)
        rankCache.value[key]?.let { heads -> return heads.flatMap { h -> cands.filter { it.point.headword == h }.map { it.point.key } } }
        // 去重后的请求挂在 viewModelScope 上：某个调用方（如 LaunchedEffect）取消不打断共享请求，结果照常进缓存
        val d: kotlinx.coroutines.Deferred<List<String>> = rankInFlight[key] ?: run {
            val created = viewModelScope.async { computeRankFocus(key, cands, text) }
            rankInFlight[key] = created
            created.invokeOnCompletion { if (rankInFlight[key] === created) rankInFlight.remove(key) }
            created
        }
        return d.await()
    }
    /** 按文章的 rank 入口：缓存键含文章 id+版本+内容哈希（中11）。 */
    suspend fun rankFocus(article: Article, cands: List<Candidate>): List<String> =
        rankFocus(cands, article.id + ":v" + article.current.versionNo + "\n" + article.current.fullText)
    /**
     * 在线状态（中13）：默认按系统 ConnectivityManager 真实检测；
     * 设置页「模拟断网」通过 setter 注入覆盖（simulatedOffline），不再恒 true。
     */
    private var onlineOverride: Boolean? = null
    var simulatedOffline: Boolean
        get() = onlineOverride == false
        set(v) { onlineOverride = if (v) false else null }
    var online: Boolean
        get() = onlineOverride ?: systemOnline()
        set(v) { onlineOverride = v }
    fun systemOnline(): Boolean = runCatching {
        val cm = appContext.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)
    val lookup = LookupCoordinator(viewModelScope, senseAi, isConfigured = { aiUsable() }, autoFetch = { autoSense.value },
        store = { k, r ->
            // 中13/中10：假释义不进持久缓存；请求了联网但联网失败的结果不按联网版缓存
            val webRequested = aiBook.data.webSearch && searchChain().isNotEmpty()
            if (!r.isFake && (!webRequested || r.webUsed))
                launchWrite { repo.putKv(SenseCache.kvKey(k), kotlinx.serialization.json.Json.encodeToString(app.yejian.english.domain.ai.AiSenseResult.serializer(), r)) }
        }) { online }
    // ===== AI 全文翻译（逐段，按文章版本缓存，不重复花 Token） =====
    val translations = MutableStateFlow<Map<String, List<String?>>>(emptyMap())
    val translating = MutableStateFlow<Map<String, Pair<Int, Int>>>(emptyMap())
    val translateError = MutableStateFlow<Map<String, String>>(emptyMap())
    private val translateJobs = HashMap<String, kotlinx.coroutines.Job>()
    val showTranslation = MutableStateFlow<Set<String>>(emptySet())
    fun translationKey(a: Article) = a.id + ":" + a.current.versionNo
    var paragraphTranslator: (suspend (String) -> String)? = null
    /** 开始 / 继续翻译整篇；没配置 AI 模型时返回 false（界面提示去设置）。已缓存的段落不再请求。 */
    fun translateArticle(a: Article): Boolean {
        val tr = paragraphTranslator ?: textTarget()?.let { t -> val x = app.yejian.english.ai.ChatParagraphTranslator(t); x::translate } ?: return false
        val k = translationKey(a); if (k in translating.value) return true
        val paras = a.current.paragraphs.map { p -> p.segments.joinToString(" ") { it.text } }
        showTranslation.value = showTranslation.value + k; translateError.value = translateError.value - k
        translating.value = translating.value + (k to (0 to paras.size))
        translateJobs[k] = viewModelScope.launch {
            try {
            val out = app.yejian.english.ai.ArticleTranslation.run(paras, translations.value[k], tr, onParagraph = { list, done ->
                translations.value = translations.value + (k to list); translating.value = translating.value + (k to (done to paras.size)) },
                concurrency = aiBook.concurrencyFor(app.yejian.english.ai.config.AiUse.TEXT))
            translating.value = translating.value - k
            if (out.failures > 0) translateError.value = translateError.value + (k to ("有 " + out.failures + " 段没翻译成功：" + out.lastError + "。再点一次只补翻失败的段落。"))
            repo.putKv("trans:$k", kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), out.list.map { it ?: "" }))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { translateError.value = translateError.value + (k to ("翻译中断：" + (e.message ?: e.javaClass.simpleName)))
            } finally { translating.value = translating.value - k; translateJobs.remove(k) }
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
        if (!aiUsable()) return false
        val k = translationKey(a); if (senseJobs[k]?.isActive == true) return true
        val targets = senseTargets(a); val n = aiBook.concurrencyFor(app.yejian.english.ai.config.AiUse.TEXT)
        val cached0 = lookup.countCached(targets)
        senseBatch.value = senseBatch.value + (k to SenseBatchState(0, targets.size - cached0, n, true, cached0, targets.size))
        senseJobs[k] = viewModelScope.launch {
            var out: app.yejian.english.ai.ConcurrentRunner.Outcome? = null
            var errMsg: String? = null
            // 进度节流：高并发时每秒可能完成上百个词，界面最多约 10 次/秒刷新（最后一个一定刷新）
            var lastEmit = 0L
            try { out = lookup.runBatch(targets, n) { done, total -> val now = System.nanoTime()
                if (done == 0 || done >= total || now - lastEmit >= 100_000_000L) { lastEmit = now; senseBatch.value = senseBatch.value + (k to SenseBatchState(done, total, n, true, cached0 + done, targets.size)) } } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { errMsg = "一键语境义中断：" + (e.message ?: e.javaClass.simpleName)
            } finally { val cached = lookup.countCached(targets)
                val batchErr = errMsg ?: out?.lastError?.let { e -> "有 " + out.failed + " 个词没解析成功：" + e + "。再点一次只补没成功的。" }
                senseBatch.value = senseBatch.value + (k to SenseBatchState(cached - cached0, targets.size - cached0, n, false, cached, targets.size, out?.failed ?: 0, batchErr)) }
        }
        return true
    }
    fun cancelTranslateArticle(a: Article) { val k = translationKey(a); translateJobs[k]?.cancel(); translateJobs.remove(k); translating.value = translating.value - k }
    fun stopSenseBatch(a: Article) { senseJobs[translationKey(a)]?.cancel() }
    fun toggleTranslation(a: Article) { val k = translationKey(a); showTranslation.value = if (k in showTranslation.value) showTranslation.value - k else showTranslation.value + k }
    /** 预取：文章里标了「不懂」的词，提前取好本句语境义（最多 12 个），点词时即时显示。 */
    fun prefetchSenses(a: Article) { if (!aiUsable() || !autoSense.value) return
        // 先在主线程挑出标了「不懂」的词（只查哈希表，很快）；查词典 / 短语放到后台线程，不阻塞打开文章
        val marked = a.current.segments.flatMap { seg -> Tokenizer.tokens(seg.text).withIndex().filter { (_, t) -> wordBook.effective(t.text, emptyMap()) == app.yejian.english.domain.vocab.WordStatus.MARKED_UNKNOWN }.map { (ti, _) -> seg to ti } }
        if (marked.isEmpty()) return
        val versionNo = a.current.versionNo
        viewModelScope.launch { var n = 0
            for ((seg, ti) in marked) {
                if (n >= 12) return@launch
                val local = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { wordLookup.lookupAt(seg.text, ti) } ?: continue
                if (lookup.prefetch(seg.id, versionNo, seg.text, local)) n++ } } }
    val scheduler = ReviewScheduler()
    var book = CardBook()
    val drafts = DraftStore()
    val events = LearningEventLog()
    /**
     * 加练建议（中2）：确认后真生成练习会话（题数/分钟用建议参数），不再空操作。
     * UI 观察 pendingPracticeSession / suggestionPracticeLoading / suggestionPracticeError 后跳转练习页。
     */
    val pendingPracticeSession = MutableStateFlow<app.yejian.english.domain.practice.PracticeSession<Any>?>(null)
    val pendingPracticeSuggestion = MutableStateFlow<PracticeSuggestion?>(null)
    val suggestionPracticeLoading = MutableStateFlow(false)
    val suggestionPracticeError = MutableStateFlow<String?>(null)
    val suggestions = SuggestionGate { s ->
        pendingPracticeSuggestion.value = s; suggestionPracticeError.value = null; suggestionPracticeLoading.value = true
        viewModelScope.launch {
            try { pendingPracticeSession.value = generatePracticeSession(s) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { suggestionPracticeError.value = e.message ?: "生成加练失败" }
            finally { suggestionPracticeLoading.value = false }
        }
    }
    /**
     * 按建议生成练习会话：kind 取建议 kind 或按 id 前缀推断（again:→换句、retry:→错因、其余→阅读），
     * 文章取建议 articleId / 上次打开 / 第一篇正式文章；题数 = suggestion.questionCount。
     * 未配置 AI 时抛 AiNotConfiguredException（模拟模式用替身且会话 isDemo 打标）。
     */
    suspend fun generatePracticeSession(s: PracticeSuggestion): app.yejian.english.domain.practice.PracticeSession<Any> {
        val kind = when (s.kind?.uppercase()) {
            "PARAPHRASE" -> app.yejian.english.domain.practice.PracticeKind.PARAPHRASE
            "ERROR_RETRY" -> app.yejian.english.domain.practice.PracticeKind.ERROR_RETRY
            "READING" -> app.yejian.english.domain.practice.PracticeKind.READING
            else -> when {
                s.id.startsWith("again:") -> app.yejian.english.domain.practice.PracticeKind.PARAPHRASE
                s.id.startsWith("retry:") -> app.yejian.english.domain.practice.PracticeKind.ERROR_RETRY
                else -> app.yejian.english.domain.practice.PracticeKind.READING
            }
        }
        val article = s.articleId?.let { article(it) } ?: lastOpened.value?.let { article(it) }
            ?: articles.value.firstOrNull { !it.isDemo } ?: articles.value.firstOrNull()
            ?: throw IllegalStateException("还没有文章，无法生成加练")
        val count = s.questionCount.coerceIn(1, 20)
        val covered = article.current.paragraphs.map { it.id }.toSet()
        val session = app.yejian.english.domain.practice.PracticeSession<Any>(
            app.yejian.english.domain.practice.PracticeRequest(kind, covered.toList(), count,
                app.yejian.english.domain.practice.Difficulty.MEDIUM, startedByUser = true),
            suggestions, isDemo = article.isDemo || practiceIsFake) { q ->
            when (q) { is app.yejian.english.domain.practice.ReadingQuestion -> q.id
                is app.yejian.english.domain.practice.ParaphraseQuestion -> q.id
                is app.yejian.english.domain.practice.ErrorRetryQuestion -> q.id; else -> q.toString() } }
        when (kind) {
            app.yejian.english.domain.practice.PracticeKind.READING ->
                practiceAi.reading(article, covered, count).forEach(session::add)
            app.yejian.english.domain.practice.PracticeKind.PARAPHRASE -> {
                val cards = book.cards.values.filter { c -> c.occurrences.any { it.articleId == article.id } }.take(count)
                if (cards.isEmpty()) throw IllegalStateException("本文还没有已加入的卡片，无法生成换句加练")
                cards.forEach { session.add(practiceAi.paraphrase(it)) }
            }
            app.yejian.english.domain.practice.PracticeKind.ERROR_RETRY -> {
                val issues = retryIssues.value.take(count)
                if (issues.isEmpty()) throw IllegalStateException("错题本是空的，无法生成错因加练")
                issues.forEach { (i, src, d) -> session.add(practiceAi.errorRetry(i, src, d)) }
            }
        }
        if (session.questions.isEmpty()) throw IllegalStateException("没能生成加练题目，请重试")
        return session
    }

    val articles = MutableStateFlow<List<Article>>(emptyList())
    val cardsVersion = MutableStateFlow(0)
    val loaded = MutableStateFlow(false)
    /** 启动/恢复加载报告（中19）：坏行跳过数，UI 横幅提示。 */
    val loadReport = MutableStateFlow<app.yejian.english.data.LoadReport?>(null)
    val dark = MutableStateFlow<Boolean?>(null)
    val prefs = MutableStateFlow(ReadingPrefs())
    val retention = MutableStateFlow(0.9)

    init { viewModelScope.launch {
            try { loadAll() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                android.util.Log.e("yejian", "loadAll failed", e)
                writeError.value = "加载数据失败：" + (e.message ?: e.javaClass.simpleName) + "（数据可能未完全加载，请重试或导出备份）"
            }
        }; viewModelScope.launch { loadBundledDict() }
        // 后台预热 Keystore：提前解密已保存的密钥，点词 / 一键语境义时不再在主线程跨进程解密
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { (vault as? app.yejian.english.data.KeystoreVault)?.warm() } } }

    /**
     * 全量加载并重置内存状态（中18/中19/中24）：启动与恢复后都走这里。
     * 先清全部内存状态（事件/草稿/排期/缓存/AI 配置/建议等），再以 loadAllSafe 的结果填充，
     * 恢复后旧数据不复活、不合并；kv 走 kvForStartup（排除 sense:），点词缓存分页补载。
     */
    suspend fun loadAll() { repo.write { loadAllLocked() } }

    /** loadAll 的实际工作：调用方已持有 Repository 写锁（与在途写串行化，避免加载期间旧写回写）。 */
    private suspend fun loadAllLocked() {
        loaded.value = false
        // —— 全量重置（不合并旧状态）——
        translateJobs.values.forEach { it.cancel() }; translateJobs.clear()
        senseJobs.values.forEach { it.cancel() }; senseJobs.clear()
        translating.value = emptyMap(); senseBatch.value = emptyMap(); translateError.value = emptyMap()
        showTranslation.value = emptySet(); translations.value = emptyMap()
        lookup.clearCache(); lookup.close()
        events.clear(); drafts.drafts.clear(); drafts.completed.clear(); scheduler.clear()
        practiceAttempts.value = emptyList(); retryIssues.value = emptyList(); rankCache.value = emptyMap()
        readProgress.value = emptyMap(); lastOpened.value = null; lastExport.value = null; dark.value = null
        prefs.value = ReadingPrefs(); setRetention(0.9, persist = false)
        autoSense.value = true; selectedSpace.value = app.yejian.english.domain.space.ALL_SPACES
        readFilter.value = app.yejian.english.domain.vocab.ReadFilter.ALL
        aiBook.data = app.yejian.english.ai.config.AiBookData()
        aiCenter.all().forEach { aiCenter.remove(it.id) }
        taskThinking.clear(); taskEffort.clear()
        providerTests.clear(); useTests.clear(); searchTests.clear(); providerFetch.clear(); fetchTest.value = null
        pendingHostChange.value = null
        prompts.reset(); policy.import(emptyList())
        banks.banks.values.filter { it.status == app.yejian.english.domain.vocab.BankStatus.PERSONAL }.map { it.id }
            .forEach { banks.banks.remove(it) }
        suggestions.clear()
        pendingPracticeSession.value = null; pendingPracticeSuggestion.value = null
        suggestionPracticeLoading.value = false; suggestionPracticeError.value = null
        targetsMemo = null
        // —— 容错全量读（坏行跳过计数，不崩启动）——
        val data = repo.loadAllSafe()
        loadReport.value = data.report
        val kv = data.kv // kvForStartup：不含 sense: 点词缓存
        spaceBook.load(data.spaces); spaceBook.ensureDefault(System.currentTimeMillis())?.let { repo.saveSpace(it) }
        spaceBook.migrateDefaultName(System.currentTimeMillis())?.let { repo.saveSpace(it) } // 收件箱 → 默认书架（id 不变）
        articles.value = spaceBook.sanitize(data.articles)
        val byId = data.articles.associateBy { it.id }
        articles.value.filter { a -> byId[a.id]?.spaceId != a.spaceId }.forEach { repo.saveArticle(it) }
        wordBook.load(data.words)
        val pendingSenses = kv["pending:senses"]?.let { raw -> runCatching {
            kotlinx.serialization.json.Json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(PendingSense.serializer()), raw)
        }.getOrNull() }.orEmpty()
        book = CardBook(data.cards.map { it.first }, pendingSenses)
        data.cards.forEach { scheduler.states[it.first.id] = it.second }
        data.drafts.forEach { d -> runCatching { kotlinx.serialization.json.Json.decodeFromString<DraftKey>(d.key) }.getOrNull()?.let { k -> drafts.save(k, d.text); if (d.done) drafts.markDone(k) } }
        data.events.forEach { events.record(it) }
        kv["retention"]?.toDoubleOrNull()?.let { setRetention(it, persist = false) }
        prefs.value = ReadingPrefs(kv["serif"]?.toBoolean() ?: true, kv["size"]?.toIntOrNull() ?: 21, kv["lh"]?.toFloatOrNull() ?: 1.65f)
        kv["ui:space"]?.let { if (it == app.yejian.english.domain.space.ALL_SPACES || spaceBook.exists(it)) selectedSpace.value = it }
        kv["auto_sense"]?.toBooleanStrictOrNull()?.let { autoSense.value = it }
        translations.value = kv.filterKeys { it.startsWith("trans:") }.mapNotNull { (k, v) -> runCatching { k.removePrefix("trans:") to kotlinx.serialization.json.Json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), v).map { it.ifBlank { null } } }.getOrNull() }.toMap()
        // 点词缓存分页补载（中24）：每页 1000 条，不全量进内存
        var senseOffset = 0
        while (true) {
            val page = runCatching { repo.kvByPrefix(SenseCache.PREFIX, 1000, senseOffset) }.getOrDefault(emptyMap())
            if (page.isEmpty()) break
            lookup.preload(page.mapNotNull { (k, v) -> val key = SenseCache.parse(k) ?: return@mapNotNull null
                runCatching { key to kotlinx.serialization.json.Json.decodeFromString(app.yejian.english.domain.ai.AiSenseResult.serializer(), v) }.getOrNull() }.toMap())
            if (page.size < 1000) break
            senseOffset += page.size
        }
        refreshSpaces()
        kv["dark"]?.let { dark.value = it.toBooleanStrictOrNull() }
        lastExport.value = kv["lastExport"]
        readProgress.value = kv.filterKeys { it.startsWith("pos:read:") }.mapNotNull { (k, x) -> x.toFloatOrNull()?.let { k.removePrefix("pos:read:") to it } }.toMap()
        lastOpened.value = kv["pos:last"]?.takeIf { id -> articles.value.any { it.id == id } }
        kv["ui:readfilter"]?.let { f -> runCatching { readFilter.value = app.yejian.english.domain.vocab.ReadFilter.valueOf(f) } }
        // v3 升级：一次性按旧阅读进度推断阅读状态
        if (kv["migr:status3"] == null) { writeArticles(app.yejian.english.domain.space.Shelf.inferLegacyStatus(articles.value, readProgress.value)); repo.putKv("migr:status3", "1") }
        kv.filterKeys { it.startsWith("ai:cfg:") }.values.filter { it.isNotBlank() }.forEach { v -> runCatching { aiCenter.upsert(kotlinx.serialization.json.Json.decodeFromString(app.yejian.english.ai.config.ServiceConfig.serializer(), v)) } }
        kv["prompt:center"]?.let { v -> runCatching { prompts.import(kotlinx.serialization.json.Json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), v)) } }
        kv["strategy:policy"]?.let { v -> runCatching { policy.import(v.lines().filter { it.isNotBlank() }) } }
        practiceAttempts.value = kv.filterKeys { it.startsWith("pos:attempt:") }.values.mapNotNull { v -> runCatching { kotlinx.serialization.json.Json.decodeFromString(app.yejian.english.domain.practice.PracticeAttempt.serializer(), v) }.getOrNull() }
        kv["retry:issues"]?.let { raw -> runCatching {
            val arr = kotlinx.serialization.json.Json.parseToJsonElement(raw) as kotlinx.serialization.json.JsonArray
            retryIssues.value = arr.mapNotNull { el -> val o = el as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                val issue = o["issue"]?.let { runCatching { kotlinx.serialization.json.Json.decodeFromJsonElement(app.yejian.english.domain.translation.Issue.serializer(), it) }.getOrNull() } ?: return@mapNotNull null
                Triple(issue, (o["source"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty(), (o["draft"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()) }
                .distinctBy { retryKey(it) }
        } }
        rankCache.value = kv.filterKeys { it.startsWith("rank:") }.mapNotNull { (k, v) ->
            runCatching { k to kotlinx.serialization.json.Json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), v) }.getOrNull() }.toMap()
        // AI 模型配置：新结构优先；旧版五能力配置一次性迁移为「服务商 + 模型」
        // （恢复保留本机 ai:book，见 RoomLocalStore；这里读到的即保留后的配置）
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
        kv.filterKeys { it.startsWith("bank:") }.forEach { (k, v) -> runCatching {
            val entries = kotlinx.serialization.json.Json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(app.yejian.english.domain.vocab.BankEntry.serializer()), v)
            val id = k.removePrefix("bank:")
            banks.banks[id] = app.yejian.english.domain.vocab.WordBank(id, if (id == "mine") "我的词库" else id, "用户导入", "1", app.yejian.english.domain.vocab.BankStatus.PERSONAL, entries.toMutableList())
        } }
        kv.filterKeys { it.startsWith("strategy:bank:") }.forEach { (k, v) -> policy.setSource(app.yejian.english.domain.strategy.LearnSource.BankSrc(k.removePrefix("strategy:bank:")), app.yejian.english.domain.strategy.SourcePolicy(v.split(",").filter { it.isNotEmpty() }.map { CardMode.valueOf(it) }.toSet())) }
        cardsVersion.value++; wordsVersion.value++; banksVersion.value++; aiVersion.value++
        loaded.value = true
    }

    fun savePersonalBank(id: String) { val b = banks.banks[id] ?: return; launchWrite {
        repo.putKv("bank:$id", kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(app.yejian.english.domain.vocab.BankEntry.serializer()), b.entries)) }; banksVersion.value++ }
    fun setBankModes(id: String, modes: Set<CardMode>) { policy.setSource(app.yejian.english.domain.strategy.LearnSource.BankSrc(id), app.yejian.english.domain.strategy.SourcePolicy(modes)); launchWrite { repo.putKv("strategy:bank:$id", modes.joinToString(",")) }; banksVersion.value++ }
    fun learnState(p: TestPoint): app.yejian.english.domain.vocab.LearnState {
        val ids = book.cards.values.filter { it.point.headword == p.headword && it.point.pos == p.pos && (p.senseId == null || it.point.senseId == p.senseId) }.map { it.id }
        if (ids.isEmpty()) return app.yejian.english.domain.vocab.LearnState.NOT_IN_CARDS
        val s = ids.map { scheduler.state(it) }
        return when { s.all { it.isNew } -> app.yejian.english.domain.vocab.LearnState.NEW; s.all { it.stability > 21 } -> app.yejian.english.domain.vocab.LearnState.MASTERED; else -> app.yejian.english.domain.vocab.LearnState.LEARNING }
    }
    fun markExported(info: String) { lastExport.value = info; launchWrite { repo.putKv("lastExport", info) } }

    fun article(id: String) = articles.value.firstOrNull { it.id == id }

    fun importArticle(d: ImportDraft, isDemo: Boolean = false, spaceId: String = app.yejian.english.domain.space.DEFAULT_SPACE_ID): Article {
        val a = ArticleFactory.create(UUID.randomUUID().toString(), d.title, d.paragraphs, isDemo, System.currentTimeMillis(), spaceBook.resolve(spaceId))
        articles.value = listOf(a) + articles.value
        launchWrite { repo.saveArticle(a) }
        storeStagedAttachment(a.id) // PDF/Word 原件留存（中16）
        return a
    }
    fun openDemo(): Article = articles.value.firstOrNull { it.isDemo } ?: run {
        val a = ArticleFactory.create("demo", DemoArticle.TITLE, DemoArticle.PARAGRAPHS, true, System.currentTimeMillis())
        articles.value = articles.value + a; launchWrite { repo.saveArticle(a) }; a
    }
    fun updateArticle(a: Article) { articles.value = articles.value.map { if (it.id == a.id) a else it }; launchWrite { repo.saveArticle(a) } }

    fun commitCards(batchId: String, plan: DedupPlan, mode: CardMode, isDemo: Boolean): BatchResult {
        // 中5：isDemo 透传（示例文卡/待确认项带真标记）；中4：PendingSense 持久化不静默消失
        val r = book.commit(batchId, plan, mode, isDemo = isDemo)
        persistCards(r.created + r.reusedLinks.map { it.first })
        persistPendingSenses()
        r.created.forEach { record(EventType.CARD_CREATED, it, null, isDemo, correct = null, idKey = "create:$it") }
        cardsVersion.value++
        return r
    }
    fun undoBatch(batchId: String, r: BatchResult) {
        book.undo(batchId)
        launchWrite { r.created.forEach { repo.deleteCard(it) } }
        persistCards(r.reusedLinks.map { it.first }); persistPendingSenses(); cardsVersion.value++
    }
    /** 待确认义项落盘（kv pending:senses）；启动/恢复时在 loadAll 读回。 */
    private fun persistPendingSenses() {
        val raw = kotlinx.serialization.json.Json.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(PendingSense.serializer()), book.pendingList())
        launchWrite { repo.putKv("pending:senses", raw) }
    }
    /** 待确认义项转正（中4）：建卡/合并出处并落盘，待确认记录删除。 */
    fun resolvePendingSense(pendingId: String, senseId: String, senseZh: String? = null): Boolean {
        val card = book.resolvePending(pendingId, senseId, senseZh) ?: return false
        persistCards(listOf(card.id)); persistPendingSenses(); cardsVersion.value++
        return true
    }
    fun discardPendingSense(pendingId: String): Boolean {
        val ok = book.discardPending(pendingId)
        if (ok) { persistPendingSenses(); cardsVersion.value++ }
        return ok
    }
    private fun persistCards(ids: Collection<String>) = launchWrite { ids.distinct().forEach { id -> book.cards[id]?.let { repo.saveCard(it, scheduler.state(id)) } } }

    fun rate(cardId: String, r: Rating, kind: QueueKind, articleId: String?, isDemo: Boolean, helped: Boolean): ReviewRecord? {
        // 先生成 eventId 同 ID 绑定排期与学习事件（撤销时逐级撤自己的事件）
        val eventId = UUID.randomUUID().toString()
        val rec = scheduler.rate(cardId, r, System.currentTimeMillis(), kind, eventId)
        if (rec != null) { persistCards(listOf(cardId))
            record(EventType.CARD_REVIEW, cardId, articleId, isDemo, r != Rating.AGAIN, helped = helped,
                first = rec.before.isNew, idKey = eventId, selfRating = r.v, label = book.cards[cardId]?.point?.headword) }
        cardsVersion.value++
        return rec
    }
    fun undoRate() {
        val rec = scheduler.undoLast() ?: return
        persistCards(listOf(rec.cardId))
        record(EventType.CARD_REVIEW, rec.cardId, null, book.cards[rec.cardId]?.isDemo ?: false, null,
            undoes = rec.eventId, label = book.cards[rec.cardId]?.point?.headword)
        cardsVersion.value++
    }
    fun record(type: EventType, item: String, articleId: String?, isDemo: Boolean, correct: Boolean?, helped: Boolean = false, first: Boolean = false, undoes: String? = null, idKey: String? = null,
               granularity: String? = null, selfRating: Int? = null, label: String? = null) {
        // S3 隔离：示例文 / 模拟替身产生的事件自动打 isDemo/isTest，Stats 层据此排除正式统计
        val demo = isDemo || isSimulationMode || (articleId != null && article(articleId)?.isDemo == true)
        val e = LearningEvent(idKey ?: UUID.randomUUID().toString(), type, item, articleId, first, helped, demo,
            System.currentTimeMillis(), ZoneId.systemDefault().id, correct, undoes,
            granularity = app.yejian.english.domain.events.Granularity.normalize(granularity), selfRating = selfRating, label = label, isTest = isSimulationMode)
        if (events.record(e)) launchWrite { repo.recordEvent(e) }
    }
    /**
     * 翻译初译/改译事件（中32）：走 events.recordFirstDraft/recordRevision 带真粒度并持久化；
     * 模拟/示例自动打标隔离。granularity 传 "SENTENCE"/"PARAGRAPH"。
     */
    fun recordTranslation(firstDraft: Boolean, unitId: String, articleId: String?, isDemo: Boolean, correct: Boolean?, granularity: String, label: String? = null) {
        val demo = isDemo || isSimulationMode || (articleId != null && article(articleId)?.isDemo == true)
        val e = if (firstDraft) events.recordFirstDraft(unitId, articleId, demo, correct, granularity, label = label, isTest = isSimulationMode)
                else events.recordRevision(unitId, articleId, demo, correct, granularity, label = label, isTest = isSimulationMode)
        if (e != null) launchWrite { repo.recordEvent(e) }
    }

    fun saveDraft(k: DraftKey, text: String) { drafts.save(k, text); launchWrite { repo.saveDraft(kotlinx.serialization.json.Json.encodeToString(DraftKey.serializer(), k), text, k in drafts.completed) } }
    fun markDone(k: DraftKey) { drafts.markDone(k); saveDraft(k, drafts.get(k)) }

    fun setRetention(v: Double, persist: Boolean = true) { retention.value = v; scheduler.fsrs = Fsrs(v); if (persist) launchWrite { repo.putKv("retention", v.toString()) } }
    fun setPrefs(p: ReadingPrefs) { prefs.value = p; launchWrite { repo.putKv("serif", p.serif.toString()); repo.putKv("size", p.sizeSp.toString()); repo.putKv("lh", p.lineHeight.toString()) } }
    fun setDark(v: Boolean?) { dark.value = v; launchWrite { repo.putKv("dark", v.toString()) } }
}
