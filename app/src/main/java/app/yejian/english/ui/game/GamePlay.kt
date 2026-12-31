package app.yejian.english.ui.game

import android.graphics.Bitmap
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.flow.first
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.yejian.english.AppState
import app.yejian.english.domain.game.*
import app.yejian.english.game.GameScreen
import app.yejian.english.game.PlayRequest
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

@Composable fun isDarkGame(): Boolean = LocalYejian.current.isDark

/** 一局：准备图片 → 玩 → 结算。全屏显示（隐藏底部导航）。 */
@Composable
fun GamePlayRoute(state: AppState, req: PlayRequest, onExit: () -> Unit) {
    val c = LocalYejian.current
    val hideWords = remember(req.nonce) {
        req.meta.mode == SessionMeta.MODE_CAMPAIGN && state.game.prefs.value.entry == EntryMode.DIRECT
    }
    var phase by remember(req.nonce) { mutableStateOf("prep") }
    var engine by remember(req.nonce) { mutableStateOf<GameEngine?>(null) }
    var bitmaps by remember(req.nonce) { mutableStateOf<Array<Bitmap?>>(emptyArray()) }
    var result by remember(req.nonce) { mutableStateOf<GameResult?>(null) }
    var prepFails by remember(req.nonce) { mutableStateOf<List<app.yejian.english.ai.GameImageService.Failure>>(emptyList()) }
    var prepWaiting by remember(req.nonce) { mutableStateOf(false) }
    var imageTicket by remember(req.nonce) { mutableStateOf<app.yejian.english.ImageTicket?>(null) }
    var skip by remember(req.nonce) { mutableStateOf(false) }
    // v1.0.19：这里不再收集图片进度 / 准备进度（后台一直在画图，每画一张都会让整局重组一次 → 卡顿）；准备进度只在准备页里收集
    val cardPx = with(LocalDensity.current) { 80.dp.roundToPx() }
    val cardRadius = with(LocalDensity.current) { 15.dp.toPx() }
    val scope = rememberCoroutineScope()
    var words by remember(req.nonce) { mutableStateOf(req.resume?.words ?: req.words) }
    var notice by remember(req.nonce) { mutableStateOf<Pair<List<DepictVerdict>, String?>?>(null) }
    var noticeAns by remember(req.nonce) { mutableIntStateOf(0) }

    suspend fun decodeAndStart() {
        val force = state.game.prefs.value.forceImages
        val wantImages = (req.resume?.settings ?: req.settings).imagePct > 0
        val abstractOk = state.game.prefs.value.abstractImages
        val allowed = if (!wantImages) emptySet()
            else state.game.depictCache().let { cache -> words.filter { w -> GameImagePick.allowed(w, cache[w.key], force, abstractOk) }.map { it.key }.toSet() }
        // 开局前在后台线程：解码 + 缩到卡片尺寸 + 烤圆角 + prepareToDraw（玩的时候不再解码 / 裁剪）
        val arr = withContext(Dispatchers.IO) { Array(words.size) { i -> val w = words[i]
            if (w.key !in allowed) null else state.gameImageCache.find(w)?.let { k -> state.gameImageCache.bytes(k) }?.let { b -> runCatching { app.yejian.english.data.GameImageCodec.decodeCard(b, cardPx, cardRadius) }.getOrNull() } } }
        bitmaps = arr
        engine = req.resume?.let { GameEngine.restore(it) { i -> arr.getOrNull(i) != null } }
            ?: GameEngine(words, if (req.meta.mode == SessionMeta.MODE_FREE) StartLives.apply(req.settings, state.game.prefs.value.startLives) else req.settings, System.nanoTime(), hasImage = { i -> arr.getOrNull(i) != null })
        phase = "play"
    }

    LaunchedEffect(req.nonce) {
        var noticeItems: List<DepictVerdict> = emptyList()
        val s = req.resume?.settings ?: req.settings
        words = withContext(Dispatchers.Default) { state.fillGameMeanings(words) }
        if (req.meta.listId !in state.game.plans.value.keys && s.imagePct > 0 && state.gameImageConfigured()) {
            val force = state.game.prefs.value.forceImages
            val prep = state.tasks.enqueue(state.game.prep,words,force,state.game.prefs.value.abstractImages,"游戏开局")
            imageTicket = prep
            while (prep.state.value.checking && prep.running && !skip) delay(80)
            var st = prep.state.value
            words = mergeMeanings(words, st.words)
            noticeItems = noticeWithMeanings(st.notDepictable, words)
            // 画不出来的词：逐个列出原因，让用户选「改用中文卡」或「从本局移除」（续玩时不再问）
            if (!force && req.resume == null && noticeItems.isNotEmpty() && !skip) {
                notice = noticeItems to st.checkError
                while (noticeAns == 0) delay(100)
                if (noticeAns == 2) { val drop = st.notDepictable.map { GameText.norm(it.word) }.toHashSet(); val left = words.filter { GameText.norm(it.word) !in drop }; if (left.isNotEmpty()) words = left }
                notice = null
            }
            while (prep.running && !skip) delay(100)
            st = prep.state.value
            words = mergeMeanings(words, st.words)
            prepFails = st.failures
            if (!skip && prepFails.isNotEmpty()) { prepWaiting = true; while (prepWaiting) delay(100) }
        }
        decodeAndStart()
    }

    notice?.let { (items, note) -> DepictNotice(items, note, onUseZh = { noticeAns = 1 }, onRemove = { noticeAns = 2 }, onBack = onExit, hideWords = hideWords); return }
    when (phase) {
        "prep" -> PrepRoute(imageTicket, prepFails, hideWords, waiting = prepWaiting, onSkip = { skip = true; prepWaiting = false }, onStart = { prepWaiting = false }, onBack = onExit,
            onStop = { imageTicket?.cancel(); skip = true; prepWaiting = false })
        "play" -> engine?.let { e ->
            GamePlayScreen(state, e, bitmaps, req.meta, autoRun = true, onFinished = { r -> result = r; state.game.recordResult(req.meta, r); phase = "result" },
                onQuitSave = { state.game.saveSession(e.snapshot(req.meta)); onExit() },
                onRestart = { state.game.plans.value[req.meta.listId]?.let { state.game.clearPlanSession(it.id) } ?: state.game.clearSession(); state.game.playing.value = req.copy(resume = null, words = words, settings = req.resume?.settings ?: req.settings, nonce = System.nanoTime()) })
        }
        else -> result?.let { r -> GameResultsScreen(state, req.copy(words = words), r, onExit) }
    }
}

