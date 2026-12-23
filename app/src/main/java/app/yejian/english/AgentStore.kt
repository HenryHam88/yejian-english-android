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
    val cloud:Boolean=true,val limit:Int=20,val until:Long=0
)
@Serializable internal data class Proposal(
    val key:String=fresh(),val title:String,val paragraphs:List<String>,val group:String="",
    val topic:String="",val level:Int=3,val sources:List<String> = emptyList(),
    val original:String="",val extras:Map<String,String> = emptyMap(),val issues:List<String> = emptyList(),
    val existing:String="",val version:String="",val include:Boolean=true,val locked:Boolean=false,
    val duplicate:Boolean=false,val verified:Boolean=false,val refs:List<String> = emptyList()
)
@Serializable internal data class ChangeSet(
    val id:String=fresh(),val grant:Grant,val spaceVersion:String,val newSpace:String="",val renameTo:String="",
    val rows:List<Proposal>,val revision:Int=1
){
    val chosen get()=rows.filter {it.include}
    fun checkAccess(active:Grant,automatic:Boolean){
        require(active==grant && grant.mode in setOf("确认","自定义","限自动")){"权限已改变，请重新核对"}
        require(grant.until==0L || grant.until>System.currentTimeMillis()){"授权已到期"}
        require(grant.limit in 1..100 && chosen.map {it.key}.distinct().size==chosen.size){"重复或不合法的计划"}
        require(chosen.size<=grant.limit && (chosen.isNotEmpty() || renameTo.isNotBlank() || newSpace.isNotBlank())){"请核对篇数和授权上限"}
        require(newSpace.isBlank() || grant.create && grant.destination.isEmpty()){"未授权新建空间"}
        require(renameTo.isBlank() || grant.rename && newSpace.isBlank()){"未授权空间改名"}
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
            val actual=if(e.item.startsWith("s:"))rooms[key]?.stamp() else byId[key]?.stamp()
            check(actual==e.afterHash){"已提交，有对象已变化，请打开书架核查，勿重复保存"}
        }
        return entries.filter {it.item.startsWith("a:")}.map {it.item.drop(2)}
    }
    suspend fun target(op:String)=dao.receipt(op).single {it.item.startsWith("s:")}.item.drop(2)
    suspend fun recorded(op:String)=dao.receipt(op).isNotEmpty()
    suspend fun commit(plan:ChangeSet,active:()->Grant,auto:Boolean=false):List<String> = lock.withLock {
        check(!state.restoring.value)
        plan.checkAccess(active(),auto)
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
                val oldRoom=all.find {it.id==plan.grant.destination}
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
                    val base=old ?: ArticleFactory.create(fresh(),row.title,row.paragraphs,false,now-i,target.id)
                    val article=base.copy(spaceId=target.id,title=row.title.trim(),sourceInfo=info.copy(group=group,groupId=gid,topic=row.topic,difficulty=row.level))
                    require(article.current.segments.isNotEmpty() && agentJson.encodeToString(article).toByteArray().size<1500000){"正文为空或过长，请分篇"}
                    repo.saveArticle(article)
                    dao.appendAgent(AgentEntry(plan.id,"a:"+article.id,old?.let {agentJson.encodeToString(it)}.orEmpty(),article.stamp(),now))
                    written.add(article)
                }
                plan.checkAccess(active(),auto)
                check(snapshot===state.articles.value && prior===state.spaces.value && !state.restoring.value){"书架发生变化，请重新确认"}
            }
            verify(plan.id)
        }
        room?.let {r->state.spaceBook.load(state.spaceBook.all().filterNot {it.id==r.id}+r);refresh()}
        if(written.isNotEmpty())state.articles.value=written+state.articles.value.filterNot {it.id in ids}
        ids
    }

    suspend fun undo(op:String):String=lock.withLock {
        check(!state.restoring.value)
        val used=state.events.all().mapNotNull {it.articleId}.toSet()+state.book.cards.values.flatMap {c->c.occurrences.map {it.articleId}}+
            state.drafts.drafts.keys.map {it.articleId}+state.readProgress.value.keys
        val before=state.articles.value
        val changed=mutableListOf<Article>()
        var restored:Space?=null
        var skipped=0
        withContext(Dispatchers.IO+NonCancellable){
            db.withTransaction {
                require(!recorded("undo:"+op)){"已经撤销"}
                val receipt=dao.receipt(op)
                require(receipt.isNotEmpty()){"回执失效"}
                val spaces=repo.loadSpaces()
                val existing=repo.loadArticles().associateBy {it.id}
                for(e in receipt){
                    val id=e.item.drop(2)
                    if(e.item.startsWith("s:")){
                        if(e.snapshot.isNotBlank()){
                            val old=agentJson.decodeFromString<Space>(e.snapshot)
                            if(old.stamp()!=e.afterHash){
                                if(spaces.find {it.id==id}?.stamp()==e.afterHash && spaces.none {it.id!=id && it.name==old.name}){
                                    repo.saveSpace(old);restored=old
                                }else skipped++
                            }
                        }
                        continue
                    }
                    val a=existing[id]
                    if(a==null || a.stamp()!=e.afterHash || !before.contains(a) || id in used){skipped++;continue}
                    val prior=if(e.snapshot.isEmpty())a.copy(trashedAt=System.currentTimeMillis()) else agentJson.decodeFromString<Article>(e.snapshot)
                    if(spaces.none {it.id==prior.spaceId}){skipped++;continue}
                    repo.saveArticle(prior)
                    changed.add(prior)
                }
                check(before===state.articles.value)
                dao.appendAgent(AgentEntry("undo:"+op,"done","","",System.currentTimeMillis()))
            }
            val actual=repo.loadArticles().associateBy {it.id}
            check(changed.all {actual[it.id]==it})
        }
        restored?.let {r->state.spaceBook.load(state.spaceBook.all().map {if(it.id==r.id)r else it});refresh()}
        state.articles.value=changed.filter {it.trashedAt==null}+state.articles.value.filterNot {a->changed.any {it.id==a.id}}
        state.trash.value=changed.filter {it.trashedAt!=null}+state.trash.value
        "已撤销 "+changed.size+" 篇，保留 $skipped 个冲突或已学项目。新建空间保留。"
    }
}
