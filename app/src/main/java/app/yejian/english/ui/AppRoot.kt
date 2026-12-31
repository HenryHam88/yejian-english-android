package app.yejian.english.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yejian.english.AppState
import app.yejian.english.domain.srs.QueueKind
import app.yejian.english.domain.text.PasteImporter
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.ReadingPrefs

enum class Top(val zh: String) { TODAY("今天"), ARTICLES("文章"), VOCAB("词库"), GAME("游戏"), SETTINGS("设置") }

@Composable
fun AppRoot(state: AppState) {
    var previewPhoto by remember(state) { mutableStateOf<app.yejian.english.BackdropPhoto?>(null) }
    val ready by state.loaded.collectAsState()
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        if (ready && state.dailyBackdrop.state.value.current != null) state.dailyBackdrop.refreshIfNeeded()
    }
    LaunchedEffect(state, ready) {
        if (ready) {
            while (true) {
                val now = java.time.LocalDateTime.now()
                val next = now.toLocalDate().plusDays(1).atStartOfDay()
                val wait = java.time.Duration.between(now, next).toMillis().coerceAtLeast(1000L)
                kotlinx.coroutines.delay(wait + 1000L)
                if (state.dailyBackdrop.state.value.current != null) state.dailyBackdrop.refreshIfNeeded()
            }
        }
    }
    CompositionLocalProvider(
        androidx.compose.material3.LocalContentColor provides LocalYejian.current.text,
        LocalDailyBackdrop provides state.dailyBackdrop,
        LocalBackdropPreview provides { photo: app.yejian.english.BackdropPhoto -> previewPhoto = photo },
    ) {
        ThemedAppRoot(state)
        previewPhoto?.let { photo ->
            DailyPhotoPreviewDialog(state.dailyBackdrop, photo) { previewPhoto = null }
        }
    }
}

@Composable
private fun ThemedAppRoot(state: AppState) {
    val ready by state.loaded.collectAsState()
    val error by state.loadError.collectAsState()
    if (!ready) {
        Box(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (error == null) CircularProgressIndicator()
                else {
                    Text(error.orEmpty())
                    val busy by state.restoring.collectAsState()
                    val undo by state.canUndoRestore.collectAsState()
                    if (busy) CircularProgressIndicator() else {
                        TextButton({ state.startLoading() }) { Text("重新读取") }
                        if (undo) {
                            var confirm by remember { mutableStateOf(false) }
                            TextButton({ confirm = true }) { Text("回退上一次恢复") }
                            if (confirm) AlertDialog(onDismissRequest={ confirm=false },
                                text={ Text("将覆盖恢复后新增的学习记录，回到恢复前？") },
                                confirmButton={ TextButton({ confirm=false; state.applyRestore() }) { Text("确认回退") } },
                                dismissButton={ TextButton({ confirm=false }) { Text("取消") } })
                        }
                        state.restoreMessage.collectAsState().value?.let { Text(it) }
                    }
                }
            }
        }
        return
    }
    val gp by state.game.prefs.collectAsState()
    Box(Modifier.fillMaxSize()) {
        var question by remember { mutableStateOf<String?>(null) }
        CompositionLocalProvider(LocalAsk provides { text: String -> question = text }) { AppRootContent(state) }
        question?.let { HelpDialog(state, it) { question = null } }
        val cardError by state.cardWriteError.collectAsState()
        cardError?.let { message ->
            AlertDialog(onDismissRequest={ state.cardWriteError.value=null },text={ Text(message) },
                confirmButton={ TextButton({ state.cardWriteError.value=null }) { Text("知道了") } })
        }
        val restoring by state.restoring.collectAsState()
        if (restoring) androidx.compose.ui.window.Dialog({},properties=androidx.compose.ui.window.DialogProperties(
            dismissOnBackPress=false,dismissOnClickOutside=false)) {
            Surface(shape=MaterialTheme.shapes.large) {
                Column(Modifier.padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Text("正在更新学习数据，请稍候", Modifier.padding(top=12.dp))
                }
            }
        }
        val failed by state.game.writeFailed.collectAsState()
        if (failed) Surface(Modifier.align(Alignment.TopCenter).statusBarsPadding()) {
            TextButton({ state.retryGameSave() }) { Text("游戏进度未保存，检查存储后点此重试") }
        }
        if (gp.fpsOverlay) app.yejian.english.ui.game.FpsOverlay(Modifier.align(androidx.compose.ui.Alignment.TopEnd).statusBarsPadding().padding(top = 4.dp, end = 8.dp))
    }
}

