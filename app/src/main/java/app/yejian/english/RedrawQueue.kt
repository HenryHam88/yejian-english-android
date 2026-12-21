package app.yejian.english

import app.yejian.english.ai.*
import app.yejian.english.ai.pack.*
import app.yejian.english.domain.game.*
import java.io.File
import java.util.UUID
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class DrawConfig(val provider:String, val model:String, val endpoint:String, val template:String, val extra:String="")
@Serializable
data class Redraw(val id:String, val image:CachedImage, val config:DrawConfig,
    val status:String="等待中", val reason:String="", val time:Long=0, val size:Long=0) {
    val key get()=image.key
    val active get()=status=="等待中" || status=="生成中"
    val ready get()=status=="待挑选"
    fun recovered()=if(status=="生成中") copy(status="待核对",reason="上次请求中断，可能已计费") else this
}
@Serializable
data class DrawLedger(val rows:List<Redraw> = emptyList(), val paused:Boolean=false) {
    fun append(images:List<CachedImage>, cfg:DrawConfig, count:Int, repeat:Boolean):DrawLedger {
        val busy=rows.filter { it.active }.map { it.key }.toSet()
        return copy(rows=rows+images.distinctBy { it.key }.filter { repeat || it.key !in busy }.flatMap { im ->
            List(count.coerceIn(1,4)) { Redraw(UUID.randomUUID().toString(), im,cfg) }
        })
    }
    fun recover()=copy(rows=rows.map { it.recovered() },paused=paused || rows.any { it.active })
    fun update(id:String, transform:(Redraw)->Redraw)=copy(rows=rows.map { if(it.id==id) transform(it) else it })
}

