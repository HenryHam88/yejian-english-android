package app.yejian.english.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.yejian.english.R
import app.yejian.english.ui.theme.LocalYejian

// Offline illustrations are decorative. No article or title is sent to a service.
internal fun coverFor(title: String): Int {
    val key = title.lowercase()
    return when {
        listOf("kyoto", "japan", "travel", "京都", "旅行").any { it in key } -> R.drawable.paper_kyoto
        listOf("work", "time", "hour", "工作", "时间").any { it in key } -> R.drawable.paper_clock
        listOf("city", "cities", "urban", "城市").any { it in key } -> R.drawable.paper_city
        else -> listOf(R.drawable.paper_clock, R.drawable.paper_city, R.drawable.paper_kyoto)[Math.floorMod(key.hashCode(), 3)]
    }
}

@Composable
internal fun PaperArt(id: Int, modifier: Modifier, small: Boolean = false) {
    val align = if (small && id == R.drawable.paper_clock) BiasAlignment(-0.68f, 0f) else Alignment.Center
    Image(
        painterResource(id),
        null,
        modifier.clip(RoundedCornerShape(if (small) 16.dp else 22.dp)),
        alignment = align,
        contentScale = ContentScale.Crop,
        alpha = if (LocalYejian.current.isDark) .78f else 1f
    )
}
