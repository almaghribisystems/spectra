package com.almaghribisystems.spectra.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Font
import com.almaghribisystems.spectra.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Night = darkColorScheme(
    primary = Color(0xFFD8B978), onPrimary = Color(0xFF111318),
    primaryContainer = Color(0xFF342B1B), onPrimaryContainer = Color(0xFFF0D9A7),
    background = Color(0xFF080B11), onBackground = Color(0xFFF3F0E9),
    surface = Color(0xFF111720), onSurface = Color(0xFFF3F0E9),
    surfaceVariant = Color(0xFF1B2531), onSurfaceVariant = Color(0xFFB8C0CA),
    secondary = Color(0xFF9AA8B8), outline = Color(0xFF35404D)
)
private val Day = lightColorScheme(
    primary = Color(0xFF94713A), onPrimary = Color.White,
    primaryContainer = Color(0xFFF0E4C9), onPrimaryContainer = Color(0xFF30230F),
    background = Color(0xFFF4F1EA), onBackground = Color(0xFF171B22),
    surface = Color(0xFFFFFDFA), onSurface = Color(0xFF171B22),
    surfaceVariant = Color(0xFFE9E5DC), onSurfaceVariant = Color(0xFF4E5864),
    secondary = Color(0xFF596675), outline = Color(0xFFD1CABC)
)

private val Manrope = FontFamily(
    Font(R.font.manrope, FontWeight.Light),
    Font(R.font.manrope, FontWeight.Normal),
    Font(R.font.manrope, FontWeight.Medium),
    Font(R.font.manrope, FontWeight.SemiBold),
    Font(R.font.manrope, FontWeight.Bold)
)

private val SpectraType = Typography(
    displayLarge = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Light, fontSize = 56.sp, lineHeight = 60.sp, letterSpacing = (-1.8).sp),
    displayMedium = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Normal, fontSize = 42.sp, lineHeight = 48.sp, letterSpacing = (-1.1).sp),
    headlineLarge = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Normal, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.6).sp),
    headlineMedium = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Normal, fontSize = 27.sp, lineHeight = 33.sp, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.2).sp),
    bodyLarge = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp),
    labelLarge = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 0.3.sp)
)

@Composable
fun SpectraTheme(light: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (light) Day else Night,
        typography = SpectraType,
        content = content
    )
}
