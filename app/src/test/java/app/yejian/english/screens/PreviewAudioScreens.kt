package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.config.InMemoryVault
import app.yejian.english.domain.game.*
import app.yejian.english.ui.game.PlanScreen
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.YejianTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 关前预习新界面截图（深色 / 浅色），数据仿用户截图：第 4 关 15 词。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
class PreviewAudioScreens {
    @get:Rule val rule = createComposeRule()

    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }
    private fun settle(ms: Long = 400) { val t0 = System.currentTimeMillis(); while (System.currentTimeMillis() - t0 < ms) { Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle(); rule.waitForIdle() } }
    private fun save(name: String) {
        settle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("/workspace/preview-audio").apply { mkdirs() }
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun render(dark: Boolean) {
        rule.setContent { YejianTheme(dark) {
            Surface(Modifier.fillMaxSize(), color = LocalYejian.current.bg, contentColor = LocalYejian.current.text) {
                Box(Modifier.padding(horizontal = 20.dp)) { PlanScreen(state0!!, "p") }
            }
        } }
        settle()
    }
    private var state0: AppState? = null

    private val level4 = listOf(
        "avoid" to "避免, 防止, 撤消", "away" to "离去", "baby" to "婴孩", "back" to "后面的",
        "bad" to "坏的, 有害的", "bag" to "袋, 包", "ball" to "球", "banana" to "香蕉",
        "bank" to "银行；岸", "base" to "基础, 基地", "basic" to "基本的", "basket" to "篮子",
        "bath" to "洗澡", "be" to "是, 在", "bear" to "熊；忍受",
    )
    private fun seed(s: AppState) {
        val before = (1..45).map { PlanWord(GameWord("word$it", "示例词 $it"), 40 + it, "初中", 1) }
        val four = level4.mapIndexed { n, (w, z) ->
            val names = if (w == "away" || w == "baby") listOf("初中", "高中") else listOf("初中", "高中", "雅思")
            PlanWord(GameWord(w, z), 86 + n, "初中", 1, names.mapIndexed { j, nm -> WordOrigin(nm, 86 + n + j * 100, z) }, 31 + n)
        }
        val p = StudyPlan("p", "初中词汇", rules = PlanRules(size = 15, order = "自定义")).append(before + four)
        s.game.savePlan(p.copy(progress = p.progress.copy(stars = mapOf(0 to 3, 1 to 3, 2 to 3))))
    }
    private fun open(dark: Boolean) {
        val s = state(); seed(s); state0 = s
        render(dark)
        rule.onNodeWithText("继续第 4 关").performScrollTo().performClick(); settle()
        rule.onNodeWithText("avoid").assertExists()
    }

    @Test fun previewDark() { shot(true, "preview-dark.png") }
    @Test fun previewLight() { shot(false, "preview-light.png") }

    private fun shot(dark: Boolean, name: String) {
        open(dark)
        save(name)
    }

    @Test fun moreMenuAndDetailDark() {
        open(true)
        rule.onAllNodesWithContentDescription("avoid 更多操作").onFirst().performClick(); settle()
        rule.onNodeWithText("加入难词本").assertExists()
        rule.onNodeWithText("调整").assertExists()
        rule.onNodeWithText("单练").assertExists()
        save("preview-menu-dark.png")
        rule.onNodeWithText("单词详情").performClick(); settle()
        // 改版后单词详情是底部卡片：来源合并信息保留，关闭改为下滑 / 返回
        rule.onAllNodesWithText("avoid").onFirst().assertExists()
        rule.onNodeWithText("朗读").assertExists()
        rule.onNodeWithText("单练").assertExists()
        rule.onNodeWithText("关闭").assertDoesNotExist()
        save("preview-detail-dark.png")
        rule.onAllNodes(isRoot()).onLast().performTouchInput { swipeDown(startY = height * 0.55f, endY = height * 0.98f) }; settle(800)
    }
    @Test fun selectionAndListenLight() {
        open(false)
        // 改版后全选只在多选模式里出现：先从右上「更多操作」进入多选管理
        rule.onNodeWithText("全选 0/15").assertDoesNotExist()
        rule.onNodeWithContentDescription("更多操作").performClick(); settle()
        rule.onNodeWithText("多选管理").performClick(); settle()
        rule.onNodeWithText("全选 0/15").performClick(); settle()
        rule.onNodeWithText("已选 15", substring = true).assertExists()
        rule.onNodeWithText("练习所选 15 词").assertExists()
        save("preview-selected-light.png")
        rule.onNodeWithText("连续听").performClick()
        settle(1500)
        save("preview-listen-light.png")
    }
    @Test fun hardAndAllWords() {
        val s = state(); seed(s); state0 = s
        s.game.savePlan(s.game.plans.value.getValue("p").let { p -> p.copy(stats = p.stats + ("avoid" to PlanStat(pin = true)) + ("baby" to PlanStat(pin = true))) })
        render(true)
        rule.onNodeWithText("难词本").performScrollTo().performClick(); settle()
        rule.onNodeWithText("avoid").assertExists()
        save("hard-words-dark.png")
        rule.onNodeWithContentDescription("返回").performClick(); settle()
        rule.onNodeWithText("全部单词", substring = true).performScrollTo().performClick(); settle()
        save("all-words-dark.png")
    }
}
