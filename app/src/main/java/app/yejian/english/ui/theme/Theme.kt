package app.yejian.english.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 纸面、墨色、蓝色交互。沿用旧字段名以兼容阅读、复习和游戏。 */
data class YejianColors(
    val bg: Color, val bgAlt: Color, val surface: Color, val text: Color, val text2: Color, val line: Color,
    val primary: Color, val onPrimary: Color, val selection: Color, val warn: Color,
    /** 分段控件/胶囊的暖米轨道、浮起层、危险操作色。 */
    val track: Color = Color(0xFFE9E0CF), val raised: Color = Color(0xFFFFFDF8), val danger: Color = Color(0xFFB23A2E),
    /** 主操作 面与上面的文字。 */
    val hero: Color = Color(0xFF2E4238), val onHero: Color = Color(0xFFFBF6EA), val heroMuted: Color = Color(0xFFC9D2C4),
    /** 金（进度/星星/已过关卡）与陶土（点缀/书封）。 */
    val gold: Color = Color(0xFFC9A24B), val clay: Color = Color(0xFFB97A56),
    /** 强调色（开关/进度/次级强调）。 */
    val sage: Color = Color(0xFF5F7A68),
    val isDark: Boolean = false,
) {
    // 浅底/实色组按深浅派生（不进主构造器，避免 Color 值类参数过多时编译器截断后段参数）
    val sageSoft: Color get() = if (isDark) Color(0xFF203D5A) else Color(0xFFE3F1FF)
    val claySoft: Color get() = if (isDark) Color(0xFF4C3B2E) else Color(0xFFF0DFCF)
    val goldSoft: Color get() = if (isDark) Color(0xFF4E4330) else Color(0xFFF3E7C8)
    val plumSoft: Color get() = if (isDark) Color(0xFF443B4C) else Color(0xFFE4DCE8)
    val slateSoft: Color get() = if (isDark) Color(0xFF37454E) else Color(0xFFD9E2E6)
    val roseSoft: Color get() = if (isDark) Color(0xFF4E3833) else Color(0xFFF2DDD6)
    val plum: Color get() = if (isDark) Color(0xFF9A87AB) else Color(0xFF7D6A8A)
    val slate: Color get() = if (isDark) Color(0xFF84A3B5) else Color(0xFF5E7A8C)
    val brown: Color get() = if (isDark) Color(0xFFC08E63) else Color(0xFFA9744F)
    // 三级文字与语义状态色（成功/待核对/错误）及对话气泡底色
    val text3: Color get() = if (isDark) Color(0xFF7D8A98) else Color(0xFF8F8F8B)
    val success: Color get() = if (isDark) Color(0xFF6BD098) else Color(0xFF1F7A4C)
    val successSoft: Color get() = if (isDark) Color(0xFF193529) else Color(0xFFE6F5EC)
    val amber: Color get() = if (isDark) Color(0xFFF5B841) else Color(0xFFB26A00)
    val amberSoft: Color get() = if (isDark) Color(0xFF382C15) else Color(0xFFFFF3DC)
    val dangerSoft: Color get() = if (isDark) Color(0xFF3A2024) else Color(0xFFFDECEB)
    val userBubble: Color get() = if (isDark) Color(0xFF1E344B) else Color(0xFFE6F1FC)
}

val LightYejian = YejianColors(
    bg = Color(0xFFFFFBF7), bgAlt = Color(0xFFF7F4EF), surface = Color(0xFFFFFFFF),
    text = Color(0xFF191918), text2 = Color(0xFF61615F), line = Color(0xFFE1DFDA),
    primary = Color(0xFF095ABB), onPrimary = Color(0xFFFFFFFF), selection = Color(0xFFDCEEFF),
    warn = Color(0xFFA24422), track = Color(0xFFF3F0EB), raised = Color(0xFFFFFFFF), danger = Color(0xFFB1232B),
    hero = Color(0xFF17181B), onHero = Color(0xFFFFFFFF), heroMuted = Color(0xFFD5DCE5),
    gold = Color(0xFF966314), clay = Color(0xFF82543B), sage = Color(0xFF185FA9),
    isDark = false,
)

