package com.almaghribisystems.spectra

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

internal const val ONBOARDING_PREF = "guided_tour_1_completed"

internal enum class SpectraTourStep(
    val pageName: String,
    val section: String,
    val title: String,
    val body: String
) {
    Welcome(
        "Remote", "SPECTRA", "Make yourself at home",
        "Your phone becomes a companion remote for compatible televisions. This short guide takes you through the four tabs without connecting, sending remote commands or requesting permissions."
    ),
    Devices(
        "Devices", "DEVICES", "Find your television",
        "Connect your phone and TV to the same Wi-Fi network. Open Devices, tap Find nearby TVs, then select your television and approve any pairing prompt on its screen. You can enter a compatible television's private IP manually if discovery fails. Paired devices stay saved."
    ),
    Remote(
        "Remote", "REMOTE", "Your everyday controls",
        "Once connected, use the directional pad, OK, Home, Back, volume and mute. Hold supported direction, volume or channel buttons to repeat. More controls depend on the TV platform; scroll down to find them. Exit closes SPECTRA."
    ),
    Cast(
        "ScreenShare", "CAST", "Share your screen",
        "Use the screen-sharing button in the Cast tab to open Android's own wireless-display controls. Your phone and TV must support a compatible Cast, Smart View or wireless-display route. Android manages the connection and may still route physical volume buttons to the active session. Not all TVs or apps support screen mirroring."
    ),
    Settings(
        "Settings", "SETTINGS", "Make it yours",
        "Change light or dark appearance and decide whether phone volume buttons should prefer TV or phone media volume. Android may override the preference during a system casting session. Find compatibility, support and this guided tour here whenever you need it."
    );

    companion object {
        fun nextIndex(index: Int): Int? = if (index in 0 until entries.lastIndex) index + 1 else null
        fun previousIndex(index: Int): Int = (index - 1).coerceIn(0, entries.lastIndex)
    }
}

private fun SpectraTourStep.icon(): ImageVector = when (this) {
    SpectraTourStep.Welcome, SpectraTourStep.Remote -> Icons.Rounded.Gamepad
    SpectraTourStep.Devices -> Icons.Rounded.Tv
    SpectraTourStep.Cast -> Icons.Rounded.ScreenShare
    SpectraTourStep.Settings -> Icons.Rounded.Settings
}

@Composable
internal fun SpectraOnboardingDialog(stepIndex: Int, onNext: () -> Unit, onBack: () -> Unit, onSkip: () -> Unit) {
    val step = SpectraTourStep.entries.getOrNull(stepIndex) ?: return
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onSkip) {
        Surface(
            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = colors.surface,
            contentColor = colors.onSurface,
            tonalElevation = 4.dp
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    if (step == SpectraTourStep.Welcome) {
                        Image(painterResource(R.drawable.spectra_brand_icon), contentDescription = null,
                            modifier = Modifier.size(44.dp))
                    } else {
                        Box(Modifier.size(44.dp).background(colors.primaryContainer, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center) {
                            Icon(step.icon(), contentDescription = null, tint = colors.onPrimaryContainer,
                                modifier = Modifier.size(26.dp))
                        }
                    }
                    Text("${stepIndex + 1} / ${SpectraTourStep.entries.size}", style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    SpectraTourStep.entries.forEachIndexed { index, _ ->
                        Box(Modifier.weight(1f).height(4.dp).background(
                            if (index <= stepIndex) colors.primary else colors.outline.copy(alpha = 0.3f), CircleShape))
                    }
                }
                Text(step.section, color = colors.primary, fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold, letterSpacing = 1.8.sp)
                Text(step.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(step.body, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End) {
                    if (stepIndex > 0) TextButton(onClick = onBack) { Text("Back") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onSkip) { Text("Skip") }
                    Button(onClick = onNext, modifier = Modifier.padding(start = 6.dp)) {
                        Text(if (stepIndex == SpectraTourStep.entries.lastIndex) "Done" else "Next")
                    }
                }
            }
        }
    }
}