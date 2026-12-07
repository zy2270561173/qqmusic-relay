package com.muyun.yunyin.android.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val DarkColors = darkColorScheme(
    primary = YunPalette.Green,
    onPrimary = Color.Black,
    primaryContainer = YunPalette.GreenDark,
    onPrimaryContainer = Color.White,
    secondary = YunPalette.SecondaryLight,
    onSecondary = Color.White,
    background = YunPalette.BgDark,
    onBackground = YunPalette.TextDark,
    surface = YunPalette.SurfaceDark,
    onSurface = YunPalette.TextDark,
    surfaceVariant = YunPalette.SurfaceDarkHigh,
    onSurfaceVariant = YunPalette.TextMutedDark,
    outline = YunPalette.OutlineDark,
    outlineVariant = Color(0xFF2A2A2C),
    error = YunPalette.Error,
    onError = Color.Black,
    scrim = Color.Black
)

private val LightColors = lightColorScheme(
    primary = YunPalette.Green,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCFCE7),
    onPrimaryContainer = Color(0xFF052E16),
    secondary = YunPalette.Secondary,
    onSecondary = Color.White,
    background = YunPalette.BgLight,
    onBackground = YunPalette.TextLight,
    surface = YunPalette.SurfaceLight,
    onSurface = YunPalette.TextLight,
    surfaceVariant = YunPalette.SurfaceLightHigh,
    onSurfaceVariant = YunPalette.TextMutedLight,
    outline = YunPalette.OutlineLight,
    outlineVariant = Color(0xFFE5E7EB),
    error = Color(0xFFDC2626),
    onError = Color.White,
    scrim = Color.Black
)

/** 桌面端圆角卡片体系：大卡片 20-24，小卡片 12-16，胶囊 999。 */
val YunShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private val YunTypography = Typography(
    displaySmall = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Black),
    headlineLarge = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium)
)

/** 主题之外的扩展色板（玻璃卡片、迷你播放条等）。 */
@Immutable
data class YunExtraColors(
    val glass: Color,
    val glassStrong: Color,
    val cardElevated: Color,
    val textFaint: Color,
    val divider: Color,
    val isDark: Boolean
)

val LocalYunExtra = staticCompositionLocalOf {
    YunExtraColors(
        glass = Color.White.copy(alpha = 0.06f),
        glassStrong = Color.White.copy(alpha = 0.12f),
        cardElevated = YunPalette.SurfaceDarkHigh,
        textFaint = YunPalette.TextMutedDark,
        divider = Color.White.copy(alpha = 0.08f),
        isDark = true
    )
}

@Composable
fun YunYinTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val extra = if (darkTheme) {
        YunExtraColors(
            glass = Color.White.copy(alpha = 0.06f),
            glassStrong = Color.White.copy(alpha = 0.12f),
            cardElevated = YunPalette.SurfaceDarkHigh,
            textFaint = Color(0xFF6B7280),
            divider = Color.White.copy(alpha = 0.08f),
            isDark = true
        )
    } else {
        YunExtraColors(
            glass = Color.Black.copy(alpha = 0.04f),
            glassStrong = Color.Black.copy(alpha = 0.08f),
            cardElevated = YunPalette.SurfaceLightHigh,
            textFaint = Color(0xFF9CA3AF),
            divider = Color.Black.copy(alpha = 0.06f),
            isDark = false
        )
    }

    CompositionLocalProvider(LocalYunExtra provides extra) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = YunTypography,
            shapes = YunShapes,
            content = content
        )
    }
}
