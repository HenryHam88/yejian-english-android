package app.yejian.english.game

import app.yejian.english.ai.DepictabilityChecker
import app.yejian.english.ai.GameImageService
import app.yejian.english.domain.game.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/** 从别处跳进游戏（例如文章「练习」页的「拼写游戏」）。 */
data class GameRequest(val articleId: String? = null, val nonce: Long = System.nanoTime())

/** 正在进行 / 准备开始的一局。 */
data class PlayRequest(val words: List<GameWord>, val settings: GameSettings, val meta: SessionMeta, val resume: GameSnapshot? = null,
                       /** 自由模式的整个词池（「再来一局」从这里接着抽下一批）。 */ val pool: List<GameWord> = words, val nonce: Long = System.nanoTime())

/** 游戏页内的二级页面。 */
sealed interface GameScreen {
    data object Hub : GameScreen
    /** 选词：purpose = free（自由模式）/ list（新建或编辑词单）。 */
    data class Picker(val purpose: String, val articleId: String? = null, val listId: String? = null) : GameScreen {
        // Keep large word sets out of Android's saved-instance-state bundle.
        var selection: WordPicker? = null
        var selectedArticle: String? = null
        var sources: Set<String>? = null
        var lastDraw: Pair<DrawDeck, Set<String>>? = null
        var scrollIndex = 0
        var scrollOffset = 0
    }
    data class Setup(val words: List<GameWord>) : GameScreen
    data class Map(val listId: String) : GameScreen
    data class Preview(val listId: String, val index: Int) : GameScreen
    data class Plans(val id:String?=null) : GameScreen
    data object Lists : GameScreen
    data object Gallery : GameScreen
    data object History : GameScreen
    /** v1.0.20 配图包导出 / 导入、对比换图、回收站。 */
    data object PackExport : GameScreen
    data object PackImport : GameScreen
    data object PackCompare : GameScreen
    data object Recycle : GameScreen
}

/**
 * 游戏板块的状态与持久化（词单、闯关进度、拼写记录、历史、预设、偏好、暂停存档、出图检测缓存）。
 * 所有写入先放进内存待写表，300ms 后在后台线程合并成批写进 kv（玩的时候不碰数据库）。
 */
private const val ZH_KEY = "game:zh"

