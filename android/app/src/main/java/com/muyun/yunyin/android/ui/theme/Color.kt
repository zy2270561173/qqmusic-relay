package com.muyun.yunyin.android.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * 取自桌面端 tailwind.config.js / set.json：
 * primary #22c55e，深色层级 #000 / #161616 / #2d2d2d / #3d3d3d，
 * 浅色层级 #fff / #f8f9fa / #e9ecef / #dee2e6。
 */
object YunPalette {
    val Green = Color(0xFF22C55E)
    val GreenDark = Color(0xFF1EB154)
    val GreenPressed = Color(0xFF17A34A)

    val Black = Color(0xFF000000)
    val Dark100 = Color(0xFF161616)
    val Dark200 = Color(0xFF2D2D2D)
    val Dark300 = Color(0xFF3D3D3D)

    val White = Color(0xFFFFFFFF)
    val Light100 = Color(0xFFF8F9FA)
    val Light200 = Color(0xFFE9ECEF)
    val Light300 = Color(0xFFDEE2E6)

    val Secondary = Color(0xFF6C757D)
    val SecondaryLight = Color(0xFF8C959E)
    val SecondaryDark = Color(0xFF495057)

    // 深色主题实际使用的中性色（比纯黑更有层次，接近桌面端 dark 层级）
    val BgDark = Color(0xFF0B0B0C)
    val SurfaceDark = Color(0xFF161616)
    val SurfaceDarkHigh = Color(0xFF232325)
    val OutlineDark = Color(0xFF3D3D3D)
    val TextDark = Color(0xFFF5F5F5)
    val TextMutedDark = Color(0xFF9CA3AF)

    val BgLight = Color(0xFFF8F9FA)
    val SurfaceLight = Color(0xFFFFFFFF)
    val SurfaceLightHigh = Color(0xFFE9ECEF)
    val OutlineLight = Color(0xFFDEE2E6)
    val TextLight = Color(0xFF111827)
    val TextMutedLight = Color(0xFF6B7280)

    val Error = Color(0xFFFF6B6B)
    val Warning = Color(0xFFF59E0B)
    val BiliPink = Color(0xFFFB7299)
}