internal fun File.atomicWrite(data:ByteArray) {
    parentFile?.mkdirs()
    val tmp=File(parentFile,name+".part")
    tmp.outputStream().use { it.write(data); it.fd.sync() }
    Files.move(tmp.toPath(),toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
}

// Only the mailbox mutates the manifest. Record every outgoing request before dispatch.
class RedrawQueue(private val state:AppState, root:File, private val scope:CoroutineScope) {
    private val dir=File(root,"redraw-v1")
    private val manifest=File(dir,"queue.json")
    private val mailbox=Channel<suspend ()->Unit>(Channel.UNLIMITED)
    private val jobs=mutableMapOf<String,Job>()
    private val cache get()=state.gameImageCache
    private val packs get()=state.imagePacks
    val flow=MutableStateFlow(DrawLedger())
    val message=MutableStateFlow("")
    val undoable=MutableStateFlow(false)
    val available=MutableStateFlow(false)
    @Volatile private var saving=false
    val blockRestore get()=saving || flow.value.rows.any { it.active || it.ready }
    private var undoAction:(()->Unit)?=null
    private var work:WorkItem?=null
    private fun file(r:Redraw)=File(dir,r.id+".img")
    fun bytes(r:Redraw)=file(r).takeIf { it.exists() }?.readBytes()
    private val db get()=flow.value
    private fun save(next:DrawLedger) {
        manifest.atomicWrite(Json.encodeToString(DrawLedger.serializer(),next).toByteArray())
        flow.value=next
    }
    @Synchronized fun open() {
        if(available.value) return
        try {
            if(manifest.exists()) {
                val old=Json.decodeFromString(DrawLedger.serializer(),manifest.readText()).recover()
                save(old.copy(rows=old.rows.map { r ->
                    when {
                        r.status=="待核对" && file(r).length()>0 -> r.copy(status="待挑选",time=file(r).lastModified(),size=file(r).length())
                        r.ready && !file(r).exists() -> r.copy(status="失败",reason="候选文件缺失")
                        else -> r
                    }
                }))
            }
        } catch(_:Exception) { message.value="重画记录无法读取，已保留原文件";return }
        available.value=true
        scope.launch(Dispatchers.IO) {
            for(cmd in mailbox) {
                saving=true
                try { cmd(); pump() }
                catch(e:CancellationException){ throw e }
                catch(_:Exception){
                    flow.value=db.copy(paused=true,rows=db.rows.map { if(it.status=="生成中" && it.id !in jobs) it.recovered() else it })
                    message.value="操作未完成，已暂停。请检查可用空间和图片状态"
                }
                finally { saving=false }
                val list=db.rows
                withContext(Dispatchers.Main) {
                    val running=list.any { it.active }
                    val ready=list.count { it.ready }
                    if(running || ready>0) {
                        val item=work ?: state.tasks.begin("配图重画",gallery=true).also { work=it }
                        item.detail="待生成 ${list.count { it.active }} · 待挑选 $ready"
                        item.status=if(running) "进行中" else "等待确认"
                        item.cancel=if(running) ({ pause(true) }) else null
                    } else { work?.let { state.tasks.finish(it,"重画结束，请在图库查看结果") };work=null }
                }
            }
        }
        post {}
    }
    private fun post(cmd:suspend ()->Unit) { mailbox.trySend(cmd) }
    fun add(images:List<CachedImage>,cfg:DrawConfig,count:Int,repeat:Boolean)=post {
        if(state.restoring.value) return@post
        val n=db.rows.size
        save(db.append(images,cfg,count,repeat))
        message.value="新增 ${db.rows.size-n} 张"+if(db.paused) "，队列已暂停" else ""
    }
    fun pause(value:Boolean)=post { save(db.copy(paused=value)) }
    fun cancel(ids:Set<String>,waitingOnly:Boolean=false)=post {
        val list=db.rows.filter { it.id in ids && !it.ready && (!waitingOnly || it.status=="等待中") }
        save(db.copy(rows=db.rows-list.toSet()))
        list.forEach { jobs.remove(it.id)?.cancel() }
        message.value="已取消 ${list.size} 项，已发请求可能计费"
    }
    fun move(id:String,before:String?)=post {
        val rows=db.rows.toMutableList()
        val item=rows.find { it.id==id && it.status=="等待中" } ?: return@post
        rows.remove(item)
        val i=rows.indexOfFirst { it.id==before }
        rows.add(if(i<0) rows.size else i,item)
        save(db.copy(rows=rows))
    }
    fun retry(ids:Set<String>)=post {
        if(state.restoring.value) return@post
        save(db.copy(rows=db.rows.map { if(it.id in ids && !it.ready && !it.active) it.copy(status="等待中",reason="") else it }))
    }
    private fun pump() {
        if(db.paused || state.restoring.value) return
        val active=db.rows.filter { it.status=="生成中" }.map { it.key }.toMutableSet()
        for(r in db.rows) {
            if(jobs.size>=4) break
            if(r.status!="等待中" || r.key in active) continue
            val cfg=r.config
            val n=state.aiBook.concurrencyOf(cfg.provider,cfg.model)
            if(db.rows.count { it.status=="生成中" && it.config.provider==cfg.provider && it.config.model==cfg.model }>=n) continue
            if(dir.usableSpace<16L*1024*1024) { save(db.copy(paused=true));message.value="空间不足，已暂停";return }
            active+=r.key
            save(db.update(r.id){ it.copy(status="生成中") })
            jobs[r.id]=scope.launch(Dispatchers.IO) {
                var error="生成失败，请检查模型或网络"
                val data=try {
                    val provider=state.aiBook.providerById(cfg.provider)
                    error="模型配置已变化，请重新添加"
                    check(provider!=null && provider.baseUrl==cfg.endpoint && cfg.model in provider.models)
                    error="主图已变化，请重新选择"
                    check(cache.get(r.key)?.at==r.image.at)
                    val w=state.game.redrawWord(r.image)
                    error="请检查模型、密钥和网络，已发请求可能计费"
                    val m=ImageModel(provider.baseUrl,state.providerKey(provider.id),cfg.model,provider.id,n)
                    try { state.game.ensureBriefs(listOf(w)) } catch(e:CancellationException){ throw e } catch(_:Exception){}
                    val prompt=ImagePromptTemplate.render(cfg.template,w,state.game.depictCache()[w.key]?.scene.orEmpty())+"\n"+cfg.extra
                    state.game.images.drawPreview(w,m,prompt).getOrThrow()
                } catch(e:CancellationException){ throw e }
                catch(e:Exception){ error+=" (${e.javaClass.simpleName})";null }
                post {
                    jobs.remove(r.id)
                    if(db.rows.none { it.id==r.id }) return@post
                    val ok=data!=null && runCatching { file(r).atomicWrite(data) }.isSuccess
                    save(db.update(r.id){ if(ok) it.copy(status="待挑选",time=System.currentTimeMillis(),size=data!!.size.toLong())
                        else it.copy(status="失败",reason=if(data==null) error else "保存失败，请检查存储空间") })
                }
            }
        }
    }
    fun undo()=post {
        val action=undoAction ?: return@post
        action()
        undoAction=null;undoable.value=false;packs.changed();message.value="已撤销"
    }
    fun decide(rows:List<Redraw>,action:String)=post {
        if(state.restoring.value) return@post
        var ok=0
        for(r in rows) {
            if(r !in db.rows || !r.ready) continue
            runCatching {
                val data=checkNotNull(bytes(r))
                val im=r.image
                val word=GameWord(im.word,im.zh,im.pos,im.example)
                var remaining=db.rows-r
                var reverse:()->Unit={}
                val now=maxOf(System.currentTimeMillis(),im.at+1)
                when(action) {
                    "设为主图" -> synchronized(packs.recycle) {
                        synchronized(cache) {
                            check(cache.get(r.key)?.at==im.at && word.key==r.key)
                            val old=checkNotNull(packs.recycle.add(im,cache.file(r.key),"重画替换"))
                            val live=cache.putStored(word,data,now)
                            remaining=remaining.map { if(it.key==r.key && it.image.at==im.at) it.copy(image=live) else it }
                            reverse={
                                synchronized(packs.recycle) {
                                    synchronized(cache) {
                                        check(cache.get(r.key)?.at==now)
                                        check(packs.recycle.restore(old,cache))
                                    }
                                }
                            }
                        }
                    }
                    "存为备选" -> {
                        val alt=packs.alts.add(r.key,word,data)
                        reverse={ packs.alts.delete(alt) }
                    }
                    else -> {
                        val trash=checkNotNull(packs.recycle.add(im.copy(bytes=r.size),file(r),"未采用的候选图"))
                        reverse={ packs.recycle.delete(trash) }
                    }
                }
                save(db.copy(rows=remaining))
                file(r).delete()
                undoAction={
                    file(r).atomicWrite(data)
                    reverse()
                    val current=cache.get(r.key) ?: im
                    val left=db.rows.map { if(action=="设为主图" && it.key==r.key && it.image.at==now) it.copy(image=current) else it }
                    save(db.copy(rows=left+r.copy(image=if(action=="设为主图") current else im)))
                }
                undoable.value=true
                ok++
            }
        }
        packs.changed()
        message.value="已处理 $ok，跳过 ${rows.size-ok}"+if(ok<rows.size) "，请检查主图版本或存储空间" else ""
    }
}
