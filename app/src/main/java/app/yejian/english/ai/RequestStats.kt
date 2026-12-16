package app.yejian.english.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.Request
import java.time.LocalDate

/**
 * 按模型统计真实发出的 AI 请求（设置 → 请求统计），方便和服务商后台的用量对账。
 * 挂在共用的 HTTP 客户端上：每发出一次 POST（含自动重试）记一次；按请求体里的 model 分组，没有 model 的按接口路径。
 * 只记数字，不记内容、不记密钥。
 */
object RequestStats {
    const val KV = "stats:requests"

    @Serializable
    data class Counter(val model: String, val host: String, val day: String = "", val today: Int = 0, val total: Int = 0, val last: Long = 0) {
        fun todayOn(d: String): Int = if (day == d) today else 0
    }

    val counters = MutableStateFlow<List<Counter>>(emptyList())
    /** 由 AppState 设置：把统计存进 kv。 */
    @Volatile var persist: (String) -> Unit = {}
    /** 测试用：今天的日期。 */
    @Volatile var today: () -> String = { LocalDate.now().toString() }
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }
    private val modelRe = Regex("\"model\"\\s*:\\s*\"([^\"]{1,160})\"")

    val interceptor = Interceptor { chain -> val req = chain.request(); runCatching { record(req) }; chain.proceed(req) }

    /** 请求体里的 model（只看 JSON 请求体，不读文件上传）；没有就用接口路径。 */
    fun labelOf(req: Request): String? {
        if (req.method != "POST") return null
        val body = req.body
        val model = if (body != null && !body.isOneShot() && (body.contentType()?.subtype ?: "") == "json" && body.contentLength() in 0..4_000_000) {
            val buf = okio.Buffer(); body.writeTo(buf); modelRe.find(buf.readUtf8())?.groupValues?.get(1)?.trim()
        } else null
        return model?.takeIf { it.isNotEmpty() } ?: ("（" + req.url.encodedPath.trimEnd('/').substringAfterLast('/').ifBlank { "/" } + "）")
    }

    fun record(req: Request, now: Long = System.currentTimeMillis()) { val label = labelOf(req) ?: return; add(label, req.url.host, now) }

    fun add(model: String, host: String, now: Long = System.currentTimeMillis()) {
        val d = today()
        val enc = synchronized(lock) {
            val list = counters.value.toMutableList()
            val i = list.indexOfFirst { it.model == model && it.host == host }
            val old = if (i >= 0) list[i] else Counter(model, host)
            val n = old.copy(day = d, today = old.todayOn(d) + 1, total = old.total + 1, last = now)
            if (i >= 0) list[i] = n else list += n
            counters.value = list
            json.encodeToString(ListSerializer(Counter.serializer()), list)
        }
        runCatching { persist(enc) }
    }

    fun load(s: String?) { counters.value = runCatching { json.decodeFromString(ListSerializer(Counter.serializer()), s.orEmpty()) }.getOrDefault(emptyList()) }
    fun clear() { synchronized(lock) { counters.value = emptyList() }; runCatching { persist("") } }

    /** 显示顺序：今天多的在前，再按累计。 */
    fun sorted(list: List<Counter> = counters.value, d: String = today()): List<Counter> = list.sortedWith(compareByDescending<Counter> { it.todayOn(d) }.thenByDescending { it.total })
}
