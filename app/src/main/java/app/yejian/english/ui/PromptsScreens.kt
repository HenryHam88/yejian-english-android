package app.yejian.english.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.domain.prompts.*
import app.yejian.english.ui.theme.LocalYejian

/**
 * 设置 → 提示词（v1.0.19）：每个任务可以新建自己的提示词（空白 / 复制内置），起名字、存多个版本；
 * 选一个版本启用，或者恢复内置；自己的提示词和版本可以改名、删除（内置删不掉）。启用前检查必需变量。
 * 稳定性：所有读写都走加锁的 PromptCenter；页面状态只存任务、选中的提示词 id 和对话框，任何一项失效都回落到内置，不会抛异常。
 */
@Composable
fun PromptsScreen(state: AppState, onBack: () -> Unit) {
    val c = LocalYejian.current
    var task by remember { mutableStateOf<PromptTask?>(null) }
    var advanced by remember { mutableStateOf(false) }
    val picture = task == PromptTask.GAME_IMAGE_STYLE || task == PromptTask.GAME_DETECT
    fun back() { if (advanced) advanced = false else if (task != null) task = null else onBack() }
    androidx.activity.compose.BackHandler(enabled = task != null) { back() }
    var tick by remember { mutableIntStateOf(0) }
    // 选中的提示词和提示文字放在外层：保存 / 启用后编辑区重建也不丢
    val selIds = remember { mutableStateMapOf<PromptTask, String>() }
    val notes = remember { mutableStateMapOf<PromptTask, String>() }
    val homeScroll = rememberScrollState()
    val scroll = if (task == null) homeScroll else key(task, advanced) { rememberScrollState() }
    Column(Modifier.verticalScroll(scroll)) {
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ back() },
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(999.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(999.dp)).padding(horizontal = 6.dp)) {
                Text("← 返回", color = c.text, fontWeight = FontWeight.SemiBold) }
        }
        val t = task
        if (t == null) {
            PageTitle("提示词")
            ModeHint("内置模板始终可恢复", "每个任务都可以新建自己的提示词（空白或复制内置），存多个版本，选一个启用；只允许白名单变量，按纯文本替换，并始终保留防泄题约束。")
            PromptTask.entries.groupBy { it.group }.forEach { (g, ts) ->
                SettingsGroup(g) {
                    ts.forEachIndexed { i, x -> val a = state.prompts.active(x)
                        if (i > 0) GroupDivider()
                        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { task = x }.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(Icons.Default.Edit, x.zh); Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(x.zh, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = c.text)
                                Caption("当前：" + if (a.builtin) "内置" else (a.name.ifBlank { "我的提示词" } + " · v" + a.version)) }
                            Pill(if (a.builtin) "内置" else "v" + a.version, if (a.builtin) Tone.ACCENT else Tone.STRONG)
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.text2.copy(alpha = 0.75f), modifier = Modifier.size(20.dp))
                        } }
                } }
        } else if (picture && !advanced) {
            PictureChoices(state, t, tick, { advanced = true }) {
                selIds.remove(t)
                notes.remove(t)
                state.savePrompts()
                tick++
            }
        } else key(t, tick) { PromptTaskEditor(state, t, selIds, notes, onChanged = { tick++ }) }
    }
}