/** 只有准备页收集准备进度：进度变化只重组这一页，不会波及正在玩的那一局。 */
@Composable
private fun PrepRoute(ticket: app.yejian.english.ImageTicket?, fails: List<app.yejian.english.ai.GameImageService.Failure>, hideWords: Boolean, waiting: Boolean, onSkip: () -> Unit, onStart: () -> Unit, onBack: () -> Unit, onStop: () -> Unit) {
    val st = ticket?.state?.collectAsState()?.value ?: app.yejian.english.ai.GameImagePipeline.State(stage=app.yejian.english.ai.GameImagePipeline.Stage.CHECK)
    PrepScreen(st, fails, waiting, onSkip, onStart, onBack, onStop, hideWords)
}

@Composable
fun PrepScreen(st: app.yejian.english.ai.GameImagePipeline.State, fails: List<app.yejian.english.ai.GameImageService.Failure>, waiting: Boolean, onSkip: () -> Unit, onStart: () -> Unit, onBack: () -> Unit,
               onStop: () -> Unit = onSkip, hideWords: Boolean = false) {
    val c = LocalYejian.current
    val zhOf = zhLookup(st.words)
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(c.bg, c.bgAlt))).padding(24.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(80.dp))
        Text("正在准备图片", style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), color = c.text)
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth()) { PrepProgressLines(st) }
        Spacer(Modifier.height(10.dp))
        Caption("画好的图会永久保存在本机，下次同一个词直接用，不再花 Token。")
        if (!hideWords) st.checkError?.let { Spacer(Modifier.height(8.dp)); Caption("检测：" + it) }
        if (hideWords && fails.isNotEmpty()) {
            Caption("${fails.size} 个词配图失败，本局改用中文卡。")
        } else if (fails.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            YCard(Modifier.fillMaxWidth()) {
                Text("以下 " + fails.size + " 个词没画成，这一局改用中文卡：", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                fails.take(30).forEach { f -> val z = zhOf(f.word, f.key)
                    Text(f.word + (if (z.isBlank()) "" else " " + z) + " — " + f.reason, style = MaterialTheme.typography.bodyMedium, color = c.text2) }
                if (fails.size > 30) Caption("…还有 " + (fails.size - 30) + " 个")
            }
        }
        Spacer(Modifier.height(24.dp))
        if (waiting) PrimaryButton("开始（这些词用中文卡）", Modifier.fillMaxWidth(), onClick = onStart)
        else if (st.running) SecondaryButton("停止", Modifier.fillMaxWidth(), onClick = onStop)
        else SecondaryButton("开始", Modifier.fillMaxWidth(), onClick = onSkip)
        if (!waiting && st.running) { Spacer(Modifier.height(8.dp)); SecondaryButton("先不等了，直接开始", Modifier.fillMaxWidth(), onClick = onSkip) }
        Spacer(Modifier.height(8.dp))
        SecondaryButton("返回", Modifier.fillMaxWidth(), onClick = onBack)
    }
}

