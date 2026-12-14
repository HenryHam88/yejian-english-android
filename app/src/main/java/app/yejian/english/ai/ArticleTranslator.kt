package app.yejian.english.ai

import app.yejian.english.ai.config.ConnTest
import app.yejian.english.domain.prompts.PromptTask
import app.yejian.english.domain.prompts.TemplateEngine
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient

/** 全文翻译：逐段请求，已缓存的段落跳过；某段失败不影响其它段，下次只补翻失败的段落。 */
object ArticleTranslation {
    data class Result(val list: List<String?>, val requested: Int, val failures: Int, val lastError: String?, val peak: Int = 0)
    /** 段落并发翻译（不超过 concurrency），429 自动退避重试；每段完成立即回调，便于实时显示与取消后保留。取消原样上抛，不重试（S7）。 */
    suspend fun run(paragraphs: List<String>, cached: List<String?>?, translate: suspend (String) -> String,
                    onParagraph: (List<String?>, Int) -> Unit = { _, _ -> }, concurrency: Int = 1, policy: RetryPolicy = RetryPolicy()): Result {
        val out = arrayOfNulls<String>(paragraphs.size).also { a -> paragraphs.indices.forEach { i -> a[i] = cached?.getOrNull(i)?.takeIf { it.isNotBlank() } } }
        val lock = Any(); var done = out.count { it != null }
        onParagraph(out.toList(), done)
        val todo = paragraphs.indices.filter { out[it] == null && paragraphs[it].isNotBlank() }
        val o = ConcurrentRunner.run(todo, concurrency, policy, onEach = { _, _ -> synchronized(lock) { onParagraph(out.toList(), done) } }) { i ->
            val t = translate(paragraphs[i]).trim()
            if (t.isEmpty()) throw IllegalStateException("模型没有返回译文")
            synchronized(lock) { out[i] = t; done++ }
        }
        return Result(out.toList(), todo.size, o.failed, o.lastError, o.peak)
    }
}

/**
 * 用「通用文本」模型翻译一段英文。段落原文只进 user 定界数据块（中25）；
 * 取消原样上抛 CancellationException，不转 AiHttpException、不被重试策略当抖动重试（S7）。
 */
class ChatParagraphTranslator(private val t: ConfiguredSenseAi.Target, private val client: OkHttpClient = ConnTest.defaultClient) {
    suspend fun translate(paragraph: String): String =
        ChatClient({ t }, client).chat(SYSTEM + "\n" + TemplateEngine.DATA_CONSTRAINT,
            TemplateEngine.dataBlock("source", paragraph)).trim()
    companion object {
        const val SYSTEM = "Translate the English paragraph in the <data name=\"source\"> block into natural, faithful Simplified Chinese for a Chinese English learner. Keep names, numbers and meaning exact. Output ONLY the Chinese translation, no notes."
    }
}

/**
 * 闪卡「AI 重点」：把候选词发给通用文本模型挑词。失败抛错（中11：与「没挑出」区分），
 * 不再由调用方 runCatching 吞成空列表冒充没重点。文章原文进 user 数据块（中25），
 * system 可取提示词中心 CARD_SELECT 模板（中1）。
 */
class ChatRankAi(
    private val t: ConfiguredSenseAi.Target,
    private val client: OkHttpClient = ConnTest.defaultClient,
    private val promptProvider: PromptProvider? = null,
) {
    suspend fun rank(headwords: List<String>, articleText: String): List<String> {
        if (headwords.isEmpty()) return emptyList()
        val system = (promptProvider?.invoke(PromptTask.CARD_SELECT, mapOf(
            "article" to articleText.take(4000), "level" to "CET-6", "count" to "8-20",
        )) ?: (SYSTEM + "\n" + TemplateEngine.DATA_CONSTRAINT)) + "\n" + PROTOCOL
        val user = TemplateEngine.dataBlock("article", articleText.take(4000)) + "\n\nCandidates: " + headwords.joinToString(", ")
        val content = ChatClient({ t }, client).chat(system, user, json = true)
        return parse(content, headwords)
    }
    companion object {
        const val SYSTEM = "You help a Chinese English learner pick vocabulary to study from an article."
        const val PROTOCOL = "From the given candidate list pick the 8-20 most useful, non-trivial words or phrases for an intermediate learner (exam-relevant, likely unknown). Reply ONLY a JSON array of strings copied exactly from the candidate list, most important first."
        fun parse(content: String, headwords: List<String>): List<String> {
            val arr = ChatClient.jsonArrayOf(content) ?: return emptyList()
            val set = headwords.associateBy { it.lowercase() }
            return arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase()?.trim()?.let(set::get) }.distinct()
        }
    }
}