@Composable
private fun AppRootContent(state: AppState) {
    var top by rememberSaveable { mutableStateOf(Top.TODAY) }
    var openArticle by rememberSaveable { mutableStateOf<String?>(null) }
    var importing by rememberSaveable { mutableStateOf(false) }
    var importTarget by rememberSaveable { mutableStateOf(app.yejian.english.domain.space.DEFAULT_SPACE_ID) }
    val shelfState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var openSpace by rememberSaveable { mutableStateOf<String?>(null) }
    val c = LocalYejian.current
    val goAi by state.goAiSettings.collectAsState()
    BackHandler(enabled = top != Top.TODAY) { top = Top.TODAY }
    if (goAi && (top != Top.SETTINGS || openArticle != null || importing)) {
        val voice by state.goVoiceSettings.collectAsState()
        fun backFromConfig() {
            if (voice) state.goVoiceSettings.value = false else state.goAiSettings.value = false
        }
        androidx.compose.ui.window.Dialog(::backFromConfig,
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize().systemBarsPadding().imePadding(),color = c.bg) {
                Box(Modifier.padding(horizontal = 18.dp)) {
                    if (voice) VoicePage(state, ::backFromConfig) else AiModelsScreen(state, ::backFromConfig)
                }
            }
        }
    }
    // 文章「练习」里点了拼写游戏：切到游戏页，直接进选词（这篇文章的生词）
    if(state.tasks.show) TaskPanel(state) { item ->
        val a=state.articles.value.firstOrNull { state.translationKey(it)==item.articleKey }
        if(a!=null) {
            state.targetDraft=item.draft
            state.openTab=if(item.draft==null) 0 else 2
            openArticle=a.id
        } else if(item.gallery) {
            state.game.go(app.yejian.english.game.GameScreen.Gallery)
            top=Top.GAME
        } else if(item.name.contains("词库") || item.name.contains("导入")) top=Top.VOCAB
        state.tasks.show=false
    }
    val gReq by state.game.request.collectAsState()
    var articleGame by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(gReq) { gReq?.let { r ->
        state.lookup.close()
        articleGame = openArticle != null && r.articleId == openArticle
        if (!articleGame) { openArticle = null; importing = false; top = Top.GAME }
        state.game.go(app.yejian.english.game.GameScreen.Picker("free", r.articleId)); state.game.request.value = null } }
    val articlePages = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    // 正在玩：全屏（隐藏底部导航），按系统栏 + 输入法留出空间，键盘弹出时游戏区跟着缩
    val playing by state.game.playing.collectAsState()
    playing?.let { req ->
        Box(Modifier.fillMaxSize().background(c.bg).windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime))) {
            app.yejian.english.ui.game.GamePlayRoute(state, req) { state.game.playing.value = null }
        }
        return
    }
    val art = openArticle?.let { id -> state.articles.collectAsState().value.firstOrNull { it.id == id } }
    if (art != null) {
        val gamePage by state.game.screen.collectAsState()
        if (articleGame && gamePage != app.yejian.english.game.GameScreen.Hub) {
            Surface(Modifier.fillMaxSize().systemBarsPadding().imePadding(),color=c.bg) {
                Box(Modifier.padding(horizontal=16.dp)) { app.yejian.english.ui.game.GameTab(state) }
            }
        } else {
            LaunchedEffect(Unit) { articleGame = false }
            articlePages.SaveableStateProvider(art.id) { ArticleScreen(state, art) { articlePages.removeState(art.id); openArticle = null } }
        }
        return
    }
    // 导入成功：直达文章工作区；返回时回到该文章所在空间
    if (importing) { ImportScreen(state, importTarget, onCancel = { importing = false }, onOpenShelf = { spaceId -> importing = false; top = Top.ARTICLES; openSpace = spaceId }, onOpenSettings = { importing = false; top = Top.SETTINGS }) { id -> importing = false; top = Top.ARTICLES; openSpace = state.article(id)?.spaceId ?: importTarget; openArticle = id }; return }
    val sp = openSpace
    if (top == Top.ARTICLES && sp != null) { shelfState.SaveableStateProvider("space:" + sp) { SpaceDetailScreen(state, sp, onBack = { openSpace = null }, onImport = { t -> importTarget = t; importing = true }, onOpen = { openArticle = it }) }; return }
    val importInbox = { importTarget = app.yejian.english.domain.space.DEFAULT_SPACE_ID; importing = true }
    val settingsSub by state.settingsSubPage.collectAsState()
    val gameSub by state.game.subPage.collectAsState()
    // 纸面背景
    Box(Modifier.fillMaxSize().background(c.bg)) {
    Scaffold(containerColor = Color.Transparent, contentColor = c.text, bottomBar = {
        if (!(top == Top.SETTINGS && settingsSub) && !(top == Top.GAME && gameSub)) {
            // 悬浮胶囊底栏（暖纸/墨岩浮层 + 柔光阴影 + 轻胶囊高亮）
            Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 10.dp), contentAlignment = Alignment.Center) {
                val navShape = RoundedCornerShape(30.dp)
                Surface(
                    modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(),
                    shape = navShape,
                    color = c.surface.copy(alpha = if (c.isDark) 0.94f else 0.96f),
                    shadowElevation = if (c.isDark) 10.dp else 9.dp,
                    border = androidx.compose.foundation.BorderStroke(0.5.dp, c.line.copy(alpha = if (c.isDark) 0.6f else 0.7f)),
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Top.entries.forEach { t ->
                            val icon = when (t) { Top.TODAY -> app.yejian.english.R.drawable.paper_today; Top.ARTICLES -> app.yejian.english.R.drawable.paper_articles; Top.VOCAB -> app.yejian.english.R.drawable.paper_vocab; Top.GAME -> app.yejian.english.R.drawable.paper_game; Top.SETTINGS -> app.yejian.english.R.drawable.paper_settings }
                            val sel = top == t
                            val pillBg = if (sel) c.primary.copy(alpha = if (c.isDark) 0.18f else 0.10f) else Color.Transparent
                            val fg = if (sel) c.primary else c.text2
                            Column(Modifier.weight(1f).heightIn(min = 52.dp).clip(RoundedCornerShape(24.dp))
                                .background(pillBg)
                                .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Tab) { top = t }
                                .semantics { role = Role.Tab; selected = sel },
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Icon(androidx.compose.ui.res.painterResource(icon), null, tint = fg, modifier = Modifier.size(22.dp))
                                Spacer(Modifier.height(2.dp))
                                Text(t.zh, style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium),
                                    color = fg)
                            }
                        }
                    }
                }
            }
        }
    }) { pad ->
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
            val edge = edgePadding(maxWidth)
            val wide = maxWidth >= 600.dp
            Box(Modifier.fillMaxSize().padding(horizontal = edge).let { if (wide) it.widthIn(max = 760.dp).align(Alignment.TopCenter) else it }) {
                when (top) {
                    Top.TODAY -> TodayScreen(state, onImport = {
                        val selected = state.selectedSpace.value
                        importTarget = if (selected == app.yejian.english.domain.space.ALL_SPACES)
                            app.yejian.english.domain.space.DEFAULT_SPACE_ID else state.spaceBook.resolve(selected)
                        importing = true
                    }, onOpen = { openArticle = it }, onPlans = {
                        state.game.go(app.yejian.english.game.GameScreen.Plans())
                        top = Top.GAME
                    })
                    Top.ARTICLES -> shelfState.SaveableStateProvider("shelf") {
                        var spaces by rememberSaveable { mutableStateOf(false) }
                        if (spaces) {
                            BackHandler { spaces = false }
                            ShelfHome(state, returnToLibrary = { spaces = false }, onImport = importInbox, onOpenSpace = { openSpace = it }, onOpen = { openArticle = it })
                        } else SpaceDetailScreen(state, app.yejian.english.domain.space.ALL_SPACES,
                            onBack = { top = Top.TODAY }, onImport = { importInbox() },
                            onOpen = { openArticle = it }, manageSpaces = { spaces = true })
                    }
                    Top.VOCAB -> BanksScreen(state)
                    Top.GAME -> app.yejian.english.ui.game.GameTab(state)
                    Top.SETTINGS -> SettingsScreen(state)
                }
            }
        }
    }
    }
}

