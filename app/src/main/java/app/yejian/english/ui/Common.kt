package app.yejian.english.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.yejian.english.AppState
import app.yejian.english.ui.theme.LocalYejian
import app.yejian.english.ui.theme.Spacing

/** 主按钮：曜石黑实底、12dp 圆角、15sp Medium、按压微缩放。 */
@Composable fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    YButton(text, modifier, ButtonKind.PRIMARY, enabled, onClick = onClick)
/** 次按钮（历史名称）：纯表面 + 1dp 细边框，等同 SecondaryButton。 */
@Composable fun QuietButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    YButton(text, modifier, ButtonKind.SECONDARY, enabled, onClick = onClick)
@Composable fun Hairline() { HorizontalDivider(thickness = 0.5.dp, color = LocalYejian.current.line) }
@Composable fun Caption(text: String, modifier: Modifier = Modifier) { Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = LocalYejian.current.text2) }
@Composable fun SectionTitle(text: String) { Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp)) }

@Composable fun Warn(text: String) {
    val c = LocalYejian.current
    Row(Modifier.padding(vertical = 4.dp)) {
        Icon(androidx.compose.material.icons.Icons.Default.Warning, contentDescription = "提示", tint = c.warn, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp)); Text(text, style = MaterialTheme.typography.bodyMedium, color = c.warn)
    }
}
@Composable fun edgePadding(width: androidx.compose.ui.unit.Dp) = if (width < 360.dp) Spacing.edgeNarrow else Spacing.edge

/** 当前翻译/练习后端是否仍是测试替身（并行批次接真 AI 后类名变化即自动消失）。 */
fun isFakeBackend(backend: Any): Boolean = backend::class.simpleName?.contains("Fake") == true
/** 开发模拟模式是否开启（任一替身模式非 NORMAL）。 */
fun simulationOn(state: AppState): Boolean =
    state.senseAi.mode != app.yejian.english.ai.fake.FakeMode.NORMAL || state.translationAi.mode != app.yejian.english.ai.fake.FakeMode.NORMAL

/**
 * S1/S2 UI 侧门禁：未配置 AI 时明确提示去配置（调用方据返回值禁用提交/出题）；
 * 模拟替身模式 / 替身后端时界面明示横幅，且结果不计正式统计（调用方据 fake 标记跳过记事件）。
 * 返回 true 表示可以提交（已配置或模拟模式）。
 */
@Composable fun AiGateBanner(state: AppState, feature: String, fakeBackend: Boolean = false): Boolean {
    val av by state.aiVersion.collectAsState(); av.let { }
    val configured = state.aiConfigured(); val sim = simulationOn(state)
    when {
        !configured && !sim -> {
            Warn("还没配置 AI 模型：$feature 需要先配置，配置前不能提交。")
            YButton("去设置 AI 模型", Modifier.fillMaxWidth().padding(vertical = 6.dp), kind = ButtonKind.SECONDARY) { state.goAiSettings.value = true }
        }
        sim -> Warn("模拟替身模式：$feature 的结果由本地替身生成，不是真实 AI，不计入正式统计。")
        fakeBackend -> Warn("测试替身：$feature 目前由本地替身生成，不是真实 AI 批改/出题，结果不计入正式统计。")
    }
    return configured || sim
}
