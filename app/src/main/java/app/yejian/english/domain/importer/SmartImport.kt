package app.yejian.english.domain.importer

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import app.yejian.english.domain.article.*
import java.util.UUID

@Serializable data class SourceInfo(
    val batch:String="", val group:String="", val topic:String="", val difficulty:Int=3,
    val pages:List<String> = emptyList(), val attachments:Map<String,String> = emptyMap(),
    val order:Int=0, val original:String="", val links:List<String> = emptyList(),
    val savedSpace:String="",val savedTitle:String="",val savedGroup:String="",val repairedVersion:Int=0,val groupId:String="",val sourceRefs:List<String> = emptyList()
)
@Serializable data class SmartPage(
    val file:String,val name:String,val number:Int,val text:String="",val scan:Boolean=false,
    val image:Boolean=false,val result:String?=null,val error:String="",val exclude:Boolean=false,
    val rotation:Int=0,val crop:Int=0,val articleId:String="",val stamp:Long=0,
    val warning:String="",val selected:Boolean=scan,val beforeEdit:String?=null
) {
    val id get()="$file-$number"
    val source get()="$name · 第 $number 页"
    val raw get()=if(selected) result.orEmpty() else text
    val pending get()=!exclude && selected && result.isNullOrBlank()
}
@Serializable data class Part(val id:String,val page:String,val text:String,val kind:String="正文",val original:String=text,val blankBefore:Boolean=false,val boundary:String="自动")
@Serializable data class Outline(
    val title:String,val space:String,val group:String,val parts:List<Part>,
    val topic:String="",val grade:Int=3,val issues:List<String> = emptyList(),val include:Boolean=true,
    val existing:String="",val duplicate:String="",val action:String="跳过",val similar:String="",val abstractText:String="",val repair:Boolean=false
) {
    fun paragraphs()=ReadingFlow.build(parts,existing.isNotBlank())
    fun ready()=include && (duplicate.isEmpty() || action!="跳过")
    fun info(batch:String,n:Int)=SourceInfo(batch,group.trim(),topic,grade,parts.map {it.page}.distinct(),
        parts.filter { it.kind!="正文" }.groupBy { it.kind }.mapValues { e->e.value.joinToString("\n"){ it.text } } + (if(abstractText.isBlank())emptyMap() else mapOf("AI 摘要" to abstractText)),n,
        parts.joinToString("\n"){it.original})
}
@Serializable data class ImportPrefs(
    val mode:String="智能整理",val prompt:String="",val space:String="",val cloud:Boolean=false,
    val slots:Int=3,val retries:Int=1,val budget:Int=0,val pagePrice:String="",val aiPrice:String="",
    val model:String="",val classify:String="",val correct:String="",val difficulty:String="",
    val joinPhotos:Boolean=true,val templates:Map<String,String> = emptyMap(),val costLimit:String="",
    val analyzeSlots:Int=2,val classifySlots:Int=3,val global:Int=4,val notifyDone:Boolean=false,val summary:String=""
)
@Serializable data class SmartDraft(
    val id:String=UUID.randomUUID().toString(),val pages:List<SmartPage> = emptyList(),
    val rows:List<Outline> = emptyList(),val prefs:ImportPrefs=ImportPrefs(),
    val calls:Int=0,val cost:Double=0.0,val cache:Map<String,String> = emptyMap(),
    val message:String="",val saved:Boolean=false,val warnings:List<String> = emptyList()
)
data class Chunk(val file:String,val name:String,val articleId:String,val parts:List<Part>)
data class Mark(val at:Int,val kind:String,val title:String="",val group:String="",val space:String="",val topic:String="",val grade:Int=0,val boundary:String="自动")
object SmartRules {
    val types=listOf("正文","标题","原文翻译","题目","答案","解析","注释","插图","目录与页眉","重叠内容","待检查")
    val modes=listOf("智能整理","原书结构","按主题","按难度","每份文件","自定义","仅提取文字")
    val presets=mapOf("四六级真题" to "按年份和套卷分组，按 Passage 分篇，关联原题与原解析。","考研英语" to "按年份和题型分组，区分 Text 和题解。",
        "英语教材" to "按单元分组，每课独立成篇。","英文小说" to "按章节分篇，合并跨页段落。","双语阅读" to "英文为正文，中文放入原文翻译。","杂乱截图" to "判断连续截图的边界，识别重复内容和疑似缺页。")
    private val section=Regex("""^(unit|test|part|section)\s+[\w一二三四五六七八九十]+(?:\s.*|[.:：].*)?$""",RegexOption.IGNORE_CASE)
    private val heading=Regex("""^(#{1,3}\s+|(?:passage|lesson|chapter|article|text|reading)\s+(?:[0-9ivxlcdm]+|one|two|three|four|five|six|seven|eight|nine|ten)\b|第[一二三四五六七八九十百\d]+[章节课篇])""",RegexOption.IGNORE_CASE)
    private fun clean(t:String)=t.lowercase().replace(Regex("""\s+""")," ").trim()
    fun fingerprint(t:String)=Hashing.sha256(clean(t))
    private fun parts(p:SmartPage):List<Part> {
        fun split(t:String)=t.lines().map {it.trim()}.filter {it.isNotEmpty()}.flatMap {it.chunked(2500)}
        val prior=p.beforeEdit?.let {split(it)}
        val blanks=mutableSetOf<Int>()
        val lines=mutableListOf<String>()
        var gap=false
        for(line in p.raw.lines()){
            if(line.isBlank()){gap=true;continue}
            if(gap)blanks.add(lines.size)
            gap=false
            lines.addAll(line.trim().chunked(2500))
        }
        return lines.mapIndexed { i,t->
            val original=when {
                prior==null->t
                i==lines.lastIndex->prior.drop(i).joinToString("\n")
                else->prior.getOrNull(i).orEmpty()
            }
            Part(p.id+"-"+i,p.source,t,original=original,blankBefore=i in blanks)
        }
    }
    fun chunks(d:SmartDraft):List<Chunk>{
        val out=mutableListOf<Chunk>()
        var prev:SmartPage?=null
        var source=""
        val pages=d.pages.filterNot {it.exclude}
        val edges=pages.filter { !it.image }.groupBy {it.file}.mapValues { (_,ps)->
            ps.flatMap {p->
                val lines=p.raw.trim().lines()
                if(lines.size<3) emptyList() else listOf(lines.first().trim(),lines.last().trim()).distinct()
            }.filter { it.length in 3..80 && !heading.containsMatchIn(it) && !section.matches(it) }
                .groupingBy {it}.eachCount().filterValues {it>=3 && it*2>=ps.size}.keys
        }
        for(p in pages){
            val join=d.prefs.joinPhotos && p.image && prev?.image==true && d.prefs.mode!="每份文件"
            if(!join) source=p.file
            var blocks=parts(p)
            val repeated=edges[p.file].orEmpty()
            if(repeated.isNotEmpty())blocks=blocks.mapIndexed {i,b->
                if((i==0 || i==blocks.lastIndex) && b.text in repeated)b.copy(kind="目录与页眉") else b
            }
            if(join && prev!=null){
                val earlier=parts(prev)
                val n=(minOf(earlier.size,blocks.size,50) downTo 1).firstOrNull { k->
                    val a=earlier.takeLast(k).joinToString(" "){it.text}
                    a.length>=32 && clean(a)==clean(blocks.take(k).joinToString(" "){it.text})
                } ?: 0
                blocks=blocks.mapIndexed { i,b->if(i<n)b.copy(kind="重叠内容") else b }
            }
            var buffer=mutableListOf<Part>()
            var len=0
            fun flush(){ if(buffer.isNotEmpty())out.add(Chunk(source,p.name,p.articleId,buffer));buffer=mutableListOf();len=0 }
            for(b in blocks){
                if(buffer.size>=65 || len+b.text.length>6000)flush()
                buffer.add(b);len+=b.text.length
            }
            flush()
            prev=p
        }
        return out
    }
    fun local(c:Chunk):List<Mark>{
        val m=mutableListOf<Mark>()
        var questions=false
        val longRead=c.parts.any {it.text.startsWith("E)") || it.text.startsWith("E）")} ||
            c.parts.count {ReadingFlow.numbered(it.text) && it.text.length>=50}>=2
        for((i,b) in c.parts.withIndex()){
            val t=b.text
            val role=when {
                b.kind!="正文" -> b.kind
                section.matches(t) -> "目录与页眉"
                t.length<130 && heading.containsMatchIn(t) -> "标题"
                Regex("""^(?:answer key|answers?\b|参考答案|答案)""",RegexOption.IGNORE_CASE).containsMatchIn(t) -> "答案"
                Regex("""^(?:解析|详解|explanation\b)""",RegexOption.IGNORE_CASE).containsMatchIn(t) -> "解析"
                ReadingFlow.numbered(t) && (!questions || longRead && t.length>=50) -> "正文"
                Regex("""^(?:questions?\b|阅读题|练习题|\d+[.)]\s+.*\?|[A-D][.)]\s+)""",RegexOption.IGNORE_CASE).containsMatchIn(t) -> "题目"
                t.startsWith("译文") || t.startsWith("翻译") || t.count { it in '\u4e00'..'\u9fff' }>t.length/2 -> "原文翻译"
                Regex("""^(?:page\s*)?\d{1,4}$""",RegexOption.IGNORE_CASE).matches(t) -> "目录与页眉"
                t.startsWith("![") -> "插图"
                t.startsWith("注释") -> "注释"
                else -> "正文"
            }
            if(role=="题目")questions=true
            if(role=="标题" || section.matches(t))questions=false
            m.add(Mark(i,role,if(role=="标题")t.trimStart('#',' ') else "",if(section.matches(t)) t else ""))
        }
        return m
    }
    class InvalidModelOutputException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

