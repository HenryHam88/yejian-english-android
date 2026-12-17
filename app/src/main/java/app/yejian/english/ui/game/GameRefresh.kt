package app.yejian.english.ui.game

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView

/** 仅在游戏画布运行时请求同分辨率的高刷。模式、分辨率与省电策略仍由系统决定。 */
@Composable
internal fun GameRefreshPreference() {
    val window = LocalActivity.current?.window ?: return
    val view = LocalView.current
    DisposableEffect(window, view) {
        val display = view.display
        val current = display?.mode
        val attrs = window.attributes
        val previous = attrs.preferredRefreshRate
        val target = if (display != null && current != null && attrs.preferredDisplayModeId == 0) {
            display.supportedModes.filter {
                it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
            }.maxOfOrNull { it.refreshRate } ?: 0f
        } else 0f
        val requested = target > 60f && target > previous
        if (requested) {
            attrs.preferredRefreshRate = target
            window.attributes = attrs
        }
        onDispose {
            val now = window.attributes
            if (requested && now.preferredRefreshRate == target) {
                now.preferredRefreshRate = previous
                window.attributes = now
            }
        }
    }
}
