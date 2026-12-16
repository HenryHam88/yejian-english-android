package app.yejian.english.domain.game

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** 一个词能不能画成图（以及为什么）。byModel = 是通用文本模型判断的（否则是本地词性规则）。 */
@Serializable
data class DepictVerdict(val key: String, val word: String, val depictable: Boolean, val reason: String, val byModel: Boolean = false,
                         /** 模型给的简短中文释义（只在这个词原来没有释义时要求模型给）。 */ val zh: String = "",
                         /** 画面说明（英文）：主体、让人一眼猜到这个义项的关键线索、要避开的其他义项。空 = 没有，画图用旧提示词。 */ val scene: String = "",
                         /** 临时结果：模型这次没给（超时 / 失败 / 没配置），先按规则定；下次检测只重发这些词。 */ val provisional: Boolean = false)

/**
 * 出图前先检测：词性规则 + 通用文本模型（分批、JSON 输出）。
 * 规则先把「肯定画不出来」的挑出来（功能词、副词、介词、连词、代词、大多数抽象名词），剩下的交给模型判断；
 * 模型没配置 / 没返回某个词时，用本地规则兜底，并在理由里说明。
 */
object Depictability {
    enum class Pos { N, V, ADJ, ADV, PREP, CONJ, PRON, ART, NUM, INTJ, AUX, OTHER }

    val FUNCTION_WORDS: Set<String> = ("a an the and or but nor so yet if unless because although though while whereas whether as than that this these those " +
        "of in on at by for from to into onto upon with without within about above below over under between among through during before after " +
        "since until till against toward towards across along around behind beside besides beyond despite except inside outside near per via " +
        "i me my mine you your yours he him his she her hers it its we us our ours they them their theirs myself yourself himself herself itself ourselves themselves " +
        "who whom whose which what whatever whoever whichever where when why how " +
        "be am is are was were been being do does did have has had will would shall should can could may might must ought " +
        "not no yes very too also just only even still already yet ever never always often sometimes usually rarely seldom however therefore moreover " +
        "furthermore nevertheless otherwise thus hence indeed perhaps maybe quite rather really almost nearly here there then now some any each every " +
        "either neither both all few many much more most less least such other another").split(' ').filter { it.isNotBlank() }.toSet()

    private val ABSTRACT_SUFFIX = listOf("tion", "sion", "ness", "ity", "ism", "ment", "ance", "ence", "dom", "ship", "hood", "acy", "ology", "ure")
    /** 带抽象后缀但其实能画出来的常见名词（防误伤）。 */
    private val CONCRETE_EXCEPTIONS = setOf("station", "lotion", "potion", "onion", "lion", "cushion", "mansion", "television", "city", "kingdom", "ship",
        "apartment", "instrument", "equipment", "monument", "ambulance", "furniture", "sculpture", "picture", "vulture", "creature", "pasture", "brochure", "ointment", "pavement", "basement", "document", "garment", "ornament")

    fun posSet(pos: String): Set<Pos> {
        val out = LinkedHashSet<Pos>()
        Regex("[a-zA-Z]+").findAll(pos.lowercase()).forEach { m -> when (m.value) {
            "n", "noun", "pl" -> out += Pos.N
            "v", "vt", "vi", "verb" -> out += Pos.V
            "a", "adj", "adjective" -> out += Pos.ADJ
            "ad", "adv", "adverb" -> out += Pos.ADV
            "prep", "preposition" -> out += Pos.PREP
            "conj", "conjunction" -> out += Pos.CONJ
            "pron", "pronoun" -> out += Pos.PRON
            "art", "article", "det" -> out += Pos.ART
            "num", "number" -> out += Pos.NUM
            "int", "interj", "interjection" -> out += Pos.INTJ
            "aux", "modal" -> out += Pos.AUX
            else -> {}
        } }
        return out
    }

    sealed interface Heur { data class No(val reason: String) : Heur; data class Likely(val depictable: Boolean, val reason: String) : Heur }

