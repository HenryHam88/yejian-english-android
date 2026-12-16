package app.yejian.english.domain.game

/**
 * v1.0.21：生图提示词整段都是「提示词 → 生图提示词」里可编辑的模板，代码不再往里拼任何写死的文字。
 *
 * 模板由若干段组成，每段以单独一行 "@@名字" 开头（段名和 @@ 行本身不会发给模型）：
 *   @@有画面说明   检测给了画面说明（scene）时用的整段提示词
 *   @@无画面说明   没有画面说明时用的整段提示词
 *   @@画风         {{style}} 的内容
 *   @@短语规则 / @@形容词规则 / @@动词规则 / @@名词规则   {{pos_rule}} 的内容（按词性选用，都不符合时为空）
 *   @@抽象规则     {{abstract_rule}} 的内容
 *   @@动词补充     {{verb_action}} 的内容（无画面说明、动词时）
 *   @@词性片段     {{pos_clause}} 的内容（词性不为空时；里面可以用 {{pos}}）
 *   @@句末空格 / @@句末句号   {{scene_end}} 的内容（画面说明以句号结尾 / 没有句号时）
 * 变量按纯文本替换，替换进去的内容不会再次替换。
 *
 * 旧版（v1.0.19 / v1.0.20）自定义的「配图画风」只是一段画风文字：当作 {{style}}，套进内置模板里用（和以前一样附在末尾）。
 */
object ImagePromptTemplate {
    const val SCENE = "有画面说明"
    const val LEGACY = "无画面说明"
    const val STYLE_SEC = "画风"
    val SECTIONS = listOf(SCENE, LEGACY, STYLE_SEC, "短语规则", "形容词规则", "动词规则", "名词规则", "抽象规则", "动词补充", "词性片段", "句末空格", "句末句号")
    val VARS = setOf("word", "sense", "pos", "scene", "scene_end", "pos_clause", "pos_rule", "abstract_rule", "verb_action", "style")

    private val marker = Regex("^\\s*@@\\s*(\\S+)\\s*$")
    private val varRe = Regex("\\{\\{\\s*([A-Za-z_]+)\\s*\\}\\}")

    /** 是不是完整模板（有 @@ 段），还是旧版只写画风的文字。 */
    fun isTemplate(text: String): Boolean = text.lines().any { marker.matches(it) }

    /**
     * 旧版（v1.0.19 / v1.0.20）只写画风的文字 → 完整模板：以这段画风开头，正文用中性的 "An image"（原来开头写死的 "An illustration"
     * 和结尾附上的画风会把写实画风盖成卡通），其余内容与内置模板相同。展开后的模板可以保存为新版本继续修改。
     */
    fun fromStyleOnly(style: String): String {
        var t = withSection(BUILTIN, STYLE_SEC, style.trim())
        val sec = parse(t)
        for (name in listOf(SCENE, LEGACY)) {
            var b = sec[name].orEmpty()
            b = b.replace("An illustration", "An image")
            if (b.endsWith(" {{style}}")) b = b.removeSuffix(" {{style}}")
            b = "{{style}} " + b
            t = withSection(t, name, b)
        }
        return t
    }

    /** 编辑框里显示的文字：旧版只写画风的展开成完整模板。 */
    fun editable(text: String): String = if (isTemplate(text) || text.isBlank()) text else fromStyleOnly(text)

    fun effective(text: String): String = if (isTemplate(text)) text else fromStyleOnly(text)

    /** 段内容：去掉首尾换行；只有空白的段（如「句末空格」）原样保留。 */
    private fun clean(b: String): String { val t = b.trim('\n'); return t }

    fun parse(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>(); var cur: String? = null; val buf = StringBuilder()
        fun flush() { cur?.let { out[it] = clean(buf.toString()) }; buf.setLength(0) }
        text.replace("\r\n", "\n").lines().forEach { l ->
            val m = marker.matchEntire(l)
            if (m != null) { flush(); cur = m.groupValues[1] } else if (cur != null) buf.append(l).append('\n')
        }
        flush(); return out
    }

