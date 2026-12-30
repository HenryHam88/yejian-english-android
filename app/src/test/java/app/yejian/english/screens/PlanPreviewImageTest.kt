package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.*
import app.yejian.english.ai.config.*
import app.yejian.english.domain.game.*
import app.yejian.english.ui.game.*
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.YejianTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
class PlanPreviewImageTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var s: AppState
    private lateinit var server: HttpServer
    private val calls = AtomicInteger()
    @Volatile private var gate: CountDownLatch? = null
    @Volatile private var failMode = false
    private val apple = GameWord("apple", "苹果")
    private val about = GameWord("about", "关于")

    private fun png(): ByteArray {
        val b = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        b.eraseColor(android.graphics.Color.rgb(90, 140, 100))
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    @Before fun setup() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            ex.requestBody.readBytes()
            calls.incrementAndGet()
            gate?.await(15, TimeUnit.SECONDS)
            val encoded = java.util.Base64.getEncoder().encodeToString(png())
            val body = if (failMode) "{\"error\":{\"message\":\"test failure\"}}" else "{\"data\":[{\"b64_json\":\"" + encoded + "\"}]}"
            val bytes = body.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(if (failMode) 400 else 200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val vault = InMemoryVault()
        AppState::class.java.getDeclaredField("vault").apply { isAccessible = true }.set(s, vault)
        vault.put("provider_key_test", "test-only", "")
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.currentTimeMillis() - t0 > 20_000) fail("app timeout")
            Thread.sleep(30)
        }
        s.gameImageCache.load()
        s.gameImageCache.all().forEach { s.gameImageCache.delete(it.key) }
        s.aiBook.data = AiBookData(
            providers = listOf(AiProvider("test", "custom", "测试生图", "http://127.0.0.1:" + server.address.port, listOf("test-image"))),
            assignments = mapOf("IMAGE" to ModelChoice("test", "test-image"))
        )
        s.saveAiBook()
    }

    @After fun cleanup() {
        gate?.countDown()
        if (::server.isInitialized) server.stop(0)
    }

    private fun settle(ms: Long = 350) {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < ms) {
            shadowOf(Looper.getMainLooper()).idle()
            rule.waitForIdle()
            Thread.sleep(30)
        }
    }
    private fun exists(text: String, substring: Boolean = false) =
        rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    private fun waitText(text: String, substring: Boolean = false, timeout: Long = 12_000) {
        val t0 = System.currentTimeMillis()
        while (!exists(text, substring)) {
            if (System.currentTimeMillis() - t0 > timeout) {
                val texts = rule.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes()
                    .mapNotNull { n -> n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString { it.text }.takeIf { it.isNotBlank() } }
                fail("未显示：" + text + "；当前界面：" + texts.joinToString(" | ") + "；生图状态：" + s.game.prep.state.value)
            }
            settle(100)
        }
        settle(200)
    }
    private fun click(text: String) {
        waitText(text)
        rule.onAllNodesWithText(text).onLast().performClick()
        settle()
    }
    private fun render(content: @Composable () -> Unit) {
        rule.setContent {
            YejianTheme(dark = false) {
                Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) {
                    Box(Modifier.fillMaxSize().padding(horizontal = 20.dp)) { content() }
                }
            }
        }
        settle()
    }
    private fun savePlan(w: GameWord): StudyPlan {
        val p = StudyPlan("p", "测试计划", rules = PlanRules(size = 3)).append(listOf(PlanWord(w, 1, "测试", 1)))
        s.game.savePlan(p)
        return p
    }
    private fun shot(name: String) {
        val dir = File("/workspace/yejian-ui-demo/image-fix-tests").apply { mkdirs() }
        val roots = rule.onAllNodes(isRoot()).fetchSemanticsNodes()
        val views = roots.map { (it.root as androidx.compose.ui.platform.ViewRootForTest).view.rootView }.distinct()
        val first = views.first()
        val bmp = Bitmap.createBitmap(first.width, first.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        views.forEach { v ->
            val loc = IntArray(2)
            v.getLocationOnScreen(loc)
            canvas.save()
            canvas.translate(loc[0].toFloat(), loc[1].toFloat())
            v.draw(canvas)
            canvas.restore()
        }
        File(dir, name + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun openPreview(w: GameWord) {
        savePlan(w)
        render { PlanScreen(s, "p") }
        click("继续第 1 关")
        click(w.word)
        waitText("朗读")
    }
    private fun openLaunch(w: GameWord) {
        val p = savePlan(w)
        render {
            LevelLaunchSheet(
                state = s, plan = p, levelIndex = 0, now = s.game.now(), paused = null,
                initialExpandWords = true, onDismiss = {}, onChangeDifficulty = {},
                onOpenFullPreview = {}, onResumePaused = {}, onAbandonPaused = {}, onStartLevel = {}
            )
        }
        click(w.word)
    }
    private fun checkRedraw(name: String) {
        click("查看 / 重画配图 ›")
        waitText("从相册选图")
        rule.onNodeWithText("从相册选图").assertIsDisplayed()
        rule.onNodeWithText("重新生成").assertIsDisplayed()
        shot(name)
        val width = rule.onAllNodes(isDialog()).onLast().fetchSemanticsNode().size.width
        val screen = rule.onAllNodes(isRoot()).fetchSemanticsNodes().maxOf { it.size.width }
        assertEquals(screen, width)
        click("重新生成")
        waitText("重画配图", substring = true)
        rule.onNodeWithText("重画配图 ·", substring = true).assertIsDisplayed()
        rule.onNodeWithText("加入重画队列").performScrollTo().assertIsDisplayed()
        shot(name + "-redraw")
        assertEquals(0, calls.get())
    }

    @Test fun previewWordOpensImageAndRedraw() {
        s.gameImageCache.putStored(apple, png())
        openPreview(apple)
        checkRedraw("preview")
    }

    @Test fun launchCardWordOpensImageAndRedraw() {
        s.gameImageCache.putStored(apple, png())
        openLaunch(apple)
        checkRedraw("launch")
    }

    @Test fun closingImageReturnsToWordDetail() {
        s.gameImageCache.putStored(apple, png())
        openLaunch(apple)
        click("查看 / 重画配图 ›")
        waitText("从相册选图")
        rule.onNodeWithText("取消").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("从相册选图").assertDoesNotExist()
        rule.onNodeWithText("查看 / 重画配图 ›").assertIsDisplayed()
    }

    @Test fun manualGenerationDrawsFunctionWordAndRefreshes() {
        assertTrue(GameImagePick.drawable(listOf(about), emptyMap(), true).isEmpty())
        val m = ImageModel("http://127.0.0.1:" + server.address.port, "test-only", "test-image", "test", 1)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        var direct = 0
        val pipe = GameImagePipeline(scope, DepictabilityChecker({ null }), s.game.images, { emptyMap() }, {}, { m },
            generatorOf = { ImageGenerator { direct++; png() } })
        try {
            runBlocking {
                withTimeout(10_000) { pipe.start(listOf(about), force = true, abstractOk = true).join() }
                assertEquals(0, direct)
                assertNull(s.gameImageCache.find(about))
                withTimeout(10_000) { pipe.start(listOf(about), force = true, skipFilter = true).join() }
                assertEquals(1, direct)
                assertNotNull(s.gameImageCache.find(about))
            }
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
        s.gameImageCache.delete(about.key)

        openLaunch(about)
        waitText("生成配图")
        val before = s.imagePacks.version.value
        gate = CountDownLatch(1)
        click("生成配图")
        waitText("正在生图…")
        rule.onNodeWithText("正在生图…").assertIsNotEnabled()
        gate!!.countDown()
        waitText("查看 / 重画配图 ›")
        assertEquals(1, calls.get())
        val key = s.gameImageCache.find(about)
        assertNotNull(key)
        assertTrue(s.gameImageCache.bytes(key!!)!!.isNotEmpty())
        assertTrue(s.imagePacks.version.value > before)
        click("查看 / 重画配图 ›")
        waitText("从相册选图")
    }

    @Test fun previewDetailsGenerateFunctionWord() {
        openPreview(about)
        click("生成配图")
        waitText("查看 / 重画配图 ›")
        assertEquals(1, calls.get())
        assertNotNull(s.gameImageCache.find(about))
    }

    @Test fun failureCanBeRetried() {
        failMode = true
        render { WordPictureControl(s, about, onOpenPicture = {}) }
        click("生成配图")
        waitText("生图失败", substring = true)
        assertNull(s.gameImageCache.find(about))
        failMode = false
        click("重新生成")
        waitText("查看 / 重画配图 ›")
        assertNotNull(s.gameImageCache.find(about))
    }

    @Test fun studyCardSwapsToLargeImageImmediately() {
        render {
            var selected by remember { mutableStateOf<CachedImage?>(null) }
            val staticImages = remember { emptyMap<String, CachedImage>() }
            StudyCards(s, listOf(about), 0, staticImages, { selected = it }, {}, "开始闯关", {})
            PictureLayer(s, selected) { selected = null }
        }
        waitText("生成配图")
        click("生成配图")
        val large = SemanticsMatcher("196dp 配图") { node ->
            val d = node.layoutInfo.density.density
            kotlin.math.abs(node.size.width / d - 196f) < 1f && kotlin.math.abs(node.size.height / d - 196f) < 1f
        }
        val t0 = System.currentTimeMillis()
        while (rule.onAllNodes(large, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
            if (System.currentTimeMillis() - t0 > 12_000) fail("卡片没有显示 196dp 配图")
            settle(100)
        }
        settle(300)
        rule.onNodeWithText("生成配图").assertDoesNotExist()
        assertNotNull(s.gameImageCache.find(about))
        assertEquals(1, calls.get())
        shot("study-card")
        rule.onAllNodes(large, useUnmergedTree = true).onFirst().performClick()
        waitText("从相册选图")
        rule.onNodeWithText("从相册选图").assertIsDisplayed()
    }

    @Test fun alternateImageOpensComparisonAboveLaunchCard() {
        val im = s.gameImageCache.putStored(apple, png())
        s.imagePacks.alts.add(im.key, apple, png())
        s.imagePacks.changed()
        openLaunch(apple)
        click("查看 / 重画配图 ›")
        waitText("从相册选图")
        settle(300)
        val alt = SemanticsMatcher("52dp 备选图") { node ->
            val d = node.layoutInfo.density.density
            kotlin.math.abs(node.size.width / d - 52f) < 1f && kotlin.math.abs(node.size.height / d - 52f) < 1f
        }
        rule.onAllNodes(alt, useUnmergedTree = true).onLast().performClick()
        waitText("对比配图")
        rule.onNodeWithText("对比配图").assertIsDisplayed()
        shot("comparison")
        rule.onAllNodesWithContentDescription("返回").onLast().performClick()
        settle()
        rule.onNodeWithText("对比配图").assertDoesNotExist()
        rule.onNodeWithText("查看 / 重画配图 ›").assertIsDisplayed()
    }

    @Test fun unconfiguredModelShowsSettingsHint() {
        s.aiBook.data = AiBookData()
        s.saveAiBook()
        render { WordPictureControl(s, about, onOpenPicture = {}) }
        waitText("未配置生图模型")
        rule.onNodeWithText("去设置生图模型").assertIsDisplayed()
        assertEquals(0, calls.get())
    }
}
