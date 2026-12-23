package com.almaghribisystems.spectra.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme

private val Night = darkColorScheme(
    primary = Color(0xFFD7B878), onPrimary = Color(0xFF17130B),
    background = Color(0xFF090A0D), onBackground = Color(0xFFF4F1EA),
    surface = Color(0xFF14171D), onSurface = Color(0xFFF4F1EA),
    secondary = Color(0xFF9CA9B8), outline = Color(0xFF343A44)
)
private val Day = lightColorScheme(
    primary = Color(0xFF96733C), onPrimary = Color.White,
    background = Color(0xFFF4F1E9), onBackground = Color(0xFF17191D),
    surface = Color(0xFFFFFDF8), onSurface = Color(0xFF17191D),
    secondary = Color(0xFF4F5C6B), outline = Color(0xFFD6D0C4)
)

@Composable
fun SpectraTheme(light: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (light) Day else Night, content = content)
}
