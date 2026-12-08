package com.remotelocker.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val ObsidianBg = Color(0xFF090D16)
val CardSurface = Color(0xFF121A2B)
val CardBorder = Color(0xFF1F2D45)
val EmeraldUnlocked = Color(0xFF10B981)
val CrimsonLocked = Color(0xFFEF4444)
val ElectricBlue = Color(0xFF3B82F6)
val AmberWarn = Color(0xFFF59E0B)
val SlateMuted = Color(0xFF94A3B8)

private val RemoteLockerDarkScheme = darkColorScheme(
    primary = ElectricBlue,
    onPrimary = Color.White,
    secondary = EmeraldUnlocked,
    onSecondary = Color.White,
    error = CrimsonLocked,
    onError = Color.White,
    background = ObsidianBg,
    onBackground = Color.White,
    surface = CardSurface,
    onSurface = Color.White,
    surfaceVariant = Color(0xFF1A253B),
    onSurfaceVariant = SlateMuted,
    outline = CardBorder
)

@Composable
fun RemoteLockerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = RemoteLockerDarkScheme,
        content = content
    )
}
