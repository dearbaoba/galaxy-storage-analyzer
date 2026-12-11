package com.dearbaoba.phonestorageanalyzer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dearbaoba.phonestorageanalyzer.Level
import com.dearbaoba.phonestorageanalyzer.Tone

@Composable
fun StatusChip(text: String, tone: Tone, modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val (fg, bg) = toneColors(tone, dark)
    Row(
        modifier.clip(CircleShape).background(bg).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (tone != Tone.INFO) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(fg))
        }
        Text(text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun LevelChip(level: Level) {
    val (label, tone) = when (level) {
        Level.SAFE -> "安全可清" to Tone.SAFE
        Level.CAUTION -> "需谨慎" to Tone.CAUTION
        Level.FORBIDDEN -> "禁止建议删除" to Tone.FORBIDDEN
    }
    StatusChip(label, tone)
}

private fun toneColors(tone: Tone, dark: Boolean): Pair<Color, Color> {
    return when (tone) {
        Tone.GRANTED, Tone.SAFE -> if (dark) Color(0xFF6BB894) to Color(0xFF173528) else Color(0xFF186C42) to Color(0xFFE3F6EA)
        Tone.AMBER, Tone.CAUTION -> if (dark) Color(0xFFD7A63A) to Color(0xFF3A2E10) else Color(0xFF8A5C00) to Color(0xFFFFF3D6)
        Tone.FORBIDDEN -> if (dark) Color(0xFFFFB4AB) to Color(0xFF3C1614) else Color(0xFFB42318) to Color(0xFFFCE8E6)
        Tone.INFO -> if (dark) Color(0xFF9DC3F5) to Color(0xFF173048) else Color(0xFF185FA5) to Color(0xFFE6F0FA)
        Tone.MUTED -> if (dark) Color(0xFFC0C7C4) to Color(0xFF242A28) else Color(0xFF5E6663) to Color(0xFFE9EFED)
    }
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            content()
        }
    }
}

@Composable
fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
