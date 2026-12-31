package app.yejian.english.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.yejian.english.DailyBackdropStore
import app.yejian.english.R
import app.yejian.english.ui.theme.LocalYejian
import java.time.LocalDate

internal val ARTICLE_COVERS = listOf(
    R.drawable.paper_city,
    R.drawable.paper_kyoto,
    R.drawable.paper_clock,
    R.drawable.paper_study,
)

internal val DAILY_FALLBACK_COVERS = listOf(
    R.drawable.paper_hero_daily,
    R.drawable.paper_coast,
    R.drawable.paper_city,
    R.drawable.paper_clock,
    R.drawable.paper_kyoto,
    R.drawable.paper_study,
)

// Offline illustrations are decorative. No article or title is sent to a service.
@DrawableRes
internal fun coverFor(title: String): Int {
    val key = title.lowercase()
    return when {
        listOf("kyoto", "japan", "travel", "cafe", "京都", "旅行", "咖啡馆").any { it in key } -> R.drawable.paper_kyoto
        listOf("work", "time", "hour", "coffee", "morning", "工作", "时间", "咖啡").any { it in key } -> R.drawable.paper_clock
        listOf("city", "cities", "urban", "book", "history", "城市", "历史").any { it in key } -> R.drawable.paper_city
        listOf("study", "read", "note", "write", "pen", "学", "读", "书", "笔", "笔记").any { it in key } -> R.drawable.paper_study
        else -> ARTICLE_COVERS[Math.floorMod(key.hashCode(), ARTICLE_COVERS.size)]
    }
}

@DrawableRes
internal fun dailyFallbackCover(dayOffset: Int = 0, date: LocalDate = LocalDate.now()): Int {
    val idx = DailyBackdropStore.dailyRotationIndex(date.dayOfYear + dayOffset, DAILY_FALLBACK_COVERS.size)
    return DAILY_FALLBACK_COVERS[idx]
}

@Composable
internal fun PaperArt(id: Int, modifier: Modifier, small: Boolean = false) {
    Image(
        painterResource(id),
        null,
        modifier.clip(RoundedCornerShape(if (small) 16.dp else 22.dp)),
        alignment = Alignment.Center,
        contentScale = ContentScale.Crop,
        alpha = if (LocalYejian.current.isDark) .82f else 1f
    )
}
