package ink.pengfei.lvguo.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import ink.pengfei.lvguo.ui.Ui
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/** 应用调色板：始终从 Ui 的当前主题快照读取，切主题后由 Activity 重建并刷新 key。 */
data class AppColors(
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val primary: Color,
    val onAccent: Color,
    val accent: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val gold: Color,
    val tint: Color,
    val separator: Color,
    val skeleton: Color,
)

val LocalAppColors = staticCompositionLocalOf<AppColors> {
    error("AppTheme not provided")
}

@Composable
fun appColors(): AppColors = LocalAppColors.current

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    // 直接读 Java 静态字段；主题切换时 Activity 重建会重新取色
    val palette = AppColors(
        bg = Color(Ui.BG),
        surface = Color(Ui.SURFACE),
        surface2 = Color(Ui.SURFACE_2),
        primary = Color(Ui.PRIMARY),
        onAccent = Color(Ui.ON_ACCENT),
        accent = Color(Ui.ACCENT_TEXT),
        text = Color(Ui.TEXT),
        text2 = Color(Ui.TEXT_2),
        text3 = Color(Ui.TEXT_3),
        gold = Color(Ui.GOLD),
        tint = Color(Ui.TINT_PRIMARY),
        separator = Color(Ui.SEPARATOR),
        skeleton = Color(Ui.SKELETON),
    )
    val colors = if (Ui.isDark) {
        darkColorScheme(
            primary = palette.primary,
            onPrimary = Color(Ui.ON_ACCENT),
            background = palette.bg,
            onBackground = palette.text,
            surface = palette.surface,
            onSurface = palette.text,
        )
    } else {
        lightColorScheme(
            primary = palette.primary,
            onPrimary = Color(Ui.ON_ACCENT),
            background = palette.bg,
            onBackground = palette.text,
            surface = palette.surface,
            onSurface = palette.text,
        )
    }
    CompositionLocalProvider(LocalAppColors provides palette) {
        MiuixTheme(colors = colors, content = content)
    }
}