@Composable fun PageTitle(t: String) { Text(t, style = MaterialTheme.typography.headlineLarge.copy(fontSize = 32.sp, fontWeight = FontWeight.Medium), color = LocalYejian.current.text, modifier = Modifier.padding(top = 18.dp, bottom = 14.dp).semantics { heading() }) }

@Composable
fun VocabScreen(state: AppState) {
    val v by state.cardsVersion.collectAsState()
    val cards = remember(v) { state.book.cards.values.toList() }
    LazyColumn {
        item { PageTitle("词库"); Caption("我的卡片 ${cards.size} 张 · 考试词库（CET-4/6、TEM-4/8）待接入授权数据"); Spacer(Modifier.height(8.dp)) }
        items(cards, key = { it.id }) { card ->
            val s = state.scheduler.state(card.id)
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Text(card.point.headword + "  ·  " + card.point.pos, style = MaterialTheme.typography.titleMedium)
                Caption(card.senseZh + " · " + (if (card.mode.name == "SPELL") "拼写" else "理解") + " · " + (if (s.isNew) "新卡" else "已学 ${s.reps} 次") + " · 出处 ${card.occurrences.size}")
            }
            Hairline()
        }
    }
}

@Composable
fun ReadingPrefsEditor(p: ReadingPrefs, onChange: (ReadingPrefs) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val chipColors = FilterChipDefaults.filterChipColors(selectedContainerColor = LocalYejian.current.hero, selectedLabelColor = LocalYejian.current.onHero, containerColor = LocalYejian.current.surface, labelColor = LocalYejian.current.text2)
        FilterChip(p.serif, { onChange(p.copy(serif = true)) }, { Text("衬线") }, Modifier.heightIn(min = 48.dp), colors = chipColors)
        FilterChip(!p.serif, { onChange(p.copy(serif = false)) }, { Text("无衬线") }, Modifier.heightIn(min = 48.dp), colors = chipColors)
    }
    Text("字号 ${p.sizeSp}sp", style = MaterialTheme.typography.bodyMedium)
    Slider(p.sizeSp.toFloat(), { onChange(p.copy(sizeSp = it.toInt())) }, valueRange = 16f..32f, steps = 15, colors = ySliderColors())
    Text("行距 ${"%.2f".format(p.lineHeight)}", style = MaterialTheme.typography.bodyMedium)
    Slider(p.lineHeight, { onChange(p.copy(lineHeight = (it * 20).toInt() / 20f)) }, valueRange = 1.3f..2.0f, colors = ySliderColors())
}


