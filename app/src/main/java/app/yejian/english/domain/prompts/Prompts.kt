package app.yejian.english.domain.prompts

import kotlinx.serialization.Serializable

/** 按学习任务分组的提示词（OCR 与结构化搜索走协议参数，不提供提示词框）。 */
enum class PromptTask(val zh: String, val group: String, val vars: Set<String>) {
    CONTEXT_SENSE("语境辨义", "阅读", setOf("sentence", "target", "level", "language")),
    CARD_SELECT("选词与制卡", "闪卡", setOf("article", "level", "count")),
    FIRST_DRAFT_HINT("初译提示", "翻译", setOf("source", "draft", "level")),
    REVISION_EXPLAIN("改译讲解", "翻译", setOf("source", "draft", "revised", "level")),
    PRACTICE_PARAPHRASE("换句练习", "练习", setOf("target", "sense", "level", "count")),
    PRACTICE_ERROR("错因练习", "练习", setOf("errorType", "source", "draft", "level")),
    PRACTICE_READING("整篇练习", "练习", setOf("article", "level", "count")),
    WORDLIST_PARSE("自导词库解析", "词库", setOf("rows")),
    VISION_EXPLAIN("看图解释", "图像", setOf("target", "level")),
    MEMORY_IMAGE("记忆配图", "图像", setOf("target", "sense")),
    WEB_INTERPRET("联网解读", "联网", setOf("target", "results", "level")),
    /** v1.0.19：游戏出图前的检测（系统提示词；要检测的词由程序附在用户消息里，没有变量）。 */
    GAME_DETECT("出图检测", "游戏", emptySet()),
    /** v1.0.19：配图画风（附在每张图的生图提示词末尾，没有变量）。 */
    GAME_IMAGE_STYLE("生图提示词", "游戏", setOf("word", "sense", "pos", "scene", "scene_end", "pos_clause", "pos_rule", "abstract_rule", "verb_action", "style")),
    ;
    /** 启用前必须出现的变量（缺了请求就没法带上这一项内容）。 */
    val required: Set<String> get() = when (this) {
        CONTEXT_SENSE -> setOf("target", "sentence"); CARD_SELECT -> setOf("article"); FIRST_DRAFT_HINT -> setOf("source", "draft")
        REVISION_EXPLAIN -> setOf("draft", "revised"); PRACTICE_PARAPHRASE -> setOf("target"); PRACTICE_ERROR -> setOf("errorType")
        PRACTICE_READING -> setOf("article"); WORDLIST_PARSE -> setOf("rows"); VISION_EXPLAIN -> setOf("target"); MEMORY_IMAGE -> setOf("target")
        WEB_INTERPRET -> setOf("target", "results"); GAME_DETECT, GAME_IMAGE_STYLE -> emptySet()
    }
}

enum class Style(val zh: String) { CONCISE("简明"), DETAILED("精讲"), EXAM("考试导向") }
@Serializable data class BasicOptions(val style: Style = Style.CONCISE, val language: String = "中文", val level: String = "CET-6", val examples: Int = 1)

@Serializable
data class PromptVersion(val task: PromptTask, val version: Int, val text: String, val builtin: Boolean, val basic: BasicOptions = BasicOptions(), val validated: Boolean = builtin,
                         /** v1.0.19 自定义提示词：同一个 promptId 的版本属于同一条提示词（空 = 旧版本存下来的，归到「我的提示词」）。 */ val promptId: String = "",
                         val name: String = "")

sealed interface TemplateCheck { data object Ok : TemplateCheck; data class UnknownVars(val vars: Set<String>) : TemplateCheck; data class Invalid(val reason: String) : TemplateCheck }

