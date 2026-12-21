package com.workforceguardian.core.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val GuardianTeal = Color(0xFF0F766E)
val GuardianTealLight = Color(0xFF14B8A6)
val GuardianNavy = Color(0xFF0F172A)
val GuardianSurface = Color(0xFFF8FAFC)
val StatusLiveGreen = Color(0xFF16A34A)
val StatusStaleAmber = Color(0xFFD97706)
val StatusRiskRed = Color(0xFFDC2626)

private val LightColors = lightColorScheme(
    primary = GuardianTeal,
    onPrimary = Color.White,
    secondary = GuardianNavy,
    onSecondary = Color.White,
    background = GuardianSurface,
    surface = Color.White,
    error = StatusRiskRed
)

private val DarkColors = darkColorScheme(
    primary = GuardianTealLight,
    onPrimary = GuardianNavy,
    secondary = Color(0xFF334155),
    background = GuardianNavy,
    surface = Color(0xFF1E293B),
    error = Color(0xFFF87171)
)

@Composable
fun WorkforceGuardianTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