    private fun withSection(text: String, name: String, body: String): String {
        val lines = text.lines(); val sb = StringBuilder(); var skip = false
        for (l in lines) {
            val m = marker.matchEntire(l)
            if (m != null) { skip = m.groupValues[1] == name; sb.append(l).append('\n'); if (skip) sb.append(body).append('\n'); continue }
            if (!skip) sb.append(l).append('\n')
        }
        return sb.toString().trimEnd('\n')
    }

    fun unknownVars(text: String): Set<String> = varRe.findAll(text).map { it.groupValues[1] }.toSet() - VARS
    fun vars(text: String): Set<String> = varRe.findAll(text).map { it.groupValues[1] }.toSet()

    private fun fill(t: String, values: Map<String, String>): String = varRe.replace(t) { m -> values[m.groupValues[1]].orEmpty() }

    /** 按词性选规则段名（和 v1.0.20 的 posRule 选择一致）。 */
    fun posRuleSection(w: GameWord): String? {
        val ps = Depictability.posSet(w.pos)
        return when {
            w.word.trim().contains(' ') -> "短语规则"
            Depictability.Pos.ADJ in ps && Depictability.Pos.N !in ps -> "形容词规则"
            Depictability.Pos.V in ps && Depictability.Pos.N !in ps -> "动词规则"
            Depictability.Pos.N in ps -> "名词规则"
            else -> null
        }
    }

    /** 渲染出真正发给生图模型的整段文字。[template] 是当前启用版本的原文（完整模板或旧版画风文字）。 */
    fun render(template: String, w: GameWord, scene: String): String {
        val sec = parse(effective(template))
        fun s(name: String) = sec[name].orEmpty()
        val brief = scene.trim()
        val sense = GameText.sense(w.zh)
        val pos = w.pos.trim()
        val values = HashMap<String, String>()
        values["word"] = w.word.trim(); values["sense"] = sense; values["pos"] = pos; values["scene"] = brief
        values["style"] = s(STYLE_SEC)
        values["pos_clause"] = if (pos.isNotEmpty()) fill(s("词性片段"), mapOf("pos" to pos)) else ""
        val body: String
        if (brief.isNotEmpty()) {
            values["scene_end"] = if (brief.endsWith(".")) s("句末空格") else s("句末句号")
            values["pos_rule"] = posRuleSection(w)?.let { s(it) }.orEmpty()
            values["abstract_rule"] = s("抽象规则")
            values["verb_action"] = ""
            body = s(SCENE)
        } else {
            values["scene_end"] = ""; values["pos_rule"] = ""; values["abstract_rule"] = ""
            values["verb_action"] = if (Depictability.posSet(pos).contains(Depictability.Pos.V)) s("动词补充") else ""
            body = s(LEGACY)
        }
        return fill(body, values)
    }

    val BUILTIN: String = listOf(
        "@@有画面说明",
        "An illustration: {{scene}}{{scene_end}}It shows the English word \"{{word}}\" in exactly the sense \"{{sense}}\" (Chinese){{pos_clause}}, and not any other sense of the word. {{pos_rule}}{{abstract_rule}}Do not write the word or any other text in the picture. {{style}}",
        "",
        "@@无画面说明",
        "An illustration that shows the meaning \"{{sense}}\" (Chinese){{pos_clause}}, i.e. the English word \"{{word}}\" in exactly this sense and not any other sense of the word. Show it as a concrete, instantly recognizable picture{{verb_action}}. Do not write the word or any other text in the picture. {{style}}",
        "",
        "@@画风",
        ImagePrompt.STYLE,
        "",
        "@@短语规则",
        "This is a phrase: show the combined meaning of the whole phrase, not the separate words. ",
        "",
        "@@形容词规则",
        "This is an adjective: show a side-by-side contrast that makes the quality obvious (for example old versus new). ",
        "",
        "@@动词规则",
        "This is a verb: show one figure clearly in the middle of doing this action; the action is the focus. ",
        "",
        "@@名词规则",
        "This is a noun: draw the object itself; do not add people unless the word is a person or a role. ",
        "",
        "@@抽象规则",
        "If the idea is abstract, show a widely understood symbol or visual metaphor for it. ",
        "",
        "@@动词补充",
        " of someone or something clearly doing this action",
        "",
        "@@词性片段",
        ", part of speech {{pos}}",
        "",
        "@@句末空格",
        " ",
        "",
        "@@句末句号",
        ". ",
    ).joinToString("\n")
}
