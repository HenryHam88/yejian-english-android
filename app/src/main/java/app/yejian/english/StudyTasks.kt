package app.yejian.english

import android.app.Application
import androidx.compose.runtime.*
import app.yejian.english.ai.*
import app.yejian.english.ai.pack.*
import app.yejian.english.domain.game.GameWord
import app.yejian.english.domain.translation.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

class WorkItem(val name: String, val articleKey: String? = null, val draft: DraftKey? = null, val gallery: Boolean = false) {
    var cards by mutableStateOf<List<String>>(emptyList())
    val id = java.util.UUID.randomUUID().toString()
    var status by mutableStateOf("进行中")
    var detail by mutableStateOf("")
    var cancel by mutableStateOf<(() -> Unit)?>(null)
    var retry by mutableStateOf<(() -> Unit)?>(null)
}

class GradeState(source: String) {
    val session = TranslationSession(source)
    val round = mutableIntStateOf(0)
    val cmp = mutableStateOf<RoundComparison?>(null)
    val err = mutableStateOf<String?>(null)
    val busy = mutableStateOf(false)
    val gradedBy = mutableStateOf<String?>(null)
    var job: Job? = null
}

class ImageTicket(val item: WorkItem) {
    val state = kotlinx.coroutines.flow.MutableStateFlow(GameImagePipeline.State(stage=GameImagePipeline.Stage.CHECK))
    lateinit var job: Job
    val running get() = job.isActive
    fun cancel() = job.cancel()
}

class StudyTasks(private val app: Application, private val scope: CoroutineScope) {
    val items = mutableStateListOf<WorkItem>()
    val grades = mutableMapOf<DraftKey,GradeState>()
    private val prefs = app.getSharedPreferences("study-work",0)
    private val queue = Mutex()
    var redrawJob by mutableStateOf<Job?>(null)
    var comparison by mutableStateOf<CompareSession?>(null)
    var folder by mutableStateOf<File?>(null)
    var redrawStatus by mutableStateOf("")
    val choices = mutableStateMapOf<Int,Decision>()
    var pending: WorkItem? = null
    var show by mutableStateOf(false)
    var review by mutableStateOf<List<String>>(emptyList())
    init {
        // Only persist operation categories, never user text or credentials.
        prefs.getStringSet("active",emptySet()).orEmpty().forEach { record ->
            items.add(WorkItem(record.substringAfter(':')).apply {
                status = "未完成"; detail = "上次运行中断，请核对已保存结果。网络请求可能已计费。"
            })
        }
        prefs.edit().remove("active").apply()
        scope.launch(Dispatchers.IO) {
            val cutoff = System.currentTimeMillis() - 86400000L
            app.cacheDir.listFiles()?.filter { it.name.startsWith("review-") && it.name.drop(7).toLongOrNull()!=null && it.lastModified()<cutoff }?.forEach { it.deleteRecursively() }
        }
    }
    private fun checkpoint() {
        prefs.edit().putStringSet("active",items.filter { it.status=="进行中" || it.status=="等待确认" }
            .map { it.id + ":" + it.name.substringBefore(" · ") }.toSet()).apply()
    }
    fun begin(name:String, key:String?=null, draft:DraftKey?=null, gallery:Boolean=false): WorkItem {
        val item = WorkItem(name,key,draft,gallery)
        items.add(0,item)
        items.filter { it.status!="进行中" && it.status!="等待确认" }.drop(19).forEach { items.remove(it) }
        checkpoint()
        return item
    }
    fun finish(item:WorkItem, detail:String, ok:Boolean=true, pending:Boolean=false) {
        item.cancel=null
        item.detail=detail
        item.status=if (pending) "等待确认" else if (ok) "最近完成" else "未完成"
        checkpoint()
    }
    fun redraw(state:AppState,targets:List<CachedImage>): Boolean {
        if (redrawJob!=null || comparison!=null || targets.isEmpty() || state.restoring.value) return false
        val work=begin("配图重画 · ${targets.size} 张",gallery=true)
        val packs=state.imagePacks
        val cache=state.gameImageCache
        val dir=File(app.cacheDir,"review-"+System.nanoTime())
        val pairs=mutableListOf<ComparePair>()
        val job=launch {
            val folder=dir
            try {
                withContext(Dispatchers.IO) { check(folder.mkdirs()) }
                    for ((index, im) in targets.withIndex()) {
                        ensureActive()
                        redrawStatus = "正在重画 ${index + 1} / ${targets.size}"
                        work.detail=redrawStatus
                        val word = withContext(Dispatchers.IO) { state.game.redrawWord(im) }
                        try { state.game.ensureBriefs(listOf(word)) }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { /* 可继续使用已有释义 */ }
                        val bytes = state.game.images.drawPreview(word).getOrNull() ?: continue
                        val file = File(folder, index.toString())
                        withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                        pairs += ComparePair(im, word) { if (file.exists()) file.readBytes() else null }
                    }
                } catch (e:CancellationException) { throw e }
                catch (_:Exception) { /* finished previews are retained */ }
                finally {
                    redrawStatus = "生成 ${pairs.size} 张，未生成 ${targets.size - pairs.size} 张"
                    if (pairs.isNotEmpty()) {
                        comparison = CompareSession("对比配图", pairs) { choices ->
                            val failed = pairs.withIndex().count { (index, pair) ->
                                val decision = choices[index] ?: Decision.KEEP
                                decision != Decision.KEEP && runCatching {
                                    val data = pair.newBytes()
                                    data == null || cache.get(pair.current.key)?.at != pair.current.at ||
                                        packs.importer.applyOne(pair.current, pair.word, data, decision, "批量重画时换下") == null
                                }.getOrDefault(true)
                            }
                            packs.changed()
                            "已处理 ${pairs.size - failed} 张，失败 $failed 张。"
                        }
                        this@StudyTasks.folder=dir
                        pending=work
                        finish(work,redrawStatus+"，请对比后确认",pending=true)
                    } else {
                        finish(work,"未生成，旧图保留。请求可能已扣费。",false)
                        withContext(NonCancellable+Dispatchers.IO) { dir.deleteRecursively() }
                    }
                    redrawJob=null
                }
        }
        redrawStatus="等待重画…"
        redrawJob=job
        work.cancel={ job.cancel() }
        job.start()
        return true
    }
    fun clearComparison() {
        val old = folder
        choices.clear()
        folder=null
        comparison=null
        pending?.let { finish(it,"对比已结束") }
        pending=null
        if (old!=null) scope.launch(Dispatchers.IO) { old.deleteRecursively() }
    }
    fun reset() {
        clearComparison()
        grades.clear()
        review=emptyList()
        items.clear()
        checkpoint()
    }
    fun launch(block:suspend CoroutineScope.()->Unit) = scope.launch(start=CoroutineStart.LAZY,block=block)