class GameCenter(
    private val scope: CoroutineScope,
    private val put: suspend (String, String) -> Unit,
    val images: GameImageService,
    val depict: DepictabilityChecker,
    private val io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    private val flushDelayMs: Long = 300,
    imageModel: (suspend () -> app.yejian.english.ai.ImageModel?)? = null,
    val clock: TrustedClock = TrustedClock(),
) {
    /** 由 AppState 设置：补中文释义。 */
    @Volatile var meaningFiller: (List<app.yejian.english.domain.game.GameWord>) -> List<app.yejian.english.domain.game.GameWord> = { it }
    /** 「检测 + 画图」后台任务（应用级，离开页面继续）。 */
    val prep = app.yejian.english.ai.GameImagePipeline(scope, depict, images, { depictCache() }, { rememberDepict(it) }, imageModel ?: { null }, fillMeanings = { w -> kotlinx.coroutines.withContext(io) { meaningFiller(w) } }, rememberZh = { rememberZh(it) })
    /** 模型补的中文释义：单词（小写）→ 释义，持久化在 game:zh。 */
    private val zhSaved = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun savedZh(word: String): String? = zhSaved[app.yejian.english.domain.game.GameText.norm(word)]
    fun rememberZh(m: Map<String, String>) { if (m.isEmpty()) return; m.forEach { (k, v) -> if (v.isNotBlank()) zhSaved[app.yejian.english.domain.game.GameText.norm(k)] = v.trim() }
        write(ZH_KEY, kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), kotlinx.serialization.serializer<String>()), HashMap(zhSaved))) }
    init {
        // 画图提示词：带上检测时存下的画面说明（没有就用旧提示词）。
        val p: (app.yejian.english.domain.game.GameWord) -> String = { w -> app.yejian.english.domain.game.ImagePrompt.build(w, depictCache[w.key]?.scene.orEmpty()) }
        images.prompt = p; prep.prompt = p
    }

    /** 重画前补画面说明：没有 scene 的词用通用文本模型再检测一次（每批 4 个），结果连同 scene 存进检测缓存。 */
    suspend fun ensureBriefs(words: List<app.yejian.english.domain.game.GameWord>) {
        val need = words.distinctBy { it.key }.filter { depictCache[it.key]?.scene.isNullOrBlank() }
        if (need.isEmpty()) return
        val filled = kotlinx.coroutines.withContext(io) { runCatching { meaningFiller(need) }.getOrDefault(need) }
        val rep = depict.check(filled, depictCache(), refreshBriefs = true)
        rememberDepict(rep.verdicts)
        rememberZh(rep.verdicts.filter { it.zh.isNotBlank() }.associate { it.word to it.zh })
    }

    /** 配图页重画用的词：补上例句（图里存的；没有就从「我的词单」里找同一个词 + 义项的例句）。 */
    fun redrawWord(c: app.yejian.english.ai.CachedImage): app.yejian.english.domain.game.GameWord {
        val base = images.cache.wordOf(c.key) ?: app.yejian.english.domain.game.GameWord(c.word, c.zh, c.pos)
        if (base.example.isNotBlank()) return base
        val ex = lists.value.asSequence().flatMap { it.words.asSequence() }.firstOrNull { it.key == c.key && it.example.isNotBlank() }?.example.orEmpty()
        if (ex.isNotBlank()) images.cache.rememberExample(c.key, ex)
        return base.copy(example = ex)
    }
    fun redrawWords(): List<app.yejian.english.domain.game.GameWord> = images.cache.all().map { redrawWord(it) }

    val prefs = MutableStateFlow(GamePrefs())
    val lists = MutableStateFlow<List<SavedList>>(emptyList())
    val progress = MutableStateFlow<Map<String, ListProgress>>(emptyMap())
    val history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val customPresets = MutableStateFlow<List<GamePreset>>(emptyList())
    val session = MutableStateFlow<GameSnapshot?>(null)
    val spell = SpellBook()
    val spellVersion = MutableStateFlow(0)
    private val depictCache = java.util.concurrent.ConcurrentHashMap<String, DepictVerdict>()

    /** 界面：外部跳转请求、正在玩的局（全屏，隐藏底部导航）、游戏二级页（隐藏底部导航）。 */
    val request = MutableStateFlow<GameRequest?>(null)
    val playing = MutableStateFlow<PlayRequest?>(null)
    val subPage = MutableStateFlow(false)
    val screen = MutableStateFlow<GameScreen>(GameScreen.Hub)
    /** 对比页做完回到哪一页。 */
    val compareBack = MutableStateFlow<GameScreen>(GameScreen.Gallery)
    private var mapFromLists = false
    private var setupOrigin: GameScreen? = null
    private var pickerOrigin: GameScreen = GameScreen.Hub
    fun leaveSetup() = go(setupOrigin ?: GameScreen.Picker("free"))
    fun leavePicker() = go(pickerOrigin)
    fun go(s: GameScreen) {
        val from = screen.value
        if (s is GameScreen.Setup && from !is GameScreen.Setup) setupOrigin = from
        if (s is GameScreen.Picker && from !is GameScreen.Setup)
            pickerOrigin = when (from) {
                GameScreen.Lists, is GameScreen.Map -> from
                else -> GameScreen.Hub
            }
        if (s is GameScreen.Map && from !is GameScreen.Preview && from !is GameScreen.Map && from !is GameScreen.Setup)
            mapFromLists = from == GameScreen.Lists || (from is GameScreen.Picker &&
                (pickerOrigin == GameScreen.Lists || (pickerOrigin is GameScreen.Map && mapFromLists)))
        if (s !is GameScreen.Setup) setupOrigin = null
        if (s == GameScreen.Hub) pickerOrigin = GameScreen.Hub
        screen.value = s
        subPage.value = s != GameScreen.Hub
    }
    fun leaveMap() = go(if (mapFromLists) GameScreen.Lists else GameScreen.Hub)

    /** preload 完成后为 true（之前的改动会被存储里的数据覆盖，界面在这之前只读）。 */
    val loaded = MutableStateFlow(false)
    val clockVersion = MutableStateFlow(0)
    private var syncJob: Job? = null
    fun now(): Long = clock.now().epochMs
    fun clockReading(): ClockReading = clock.now()
    fun syncTrustedTime(force: Boolean = false) {
        if (clock.networkFetcher == null) return
        if (syncJob?.isActive == true) return
        if (!force && !clock.shouldSync()) return
        syncJob = scope.launch(io) {
            val netMs = clock.syncFromNetwork(force) ?: return@launch
            write(TrustedClock.KV_KEY, TrustedClock.encode(clock.snapshot()))
            reconcilePlansWithNetworkTime(netMs)
            clockVersion.value++
        }
    }
    fun reconcilePlansWithNetworkTime(realNowMs: Long) {
        plans.value.values.forEach { p ->
            val fixed = p.reconcileWithNetworkTime(realNowMs)
            if (fixed != p) savePlan(fixed)
        }
    }
    val plans=MutableStateFlow<Map<String,StudyPlan>>(emptyMap())
    val planSessions=MutableStateFlow<Map<String,GameSnapshot>>(emptyMap())
    private val perList=mutableMapOf<String,SpellBook>()
    fun localSpell(id:String)=perList.getOrPut(id){SpellBook(prefs.value.masterStreak)}
    fun savePlan(p:StudyPlan) {
        plans.value=plans.value+(p.id to p)
        synchronized(pending) {
            queuedPlans[p.id]=p
            write("game:plan:"+p.id,"pending")
        }
    }
    fun dropPlan(id:String) {
        plans.value=plans.value-id
        clearPlanSession(id)
        synchronized(pending) { queuedPlans.remove(id);write("game:plan:"+id,"") }
    }
    fun clearPlanSession(id:String){
        planSessions.value=planSessions.value-id
        write("game:paused:"+id,"")
    }
    fun preload(kv: Map<String, String>) {
        prefs.value = GameKv.decPrefs(kv[GameKv.PREFS]); spell.masterStreak = prefs.value.masterStreak
        plans.value=kv.filterKeys { it.startsWith("game:plan:") }.values.mapNotNull { PlanCodec.decode(it) }.associateBy { it.id }
        planSessions.value=kv.filterKeys { it.startsWith("game:paused:") }.values.mapNotNull { GameKv.decSession(it) }.mapNotNull { snap->
            snap.meta.listId?.takeIf { it in plans.value }?.let { it to snap }
        }.toMap()
        perList.clear()
        kv.filterKeys { it.startsWith("game:local:") }.forEach { (k,v)->localSpell(k.removePrefix("game:local:")).load(v) }
        lists.value = kv.filterKeys { it.startsWith(GameKv.LIST) }.values.filter { it.isNotBlank() }.mapNotNull { GameKv.decList(it) }.sortedByDescending { it.updatedAt }
        progress.value = kv.filterKeys { it.startsWith(GameKv.PROG) }.values.filter { it.isNotBlank() }.mapNotNull { GameKv.decProg(it) }.associateBy { it.listId }
        history.value = GameKv.decHist(kv[GameKv.HIST])
        customPresets.value = GameKv.decPresets(kv[GameKv.PRESETS])
        session.value = GameKv.decSession(kv[GameKv.SESSION])?.takeIf { snap ->
            snap.meta.mode != SessionMeta.MODE_CAMPAIGN || list(snap.meta.listId)?.let { l ->
                snap.meta.levelIndex in 0 until l.levelCount
            } == true
        }
        spell.load(kv[GameKv.SPELL]); spellVersion.value++
        depictCache.clear(); depictCache.putAll(GameKv.decDepict(kv[GameKv.DEPICT]))
        loadDraws(kv)
        zhSaved.clear(); kv[ZH_KEY]?.let { s -> runCatching { kotlinx.serialization.json.Json.decodeFromString(kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), kotlinx.serialization.serializer<String>()), s) }.getOrNull()?.let { zhSaved.putAll(it) } }
        clock.restore(TrustedClock.decode(kv[TrustedClock.KV_KEY]))
        loaded.value = true
        syncTrustedTime()
    }

    // ———— 合并批写 ————
    private val queuedPlans=mutableMapOf<String,StudyPlan>()
    private val pending = LinkedHashMap<String, String>()
    private var flushJob: Job? = null
    private val flushLock = kotlinx.coroutines.sync.Mutex()
    val writeFailed = MutableStateFlow(false)
    private fun write(k: String, v: String) {
        synchronized(pending) { pending[k] = v
            if (flushJob == null) flushJob = scope.launch(io) {
                delay(flushDelayMs)
                synchronized(pending) { flushJob = null }
                try { flushNow() }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { writeFailed.value = true }
            } }
    }
    suspend fun flushNow() = flushLock.withLock {
        val batch = synchronized(pending) { LinkedHashMap(pending) }
        for ((k, v) in batch) {
            val pid=k.removePrefix("game:plan:")
            val plan=synchronized(pending){ queuedPlans[pid] }
            if(k.startsWith("game:plan:") && v=="pending" && plan==null) continue
            put(k,if(plan!=null) PlanCodec.encode(plan) else v)
            synchronized(pending) {
                if(pending[k]==v && queuedPlans[pid]===plan) {
                    pending.remove(k)
                    queuedPlans.remove(pid)
                }
            }
        }
        writeFailed.value = false
    }
    /** 测试 / 备份前：当前还没写进去的内容。 */
    fun pendingCount(): Int = synchronized(pending) { pending.size }

    // ———— 偏好 / 预设 ————
    fun setPrefs(p: GamePrefs) { prefs.value = p; spell.masterStreak = p.masterStreak; write(GameKv.PREFS, GameKv.encPrefs(p)) }
    fun updatePrefs(f: (GamePrefs) -> GamePrefs) = setPrefs(f(prefs.value))
    fun allPresets(): List<GamePreset> = GamePresets.builtins + customPresets.value
    fun saveCustomPreset(name: String, s: GameSettings): GamePreset {
        val p = GamePreset("custom-" + UUID.randomUUID().toString().take(8), name.trim().ifBlank { "我的预设" }.take(12), s.sanitized())
        customPresets.value = customPresets.value + p; write(GameKv.PRESETS, GameKv.encPresets(customPresets.value)); return p
    }
    fun deleteCustomPreset(id: String) { customPresets.value = customPresets.value.filter { it.id != id }; write(GameKv.PRESETS, GameKv.encPresets(customPresets.value)) }

    // ———— 词单 ————
    fun saveList(name: String, words: List<GameWord>, levelSize: Int = 10, now: Long = System.currentTimeMillis(), id: String? = null): SavedList {
        val old = id?.let { i -> lists.value.firstOrNull { it.id == i } }
        val l = SavedList(id ?: ("l" + UUID.randomUUID().toString().take(8)), name.trim().ifBlank { "我的词单" }.take(20), words, old?.createdAt ?: now, now, levelSize.coerceIn(3, 50))
        if (old != null && (old.words != l.words || old.levelSize != l.levelSize)) {
            val unchanged = (0 until minOf(old.levelCount,l.levelCount)).filter { idx ->
                Rounds.level(old.words,old.levelSize,idx) == Rounds.level(l.words,l.levelSize,idx)
            }.toSet()
            session.value?.meta?.let { if (it.listId == l.id && it.levelIndex !in unchanged) clearSession() }
            progress.value[l.id]?.let { p ->
                val best = p.best.filterKeys { it in unchanged }
                val accuracy = p.bestAccuracy.filterKeys { it in unchanged }
                val kept = p.copy(stars=p.stars.filterKeys { it in unchanged }, best=best,
                    bestAccuracy=accuracy, failures=p.failures.filterKeys { it in unchanged },
                    bestScore=best.values.maxOrNull() ?: 0, bestLevel=(accuracy.keys.maxOrNull() ?: -1)+1)
                progress.value = progress.value + (l.id to kept)
                write(GameKv.PROG + l.id,GameKv.encProg(kept))
            }
        }
        lists.value = listOf(l) + lists.value.filter { it.id != l.id }; write(GameKv.LIST + l.id, GameKv.encList(l)); return l
    }
    fun renameList(id: String, name: String) { lists.value.firstOrNull { it.id == id }?.let { saveList(name, it.words, it.levelSize, id = id) } }
    fun setLevelSize(id: String, size: Int) {
        val l = list(id) ?: return
        if (size.coerceIn(3,50) != l.levelSize) saveList(l.name,l.words,size,id=id)
    }
    fun deleteList(id: String) {
        lists.value = lists.value.filter { it.id != id }
        progress.value = progress.value - id
        if (session.value?.meta?.listId == id) clearSession()
        write(GameKv.LIST + id, "")
        perList.remove(id);write("game:local:"+id,"")
        write(GameKv.PROG + id, "")
    }
    fun list(id: String?): SavedList? = id?.let { i -> lists.value.firstOrNull { it.id == i } }
    fun progressOf(id: String): ListProgress = progress.value[id] ?: ListProgress(id)
    fun masteredIn(l: SavedList): Int = localSpell(l.id).masteredCount(l.words)

    // ———— 一局结束 ————
    /** 记结果：历史 + 每个词的拼写记录 + 闯关星星 / 最高分；清掉暂停存档。全部合并批写。 */
    fun recordResult(meta: SessionMeta, r: GameResult, now: Long? = null): HistoryEntry {
        val reading = if (now != null) ClockReading(now, trusted = true) else clock.now()
        val ts = reading.epochMs
        val h = HistoryEntry("h" + ts.toString(36) + UUID.randomUUID().toString().take(4), ts, meta.mode, meta.title, r.score, r.accuracy, r.durationMs, r.stars, r.cleared,
            r.correct, r.missed, r.wrongWords.map { it.word }, if (meta.mode == SessionMeta.MODE_CAMPAIGN) meta.levelIndex + 1 else r.level)
        history.value = (history.value + h).takeLast(GameKv.HISTORY_CAP); write(GameKv.HIST, GameKv.encHist(history.value))
        val pid=meta.listId
        val plan=plans.value[pid]
        if(plan!=null) {
            savePlan(plan.record(if(meta.mode=="plan") meta.levelIndex else -1,r,ts,trusted=reading.trusted))
            clearPlanSession(plan.id)
            return h
        }
        if(pid!=null && list(pid)!=null && r.perWord.isNotEmpty()) {
            val local=localSpell(pid)
            local.masterStreak=prefs.value.masterStreak
            local.apply(r.perWord,ts)
            write("game:local:"+pid,local.encode())
        }
        if (r.perWord.isNotEmpty()) { spell.apply(r.perWord, ts); spellVersion.value++; write(GameKv.SPELL, spell.encode()) }
        if (meta.mode == SessionMeta.MODE_CAMPAIGN && meta.listId != null) {
            val p = progressOf(meta.listId).record(meta.levelIndex, r); progress.value = progress.value + (meta.listId to p); write(GameKv.PROG + meta.listId, GameKv.encProg(p))
        }
        if (meta.mode == SessionMeta.MODE_FREE) updatePrefs { it.copy(freeCursor = meta.batchCursor) }
        if (meta.mode != "review") clearSession()
        return h
    }

    // ———— 暂停存档 ————
    fun saveSession(s: GameSnapshot) {
        val pid=s.meta.listId
        if(pid!=null && pid in plans.value) {
            planSessions.value=planSessions.value+(pid to s)
            write("game:paused:"+pid,GameKv.encSession(s))
            return
        }
        session.value = s; write(GameKv.SESSION, GameKv.encSession(s)) }
    fun clearSession() { if (session.value != null || synchronized(pending) { GameKv.SESSION in pending }) { session.value = null; write(GameKv.SESSION, "") } }

    // ———— 出图检测缓存 ————
    fun depictCache(): Map<String, DepictVerdict> = HashMap(depictCache)
    /**
     * 存检测结果（v1.0.17：规则定下的、已有图的、临时的都存，下次不再发请求；临时结果不会盖掉正式结果）。
     * 模型给没有释义的词补了释义：同一份结果再存一份到「单词|新释义」下，下次补完释义后也能直接命中。
     */
    fun rememberDepict(v: List<DepictVerdict>) {
        if (v.isEmpty()) return
        fun keep(x: DepictVerdict) { val old = depictCache[x.key]
            if (x.provisional && old != null && !old.provisional) return
            if (!x.byModel && old != null && old.byModel && x.reason == app.yejian.english.ai.DepictabilityChecker.HAS_IMAGE) return
            depictCache[x.key] = x }
        v.forEach { x -> keep(x)
            if (x.zh.isNotBlank()) { val k2 = GameText.key(x.word, x.zh); if (k2 != x.key) keep(x.copy(key = k2)) } }
        write(GameKv.DEPICT, GameKv.encDepict(HashMap(depictCache)))
    }

    // ———— 随机抽的记忆（v1.0.18）：每个来源一副牌，存在 game:draw:<来源> ————
    private val decks = java.util.concurrent.ConcurrentHashMap<String, DrawDeck>()
    val drawVersion = kotlinx.coroutines.flow.MutableStateFlow(0)
    val drawPrefs = kotlinx.coroutines.flow.MutableStateFlow(DrawPrefs())
    fun deck(source: String): DrawDeck? = decks[source]
    fun decks(): List<DrawDeck> = decks.values.sortedByDescending { it.updatedAt }
    fun saveDeck(d: DrawDeck) { decks[d.source] = d; write(DRAW_PREFIX + d.source, WordDraw.encode(d)); drawVersion.value++ }
    fun setDrawPrefs(p: DrawPrefs) { drawPrefs.value = p; write(DRAW_PREFS, WordDraw.encodePrefs(p)) }
    /** 清零重新洗牌：source = null 全部。 */
    fun resetDraw(source: String?) {
        val keys = if (source == null) decks.keys.toList() else listOf(source)
        keys.forEach { k -> decks.remove(k); write(DRAW_PREFIX + k, "") }
        drawVersion.value++
    }
    fun loadDraws(kv: Map<String, String>) {
        decks.clear()
        kv.filterKeys { it.startsWith(DRAW_PREFIX) }.forEach { (k, v) -> WordDraw.decode(v)?.let { decks[k.removePrefix(DRAW_PREFIX)] = it } }
        drawPrefs.value = WordDraw.decodePrefs(kv[DRAW_PREFS]); drawVersion.value++
    }

    fun clearHistory() { history.value = emptyList(); write(GameKv.HIST, "") }
}
