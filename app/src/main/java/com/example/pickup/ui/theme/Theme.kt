package com.example.pickup.ui.theme

import android.content.Context
import android.content.res.Configuration
import android.view.Window
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ============================================================
// Light 模式基准色（顶层 val 保留，供非 @Composable 场景引用）
// ============================================================
val BrandBlue = Color(0xFF0E6BD8)
val BrandBlueDark = Color(0xFF0B5FCC)
val BrandOrange = Color(0xFFFA7806)
val PageBg = Color(0xFFF6F7FB)
val CardBg = Color(0xFFFFFFFF)
val Ink = Color(0xFF0D0D0D)
val InkSecondary = Color(0xFF6B6F76)
// 弱色文字提亮到 #6B6F76（白底 5.05:1），满足正文 4.5:1 对比度要求
val InkTertiary = Color(0xFF6B6F76)
val LineGray = Color(0xFFF0F1F4)
val BlueSoft = Color(0xFFE8F1FE)
val OrangeSoft = Color(0xFFFFF3E6)
val DangerRed = Color(0xFFC62828)

// ============================================================
// 深色模式专用颜色（私有，仅供内部 CompositionLocal 使用）
// ============================================================
private val DarkPageBg = Color(0xFF0E1015)
private val DarkCardBg = Color(0xFF181B22)
private val DarkInk = Color(0xFFE6E9EF)
private val DarkInkSecondary = Color(0xFF9BA1AB)
// 深色弱色文字提亮到 #8B919C（深色卡底对比度 > 5:1）
private val DarkInkTertiary = Color(0xFF8B919C)
private val DarkLineGray = Color(0xFF252A33)
private val DarkBlueSoft = Color(0xFF102A47)
private val DarkOrangeSoft = Color(0xFF3A2510)
private val DarkBrandBlue = Color(0xFF5AA0FF)
// 深色模式主按钮使用深色文字，保证 #5AA0FF 上的文字对比度达标
private val DarkOnPrimary = Color(0xFF0A2342)
// 深色错误文字提亮到 #FF8A80：在 #181B22 上 7.55:1、在 #1F232B 上 6.90:1（原 #C62828 仅 3.06/2.80）
private val DarkDangerRed = Color(0xFFFF8A80)
// 浅红错误底色上的深色文字：在 #FF8A80 上 7.46:1
private val DarkOnError = Color(0xFF3B0A0A)

// ============================================================
// Material3 ColorScheme 定义
// ============================================================
private val PickupLightColorScheme = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = BlueSoft,
    onPrimaryContainer = BrandBlueDark,
    secondary = BrandOrange,
    onSecondary = Color.White,
    background = PageBg,
    onBackground = Ink,
    surface = CardBg,
    onSurface = Ink,
    surfaceVariant = BlueSoft,
    onSurfaceVariant = InkSecondary,
    outline = LineGray,
    error = DangerRed,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFBFD),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF7F8FA),
    surfaceContainerHighest = Color(0xFFF0F2F5),
    inverseSurface = Color(0xFF2C3038),
    inverseOnSurface = Color(0xFFF3F5F8),
    inversePrimary = Color(0xFF9CC7FF)
)

private val PickupDarkColorScheme = darkColorScheme(
    primary = DarkBrandBlue,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkBlueSoft,
    onPrimaryContainer = DarkBrandBlue,
    secondary = BrandOrange,
    onSecondary = Color.White,
    background = DarkPageBg,
    onBackground = DarkInk,
    surface = DarkCardBg,
    onSurface = DarkInk,
    surfaceVariant = DarkBlueSoft,
    onSurfaceVariant = DarkInkSecondary,
    outline = DarkLineGray,
    error = DarkDangerRed,
    onError = DarkOnError,
    surfaceContainerLowest = Color(0xFF14171D),
    surfaceContainerLow = Color(0xFF1B1F27),
    surfaceContainer = Color(0xFF1F232B),
    surfaceContainerHigh = Color(0xFF242933),
    surfaceContainerHighest = Color(0xFF2A303B),
    inverseSurface = Color(0xFFE6E9EF),
    inverseOnSurface = Color(0xFF1F232B),
    inversePrimary = Color(0xFF0B5FCC)
)