    private val active = mutableMapOf<Pair<String,List<String>>,ImageTicket>()
    fun find(source:String, words:List<GameWord>) = active[source to words.map { it.key }]
    fun enqueue(prep: GameImagePipeline, words:List<GameWord>, force:Boolean, abstractOk:Boolean, source:String):ImageTicket {
        val key=source to words.map { it.key }
        active[key]?.let { return it }
        val item=begin("图片生成 · $source · ${words.size} 词",gallery=true)
        val ticket=ImageTicket(item)
        item.detail="排队中"
        ticket.job=launch {
            try {
                queue.withLock {
                    prep.awaitDone()
                    ensureActive()
                    val current=prep.start(words,force,abstractOk=abstractOk)
                    try {
                        while (current.isActive) {
                            val st=prep.state.value
                            ticket.state.value=st
                            item.detail=st.checkLabel+" · "+st.drawLabel
                            delay(90)
                        }
                        current.join()
                        val st=prep.state.value
                        ticket.state.value=st
                        val ok=!current.isCancelled && !st.noModel && st.checkError==null && st.failures.isEmpty()
                        finish(item,st.drawLabel+" · 失败 "+st.failures.size+" · 可能已扣费 "+st.counts.charged,ok)
                        if (st.failures.isNotEmpty()) {
                            val failed=st.failures.map { it.key }.toSet()
                            item.retry={ item.retry=null; enqueue(prep,words.filter { it.key in failed },force,abstractOk,source) }
                        }
                    } finally {
                        withContext(NonCancellable) { current.cancelAndJoin() }
                    }
                }
            } catch (e:CancellationException) {
                finish(item,"已停止，已完成的图片保留。已发请求可能计费。",false)
                throw e
            } catch (_:Exception) { finish(item,"生成中断，请检查模型和网络",false) }
            finally { if(ticket.state.value.running) ticket.state.value=ticket.state.value.copy(stage=GameImagePipeline.Stage.STOPPED) }
        }
        item.cancel={ ticket.cancel() }
        active[key]=ticket
        ticket.job.invokeOnCompletion { scope.launch { if(active[key]===ticket) active.remove(key) } }
        ticket.job.start()
        return ticket
    }
}