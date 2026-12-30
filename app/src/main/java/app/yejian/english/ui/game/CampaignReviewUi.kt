package app.yejian.english.ui.game

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.yejian.english.AppState
import app.yejian.english.ai.CachedImage
import app.yejian.english.domain.game.*
import app.yejian.english.game.GameScreen
import app.yejian.english.game.PlayRequest
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CampaignPreviewSettings(state: AppState) {
    val prefs by state.game.prefs.collectAsState()
    val enabled = prefs.entry != EntryMode.DIRECT
    SettingsGroup("拼写闯关") {
        SwitchRow("闯关前显示单词", if (enabled) "点关卡先看本关词表" else "点关卡直接挑战，仍可手动查看关卡详情", enabled) { show ->
            state.game.updatePrefs { it.copy(entry = if (show) EntryMode.ALWAYS else EntryMode.DIRECT) }
        }
        if (enabled) {
            GroupDivider()
            SwitchRow("仅首次显示", "已有成绩的关卡直接开始", prefs.entry == EntryMode.FIRST) { first ->
                state.game.updatePrefs { it.copy(entry = if (first) EntryMode.FIRST else EntryMode.ALWAYS) }
            }
        }
    }
}

internal fun enterLevel(state: AppState, list: SavedList, index: Int) {
    val progress = state.game.progressOf(list.id)
    if (!progress.unlocked(index) || index !in 0 until list.levelCount) return
    val mode = state.game.prefs.value.entry
    if (mode == EntryMode.ALWAYS || (mode == EntryMode.FIRST && index !in progress.best)) {
        state.game.go(GameScreen.Preview(list.id, index))
        state.game.playing.value = null
    } else startCampaignLevel(state, list, index)
}

private fun ruleLine(s: GameSettings): String {
    val lives = if (s.infiniteLives) "无限生命" else "${s.lives} 颗心"
    return "下落 ${kotlin.math.round(s.fallSec * 10) / 10} 秒 · 同屏 ${s.maxOnScreen} 词 · $lives" +
        if (s.timer == TimerMode.COUNTDOWN) " · 限时 ${s.countdownSec} 秒" else ""
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CampaignControls(state: AppState, index: Int) {
    val prefs by state.game.prefs.collectAsState()
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("闯关难度 · " + prefs.difficulty.title, color = LocalYejian.current.text, fontWeight = FontWeight.SemiBold)
            Caption(ruleLine(prefs.levelRules(index, 10)))
        }
        TextButton({ open = true }) { Text("调整") }
    }
    if (!open) return
    var draft by remember { mutableStateOf(prefs) }
    val custom = draft.customLevel
    fun change(next: GameSettings) { draft = draft.copy(customLevel = next) }
    AlertDialog(onDismissRequest = { open = false }, containerColor = LocalYejian.current.surface,
        title = { Text("闯关难度") }, text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Caption("适用于全部词单，保留星级和进度。")
                Text("难度", modifier = Modifier.padding(top = 10.dp), fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Difficulty.entries.forEach { d -> YChip(d.title, draft.difficulty == d) { draft = draft.copy(difficulty = d) } }
                }
                Caption(ruleLine(draft.levelRules(index, 10)))
                if (draft.difficulty != Difficulty.CUSTOM) {
                    Caption(if (draft.difficulty == Difficulty.AUTO) "关数越高，下落越快。生命数沿用全局设置。" else "速度固定，生命数沿用全局设置。")
                } else {
                    SliderRow("下落时长", custom.fallSec, 3f..35f, 31, "${custom.fallSec.toInt()} 秒") { change(custom.copy(fallSec = it)) }
                    SliderRow("出词间隔", custom.spawnSec, 1f..10f, 8, "${custom.spawnSec.toInt()} 秒") { change(custom.copy(spawnSec = it)) }
                    SliderRow("同屏上限", custom.maxOnScreen.toFloat(), 1f..6f, 4, "${custom.maxOnScreen} 个") { change(custom.copy(maxOnScreen = it.toInt())) }
                    SwitchRow("无限生命", "自定义生命优先于全局设置", custom.infiniteLives) { change(custom.copy(infiniteLives = it)) }
                    if (!custom.infiniteLives) SliderRow("生命", custom.lives.toFloat(), 1f..10f, 8, "${custom.lives} 颗") { change(custom.copy(lives = it.toInt())) }
                    SliderRow("配图比例", custom.imagePct.toFloat(), 0f..100f, 99, "${custom.imagePct}%") { change(custom.copy(imagePct = it.toInt())) }
                    SliderRow("漏词重出", custom.repeatWrong.toFloat(), 0f..5f, 4, "${custom.repeatWrong} 次") { change(custom.copy(repeatWrong = it.toInt())) }
                    SwitchRow("首字母提示", null, custom.hintFirst) { change(custom.copy(hintFirst = it)) }
                    SwitchRow("倒计时", null, custom.timer == TimerMode.COUNTDOWN) { change(custom.copy(timer = if (it) TimerMode.COUNTDOWN else TimerMode.NONE)) }
                    if (custom.timer == TimerMode.COUNTDOWN) SliderRow("限时", custom.countdownSec.toFloat(), 10f..600f, 589, "${custom.countdownSec} 秒") { change(custom.copy(countdownSec = it.toInt())) }
                }
            }
        }, confirmButton = { TextButton({ state.game.updatePrefs { it.copy(difficulty = draft.difficulty, customLevel = draft.customLevel) }; open = false }) { Text("保存") } },
        dismissButton = { TextButton({ open = false }) { Text("取消") } })
}

