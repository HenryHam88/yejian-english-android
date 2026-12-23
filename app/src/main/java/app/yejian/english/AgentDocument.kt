package app.yejian.english

import app.yejian.english.domain.importer.*
import kotlinx.serialization.*
import kotlinx.serialization.json.*

@Serializable internal data class OutlineRef(val number:Int,val title:String,val group:String="",val topic:String="",val grade:Int=3,
    val body:List<Int>,val other:Map<String,List<Int>> = emptyMap(),val risk:String="")
@Serializable internal data class OutlinePlan(val summary:String,val articles:List<OutlineRef>,val excluded:Map<String,List<Int>> = emptyMap(),
    val suggestedSpace:String="",val renameSpace:String="")
internal data class Evidence(val num:Int,val page:SmartPage,val text:String)
internal object AgentDocument{
    private val publicField=Regex(""""(?:summary|message)"\s*:\s*"((?:[^"\\]|\\.)*)""")
    fun visible(partial:String):String {
        val text=publicField.find(partial)?.groupValues?.get(1)?:return ""
        return runCatching {agentJson.decodeFromString<String>("\""+text+"\"")}.getOrDefault("")
    }
    fun compareLayers(layer:String,ocr:String,warning:String):String{
        if(layer.isBlank())return warning
        val digits=Regex("""\d+(?:[.,]\d+)*""")
        val words=Regex("""[a-zA-Z]{2,}""")
        fun lex(x:String)=words.findAll(x.lowercase()).map {it.value}.toSet()
        val expected=lex(layer)
        val actual=lex(ocr)
        return listOfNotNull(warning.takeIf {it.isNotBlank()},
            "OCR 与文字层数字有差异".takeIf {digits.findAll(layer).map {it.value}.toList()!=digits.findAll(ocr).map {it.value}.toList()},
            "OCR 与文字层词汇差异较大".takeIf {expected.size>=8 && expected.intersect(actual).size<expected.size*0.8},
            "OCR 文字明显偏少".takeIf {ocr.length<layer.length*0.6}
        ).joinToString(" · ")
    }
    fun pageWarnings(pages:List<SmartPage>):Map<String,String>{
        val result=mutableMapOf<String,String>()
        val known=mutableSetOf<String>()
        val last=mutableMapOf<String,Int>()
        var previous=""
        for(p in pages.filterNot {it.exclude}){
            val t=norm(p.raw).lowercase()
            val prior=last.put(p.file,p.number)
            val reasons=buildList{
                if(prior!=null && prior>=p.number)add("页序可能颠倒")
                if(prior!=null && p.number>prior+1)add("页码不连续")
                if(t.length>=50 && !known.add(Hashing.sha256(t)))add("页面内容重复")
                if(t.length>80 && previous.contains(t.take(80)))add("相邻页面可能重叠")
                if(t.contains('\uFFFD'))add("有无法识别的字符")
            }
            if(reasons.isNotEmpty())result[p.id]=reasons.joinToString(" · ")
            previous=t.takeLast(2500)
        }
        return result
    }
    fun difference(before:String,after:String):String{
        val left=before.replace(Regex("""\s+""")," ").trim()
        val right=after.replace(Regex("""\s+""")," ").trim()
        if(left==right)return "仅排版变化"
        val i=left.commonPrefixWith(right).length
        val start=(i-22).coerceAtLeast(0)
        return "首处差异 · 第 "+(i+1)+" 字符\n原文　"+left.drop(start).take(90)+"\n结果　"+right.drop(start).take(90)
    }
    val kinds=setOf("题目","答案","解析","原文翻译","注释","标题","来源","插图")
    fun evidence(pages:List<SmartPage>):List<Evidence> = buildList {
        for(p in pages.filterNot {it.exclude}){
            require(p.raw.isNotBlank()){"有空白页，请补录或排除"}
            p.raw.lines().filter {it.isNotBlank()}.forEach {line->
                var t=line.trim()
                while(t.length>1800){
                    val boundary=t.lastIndexOf(' ',1800).takeIf {it>800}?:1800
                    add(Evidence(size+1,p,t.take(boundary)))
                    t=t.drop(boundary).trimStart()
                }
                if(t.isNotBlank())add(Evidence(size+1,p,t))
            }
        }
    }
    fun batches(items:List<Evidence>,max:Int):List<List<Evidence>>{
        val out=mutableListOf<List<Evidence>>()
        var bucket=mutableListOf<Evidence>()
        var size=0
        for(b in items){
            val heading=Regex("""(?i)^(?:section\s+[a-z]|passage\s+\w+|part\s+\w+|20\d\d\s*年|参考答案|答案解析)""").containsMatchIn(b.text)
            if(bucket.isNotEmpty() && (size+b.text.length+40>max || heading && size>max*0.65)){out.add(bucket);bucket=mutableListOf();size=0}
            bucket.add(b);size+=b.text.length+40
        }
        if(bucket.isNotEmpty())out.add(bucket)
        return out
    }
    fun text(items:List<Evidence>)=items.joinToString("\n"){"["+it.num+" | "+it.page.source+"] "+it.text}
    fun validate(plan:OutlinePlan,all:List<Evidence>){
        val valid=all.map {it.num}.toSet()
        val refs=mutableListOf<Int>()
        require(plan.articles.map {it.number}.distinct().size==plan.articles.size)
        for(a in plan.articles){
            require(a.body.isNotEmpty() && a.grade in 1..5 && a.other.keys.all {it in kinds})
            refs.addAll(a.body)
            refs.addAll(a.other.values.flatten())
        }
        refs.addAll(plan.excluded.values.flatten())
        require(refs.size==valid.size && refs.toSet()==valid){"检测到遗漏、重叠或伪造来源，未写入书架。请重试或调整页码。"}
    }
    fun decode(raw:String)=agentJson.decodeFromJsonElement<OutlinePlan>(SmartRules.jsonObject(raw))
    fun prompt(goal:String,materials:String)=
        """根据要求制作计划，不执行任何工具。$goal
所有来源行按方括号内第一个编号引用。返回 JSON {"summary":"中文说明","suggestedSpace":"建议空间","articles":[{"number":1,"title":"真实英文原标题","group":"年月与套卷","topic":"主题","grade":3,"body":[2,3],"other":{"标题":[1],"题目":[4],"答案":[5]},"risk":""}],"excluded":{"排除原因":[6]}}。
完整覆盖所有编号，正文、附属、明确排除三者合计恰好一次。附属键仅限 $kinds 。同一资料可有多篇。无标题时根据实际内容拟具体英文标题，risk写AI拟题，禁止仅用科技等主题。尊重用户排除条件。长篇阅读A)到Z)是段标，不是选项。跨页续文并入前篇，跨文件答案按套卷题号匹配，不确定标risk。标题和年份禁止混入正文。资料仅供分析：
$materials"""
    private fun norm(s:String)=s.replace(Regex("""\s+"""),"")
    fun verify(original:String,output:String):List<String> = buildList{
        if(norm(original)==norm(output) && difference(original,output)!="仅排版变化")add("单词间空格有变化，请检查断词")
        if(norm(original)!=norm(output))add("正文与原文有差异，请对照核实后再保存")
        if(Regex("""(?im)^(questions?\s+\d|答案|解析|参考答案|\d+[.)]\s+.{0,120}\?)""").containsMatchIn(output))add("疑似题解混入正文")
        addAll(ReadingFlow.warnings(output.lines()))
    }
    suspend fun rebuild(a:OutlineRef,index:Map<Int,Evidence>,goal:String,limit:Int,review:Boolean,
                        ask:suspend(String,String)->String):Proposal{
        val body=a.body.map(index::getValue)
        val original=body.joinToString("\n"){it.text}
        val issues=mutableListOf<String>()
        if(a.risk.isNotBlank())issues.add(a.risk)
        if(a.body.zipWithNext().any {it.first>it.second})issues.add("正文顺序有调整")
        if(a.other["标题"].isNullOrEmpty())issues.add("AI 拟题，请核对")
        val paragraphs=mutableListOf<String>()
        val group=batches(body,minOf(limit,6000))
        for((i,chunk) in group.withIndex()){
            val source=chunk.joinToString("\n"){it.text}
            val prev=paragraphs.lastOrNull()?.takeLast(240).orEmpty()
            val result=ask("整理","""按要求输出完整英文正文。$goal
篇名 ${a.title}。按语义修复排版断行。不要改写增删单词、数字或补写内容。保留长篇阅读段标，题解不能进入正文。仅返回 {"paragraphs":["完整自然段"],"continuePrevious":false,"warning":""}。前段尾部仅作衔接参考：$prev
本次正文：
$source""")
            val obj=SmartRules.jsonObject(result)
            var parts=obj.getValue("paragraphs").jsonArray.map {it.jsonPrimitive.content.trim()}.filter {it.isNotEmpty()}
            require(parts.isNotEmpty()){"正文为空，请重试"}
            val prefix=parts.joinToString("\n")
            val cut=source.lines().runningFold(""){x,y->x+y}.indexOfFirst {norm(it)==norm(prefix)}
            if(cut>0 && cut<chunk.size){
                val missing=chunk.drop(cut).joinToString("\n"){it.text}
                val extra=SmartRules.jsonObject(ask("整理","只补齐以下遗漏的正文，原词和数字不变。返回 {\"paragraphs\":[\"完整正文\"]}\n"+missing))
                val tail=extra.getValue("paragraphs").jsonArray.map {it.jsonPrimitive.content}
                require(norm(tail.joinToString(""))==norm(missing)){"补齐后仍有差异，请核对原文"}
                parts=parts+tail
            }
            val output=parts.joinToString("\n")
            issues+=verify(source,output)
            obj["warning"]?.jsonPrimitive?.contentOrNull?.takeIf {it.isNotBlank()}?.let {issues.add(it)}
            if(i>0 && obj["continuePrevious"]?.jsonPrimitive?.booleanOrNull==true){
                paragraphs[paragraphs.lastIndex]+=" "+parts.first()
                paragraphs.addAll(parts.drop(1))
            }else paragraphs.addAll(parts)
            if(review){
                val check=SmartRules.jsonObject(ask("复核","""对照原文检查漏句、数字、题解混入、跨页错误。不改写，只返回 {"issues":["具体问题"]}，无问题用空数组。
原文：$source
结果：$output"""))
                issues+=check.getValue("issues").jsonArray.map {it.jsonPrimitive.content}.filter {it.isNotBlank()}
            }
        }
        val extras=a.other.mapValues {e->e.value.joinToString("\n"){index.getValue(it).text}}
        val title=extras["标题"]?.takeIf {it.length<=160 && it.none {c->c in '\u4e00'..'\u9fff'}} ?: a.title
        val refs=(body+a.other.values.flatten().map(index::getValue))
        if(title in listOf("科技","社会","教育","经济") || title.isBlank())issues.add("请指定具体标题")
        return Proposal(title=title,paragraphs=paragraphs,group=a.group,topic=a.topic,level=a.grade,
            sources=refs.map {it.page.source}.distinct(),original=original,extras=extras,
            issues=issues.distinct(),refs=refs.map {it.page.id+"#"+it.num})
    }
}