object TemplateEngine {
    // v1.0.19 闪退根因：原来写成 `\\s*}}`（右花括号没转义）。桌面 JVM（测试用的 Robolectric）接受这种写法，
    // Android 的正则引擎（ICU）不接受 → 第一次用到 TemplateEngine（点开某个提示词任务时做校验）就抛 PatternSyntaxException，整页闪退。
    private val varRe = Regex("\\{\\{\\s*([A-Za-z_]+)\\s*\\}\\}")
    fun vars(text: String) = varRe.findAll(text).map { it.groupValues[1] }.toSet()
    fun check(task: PromptTask, text: String): TemplateCheck {
        if (text.isBlank()) return TemplateCheck.Invalid("模板为空")
        val unknown = vars(text) - task.vars
        return if (unknown.isNotEmpty()) TemplateCheck.UnknownVars(unknown) else TemplateCheck.Ok
    }
    /** 变量按纯文本替换，替换结果不会被再次求值；未开放变量拒绝渲染。 */
    fun render(task: PromptTask, text: String, values: Map<String, String>): String {
        val c = check(task, text); require(c is TemplateCheck.Ok) { "模板未通过校验：$c" }
        return varRe.replace(text) { m -> values[m.groupValues[1]].orEmpty() }
    }
    /** 启用前检查：缺了哪些必需变量。 */
    fun missingRequired(task: PromptTask, text: String): Set<String> {
        if (task == PromptTask.GAME_IMAGE_STYLE) {
            val t = app.yejian.english.domain.game.ImagePromptTemplate
            if (!t.isTemplate(text)) return emptySet() // 旧版只写画风的文字
            val v = t.vars(text)
            return if ("word" in v || "sense" in v) emptySet() else setOf("word")
        }
        return task.required - vars(text)
    }
    fun diff(a: String, b: String): List<String> { val al = a.lines(); val bl = b.lines()
        return al.filter { it !in bl }.map { "- $it" } + bl.filter { it !in al }.map { "+ $it" } }
}

object BuiltinPrompts {
    fun text(t: PromptTask): String = when (t) {
        PromptTask.CONTEXT_SENSE -> "Explain the meaning of {{target}} in this sentence for a {{level}} learner, in {{language}}: {{sentence}}"
        PromptTask.FIRST_DRAFT_HINT -> "Compare the learner draft with the source. Return JSON items {verdict, sourceSpan, draftSpan, errorType, hintCode}. Never give the correct translation. Source: {{source}} Draft: {{draft}}"
        PromptTask.REVISION_EXPLAIN -> "Explain what changed between {{draft}} and {{revised}} for {{source}}."
        PromptTask.PRACTICE_PARAPHRASE -> "Write {{count}} new sentences using {{target}} in the sense {{sense}} for {{level}}. Mark them as AI examples."
        PromptTask.PRACTICE_ERROR -> "Write a new sentence that tests the same error type {{errorType}} found in {{draft}} for {{source}}."
        PromptTask.PRACTICE_READING -> "Write {{count}} reading questions (main idea/detail/inference) with evidence sentence ids for {{article}}."
        PromptTask.CARD_SELECT -> "Rank the most useful {{count}} items for a {{level}} learner in {{article}}."
        PromptTask.WORDLIST_PARSE -> "Parse these rows into word, pos, meaning, example: {{rows}}"
        PromptTask.VISION_EXPLAIN -> "Explain the picture in relation to {{target}} for {{level}}."
        PromptTask.MEMORY_IMAGE -> "Describe a simple memorable picture for {{target}} ({{sense}})."
        PromptTask.WEB_INTERPRET -> "Interpret these search results about {{target}} for {{level}}: {{results}}"
        PromptTask.GAME_DETECT -> app.yejian.english.domain.game.Depictability.SYSTEM
        PromptTask.GAME_IMAGE_STYLE -> app.yejian.english.domain.game.ImagePromptTemplate.BUILTIN
    }
}