@Composable
private fun PromptTaskEditor(state: AppState, t: PromptTask, selIds: MutableMap<PromptTask, String>, notes: MutableMap<PromptTask, String>, onChanged: () -> Unit) {
    val c = LocalYejian.current
    val pc = state.prompts
    val picTask = t == PromptTask.GAME_IMAGE_STYLE || t == PromptTask.GAME_DETECT
    val active = pc.active(t)
    val customs = pc.customPrompts(t)
    // 选中的提示词：默认是当前生效的那条；它被删掉了就回到内置
    var selId by MapVar(selIds, t) { if (active.builtin) "" else active.promptId }
    val sel = customs.firstOrNull { it.id == selId }
    if (selId.isNotEmpty() && sel == null) selIds[t] = ""
    val latest = sel?.versions?.lastOrNull()
    val IPT = app.yejian.english.domain.game.ImagePromptTemplate
    val rawBase = latest?.text ?: (if (active.builtin) active.text else pc.builtin(t).text)
    // v1.0.21：生图提示词——旧版只写画风的版本展开成完整模板显示（保存后成为完整模板）
    val baseText = if (t == PromptTask.GAME_IMAGE_STYLE) IPT.editable(rawBase) else rawBase
    val legacyStyleOnly = t == PromptTask.GAME_IMAGE_STYLE && latest != null && latest.text.isNotBlank() && !IPT.isTemplate(latest.text)
    var tf by remember(selId) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(baseText)) }
    val text = tf.text
    var note by NoteVar(notes, t)
    var style by remember(selId) { mutableStateOf(latest?.basic?.style ?: active.basic.style) }
    var dialog by remember { mutableStateOf<String?>(null) } // "new-blank" / "new-copy" / "rename" / "delete"
    fun save() = state.savePrompts()

    PageTitle(t.zh)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Caption("当前生效：" + if (active.builtin) "内置" else (active.name.ifBlank { "我的提示词" } + " · v" + active.version), Modifier.weight(1f))
        Pill(if (active.builtin) "内置模板" else "自定义 v" + active.version, if (active.builtin) Tone.ACCENT else Tone.STRONG)
    }
    if (t.required.isNotEmpty()) Caption("必需变量：" + t.required.sorted().joinToString("、") { "{{" + it + "}}" })
    if (t == PromptTask.GAME_IMAGE_STYLE) Caption("必需变量：{{word}} 或 {{sense}}（至少一个）")
    if (legacyStyleOnly) Caption("这个版本原来只写了画风，下面已展开成完整的生图提示词（画风放在开头）。" + (if (sel != null && !active.builtin && active.promptId == sel.id) "它正在用于配图，内容和以前一样。" else "保存为新版本后会存成完整模板。"))
    // v1.0.21：配图画风——保存了自定义版本但没启用时说清楚（保存不等于启用；启用前要先试运行通过）
    if (t == PromptTask.GAME_IMAGE_STYLE) {
        val customsAll = customs.flatMap { it.versions }.sortedByDescending { it.version }
        val newest = customsAll.firstOrNull()
        if (newest != null && PicturePresets.styles.none { it.text == newest.text } && newest.version != active.version && (active.builtin || newest.version > active.version)) {
            Warn("已保存 v" + newest.version + "，但还没启用：现在配图仍用「" + (if (active.builtin) "内置" else active.name.ifBlank { "我的提示词" } + " · v" + active.version) + "」画风。" +
                (if (newest.validated) "点下面「启用」（旧版本在版本列表里点「启用此版本」）后才会生效。" else "先选中它，点「检查已保存版本」，再点「启用」，之后才会生效。"))
        } else if (!active.builtin) Caption("配图正在使用这个自定义画风。已有的图不会自动变，要在「单词配图」里重新生成或「用新提示词重画全部」。")
    }

    SectionHeader("我的提示词")
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        YChip("内置", sel == null) { selId = ""; note = null }
        customs.forEach { p -> YChip(p.name, sel?.id == p.id) { selId = p.id; note = null } }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QuietButton("新建（空白）") { dialog = "new-blank" }
        QuietButton("新建（复制内置）") { dialog = "new-copy" }
        if (sel != null) { QuietButton("改名") { dialog = "rename" }; QuietButton("删除这条") { dialog = "delete" } }
    }

    // 新建 / 改名 / 删除：直接在按钮下面展开一张小卡片（不弹窗，快速连点也不会叠出多个窗口）
    when (val d = dialog) {
        "new-blank", "new-copy", "rename" -> key(d) { NamePanel(if (d == "rename") "改名" else if (d == "new-copy") "新建（复制内置）" else "新建（空白）",
            initial = if (d == "rename") sel?.name.orEmpty() else "我的提示词 " + (customs.size + 1), onDismiss = { dialog = null }) { name ->
            dialog = null
            if (d == "rename") { sel?.let { pc.rename(t, it.id, name) } } else { val v = pc.createPrompt(t, name, fromBuiltin = d == "new-copy"); selId = v.promptId }
            save(); onChanged() } }
        "delete" -> if (sel == null) dialog = null else YCard(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text("删除「" + sel.name + "」？", style = MaterialTheme.typography.titleMedium)
            Caption("这条提示词的全部版本都会删掉；正在用的话退回内置。")
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                YButton("确认删除", kind = ButtonKind.DESTRUCTIVE, compact = true) { dialog = null; pc.deletePrompt(t, sel.id); selId = ""; save(); onChanged() }
                QuietButton("取消") { dialog = null } } }
        else -> {}
    }

    if (t != PromptTask.GAME_IMAGE_STYLE && t != PromptTask.GAME_DETECT) {
        SectionHeader("基础")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Style.entries.forEach { s -> YChip(s.zh, style == s) { style = s } } }
    }
    SectionHeader("高级")
    if (t.vars.isNotEmpty()) {
        if (t == PromptTask.GAME_IMAGE_STYLE) ModeHint("点变量插入到光标处", "整段生图提示词都在这里，程序不会另外加内容。用单独一行「@@段名」分段：@@有画面说明 / @@无画面说明 是两种情况下发给模型的整段文字；@@画风 是 {{style}}；@@短语规则、@@形容词规则、@@动词规则、@@名词规则 按词性填进 {{pos_rule}}；@@抽象规则 填进 {{abstract_rule}}；@@动词补充 填进 {{verb_action}}；@@词性片段 填进 {{pos_clause}}；@@句末空格 / @@句末句号 填进 {{scene_end}}。@@ 行本身不会发给模型。")
        else         ModeHint("点变量插入到光标处", "只能使用白名单变量，如 {sentence}、{word}；发送前按纯文本替换，不会执行任何脚本。")
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            t.vars.forEach { vn -> AssistChip({ val ins = "{{" + vn + "}}"; val cur = tf; val st = cur.selection.min.coerceIn(0, cur.text.length); val en = cur.selection.max.coerceIn(st, cur.text.length)
                tf = androidx.compose.ui.text.input.TextFieldValue(cur.text.substring(0, st) + ins + cur.text.substring(en), androidx.compose.ui.text.TextRange(st + ins.length)) }, { Text("{{" + vn + "}}", fontFamily = FontFamily.Monospace) }, Modifier.heightIn(min = 48.dp),
                colors = AssistChipDefaults.assistChipColors(containerColor = c.goldSoft, labelColor = c.text),
                border = BorderStroke(1.dp, c.gold.copy(alpha = 0.55f))) } }
    } else if (t == PromptTask.GAME_DETECT) Caption("这一项没有变量。整段文字原样发给模型，程序不会另外加内容。") else Caption("整段文字原样发给模型，程序不会另外加内容。")
    OutlinedTextField(tf, { tf = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 360.dp), shape = RoundedCornerShape(20.dp), colors = yFieldColors(),
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
    when (val chk = TemplateEngine.check(t, text)) {
        TemplateCheck.Ok -> TemplateEngine.missingRequired(t, text).let { miss -> if (miss.isEmpty()) YResultNote(true, "校验通过", Modifier.padding(top = 8.dp)) else Warn("缺少必需的变量：" + miss.sorted().joinToString("、") { "{{" + it + "}}" } + "（可以保存，补上后才能启用）") }
        is TemplateCheck.UnknownVars -> Warn("未知变量：" + chk.vars.joinToString()); is TemplateCheck.Invalid -> Warn(chk.reason) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PrimaryButton("保存为新版本") {
            // 在「内置」上保存：自动新建一条「我的提示词」
            val (nv, chk) = sel?.let { pc.saveVersion(t, it.id, text, BasicOptions(style = style)) } ?: pc.saveAsNewPrompt(t, "", text, BasicOptions(style = style))
            val id = nv?.promptId ?: selId
            note = if (nv != null) { selId = id; "已保存 v" + nv.version + "（待试运行）" } else "未保存：" + when (chk) { is TemplateCheck.UnknownVars -> "未知变量 " + chk.vars.joinToString(); is TemplateCheck.Invalid -> chk.reason; else -> "" }
            save(); if (nv != null) onChanged() }
        QuietButton("恢复内置") { pc.restoreBuiltin(t); save(); note = "已恢复内置"; onChanged() } }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val lv = latest
        QuietButton("预览" + (lv?.let { " v" + it.version } ?: "")) { note = runCatching {
            if (t == PromptTask.GAME_IMAGE_STYLE) {
                val apple = app.yejian.english.domain.game.GameWord("apple", "苹果", "n.")
                "有画面说明时：\n" + IPT.render(text, apple, "A red apple on a wooden table.") + "\n\n无画面说明时：\n" + IPT.render(text, apple, "")
            } else TemplateEngine.render(t, text, t.vars.associateWith { "‹" + it + " 示例›" }) }.getOrElse { "预览失败：" + it.message } }
        YButton(if (picTask) "检查已保存版本" else "试运行（替身）", kind = ButtonKind.SECONDARY) { if (lv == null || (picTask && text != baseText)) note = "先保存为新版本" else { pc.markTrialResult(t, lv.version, structureOk = TemplateEngine.check(t, lv.text) is TemplateCheck.Ok); note = if (picTask) "已检查文本格式，未调用模型" else "v" + lv.version + " 试运行结构合格，可启用"; save() } }
        PrimaryButton("启用") { note = if (lv == null || (picTask && text != baseText)) "先保存为新版本" else pc.tryActivate(t, lv.version)?.let { "不能启用：" + it } ?: run { save(); onChanged(); "已启用 v" + lv.version + if (picTask) "，已有图片不变" else "（缓存按版本隔离）" } } }
    note?.let { YResultNote(!it.startsWith("不能启用") && !it.startsWith("未保存") && !it.startsWith("先保存") && !it.startsWith("预览失败"), it, Modifier.padding(top = 10.dp)) }

    SectionHeader(if (sel != null) "「" + sel.name + "」的版本" else "版本")
    val rows = (sel?.versions.orEmpty().sortedByDescending { it.version }) + pc.builtin(t)
    SettingsGroup {
        rows.forEachIndexed { i, pv ->
            if (i > 0) GroupDivider()
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Default.Edit, "v" + pv.version, size = 38.dp); Spacer(Modifier.width(11.dp))
                Caption("v" + pv.version + (if (pv.builtin) " 内置" else "") + (if (pv.validated) " · 已验证" else " · 未试运行") + (if (active.version == pv.version) " · 当前" else ""), Modifier.weight(1f))
                Pill(when { active.version == pv.version -> "生效中"; pv.validated -> "已验证"; else -> "未试运行" },
                    when { active.version == pv.version -> Tone.STRONG; pv.validated -> Tone.ACCENT; else -> Tone.WARN })
                TextButton({ pc.tryActivate(t, pv.version)?.let { note = "不能启用：" + it } ?: run { save(); onChanged() } }, Modifier.heightIn(min = 48.dp)) { Text(if (t == PromptTask.GAME_IMAGE_STYLE && !pv.builtin && pv.version > active.version) "启用此版本" else "回滚到此", color = c.sage, fontWeight = FontWeight.SemiBold) }
                if (!pv.builtin) TextButton({ pc.deleteVersion(t, pv.version); save(); onChanged() }, Modifier.heightIn(min = 48.dp)) { Text("删除", color = c.danger) } }
        }
    }
    Spacer(Modifier.height(32.dp))

}