@Composable
private fun TaskPanel(state: AppState, open:(app.yejian.english.WorkItem)->Unit) {
    val tasks=state.tasks
    var retry by remember { mutableStateOf<app.yejian.english.WorkItem?>(null) }
    AlertDialog(onDismissRequest={ tasks.show=false },title={ Text("任务中心") },
        text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val organizer=state.organizer
                val draft by organizer.draft.collectAsState()
                val status by organizer.busy.collectAsState()
                if(draft.pages.isNotEmpty() || status.isNotBlank()){
                    Text("智能导入 · "+status.ifBlank {if(draft.saved)"已保存" else "草稿已保留"})
                    Caption("共 "+draft.pages.size+" 页 · 进入导入文章 → AI 智能导入继续")
                    if(status.isNotBlank())TextButton({organizer.pause()}){Text("暂停识别")}
                }else if(tasks.items.isEmpty()) Text("暂无任务")
                val articles by state.articles.collectAsState()
                listOf("进行中","等待确认","未完成","最近完成").forEach { group ->
                    val rows=tasks.items.filter { it.status==group }
                    if(rows.isNotEmpty()) Text(group,style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(vertical=8.dp))
                    rows.forEach { item ->
                        val valid=item.articleKey==null || articles.any { state.translationKey(it)==item.articleKey }
                        Text(item.name,style=MaterialTheme.typography.bodyLarge)
                        Caption(if(valid) item.detail else "原文已删除或更新")
                        Row {
                            if(valid && (item.gallery || item.articleKey!=null || item.name.contains("词库"))) TextButton({ open(item) }) { Text("查看") }
                            if(item.cards.any { state.book.cards[it]?.excluded==false && state.scheduler.state(it).isNew }) {
                                TextButton({ tasks.review=item.cards; tasks.show=false }) { Text("学习新卡") }
                            }
                            item.cancel?.let { stop -> TextButton({ stop() }) { Text("停止") } }
                            if(valid && item.retry!=null) TextButton({ retry=item }) { Text("重试失败项") }
                        }
                        HorizontalDivider()
                    }
                }
                Caption("离开页面可继续运行。进程结束可能中断任务，已发送的网络请求可能计费。")
            }
        },confirmButton={ TextButton({ tasks.show=false }) { Text("关闭") } })
    retry?.let { item ->
        AlertDialog(onDismissRequest={retry=null},text={Text("之前的请求可能已经计费。确认重新发送失败项？")},
            confirmButton={TextButton({retry=null;item.retry?.invoke()}) {Text("确认重试")}},
            dismissButton={TextButton({retry=null}) {Text("取消")}})
    }
}
