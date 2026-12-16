package app.yejian.english.ai

import app.yejian.english.ai.config.ChatRequest
import app.yejian.english.ai.config.ConnTest
import app.yejian.english.domain.ai.RawCritique
import app.yejian.english.domain.ai.RawCritiqueItem
import app.yejian.english.domain.ai.TranslationAi
import app.yejian.english.domain.importer.Hashing
import app.yejian.english.domain.translation.DraftKey
import app.yejian.english.domain.translation.Granularity
import app.yejian.english.domain.translation.HintCatalog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * 「翻译」页的翻译批改：用「翻译批改」用途选的模型（默认跟随通用文本）真实批改学习者的中文译文。
 * 模型只能返回结构化 JSON（位置 + 错因 + 本地提示码），自由文本一律丢弃，界面再经 CritiqueValidator 校验（防剧透 / 防泄题）。
 */
object TranslationGrading {
    data class Request(val source: String, val draft: String, val round: Int, val context: String = "", val paragraph: Boolean = false)

    val SYSTEM = """You grade a Chinese learner's translation of English into Chinese. SOURCE is the English text; DRAFT is the learner's Chinese translation of SOURCE.
Judge only whether DRAFT faithfully conveys the meaning of SOURCE. CONTEXT (if given) is the surrounding text, only to help you understand SOURCE; never grade it.
Verdicts:
- CORRECT: the meaning is faithful and complete. Different but acceptable wording is still CORRECT; do not nitpick.
- POLISH_OPTIONAL: the meaning is right but wording or word order could be more natural.
- SUBSTANTIVE_ERROR: wrong meaning, missing or added key information, wrong negation, numbers, tense or time relations, a fixed phrase translated word by word, or a draft that is unrelated to SOURCE (for example a single unrelated word, or nonsense). An unrelated or empty-meaning draft is ALWAYS SUBSTANTIVE_ERROR.
Reply with ONLY one JSON object, no markdown, no other text:
{"overall":"CORRECT|POLISH_OPTIONAL|SUBSTANTIVE_ERROR","items":[{"verdict":"POLISH_OPTIONAL|SUBSTANTIVE_ERROR","sourceSpan":"...","draftSpan":"...","errorType":"MEANING|OMISSION|ADDITION|GRAMMAR|WORD_CHOICE|STYLE|OTHER","hintCode":"..."}]}
Rules for items:
- sourceSpan MUST be copied exactly from SOURCE (the English words the problem is about).
- draftSpan MUST be copied exactly from DRAFT, or be "" when that meaning is missing from DRAFT.
- hintCode MUST be one of: ${HintCatalog.hints.entries.joinToString("; ") { it.key + " = " + it.value }}
- NEVER write the correct translation, NEVER write any Chinese that is not copied from DRAFT, no explanations.
- List at most 6 items, most important first. If overall is CORRECT, items is [].
- ROUND 2 means the learner revised after hints: grade the revised DRAFT on its own merits."""

    fun messages(r: Request): JsonArray = buildJsonArray {
        addJsonObject { put("role", "system"); put("content", SYSTEM) }
        addJsonObject { put("role", "user"); put("content", buildString {
            append("MODE: ").append(if (r.paragraph) "paragraph" else "sentence").append("\nROUND: ").append(r.round).append('\n')
            if (r.context.isNotBlank()) append("CONTEXT (do not grade):\n").append(r.context.trim().take(1200)).append("\n\n")
            append("SOURCE:\n").append(r.source.trim()).append("\n\nDRAFT:\n").append(r.draft.trim())
        }) }
    }

