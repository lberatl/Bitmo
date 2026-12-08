package com.bitmo

import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/**
 * Inter (open source, SIL OFL): the closest legal match to Apple's SF Pro. SF Pro itself cannot be bundled in an
 * Android app because Apple's licence limits it to Apple platforms. To use your own licensed copy, replace the four
 * files in res/font (keep the names) and nothing else changes.
 */
val AppFont = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal), Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold), Font(R.font.inter_bold, FontWeight.Bold),
)

fun appTypography(): Typography {
    val t = Typography()
    return Typography(
        displayLarge = t.displayLarge.copy(fontFamily = AppFont), displayMedium = t.displayMedium.copy(fontFamily = AppFont),
        displaySmall = t.displaySmall.copy(fontFamily = AppFont), headlineLarge = t.headlineLarge.copy(fontFamily = AppFont),
        headlineMedium = t.headlineMedium.copy(fontFamily = AppFont), headlineSmall = t.headlineSmall.copy(fontFamily = AppFont),
        titleLarge = t.titleLarge.copy(fontFamily = AppFont), titleMedium = t.titleMedium.copy(fontFamily = AppFont),
        titleSmall = t.titleSmall.copy(fontFamily = AppFont), bodyLarge = t.bodyLarge.copy(fontFamily = AppFont),
        bodyMedium = t.bodyMedium.copy(fontFamily = AppFont), bodySmall = t.bodySmall.copy(fontFamily = AppFont),
        labelLarge = t.labelLarge.copy(fontFamily = AppFont), labelMedium = t.labelMedium.copy(fontFamily = AppFont),
        labelSmall = t.labelSmall.copy(fontFamily = AppFont),
    )
}

/** Material colour scheme for the few Material pieces left (text defaults). The home screen uses the XMB palette in Xmb.kt. */
object PS {
    val bg1 = Color(0xFF05070C); val bg2 = Color(0xFF0B1220); val bg3 = Color(0xFF0B1220)
    val blue = Color(0xFF0070D1); val blueLight = Color(0xFF3D9BFF)
    val glass = Color(0x14FFFFFF); val glassHi = Color(0x29FFFFFF); val line = Color(0x26FFFFFF)
    val text = Color(0xFFFFFFFF); val dim = Color(0xFF9BA3B4); val green = Color(0xFF3DDC84)
}

fun psColorScheme() = darkColorScheme(
    primary = PS.blue, onPrimary = Color.White, secondary = PS.blueLight, background = PS.bg1, onBackground = PS.text,
    surface = Color(0xFF111A2B), onSurface = PS.text, surfaceVariant = Color(0xFF1A2438), onSurfaceVariant = PS.dim,
    outline = Color(0x66FFFFFF), secondaryContainer = Color(0xFF1C4A94), onSecondaryContainer = Color.White,
)
