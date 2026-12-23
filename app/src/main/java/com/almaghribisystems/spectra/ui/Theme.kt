package com.almaghribisystems.spectra.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Font
import com.almaghribisystems.spectra.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Night = darkColorScheme(
    primary = Color(0xFFE0C184), onPrimary = Color(0xFF111111),
    primaryContainer = Color(0xFF2B2418), onPrimaryContainer = Color(0xFFF3DDAE),
    background = Color(0xFF090909), onBackground = Color(0xFFF4F1EA),
    surface = Color(0xFF141414), onSurface = Color(0xFFF4F1EA),
    surfaceVariant = Color(0xFF202020), onSurfaceVariant = Color(0xFFBEB9AE),
    secondary = Color(0xFFA7A196), outline = Color(0xFF39352E)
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
        typography = SpectraType
    ) {
        // Ensure even Text calls with only size/colour inherit the SPECTRA font.
        CompositionLocalProvider(LocalTextStyle provides SpectraType.bodyLarge) {
            content()
        }
    }
}