    /** 本地词性规则。No = 肯定画不出来（不再问模型）。 */
    fun heuristic(w: GameWord): Heur {
        val word = GameText.norm(w.word); val ps = posSet(w.pos)
        if (word in FUNCTION_WORDS) return Heur.No("功能词，没有具体形象")
        val content = ps.intersect(setOf(Pos.N, Pos.V, Pos.ADJ, Pos.NUM))
        if (ps.isNotEmpty() && content.isEmpty()) {
            val p = ps.first()
            return Heur.No(when (p) { Pos.ADV -> "副词，没有具体形象"; Pos.PREP -> "介词，没有具体形象"; Pos.CONJ -> "连词，没有具体形象"
                Pos.PRON -> "代词，没有具体形象"; Pos.ART -> "冠词，没有具体形象"; Pos.AUX -> "助动词，没有具体形象"; Pos.INTJ -> "感叹词，没有具体形象"; else -> "没有具体形象" })
        }
        if (ps.isEmpty() && word.length > 4 && word.endsWith("ly") && !word.endsWith("ply") && word !in setOf("fly", "butterfly", "jelly", "belly", "lily", "family", "bully")) return Heur.No("副词，没有具体形象")
        if (Pos.N in ps && ps.size == 1 && word !in CONCRETE_EXCEPTIONS && ABSTRACT_SUFFIX.any { word.length > it.length + 2 && word.endsWith(it) })
            return Heur.Likely(false, "抽象名词，难以画出")
        if (Pos.N in ps || Pos.V in ps) return Heur.Likely(true, if (Pos.N in ps) "名词，可按常用义出图" else "动作，可以画出来")
        if (Pos.ADJ in ps) return Heur.Likely(false, "形容词通常没有具体形象")
        if (Pos.NUM in ps) return Heur.Likely(false, "数词，画出来容易带数字")
        return Heur.Likely(true, "按常用义出图")
    }

    /** 显示用的中文释义：词自己的；没有就用模型补的。 */
    private fun shownZh(w: GameWord, model: ModelItem?): String = if (!GameMeanings.missing(w.zh)) GameText.sense(w.zh) else model?.zh.orEmpty()

    /** 合并：肯定不能画 → 不能；否则以模型为准；模型没给结果 → 本地规则（理由里注明）。 */
    fun combine(w: GameWord, model: ModelItem?): DepictVerdict {
        when (val h = heuristic(w)) {
            is Heur.No -> return DepictVerdict(w.key, w.word, false, h.reason, false, shownZh(w, model))
            is Heur.Likely -> {
                if (model != null) return DepictVerdict(w.key, w.word, model.depictable, model.reason.ifBlank { if (model.depictable) "有具体形象" else "没有具体形象" }.take(30), true, shownZh(w, model), model.scene)
                return DepictVerdict(w.key, w.word, h.depictable, h.reason, false, shownZh(w, null))
            }
        }
    }

    /** 只需要问模型的词（规则已经能确定的不问，省 Token）。 */
    fun needsModel(w: GameWord): Boolean = heuristic(w) !is Heur.No

    data class ModelItem(val word: String, val depictable: Boolean, val reason: String, val zh: String = "", val scene: String = "")

    const val BATCH = 4

    val SYSTEM = """You judge whether each English word, in the given Chinese sense, can be shown as ONE simple flat illustration WITHOUT any text, so that a learner who sees only the picture can guess the word.
Depictable (true): concrete objects, animals, plants, foods, vehicles, buildings, places, body parts, clothing, tools, people roles shown by clear visual cues, clearly visible actions (swim, run, cook).
NOT depictable (false): abstract ideas (freedom, importance, theory), mental states that need context, function words, most adverbs, most adjectives (except clearly visual ones like round, wet, broken), words that a picture would confuse with a more common synonym, and anything that would need letters or numbers to show.
Reply with ONLY one JSON object, no markdown, no other text:
{"items":[{"i":1,"word":"apple","depictable":true,"reason":"具体水果"}]}
One item per input word, same order, same "i". reason: very short Chinese (at most 12 characters).
If a word is marked "(no Chinese meaning)", also add "zh": a short Simplified Chinese meaning of that word in its most common sense (at most 8 characters), and judge depictable for that sense.
Also add "scene" for every word: a short English visual brief (one or two sentences, at most 45 words) for an image generator. It names (1) the main subject, (2) the ONE key visual cue that makes a learner instantly guess this word in exactly the given sense, and (3) other senses of the word or look-alike ideas the picture must avoid (e.g. lead = 带领, not the metal; bat = animal, not the bat used in baseball).
If a sentence is given after "sentence:", choose the sense used in that sentence.
Rules by part of speech for the scene:
- nouns: draw the object itself; do not add people unless the word is a person or a role.
- verbs: one figure clearly in the middle of doing the action; the action is the focus.
- adjectives: a side-by-side contrast (e.g. old vs new, big vs small).
- abstract words (also when depictable is false): describe a widely understood symbol or visual metaphor.
- phrases: show the combined meaning of the phrase, not the separate words.
Never describe any text, letters or numbers in the scene."""

