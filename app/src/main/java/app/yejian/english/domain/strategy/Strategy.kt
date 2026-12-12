package app.yejian.english.domain.strategy

/** C+D 学习策略继承链：本次手动 → 锁定词项 → 文章/词库 → 全局默认。 */
enum class StrategySource(val zh: String) { SESSION("本次手动"), ITEM_LOCK("锁定词项"), ARTICLE("文章/词库"), GLOBAL("全局默认") }

data class StrategyLayer(val newPerDay: Int? = null, val retention: Double? = null, val modes: Set<String>? = null)
data class Resolved<T>(val value: T, val source: StrategySource)
data class ResolvedStrategy(val newPerDay: Resolved<Int>, val retention: Resolved<Double>, val modes: Resolved<Set<String>>)

data class StrategyChange(val source: StrategySource, val before: StrategyLayer?, val after: StrategyLayer?, val at: Long)

class StrategyResolver(private val global: StrategyLayer = StrategyLayer(20, 0.9, setOf("RECOGNIZE"))) {
    private val layers = HashMap<StrategySource, StrategyLayer>()
    val history = mutableListOf<StrategyChange>()

    fun set(source: StrategySource, layer: StrategyLayer, now: Long) {
        require(source != StrategySource.GLOBAL)
        history += StrategyChange(source, layers[source], layer, now); layers[source] = layer
    }
    /** 恢复继承：移除该层覆盖，但保留历史记录。 */
    fun restoreInherit(source: StrategySource, now: Long) { history += StrategyChange(source, layers[source], null, now); layers.remove(source) }

    private fun <T> pick(get: (StrategyLayer) -> T?): Resolved<T> {
        for (s in listOf(StrategySource.SESSION, StrategySource.ITEM_LOCK, StrategySource.ARTICLE)) layers[s]?.let(get)?.let { return Resolved(it, s) }
        return Resolved(get(global)!!, StrategySource.GLOBAL)
    }
    fun resolve() = ResolvedStrategy(pick { it.newPerDay }, pick { it.retention }, pick { it.modes })
}