@Composable
internal fun PictureLayer(state: AppState, im: CachedImage?, close: () -> Unit) {
    var comparing by remember { mutableStateOf(false) }
    if (im == null && !comparing) return
    val c = LocalYejian.current
    Dialog(
        // 返回键交给内部的 BackHandler，避免对比页或正在处理的图片被提前关闭。
        onDismissRequest = { if (comparing) { comparing = false; state.imagePacks.compare.value = null } },
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val view = androidx.compose.ui.platform.LocalView.current
        SideEffect {
            (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let { w ->
                w.setDimAmount(0f)
                w.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
            }
        }
        CompositionLocalProvider(LocalContentColor provides c.text) {
            if (comparing) {
                Surface(Modifier.fillMaxSize(), color = c.bg) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
                        PackCompareScreen(state) { comparing = false; state.imagePacks.compare.value = null }
                    }
                }
            } else im?.let {
                ImageActionSheet(state, it, onDismiss = close, onChanged = {}, inlineCompare = { comparing = true }, inDialog = true)
            }
        }
    }
}

@Composable
private fun WordLine(state: AppState, word: GameWord, im: CachedImage?, status: String,
                     bad: Boolean, detail: String, picture: (CachedImage) -> Unit, open: () -> Unit) {
    val c = LocalYejian.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface)
        .clickable(onClick = open).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (im != null) key(im.key, im.at) {
                BytesThumb(im.key + im.at, 52.dp, onClick = { picture(im) }) { state.gameImageCache.bytes(im.key) }
            } else Box(Modifier.size(52.dp).background(c.track, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                Text(word.word.take(1).uppercase(), fontFamily = FontFamily.Serif, fontSize = 23.sp, color = c.text2)
            }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(word.word, style = MaterialTheme.typography.titleMedium, color = c.text, fontWeight = FontWeight.Bold)
                Caption(word.zh.ifBlank { "暂无释义" })
                Text(status, style = MaterialTheme.typography.labelMedium, color = if (bad) c.warn else c.text2)
            }
            IconActionButton(Icons.Default.PlayArrow, "朗读 " + word.word) { state.speak(word.word) }
        }
        if (detail.isNotBlank()) Caption(detail, Modifier.padding(top = 6.dp))
    }
}