    fun userText(words: List<GameWord>): String = buildString {
        append("WORDS:\n")
        words.forEachIndexed { i, w -> append(i + 1).append(". ").append(w.word.trim()); if (w.pos.isNotBlank()) append(" (").append(w.pos.trim()).append(')')
            if (GameMeanings.missing(w.zh)) append(" — (no Chinese meaning)") else append(" — ").append(GameText.sense(w.zh))
            if (w.example.isNotBlank()) append(" | sentence: ").append(w.example.trim().replace('\n', ' ').take(300))
            append('\n') }
    }
    fun messages(words: List<GameWord>): JsonArray = buildJsonArray {
        addJsonObject { put("role", "system"); put("content", SYSTEM) }
        addJsonObject { put("role", "user"); put("content", userText(words)) }
    }

    /**
     * 解析模型回复：容忍 markdown 代码块、前后多余文字、尾逗号、顶层直接是数组、字段换名（ok / concrete / drawable / "yes"）。
     * 完全看不懂时退回逐条正则提取；仍然没有就返回空表（调用方用本地规则兜底，不会当成能画）。
     * 返回：输入里第几个词（0 起）→ 结果。
     */
    /** 画面说明：去掉多余空白，限长；没有就空串（画图退回旧提示词）。 */
    fun sceneOf(s: String?): String = s.orEmpty().replace(Regex("\\s+"), " ").trim().take(400)

    fun parse(content: String, words: List<GameWord>): Map<Int, ModelItem> {
        val raw = content.trim().replace(Regex("^\u0060\u0060\u0060[a-zA-Z]*\\s*"), "").replace(Regex("\\s*\u0060\u0060\u0060\\s*$"), "").trim()
        val byWord = HashMap<String, Int>(); words.forEachIndexed { i, w -> byWord.putIfAbsent(GameText.norm(w.word), i) }
        val out = LinkedHashMap<Int, ModelItem>()
        fun boolOf(e: JsonElement?): Boolean? { val p = e as? JsonPrimitive ?: return null
            p.booleanOrNull?.let { return it }
            val s = p.contentOrNull?.trim()?.lowercase() ?: return null
            return when { s in setOf("true", "yes", "y", "1", "是", "能", "可以") -> true; s in setOf("false", "no", "n", "0", "否", "不能", "不可以") -> false; else -> null } }
        fun take(o: JsonObject, pos: Int) {
            fun str(vararg k: String) = k.firstNotNullOfOrNull { (o[it] as? JsonPrimitive)?.contentOrNull }
            val d = boolOf(o["depictable"] ?: o["ok"] ?: o["concrete"] ?: o["drawable"] ?: o["can_draw"] ?: o["result"]) ?: return
            val idx = str("i", "index", "id")?.trim()?.toIntOrNull()?.minus(1)?.takeIf { it in words.indices }
                ?: str("word", "w")?.let { byWord[GameText.norm(it)] } ?: pos.takeIf { it in words.indices } ?: return
            out[idx] = ModelItem(words[idx].word, d, str("reason", "why", "note").orEmpty().trim(), str("zh", "meaning", "chinese", "meaning_zh").orEmpty().trim().take(16), sceneOf(str("scene", "brief", "visual", "image_prompt", "description")))
        }
        fun walk(e: JsonElement) {
            val arr: JsonArray? = when (e) { is JsonArray -> e; is JsonObject -> (e["items"] ?: e["results"] ?: e["words"] ?: e["data"]) as? JsonArray; else -> null }
            if (arr != null) arr.forEachIndexed { i, x -> (x as? JsonObject)?.let { take(it, i) } }
            else if (e is JsonObject) { // {"apple": true, ...} 或 {"apple": {"depictable": true}}
                e.forEach { (k, v) -> val idx = byWord[GameText.norm(k)] ?: return@forEach
                    val d = boolOf(v) ?: (v as? JsonObject)?.let { boolOf(it["depictable"] ?: it["ok"]) } ?: return@forEach
                    out[idx] = ModelItem(words[idx].word, d, ((v as? JsonObject)?.get("reason") as? JsonPrimitive)?.contentOrNull.orEmpty()) }
            }
        }
        val start = raw.indexOfFirst { it == '{' || it == '[' }
        val end = raw.lastIndexOfAny(charArrayOf('}', ']'))
        if (start >= 0 && end > start) {
            val body = raw.substring(start, end + 1)
            val el = runCatching { Json.parseToJsonElement(body) }.getOrNull()
                ?: runCatching { Json.parseToJsonElement(body.replace(Regex(",\\s*([}\\]])"), "$1")) }.getOrNull()
            if (el != null) walk(el)
        }
        if (out.isEmpty()) { // 逐条兜底：截断 / 不合法的 JSON
            Regex("\"(?:word|w)\"\\s*:\\s*\"([^\"]+)\"[^{}]*?\"(?:depictable|ok|concrete|drawable)\"\\s*:\\s*\"?(true|false|yes|no)\"?(?:[^{}]*?\"reason\"\\s*:\\s*\"([^\"]*)\")?", RegexOption.IGNORE_CASE)
                .findAll(raw).forEach { m -> val idx = byWord[GameText.norm(m.groupValues[1])] ?: return@forEach
                    out[idx] = ModelItem(words[idx].word, m.groupValues[2].lowercase() in setOf("true", "yes"), m.groupValues[3]) }
            // 只有序号没有单词：{"i":1,"depictable":true}
            Regex("\\{[^{}]*?\"(?:i|index|id)\"\\s*:\\s*\"?(\\d+)\"?[^{}]*?\"(?:depictable|ok|concrete|drawable)\"\\s*:\\s*\"?(true|false|yes|no)\"?(?:[^{}]*?\"reason\"\\s*:\\s*\"([^\"]*)\")?", RegexOption.IGNORE_CASE)
                .findAll(raw).forEach { m -> val idx = (m.groupValues[1].toIntOrNull() ?: return@forEach) - 1
                    if (idx in words.indices && idx !in out) out[idx] = ModelItem(words[idx].word, m.groupValues[2].lowercase() in setOf("true", "yes"), m.groupValues[3]) }
        }
        return out
    }
}

