package app.yejian.english.ui.game

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.AppState
import app.yejian.english.ImageTicket
import app.yejian.english.ai.CachedImage
import app.yejian.english.ai.GameImagePipeline
import app.yejian.english.domain.game.*
import app.yejian.english.ui.*
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.YejianColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal fun difficultyAccent(d: Difficulty, c: YejianColors): Color = when (d) {
    Difficulty.HARD -> c.danger
    Difficulty.EASY -> c.success
    Difficulty.AUTO -> c.gold
    Difficulty.CUSTOM -> c.clay
    Difficulty.NORMAL -> c.primary
}

internal fun difficultySoft(d: Difficulty, c: YejianColors): Color = when (d) {
    Difficulty.HARD -> c.dangerSoft
    Difficulty.EASY -> c.successSoft
    Difficulty.AUTO -> c.goldSoft
    Difficulty.CUSTOM -> c.claySoft
    Difficulty.NORMAL -> c.sageSoft
}

internal fun difficultyMeta(d: Difficulty): String = when (d) {
    Difficulty.AUTO -> "渐进加速"
    Difficulty.EASY -> "19秒 · 5♥"
    Difficulty.NORMAL -> "12秒 · 3♥"
    Difficulty.HARD -> "7秒 · 2♥"
    Difficulty.CUSTOM -> "自定义"
}