/**
 * 玩的界面：顶栏 + 一块画布（单一帧循环）+ 系统输入法输入框。
 * autoRun = false 时不跑帧循环（截图测试：先在外面推进引擎，再画一帧）。fakeIme 给截图留出键盘的位置。
 */
@Composable
fun GamePlayScreen(state: AppState, e: GameEngine, bitmaps: Array<Bitmap?>, meta: SessionMeta, autoRun: Boolean,
                   fakeIme: Dp? = null, onFinished: (GameResult) -> Unit = {}, onQuitSave: () -> Unit = {}, onRestart: () -> Unit = {}) {
    val dark = isDarkGame(); val pal = remember(dark) { GamePalette(dark) }
    val c = LocalYejian.current
    val density = LocalDensity.current
    val temporary = meta.mode == "review"
    val renderer = remember(e, dark) { GameRenderer(e, pal, density.density, density.fontScale * density.density, bitmaps) }
    SideEffect { GamePerf.playCompositions++ }
    val frame = remember(e) { mutableLongStateOf(0L) }
    val inputFrame = remember(e) { mutableLongStateOf(0L) }
    // v1.0.21：提示 / 读音按钮的反馈
    var hintAfford by remember { mutableStateOf(true) }
    var pillNote by remember { mutableStateOf<String?>(null) }
    var pillNoteSeq by remember { mutableIntStateOf(0) }
    fun note(t: String) { pillNote = t; pillNoteSeq++ }
    LaunchedEffect(pillNoteSeq) { if (pillNote != null) { delay(1800); pillNote = null } }
    var level by remember(e) { mutableIntStateOf(e.level) }
    var secLeft by remember(e) { mutableIntStateOf(if (e.s.timer == TimerMode.COUNTDOWN) e.timeLeft.toInt() else -1) }
    var paused by remember(e) { mutableStateOf(e.paused) }
    var confirmQuit by remember { mutableStateOf(false) }
    val prefs by state.game.prefs.collectAsState()
    val view = LocalView.current
    if (autoRun && !paused) GameRefreshPreference()
    val sfx = remember { GameSfx() }
    val edit = remember { mutableStateOf<EditText?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(prefs.sound) { if (prefs.sound && autoRun) sfx.prepareAsync() }
    // 开局前预热 WARM_FRAMES 帧：游戏时钟不走，把文字、图片、阴影先画一遍（见 GameRenderer.warmUp）
    remember(renderer) { if (autoRun) renderer.warmFrames = WARM_FRAMES; 0 }
    fun hideIme() { edit.value?.let { v -> runCatching { finishComposing(v); v.clearFocus()
        (v.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0) } } }
    DisposableEffect(Unit) { onDispose { sfx.release(); state.stopSpeak() } }
    // v1.0.22：提前合成屏幕上卡片的读音，点「读音」直接从缓存播放
    LaunchedEffect(e) { if (!autoRun || temporary) return@LaunchedEffect; while (true) { kotlinx.coroutines.delay(700); val ws = e.cards.filter { it.active && it.state == GameEngine.CardState.FALLING }.map { e.words[it.word].word }; if (ws.isNotEmpty()) state.prefetchSpeech(ws) } }

    fun pause() { if (e.finished) return; e.paused = true; paused = true; if (!temporary) state.game.saveSession(e.snapshot(meta)) }
    fun resume() { e.paused = false; paused = false; edit.value?.let { v -> v.requestFocus(); (v.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(v, 0) } }
    BackHandler { if (paused) resume() else pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { pause() }

    // ———— 单一帧循环：按相邻两帧的时间差推进（60 / 90 / 120Hz 都一样），只让画布重画，不触发重组 ————
    if (autoRun) LaunchedEffect(e) {
        var last = -1L; var cCorrect = e.evCorrect; var cWrong = e.evWrong; var cMiss = e.evMiss; var cLevel = e.evLevel; var done = false
        var animatingInput = false
        while (isActive && !done) {
            if (paused) {
                snapshotFlow { paused }.first { !it }
                last = -1L // 恢复后重新取时间基准，不追算暂停时长
            }
            withFrameNanos { t ->
                if (renderer.warmFrames > 0) last = -1 // 预热中：只画，不推进
                else if (last >= 0) e.step((t - last) / 1e9)
                if (renderer.warmFrames <= 0 || last >= 0) last = t
                frame.longValue = t
                // 输入框只在拼错后的抖动、渐变期间重画，结束时再画一次复原。
                val active = e.wrongAt >= 0 && e.realT - e.wrongAt <= 0.7
                if (active || animatingInput) inputFrame.longValue = t
                animatingInput = active
            }
            // v1.0.21：分数跨过提示价格时才重组一次（按钮变灰 / 恢复）
            val afford = e.score >= e.s.buyHintCost
            if (afford != hintAfford) hintAfford = afford
            if (e.evCorrect != cCorrect) { cCorrect = e.evCorrect; if (prefs.sound) sfx.play(GameSfx.Sfx.CORRECT); if (prefs.haptics) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
            if (e.evWrong != cWrong) { cWrong = e.evWrong; if (prefs.sound) sfx.play(GameSfx.Sfx.WRONG)
                if (prefs.haptics) view.performHapticFeedback(if (android.os.Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
                // 拼错 450ms 后清空：只有这段时间里没再打字才清（已经开始打下一个词就不动）
                edit.value?.let { v -> val was = v.text?.toString().orEmpty(); v.postDelayed({ clearIfUnchanged(v, was, e.finished) }, 450) } }
            if (e.evMiss != cMiss) { cMiss = e.evMiss; if (prefs.haptics) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
            if (e.evLevel != cLevel) { cLevel = e.evLevel; if (prefs.sound) sfx.play(GameSfx.Sfx.LEVEL) }
            if (e.level != level) level = e.level
            if (secLeft >= 0) { val s = kotlin.math.ceil(e.timeLeft).toInt(); if (s != secLeft) secLeft = s }
            if (e.finished && e.realT - e.endRealT > 0.9) { done = true
                if (prefs.sound && e.outcome == GameEngine.Outcome.CLEARED) sfx.play(GameSfx.Sfx.CLEAR)
                hideIme() // 先收起键盘、清掉焦点，结算页不被键盘挡住
                onFinished(e.result()) }
        }
    }

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(c.bg, c.bgAlt)))) {
        DailySlotBackdrop(
            store = state.dailyBackdrop,
            slot = 5,
            defaultFallback = app.yejian.english.R.drawable.paper_coast_map,
            modifier = Modifier.matchParentSize(),
            imageAlpha = if (c.isDark) 0.20f else 0.24f,
            scrimBrush = Brush.verticalGradient(listOf(c.bg.copy(alpha = .62f), c.bgAlt.copy(alpha = .72f))),
            enableMotion = false,
        )
        SideEffect { renderer.photoBackground = true }
        Column(Modifier.fillMaxSize()) {
            // 顶栏
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconActionButton(Icons.AutoMirrored.Filled.ArrowBack, "暂停") { pause() }
                val title = if(meta.mode=="plan") meta.title else if (meta.mode == SessionMeta.MODE_CAMPAIGN) meta.title + " · 第 " + (meta.levelIndex + 1) + " 关" else meta.title + " · 第 " + level + " 关"
                Text(title, Modifier.weight(1f).clip(RoundedCornerShape(999.dp)).background(c.surface.copy(alpha = 0.85f))
                    .border(1.dp, c.line.copy(alpha = 0.7f), RoundedCornerShape(999.dp)).padding(horizontal = 14.dp, vertical = 7.dp),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, color = c.text)
                if (secLeft >= 0) TimerPill(secLeft)
                IconActionButton(app.yejian.english.ui.YIcons.Pause, "暂停") { pause() }
            }
            // 游戏区：一块画布
            Canvas(Modifier.weight(1f).fillMaxWidth().clipToBounds()) { // 原生画布不自动裁剪：不裁的话背景会盖住顶栏
                frame.longValue // 只在绘制阶段读帧状态：每帧只重画，不重组
                drawContext.canvas.nativeCanvas.let { renderer.draw(it, size.width, size.height) }
            }
            // 输入
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                InputBox(e, pal, inputFrame, edit, Modifier.weight(1f), autoFocus = autoRun)
                if (e.s.buyHint) { Spacer(Modifier.width(8.dp))
                    SmallPill("提示 −" + e.s.buyHintCost, dim = !hintAfford) {
                        when (e.buyHintResult()) {
                            GameEngine.HintResult.OK -> pillNote = null
                            GameEngine.HintResult.SCORE -> note("分数不够")
                            GameEngine.HintResult.NO_CARD -> note("现在没有卡片")
                            GameEngine.HintResult.MAX -> note("已经提示到倒数第二个字母")
                            GameEngine.HintResult.OFF -> note("现在不能用提示")
                        } } }
                if (e.s.hintSpeak) { Spacer(Modifier.width(6.dp))
                    SmallPill("读音", filled = true) {
                        val c = e.mostUrgentCard()
                        if (c == null) note("现在没有卡片") else { e.markSpoken(c); state.speakGame(e.words[c.word].word) { msg -> note(msg) } } } }
            }
            pillNote?.let { Text(it, color = c.warn, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp).clip(RoundedCornerShape(999.dp)).background(c.roseSoft).border(1.dp, c.warn.copy(alpha = 0.4f), RoundedCornerShape(999.dp)).padding(horizontal = 10.dp, vertical = 3.dp)) }
            if (fakeIme != null) Box(Modifier.fillMaxWidth().height(fakeIme).background(c.bgAlt), contentAlignment = Alignment.Center) {
                Text("系统输入法（英文键盘，已关闭联想与纠错）", color = c.text2, style = MaterialTheme.typography.bodyMedium) }
        }
        if (paused) PauseOverlay(temporary, onResume = { resume() }, onRestart = onRestart, onEnd = { e.paused = false; paused = false; e.quit() }, onSaveExit = onQuitSave)
    }
}

@Composable private fun TimerPill(sec: Int) {
    val c = LocalYejian.current
    val m = sec / 60; val s = sec % 60
    Row(Modifier.padding(start = 6.dp, end = 2.dp).clip(RoundedCornerShape(999.dp)).background(c.surface.copy(alpha = 0.9f)).border(1.dp, c.line, RoundedCornerShape(999.dp)).padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("⏱", color = c.clay, fontSize = 12.sp); Spacer(Modifier.width(4.dp))
        Text(m.toString() + ":" + s.toString().padStart(2, '0'), color = if (sec <= 10) c.danger else c.text, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}

/** 提示 = 金软底奶油胶囊（分数不够时变灰）；读音 = 深鼠尾草绿实底胶囊。文案与点击逻辑不变。 */
@Composable private fun SmallPill(label: String, dim: Boolean = false, filled: Boolean = false, onClick: () -> Unit) {
    val c = LocalYejian.current
    val shape = RoundedCornerShape(999.dp)
    val bg = when { dim -> c.track; filled -> c.hero; else -> c.goldSoft }
    val fg = when { dim -> c.text2; filled -> c.onHero; else -> c.text }
    val bd = when { dim -> c.line; filled -> c.hero; else -> c.gold.copy(alpha = 0.55f) }
    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.clip(shape).background(bg).border(1.dp, bd, shape)
            .clickableNoRipple(onClick).padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = this.clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onClick)

internal const val WARM_FRAMES = 8

/** 测试用：玩的界面被重组了几次（一局里应该只有开局、升关、计时秒数变化这几次，不能每帧 / 每画一张图就重组）。 */
internal object GamePerf { @Volatile var playCompositions = 0 }

/**
 * v1.0.19 输入框设置（根因：中文输入法在中文 / 拼音模式下把字母先放在自己的拼音条里组词，整词上屏前输入框里是空的，
 * 拼对时 app 又直接清空，组词状态和输入框对不上）：
 * - IME_FLAG_FORCE_ASCII + 英文 imeHintLocales：要求输入法直接给英文键盘、字母直接上屏；
 * - VISIBLE_PASSWORD + NO_SUGGESTIONS：不联想、不纠错、不显示候选词（字不遮住）；
 * - 关掉自动填充、全屏提取界面。
 */
internal fun configureGameInput(v: EditText) {
    v.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    v.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_FORCE_ASCII
    if (android.os.Build.VERSION.SDK_INT >= 24) v.imeHintLocales = android.os.LocaleList(java.util.Locale.ENGLISH, java.util.Locale.US)
    if (android.os.Build.VERSION.SDK_INT >= 26) v.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
    v.isSingleLine = true
    v.setRawInputType(v.inputType)
}

/** 结束输入法的组词状态（去掉组词标记，并让输入法重新同步），然后才能安全地清空 / 收起。 */
internal fun finishComposing(v: EditText) {
    val t = v.text ?: return
    if (android.view.inputmethod.BaseInputConnection.getComposingSpanStart(t) >= 0) {
        android.view.inputmethod.BaseInputConnection.removeComposingSpans(t)
        (v.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.restartInput(v)
    }
}

/** 拼对后清空：先结束组词，再清空（输入法和输入框状态一致，下一个词的字母立刻显示）。 */
internal fun clearMatched(v: EditText) { finishComposing(v); v.text?.clear() }

/** 拼错 450ms 后的延迟清空：只有输入框内容和当时一样才清（期间又打了字就不动）。 */
internal fun clearIfUnchanged(v: EditText, was: String, finished: Boolean) {
    if (finished) return
    if (v.text?.toString().orEmpty() == was) { finishComposing(v); v.text?.clear() }
}

/**
 * 输入框：系统输入法。
 * 选型：TYPE_TEXT_VARIATION_VISIBLE_PASSWORD + TYPE_TEXT_FLAG_NO_SUGGESTIONS。
 * 这是 Gboard、搜狗、讯飞、百度等输入法都认的「不联想、不纠错、不显示候选词、直接英文键盘」组合（普通 Text + autoCorrect=false 只关掉自动纠错，
 * 很多输入法仍会给候选词，等于把答案补全）；VISIBLE_PASSWORD 又不像 PASSWORD 那样把字遮住或切到「安全键盘」。
 * 另外关掉自动填充、全屏提取界面。
 */
@Composable
private fun InputBox(e: GameEngine, pal: GamePalette, frame: MutableLongState, edit: MutableState<EditText?>, modifier: Modifier, autoFocus: Boolean) {
    val d = LocalDensity.current.density
    var focused by remember { mutableStateOf(false) }
    Box(modifier.height(50.dp)
        .graphicsLayer { frame.longValue; val dt = (e.realT - e.wrongAt).toFloat(); translationX = if (e.wrongAt >= 0 && dt in 0f..0.55f) sin(dt * PI.toFloat() * 2 * 5.5f) * 9f * d * (1f - dt / 0.55f) else 0f }
        .drawBehind { frame.longValue
            val dt = (e.realT - e.wrongAt).toFloat(); val red = if (e.wrongAt >= 0 && dt in 0f..0.7f) 1f - dt / 0.7f else 0f
            drawRoundRect(Color(pal.shadow), topLeft = Offset(0f, 3.dp.toPx()), size = size, cornerRadius = CornerRadius(25.dp.toPx()))
            drawRoundRect(Color(Ease.mix(pal.inputBg, pal.inputBgWrong, red)), cornerRadius = CornerRadius(25.dp.toPx()))
            val bd = if (red > 0f) Ease.mix(pal.inputBorder, pal.red, red) else if (focused) pal.sage else pal.inputBorder
            drawRoundRect(Color(bd), cornerRadius = CornerRadius(25.dp.toPx()), style = Stroke(if (focused && red <= 0f) 1.8.dp.toPx() else 1.2.dp.toPx())) },
        contentAlignment = Alignment.CenterStart) {
        AndroidView(factory = { ctx -> EditText(ctx).apply {
            configureGameInput(this)
            layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
            gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
            background = null; setPadding((20 * d).toInt(), 0, (16 * d).toInt(), 0)
            setOnFocusChangeListener { _, f -> focused = f }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); typeface = android.graphics.Typeface.SERIF
            setTextColor(pal.text); setHintTextColor(pal.mut2); hint = "输入英文单词"
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { if (s != null && s.isNotEmpty() && e.onInput(s.toString())) post { clearMatched(this@apply) } }
            })
            setOnEditorActionListener { v, _, _ -> val t = text?.toString().orEmpty(); if (e.onSubmit(t)) clearMatched(this); true }
            edit.value = this
        } }, modifier = Modifier.fillMaxSize())
    }
    if (autoFocus) LaunchedEffect(Unit) { delay(200); edit.value?.let { v -> v.requestFocus(); (v.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(v, 0) } }
}

@Composable
private fun PauseOverlay(temporary: Boolean, onResume: () -> Unit, onRestart: () -> Unit, onEnd: () -> Unit, onSaveExit: () -> Unit) {
    val c = LocalYejian.current
    Box(Modifier.fillMaxSize().background(c.bg.copy(alpha = 0.92f)).clickableNoRipple { }, contentAlignment = Alignment.Center) {
        YCard(Modifier.padding(28.dp).widthIn(max = 360.dp), padding = 24.dp) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("已暂停", style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), color = c.text)
            Spacer(Modifier.height(6.dp)); Caption(if (temporary) "本轮为临时加练，不覆盖原有游戏存档" else "进度已自动保存，退出 App 回来也能继续")
            Spacer(Modifier.height(24.dp))
            PrimaryButton("继续", Modifier.fillMaxWidth(), onClick = onResume)
            Spacer(Modifier.height(10.dp)); SecondaryButton("重新开始（同一批词）", Modifier.fillMaxWidth(), onClick = onRestart)
            Spacer(Modifier.height(10.dp)); SecondaryButton("结束本局，看结算", Modifier.fillMaxWidth(), onClick = onEnd)
            Spacer(Modifier.height(10.dp)); SecondaryButton(if (temporary) "退出加练" else "保存并退出", Modifier.fillMaxWidth(), onClick = onSaveExit)
        } }
    }
}