@Composable
internal fun StudyCards(state: AppState, words: List<GameWord>, initial: Int, images: Map<String, CachedImage>,
                       picture: (CachedImage) -> Unit, close: () -> Unit, action: String, start: () -> Unit) {
    val pager = rememberPagerState(initialPage = initial.coerceIn(words.indices)) { words.size }
    val scope = rememberCoroutineScope()
    val prefs by state.game.prefs.collectAsState()
    var hide by remember { mutableIntStateOf(0) }
    val page = pager.settledPage
    LaunchedEffect(page, prefs.autoRead) { if (prefs.autoRead) state.speak(words[page].word) }
    GameSubPage("预习 · ${page + 1} / ${words.size}", close) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("全部显示", "隐藏英文", "隐藏中文").forEachIndexed { i, label -> YChip(label, hide == i) { hide = i } }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Caption("自动朗读", Modifier.weight(1f))
            Switch(prefs.autoRead, { on -> state.game.updatePrefs { it.copy(autoRead = on) } }, colors = ySwitchColors())
        }
        HorizontalPager(pager, Modifier.weight(1f)) { i ->
            val word = words[i]
            var reveal by remember(hide, page) { mutableStateOf(false) }
            val showEn = hide != 1 || reveal
            val showZh = hide != 2 || reveal
            var generated by remember(word.key) { mutableStateOf<CachedImage?>(null) }
            val packVersion by state.imagePacks.version.collectAsState()
            val prepState by state.game.prep.state.collectAsState()
            val live by produceState(images[word.key], word.key, images, packVersion, prepState.drawDone, prepState.running, prepState.run, generated) {
                value = withContext(Dispatchers.IO) { previewWordImage(state, word) }
            }
            val im = live
            Column(Modifier.fillMaxSize().padding(vertical = 12.dp, horizontal = 2.dp)
                .clip(RoundedCornerShape(26.dp)).background(LocalYejian.current.surface)
                .verticalScroll(rememberScrollState()).padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                if (im != null) key(im.key, im.at) {
                    BytesThumb(im.key + im.at, 196.dp, onClick = { picture(im) }) { state.gameImageCache.bytes(im.key) }
                }
                if (im == null) {
                    Caption(if (showEn) word.pos.ifBlank { "单词预习" } else "回想英文拼写")
                    WordPictureControl(state = state, word = word, thumbSize = 64.dp, onOpenPicture = picture,
                        onGenerated = { generated = it })
                }
                Text(if (showEn) word.word else "••••", fontFamily = FontFamily.Serif,
                    fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                if (showEn) state.dict.lookup(word.word).firstOrNull()?.phonetic?.takeIf { it.isNotBlank() }?.let { Caption(it) }
                Text(if (showZh) word.zh.ifBlank { "暂无释义" } else "••••", textAlign = TextAlign.Center)
                if (showEn && showZh && word.example.isNotBlank()) Caption(word.example)
                if (hide != 0) TextButton({ reveal = !reveal }) { Text(if (reveal) "收起答案" else "显示答案") }
                TextButton({ state.speak(word.word) }) { Text("朗读单词") }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ scope.launch { pager.animateScrollToPage(page - 1) } }, enabled = page > 0) { Text("上一个") }
            PrimaryButton(action, Modifier.weight(1f)) { start() }
            TextButton({ scope.launch { pager.animateScrollToPage(page + 1) } }, enabled = page < words.lastIndex) { Text("下一个") }
        }
    }
}


internal fun previewWordImage(state: AppState, word: GameWord): CachedImage? {
    val cache = state.gameImageCache
    cache.find(word)?.let(cache::get)?.let { return it }
    val filled = state.fillGameMeanings(listOf(word)).firstOrNull() ?: word
    return if (filled.key != word.key) cache.find(filled)?.let(cache::get) else null
}

@Composable
private fun wordPictures(state: AppState, words: List<GameWord>): Map<String, CachedImage> {
    val version by state.imagePacks.version.collectAsState()
    val prep by state.game.prep.state.collectAsState()
    val data by produceState(emptyMap<String, CachedImage>(), words, version, prep.drawDone, prep.running, prep.run) {
        value = withContext(Dispatchers.IO) {
            words.mapNotNull { w -> previewWordImage(state, w)?.let { w.key to it } }.toMap()
        }
    }
    return data
}