/** 带 3D 底部厚度与弹性按压反馈的游戏主操作按钮。 */
@Composable
internal fun GameTactileButton(
    text: String,
    color: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val animatedBg by animateColorAsState(color, tween(220), label = "tactileBg")
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "tactileScale",
    )
    val pressOffset by animateFloatAsState(
        targetValue = if (pressed && enabled) 3f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "tactileOffset",
    )
    val shape = RoundedCornerShape(16.dp)
    Box(modifier = modifier.height(52.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .align(Alignment.BottomCenter)
                .clip(shape)
                .background((if (enabled) animatedBg else animatedBg.copy(alpha = 0.35f)).copy(alpha = 0.55f))
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .align(Alignment.TopCenter)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationY = pressOffset.dp.toPx()
                }
                .clip(shape)
                .background(if (enabled) animatedBg else animatedBg.copy(alpha = 0.45f))
                .clickable(
                    enabled = enabled,
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text,
                color = contentColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 触感难度选择卡片组（包含全部 5 种 Difficulty 模式）。 */
@Composable
internal fun DifficultyCardsGrid(
    selected: Difficulty,
    onPick: (Difficulty) -> Unit,
) {
    val c = LocalYejian.current
    val mainModes = remember { listOf(Difficulty.AUTO, Difficulty.EASY, Difficulty.NORMAL, Difficulty.HARD) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            mainModes.forEach { d ->
                val active = d == selected
                val accent = difficultyAccent(d, c)
                val bg by animateColorAsState(if (active) difficultySoft(d, c) else c.surface, tween(200), label = "diffBg")
                val border by animateColorAsState(if (active) accent else c.line, tween(200), label = "diffBorder")
                val titleColor by animateColorAsState(if (active) accent else c.text, tween(200), label = "diffTitle")
                val interaction = remember(d) { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    if (pressed) 0.94f else 1f,
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                    label = "diffScale",
                )
                Column(
                    Modifier
                        .weight(1f)
                        .graphicsLayer { scaleX = scale; scaleY = scale }
                        .clip(RoundedCornerShape(14.dp))
                        .background(bg)
                        .border(if (active) 1.8.dp else 1.dp, border, RoundedCornerShape(14.dp))
                        .clickable(interactionSource = interaction, indication = null) { onPick(d) }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(d.title, color = titleColor, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(difficultyMeta(d), color = c.text2, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val customActive = selected == Difficulty.CUSTOM
        val customBg by animateColorAsState(if (customActive) c.claySoft else c.bgAlt, tween(200), label = "customBg")
        val customBorder by animateColorAsState(if (customActive) c.clay else c.line, tween(200), label = "customBorder")
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(customBg)
                .border(1.dp, customBorder, RoundedCornerShape(12.dp))
                .clickable { onPick(Difficulty.CUSTOM) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "自定义速度与规则",
                color = if (customActive) c.clay else c.text2,
                fontSize = 12.sp,
                fontWeight = if (customActive) FontWeight.Bold else FontWeight.Medium,
            )
            Text(
                if (customActive) "已启用 · 沿用游戏自定义参数" else "点击切换 ›",
                color = if (customActive) c.clay else c.text3,
                fontSize = 11.sp,
            )
        }
    }
}

/** 单词配图展示与单次「生成配图」控件（复用 GameImagePipeline 与 GameImageCache）。 */
@Composable
internal fun WordPictureControl(
    state: AppState,
    word: GameWord,
    modifier: Modifier = Modifier,
    thumbSize: androidx.compose.ui.unit.Dp = 84.dp,
    onGenerated: (CachedImage) -> Unit = {},
    onOpenPicture: (CachedImage) -> Unit,
) {
    val c = LocalYejian.current
    val filled = remember(word) { state.fillGameMeanings(listOf(word)).firstOrNull() ?: word }
    var ticket by remember(filled.key) { mutableStateOf<ImageTicket?>(state.tasks.find("单词配图", listOf(filled))) }
    val ticketState = ticket?.state?.collectAsState()?.value ?: GameImagePipeline.State()
    val prepState by state.game.prep.state.collectAsState()
    val packVersion by state.imagePacks.version.collectAsState()

    val generatedCallback by rememberUpdatedState(onGenerated)
    val cached by produceState<CachedImage?>(
        initialValue = null,
        word.key,
        filled.key,
        packVersion,
        prepState.drawDone,
        prepState.running,
        prepState.run,
        ticket,
        ticketState.drawDone,
        ticketState.running,
    ) {
        value = withContext(Dispatchers.IO) {
            state.gameImageCache.find(filled)?.let(state.gameImageCache::get)
                ?: state.gameImageCache.find(word)?.let(state.gameImageCache::get)
        }
        val result = value
        if (result != null && ticket != null && ticketState.stage == GameImagePipeline.Stage.DONE) generatedCallback(result)
    }

    val imgConfigured = state.gameImageConfigured()
    val generating = ticketState.running || state.game.images.drawingNow(filled.key) || state.game.images.drawingNow(word.key)
    val matchedFailure = ticketState.failures.firstOrNull {
        it.key == filled.key || it.key == word.key || it.word.equals(word.word, ignoreCase = true)
    }?.reason ?: ticketState.failures.takeIf { it.size == 1 }?.first()?.reason
    val failure = when {
        ticketState.noModel -> "还没配置生图模型"
        matchedFailure != null -> matchedFailure
        cached == null && ticket != null && ticketState.stage == GameImagePipeline.Stage.STOPPED -> "生成已停止，请重试"
        cached == null && ticket != null && ticketState.stage == GameImagePipeline.Stage.DONE && ticketState.drawDone == 0 -> "没有生成图片，请检查生图模型和网络后重试"
        else -> null
    }

    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.bgAlt)
            .border(1.dp, c.line, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (cached != null) {
            val im = cached!!
            key(im.key, im.at) {
                BytesThumb(im.key + im.at, thumbSize, onClick = { onOpenPicture(im) }) {
                    state.gameImageCache.bytes(im.key)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("已有单词配图", style = MaterialTheme.typography.titleSmall, color = c.text, fontWeight = FontWeight.SemiBold)
                Caption("点缩略图可查看大图、对比或重画。")
                TextButton(
                    onClick = { onOpenPicture(im) },
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                ) {
                    Text("查看 / 重画配图 ›", fontSize = 12.sp)
                }
            }
        } else {
            Box(
                Modifier
                    .size(thumbSize)
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.track)
                    .border(1.dp, c.line, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (generating) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp, color = c.primary)
                } else {
                    Text("暂无图", fontSize = 12.sp, color = c.text3, fontWeight = FontWeight.Medium)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!imgConfigured) {
                    Text("未配置生图模型", style = MaterialTheme.typography.titleSmall, color = c.text, fontWeight = FontWeight.SemiBold)
                    Caption("配置生图模型后，可随时为单个单词补画配图。")
                    SecondaryButton("去设置生图模型", Modifier.fillMaxWidth()) {
                        state.goAiSettings.value = true
                    }
                } else {
                    Text(
                        if (generating) "正在为「${word.word}」生图…" else "这个单词还没有配图",
                        style = MaterialTheme.typography.titleSmall,
                        color = c.text,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!failure.isNullOrBlank() && !generating) {
                        Text(
                            "生图失败：$failure",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.warn,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Caption(if (generating) "完成后会自动刷新并缓存，可稍候。" else "立即调用当前生图模型画一张，并自动缓存。")
                    }
                    SecondaryButton(
                        text = when {
                            generating -> "正在生图…"
                            !failure.isNullOrBlank() -> "重新生成"
                            else -> "生成配图"
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !generating,
                    ) {
                        if (!generating) {
                            ticket = state.tasks.enqueue(
                                state.game.prep,
                                listOf(filled),
                                force = true,
                                abstractOk = true,
                                source = "单词配图",
                                skipFilter = true,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 点击关卡后弹出的「出战准备卡」（切换本关难度、内联预览单词、单字生图、一键开局）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LevelLaunchSheet(
    state: AppState,
    plan: StudyPlan,
    levelIndex: Int,
    now: Long,
    paused: GameSnapshot?,
    initialExpandWords: Boolean,
    onDismiss: () -> Unit,
    onChangeDifficulty: (Difficulty) -> Unit,
    onOpenFullPreview: () -> Unit,
    onResumePaused: () -> Unit,
    onAbandonPaused: () -> Unit,
    onStartLevel: () -> Unit,
) {
    val c = LocalYejian.current
    val rules = plan.rules
    val keys = remember(plan, levelIndex, now) { plan.keys(levelIndex, now).distinct() }
    val words = remember(plan, keys) { keys.mapNotNull { plan.words[it]?.w } }
    val prefs by state.game.prefs.collectAsState()
    val liveRules = remember(prefs, rules.speed, levelIndex, words.size) {
        prefs.copy(difficulty = rules.speed).levelRules(levelIndex, words.size.coerceAtLeast(1))
    }
    var wordsExpanded by remember(levelIndex, initialExpandWords) { mutableStateOf(initialExpandWords) }
    var batchPicExpanded by remember(levelIndex) { mutableStateOf(false) }
    var inspectedWord by remember { mutableStateOf<GameWord?>(null) }
    var viewingPicture by remember { mutableStateOf<CachedImage?>(null) }

    val accent = difficultyAccent(rules.speed, c)
    val fallText = "${(liveRules.fallSec * 10f).roundToInt() / 10f} 秒"
    val livesText = if (liveRules.lives <= 0) "无限生命" else "${liveRules.lives} 颗心"

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = c.bg,
        shape = RoundedCornerShape(topStart = Radii.sheet, topEnd = Radii.sheet),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "第 ${levelIndex + 1} 关",
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                            color = c.text,
                        )
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(c.sageSoft)
                                .padding(horizontal = 9.dp, vertical = 3.dp)
                        ) {
                            Text("${words.size} 词", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = c.primary)
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(c.goldSoft)
                                .padding(horizontal = 9.dp, vertical = 3.dp)
                        ) {
                            Text(rules.entry.title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = c.gold)
                        }
                    }
                    Caption("第 ${levelIndex / 50 + 1} 章 · 难度调整对本关立即生效")
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Close, "关闭", tint = c.text2, modifier = Modifier.size(18.dp))
                }
            }

            if (paused != null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.amberSoft)
                        .border(1.dp, c.amber.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("有一局已暂停：${paused.meta.title}", style = MaterialTheme.typography.titleSmall, color = c.amber, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("继续暂停局", Modifier.weight(1f)) { onDismiss(); onResumePaused() }
                        SecondaryButton("放弃暂停局", Modifier.weight(1f)) { onAbandonPaused() }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("选择本关难度", style = MaterialTheme.typography.labelLarge, color = c.text2, fontWeight = FontWeight.Bold)
                Text("● 实时生效", fontSize = 11.sp, color = c.success, fontWeight = FontWeight.SemiBold)
            }
            DifficultyCardsGrid(selected = rules.speed, onPick = onChangeDifficulty)

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.bgAlt)
                    .border(1.dp, c.line, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "下落 $fallText · 同屏 ${liveRules.maxOnScreen} 词 · $livesText",
                    fontSize = 12.sp,
                    color = c.text,
                    fontWeight = FontWeight.Medium,
                )
                Text("配图 ${liveRules.imagePct}%", fontSize = 11.sp, color = c.text2)
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(c.surface)
                    .border(1.dp, c.line, RoundedCornerShape(16.dp))
                    .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium))
                    .padding(12.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { wordsExpanded = !wordsExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("本关词表预览 (${words.size} 词)", style = MaterialTheme.typography.titleSmall, color = c.text, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (wordsExpanded) "收起词表" else "展开看词", fontSize = 12.sp, color = c.primary, fontWeight = FontWeight.SemiBold)
                        Icon(
                            if (wordsExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            null,
                            tint = c.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                AnimatedVisibility(
                    visible = wordsExpanded,
                    enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(180)),
                    exit = shrinkVertically(spring(stiffness = Spring.StiffnessMedium)) + fadeOut(tween(140)),
                ) {
                    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val previewSlice = words.take(12)
                        previewSlice.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { w ->
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(11.dp))
                                            .background(c.bgAlt)
                                            .border(1.dp, c.line, RoundedCornerShape(11.dp))
                                            .clickable { inspectedWord = w }
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(w.word, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(w.zh.ifBlank { "暂无释义" }, fontSize = 11.sp, color = c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                        if (words.size > 12) {
                            Caption("还有 ${words.size - 12} 个词，点下方进入完整关前预习。")
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Caption("点任意单词可查配图 / 生图")
                            TextButton(onClick = { onDismiss(); onOpenFullPreview() }) {
                                Text("完整关前预习 ›", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // 多关一键配图快捷入口（默认收起，点开直接复用分关配图）
            val picEnd = (levelIndex + rules.pictures.coerceAtLeast(1)).coerceAtMost(plan.levels.size)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(c.goldSoft)
                    .border(0.5.dp, c.gold.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 13.dp, vertical = 10.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { batchPicExpanded = !batchPicExpanded },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            if (picEnd > levelIndex + 1) "多关一键配图 · 第 ${levelIndex + 1}~${picEnd} 关"
                            else "多关一键配图 · 第 ${levelIndex + 1} 关起",
                            style = MaterialTheme.typography.titleSmall,
                            color = c.text,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "提前为连续多关批量生成助记插画",
                            fontSize = 11.5.sp,
                            color = c.text2,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (batchPicExpanded) "收起" else "展开",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.gold,
                        )
                        Icon(
                            if (batchPicExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = if (batchPicExpanded) "收起多关配图" else "展开多关配图",
                            tint = c.gold,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                AnimatedVisibility(
                    visible = batchPicExpanded,
                    enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(180)),
                    exit = shrinkVertically(spring(stiffness = Spring.StiffnessMedium)) + fadeOut(tween(140)),
                ) {
                    Box(Modifier.padding(top = 10.dp)) {
                        PictureWindow(
                            state = state,
                            id = "${plan.id}-launch-$levelIndex",
                            total = plan.levels.size,
                            current = levelIndex,
                            defaultCount = plan.rules.pictures,
                            hide = plan.rules.entry == EntryMode.DIRECT,
                        ) { a, b -> plan.window(a, b, now) }
                    }
                }
            }

            GameTactileButton(
                text = "▶ 开始第 ${levelIndex + 1} 关 · ${rules.speed.title}难度",
                color = accent,
                contentColor = c.onPrimary,
                enabled = paused == null && words.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                onDismiss()
                onStartLevel()
            }
        }
    }

    inspectedWord?.let { w ->
        AlertDialog(
            onDismissRequest = { inspectedWord = null },
            containerColor = c.surface,
            title = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(w.word, fontWeight = FontWeight.Bold, color = c.text)
                    IconActionButton(Icons.Default.PlayArrow, "朗读 ${w.word}") { state.speak(w.word) }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(w.zh.ifBlank { "暂无释义" }, style = MaterialTheme.typography.bodyLarge, color = c.text)
                    if (w.example.isNotBlank()) Caption(w.example)
                    WordPictureControl(state = state, word = w) { im ->
                        viewingPicture = im
                    }
                }
            },
            confirmButton = { TextButton({ inspectedWord = null }) { Text("关闭") } },
        )
    }

    PictureLayer(state, viewingPicture) { viewingPicture = null }
}

/** 顶部 HUD 打开的「训练营与词库」双标签抽屉（100% 保留全部复习与计划管理功能）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrainingAndLibrarySheet(
    state: AppState,
    plan: StudyPlan,
    now: Long,
    currentLevel: Int,
    paused: Boolean,
    initialTab: Int,
    onDismiss: () -> Unit,
    onOpenPage: (String) -> Unit,
    onTrain: (Int, List<String>, String) -> Unit,
    onRemoveSpecial: (String) -> Unit,
) {
    val c = LocalYejian.current
    var tab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = c.bg,
        shape = RoundedCornerShape(topStart = Radii.sheet, topEnd = Radii.sheet),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("训练营与词库", style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), color = c.text)
                    Caption("全部复习模式与计划管理完整保留")
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Close, "关闭", tint = c.text2, modifier = Modifier.size(18.dp))
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(c.track)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf("今日复习", "词库与计划管理").forEachIndexed { idx, label ->
                    val active = tab == idx
                    val bg by animateColorAsState(if (active) c.surface else Color.Transparent, tween(180), label = "tabBg")
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(bg)
                            .clickable { tab = idx }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) c.text else c.text2,
                        )
                    }
                }
            }

            if (tab == 0) {
                PracticeGrid(
                    p = plan,
                    now = now,
                    paused = paused,
                    open = { target -> onDismiss(); onOpenPage(target) },
                    train = { idx, keys, title -> onDismiss(); onTrain(idx, keys, title) },
                )
            } else {
                PictureWindow(
                    state = state,
                    id = plan.id,
                    total = plan.levels.size,
                    current = currentLevel,
                    defaultCount = plan.rules.pictures,
                    hide = plan.rules.entry == EntryMode.DIRECT,
                ) { a, b -> plan.window(a, b, now) }

                val items = listOf(
                    Triple("全部单词", "${plan.words.size} 词 · 筛选与置顶", "全部单词"),
                    Triple("难词本", "${plan.hardKeys().size} 词 · 手动与自动收集", "难词本"),
                    Triple("导入单词", "词表 / 生词本 / 序号导入", "导入单词"),
                    Triple("学习数据中心", "首轮进度 · 7日复习 · 趋势", "学习数据中心"),
                )
                items.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        pair.forEach { (title, sub, target) ->
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(c.surface)
                                    .border(0.5.dp, c.line.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                                    .clickable { onDismiss(); onOpenPage(target) }
                                    .padding(13.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(title, style = MaterialTheme.typography.titleSmall, color = c.text, fontWeight = FontWeight.Bold)
                                Text(sub, fontSize = 11.sp, color = c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                if (plan.specials.isNotEmpty()) {
                    Text("我的专项关", style = MaterialTheme.typography.titleSmall, color = c.text, fontWeight = FontWeight.Bold)
                    plan.specials.forEach { (name, keys) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(c.surface)
                                .border(1.dp, c.line, RoundedCornerShape(12.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton({ onDismiss(); onTrain(-1, keys, name) }, Modifier.weight(1f)) {
                                Text("$name · ${keys.size} 词")
                            }
                            IconActionButton(Icons.Default.Close, "移除专项关") { onRemoveSpecial(name) }
                        }
                    }
                }
            }
        }
    }
}

/** 游戏化「计划规则设置」：常用项视觉化一屏直达，高级规则默认折叠。 */
@Composable
internal fun GamePlanSettings(
    p: StudyPlan,
    save: (StudyPlan) -> Unit,
    remove: () -> Unit,
) {
    val c = LocalYejian.current
    var r by remember { mutableStateOf(p.rules) }
    var name by remember { mutableStateOf(p.name) }
    var showAdvanced by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlanInput(name, "计划名称") { name = it.take(30) }

        Text("默认闯关难度", style = MaterialTheme.typography.labelLarge, color = c.text2, fontWeight = FontWeight.Bold)
        DifficultyCardsGrid(selected = r.speed) { r = r.copy(speed = it) }

        Text("入关预习方式", style = MaterialTheme.typography.labelLarge, color = c.text2, fontWeight = FontWeight.Bold)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(13.dp))
                .background(c.track)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            EntryMode.entries.forEach { mode ->
                val active = r.entry == mode
                val bg by animateColorAsState(if (active) c.surface else Color.Transparent, tween(180), label = "entryBg")
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(bg)
                        .clickable { r = r.copy(entry = mode) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        mode.title,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) c.primary else c.text2,
                    )
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactStepperCard("每关新词", "${r.size} 词", r.size, 3..50, Modifier.weight(1f)) { r = r.copy(size = it) }
            CompactStepperCard("每日目标", "${r.daily} 关", r.daily, 1..50, Modifier.weight(1f)) { r = r.copy(daily = it) }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(c.bgAlt)
                .border(1.dp, c.line, RoundedCornerShape(16.dp))
                .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium))
                .padding(14.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { showAdvanced = !showAdvanced },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("高级规则", style = MaterialTheme.typography.titleSmall, color = c.text, fontWeight = FontWeight.Bold)
                    Caption("排词顺序 · 附加复习 · 阶段周期 · 难词自动收集")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (showAdvanced) "收起" else "展开", fontSize = 12.sp, color = c.primary, fontWeight = FontWeight.SemiBold)
                    Icon(
                        if (showAdvanced) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        null,
                        tint = c.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            AnimatedVisibility(
                visible = showAdvanced,
                enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(180)),
                exit = shrinkVertically(spring(stiffness = Spring.StiffnessMedium)) + fadeOut(tween(140)),
            ) {
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Caption("单词难度与游戏速度分开设置。调整分关只影响未开始的后续关卡，保留已编排的附加练习。")
                    PlanChoices(orders, r.order) { r = r.copy(order = it) }
                    NumberControl("每日新词目标", r.newGoal, 1..500) { r = r.copy(newGoal = it) }
                    NumberControl("每关附加复习", r.reviews, 0..30) { r = r.copy(reviews = it) }
                    NumberControl("每关附加难词", r.difficult, 0..30) { r = r.copy(difficult = it) }
                    NumberControl("阶段复习周期（天，0 关闭）", r.effectiveStageDays(), 0..30) { r = r.copy(stageDays = it, every = it) }
                    NumberControl("默认预生成关数", r.pictures, 1..30) { r = r.copy(pictures = it) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(r.skip, { r = r.copy(skip = it) })
                        Text("允许跳关", color = c.text)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(r.automatic, { r = r.copy(automatic = it) })
                        Text("自动收集难词", color = c.text)
                    }
                    if (r.automatic) {
                        Caption("满足任一条件或隔了较久又拼错即收录为难词。难词按 1、2、4 天短周期巩固，连续在不同日期拼对后回到普通间隔，置顶词除外。")
                        NumberControl("累计错误", r.threshold, 1..30) { r = r.copy(threshold = it) }
                        NumberControl("连续出错局数", r.consecutive, 1..5) { r = r.copy(consecutive = it) }
                        NumberControl("近 5 局出错", r.recentLimit, 1..5) { r = r.copy(recentLimit = it) }
                        NumberControl("累计漏答", r.misses, 1..20) { r = r.copy(misses = it) }
                    }
                    HorizontalDivider(color = c.line.copy(alpha = 0.6f))
                    TextButton({ deleting = true }) {
                        Text("删除计划", color = c.danger)
                    }
                }
            }
        }

        GameTactileButton(
            text = "保存计划",
            color = c.primary,
            contentColor = c.onPrimary,
            enabled = name.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            save(p.configure(r).copy(name = name.trim()))
        }
    }

    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            containerColor = c.surface,
            title = { Text("删除「${p.name}」？") },
            text = { Text("将删除本计划的关卡、难词、存档和学习进度。其他词单、全局对局历史和配图保留。") },
            confirmButton = { TextButton(remove) { Text("确认删除", color = c.danger) } },
            dismissButton = { TextButton({ deleting = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun CompactStepperCard(
    label: String,
    valueText: String,
    value: Int,
    range: IntRange,
    modifier: Modifier = Modifier,
    onChange: (Int) -> Unit,
) {
    val c = LocalYejian.current
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(label, fontSize = 11.sp, color = c.text2)
            Text(valueText, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.text)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(c.track)
                    .clickable(enabled = value > range.first) { onChange((value - 1).coerceIn(range)) },
                contentAlignment = Alignment.Center,
            ) {
                Text("−", fontWeight = FontWeight.Bold, color = if (value > range.first) c.text else c.text3)
            }
            Box(
                Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(c.track)
                    .clickable(enabled = value < range.last) { onChange((value + 1).coerceIn(range)) },
                contentAlignment = Alignment.Center,
            ) {
                Text("+", fontWeight = FontWeight.Bold, color = if (value < range.last) c.text else c.text3)
            }
        }
    }
}
