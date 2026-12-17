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

/**
 * 页间新视觉（v1.0.23）：暖米白纸面 + 奶油卡片 + 深鼠尾草绿 + 陶土/金点缀。
 * 深色为暖炭色（非纯黑）。所有界面只引用这里的 token，不再写死黑白。
 *
 * 旧字段语义保持不变（bg/bgAlt/surface/text/text2/line/primary/onPrimary/selection/warn/track/raised/danger），
 * 新增 hero/gold/clay/sage 等供 hero 卡、进度、徽章与图标底使用。
 */
data class YejianColors(
    val bg: Color, val bgAlt: Color, val surface: Color, val text: Color, val text2: Color, val line: Color,
    val primary: Color, val onPrimary: Color, val selection: Color, val warn: Color,
    /** 分段控件/胶囊的暖米轨道、浮起层、危险操作色。 */
    val track: Color = Color(0xFFE9E0CF), val raised: Color = Color(0xFFFFFDF8), val danger: Color = Color(0xFFB23A2E),
    /** 深鼠尾草绿 hero 面与上面的文字。 */
    val hero: Color = Color(0xFF2E4238), val onHero: Color = Color(0xFFFBF6EA), val heroMuted: Color = Color(0xFFC9D2C4),
    /** 金（进度/星星/已过关卡）与陶土（点缀/书封）。 */
    val gold: Color = Color(0xFFC9A24B), val clay: Color = Color(0xFFB97A56),
    /** 鼠尾草中绿（开关/进度/次级强调）。 */
    val sage: Color = Color(0xFF5F7A68),
    val isDark: Boolean = false,
) {
    // 莫兰迪浅底/实色组按深浅派生（不进主构造器，避免 Color 值类参数过多时编译器截断后段参数）
    val sageSoft: Color get() = if (isDark) Color(0xFF39473C) else Color(0xFFDCE5D8)
    val claySoft: Color get() = if (isDark) Color(0xFF4C3B2E) else Color(0xFFF0DFCF)
    val goldSoft: Color get() = if (isDark) Color(0xFF4E4330) else Color(0xFFF3E7C8)
    val plumSoft: Color get() = if (isDark) Color(0xFF443B4C) else Color(0xFFE4DCE8)
    val slateSoft: Color get() = if (isDark) Color(0xFF37454E) else Color(0xFFD9E2E6)
    val roseSoft: Color get() = if (isDark) Color(0xFF4E3833) else Color(0xFFF2DDD6)
    val plum: Color get() = if (isDark) Color(0xFF9A87AB) else Color(0xFF7D6A8A)
    val slate: Color get() = if (isDark) Color(0xFF84A3B5) else Color(0xFF5E7A8C)
    val brown: Color get() = if (isDark) Color(0xFFC08E63) else Color(0xFFA9744F)
}

val LightYejian = YejianColors(
    bg = Color(0xFFEDE6DA), bgAlt = Color(0xFFE6DCC9), surface = Color(0xFFFBF8F1),
    text = Color(0xFF22261F), text2 = Color(0xFF6E6759), line = Color(0xFFDDD2BE),
    primary = Color(0xFF2E4238), onPrimary = Color(0xFFFBF6EA), selection = Color(0xFFE9DDBE),
    warn = Color(0xFFB4553A), track = Color(0xFFE9E0CF), raised = Color(0xFFFFFDF8), danger = Color(0xFFB23A2E),
    hero = Color(0xFF2E4238), onHero = Color(0xFFFBF6EA), heroMuted = Color(0xFFC9D2C4),
    gold = Color(0xFFC9A24B), clay = Color(0xFFB97A56), sage = Color(0xFF5F7A68),
    isDark = false,
)

val DarkYejian = YejianColors(
    bg = Color(0xFF211D18), bgAlt = Color(0xFF2A251F), surface = Color(0xFF322C24),
    text = Color(0xFFF2EBDD), text2 = Color(0xFFBCAE99), line = Color(0xFF4A4236),
    primary = Color(0xFFA9C6B4), onPrimary = Color(0xFF1E2B23), selection = Color(0xFF4A4030),
    warn = Color(0xFFE09A7E), track = Color(0xFF3A342A), raised = Color(0xFF3D372C), danger = Color(0xFFF08A76),
    hero = Color(0xFF2C4034), onHero = Color(0xFFFBF6EA), heroMuted = Color(0xFFB9C8B8),
    gold = Color(0xFFD9B45F), clay = Color(0xFFCE9268), sage = Color(0xFF8FAE99),
    isDark = true,
)

val LocalYejian = staticCompositionLocalOf { LightYejian }

object Spacing { val grid = 4.dp; val edge = 20.dp; val edgeNarrow = 16.dp; val para = 20.dp; val radius = 26.dp; val touch = 48.dp }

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
        scrim = Color(0xFF2A2118),
    )
    val sans = FontFamily.SansSerif
    val typo = Typography(
        displaySmall = TextStyle(fontFamily = sans, fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold),
        headlineLarge = TextStyle(fontFamily = sans, fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold),
        headlineMedium = TextStyle(fontFamily = sans, fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
        headlineSmall = TextStyle(fontFamily = sans, fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
        titleLarge = TextStyle(fontFamily = sans, fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = TextStyle(fontFamily = sans, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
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