@Composable
private fun Metrics(vararg values: Pair<String, String>) {
    val c = LocalYejian.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface).padding(vertical = 14.dp)) {
        values.forEach { (label, value) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(value, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, color = c.text)
                Caption(label)
            }
        }
    }
}

@Composable
internal fun LevelPreview(state: AppState, screen: GameScreen.Preview) {
    val list = state.game.list(screen.listId)
    val i = screen.index
    val progress = state.game.progressOf(screen.listId)
    if (list == null || i !in 0 until list.levelCount || !progress.unlocked(i)) {
        LaunchedEffect(screen) { state.game.go(GameScreen.Lists) }
        return
    }
    val prefs by state.game.prefs.collectAsState()
    val words = remember(list, i) { state.fillGameMeanings(Rounds.level(list.words, list.levelSize, i)) }
    val images = wordPictures(state, words)
    var picture by remember { mutableStateOf<CachedImage?>(null) }
    var study by remember { mutableIntStateOf(-1) }
    var confirm by remember { mutableStateOf(false) }
    val prep by state.game.prep.state.collectAsState()
    val mastered = words.count { state.game.localSpell(list.id).isMastered(it.key) }
    val missing = words.filter { it.key !in images }
    fun start() {
        state.game.go(GameScreen.Map(list.id))
        startCampaignLevel(state, list, i)
    }
    Box(Modifier.fillMaxSize()) {
        if (study >= 0) StudyCards(state, words, study, images, { picture = it }, { study = -1 }, "开始闯关", ::start)
        else GameSubPage("第 ${i + 1} 关", { state.game.go(GameScreen.Map(list.id)) }) {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    val best = progress.bestAccuracy[i]?.let { " · 最佳正确率 ${(it * 100).toInt()}%" }.orEmpty()
                    Caption(list.name + " · " + (progress.stars[i] ?: 0) + " 星" + best)
                    Spacer(Modifier.height(10.dp))
                    Metrics("本关" to words.size.toString(), "已掌握" to mastered.toString(),
                        "未掌握" to (words.size - mastered).toString(), "有配图" to images.size.toString())
                    CampaignControls(state, i)
                    if (prep.running) PrepProgressLines(prep)
                    else if (missing.isNotEmpty()) {
                        if (state.gameImageConfigured()) SecondaryButton("补齐本关缺图（${missing.size}）", Modifier.fillMaxWidth()) { confirm = true }
                        else Caption("未配置生图模型，缺图时使用中文卡。")
                    }
                    Caption("点单词预习，点图片更换配图。", Modifier.padding(top = 8.dp))
                }
                itemsIndexed(words) { j, w ->
                    WordLine(state, w, images[w.key], if (state.game.localSpell(list.id).isMastered(w.key)) "已掌握" else "待练习",
                        false, "", { picture = it }) { study = j }
                    AddHardWord(state,w)
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("预习单词", Modifier.weight(1f)) { study = 0 }
                PrimaryButton("开始闯关", Modifier.weight(1f)) { start() }
            }
        }
        PictureLayer(state, picture) { picture = null }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("补齐本关缺图？") },
        text = { Text("待检查 ${missing.size} 个词，跳过已有图和不适合配图的词。生成和重试可能产生费用。") },
        confirmButton = { TextButton({ confirm = false; state.tasks.enqueue(state.game.prep,missing,prefs.forceImages,prefs.abstractImages,"第 ${i+1} 关补图") }) { Text("确认生成") } },
        dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
}

