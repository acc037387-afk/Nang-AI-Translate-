package com.nang.aitranslate.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val NangBlue = Color(0xFF4F8CFF)
val NangMint = Color(0xFF7BE0C4)
val NangBg = Color(0xFF0B1020)
val NangSurface = Color(0xFF141B2E)
val NangSurfaceHigh = Color(0xFF1C2440)
val NangText = Color(0xFFE8EEFF)
val NangMuted = Color(0xFF8A96B8)
val NangDanger = Color(0xFFFF7A7A)
val NangWarn = Color(0xFFFFC46B)

private val Colors = darkColorScheme(
    primary = NangBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1B2B52),
    onPrimaryContainer = NangText,
    secondary = NangMint,
    onSecondary = Color(0xFF06231B),
    background = NangBg,
    onBackground = NangText,
    surface = NangSurface,
    onSurface = NangText,
    surfaceVariant = NangSurfaceHigh,
    onSurfaceVariant = NangMuted,
    outline = Color(0xFF2C3557),
    error = NangDanger,
)

private val NangTypography = Typography(
    displaySmall = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.4.sp),
)

@Composable
fun NangTheme(content: @Composable () -> Unit) {
    @Suppress("UNUSED_EXPRESSION") isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = Colors,
        typography = NangTypography,
        content = content,
    )
}