    /** 模型的各种叫法 → 本地三档（INCORRECT 先于 CORRECT 判断）。认不出返回 null。 */
    fun verdictOf(s: String?): String? {
        val u = s?.trim()?.uppercase()?.replace(Regex("[^A-Z]+"), "_") ?: return null
        if (u.isEmpty()) return null
        return when {
            listOf("SUBSTANTIVE", "MISTRANS", "WRONG", "INCORRECT", "ERROR", "FAIL", "INACCURATE", "UNRELATED").any { it in u } -> "SUBSTANTIVE_ERROR"
            listOf("POLISH", "MINOR", "OPTIONAL", "IMPROV", "STYLE").any { it in u } -> "POLISH_OPTIONAL"
            listOf("CORRECT", "PASS", "ACCURATE", "GOOD").any { it in u } || u == "OK" -> "CORRECT"
            else -> null
        }
    }
    fun errorTypeOf(s: String?): String {
        val u = s?.trim()?.uppercase()?.replace(Regex("[^A-Z]+"), "_").orEmpty()
        return when {
            u in setOf("MEANING", "OMISSION", "ADDITION", "GRAMMAR", "WORD_CHOICE", "STYLE", "OTHER") -> u
            "OMI" in u || "MISSING" in u -> "OMISSION"
            "ADD" in u -> "ADDITION"
            "GRAM" in u || "TENSE" in u -> "GRAMMAR"
            "WORD" in u || "LEXIC" in u -> "WORD_CHOICE"
            "STYLE" in u || "FLUEN" in u -> "STYLE"
            "MEAN" in u || "MISTRANS" in u || "SENSE" in u -> "MEANING"
            else -> "OTHER"
        }
    }
    private fun hintFor(errorType: String, verdict: String) = when (errorType) {
        "OMISSION" -> "H_OMISSION"; "ADDITION" -> "H_ADDITION"; "GRAMMAR" -> "H_TENSE"; "WORD_CHOICE" -> "H_WORD_CHOICE"; "STYLE" -> "H_FLUENCY"
        else -> if (verdict == "POLISH_OPTIONAL") "H_FLUENCY" else "H_MEANING_SHIFT"
    }

    /** 在 text 里找 span（先原样，再忽略大小写 / 多余空白 / 首尾标点），找到返回 text 中的原样片段。 */
    fun snap(text: String, span: String?): String? {
        val sp = span?.trim().orEmpty(); if (sp.isEmpty()) return null
        if (text.contains(sp)) return sp
        val trimmed = sp.trim { !it.isLetterOrDigit() }
        if (trimmed.isEmpty()) return null
        if (text.contains(trimmed)) return trimmed
        val words = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }.map { Regex.escape(it) }
        if (words.isEmpty()) return null
        return Regex(words.joinToString("\\s+"), RegexOption.IGNORE_CASE).find(text)?.value
    }

    /** 解析模型回复（容忍代码块包裹、前后多余文字）。看不懂时抛错，绝不当成通过。 */
    fun parse(content: String, source: String, draft: String): RawCritique {
        val raw = content.trim().replace(Regex("^\u0060\u0060\u0060[a-zA-Z]*\\s*"), "").replace(Regex("\\s*\u0060\u0060\u0060\\s*$"), "").trim()
        val start = raw.indexOf('{'); val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) throw IllegalStateException("模型返回的批改结果看不懂")
        val o = runCatching { Json.parseToJsonElement(raw.substring(start, end + 1)).jsonObject }.getOrNull()
            ?: throw IllegalStateException("模型返回的批改结果看不懂")
        fun JsonObject.s(vararg k: String) = k.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.contentOrNull }
        val list = (o["items"] ?: o["issues"] ?: o["errors"]) as? JsonArray ?: JsonArray(emptyList())
        val overallRaw = verdictOf(o.s("overall", "verdict", "result"))
        val shortDraft = draft.trim().takeIf { it.length <= 40 }.orEmpty()
        val items = list.mapNotNull { e -> val it = e as? JsonObject ?: return@mapNotNull null
            val v = verdictOf(it.s("verdict", "severity")) ?: if (overallRaw == "CORRECT") null else (overallRaw ?: "SUBSTANTIVE_ERROR")
            if (v == null || v == "CORRECT") return@mapNotNull null
            val et = errorTypeOf(it.s("errorType", "type"))
            val hc = it.s("hintCode", "hint")?.trim()?.uppercase()?.takeIf { h -> h in HintCatalog.hints } ?: hintFor(et, v)
            val src = snap(source, it.s("sourceSpan", "source")) ?: source.trim()
            val ds = snap(draft, it.s("draftSpan", "draft")) ?: if (et == "OMISSION") "" else shortDraft
            RawCritiqueItem(v, src, ds, et, hc)
        }.distinctBy { it.sourceSpan + "|" + it.draftSpan + "|" + it.verdict }
        val overall = when {
            items.any { it.verdict == "SUBSTANTIVE_ERROR" } -> "SUBSTANTIVE_ERROR"
            overallRaw != null -> overallRaw
            items.isNotEmpty() -> "POLISH_OPTIONAL"
            else -> throw IllegalStateException("模型返回的批改结果看不懂")
        }
        // 判了不对却没给出能定位的条目：补一条整句的问题，绝不因为缺条目就算通过。
        val fixed = if (overall != "CORRECT" && items.none { it.verdict == overall })
            items + RawCritiqueItem(overall, source.trim(), shortDraft, if (overall == "POLISH_OPTIONAL") "STYLE" else "MEANING", if (overall == "POLISH_OPTIONAL") "H_FLUENCY" else "H_MEANING_SHIFT")
        else items
        return RawCritique(overall, fixed)
    }
}