// ============================================================
// 额外颜色集（Material3 ColorScheme 未覆盖的语义色）
// ============================================================
data class PickupExtraColors(
    val inkTertiary: Color,
    val orangeSoft: Color,
    val brandOrange: Color = BrandOrange,
    /**
     * 橙色文字专用色（P1-6）：原 brandOrange #FA7806 在浅色橙底/页底仅 2.48/2.53:1，不满足 4.5:1。
     * 浅色 #A84507：橙底 5.46:1、页底 5.57:1；深色 #FF9A5C：深橙底 6.91:1、深页底 9.09:1。
     */
    val orangeText: Color,
    /** 普通（未逾期）卡片：渐变底色起点/终点、描边色、分隔线色 */
    val cardBgStart: Color,
    val cardBgEnd: Color,
    val cardBorder: Color,
    val cardDivider: Color,
    /** 逾期卡片：渐变底色起点/终点、描边色、取件码文字色 */
    val overdueBgStart: Color,
    val overdueBgEnd: Color,
    val overdueBorder: Color,
    val overdueInk: Color,
    /** 逾期卡片操作按钮强调色（描边 + 文字） */
    val overdueAccent: Color,
    /** 逾期徽章：渐变底色起点/终点与文字色 */
    val overdueBadgeStart: Color,
    val overdueBadgeEnd: Color,
    val overdueBadgeText: Color,
    /** 疑似待确认卡片：与普通/逾期卡同骨架，仅切换紫罗兰色系 */
    val uncertainBgStart: Color,
    val uncertainBgEnd: Color,
    val uncertainBorder: Color,
    val uncertainDivider: Color,
    val uncertainInk: Color,
    val uncertainAccent: Color,
    val uncertainBadgeStart: Color,
    val uncertainBadgeEnd: Color,
    val uncertainBadgeText: Color,
    /** 紫罗兰主按钮上的文字色（深色模式下紫罗兰较亮，改用深色文字保证对比度） */
    val uncertainOnAccent: Color,
    /** 疑似弹窗「未知驿站」警示文字色（深琥珀，保留警示感） */
    val unknownWarn: Color,
    /** 疑似弹窗取件码块专用渐变（比卡片底色略深，突出取件码） */
    val uncertainCodeBgStart: Color,
    val uncertainCodeBgEnd: Color,
    /** 中性线框按钮边框（忽略按钮，浅灰可见） */
    val mutedBorder: Color,
    /** 普通待取卡取件码蓝色：深色模式单独提亮，避免比逾期/疑似取件码显得更暗 */
    val codeBlue: Color
)

private val LightExtraColors = PickupExtraColors(
    inkTertiary = InkTertiary,
    orangeSoft = OrangeSoft,
    orangeText = Color(0xFFA84507),
    cardBgStart = Color(0xFFFFFFFF),
    cardBgEnd = Color(0xFFF3F8FF),
    cardBorder = Color(0xFFDDE9FB),
    cardDivider = Color(0xFFECF2FB),
    overdueBgStart = Color(0xFFFFFBF4),
    overdueBgEnd = Color(0xFFFFE3C2),
    overdueBorder = Color(0xFFF7D3A6),
    overdueInk = Color(0xFF11203F),
    // 逾期强调色加深：在 #FFE3C2 卡底上对比度 > 4.5:1
    overdueAccent = Color(0xFFA84507),
    overdueBadgeStart = Color(0xFFFFCB94),
    overdueBadgeEnd = Color(0xFFFFAE68),
    // 徽章文字加深：在 #FFAE68 徽章底上对比度 > 5:1
    overdueBadgeText = Color(0xFF6E3608),
    uncertainBgStart = Color(0xFFFDFCFF),
    uncertainBgEnd = Color(0xFFF1EDFF),
    uncertainBorder = Color(0xFFDDD6FE),
    uncertainDivider = Color(0xFFEBE6FF),
    uncertainInk = Color(0xFF4C3BA8),
    uncertainAccent = Color(0xFF6D4AE0),
    uncertainBadgeStart = Color(0xFFDCD2FF),
    uncertainBadgeEnd = Color(0xFFC3B0FB),
    uncertainBadgeText = Color(0xFF3F2E8C),
    uncertainOnAccent = Color(0xFFFFFFFF),
    // 警示文字加深：白底对比度 > 5:1
    unknownWarn = Color(0xFF8A5600),
    uncertainCodeBgStart = Color(0xFFF8F4FF),
    uncertainCodeBgEnd = Color(0xFFEDE6FF),
    mutedBorder = Color(0xFFC9CDD4),
    codeBlue = BrandBlue
)

private val DarkExtraColors = PickupExtraColors(
    inkTertiary = DarkInkTertiary,
    orangeSoft = DarkOrangeSoft,
    orangeText = Color(0xFFFF9A5C),
    cardBgStart = Color(0xFF181B22),
    cardBgEnd = Color(0xFF1A2230),
    cardBorder = Color(0xFF2A3547),
    cardDivider = Color(0xFF232A36),
    overdueBgStart = Color(0xFF231A11),
    overdueBgEnd = Color(0xFF3B2612),
    overdueBorder = Color(0xFF5C3C1A),
    overdueInk = Color(0xFFFFD9B3),
    overdueAccent = Color(0xFFFF9A5C),
    overdueBadgeStart = Color(0xFF6B431C),
    overdueBadgeEnd = Color(0xFF8A5624),
    overdueBadgeText = Color(0xFFFFD9AE),
    uncertainBgStart = Color(0xFF1A1626),
    uncertainBgEnd = Color(0xFF241D3A),
    uncertainBorder = Color(0xFF3E3260),
    uncertainDivider = Color(0xFF2C2444),
    uncertainInk = Color(0xFFD9CFFF),
    uncertainAccent = Color(0xFFA48CFF),
    uncertainBadgeStart = Color(0xFF4A3B7A),
    uncertainBadgeEnd = Color(0xFF5C4A94),
    uncertainBadgeText = Color(0xFFEDE7FF),
    uncertainOnAccent = Color(0xFF201936),
    unknownWarn = Color(0xFFFFC46B),
    uncertainCodeBgStart = Color(0xFF1F1A2E),
    uncertainCodeBgEnd = Color(0xFF2A2244),
    mutedBorder = Color(0xFF4A505C),
    codeBlue = Color(0xFF8CC3FF)
)

