package app.yejian.english.domain.translation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 草稿快照：用于退出/进程重启后恢复两种粒度的稿件与完成范围。 */
@Serializable
data class DraftSnapshot(val drafts: List<Pair<DraftKey, String>>, val completed: List<DraftKey>, val pending: List<DraftKey> = emptyList())

object DraftPersistence {
    private val json = Json
    fun encode(s: DraftStore, pending: Set<DraftKey> = emptySet()) = json.encodeToString(DraftSnapshot.serializer(), DraftSnapshot(s.drafts.toList(), s.completed.toList(), pending.toList()))
    fun decode(text: String): Pair<DraftStore, Set<DraftKey>> {
        val snap = json.decodeFromString(DraftSnapshot.serializer(), text)
        val st = DraftStore(); snap.drafts.forEach { st.save(it.first, it.second) }; snap.completed.forEach { st.markDone(it) }
        return st to snap.pending.toSet()
    }
}

/** 批改提交：失败不计错、不自动静默补发；恢复网络后由用户手动继续。 */
class SubmissionTracker {
    val awaitingManualRetry = LinkedHashSet<DraftKey>()
    var errorsCounted = 0; private set
    suspend fun submit(k: DraftKey, call: suspend () -> ValidatedCritique): ValidatedCritique? =
        try { val r = call(); awaitingManualRetry.remove(k); errorsCounted += r.issues.count { i -> i.verdict == Verdict.SUBSTANTIVE_ERROR }; r }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } // 取消不吞、不记待重试
        catch (e: Exception) { awaitingManualRetry += k; null }
}
