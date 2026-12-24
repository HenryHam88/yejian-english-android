package app.yejian.english.domain.importer

import app.yejian.english.domain.article.*

/** Keep every source block. Decisions here only change the join between adjacent body lines. */
object ReadingFlow {
    private val label=Regex("""^[A-Z][)）]\s*""")
    private val item=Regex("""^(?:[A-Z][)）.]|\d+[.)]|[-•])\s+""")
    private val abbreviation=Regex("""(?i)(?:\b(?:mr|mrs|dr|ms|prof|no|fig|e\.g|i\.e)|\b(?:[a-z]\.)+[a-z])\.$""")
    private val corrupt=Regex("""[a-zA-Z]{4,}\d{2,}\b|\uFFFD|[\uE000-\uF8FF]""")
    private val dangling=Regex("""(?i)\b(?:of|the|a|to|and|or|at|for|in|with|from|by|that|but)$""")
    private val compound=Regex("""(?i)\b(?:well|long|short|high|low|self|post|pre|non|full|part|real|twenty|thirty|first|second|half|so|up|two|three|state|English|co)-$""")
    private fun terminal(t:String)=t.trimEnd('"','\'','”','’',')',']').lastOrNull() in listOf('.','?','!','。','？','！') && !abbreviation.containsMatchIn(t.takeLast(30))
    fun numbered(t:String)=label.containsMatchIn(t)
    fun build(parts:List<Part>,old:Boolean=false):List<String>{
        val out=mutableListOf<String>()
        val line=StringBuilder()
        var hard=false
        var lettered=false
        fun flush(){if(line.isNotEmpty()){out.add(line.toString());line.clear()}}
        for(p in parts){
            if(p.kind!="正文" || p.text.isBlank()){
                if(p.kind in listOf("标题","题目","答案","解析"))hard=true
                continue
            }
            val t=p.text.trim()
            val tail=line.takeLast(64).toString()
            val end=terminal(tail)
            val newLine=when {
                line.isEmpty() || hard || p.boundary=="分段"->true
                p.boundary=="接上段"->false
                numbered(t) || item.containsMatchIn(t)->true
                p.blankBefore && !old && (end || !lettered && t.first().isUpperCase() && !dangling.containsMatchIn(tail))->true
                p.boundary=="续行"->false
                !end->false
                old && !lettered->true
                lettered->false
                else->true
            }
            if(newLine){flush();lettered=numbered(t)}
            if(line.isNotEmpty()){
                when {
                    old->line.append(' ')
                    line.last()=='\u00ad'->line.deleteCharAt(line.lastIndex)
                    line.last()=='-' && t.first().isLowerCase()->{
                        if(!old && !compound.containsMatchIn(tail) && tail.dropLast(1).lastOrNull()?.isLetter()==true)line.deleteCharAt(line.lastIndex)
                    }
                    t.first() in ",.;:!?，。！？)]" || line.last() in "([" -> Unit
                    else->line.append(' ')
                }
            }
            line.append(t)
            hard=false
        }
        flush()
        return out
    }
    private val noise=Regex("""\b([a-zA-Z]{5,})([0-9]{2,})\b""")
    fun suspect(t:String)=noise.find(t)
    fun warnings(lines:List<String>)=buildList {
        if(lines.any {corrupt.containsMatchIn(it)})add("有单词混入数字或异常字符，请对照原文")
        if(lines.dropLast(1).any {dangling.containsMatchIn(it.takeLast(20)) || it.endsWith(",")})add("有段落可能在句中断开")
        if(lines.any {it.count {c->c=='"'}%2!=0 || it.count {c->c=='('}+ (if(numbered(it) && it.getOrNull(1)==')')1 else 0)!=it.count {c->c==')'}})add("引号或括号可能不完整")
    }

    /** Only whitespace can change in a repair. Map each old word into its new sentence. */
    fun repaired(a:Article,lines:List<String>):Article{
        val prior=a.current
        if(prior.paragraphs.map {p->p.segments.joinToString(" "){it.text}}==lines)return a
        val next=ArticleFactory.create(a.id,a.title,lines,false,a.createdAt,a.spaceId).current
        val token=Regex("""\S+""")
        fun words(v:ArticleVersion)=v.segments.asSequence().flatMap {s->token.findAll(s.text).map {s.id to it}}
        val dst=words(next).iterator()
        val links=words(prior).map { (id,word)->
            require(dst.hasNext()){"修复会漏字，已保留原文"}
            val (target,new)=dst.next()
            require(word.value==new.value){"修复会改变原词，已保留原文"}
            Lineage(id,target,new.range.first-word.range.first,word.range.first,word.range.last+1)
        }.toList()
        require(!dst.hasNext()){"内容不一致，已取消修复"}
        return a.copy(versions=a.versions+next.copy(versionNo=prior.versionNo+1,lineage=links))
    }
}