@Composable
internal fun CampaignResults(state: AppState, req: PlayRequest, r: GameResult, exit: () -> Unit) {
    val c = LocalYejian.current
    val meta = req.meta
    val plan=state.game.plans.collectAsState().value[meta.listId]
    val list = state.game.list(meta.listId)
    val i = meta.levelIndex
    val practice = meta.mode == SessionMeta.MODE_WRONG
    val win = r.cleared && r.stars > 0
    val next = !practice && win && list != null && i + 1 < list.levelCount
    val quit = r.outcome == "QUIT"
    val heading = when {
        quit -> "本局已结束"
        r.outcome == "TIME_UP" -> "时间到"
        practice -> "练习完成"
        win -> "通关！"
        r.cleared -> "还差 ${60 - (r.accuracy * 100).toInt()} 个百分点"
        else -> "生命耗尽"
    }
    val stats = remember(r) { r.perWord.associateBy { it.key } }
    val wrong = r.wrongWords
    val good = req.words.filter { (stats[it.key]?.correct ?: 0) > 0 && (stats[it.key]?.wrong ?: 0) == 0 }
    val unanswered = req.words.filter { it.key !in stats }
    val groups = listOf(req.words, wrong, good, unanswered)
    var tab by remember(r) { mutableIntStateOf(if (!win && wrong.isNotEmpty()) 1 else 0) }
    val shown = groups[tab]
    val images = wordPictures(state, req.words)
    var picture by remember { mutableStateOf<CachedImage?>(null) }
    var study by remember { mutableIntStateOf(-1) }
    var added by remember(state.cardFailures.collectAsState().value) { mutableStateOf<Int?>(null) }
    val scroll = rememberLazyListState()
    LaunchedEffect(tab) { scroll.scrollToItem(0) }
    fun train() {
        state.game.playing.value = PlayRequest(wrong, mistakeSettings(req.settings),
            SessionMeta(SessionMeta.MODE_WRONG, "错词练习", meta.listId, i, System.currentTimeMillis()))
    }
    fun mainAction() {
        if(plan!=null && meta.mode=="plan" && win) {
            exit()
            state.game.go(GameScreen.Plans(plan.id))
        }
        else if (plan != null && meta.mode == "plan" && i in plan.levels.indices) restartPlanLevel(state, plan.id, i, req)
        else if (list == null) state.game.playing.value = req.copy(nonce = System.nanoTime(), resume = null)
        else if (next) enterLevel(state, list, i + 1)
        else startCampaignLevel(state, list, i)
    }
    val primary = when { plan!=null && win && meta.mode=="plan" -> "继续计划"; next -> "下一关"; list == null -> "再练一遍"; practice -> "回原关挑战"; win -> "再玩一次"; else -> "再次挑战" }
    Box(Modifier.fillMaxSize().background(c.bg).safeDrawingPadding().padding(horizontal = 20.dp)) {
        if (study >= 0) StudyCards(state, shown, study, images, { picture = it }, { study = -1 },
            if (tab == 1) "只练错词" else primary) { if (tab == 1) train() else mainAction() }
        else Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f), state = scroll, verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 12.dp)) {
                item {
                    Caption(if(plan!=null) meta.title else if (practice) "错词练习 · 不计闯关星级" else "${list?.name ?: meta.title} · 第 ${i + 1} 关")
                    Text(heading, fontSize = 28.sp, color = c.text, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 6.dp))
                    if (!practice && !quit) {
                        val stars = remember(r) { List(3) { androidx.compose.animation.core.Animatable(0f) } }
                        LaunchedEffect(r) {
                            stars.take(r.stars).forEach { it.animateTo(1f, androidx.compose.animation.core.tween(220)) }
                        }
                        Stars(r.stars, stars.map { it.value }, GamePalette(c.isDark), big = false)
                    }
                    val failures = list?.let { state.game.progressOf(it.id).failures[i] } ?: 0
                    if (!practice && !win && !quit) Caption(when {
                        failures >= 2 -> "连续 $failures 次未过关，建议在关卡地图调慢速度，再试一次。"
                        r.cleared -> "正确率达到 60% 可获得一星。"
                        else -> "漏接 ${r.missed} 次 · 拼错 ${r.wrongSubmits} 次，未作答的词不算错。"
                    })
                    Spacer(Modifier.height(12.dp))
                    Metrics("正确率" to "${(r.accuracy * 100).toInt()}%", "得分" to r.score.toString(),
                        "连击" to "×${r.maxCombo}", "用时" to fmtDuration(r.durationMs))
                    val unclear = r.wrongSubmits - r.mistakes.values.sumOf { it.count }
                    if (unclear > 0) Caption("有 $unclear 次提交无法判断目标词，只计入本局错误次数。")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("全部", "错词", "正确", "未答").forEachIndexed { j, name ->
                            YChip("$name ${groups[j].size}", tab == j) { tab = j }
                        }
                    }
                    if (shown.isEmpty()) Caption("本组没有单词")
                    else Caption("点单词查看详情，点配图可更换。")
                }
                itemsIndexed(shown) { j, w ->
                    val outcome = stats[w.key]
                    val typed = r.mistakes[w.key]
                    val bad = outcome?.wrong ?: 0
                    val missed = bad - (typed?.count ?: 0)
                    val label = when {
                        bad > 0 -> "错 $bad 次 · 累计 ${plan?.stat(w.answer)?.wrong ?: list?.let { state.game.localSpell(it.id).get(w.key)?.wrong } ?: bad} 次"
                        w.key in r.timedOut -> "时间到，未完成"
                        outcome == null -> "未作答"
                        else -> "正确 ${outcome.correct} 次"
                    }
                    val detail = listOfNotNull(typed?.let {
                        "输入 ${it.typed} · " + (spellingReason(it.typed, w.answer) ?: "请核对拼写")
                    }, if (missed > 0) "漏接 $missed 次" else null).joinToString(" · ")
                    WordLine(state, w, images[w.key], label, bad > 0, detail, { picture = it }) { study = j }
                    if(plan!=null) PlanPin(state,plan,w.answer)
                    else AddHardWord(state,w)
                }
                if (wrong.isNotEmpty()) item {
                    SecondaryButton(added?.let { "已加入全部空间的闪卡（$it 张）" } ?: "错词加入闪卡", Modifier.fillMaxWidth(), enabled = added == null) {
                        added = state.addGameWordsToCards(wrong)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (wrong.isNotEmpty()) SecondaryButton("只练错词", Modifier.weight(1f)) { train() }
                PrimaryButton(primary, Modifier.weight(1f)) { mainAction() }
            }
            TextButton({ exit(); if (list != null) state.game.go(GameScreen.Map(list.id)) }, Modifier.fillMaxWidth()) {
                Text(if (list != null) "返回关卡地图" else "返回游戏", color = c.text2)
            }
        }
        PictureLayer(state, picture) { picture = null }
    }
}

/**
 * 计划模式某一关未通关后「再练一遍」：和从关卡地图重新开始这一关一样，
 * 按当天的复习规则重新计算本关的词（复习词不写进关卡）。暂停存档仍在时不重开。
 */
internal fun restartPlanLevel(state: AppState, planId: String, i: Int, req: PlayRequest) {
    val p = state.game.plans.value[planId] ?: return
    if (i !in p.levels.indices) return
    if (state.game.planSessions.value[planId] != null) {
        state.game.playing.value = null
        state.game.go(GameScreen.Plans(planId))
        return
    }
    val now = state.game.now()
    val items = planLevelWords(p, i, now)
    if (items.isEmpty()) return
    state.game.savePlan(p.start(i, now))
    state.game.playing.value = req.copy(
        words = items,
        meta = req.meta.copy(startedAt = now),
        resume = null,
        nonce = System.nanoTime(),
    )
}

/** 与 PlanScreen 开局 launch() 相同的取词方式：p.keys(i, now) 去重后取词，并标出新词。 */
internal fun planLevelWords(p: StudyPlan, i: Int, now: Long): List<GameWord> =
    p.keys(i, now).distinct().mapNotNull { k -> p.words[k]?.w?.copy(isNew = p.stat(k).last == 0L) }