/** 生图提示词：所有图共用同一段画风后缀，几百张放在一起也像一套。 */
object ImagePrompt {
    /** 统一画风 + 禁止任何文字（改这里就改了所有图）。 */
    const val STYLE = "Style: flat vector illustration, one single clear subject centered in the frame and filling about 70% of it, simple clean shapes, " +
        "consistent soft muted warm palette (terracotta, sand, cream, warm grey, charcoal accents), solid soft warm-grey background (#E8E5DF), " +
        "no gradient background, no frame, no border, no scenery clutter, square 1:1 composition. " +
        "ABSOLUTELY NO text of any kind: no letters, no words, no numbers, no digits, no captions, no labels, no signs, no speech bubbles, no watermark, no logo, no signature anywhere in the image."

    /** 按所选义项画：把中文释义和词性一起给模型，用来区分 bat（蝙蝠 / 球棒）这类多义词。 */
    /** 按词性的画法规则（和检测时写画面说明的规则一致）。 */
    fun posRule(w: GameWord): String {
        val ps = Depictability.posSet(w.pos)
        val phrase = w.word.trim().contains(' ')
        return when {
            phrase -> "This is a phrase: show the combined meaning of the whole phrase, not the separate words."
            Depictability.Pos.ADJ in ps && Depictability.Pos.N !in ps -> "This is an adjective: show a side-by-side contrast that makes the quality obvious (for example old versus new)."
            Depictability.Pos.V in ps && Depictability.Pos.N !in ps -> "This is a verb: show one figure clearly in the middle of doing this action; the action is the focus."
            Depictability.Pos.N in ps -> "This is a noun: draw the object itself; do not add people unless the word is a person or a role."
            else -> ""
        }
    }

    private const val ABSTRACT_RULE = "If the idea is abstract, show a widely understood symbol or visual metaphor for it."

    /**
     * [scene] 是检测时模型给的画面说明：有就以它为核心描述；没有就用旧提示词（原样不变）。
     */
    fun build(w: GameWord, scene: String = ""): String {
        val brief = scene.trim()
        if (brief.isNotEmpty()) {
            val sense = GameText.sense(w.zh)
            val pos = w.pos.trim()
            val rule = posRule(w)
            return "An illustration: " + brief + (if (brief.endsWith(".")) " " else ". ") +
                "It shows the English word \"" + w.word.trim() + "\" in exactly the sense \"" + sense + "\" (Chinese)" + (if (pos.isNotEmpty()) ", part of speech $pos" else "") + ", and not any other sense of the word. " +
                (if (rule.isNotEmpty()) rule + " " else "") + ABSTRACT_RULE + " " +
                "Do not write the word or any other text in the picture. " + STYLE
        }
        return legacy(w)
    }

    private fun legacy(w: GameWord): String {
        val sense = GameText.sense(w.zh)
        val pos = w.pos.trim()
        return "An illustration that shows the meaning \"" + sense + "\" (Chinese)" + (if (pos.isNotEmpty()) ", part of speech $pos" else "") +
            ", i.e. the English word \"" + w.word.trim() + "\" in exactly this sense and not any other sense of the word. " +
            "Show it as a concrete, instantly recognizable picture" + (if (Depictability.posSet(pos).contains(Depictability.Pos.V)) " of someone or something clearly doing this action" else "") +
            ". Do not write the word or any other text in the picture. " + STYLE
    }
}