/** 提示词中心：复制预设、改写、校验（未通过不能启用）、启用、历史回退、恢复内置（只影响单个任务）。 */
/** v1.0.19：所有方法加锁——启动时在后台线程 import 已保存的版本、导出备份在 IO 线程 export，同时 UI 线程在读写同一个 HashMap，快速连点时会撞上（ConcurrentModificationException / 读到半更新的列表）。 */
class PromptCenter {
    private val history = HashMap<PromptTask, MutableList<PromptVersion>>()
    private val active = HashMap<PromptTask, Int>()
    init { PromptTask.entries.forEach { t -> h(t); active[t] = 1 } }
    /** 每个任务至少有内置 v1（取不到就补上，不抛异常）。 */
    @Synchronized private fun h(t: PromptTask): MutableList<PromptVersion> = history.getOrPut(t) { mutableListOf(PromptVersion(t, 1, BuiltinPrompts.text(t), builtin = true)) }
        .also { l -> if (l.none { it.builtin }) l.add(0, PromptVersion(t, 1, BuiltinPrompts.text(t), builtin = true)) }
    /** 当前生效版本；记录的版本号找不到时退回内置。 */
    @Synchronized fun active(t: PromptTask): PromptVersion = h(t).let { l -> l.firstOrNull { it.version == active[t] } ?: l.first { it.builtin } }
    @Synchronized fun versions(t: PromptTask): List<PromptVersion> = h(t).toList()
    @Synchronized fun builtin(t: PromptTask) = h(t).first { it.builtin }
    @Synchronized fun saveDraft(t: PromptTask, text: String, basic: BasicOptions = BasicOptions()): Pair<PromptVersion?, TemplateCheck> {
        val c = TemplateEngine.check(t, text); if (c !is TemplateCheck.Ok) return null to c
        val l = h(t)
        val v = PromptVersion(t, (l.maxOfOrNull { it.version } ?: 0) + 1, text, builtin = false, basic = basic, validated = false)
        l += v; return v to c
    }
    /** 本地预览：不发请求。 */
    @Synchronized fun preview(t: PromptTask, version: Int, sample: Map<String, String>) = TemplateEngine.render(t, (h(t).firstOrNull { it.version == version } ?: active(t)).text, sample)
    /** 确认后样本试跑通过结构校验才可启用。 */
    @Synchronized fun markTrialResult(t: PromptTask, version: Int, structureOk: Boolean) { val l = h(t); val i = l.indexOfFirst { it.version == version }; if (i >= 0) l[i] = l[i].copy(validated = structureOk) }
    @Synchronized fun activate(t: PromptTask, version: Int): Boolean { val v = h(t).firstOrNull { it.version == version } ?: return false; if (!v.builtin && (!v.validated || TemplateEngine.missingRequired(t, v.text).isNotEmpty())) return false; active[t] = version; return true }
    @Synchronized fun restoreBuiltin(t: PromptTask) { active[t] = builtin(t).version }
    /** 缓存隔离键：包含模板版本。 */
    @Synchronized fun cacheKey(t: PromptTask, base: String) = "$base|${t.name}@v${active(t).version}"
    /** 回到只有内置模板的状态（配置备份「全部替换」用）。 */
    @Synchronized fun reset() { history.clear(); active.clear(); PromptTask.entries.forEach { t -> h(t); active[t] = 1 } }
    // ———— v1.0.19 自定义提示词：新建（空白 / 复制内置）、命名、多版本、改名、删除 ————
    /** 一条自定义提示词（同一 promptId 的全部版本，旧版本按版本号升序）。 */
    data class CustomPrompt(val id: String, val name: String, val versions: List<PromptVersion>)
    @Synchronized fun customPrompts(t: PromptTask): List<CustomPrompt> = h(t).filter { !it.builtin }.groupBy { it.promptId }
        .map { (id, vs) -> CustomPrompt(id, vs.lastOrNull { it.name.isNotBlank() }?.name ?: "我的提示词", vs.sortedBy { it.version }) }.sortedBy { it.versions.first().version }
    /** 新建：fromBuiltin = 复制内置文本，否则空白。空白的先存成未验证的草稿（保存新版本时再校验）。 */
    @Synchronized fun createPrompt(t: PromptTask, name: String, fromBuiltin: Boolean): PromptVersion {
        val l = h(t); val id = "p" + (System.nanoTime().toString(36)) + l.size
        val v = PromptVersion(t, (l.maxOfOrNull { it.version } ?: 0) + 1, if (fromBuiltin) BuiltinPrompts.text(t) else "", builtin = false, validated = false, promptId = id,
            name = name.trim().ifBlank { "我的提示词 " + (customPrompts(t).size + 1) })
        l += v; return v
    }
    /** 给某条自定义提示词存一个新版本（校验未知变量 / 空模板；必需变量在启用时检查）。 */
    @Synchronized fun saveVersion(t: PromptTask, promptId: String, text: String, basic: BasicOptions = BasicOptions()): Pair<PromptVersion?, TemplateCheck> {
        val c = TemplateEngine.check(t, text); if (c !is TemplateCheck.Ok) return null to c
        val l = h(t); val name = l.lastOrNull { it.promptId == promptId && !it.builtin }?.name ?: "我的提示词"
        val v = PromptVersion(t, (l.maxOfOrNull { it.version } ?: 0) + 1, text, builtin = false, basic = basic, validated = false, promptId = promptId, name = name)
        l += v; return v to c
    }
    /** 在内置上直接改了再保存：新建一条提示词，第一版就是这段文字。 */
    @Synchronized fun saveAsNewPrompt(t: PromptTask, name: String, text: String, basic: BasicOptions = BasicOptions()): Pair<PromptVersion?, TemplateCheck> {
        val c = TemplateEngine.check(t, text); if (c !is TemplateCheck.Ok) return null to c
        val l = h(t)
        val v = PromptVersion(t, (l.maxOfOrNull { it.version } ?: 0) + 1, text, builtin = false, basic = basic, validated = false, promptId = "p" + System.nanoTime().toString(36) + l.size,
            name = name.trim().ifBlank { "我的提示词 " + (customPrompts(t).size + 1) })
        l += v; return v to c
    }
    @Synchronized fun rename(t: PromptTask, promptId: String, name: String): Boolean {
        val n = name.trim(); if (n.isEmpty()) return false
        val l = h(t); var any = false
        for (i in l.indices) if (!l[i].builtin && l[i].promptId == promptId) { l[i] = l[i].copy(name = n); any = true }
        return any
    }
    /** 删掉一条自定义提示词（全部版本）；正在用的话退回内置。内置删不掉。 */
    @Synchronized fun deletePrompt(t: PromptTask, promptId: String): Boolean {
        val l = h(t); val wasActive = active(t).let { !it.builtin && it.promptId == promptId }
        val removed = l.removeAll { !it.builtin && it.promptId == promptId }
        if (wasActive) active[t] = builtin(t).version
        return removed
    }
    /** 删掉一个版本；正在用的话退回内置。内置删不掉。 */
    @Synchronized fun deleteVersion(t: PromptTask, version: Int): Boolean {
        val l = h(t); val v = l.firstOrNull { it.version == version } ?: return false
        if (v.builtin) return false
        val wasActive = active(t).version == version
        l.remove(v); if (wasActive) active[t] = builtin(t).version
        return true
    }
    /** 启用（带原因）：null = 成功；否则是不能启用的原因（缺必需变量 / 未试运行 / 模板有问题）。 */
    @Synchronized fun tryActivate(t: PromptTask, version: Int): String? {
        val v = h(t).firstOrNull { it.version == version } ?: return "找不到这个版本"
        if (v.builtin) { active[t] = v.version; return null }
        when (val c = TemplateEngine.check(t, v.text)) { TemplateCheck.Ok -> {}; is TemplateCheck.UnknownVars -> return "有不认识的变量：" + c.vars.joinToString("、") { "{{" + it + "}}" }; is TemplateCheck.Invalid -> return c.reason }
        val miss = TemplateEngine.missingRequired(t, v.text)
        if (miss.isNotEmpty()) return "缺少必需的变量：" + miss.sorted().joinToString("、") { "{{" + it + "}}" } + "，补上后才能启用"
        if (!v.validated) return "需先试运行通过"
        active[t] = version; return null
    }