// ———————————— 结算 ————————————

@Composable
fun GameResultsScreen(state: AppState, req: PlayRequest, r: GameResult, onExit: () -> Unit) {
    val c = LocalYejian.current; val dark = isDarkGame(); val pal = remember(dark) { GamePalette(dark) }
    val meta = req.meta
    BackHandler(onBack = onExit)
    // 结算页：收起键盘、清掉焦点（键盘会挡住按钮）
    val resView = LocalView.current; val focus = androidx.compose.ui.platform.LocalFocusManager.current; val kb = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { hideKeyboard(resView, focus, kb) }
    if (meta.mode != SessionMeta.MODE_FREE) {
        CampaignResults(state, req, r, onExit)
        return
    }
    val list = state.game.list(meta.listId)
    val title = when (meta.mode) { SessionMeta.MODE_CAMPAIGN -> meta.title + " · 第 " + (meta.levelIndex + 1) + " 关"; else -> meta.title }
    val head = when { r.cleared && r.stars > 0 -> "通关！"; r.cleared -> "差一点"; r.outcome == GameEngine.Outcome.TIME_UP.name -> "时间到"; r.outcome == GameEngine.Outcome.QUIT.name && meta.mode == SessionMeta.MODE_FREE && req.settings.levelRule == LevelRule.ENDLESS -> "本局结束"; else -> "再接再厉" }
    val roll = remember { Animatable(0f) }
    LaunchedEffect(r) { delay(300); roll.animateTo(r.score.toFloat(), tween(1200)) }
    val starAnims = remember { List(3) { Animatable(0f) } }
    LaunchedEffect(r) { starAnims.forEachIndexed { i, a -> if (i < r.stars) launch { delay(750L + i * 400L); a.animateTo(1f, tween(450)) } } }
    var added by remember(state.cardFailures.collectAsState().value) { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(c.bg, c.bgAlt))).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(56.dp))
        Text(title, color = c.text2, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(10.dp))
        Text(head, fontSize = 36.sp, fontWeight = FontWeight.Bold, color = c.text)
        Spacer(Modifier.height(18.dp))
        Stars(r.stars, starAnims.map { it.value }, pal)
        Spacer(Modifier.height(18.dp))
        Text("得分", color = c.text2, style = MaterialTheme.typography.bodyMedium)
        Text(roll.value.toInt().toString(), fontSize = 48.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, color = if (c.isDark) c.gold else c.hero)
        Spacer(Modifier.height(16.dp))
        YCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            StatLine("正确率", (r.accuracy * 100).toInt().toString() + "%")
            GroupDivider()
            StatLine("用时", fmtDuration(r.durationMs))
            GroupDivider()
            StatLine("错词", r.wrongWords.size.toString(), if (r.wrongWords.isNotEmpty()) c.danger else null)
            GroupDivider()
            StatLine("最高连击", "×" + r.maxCombo)
        }
        if (r.wrongWords.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            // v1.0.19：错词连同中文释义一起列出（和卡片上显示的释义一致）
            WrongWordList(r.wrongWords)
            Spacer(Modifier.height(8.dp))
            SecondaryButton(added?.let { "已加入全部空间的闪卡（" + it + " 张）" } ?: "错词加入闪卡", Modifier.fillMaxWidth(), enabled = added == null) { added = state.addGameWordsToCards(r.wrongWords) }
        }
        Spacer(Modifier.height(22.dp))
        val nextCampaign = meta.mode == SessionMeta.MODE_CAMPAIGN && list != null && r.cleared && r.stars > 0 && meta.levelIndex + 1 < list.levelCount
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton("只练错词", Modifier.weight(1f), enabled = r.wrongWords.isNotEmpty()) {
                state.game.playing.value = PlayRequest(r.wrongWords, mistakeSettings(req.settings), SessionMeta(SessionMeta.MODE_WRONG, "错词练习", meta.listId, meta.levelIndex, System.currentTimeMillis())) }
            when {
                nextCampaign -> PrimaryButton("下一关", Modifier.weight(1f)) { startCampaignLevel(state, list!!, meta.levelIndex + 1) }
                meta.mode == SessionMeta.MODE_CAMPAIGN && list != null -> PrimaryButton(if (r.cleared) "再玩一次" else "再试一次", Modifier.weight(1f)) { startCampaignLevel(state, list, meta.levelIndex) }
                meta.mode == SessionMeta.MODE_FREE -> PrimaryButton("再来一局", Modifier.weight(1f)) {
                    val (batch, cur) = Rounds.batch(req.pool, req.settings.perRound, meta.batchCursor)
                    state.game.playing.value = PlayRequest(batch, req.settings, meta.copy(batchCursor = cur, startedAt = System.currentTimeMillis()), pool = req.pool) }
                else -> PrimaryButton("再练一遍", Modifier.weight(1f)) { state.game.playing.value = req.copy(nonce = System.nanoTime(), resume = null) }
            }
        }
        Spacer(Modifier.height(10.dp))
        SecondaryButton("重新开始（同一批词）", Modifier.fillMaxWidth()) { state.game.playing.value = req.copy(nonce = System.nanoTime(), resume = null) }
        Spacer(Modifier.height(10.dp))
        SecondaryButton(if (meta.listId != null) "返回关卡地图" else "返回游戏", Modifier.fillMaxWidth()) {
            state.game.playing.value = null; meta.listId?.let { if (state.game.list(it) != null) state.game.go(GameScreen.Map(it)) } }
        Spacer(Modifier.height(40.dp))
    }
}