/** 一次批改实际用的模型。 */
data class CheckModel(val target: ConfiguredSenseAi.Target, val providerId: String, val concurrency: Int, val label: String = target.model) {
    val gateKey: String get() = Concurrency.key(providerId, target.model)
}

interface TranslationGrader {
    suspend fun critique(r: TranslationGrading.Request): RawCritique
    suspend fun reference(source: String, context: String): String
}

/** 标准 chat/completions；思考档位按用户所选；受该模型的并发许可约束，429 / 5xx 自动退避重试。 */
class ChatTranslationGrader(private val m: CheckModel, private val client: OkHttpClient = ConnTest.defaultClient, private val policy: RetryPolicy = RetryPolicy()) : TranslationGrader {
    override suspend fun critique(r: TranslationGrading.Request): RawCritique = TranslationGrading.parse(chat(TranslationGrading.messages(r)), r.source, r.draft)
    override suspend fun reference(source: String, context: String): String {
        val msgs = buildJsonArray {
            addJsonObject { put("role", "system"); put("content", ChatParagraphTranslator.SYSTEM + (if (context.isNotBlank()) " The user may give surrounding CONTEXT; translate only the TEXT." else "")) }
            addJsonObject { put("role", "user"); put("content", if (context.isBlank()) source else "CONTEXT:\n" + context.take(1200) + "\n\nTEXT:\n" + source) }
        }
        val out = chat(msgs).trim().removePrefix("\u0060\u0060\u0060").removeSuffix("\u0060\u0060\u0060").trim()
        if (out.isEmpty()) throw IllegalStateException("模型没有返回参考译文")
        return out
    }
    private suspend fun chat(msgs: JsonArray): String {
        val t = m.target
        val body = ChatRequest.body(t.model, msgs, t.kind, t.level)
        val text = ModelGates.run(m.gateKey, m.concurrency, policy) { withContext(AiDispatch.io) {
            val rb = Request.Builder().url(ChatRequest.url(t.baseUrl)).post(body.toString().toRequestBody("application/json".toMediaType()))
            if (t.key.isNotBlank()) rb.header("Authorization", "Bearer " + t.key.trim())
            try { client.newCall(rb.build()).execute().use { r -> val s = r.body.string(); if (!r.isSuccessful) throw AiHttpException(r.code, ConnTest.explain(r.code, s).message, AiDispatch.retryAfterMs(r.header("Retry-After"))); s } }
            catch (e: IOException) { throw AiHttpException(0, "网络连不上，稍后再试") }
        } }
        return runCatching { Json.parseToJsonElement(text).jsonObject["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content }
            .getOrElse { throw IllegalStateException("模型返回的内容看不懂") }
    }
}

/** 还没配置翻译批改模型（界面显示一行提示 + 去设置，绝不假装通过）。 */
class NoTranslateModelException : IllegalStateException("还没配置翻译批改模型")

/**
 * 批改调度：结果按（文章版本、句 / 段、译文、模型）缓存并持久化，重开不再花 Token；同一份译文同时点多次只发一次请求。
 * 「开发与测试」开了模拟时才用本地测试替身，并明确标注为模拟。
 */
class TranslationChecker(
    private val model: suspend () -> CheckModel?,
    private val simulate: () -> TranslationAi? = { null },
    private val persist: (String, String) -> Unit = { _, _ -> },
    private val graderOf: (CheckModel) -> TranslationGrader = { ChatTranslationGrader(it) },
) {
    data class Graded(val raw: RawCritique, val model: String, val cached: Boolean, val simulated: Boolean)
    private val cache = ConcurrentHashMap<String, RawCritique>()
    private val refs = ConcurrentHashMap<String, String>()
    private val inflight = ConcurrentHashMap<String, CompletableDeferred<RawCritique>>()
    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        const val PREFIX = "tcheck:"; const val REF_PREFIX = "tref:"
        fun unitOf(k: DraftKey) = k.articleId + "|" + k.versionNo + "|" + k.granularity.name + "|" + k.unitId
        fun cacheKey(k: DraftKey, m: CheckModel, draft: String) = PREFIX + Hashing.sha256(unitOf(k) + "|" + m.providerId + "|" + m.target.model + "|" + draft.trim())
        fun refKey(k: DraftKey, m: CheckModel, source: String) = REF_PREFIX + Hashing.sha256(unitOf(k) + "|" + m.providerId + "|" + m.target.model + "|" + source.trim())
    }

    /** 启动时从本地存储读回（键都是 tcheck: / tref: 前缀）。 */
    fun preload(kv: Map<String, String>) = kv.forEach { (k, v) ->
        if (k.startsWith(PREFIX)) runCatching { cache[k] = json.decodeFromString(RawCritique.serializer(), v) }
        else if (k.startsWith(REF_PREFIX) && v.isNotBlank()) refs[k] = v
    }
    val cachedCount: Int get() = cache.size

    suspend fun critique(k: DraftKey, source: String, draft: String, round: Int, context: String = ""): Graded {
        simulate()?.let { fake -> return Graded(fake.critique(source, draft, round), "本地测试替身", cached = false, simulated = true) }
        val m = model() ?: throw NoTranslateModelException()
        val ck = cacheKey(k, m, draft)
        cache[ck]?.let { return Graded(it, m.label, cached = true, simulated = false) }
        val mine = CompletableDeferred<RawCritique>()
        val other = inflight.putIfAbsent(ck, mine)
        if (other != null) return Graded(other.await(), m.label, cached = true, simulated = false)
        try {
            val raw = graderOf(m).critique(TranslationGrading.Request(source, draft, round, context, k.granularity == Granularity.PARAGRAPH))
            cache[ck] = raw; persist(ck, json.encodeToString(RawCritique.serializer(), raw)); mine.complete(raw)
            return Graded(raw, m.label, cached = false, simulated = false)
        } catch (e: Throwable) { mine.completeExceptionally(e); throw e } finally { inflight.remove(ck, mine) }
    }

    suspend fun reference(k: DraftKey, source: String, context: String = ""): String {
        simulate()?.let { return it.reference(source) }
        val m = model() ?: throw NoTranslateModelException()
        val rk = refKey(k, m, source)
        refs[rk]?.let { return it }
        return graderOf(m).reference(source, context).also { refs[rk] = it; persist(rk, it) }
    }
}