    @Synchronized fun export(): List<String> = history.values.flatten().filter { !it.builtin }.map { kotlinx.serialization.json.Json.encodeToString(PromptVersion.serializer(), it) } + active.map { "active:${it.key.name}=${it.value}" }
    /** 逐行导入：坏行（旧版本 / 未知任务 / 格式不对）跳过，不影响其它行；生效版本指向不存在的版本时忽略。 */
    @Synchronized fun import(lines: List<String>) {
        val acts = ArrayList<Pair<PromptTask, Int>>()
        lines.forEach { l -> runCatching {
            if (l.startsWith("active:")) { val (k, v) = l.removePrefix("active:").split("=", limit = 2); acts += PromptTask.valueOf(k.trim()) to v.trim().toInt() }
            else { val p = PromptJson.decodeFromString(PromptVersion.serializer(), l); if (!p.builtin) { val hh = h(p.task); if (hh.none { it.version == p.version }) hh += p } }
        } }
        acts.forEach { (t, v) -> if (h(t).any { it.version == v }) active[t] = v }
    }
}
private val PromptJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

/** 历史批改记录：带模板版本，启用/回退模板不重写历史与人工笔记。 */
@Serializable data class CritiqueRecord(val id: String, val templateVersion: Int, val summary: String, val userNote: String = "")