fun startCampaignLevel(state: AppState, l: SavedList, idx: Int) {
    val words = Rounds.level(l.words, l.levelSize, idx); if (words.isEmpty()) return
    state.game.playing.value = PlayRequest(words, state.game.prefs.value.levelRules(idx, words.size), SessionMeta(SessionMeta.MODE_CAMPAIGN, "词单闯关", l.id, idx, System.currentTimeMillis()))
}

fun fmtDuration(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return (s / 60).toString() + ":" + (s % 60).toString().padStart(2, '0') }

@Composable private fun StatLine(k: String, v: String, color: Color? = null) {
    val c = LocalYejian.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(k, Modifier.weight(1f), color = c.text2, style = MaterialTheme.typography.bodyLarge)
        Text(v, color = color ?: c.text, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
    }
}

/** 三颗星：灰底，拿到的逐个弹出点亮（中间那颗大一点）。 */
@Composable fun Stars(n: Int, anim: List<Float>, pal: GamePalette, big: Boolean = true) {
    val c = LocalYejian.current
    val starPath = remember { Path().apply { for (i in 0 until 10) { val a = -PI / 2 + i * PI / 5; val rad = if (i % 2 == 1) 0.46f else 1f
        val x = (kotlin.math.cos(a) * rad).toFloat(); val y = (kotlin.math.sin(a) * rad).toFloat(); if (i == 0) moveTo(x, y) else lineTo(x, y) }; close() } }
    Canvas(Modifier.width(if (big) 240.dp else 72.dp).height(if (big) 96.dp else 24.dp)) {
        val u = size.width / 240f
        val pos = listOf(Triple(42f, 58f, 34f), Triple(120f, 46f, 44f), Triple(198f, 58f, 34f))
        pos.forEachIndexed { i, (x, y, r0) ->
            val r = r0 * u
            withTransform({ translate(x * u, y * u); scale(r, r, androidx.compose.ui.geometry.Offset.Zero) }) {
                drawPath(starPath, c.track)
                drawPath(starPath, c.line, style = Stroke(1.2f / r0))
            }
            val p = if (i < n) anim.getOrElse(i) { 1f } else 0f
            if (p > 0f) withTransform({ translate(x * u, y * u); val s = r * Ease.lerp(0.2f, 1f, Ease.outBack(p)); scale(s, s, androidx.compose.ui.geometry.Offset.Zero) }) {
                drawPath(starPath, c.gold.copy(alpha = Ease.clamp(p * 3f))) }
        }
    }
}

