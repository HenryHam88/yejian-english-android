package app.yejian.english.screens

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.config.*
import app.yejian.english.domain.game.*
import app.yejian.english.domain.prompts.PromptTask
import app.yejian.english.game.GameScreen
import app.yejian.english.game.PlayRequest
import app.yejian.english.ui.AppRoot
import app.yejian.english.ui.theme.YejianTheme
import kotlinx.serialization.json.*
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList

/** v1.0.21 端到端（真实界面 + AppState 接线 + MockWebServer）：生图提示词 / 出图检测、提示按钮、读音按钮。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class V1021E2ETest {
    @get:Rule val rule = createComposeRule()
    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }
    private fun idle() { shadowOf(Looper.getMainLooper()).idle(); rule.waitForIdle() }
    private fun waitFor(what: String, ms: Long = 20_000, cond: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!cond()) { idle(); Thread.sleep(40); if (System.currentTimeMillis() - t0 > ms) fail("timeout: " + what) }
    }
    private val pngB64 = java.util.Base64.getEncoder().encodeToString(javaClass.classLoader!!.getResourceAsStream("packsample/apple-flat.png")!!.readBytes())

    private fun tap(text: String, substring: Boolean = false) {
        val n = rule.onNodeWithText(text, substring = substring)
        runCatching { n.performScrollTo() }; idle()
        var k = 0
        while (n.fetchSemanticsNode().boundsInRoot.isEmpty && k < 12) {
            val above = n.fetchSemanticsNode().positionInRoot.y < 0
            rule.onRoot().performTouchInput { swipe(start = androidx.compose.ui.geometry.Offset(centerX, if (above) height * 0.3f else height * 0.7f), end = androidx.compose.ui.geometry.Offset(centerX, if (above) height * 0.7f else height * 0.3f), durationMillis = 300) }
            idle(); k++
        }
        n.performClick(); idle()
    }
    private fun provider(s: AppState, base: String, model: String, vararg uses: AiUse) {
        val p = s.aiBook.addPreset(ProviderPreset.all.first { it.kind == "deepseek" }, baseUrl = base)
        s.aiBook.applyFetched(p.id, listOf(model to null))
        s.setProviderKey(p.id, "sk-test")
        uses.forEach { s.aiBook.setAssignment(it, ModelChoice(p.id, model)) }
        s.saveAiBook()
    }

    /** 真实启用流程：设置 → 提示词 → 任务 → 选中自定义 → 试运行 → 启用 */
    private fun enableViaUi(s: AppState, task: PromptTask, chip: String) {
        rule.onAllNodesWithText("设置").onLast().performClick(); idle()
        rule.onNodeWithText("提示词").performScrollTo().performClick(); idle()
        rule.onNodeWithText(task.zh).performScrollTo().performClick(); idle()
        tap(chip)
        tap("试运行（替身）")
        tap("启用")
        assertFalse(task.name + " 应已启用自定义版本", s.prompts.active(task).builtin)
        rule.onNodeWithText("← 返回").performScrollTo().performClick(); idle()
        rule.onNodeWithText("← 返回").performScrollTo().performClick(); idle()
    }

    private val realistic = ImagePromptTemplate.editable("Style: ultra-realistic photograph, natural lighting, real textures.")

    @Test fun customImagePromptReachesImageEndpoint() {
        val s = state()
        val imgPrompts = CopyOnWriteArrayList<String>(); val chatSystems = CopyOnWriteArrayList<String>()
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse {
            val body = request.body?.utf8().orEmpty()
            if (request.url.encodedPath.contains("images")) {
                imgPrompts += Json.parseToJsonElement(body).jsonObject["prompt"]!!.jsonPrimitive.content
                return MockResponse.Builder().addHeader("Content-Type", "application/json").body("{\"data\":[{\"b64_json\":\"" + pngB64 + "\"}]}").build()
            }
            val msgs = Json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray
            chatSystems += msgs[0].jsonObject["content"]!!.jsonPrimitive.content
            val user = msgs[1].jsonObject["content"]!!.jsonPrimitive.content
            val items = user.lines().filter { it.firstOrNull()?.isDigit() == true }.mapIndexed { i, l ->
                val word = l.substringAfter(". ").substringBefore(" (").trim()
                "{\"i\":" + (i + 1) + ",\"word\":\"" + word + "\",\"depictable\":true,\"reason\":\"具体\",\"scene\":\"A clear view of " + word + ".\"}" }
            val content = "{\"items\":[" + items.joinToString(",") + "]}"
            return MockResponse.Builder().addHeader("Content-Type", "application/json")
                .body(buildJsonObject { putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("role", "assistant"); put("content", content) } } } }.toString()).build()
        } }
        srv.start()
        provider(s, srv.url("/v1").toString(), "img-model", AiUse.IMAGE)
        provider(s, srv.url("/v1").toString(), "deepseek-v4-flash", AiUse.TEXT)
        val apple = GameWord("apple", "苹果", "n."); val speak = GameWord("speak", "说", "v.")
        s.game.saveList("测试词单", listOf(apple, speak), 10)
        s.prompts.saveAsNewPrompt(PromptTask.GAME_IMAGE_STYLE, "写实照片", realistic)
        val detectText = "CUSTOM DETECT SYSTEM: judge words for photos. Reply JSON items with scene."
        s.prompts.saveAsNewPrompt(PromptTask.GAME_DETECT, "写实检测", detectText)

        rule.setContent { YejianTheme(false) { AppRoot(s) } }; idle()
        enableViaUi(s, PromptTask.GAME_IMAGE_STYLE, "写实照片")
        enableViaUi(s, PromptTask.GAME_DETECT, "写实检测")

        // (a) 预生成图片
        rule.onNodeWithText("游戏").performClick(); idle()
        tap("我的词单", substring = true)
        tap("测试词单", substring = true)
        tap("预生成图片", substring = true)
        waitFor("预生成") { imgPrompts.size >= 2 && s.gameImageCache.count >= 2 }
        assertTrue(chatSystems.isNotEmpty())
        chatSystems.forEach { assertEquals(detectText, it) }
        fun expected(w: GameWord) = ImagePromptTemplate.render(realistic, w, s.game.let { "A clear view of " + w.word + "." })
        val first = imgPrompts.toList()
        for (w in listOf(apple, speak)) assertTrue("预生成 " + w.word + " 的提示词应是自定义模板渲染结果：" + first, first.contains(expected(w)))
        first.forEach { assertFalse(it, it.contains("illustration", true)); assertTrue(it, it.startsWith("Style: ultra-realistic photograph")) }

        // (b) 重新生成
        imgPrompts.clear()
        s.game.go(GameScreen.Gallery); idle()
        rule.onNodeWithText("apple").performClick(); idle()
        rule.onNodeWithText("重新生成").performClick()
        waitFor("重新生成") { imgPrompts.isNotEmpty() }
        waitFor("对比页") { rule.onAllNodesWithText("换成新的").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(expected(apple), imgPrompts.last())
        rule.onNodeWithText("保留现在的").performClick(); idle()
        runCatching { rule.onNodeWithText("完成").performClick(); idle() }

        // (c) 用新提示词重画全部
        imgPrompts.clear()
        s.game.go(GameScreen.Gallery); idle()
        tap("用新提示词重画全部")
        waitFor("重画全部") { imgPrompts.size >= 2 && !s.game.images.redrawing }
        val rd = imgPrompts.toList()
        for (w in listOf(apple, speak)) assertTrue("重画 " + w.word + "：" + rd, rd.contains(expected(w)))
        rd.forEach { assertFalse(it, it.contains("illustration", true)) }
        srv.close()
    }
}
