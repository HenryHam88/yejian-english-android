package app.yejian.english.domain.game

import kotlinx.serialization.Serializable

@Serializable data class WordOrigin(val name:String,val number:Int,val zh:String,val pos:String="")
data class ImportRow(val entry:PlanWord,val wrong:Int,val mastered:Boolean) {
    val key=entry.w.answer
    fun matches(text:String):Boolean = text.isEmpty() || key.contains(text,true) ||
        entry.origins.any { it.zh.contains(text,true) }
}
class ImportPool(val rows:List<ImportRow>,val raw:Int,val invalid:Int,val maxOriginal:Int) {
    val duplicates get()=raw-invalid-rows.size
    fun ordered(order:String,plan:StudyPlan?=null):List<ImportRow> {
        // Source order is deterministic. Never derive import positions from the plan's remaining words.
        val sorted=when(order){
            "由易到难"->rows.sortedBy { it.entry.grade }
            "由难到易"->rows.sortedByDescending { it.entry.grade }
            "个人难度"->rows.sortedByDescending { if(plan!=null && it.key in plan.words) plan.personal(it.key) else it.entry.grade }
            "原始序号"->rows.sortedBy { it.entry.number }
            "随机"->rows.shuffled(kotlin.random.Random(1030))
            "混合"->rows.sortedBy { it.entry.grade }.let { a->
                a.indices.map { i->a[if(i%2==0)i/2 else a.lastIndex-i/2] }
            }
            else->rows
        }
        return sorted.mapIndexed { i,r-> r.copy(entry=r.entry.copy(mergedNumber=i+1)) }
    }
}
fun mergePlanSources(parts:List<List<PlanWord>>, stats:Collection<SpellStat> = emptyList(),
                     history:List<HistoryEntry> = emptyList()):ImportPool {
    val groups=linkedMapOf<String,MutableList<PlanWord>>()
    var invalid=0
    for(part in parts) for(x in part) {
        val key=x.w.answer
        if(key.isBlank()) { invalid++; continue }
        groups.getOrPut(key){ mutableListOf() }.add(x)
    }
    val byWord=stats.groupBy { GameText.norm(it.word) }
    val historical=history.flatMap { it.wrongWords }.groupingBy { GameText.norm(it) }.eachCount()
    val rows=groups.map { (k,group)->
        val main=group.minWith(compareBy<PlanWord> { it.grade }.thenBy { it.w.zh.isBlank() })
        val sense=if(main.w.zh.isNotBlank()) main.w else group.firstOrNull { it.w.zh.isNotBlank() }?.w ?: main.w
        val origins=group.map { WordOrigin(it.source,it.number,it.w.zh,it.w.pos) }
        val entry=main.copy(w=sense.copy(word=main.w.word.trim(),isNew=true),origins=origins,grade=group.minOf { it.grade })
        val records=byWord[k].orEmpty()
        ImportRow(entry,maxOf(records.sumOf { it.wrong },historical[k] ?: 0),records.any { it.mastered })
    }
    return ImportPool(rows,parts.sumOf { it.size },invalid,parts.maxOfOrNull { it.size } ?: 0)
}

data class ImportFilter(val query:String="",val numbers:String="",val original:Boolean=false,
                        val low:Int=1,val high:Int=5,val wrong:Int=0,val unmastered:Boolean=false)
data class ImportView(val shown:List<ImportRow>,val available:List<ImportRow>,val existing:Int,val limit:Int,val valid:Boolean)
fun importView(pool:ImportPool,ordered:List<ImportRow>,plan:StudyPlan,f:ImportFilter):ImportView {
    val limit=if(f.original) pool.maxOriginal else ordered.size
    val indices=planIndices(f.numbers,limit) ?: return ImportView(emptyList(),emptyList(),0,limit,false)
    val query=f.query.trim()
    val shown=ordered.filter { r->
        val x=r.entry
        (indices.isEmpty() || if(f.original) x.origins.any { it.number in indices } else x.mergedNumber in indices) &&
            x.grade in f.low..f.high && r.wrong>=f.wrong && (!f.unmastered || !r.mastered) && r.matches(query)
    }
    val available=shown.filterNot { it.key in plan.words }
    return ImportView(shown,available,shown.size-available.size,limit,true)
}

// Already ordered; a second shuffle or mixed sort here would invalidate the preview.
fun StudyPlan.appendPreview(batch:List<PlanWord>,order:String):StudyPlan {
    val added=batch.filter { it.w.answer.isNotEmpty() && it.w.answer !in words }.distinctBy { it.w.answer }.associateBy { it.w.answer }
    if(added.isEmpty()) return this
    return copy(rules=rules.copy(order=order),words=words+added,levels=levels+added.keys.chunked(rules.size.coerceIn(3,50)))
}