/** 把后台任务补好的释义（含模型补的）合回本局的词：原来没有释义的才补。 */
/** 提示里每个词旁边显示中文释义：检测结果没带释义时，用这一局的词自己的释义补上。 */
internal fun noticeWithMeanings(items: List<DepictVerdict>, words: List<GameWord>): List<DepictVerdict> {
    val zh = zhLookup(words)
    return items.map { v -> if (v.zh.isNotBlank()) v else zh(v.word, v.key).takeIf { it.isNotBlank() }?.let { v.copy(zh = it) } ?: v }
}

internal fun mergeMeanings(words: List<GameWord>, filled: List<GameWord>): List<GameWord> {
    if (filled.isEmpty()) return words
    val byKey = filled.associateBy { it.key }; val byWord = filled.associateBy { GameText.norm(it.word) }
    return words.map { w -> if (!GameMeanings.missing(w.zh)) w else (byKey[w.key] ?: byWord[GameText.norm(w.word)])?.takeIf { !GameMeanings.missing(it.zh) }?.let { w.copy(zh = it.zh, pos = w.pos.ifBlank { it.pos }) } ?: w }
}

/** 收起键盘：Compose 焦点、键盘控制器，加上窗口级的 InputMethodManager（游戏输入框是原生 EditText）。 */
internal fun hideKeyboard(view: android.view.View, focus: androidx.compose.ui.focus.FocusManager?, kb: androidx.compose.ui.platform.SoftwareKeyboardController?) {
    runCatching { focus?.clearFocus(force = true) }
    runCatching { kb?.hide() }
    runCatching { view.findFocus()?.clearFocus()
        (view.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(view.windowToken, 0) }
}

/** 结算页错词：每行「英文  中文释义」，释义取卡片上显示的那一条；最多 12 个，其余折叠成「…还有 N 个」。 */
@Composable
internal fun WrongWordList(words: List<GameWord>) {
    val c = LocalYejian.current
    YCard(Modifier.fillMaxWidth(), padding = 0.dp) {
        words.take(12).forEachIndexed { i, w ->
            if (i > 0) GroupDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(w.word, color = c.text, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 160.dp))
                Spacer(Modifier.width(12.dp))
                val zh = GameText.sense(w.zh).ifBlank { w.zh.take(12) }
                Text(zh, Modifier.weight(1f), color = c.text2, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (words.size > 12) { GroupDivider(); Text("…还有 " + (words.size - 12) + " 个", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), color = c.text2, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center) }
    }
}
