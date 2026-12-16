package app.yejian.english.ai

import java.util.concurrent.ConcurrentHashMap

/**
 * 「AI 重点」结果缓存（v1.0.17）：同一篇文章、同一个版本、同一批候选词只问一次模型；
 * 「重新生成」才再问（成功才覆盖）；请求失败不缓存，下次打开再试。
 */
class FocusCache(private val persist: (String, List<String>) -> Unit = { _, _ -> }) {
    private val map = ConcurrentHashMap<String, List<String>>()
    fun preload(m: Map<String, List<String>>) { map.putAll(m) }
    fun has(key: String): Boolean = map.containsKey(key)
    fun cached(key: String): List<String>? = map[key]
    /** fetch 返回 null = 失败（不缓存）。 */
    suspend fun get(key: String?, refresh: Boolean = false, fetch: suspend () -> List<String>?): List<String> {
        val old = key?.let { map[it] }
        if (old != null && !refresh) return old
        val fresh = fetch() ?: return old.orEmpty()
        if (key != null) { map[key] = fresh; persist(key, fresh) }
        return fresh
    }
    companion object {
        fun key(articleId: String, versionNo: Int, headwords: List<String>, text: String): String =
            articleId + ":" + versionNo + ":" + app.yejian.english.domain.importer.Hashing.sha256(text + "\n" + headwords.distinct().sorted().joinToString(",")).take(16)
    }
}
