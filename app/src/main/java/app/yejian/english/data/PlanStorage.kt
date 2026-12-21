package app.yejian.english.data

import app.yejian.english.data.db.KvEntity

// Room's cursor reads one entire value at a time. Keep backup files in the old, joined format.
internal object PlanStorage {
    private const val part="plan-chunk:"
    private const val marker="parts:"
    private const val size=384*1024
    fun prefix(key:String)=part+key+":"
    fun split(key:String,value:String):List<KvEntity> {
        if(!key.startsWith("game:plan:") || value.length<=size) return listOf(KvEntity(key,value))
        val chunks=value.chunked(size)
        return listOf(KvEntity(key,marker+chunks.size))+chunks.mapIndexed { i,s->KvEntity(prefix(key)+i,s) }
    }
    fun join(rows:List<KvEntity>):Map<String,String> {
        val map=rows.associate { it.k to it.v }.toMutableMap()
        rows.forEach { row->
            if(row.k.startsWith("game:plan:") && row.v.startsWith(marker)){
                val n=row.v.removePrefix(marker).toInt()
                require(n in 1..rows.size)
                map[row.k]=buildString { repeat(n){ append(requireNotNull(map.remove(prefix(row.k)+it))) } }
            }
        }
        return map
    }
}