@Composable
private fun NamePanel(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    YCard(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(name, { name = it.take(30) }, singleLine = true, label = { Text("名字") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), shape = YFieldShape, colors = yFieldColors())
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("确定", enabled = name.isNotBlank()) { if (name.isNotBlank()) onOk(name.trim()) }
            QuietButton("取消", onClick = onDismiss) }
    }
}

private class MapVar<K>(private val m: MutableMap<K, String>, private val k: K, private val def: () -> String) {
    operator fun getValue(thisRef: Any?, p: kotlin.reflect.KProperty<*>): String = m[k] ?: def()
    operator fun setValue(thisRef: Any?, p: kotlin.reflect.KProperty<*>, v: String) { m[k] = v }
}
private class NoteVar<K>(private val m: MutableMap<K, String>, private val k: K) {
    operator fun getValue(thisRef: Any?, p: kotlin.reflect.KProperty<*>): String? = m[k]
    operator fun setValue(thisRef: Any?, p: kotlin.reflect.KProperty<*>, v: String?) { if (v == null) m.remove(k) else m[k] = v }
}

@Composable
private fun PictureChoices(state: AppState, task: PromptTask, tick: Int, advanced: () -> Unit, changed: () -> Unit) {
    val image = task == PromptTask.GAME_IMAGE_STYLE
    val pc = state.prompts
    val current = remember(task, tick) { pc.active(task) }
    val choices = PicturePresets.choices(task)
    val name = if (current.builtin) "原版" else choices.firstOrNull { it.text == current.text }?.title
        ?: current.name.ifBlank { "自定义" } + " · v" + current.version
    var selected by remember(task, tick) { mutableStateOf(choices.firstOrNull { it.text == current.text }) }
    var preview by remember(task) { mutableStateOf(false) }
    var message by remember(task) { mutableStateOf("") }
    PageTitle(if (image) "配图画风" else "出图检测")
    Caption(if (image) "选择单词图片的样子。已有图片保留，重新生成时才会换画风。"
        else "画图前，先判断能不能看图猜词。看不出来的词通常用中文卡。")
    SettingsGroup("正在使用 · " + name) {
        choices.forEachIndexed { i, option ->
            if (i > 0) GroupDivider()
            Row(Modifier.fillMaxWidth().clickable { selected = option; message = "" }
                .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(option.title, style = MaterialTheme.typography.titleMedium)
                    Caption(option.hint)
                }
                Spacer(Modifier.width(8.dp))
                RadioButton(selected == option, onClick = null)
            }
        }
    }
    if (!image) {
        Caption("只影响新的模型检测，已缓存的结果不会自动重查。")
        val prefs by state.game.prefs.collectAsState()
        Caption(when {
            prefs.forceImages -> "已开启全部出图，自动配图会跳过检测。"
            !state.gameTextConfigured() -> "尚未配置通用文本模型，当前使用本地规则。"
            else -> "先按本地规则过滤，再由通用文本模型判断。"
        })
        if (prefs.abstractImages) Caption("已开启抽象词配图，部分抽象词仍可用象征画面。")
    }
    Spacer(Modifier.height(12.dp))
    val pick = selected
    PrimaryButton(if (pick == null) "请先选择" else if (pick.text == current.text) "正在使用" else "使用「" + pick.title + "」",
        Modifier.fillMaxWidth(), enabled = pick != null && pick.text != current.text) {
        if (pick != null) {
            val error = PicturePresets.use(pc, task, pick)
            if (error == null) { changed(); message = "已使用「" + pick.title + "」" } else message = error
        }
    }
    if (message.isNotBlank()) Caption(message)
    Caption("选择和预览不调用模型，不会产生费用。")
    TextButton({ preview = !preview }) { Text(if (preview) "收起预览" else "预览提示词") }
    if (preview) {
        val raw = pick?.text ?: current.text
        YCard(Modifier.fillMaxWidth()) {
            if (image) {
                var word by remember { mutableStateOf("bank") }
                var sense by remember { mutableStateOf("河岸") }
                var brief by remember { mutableStateOf("") }
                @Composable fun field(label: String, value: String, change: (String) -> Unit) {
                    OutlinedTextField(value, change, label = { Text(label) }, modifier = Modifier.fillMaxWidth(),
                        shape = YFieldShape, colors = yFieldColors())
                }
                field("单词或短语", word) { word = it }
                field("中文含义", sense) { sense = it }
                field("画面说明（选填）", brief) { brief = it }
                Caption("根据以上示例拼出的生图请求")
                Text(app.yejian.english.domain.game.ImagePromptTemplate.render(raw,
                    app.yejian.english.domain.game.GameWord(word, sense), brief), style = MaterialTheme.typography.bodySmall)
            } else {
                Caption("检测规则 · 实际请求还会附上待判断的单词")
                Text(raw, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    TextButton(advanced) { Text("高级设置与历史版本") }
    if (!current.builtin) TextButton({
        pc.restoreBuiltin(task); changed(); message = "已恢复原版，自定义版本仍保留"
    }) { Text("恢复原版") }
    Spacer(Modifier.height(28.dp))
}