// 供纯 JVM 单元测试校验对比度（P1-6），不参与业务逻辑
internal val lightExtraColorsForTest: PickupExtraColors get() = LightExtraColors
internal val darkExtraColorsForTest: PickupExtraColors get() = DarkExtraColors
internal val lightColorSchemeForTest get() = PickupLightColorScheme
internal val darkColorSchemeForTest get() = PickupDarkColorScheme

private val LocalPickupExtraColors = staticCompositionLocalOf { LightExtraColors }

/** 在 @Composable 作用域内获取深色/浅色模式下正确的额外颜色 */
@Composable
fun pickupColors(): PickupExtraColors = LocalPickupExtraColors.current

private val LocalPickupDark = staticCompositionLocalOf { false }

/** 当前是否深色主题（与 PickupTheme 的 useDark 同源） */
@Composable
fun isPickupDark(): Boolean = LocalPickupDark.current

// ============================================================
// 主题模式常量
// ============================================================
object ThemeMode {
    const val FOLLOW_SYSTEM = 0
    const val LIGHT = 1
    const val DARK = 2
}

/**
 * 根据主题模式判断是否深色模式。
 * 传入 themeMode：0=跟随系统，1=浅色，2=深色
 */
fun isDarkTheme(context: Context, themeMode: Int): Boolean = when (themeMode) {
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
    else -> {
        val currentNightMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        currentNightMode == Configuration.UI_MODE_NIGHT_YES
    }
}

/**
 * 将 themeMode (0/1/2) 同步给 AppCompatDelegate（影响系统/AppCompat 组件的日夜间默认值）。
 * 说明：本项目各 Activity 继承 ComponentActivity，Compose 实际配色由显式 themeMode 参数
 * 经 isDarkTheme 决定，状态栏图标由 configureEdgeToEdge 设置；此函数保留用于同步
 * AppCompat 资源层（如系统弹窗/日期选择器）并保持既有行为，不要在主题切换时移除。
 */
fun applyThemeMode(themeMode: Int) {
    val nightMode = when (themeMode) {
        ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
        ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }
    AppCompatDelegate.setDefaultNightMode(nightMode)
}

/**
 * 根据主题模式动态设置 Window 的状态栏/导航栏图标明暗。
 * XML 中的 windowLightStatusBar 只在 Activity 创建时生效一次；
 * 运行中切换主题（AppCompatDelegate.setDefaultNightMode）后需要手动更新。
 * 使用 WindowInsetsControllerCompat 自动兼容所有 API 级别。
 */
fun configureEdgeToEdge(window: Window, context: Context, themeMode: Int) {
    val useDark = isDarkTheme(context, themeMode)
    // windowLightStatusBar=true 表示状态栏图标是深色（对应浅色背景）
    // windowLightStatusBar=false 表示状态栏图标是浅色（对应深色背景）
    val isLightIcons = !useDark
    val controller = WindowInsetsControllerCompat(window, window.decorView)
    controller.isAppearanceLightStatusBars = isLightIcons
    controller.isAppearanceLightNavigationBars = isLightIcons
}

// ============================================================
// Typography & Shapes
// ============================================================
private val PickupTypography = Typography().let { base ->
    base.copy(
        titleLarge = base.titleLarge.copy(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Bold,
            fontSize = 24.sp
        ),
        titleMedium = base.titleMedium.copy(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp
        ),
        bodyLarge = base.bodyLarge.copy(fontSize = 16.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 14.sp),
        bodySmall = base.bodySmall.copy(fontSize = 12.sp)
    )
}

private val PickupShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/**
 * 应用主题。默认从 AppSettings 读取 themeMode（0=跟随系统）。
 * 调用方也可以显式传 themeMode 覆盖。
 */
@Composable
fun PickupTheme(
    themeMode: Int? = null,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val mode = themeMode
        ?: com.example.pickup.data.AppSettings.get(context).themeMode
    val useDark = isDarkTheme(context, mode)
    CompositionLocalProvider(
        LocalPickupExtraColors provides if (useDark) DarkExtraColors else LightExtraColors,
        LocalPickupDark provides useDark
    ) {
        MaterialTheme(
            colorScheme = if (useDark) PickupDarkColorScheme else PickupLightColorScheme,
            typography = PickupTypography,
            shapes = PickupShapes,
            content = content
        )
    }
}