val DarkYejian = YejianColors(
    bg = Color(0xFF15191F), bgAlt = Color(0xFF191F28), surface = Color(0xFF202731),
    text = Color(0xFFF4F2EF), text2 = Color(0xFFB9C4D0), line = Color(0xFF38434F),
    primary = Color(0xFF8BC6FF), onPrimary = Color(0xFF0D263C), selection = Color(0xFF233F60),
    warn = Color(0xFFFFA88D), track = Color(0xFF282F39), raised = Color(0xFF2A3340), danger = Color(0xFFFF9494),
    hero = Color(0xFFD8EAFF), onHero = Color(0xFF101923), heroMuted = Color(0xFF2C4259),
    gold = Color(0xFFFFD584), clay = Color(0xFFF8B197), sage = Color(0xFF86BEFF),
    isDark = true,
)

val LocalYejian = staticCompositionLocalOf { LightYejian }

object Spacing { val grid = 4.dp; val edge = 16.dp; val edgeNarrow = 16.dp; val para = 20.dp; val radius = 18.dp; val touch = 48.dp }

data class ReadingPrefs(val serif: Boolean = true, val sizeSp: Int = 21, val lineHeight: Float = 1.65f)

fun readingStyle(p: ReadingPrefs, c: YejianColors) = TextStyle(
    fontFamily = if (p.serif) FontFamily.Serif else FontFamily.SansSerif,
    fontSize = p.sizeSp.sp, lineHeight = (p.sizeSp * p.lineHeight).sp, color = c.text)

@Composable
fun YejianTheme(dark: Boolean, content: @Composable () -> Unit) {
    val c = if (dark) DarkYejian else LightYejian
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.primary, onPrimary = c.onPrimary, primaryContainer = c.selection, onPrimaryContainer = c.text,
        secondary = c.clay, onSecondary = c.onHero, secondaryContainer = c.claySoft, onSecondaryContainer = c.text,
        tertiary = c.gold, onTertiary = c.onHero, tertiaryContainer = c.goldSoft, onTertiaryContainer = c.text,
        background = c.bg, onBackground = c.text, surface = c.surface, onSurface = c.text,
        surfaceVariant = c.bgAlt, onSurfaceVariant = c.text2, outline = c.line, outlineVariant = c.line.copy(alpha = 0.7f),
        error = c.warn, onError = c.onHero, errorContainer = c.roseSoft, onErrorContainer = c.text,
        surfaceContainer = c.surface, surfaceContainerHigh = c.raised, surfaceContainerHighest = c.raised,
        surfaceContainerLow = c.bgAlt, surfaceContainerLowest = c.surface,
        inverseSurface = c.hero, inverseOnSurface = c.onHero, inversePrimary = c.goldSoft,
        scrim = Color(0xFF101318),
    )
    val sans = FontFamily.SansSerif
    val typo = Typography(
        displaySmall = TextStyle(fontFamily = sans, fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.Medium),
        headlineLarge = TextStyle(fontFamily = sans, fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Medium),
        headlineMedium = TextStyle(fontFamily = sans, fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Medium),
        headlineSmall = TextStyle(fontFamily = sans, fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.Medium),
        titleLarge = TextStyle(fontFamily = sans, fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium),
        titleMedium = TextStyle(fontFamily = sans, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
        titleSmall = TextStyle(fontFamily = sans, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = TextStyle(fontFamily = sans, fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = TextStyle(fontFamily = sans, fontSize = 14.sp, lineHeight = 21.sp),
        bodySmall = TextStyle(fontFamily = sans, fontSize = 12.5.sp, lineHeight = 18.sp),
        labelLarge = TextStyle(fontFamily = sans, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
        labelMedium = TextStyle(fontFamily = sans, fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
        labelSmall = TextStyle(fontFamily = sans, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium),
    )
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp),
        medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(26.dp), extraLarge = RoundedCornerShape(30.dp),
    )
    CompositionLocalProvider(LocalYejian provides c) {
        MaterialTheme(colorScheme = scheme, typography = typo, shapes = shapes, content = content)
    }
}
