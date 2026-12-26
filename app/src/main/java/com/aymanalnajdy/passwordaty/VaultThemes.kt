package com.aymanalnajdy.passwordaty

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

data class VaultPalette(
    val name: String,
    val bg: Color,
    val card: Color,
    val ink: Color,
    val mute: Color,
    val line: Color,
    val acc: Color,
    val on: Color,
    val isDark: Boolean
)

val VaultPalettes: List<VaultPalette> = listOf(
    VaultPalette("Snow", Color(0xFFF6F7F9), Color(0xFFFFFFFF), Color(0xFF17202A), Color(0xFF5B6673), Color(0xFFD3D9E0), Color(0xFF2456D6), Color(0xFFFFFFFF), false),
    VaultPalette("Sand", Color(0xFFF3ECDF), Color(0xFFFFFAF0), Color(0xFF33281A), Color(0xFF6E5F4A), Color(0xFFD9CCB4), Color(0xFF8A5208), Color(0xFFFFFFFF), false),
    VaultPalette("Mint", Color(0xFFE6F4EE), Color(0xFFFFFFFF), Color(0xFF123328), Color(0xFF4C6B60), Color(0xFFBFDCD0), Color(0xFF0B7A58), Color(0xFFFFFFFF), false),
    VaultPalette("Rose", Color(0xFFFBECEF), Color(0xFFFFFFFF), Color(0xFF3A1622), Color(0xFF7A5560), Color(0xFFECC9D2), Color(0xFFB0234F), Color(0xFFFFFFFF), false),
    VaultPalette("Lavender", Color(0xFFF0ECFA), Color(0xFFFFFFFF), Color(0xFF251B40), Color(0xFF615880), Color(0xFFD5CCEE), Color(0xFF5B3CC4), Color(0xFFFFFFFF), false),
    VaultPalette("Sky", Color(0xFFE5F2FB), Color(0xFFFFFFFF), Color(0xFF0F2A3D), Color(0xFF4B6577), Color(0xFFBFDAEC), Color(0xFF0369A1), Color(0xFFFFFFFF), false),
    VaultPalette("Aluminum", Color(0xFFDDE1E5), Color(0xFFF4F6F8), Color(0xFF20272E), Color(0xFF525D67), Color(0xFFB7BFC7), Color(0xFF37506A), Color(0xFFFFFFFF), false),
    VaultPalette("Midnight", Color(0xFF0D1326), Color(0xFF172039), Color(0xFFE8ECF8), Color(0xFF9AA6C4), Color(0xFF2C3859), Color(0xFF7AA2FF), Color(0xFF0B1020), true),
    VaultPalette("Black", Color(0xFF000000), Color(0xFF121212), Color(0xFFF2F2F2), Color(0xFFA6A6A6), Color(0xFF2E2E2E), Color(0xFFFFFFFF), Color(0xFF000000), true),
    VaultPalette("Forest", Color(0xFF0E1D15), Color(0xFF173023), Color(0xFFE7F3EA), Color(0xFF9DBAA6), Color(0xFF2C4C39), Color(0xFF6FD08C), Color(0xFF06210F), true),
    VaultPalette("Plum", Color(0xFF1D1022), Color(0xFF2E1A36), Color(0xFFF5E9F7), Color(0xFFBFA3C6), Color(0xFF4A2F55), Color(0xFFE58CF0), Color(0xFF26092B), true),
    VaultPalette("Ocean", Color(0xFF06222B), Color(0xFF0D3441), Color(0xFFE3F6FA), Color(0xFF93BCC6), Color(0xFF1E5261), Color(0xFF38D0E8), Color(0xFF032027), true),
    VaultPalette("Ember", Color(0xFF1F1210), Color(0xFF33201C), Color(0xFFFBEAE5), Color(0xFFC7A49B), Color(0xFF533530), Color(0xFFFF8A65), Color(0xFF2B0C04), true),
    VaultPalette("Gold", Color(0xFF17150F), Color(0xFF26231A), Color(0xFFF7F1DF), Color(0xFFBDB394), Color(0xFF454030), Color(0xFFE8C35A), Color(0xFF241C00), true)
)

private val AutoLight = VaultPalette("Auto", Color(0xFFE9EEF0), Color(0xFFFFFFFF), Color(0xFF14272E), Color(0xFF566A72), Color(0xFFC5D1D6), Color(0xFF0B6E6E), Color(0xFFFFFFFF), false)
private val AutoDark = VaultPalette("Auto", Color(0xFF0F1C21), Color(0xFF172A31), Color(0xFFE6EFF1), Color(0xFF9DB2B9), Color(0xFF2F464F), Color(0xFF4CC3BB), Color(0xFF06201F), true)

val ThemeNames: List<String> = listOf("Auto") + VaultPalettes.map { it.name }

@Composable
fun resolvePalette(themeName: String): VaultPalette {
    val found = VaultPalettes.firstOrNull { it.name == themeName }
    if (found != null) return found
    return if (isSystemInDarkTheme()) AutoDark else AutoLight
}

fun VaultPalette.toColorScheme(): ColorScheme {
    val bad = if (isDark) Color(0xFFFF8A80) else Color(0xFFB3261E)
    return if (isDark) {
        darkColorScheme(
            primary = acc,
            onPrimary = on,
            background = bg,
            onBackground = ink,
            surface = card,
            onSurface = ink,
            surfaceVariant = card,
            onSurfaceVariant = mute,
            outline = line,
            error = bad
        )
    } else {
        lightColorScheme(
            primary = acc,
            onPrimary = on,
            background = bg,
            onBackground = ink,
            surface = card,
            onSurface = ink,
            surfaceVariant = card,
            onSurfaceVariant = mute,
            outline = line,
            error = bad
        )
    }
}
