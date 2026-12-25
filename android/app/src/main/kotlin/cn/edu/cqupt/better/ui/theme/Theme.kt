package cn.edu.cqupt.better.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import ui.feice.mochi.effect.overscroll.ProvideMochiOverscroll
import ui.feice.mochi.theme.ColorSchemeMode
import ui.feice.mochi.theme.MochiGlass
import ui.feice.mochi.theme.MochiScrollEdge
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.MochiTopBarStyle
import ui.feice.mochi.theme.ThemeController
import ui.feice.mochi.theme.mochiGlassMaterials

@Composable
fun BetterCquptTheme(content: @Composable () -> Unit) {
    val controller = remember { ThemeController(ColorSchemeMode.MonetSystem) }
    val materials = remember {
        mochiGlassMaterials(
            glass = MochiGlass(adaptive = false),
            scrollEdge = MochiScrollEdge.of(MochiTopBarStyle.TranslucentFade),
        )
    }
    MochiTheme(
        controller = controller,
        materials = materials,
    ) {
        ProvideMochiOverscroll(content = content)
    }
}
