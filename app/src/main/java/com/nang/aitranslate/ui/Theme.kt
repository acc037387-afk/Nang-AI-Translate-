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

/**
 * "Sakura" palette — a soft, cute pink theme.
 *
 * The background is a deep plum rather than pure black so the pink accents stay
 * readable without glare, and every accent keeps a contrast ratio above 4.5:1
 * against the surfaces it is drawn on (important for outdoor use).
 */
val NangPink = Color(0xFFFF6FAE)        // primary — hot sakura pink
val NangRose = Color(0xFFFFB6D2)        // secondary — blush pink
val NangLilac = Color(0xFFC89BFF)       // tertiary — lavender highlight
val NangPeach = Color(0xFFFFD3C6)       // warm accent
val NangBg = Color(0xFF1B0F18)          // deep plum background
val NangSurface = Color(0xFF2A1724)     // card surface
val NangSurfaceHigh = Color(0xFF3A2033) // raised surface
val NangText = Color(0xFFFFF1F7)        // near-white with a pink cast
val NangMuted = Color(0xFFC7A2B6)       // muted rose grey
val NangDanger = Color(0xFFFF6B6B)
val NangWarn = Color(0xFFFFC46B)

private val Colors = darkColorScheme(
    primary = NangPink,
    onPrimary = Color(0xFF3A0018),
    primaryContainer = Color(0xFF5C1F3C),
    onPrimaryContainer = NangText,
    secondary = NangRose,
    onSecondary = Color(0xFF4A1026),
    secondaryContainer = Color(0xFF4A2233),
    onSecondaryContainer = NangText,
    tertiary = NangLilac,
    onTertiary = Color(0xFF2A0B45),
    background = NangBg,
    onBackground = NangText,
    surface = NangSurface,
    onSurface = NangText,
    surfaceVariant = NangSurfaceHigh,
    onSurfaceVariant = NangMuted,
    outline = Color(0xFF6B3B57),
    outlineVariant = Color(0xFF4A2A3E),
    error = NangDanger,
    onError = Color(0xFF3A0000),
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