    private val fencedJsonBlock = Regex("""```(?:json)?\s*([\s\S]*?)\s*```""", RegexOption.IGNORE_CASE)

    fun jsonObject(text: String): JsonObject {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) throw InvalidModelOutputException("模型返回内容为空，未包含 JSON 对象")
        runCatching { Json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()?.let { return it }
        for (match in fencedJsonBlock.findAll(trimmed)) {
            val inner = match.groupValues[1].trim()
            runCatching { Json.parseToJsonElement(inner) as? JsonObject }.getOrNull()?.let { return it }
        }
        val candidates = mutableListOf<String>()
        var i = 0
        while (i < trimmed.length) {
            if (trimmed[i] == '{') {
                var depth = 0
                var inString = false
                var escaped = false
                var end = -1
                var j = i
                while (j < trimmed.length) {
                    val ch = trimmed[j]
                    if (inString) {
                        if (escaped) escaped = false
                        else if (ch == '\\') escaped = true
                        else if (ch == '"') inString = false
                    } else {
                        when (ch) {
                            '"' -> inString = true
                            '{' -> depth++
                            '}' -> {
                                depth--
                                if (depth == 0) { end = j; break }
                            }
                        }
                    }
                    j++
                }
                if (end > i) {
                    candidates.add(trimmed.substring(i, end + 1))
                    i = end + 1
                    continue
                }
            }
            i++
        }
        for (candidate in candidates) {
            runCatching { Json.parseToJsonElement(candidate) as? JsonObject }.getOrNull()?.let { return it }
        }
        throw InvalidModelOutputException("模型未返回有效的 JSON 对象")
    }
    fun parseMarks(c:Chunk,text:String):List<Mark>{
        val rows=jsonObject(text).getValue("blocks").jsonArray.map { item->
            val a=item.jsonArray
            fun field(i:Int)=a.getOrNull(i)?.jsonPrimitive?.contentOrNull.orEmpty().trim().take(120)
            Mark(field(0).toInt(),field(1),field(2),field(3),field(4),field(5),field(6).toIntOrNull() ?: 0,field(7).takeIf {it in listOf("续行","分段")} ?: "自动")
        }
        require(rows.map { it.at }==c.parts.indices.toList() && rows.all {it.kind in types && it.grade in 0..5})
        return rows
    }
    fun grade(t:String):Int {
        val words=Regex("[A-Za-z]+").findAll(t).map { it.value.length }.toList()
        if(words.isEmpty())return 1
        val sentences=t.count { it in ".?!" }.coerceAtLeast(1)
        return (1+(words.average()-3.5).toInt()+(words.size/sentences/12)).coerceIn(1,5)
    }
    fun assemble(d:SmartDraft,chunks:List<Chunk>,decisions:List<List<Mark>>):List<Outline>{
        require(chunks.size==decisions.size)
        val out=mutableListOf<Outline>()
        var group="";var space="";var topic="";var title="";var rank=0;var prev=""
        var current=mutableListOf<Part>()
        var file="";var existing=""
        val pref=d.prefs
        fun flush(){
            if(current.isEmpty()) return
            val body=current.filter { it.kind=="正文" }.joinToString(" "){it.text}
            val issue=mutableListOf<String>()
            if(body.isBlank())issue+="未找到正文，需指定正文或忽略"
            if(body.isNotEmpty() && PageQuality.score(body)<.70)issue+="疑似乱码"
            if(body.isNotEmpty() && body.last() !in ".!?。！？’”\"")issue+="结尾可能不完整"
            if(current.any {it.kind=="待检查" || it.kind=="重叠内容"})issue+="存在疑似重叠或未归类内容"
            if(current.any {it.kind=="题目"} && current.none {it.kind=="答案"})issue+="未匹配参考答案"
            if(current.none {it.kind=="题目"} && current.any {it.kind=="答案"})issue+="答案缺少对应题目"
            if(current.any {it.kind=="目录与页眉" && !section.matches(it.text)})issue+="已分离页眉或页码，请确认"
            val pageIds=current.map {it.id.substringBeforeLast('-')}.distinct()
            if(pageIds.zipWithNext().any { (a,b)->a.substringBeforeLast('-')==b.substringBeforeLast('-') &&
                b.substringAfterLast('-').toInt()!=a.substringAfterLast('-').toInt()+1 })issue+="页码不连续，请检查缺页或顺序"
            val restored=ReadingFlow.build(current,existing.isNotEmpty())
            issue.addAll(ReadingFlow.warnings(restored))
            val level=rank.takeIf {it in 1..5} ?: grade(body)
            val category=topic.ifBlank { when {
                Regex("technology|science|computer|robot",RegexOption.IGNORE_CASE).containsMatchIn(body)->"科技"
                Regex("education|teacher|school",RegexOption.IGNORE_CASE).containsMatchIn(body)->"教育"
                Regex("climate|environment|pollution",RegexOption.IGNORE_CASE).containsMatchIn(body)->"环境"
                else->"综合阅读"
            }}
            val dest=pref.space.ifBlank { when(pref.mode){
                "按主题"->category
                "按难度"->"Lv.$level 阅读"
                "每份文件","原书结构"->file
                else->space.ifBlank { if(file.isBlank())"英语阅读" else file }
            } }
            val source="$file $title $space $group"
            val exam=Regex("([四六])级").find(source)?.groupValues?.get(1)
            val standard=exam!=null && pref.mode=="智能整理" && existing.isEmpty()
            val date=Regex("""20\d{2}年\s*\d{1,2}月""").find(source)?.value
            val longRead=source.contains("长篇阅读") || source.contains("信息匹配")
            val folder=if(standard && pref.space.isBlank())"大学英语"+exam+"级" else dest
            val tag=if(standard && longRead)listOfNotNull(date,"长篇阅读").joinToString(" · ") else group
            val base=title.ifBlank { file.ifBlank { "未命名文章" } }
            val name=if(standard && longRead && (title.isBlank() || base.endsWith("长篇阅读") || base.endsWith("信息匹配")))
                category.takeUnless {it=="综合阅读"} ?: restored.firstOrNull()?.removePrefix("A)")?.trim()?.take(55).orEmpty().ifBlank {base} else base
            out+=Outline(name.take(160),folder.take(20),tag.take(60),current,category,level,issue,existing=existing)
            current=mutableListOf();title="";topic="";rank=0
        }
        for((i,c) in chunks.withIndex()){
            if(c.file!=prev){
                flush();group="";space="";prev=c.file;file=c.name.substringBeforeLast('.');existing=c.articleId
            }
            val marks=decisions[i]
            require(marks.map { it.at }==c.parts.indices.toList())
            for(m in marks){
                val b=c.parts[m.at]
                if(pref.mode=="仅提取文字"){current.add(b.copy(kind="正文"));continue}
                val begins=m.title.isNotBlank() || m.kind=="标题" || m.group.isNotBlank() && m.group!=group
                if(begins && existing.isBlank() && current.any { it.kind=="正文" })flush()
                if(m.group.isNotBlank())group=m.group
                if(m.space.isNotBlank())space=m.space
                if(m.title.isNotBlank())title=m.title
                if(m.topic.isNotBlank())topic=m.topic
                if(m.grade>0)rank=m.grade
                current.add(b.copy(boundary=if(existing.isNotBlank())"自动" else m.boundary,kind=if(existing.isNotBlank())"正文" else if(b.kind=="重叠内容") b.kind else m.kind))
            }
        }
        flush()
        require(out.flatMap {it.parts}.map {it.id}==chunks.flatMap {it.parts}.map {it.id})
        return out
    }
    fun verify(d:SmartDraft){
        val expected=chunks(d).flatMap {it.parts}.associateBy {it.id}
        val actual=d.rows.flatMap {it.parts}
        require(expected.isNotEmpty() && expected.size==actual.size && expected.keys==actual.map {it.id}.toSet() &&
            actual.all {it.kind in types && expected[it.id]?.original==it.original}){"存在重复、丢失或过期段落，请重新整理"}
    }
    fun revisions(rows:List<Outline>,json:String):List<Outline>{
        var next=1
        val out=jsonObject(json).getValue("groups").jsonArray.map {element->
            val obj=element.jsonObject
            val ids=obj.getValue("ids").jsonArray.map {it.jsonPrimitive.int}
            require(ids.isNotEmpty() && ids.all {it==next++ && it<=rows.size})
            val items=ids.map {rows[it-1]}
            val x=items.first()
            require(items.size==1 || items.all {it.existing.isEmpty() && it.include && it.duplicate.isBlank()})
            fun get(key:String,max:Int,default:String)=obj[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf {it.isNotBlank()}?.also {require(it.length<=max)} ?: default
            x.copy(title=if(x.existing.isEmpty())get("title",160,x.title) else x.title,
                space=get("space",20,x.space),group=get("group",60,x.group),
                abstractText=if(items.size>1)"" else x.abstractText,parts=items.flatMap {it.parts},issues=items.flatMap {it.issues}.distinct())
        }
        require(next==rows.size+1)
        return out
    }
    fun match(items:List<Outline>,library:List<Article>):List<Outline>{
        val known=mutableMapOf<String,String>()
        val index=mutableMapOf<String,Pair<String,Set<String>>>()
        fun words(t:String)=clean(t).split(' ').take(500).toSet()
        fun add(t:String,id:String){
            known[fingerprint(t)]=id
            if(t.length>80)index[clean(t).take(40)]=id to words(t)
        }
        library.filterNot {it.isDemo}.forEach {add(it.current.fullText,it.id)}
        return items.mapIndexed { i,x->
            if(x.existing.isNotBlank() || !x.include) return@mapIndexed x.copy(duplicate="",similar="")
            val t=x.paragraphs().joinToString(" ")
            val key=known[fingerprint(t)].orEmpty()
            val near=index[clean(t).take(40)]?.takeIf { key.isEmpty() && it.second.intersect(words(t)).size>=it.second.size*.85 }?.first.orEmpty()
            if(key.isEmpty() && t.isNotBlank())add(t,"@"+(i+1))
            x.copy(duplicate=key,similar=near,action=if(x.duplicate==key)x.action else "跳过")
        }
    }
}
