package app.yejian.english.domain.suggestion

/** 加练建议：小结集中展示理由/题量/耗时/新增长期卡数；未确认不请求、不入队、不建卡。 */
data class PracticeSuggestion(val id: String, val reason: String, val questionCount: Int, val estMinutes: Int, val newLongTermCards: Int,
                              /** 确认后要生成的练习类型（PARAPHRASE/ERROR_RETRY/READING 的 name）与文章；为空时由 AppState 按 id 前缀推断。 */
                              val kind: String? = null, val articleId: String? = null)

class SuggestionGate(private val onConfirmed: (PracticeSuggestion) -> Unit) {
    private val pending = LinkedHashMap<String, PracticeSuggestion>()
    private val confirmed = HashSet<String>()
    var executions = 0; private set
    fun offer(s: PracticeSuggestion) { if (s.id !in confirmed) pending[s.id] = s }
    fun summary(): List<PracticeSuggestion> = pending.values.toList()
    /** 重复点击幂等。 */
    fun confirm(id: String): Boolean {
        if (id in confirmed) return false
        val s = pending.remove(id) ?: return false
        confirmed += id; executions++; onConfirmed(s); return true
    }
    fun dismiss(id: String) { pending.remove(id) }
    /** 全量重置（恢复后重载，中18）。 */
    fun clear() { pending.clear(); confirmed.clear() }
}
