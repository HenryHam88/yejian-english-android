package app.yejian.english

import androidx.room.withTransaction
import app.yejian.english.data.Repository
import app.yejian.english.data.db.*
import app.yejian.english.domain.article.*
import app.yejian.english.domain.importer.*
import app.yejian.english.domain.space.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import java.util.UUID

internal fun fresh()=UUID.randomUUID().toString()
internal val agentJson=Json {ignoreUnknownKeys=true;encodeDefaults=true}
internal fun Article.stamp()=Hashing.sha256(agentJson.encodeToString(this))
internal fun Space.stamp()=Hashing.sha256(agentJson.encodeToString(this))

@Serializable internal data class Grant(
    val mode:String="确认",val destination:String="",val readable:Set<String> = emptySet(),
    val create:Boolean=false,val update:Boolean=false,val rename:Boolean=false,
    val catalog:Set<String> = emptySet(),val writable:Set<String> = emptySet(),val body:Boolean=false,
    val repair:Boolean=false,val recycle:Boolean=false,val remove:Boolean=false,val cloud:Boolean=true,val limit:Int=20,val until:Long=0
)
@Serializable internal data class Proposal(
    val action:String="update",val key:String=fresh(),val title:String,val paragraphs:List<String>,val group:String="",
    val topic:String="",val level:Int=3,val sources:List<String> = emptyList(),
    val original:String="",val extras:Map<String,String> = emptyMap(),val issues:List<String> = emptyList(),
    val notes:List<String> = emptyList(),
    val existing:String="",val version:String="",val include:Boolean=true,val locked:Boolean=false,
    val duplicate:Boolean=false,val verified:Boolean=false,val refs:List<String> = emptyList()
)
@Serializable internal data class ChangeSet(
    val id:String=fresh(),val grant:Grant,val spaceVersion:String,val newSpace:String="",val renameTo:String="",
    val rows:List<Proposal>,val revision:Int=1,val targetId:String=grant.destination,
    val removeId:String="",val removeStamp:String=""
){
    val chosen get()=rows.filter {it.include}
    val dangerous get()=removeId.isNotBlank() || chosen.any {it.action!="update"}
    fun checkAccess(active:Grant,automatic:Boolean){
        require(active==grant && grant.mode in setOf("确认","自定义","限自动")){"权限已改变，请重新核对"}
        require(grant.until==0L || grant.until>System.currentTimeMillis()){"授权已到期"}
        require(targetId==grant.destination || targetId in grant.writable){"超出可写空间范围"}
        require(removeId.isEmpty() || grant.remove && removeId in grant.writable && removeId!=targetId && removeId!="default"){"不允许移除该空间"}
        require(!automatic || !dangerous && targetId==grant.destination){"敏感操作必须确认"}
        require(chosen.all {it.action=="update" || it.existing.isNotEmpty() && (it.action=="trash" && grant.recycle || it.action=="repair" && grant.repair)}){"未授权的工具"}
        val oldIds=chosen.map {it.existing}.filter {it.isNotEmpty()}
        require(oldIds.size==oldIds.distinct().size){"同一篇文章只能操作一次"}
        require(grant.limit in 1..100 && chosen.map {it.key}.distinct().size==chosen.size){"重复或不合法的计划"}
        require(chosen.size<=grant.limit && (chosen.isNotEmpty() || removeId.isNotEmpty() || renameTo.isNotBlank() || newSpace.isNotBlank())){"请核对篇数和授权上限"}
        require(newSpace.isBlank() || grant.create && targetId.isEmpty()){"未授权新建空间"}
        require(renameTo.isBlank() || grant.rename && newSpace.isBlank() && targetId==grant.destination){"未授权空间改名"}
        require(chosen.all {it.existing.isEmpty() || grant.update && it.existing in grant.readable}){"已有文章超出授权范围"}
        require(chosen.all {it.title.isNotBlank() && it.title.length<=180 && it.paragraphs.any(String::isNotBlank) && it.group.length<=60 && (it.issues.isEmpty() || it.verified)}){"仍有内容待核对"}
        if(automatic)require(grant.mode=="限自动" && grant.destination.isNotEmpty() && renameTo.isEmpty() && newSpace.isEmpty() &&
            chosen.all {it.existing.isBlank() && !it.duplicate && it.issues.isEmpty() && !it.verified}){"仅允许在指定空间自动新增无风险文章"}
    }
}
internal class AgentStore(private val state:AppState,private val db:YejianDb,private val repo:Repository,
    private val lock:Mutex,private val refresh:()->Unit){
    private val dao=db.dao()
    private suspend fun verify(op:String):List<String>{
        val entries=dao.receipt(op)
        check(entries.isNotEmpty()){"没有保存回执"}
        val byId=repo.loadArticles().associateBy {it.id}
        val rooms=repo.loadSpaces().associateBy {it.id}
        for(e in entries){
            val key=e.item.drop(2)
            if(e.item.startsWith("x:")){check(key !in rooms);continue}
            val actual=if(e.item.startsWith("s:"))rooms[key]?.stamp() else byId[key]?.stamp()
            check(actual==e.afterHash){"已提交，有对象已变化，请打开书架核查，勿重复保存"}
        }
        return entries.filter {it.item.startsWith("a:")}.map {it.item.drop(2)}
    }
    suspend fun target(op:String)=dao.receipt(op).single {it.item.startsWith("s:")}.item.drop(2)
    suspend fun targetOrNull(op:String)=dao.receipt(op).firstOrNull {it.item.startsWith("s:")}?.item?.drop(2)
    suspend fun recorded(op:String)=dao.receipt(op).isNotEmpty()
    suspend fun recordedIds(op:String):List<String> = withContext(Dispatchers.IO){
        dao.receipt(op).filter {it.item.startsWith("a:")}.map {it.item.drop(2)}
    }
    suspend fun commit(plan:ChangeSet,active:()->Grant,auto:Boolean=false,confirmed:String=""):List<String> = lock.withLock {
        check(!state.restoring.value)
        if(recorded(plan.id)) return@withLock recordedIds(plan.id)
        plan.checkAccess(active(),auto)
        require(!plan.dangerous || confirmed==plan.id){"此操作需要二次确认"}
        val bin=state.trash.value
        val snapshot=state.articles.value
        val prior=state.spaces.value
        val now=System.currentTimeMillis()
        val written=mutableListOf<Article>()
        var room:Space?=null
        val ids=withContext(Dispatchers.IO+NonCancellable){
            db.withTransaction {
                if(recorded(plan.id))return@withTransaction
                val all=repo.loadSpaces()
                val book=SpaceBook(all)
                val oldRoom=all.find {it.id==plan.targetId}
                val target=when {
                    plan.newSpace.isNotBlank()->{
                        require(all.none {it.name.equals(plan.newSpace.trim(),true)}){"已有同名空间，请选择已有空间"}
                        (book.create(plan.newSpace,now) as? SpaceResult.Ok)?.space ?: error("空间名无效")
                    }
                    else->{
                        check(oldRoom!=null && oldRoom.stamp()==plan.spaceVersion && prior.contains(oldRoom)){"目标空间已变化，请重新选择"}
                        if(plan.renameTo.isNotBlank()){
                            require(!oldRoom.isDefault){"默认空间受保护"}
                            (book.rename(oldRoom.id,plan.renameTo,now) as? SpaceResult.Ok)?.space ?: error("空间名不可用")
                        }else oldRoom
                    }
                }
                if(target!=oldRoom){
                    repo.saveSpace(target)
                    room=target
                }
                dao.appendAgent(AgentEntry(plan.id,"s:"+target.id,oldRoom?.let {agentJson.encodeToString(it)}.orEmpty(),target.stamp(),now))
                val articles=repo.loadArticles()
                val index=articles.associateBy {it.id}
                val keys=articles.filterNot {it.isDemo}.map {SmartRules.fingerprint(it.current.fullText)}.toMutableSet()
                val groups=articles.filter {it.spaceId==target.id}.mapNotNull {it.sourceInfo}.filter {it.groupId.isNotBlank()}.associate {it.group to it.groupId}.toMutableMap()
                for((i,row) in plan.chosen.withIndex()){
                    val old=index[row.existing]
                    if(row.existing.isNotBlank()){
                        require(old!=null && !old.isDemo && old.trashedAt==null && old.stamp()==row.version && snapshot.contains(old)){"原文章已变化，请重新读取"}
                        require(SmartRules.fingerprint(old.current.fullText)==SmartRules.fingerprint(row.paragraphs.joinToString(" "))){"修改正文请先另存副本"}
                    }else{
                        val unique=keys.add(SmartRules.fingerprint(row.paragraphs.joinToString(" ")))
                        require(unique || row.duplicate && row.verified && !auto){"出现重复文章，请重新查重"}
                    }
                    val group=row.group.trim()
                    val gid=if(group.isEmpty())"" else groups.getOrPut(group){fresh()}
                    val info=old?.sourceInfo ?: SourceInfo(batch=if(old==null)plan.id else "",order=i,pages=row.sources,
                        original=row.original,attachments=row.extras,sourceRefs=row.refs,savedTitle=row.title,savedSpace=target.id,savedGroup=group)
                    val base=if(old!=null && row.action=="repair")ReadingFlow.repaired(old,row.paragraphs) else old ?: ArticleFactory.create(fresh(),row.title,row.paragraphs,false,now-i,target.id)
                    val article=if(row.action=="trash")requireNotNull(old).copy(trashedAt=now)
                        else base.copy(spaceId=target.id,title=row.title.trim(),sourceInfo=info.copy(group=group,groupId=gid,topic=row.topic,difficulty=row.level,
                            repairedVersion=if(row.action=="repair")base.current.versionNo else info.repairedVersion))
                    require(article.current.segments.isNotEmpty() && agentJson.encodeToString(article).toByteArray().size<1500000){"正文为空或过长，请分篇"}
                    repo.saveArticle(article)
                    dao.appendAgent(AgentEntry(plan.id,"a:"+article.id,old?.let {agentJson.encodeToString(it)}.orEmpty(),article.stamp(),now))
                    written.add(article)
                }
                if(plan.removeId.isNotEmpty()){
                    val gone=all.single {it.id==plan.removeId}
                    require(!gone.isDefault && gone.stamp()==plan.removeStamp && gone in prior){"待移除空间已发生变化"}
                    require(repo.loadArticles().none {it.spaceId==gone.id}){"空间尚有文章或回收站引用，已取消整批操作"}
                    dao.appendAgent(AgentEntry(plan.id,"x:"+gone.id,agentJson.encodeToString(gone),"",now))
                    repo.deleteSpace(gone.id)
                }
                check(bin===state.trash.value)
                plan.checkAccess(active(),auto)
                check(snapshot===state.articles.value && prior===state.spaces.value && !state.restoring.value){"书架发生变化，请重新确认"}
            }
            verify(plan.id)
        }
        room?.let {r->state.spaceBook.load(state.spaceBook.all().filterNot {it.id==r.id}+r);refresh()}
        if(plan.removeId.isNotEmpty()){state.spaceBook.load(state.spaceBook.all().filterNot {it.id==plan.removeId});refresh()}
        if(written.isNotEmpty()){
            state.articles.value=written.filter {it.trashedAt==null}+state.articles.value.filterNot {it.id in ids}
            state.trash.value=written.filter {it.trashedAt!=null}+state.trash.value.filterNot {it.id in ids}
        }
        ids
    }

    suspend fun undo(op:String,only:String=""):String=lock.withLock {
        check(!state.restoring.value)
        val used=state.events.all().mapNotNull {it.articleId}.toSet()+state.book.cards.values.flatMap {c->c.occurrences.map {it.articleId}}+
            state.drafts.drafts.keys.map {it.articleId}+state.readProgress.value.keys
        val bin=state.trash.value
        val before=state.articles.value
        val changed=mutableListOf<Article>()
        val restored=mutableListOf<Space>()
        var skipped=0
        withContext(Dispatchers.IO+NonCancellable){
            db.withTransaction {
                require(!recorded("undo:"+op)){"已经撤销"}
                val receipt=dao.receipt(op)
                require(receipt.isNotEmpty()){"回执失效"}
                val marker="undo:"+op+":"+only
                if(only.isNotEmpty()){
                    require(receipt.any {it.item=="a:"+only} && !recorded(marker)){"该文章已撤销或不属于本批次"}
                    require(receipt.none {it.item.startsWith("x:")}){"空间合并需要整批撤销"}
                }
                val spaces=repo.loadSpaces().toMutableList()
                for(e in receipt.filter {it.item.startsWith("x:")}){
                    val old=agentJson.decodeFromString<Space>(e.snapshot)
                    require(spaces.none {it.id==old.id || it.name.equals(old.name,true)}){"原空间名已被占用，请先改名"}
                    repo.saveSpace(old);restored.add(old);spaces.add(old)
                }
                val existing=repo.loadArticles().associateBy {it.id}
                for(e in receipt){
                    val id=e.item.drop(2)
                    if(e.item.startsWith("x:") || only.isNotEmpty() && e.item!="a:"+only)continue
                    if(e.item.startsWith("s:")){
                        if(e.snapshot.isNotBlank()){
                            val old=agentJson.decodeFromString<Space>(e.snapshot)
                            if(old.stamp()!=e.afterHash){
                                if(spaces.find {it.id==id}?.stamp()==e.afterHash && spaces.none {it.id!=id && it.name==old.name}){
                                    repo.saveSpace(old);restored.add(old)
                                }else skipped++
                            }
                        }
                        continue
                    }
                    if(recorded("undo:"+op+":"+id))continue
                    val a=existing[id]
                    if(a==null || a.stamp()!=e.afterHash || !(before.contains(a) || bin.contains(a)) || id in used && a.trashedAt==null){skipped++;continue}
                    val prior=if(e.snapshot.isEmpty())a.copy(trashedAt=System.currentTimeMillis()) else agentJson.decodeFromString<Article>(e.snapshot)
                    if(spaces.none {it.id==prior.spaceId}){skipped++;continue}
                    repo.saveArticle(prior)
                    changed.add(prior)
                }
                check(before===state.articles.value && bin===state.trash.value)
                dao.appendAgent(AgentEntry(if(only.isEmpty())"undo:"+op else marker,"done","","",System.currentTimeMillis()))
            }
            val actual=repo.loadArticles().associateBy {it.id}
            check(changed.all {actual[it.id]==it})
        }
        if(restored.isNotEmpty()){state.spaceBook.load(state.spaceBook.all().filterNot {a->restored.any {it.id==a.id}}+restored);refresh()}
        state.articles.value=changed.filter {it.trashedAt==null}+state.articles.value.filterNot {a->changed.any {it.id==a.id}}
        state.trash.value=changed.filter {it.trashedAt!=null}+state.trash.value.filterNot {a->changed.any {it.id==a.id}}
        "已撤销 "+changed.size+" 篇，保留 $skipped 个冲突或已学项目。新建空间保留。"
    }
}
