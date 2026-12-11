package com.dearbaoba.phonestorageanalyzer.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.dearbaoba.phonestorageanalyzer.ThemeMode

val Ink = Color(0xFF1A1C1B)
val InkSoft = Color(0xFF5E6663)
val Paper = Color(0xFFF4F7F6)
val CardLight = Color(0xFFFFFFFF)
val Night = Color(0xFF101413)
val CardDark = Color(0xFF1B201F)
val InkNight = Color(0xFFE6E9E7)
val InkNightSoft = Color(0xFF9AA29F)
val Teal = Color(0xFF0B6E63)
val TealNight = Color(0xFF8AD4C8)
val TealContainer = Color(0xFFD4EFEA)
val TealContainerNight = Color(0xFF1D3C38)

val CatApp = Color(0xFF0B6E63)
val CatImage = Color(0xFF4C8DFF)
val CatVideo = Color(0xFF7B6CF6)
val CatAudio = Color(0xFFE8A017)
val CatDoc = Color(0xFFD97706)
val CatDown = Color(0xFF0EA5A0)
val CatOther = Color(0xFF94A3B8)
val CatSystem = Color(0xFF64748B)
val FreeLight = Color(0xFFE9EFED)
val FreeDark = Color(0xFF242A28)

private val LightColors = lightColorScheme(
    primary = Teal,
    onPrimary = Color.White,
    primaryContainer = TealContainer,
    onPrimaryContainer = Color(0xFF062E2A),
    secondary = Color(0xFF3D665F),
    background = Paper,
    onBackground = Ink,
    surface = CardLight,
    onSurface = Ink,
    onSurfaceVariant = InkSoft,
    surfaceVariant = Color(0xFFE7EEEC),
    outline = Color(0xFFC5D0CC),
    error = Color(0xFFB42318),
)

private val DarkColors = darkColorScheme(
    primary = TealNight,
    onPrimary = Color(0xFF08332E),
    primaryContainer = TealContainerNight,
    onPrimaryContainer = TealNight,
    secondary = Color(0xFFB7D0CB),
    background = Night,
    onBackground = InkNight,
    surface = CardDark,
    onSurface = InkNight,
    onSurfaceVariant = InkNightSoft,
    surfaceVariant = Color(0xFF242A28),
    outline = Color(0xFF3A4441),
    error = Color(0xFFFFB4AB),
)

@Composable
fun PhoneTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        content = content,
    )
}

fun categoryColor(id: String): Color = when (id) {
    "apps" -> CatApp
    "images" -> CatImage
    "videos" -> CatVideo
    "audio" -> CatAudio
    "docs" -> CatDoc
    "downs" -> CatDown
    "other" -> CatOther
    else -> CatSystem
}
