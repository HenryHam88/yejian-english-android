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
import app.yejian.english.ui.theme.DarkYejian
import app.yejian.english.ui.theme.LocalYejian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

@Composable fun isDarkGame(): Boolean = LocalYejian.current.bg == DarkYejian.bg

/** 一局：准备图片 → 玩 → 结算。全屏显示（隐藏底部导航）。 */
@Composable
fun GamePlayRoute(state: AppState, req: PlayRequest, onExit: () -> Unit) {
    val c = LocalYejian.current
    var phase by remember(req.nonce) { mutableStateOf("prep") }
    var engine by remember(req.nonce) { mutableStateOf<GameEngine?>(null) }
    var bitmaps by remember(req.nonce) { mutableStateOf<Array<Bitmap?>>(emptyArray()) }
    var result by remember(req.nonce) { mutableStateOf<GameResult?>(null) }
    var prepFails by remember(req.nonce) { mutableStateOf<List<app.yejian.english.ai.GameImageService.Failure>>(emptyList()) }
    var prepWaiting by remember(req.nonce) { mutableStateOf(false) }
    var skip by remember(req.nonce) { mutableStateOf(false) }
    val prog by state.game.images.progress.collectAsState()
    val cardPx = with(LocalDensity.current) { 80.dp.roundToPx() }
    val scope = rememberCoroutineScope()
    var words by remember(req.nonce) { mutableStateOf(req.resume?.words ?: req.words) }
    var notice by remember(req.nonce) { mutableStateOf<Pair<List<DepictVerdict>, String?>?>(null) }
    var noticeAns by remember(req.nonce) { mutableIntStateOf(0) }

    suspend fun decodeAndStart() {
        val force = state.game.prefs.value.forceImages
        val wantImages = (req.resume?.settings ?: req.settings).imagePct > 0
        val allowed = if (!wantImages) emptySet() else if (force) words.map { it.key }.toSet()
            else state.game.depictCache().let { cache -> words.filter { w -> (cache[w.key] ?: Depictability.combine(w, null)).depictable }.map { it.key }.toSet() }
        val arr = withContext(Dispatchers.IO) { Array(words.size) { i -> val w = words[i]
            if (w.key !in allowed) null else state.gameImageCache.find(w)?.let { k -> state.gameImageCache.bytes(k) }?.let { b -> runCatching { app.yejian.english.data.GameImageCodec.decodeBitmap(b, cardPx) }.getOrNull() } } }
        bitmaps = arr
        engine = req.resume?.let { GameEngine.restore(it) { i -> arr.getOrNull(i) != null } }
            ?: GameEngine(words, req.settings, System.nanoTime(), hasImage = { i -> arr.getOrNull(i) != null })
        phase = "play"
    }

    LaunchedEffect(req.nonce) {
        var noticeItems: List<DepictVerdict> = emptyList()
        val s = req.resume?.settings ?: req.settings
        words = withContext(Dispatchers.Default) { state.fillGameMeanings(words) }
        if (s.imagePct > 0 && state.gameImageConfigured()) {
            val force = state.game.prefs.value.forceImages
            val prep = state.game.prep
            // 应用级后台任务：检测每批一回来就画这一批；这里只是等它，离开页面任务继续
            if (prep.running) prep.awaitDone()
            prep.start(words, force)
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

    val prepSt by state.game.prep.state.collectAsState()
    notice?.let { (items, note) -> DepictNotice(items, note, onUseZh = { noticeAns = 1 }, onRemove = { noticeAns = 2 }, onBack = onExit); return }
    when (phase) {
        "prep" -> PrepScreen(prepSt, prepFails, waiting = prepWaiting, onSkip = { skip = true; prepWaiting = false }, onStart = { prepWaiting = false }, onBack = onExit,
            onStop = { state.game.prep.cancel(); skip = true; prepWaiting = false })
        "play" -> engine?.let { e ->
            GamePlayScreen(state, e, bitmaps, req.meta, autoRun = true, onFinished = { r -> result = r; state.game.recordResult(req.meta, r); phase = "result" },
                onQuitSave = { state.game.saveSession(e.snapshot(req.meta)); onExit() },
                onRestart = { state.game.clearSession(); state.game.playing.value = req.copy(resume = null, words = words, settings = req.resume?.settings ?: req.settings, nonce = System.nanoTime()) })
        }
        else -> result?.let { r -> GameResultsScreen(state, req, r, onExit) }
    }
}

@Composable
fun PrepScreen(st: app.yejian.english.ai.GameImagePipeline.State, fails: List<app.yejian.english.ai.GameImageService.Failure>, waiting: Boolean, onSkip: () -> Unit, onStart: () -> Unit, onBack: () -> Unit,
               onStop: () -> Unit = onSkip) {
    val c = LocalYejian.current
    val zhOf = zhLookup(st.words)
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(c.bg).padding(24.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(80.dp))
        Text("正在准备图片", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth()) { PrepProgressLines(st) }
        Spacer(Modifier.height(10.dp))
        Caption("画好的图会永久保存在本机，下次同一个词直接用，不再花 Token。")
        st.checkError?.let { Spacer(Modifier.height(8.dp)); Caption("检测：" + it) }
        if (fails.isNotEmpty()) {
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
    val renderer = remember(e, dark) { GameRenderer(e, pal, density.density, density.fontScale * density.density, bitmaps) }
    val frame = remember { mutableLongStateOf(0L) }
    var level by remember(e) { mutableIntStateOf(e.level) }
    var secLeft by remember(e) { mutableIntStateOf(if (e.s.timer == TimerMode.COUNTDOWN) e.timeLeft.toInt() else -1) }
    var paused by remember(e) { mutableStateOf(e.paused) }
    var confirmQuit by remember { mutableStateOf(false) }
    val prefs by state.game.prefs.collectAsState()
    val view = LocalView.current
    val sfx = remember { GameSfx() }
    val edit = remember { mutableStateOf<EditText?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(prefs.sound) { if (prefs.sound && autoRun) withContext(Dispatchers.Default) { sfx.prepare() } }
    DisposableEffect(Unit) { onDispose { sfx.release() } }

    fun pause() { if (e.finished) return; e.paused = true; paused = true; state.game.saveSession(e.snapshot(meta)) }
    fun resume() { e.paused = false; paused = false; edit.value?.let { v -> v.requestFocus(); (v.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(v, 0) } }
    BackHandler { if (paused) resume() else pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { pause() }

    // ———— 单一帧循环：按相邻两帧的时间差推进（60 / 90 / 120Hz 都一样），只让画布重画，不触发重组 ————
    if (autoRun) LaunchedEffect(e) {
        var last = -1L; var cCorrect = e.evCorrect; var cWrong = e.evWrong; var cMiss = e.evMiss; var cLevel = e.evLevel; var done = false
        while (isActive && !done) {
            withFrameNanos { t ->
                if (last >= 0) e.step((t - last) / 1e9)
                last = t; frame.longValue = t
            }
            if (e.evCorrect != cCorrect) { cCorrect = e.evCorrect; if (prefs.sound) sfx.play(GameSfx.Sfx.CORRECT); if (prefs.haptics) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
            if (e.evWrong != cWrong) { cWrong = e.evWrong; if (prefs.sound) sfx.play(GameSfx.Sfx.WRONG)
                if (prefs.haptics) view.performHapticFeedback(if (android.os.Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
                edit.value?.let { v -> v.postDelayed({ if (!e.finished) v.text?.clear() }, 450) } }
            if (e.evMiss != cMiss) { cMiss = e.evMiss; if (prefs.haptics) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
            if (e.evLevel != cLevel) { cLevel = e.evLevel; if (prefs.sound) sfx.play(GameSfx.Sfx.LEVEL) }
            if (e.level != level) level = e.level
            if (secLeft >= 0) { val s = kotlin.math.ceil(e.timeLeft).toInt(); if (s != secLeft) secLeft = s }
            if (e.finished && e.realT - e.endRealT > 0.9) { done = true
                if (prefs.sound && e.outcome == GameEngine.Outcome.CLEARED) sfx.play(GameSfx.Sfx.CLEAR)
                onFinished(e.result()) }
        }
    }

    Box(Modifier.fillMaxSize().background(Color(pal.bg))) {
        Column(Modifier.fillMaxSize()) {
            // 顶栏
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconActionButton(Icons.AutoMirrored.Filled.ArrowBack, "暂停") { pause() }
                val title = if (meta.mode == SessionMeta.MODE_CAMPAIGN) meta.title + " · 第 " + (meta.levelIndex + 1) + " 关" else meta.title + " · 第 " + level + " 关"
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color(pal.text))
                if (secLeft >= 0) TimerPill(secLeft, pal)
                IconActionButton(app.yejian.english.ui.YIcons.Pause, "暂停") { pause() }
            }
            // 游戏区：一块画布
            Canvas(Modifier.weight(1f).fillMaxWidth().clipToBounds()) { // 原生画布不自动裁剪：不裁的话背景会盖住顶栏
                frame.longValue // 只在绘制阶段读帧状态：每帧只重画，不重组
                drawContext.canvas.nativeCanvas.let { renderer.draw(it, size.width, size.height) }
            }
            // 输入
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                InputBox(e, pal, frame, edit, Modifier.weight(1f), autoFocus = autoRun)
                if (e.s.buyHint) { Spacer(Modifier.width(8.dp))
                    SmallPill("提示 −" + e.s.buyHintCost, pal) { e.buyHint() } }
                if (e.s.hintSpeak) { Spacer(Modifier.width(6.dp))
                    SmallPill("读音", pal) { e.mostUrgent()?.let { w -> state.speak(w.word) } } }
            }
            if (fakeIme != null) Box(Modifier.fillMaxWidth().height(fakeIme).background(Color(if (dark) 0xFF1C1C1A.toInt() else 0xFFECEAE4.toInt())), contentAlignment = Alignment.Center) {
                Text("系统输入法（英文键盘，已关闭联想与纠错）", color = Color(pal.mut2), style = MaterialTheme.typography.bodyMedium) }
        }
        if (paused) PauseOverlay(onResume = { resume() }, onRestart = onRestart, onEnd = { e.paused = false; paused = false; e.quit() }, onSaveExit = onQuitSave)
    }
}

@Composable private fun TimerPill(sec: Int, pal: GamePalette) {
    val m = sec / 60; val s = sec % 60
    Row(Modifier.padding(end = 4.dp).clip(RoundedCornerShape(13.dp)).background(Color(pal.card)).border(1.dp, Color(pal.border), RoundedCornerShape(13.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("⏱", color = Color(pal.soft), fontSize = 12.sp); Spacer(Modifier.width(4.dp))
        Text(m.toString() + ":" + s.toString().padStart(2, '0'), color = if (sec <= 10) Color(pal.red) else Color(pal.text), fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}

@Composable private fun SmallPill(label: String, pal: GamePalette, onClick: () -> Unit) {
    val shape = RoundedCornerShape(999.dp)
    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.clip(shape).background(Color(pal.card)).border(1.dp, Color(pal.inputBorder), shape)
            .clickableNoRipple(onClick).padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(label, color = Color(pal.soft), fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = this.clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onClick)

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
    val shape = RoundedCornerShape(14.dp)
    Box(modifier.height(46.dp)
        .graphicsLayer { frame.longValue; val dt = (e.realT - e.wrongAt).toFloat(); translationX = if (e.wrongAt >= 0 && dt in 0f..0.55f) sin(dt * PI.toFloat() * 2 * 5.5f) * 9f * d * (1f - dt / 0.55f) else 0f }
        .drawBehind { frame.longValue
            val dt = (e.realT - e.wrongAt).toFloat(); val red = if (e.wrongAt >= 0 && dt in 0f..0.7f) 1f - dt / 0.7f else 0f
            drawRoundRect(Color(Ease.mix(pal.inputBg, pal.inputBgWrong, red)), cornerRadius = CornerRadius(14.dp.toPx()))
            drawRoundRect(Color(Ease.mix(pal.inputBorder, pal.red, red)), cornerRadius = CornerRadius(14.dp.toPx()), style = Stroke(1.2.dp.toPx())) },
        contentAlignment = Alignment.CenterStart) {
        AndroidView(factory = { ctx -> EditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
            if (android.os.Build.VERSION.SDK_INT >= 26) importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            isSingleLine = true; background = null; setPadding((16 * d).toInt(), 0, (12 * d).toInt(), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); typeface = android.graphics.Typeface.SERIF
            setTextColor(pal.text); setHintTextColor(pal.mut2); hint = "输入英文单词"
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { if (s != null && s.isNotEmpty() && e.onInput(s.toString())) s.clear() }
            })
            setOnEditorActionListener { v, _, _ -> val t = text?.toString().orEmpty(); if (e.onSubmit(t)) text?.clear(); true }
            edit.value = this
        } }, modifier = Modifier.fillMaxSize())
    }
    if (autoFocus) LaunchedEffect(Unit) { delay(200); edit.value?.let { v -> v.requestFocus(); (v.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(v, 0) } }
}

@Composable
private fun PauseOverlay(onResume: () -> Unit, onRestart: () -> Unit, onEnd: () -> Unit, onSaveExit: () -> Unit) {
    val c = LocalYejian.current
    Box(Modifier.fillMaxSize().background(c.bg.copy(alpha = 0.92f)).clickableNoRipple { }, contentAlignment = Alignment.Center) {
        Column(Modifier.padding(32.dp).widthIn(max = 360.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("已暂停", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(6.dp)); Caption("进度已自动保存，退出 App 回来也能继续")
            Spacer(Modifier.height(24.dp))
            PrimaryButton("继续", Modifier.fillMaxWidth(), onClick = onResume)
            Spacer(Modifier.height(10.dp)); SecondaryButton("重新开始（同一批词）", Modifier.fillMaxWidth(), onClick = onRestart)
            Spacer(Modifier.height(10.dp)); SecondaryButton("结束本局，看结算", Modifier.fillMaxWidth(), onClick = onEnd)
            Spacer(Modifier.height(10.dp)); SecondaryButton("保存并退出", Modifier.fillMaxWidth(), onClick = onSaveExit)
        }
    }
}

// ———————————— 结算 ————————————

@Composable
fun GameResultsScreen(state: AppState, req: PlayRequest, r: GameResult, onExit: () -> Unit) {
    val c = LocalYejian.current; val dark = isDarkGame(); val pal = remember(dark) { GamePalette(dark) }
    val meta = req.meta
    BackHandler(onBack = onExit)
    val list = state.game.list(meta.listId)
    val title = when (meta.mode) { SessionMeta.MODE_CAMPAIGN -> meta.title + " · 第 " + (meta.levelIndex + 1) + " 关"; else -> meta.title }
    val head = when { r.cleared && r.stars > 0 -> "通关！"; r.cleared -> "差一点"; r.outcome == GameEngine.Outcome.TIME_UP.name -> "时间到"; r.outcome == GameEngine.Outcome.QUIT.name && meta.mode == SessionMeta.MODE_FREE && req.settings.levelRule == LevelRule.ENDLESS -> "本局结束"; else -> "再接再厉" }
    val roll = remember { Animatable(0f) }
    LaunchedEffect(r) { delay(300); roll.animateTo(r.score.toFloat(), tween(1200)) }
    val starAnims = remember { List(3) { Animatable(0f) } }
    LaunchedEffect(r) { starAnims.forEachIndexed { i, a -> if (i < r.stars) launch { delay(750L + i * 400L); a.animateTo(1f, tween(450)) } } }
    var added by remember { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(56.dp))
        Text(title, color = c.text2, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(10.dp))
        Text(head, fontSize = 36.sp, fontWeight = FontWeight.Bold, color = c.text)
        Spacer(Modifier.height(18.dp))
        Stars(r.stars, starAnims.map { it.value }, pal)
        Spacer(Modifier.height(18.dp))
        Text("得分", color = c.text2, style = MaterialTheme.typography.bodyMedium)
        Text(roll.value.toInt().toString(), fontSize = 48.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, color = c.text)
        Spacer(Modifier.height(16.dp))
        YCard(Modifier.fillMaxWidth(), padding = 0.dp) {
            StatLine("正确率", (r.accuracy * 100).toInt().toString() + "%")
            GroupDivider()
            StatLine("用时", fmtDuration(r.durationMs))
            GroupDivider()
            StatLine("错词", r.wrongWords.size.toString(), if (r.wrongWords.isNotEmpty()) Color(pal.red) else null)
            GroupDivider()
            StatLine("最高连击", "×" + r.maxCombo)
        }
        if (r.wrongWords.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text(r.wrongWords.take(12).joinToString("  ·  ") { it.word } + if (r.wrongWords.size > 12) " …" else "", color = c.text2, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            SecondaryButton(added?.let { "已加入闪卡（" + it + " 张）" } ?: "错词加入闪卡", Modifier.fillMaxWidth(), enabled = added == null) { added = state.addGameWordsToCards(r.wrongWords) }
        }
        Spacer(Modifier.height(22.dp))
        val nextCampaign = meta.mode == SessionMeta.MODE_CAMPAIGN && list != null && r.cleared && r.stars > 0 && meta.levelIndex + 1 < list.levelCount
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton("只练错词", Modifier.weight(1f), enabled = r.wrongWords.isNotEmpty()) {
                state.game.playing.value = PlayRequest(r.wrongWords, req.settings.copy(levelRule = LevelRule.FIXED, fixedLevels = 1, perRound = 0), SessionMeta(SessionMeta.MODE_WRONG, "错词练习", meta.listId, meta.levelIndex, System.currentTimeMillis())) }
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
    state.game.playing.value = PlayRequest(words, GamePresets.campaign(idx + 1, l.levelSize), SessionMeta(SessionMeta.MODE_CAMPAIGN, "词单闯关", l.id, idx, System.currentTimeMillis()))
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
    val starPath = remember { Path().apply { for (i in 0 until 10) { val a = -PI / 2 + i * PI / 5; val rad = if (i % 2 == 1) 0.46f else 1f
        val x = (kotlin.math.cos(a) * rad).toFloat(); val y = (kotlin.math.sin(a) * rad).toFloat(); if (i == 0) moveTo(x, y) else lineTo(x, y) }; close() } }
    Canvas(Modifier.width(if (big) 240.dp else 72.dp).height(if (big) 96.dp else 24.dp)) {
        val u = size.width / 240f
        val pos = listOf(Triple(42f, 58f, 34f), Triple(120f, 46f, 44f), Triple(198f, 58f, 34f))
        pos.forEachIndexed { i, (x, y, r0) ->
            val r = r0 * u
            withTransform({ translate(x * u, y * u); scale(r, r, androidx.compose.ui.geometry.Offset.Zero) }) {
                drawPath(starPath, Color(if (pal.dark) 0xFF262523.toInt() else 0xFFEDEAE3.toInt()))
                drawPath(starPath, Color(if (pal.dark) 0xFF3A3834.toInt() else 0xFFDAD5CB.toInt()), style = Stroke(1.2f / r0))
            }
            val p = if (i < n) anim.getOrElse(i) { 1f } else 0f
            if (p > 0f) withTransform({ translate(x * u, y * u); val s = r * Ease.lerp(0.2f, 1f, Ease.outBack(p)); scale(s, s, androidx.compose.ui.geometry.Offset.Zero) }) {
                drawPath(starPath, Color(pal.gold).copy(alpha = Ease.clamp(p * 3f))) }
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
