package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.StudyHttpException
import app.yejian.english.ai.config.InMemoryVault
import app.yejian.english.ui.ImportScreen
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.YejianTheme
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
class AiImportUxWalkthroughTest {
    @get:Rule val rule = createComposeRule()
    private val out = File("/workspace/ai-import-ux").apply { mkdirs() }
    private lateinit var s: AppState
    private var shelfOpenedWith: String? = null
    private var settingsOpened = false
    private var mode = "ok"
    private var omitTitle = false

    private val sample = """
Passage One
The Secret Life of Urban Trees
Trees in cities do far more than provide shade. Recent studies show that street trees cool pavements, filter dust and give people a place to rest.
1. What is the main idea of the passage?
A) Trees are expensive.  B) Urban trees have many benefits.

Passage Two
Why We Forget Names
Forgetting a name is common, but researchers say it does not mean memory is failing.
2. Why do people forget names?
A) Names carry little meaning.

答案与解析
1. B  文章主要说明城市树木的多种好处。
2. A  人名本身携带的意义较少。
""".trim()

    private fun state(): AppState {
        val app = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault")
        f.isAccessible = true
        f.set(app, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (app.spaces.value.isEmpty() || !app.game.loaded.value) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.currentTimeMillis() - t0 > 90_000) error("timeout")
            Thread.sleep(40)
        }
        return app
    }

    private fun settle(ms: Long = 350) {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < ms) {
            Thread.sleep(30)
            shadowOf(Looper.getMainLooper()).idle()
            rule.waitForIdle()
        }
    }

    private fun waitIdle() {
        val t0 = System.currentTimeMillis()
        settle(250)
        while (s.sessions.busy.value.isNotBlank()) {
            settle(80)
            if (System.currentTimeMillis() - t0 > 60_000) break
        }
        settle(250)
    }

    private fun save(name: String) {
        settle(250)
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun arr(xs: List<Int>) = JsonArray(xs.map { JsonPrimitive(it) })
    private fun obj(vararg p: Pair<String, JsonElement>) = JsonObject(p.toMap()).toString()

    private fun fakeModel(prompt: String): String {
        if (mode == "fail401") throw StudyHttpException(401, "invalid key")
        if ("希望你先查看资料" in prompt) {
            return """{"summary":"资料共 1 页，包含两篇阅读：The Secret Life of Urban Trees 和 Why We Forget Names，末尾附有答案与解析。","plan":"按篇分成 2 篇，保留英文原标题；题目与答案解析单独存放，Passage One/Two 标题行自动排除。","question":"可以点击下方「按方案开始整理」，或告诉我需要调整的地方。"}"""
        }
        if ("制作计划" in prompt) {
            val mat = prompt.substringAfter("资料仅供分析：")
            val ev = Regex("""\[(\d+) \| [^\]]*\] (.*)""").findAll(mat).map { it.groupValues[1].toInt() to it.groupValues[2] }.toList()
            val p2 = ev.firstOrNull { it.second.startsWith("Passage Two") }?.first ?: (ev.size + 1)
            val ans = ev.firstOrNull { it.second.startsWith("答案") }?.first ?: (ev.size + 1)
            val a1 = ev.filter { it.first < p2 }
            val a2 = ev.filter { it.first >= p2 && it.first < ans }
            val ansIds = ev.filter { it.first >= ans }.map { it.first }
            val excluded = mutableMapOf<String, JsonElement>()
            val exclIds = listOfNotNull(
                a1.firstOrNull { it.second.startsWith("Passage One") }?.first,
                a2.firstOrNull { it.second.startsWith("Passage Two") }?.first
            )
            if (exclIds.isNotEmpty()) excluded["章节标题"] = arr(exclIds)
            val arts = buildJsonArray {
                if (a1.isNotEmpty()) {
                    val titleId = if (omitTitle) null else a1.firstOrNull { it.second.startsWith("The Secret") }?.first
                    val bodyIds = a1.filter { it.second.startsWith("Trees in") || (omitTitle && it.second.startsWith("The Secret")) }.map { it.first }
                    val qIds = a1.filter { it.second.startsWith("1.") || it.second.startsWith("A)") }.map { it.first }
                    add(buildJsonObject {
                        put("number", 1)
                        put("title", if (omitTitle) "Urban Forestry and City Ecology" else "The Secret Life of Urban Trees")
                        put("group", "四级阅读")
                        put("topic", "城市自然")
                        put("grade", 3)
                        if (omitTitle) put("risk", "题目编号有缺漏，请核对")
                        put("body", arr(bodyIds))
                        put("other", buildJsonObject {
                            if (titleId != null) put("标题", arr(listOf(titleId)))
                            if (qIds.isNotEmpty()) put("题目", arr(qIds))
                            if (ansIds.isNotEmpty()) put("答案", arr(ansIds))
                        })
                    })
                }
                if (a2.isNotEmpty()) {
                    val titleId = a2.firstOrNull { it.second.startsWith("Why We") }?.first
                    val bodyIds = a2.filter { it.second.startsWith("Forgetting") }.map { it.first }
                    val qIds = a2.filter { it.second.startsWith("2.") || it.second.startsWith("A) Names") }.map { it.first }
                    add(buildJsonObject {
                        put("number", 2)
                        put("title", "Why We Forget Names")
                        put("group", "四级阅读")
                        put("topic", "认知记忆")
                        put("grade", 3)
                        put("body", arr(bodyIds))
                        put("other", buildJsonObject {
                            if (titleId != null) put("标题", arr(listOf(titleId)))
                            if (qIds.isNotEmpty()) put("题目", arr(qIds))
                        })
                    })
                }
            }
            return obj("summary" to JsonPrimitive("已按方案分成 2 篇阅读，题目和答案已归入附属内容。"), "articles" to arts, "excluded" to JsonObject(excluded))
        }
        val body = prompt.substringAfter("本次正文：\n").trim().lines().filter { it.isNotBlank() }
        return obj("paragraphs" to JsonArray(body.map { JsonPrimitive(it) }), "continuePrevious" to JsonPrimitive(false), "warning" to JsonPrimitive(""))
    }

    private fun render(dark: Boolean, withModel: Boolean = true) {
        s = state()
        shelfOpenedWith = null
        settingsOpened = false
        if (withModel) s.organizer.testChat = ::fakeModel
        rule.setContent {
            YejianTheme(dark) {
                Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) {
                    ImportScreen(
                        state = s,
                        initialTarget = "default",
                        onCancel = {},
                        onOpenShelf = { shelfOpenedWith = it },
                        onOpenSettings = { settingsOpened = true },
                        onDone = {}
                    )
                }
            }
        }
        settle()
    }

    @Test fun scenario1_noModelAndEmptyGuidanceAndLongPaste() {
        render(dark = false, withModel = false)
        rule.onNodeWithText("AI 对话导入").performClick()
        settle()
        // 1. Unconfigured model banner visible, top clutter gone, send disabled
        rule.onNodeWithText("尚未配置 AI 模型").assertExists()
        rule.onNodeWithText("标准思考").assertDoesNotExist()
        rule.onNodeWithText("保存前确认").assertDoesNotExist()
        save("01-light-no-model")
        rule.onNodeWithText("去设置").performClick()
        assertTrue(settingsOpened)

        // Enable fake model now, test sending without materials & pasting long text
        rule.runOnIdle { s.organizer.testChat = ::fakeModel }
        rule.onAllNodes(hasSetTextAction()).onLast().performTextInput("帮我整理一下")
        settle()
        rule.onNodeWithContentDescription("发送").performClick()
        settle()
        rule.onNodeWithText("请先添加资料，再开始整理。").assertExists()
        save("02-light-no-materials-prompt")

        // Paste long text into bottom input -> offer to add as material
        rule.runOnIdle { s.sessions.edit(s.sessions.current.value.copy(draft = "")) }
        settle()
        rule.onAllNodes(hasSetTextAction()).onLast().performTextInput(sample)
        settle()
        rule.onNodeWithText("检测到较长文本，是否作为待整理资料添加？").assertExists()
        save("03-light-long-paste-offer")
        rule.onNodeWithText("作为资料添加").performClick()
        settle()
        assertEquals(1, s.sessions.current.value.pages.size)
        assertEquals("", s.sessions.current.value.draft)
    }

    @Test fun scenario2_happyPathWithExcludedSingleStepWriteDark() {
        mode = "ok"
        omitTitle = false
        render(dark = true, withModel = true)
        rule.onNodeWithText("AI 对话导入").performClick()
        settle()
        rule.runOnIdle { s.sessions.paste(sample) }
        settle()

        // Plain request defaults to plan-first, and first send shows simplified 发送确认
        rule.onAllNodes(hasSetTextAction()).onLast().performTextInput("看看这份资料里有什么，帮我分一下")
        settle()
        rule.onNodeWithContentDescription("发送").performClick()
        settle()
        rule.onNodeWithText("确认发送").assertExists()
        rule.onNodeWithText("每轮工具规划最多 12 步", substring = true).assertDoesNotExist()
        rule.onNodeWithText("仅本地分篇与归类").assertDoesNotExist()
        save("04-dark-send-confirm-simple")

        rule.onNodeWithText("确认发送").performClick()
        waitIdle()
        // AI proposed plan + two action buttons!
        rule.onNodeWithText("按方案开始整理").assertExists()
        rule.onNodeWithText("我想调整").assertExists()
        save("05-dark-proposal-buttons")

        // Click 按方案开始整理 -> goes directly without another 发送确认
        rule.onNodeWithText("按方案开始整理").performClick()
        waitIdle()
        rule.onNodeWithText("查看并写入 2 篇").assertExists()
        save("06-dark-draft-inline")

        // Open 整理结果: single collapsible excluded card, NO blocking issues, direct 写入书架 button!
        rule.onNodeWithText("查看并写入 2 篇").performClick()
        settle()
        rule.onNodeWithText("部分内容已排除", substring = true).assertDoesNotExist()
        rule.onNodeWithText("已排除 1 类无关内容（不写入正文）").assertExists()
        rule.onNodeWithText("写入书架 · 2 篇").assertExists()
        save("07-dark-results-direct-write")

        // Expand excluded card -> verify no [1 | 粘贴文本 · 第 1 页] internal marker
        rule.onNodeWithText("展开查看").performClick()
        settle()
        rule.onNodeWithText("Passage One", substring = true).assertExists()
        rule.onNodeWithText("[1 |", substring = true).assertDoesNotExist()
        save("08-dark-results-excluded-expanded")

        // Single-step write directly to shelf!
        rule.onNodeWithText("写入书架 · 2 篇").performClick()
        waitIdle()
        assertEquals(2, s.articles.value.size)
        rule.onNodeWithText("去书架查看").assertExists()
        save("09-dark-done-with-shelf-button")

        rule.onNodeWithText("去书架查看").performClick()
        assertEquals("default", shelfOpenedWith)
    }

    @Test fun scenario3_genuineIssueMarkAllVerifiedAndToggleTextLight() {
        mode = "ok"
        omitTitle = true
        render(dark = false, withModel = true)
        rule.onNodeWithText("AI 对话导入").performClick()
        settle()
        rule.runOnIdle { s.sessions.paste(sample) }
        settle()
        rule.onAllNodes(hasSetTextAction()).onLast().performTextInput("直接整理")
        settle()
        rule.onNodeWithContentDescription("发送").performClick()
        settle()
        rule.onNodeWithText("确认发送").performClick()
        waitIdle()

        rule.onNodeWithText("查看并写入 2 篇").performClick()
        settle()
        // Genuine issue (AI 拟题，请核对) still requires review
        rule.onNodeWithText("有 1 篇存在待核对项，请核对后写入").assertExists()
        rule.onNodeWithText("核对并写入 · 2 篇").performClick()
        settle()
        // Confirm write page hides internal ID "default", lists the exact article & issue, offers 全部标记已核对
        rule.onNodeWithText("目标书架 · 默认书架").assertExists()
        rule.onNodeWithText("default", substring = true).assertDoesNotExist()
        rule.onNodeWithText("题目编号有缺漏，请核对", substring = true).assertExists()
        rule.onNodeWithText("全部标记已核对").assertExists()
        save("10-light-confirm-write-issues")

        // Test tapping the label text next to switch in 核对文章 works!
        rule.onNodeWithText("查看").performClick()
        settle()
        rule.onNodeWithText("我已核对这些差异").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("更新草稿").performScrollTo().performClick()
        settle()
        // Now all issues are verified -> direct write button!
        rule.onNodeWithText("写入书架 · 2 篇").assertExists()
        save("11-light-results-after-verify")
    }

    @Test fun scenario4_failAndContinueClearsOldError() {
        mode = "fail401"
        omitTitle = false
        render(dark = true, withModel = true)
        rule.onNodeWithText("AI 对话导入").performClick()
        settle()
        rule.runOnIdle { s.sessions.paste(sample) }
        settle()
        rule.onAllNodes(hasSetTextAction()).onLast().performTextInput("直接整理")
        settle()
        rule.onNodeWithContentDescription("发送").performClick()
        settle()
        rule.onNodeWithText("确认发送").performClick()
        waitIdle()
        rule.onNodeWithText("模型鉴权失败", substring = true).assertExists()
        rule.onNodeWithText("继续上次任务").assertExists()
        save("12-dark-fail-401")

        // Recover: tapping 继续上次任务 clears old red error and resumes directly (no second 发送确认)
        mode = "ok"
        rule.onNodeWithText("继续上次任务").performClick()
        waitIdle()
        rule.onNodeWithText("模型鉴权失败", substring = true).assertDoesNotExist()
        rule.onNodeWithText("查看并写入 2 篇").assertExists()
        save("13-dark-recovered-direct")
    }
}
