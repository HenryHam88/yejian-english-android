package app.yejian.english.ui.theme

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 极简黑白 + 温润素色（替代旧原型绿色）。 */
data class YejianColors(
    val bg: Color, val bgAlt: Color, val surface: Color, val text: Color, val text2: Color, val line: Color,
    val primary: Color, val onPrimary: Color, val selection: Color, val warn: Color,
    /** 分段控件/胶囊的暖石色轨道、浮起层、编辑式绯红（危险操作）。 */
    val track: Color = Color(0xFFF0EEE8), val raised: Color = Color(0xFFFFFFFF), val danger: Color = Color(0xFFB42318),
)
val LightYejian = YejianColors(Color(0xFFFAF9F6), Color(0xFFF7F6F2), Color(0xFFFFFFFF), Color(0xFF181817), Color(0xFF575652), Color(0xFFE2DFD7),
    Color(0xFF181817), Color(0xFFFAF9F6), Color(0xFFEFE7D6), Color(0xFFB44C38), track = Color(0xFFF0EEE8), raised = Color(0xFFFFFFFF), danger = Color(0xFFB42318))
val DarkYejian = YejianColors(Color(0xFF131312), Color(0xFF171716), Color(0xFF1E1E1C), Color(0xFFEDEDEA), Color(0xFFB4B3AC), Color(0xFF3B3A36),
    Color(0xFFF4F3EE), Color(0xFF131312), Color(0xFF2E2A22), Color(0xFFE08A75), track = Color(0xFF1E1E1C), raised = Color(0xFF2C2C29), danger = Color(0xFFF04438))

val LocalYejian = staticCompositionLocalOf { LightYejian }

object Spacing { val grid = 4.dp; val edge = 20.dp; val edgeNarrow = 16.dp; val para = 20.dp; val radius = 16.dp; val touch = 48.dp }

data class ReadingPrefs(val serif: Boolean = true, val sizeSp: Int = 21, val lineHeight: Float = 1.65f)

fun readingStyle(p: ReadingPrefs, c: YejianColors) = TextStyle(
    fontFamily = if (p.serif) FontFamily.Serif else FontFamily.SansSerif,
    fontSize = p.sizeSp.sp, lineHeight = (p.sizeSp * p.lineHeight).sp, color = c.text)

@Composable
fun YejianTheme(dark: Boolean, content: @Composable () -> Unit) {
    val c = if (dark) DarkYejian else LightYejian
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.primary, onPrimary = c.onPrimary, background = c.bg, onBackground = c.text, surface = c.bg, onSurface = c.text,
        surfaceVariant = c.bgAlt, onSurfaceVariant = c.text2, outline = c.line, outlineVariant = c.line, error = c.warn,
        secondaryContainer = c.primary, onSecondaryContainer = c.onPrimary, surfaceContainer = c.surface, surfaceContainerHigh = c.surface,
        surfaceContainerLow = c.bgAlt, primaryContainer = c.selection, onPrimaryContainer = c.text,
    )
    val sans = FontFamily.SansSerif
    val typo = Typography(
        headlineSmall = TextStyle(fontFamily = sans, fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = TextStyle(fontFamily = sans, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
        bodyLarge = TextStyle(fontFamily = sans, fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = TextStyle(fontFamily = sans, fontSize = 14.sp, lineHeight = 20.sp),
        labelLarge = TextStyle(fontFamily = sans, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    )
    CompositionLocalProvider(LocalYejian provides c) { MaterialTheme(colorScheme = scheme, typography = typo, content = content) }
}
