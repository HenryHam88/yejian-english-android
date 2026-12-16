package app.yejian.english.screens

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.yejian.english.AppState
import app.yejian.english.ai.ImageCache
import app.yejian.english.ai.config.InMemoryVault
import app.yejian.english.ai.pack.*
import app.yejian.english.data.GameImageCodec
import app.yejian.english.domain.game.GameWord
import app.yejian.english.game.GameScreen
import app.yejian.english.ui.AppRoot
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

/** v1.0.20 截图（360dp 浅色 / 深色）+ 界面流程：单词配图页的配图包入口与单张操作、导出页、导入预览、对比页、回收站。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class V1020Screens {
    @get:Rule val rule = createComposeRule()

    private fun state(): AppState {
        val s = AppState(ApplicationProvider.getApplicationContext<Application>())
        val f = AppState::class.java.getDeclaredField("vault"); f.isAccessible = true; f.set(s, InMemoryVault())
        val t0 = System.currentTimeMillis()
        while (s.spaces.value.isEmpty() || !s.game.loaded.value) { shadowOf(Looper.getMainLooper()).idle(); if (System.currentTimeMillis() - t0 > 90_000) fail("timeout"); Thread.sleep(50) }
        return s
    }
    private fun save(name: String, dark: Boolean) {
        repeat(4) { Thread.sleep(120); shadowOf(Looper.getMainLooper()).idle(); rule.waitForIdle() } // 等后台解码的缩略图
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("../screenshots/v1020").apply { mkdirs() }
        File(dir, name + (if (dark) "-dark" else "-light") + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun res(n: String) = GameImageCodec.transcode(javaClass.classLoader!!.getResourceAsStream("packsample/" + n)!!.readBytes())
    private val apple = GameWord("apple", "苹果", "n."); private val cat = GameWord("cat", "猫", "n."); private val rainbow = GameWord("rainbow", "彩虹", "n.")
    private fun seed(s: AppState) {
        s.gameImageCache.putStored(apple, res("apple-flat.png")); s.gameImageCache.putStored(cat, res("cat-flat.png")); s.gameImageCache.putStored(rainbow, res("rainbow-flat.png"))
        s.gameImageCache.putStored(GameWord("fruit", "水果", "n."), res("apple-photo.jpg"))
        s.game.saveList("高考核心词", listOf(apple, cat, rainbow, GameWord("ladder", "梯子", "n."), GameWord("candle", "蜡烛", "n.")), 10)
    }
    /** 别人的包：apple 换了张照片（冲突）、rainbow 用了别的图（冲突）、cat 一模一样（跳过）、2 个新词、1 张坏图。 */
    private fun pack(s: AppState): File {
        val dir = java.nio.file.Files.createTempDirectory("src").toFile()
        val c = ImageCache(File(dir, "img")).also { it.load() }
        c.putStored(apple, res("apple-photo.jpg")); c.putStored(rainbow, res("cat-flat.png")); c.putStored(cat, s.gameImageCache.bytes(cat.key)!!)
        c.putStored(GameWord("kitten", "小猫", "n."), res("cat-flat.png")); c.putStored(GameWord("sky", "天空", "n."), res("rainbow-flat.png"))
        val f = File(dir, "pack.zip")
        ImagePacks(c, dir, dir, "1.0.20").exporter.export(c.all(), PackQuality.COMPRESSED, PackExporter.Meta("1.0.20", "内置", "GAME_IMAGE_STYLE@v1-builtin", "全部配图", 5), { f.outputStream() })
        return f
    }
    private fun open(s: AppState, dark: Boolean, screen: GameScreen) {
        rule.setContent { YejianTheme(dark) { AppRoot(s) } }
        rule.waitForIdle()
        rule.onNodeWithText("游戏").performClick(); rule.waitForIdle()
        s.game.go(screen); rule.waitForIdle()
    }

    private fun gallery(dark: Boolean) {
        val s = state(); seed(s)
        open(s, dark, GameScreen.Gallery)
        rule.onNodeWithText("导入配图包").assertExists(); rule.onNodeWithText("回收站").assertExists()
        save("gallery", dark)
        rule.onNodeWithText("cat").performClick(); rule.waitForIdle()
        rule.onNodeWithText("从相册选图").assertExists(); rule.onNodeWithText("重新生成").assertExists()
        save("gallery-actions", dark)
        // 删除 → 进回收站
        rule.onNodeWithText("删除（放进回收站）").performClick()
        rule.waitUntil(5_000) { s.gameImageCache.get(cat.key) == null }; rule.waitForIdle()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("回收站 1").fetchSemanticsNodes().isNotEmpty() }; assertEquals(1, s.imagePacks.recycle.list().size)
        rule.onNodeWithText("回收站 1").performClick(); rule.waitForIdle()
        save("recycle", dark)
        rule.onNodeWithText("恢复").performClick(); rule.waitForIdle()
        rule.waitUntil(5_000) { s.gameImageCache.get(cat.key) != null }
        rule.onNodeWithText("已恢复「cat」").assertExists()
    }
    @Test fun galleryLight() = gallery(false)
    @Test fun galleryDark() = gallery(true)

    private fun export(dark: Boolean) {
        val s = state(); seed(s)
        open(s, dark, GameScreen.PackExport)
        rule.onNodeWithText("将导出 4 张").assertExists()
        save("pack-export", dark)
        rule.onNodeWithText("一个词单").performClick(); rule.waitForIdle()
        rule.onNodeWithText("高考核心词 · 5").performClick(); rule.waitForIdle()
        rule.onNodeWithText("将导出 3 张").assertExists()
        rule.onNodeWithText("词单「高考核心词」：5 个词 · 有图 3 · 没图 2（没图的不导出）").assertExists()
        rule.onNodeWithText("导出（选择保存位置）").performScrollTo(); save("pack-export-list", dark)
    }
    @Test fun exportLight() = export(false)
    @Test fun exportDark() = export(true)

    private fun import(dark: Boolean) {
        val s = state(); seed(s)
        val p = PackReader.inspect(listOf(pack(s)), s.gameImageCache)
        assertEquals(2, p.fresh.size); assertEquals(2, p.conflicts.size); assertEquals(1, p.identical)
        s.imagePacks.pendingImport.value = p
        open(s, dark, GameScreen.PackImport)
        rule.onNodeWithText("预览").performScrollTo(); save("pack-import", dark)
        rule.onNodeWithText("逐个对比").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("导入并开始对比").performScrollTo(); save("pack-import-preview", dark)
        rule.onNodeWithText("导入并开始对比").performClick()
        rule.waitUntil(10_000) { s.game.screen.value == GameScreen.PackCompare }
        rule.waitForIdle()
        assertNotNull(s.gameImageCache.get("kitten|小猫")) // 新词已经导入
        rule.onNodeWithText("1/2").assertExists()
        rule.onNodeWithText("现在的").assertExists(); rule.onNodeWithText("新的").assertExists()
        save("pack-compare", dark)
        val before = s.gameImageCache.bytes(apple.key)!!
        val first = s.imagePacks.compare.value!!.pairs[0].word.key
        rule.onNodeWithText("换成新的").performClick(); rule.waitForIdle()
        rule.onNodeWithText("2/2").assertExists()
        rule.onNodeWithText("两张都留").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("对比完成", substring = true).fetchSemanticsNodes().isNotEmpty() }
        save("pack-compare-done", dark)
        assertEquals(1, s.imagePacks.recycle.list().size); assertEquals(1, s.imagePacks.alts.all().size)
        if (first == apple.key) assertFalse(before.contentEquals(s.gameImageCache.bytes(apple.key)!!))
        rule.onNodeWithText("完成").performClick(); rule.waitForIdle()
        assertEquals(GameScreen.Gallery, s.game.screen.value)
    }
    @Test fun importLight() = import(false)
    @Test fun importDark() = import(true)
}
