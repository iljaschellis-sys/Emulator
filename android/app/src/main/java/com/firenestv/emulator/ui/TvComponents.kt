package com.firenestv.emulator.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text

object TvColors {
    val Canvas = Color(0xFF0B0D11)
    val Sidebar = Color(0xFF10141C)
    val Card = Color(0xFF151B26)
    val CardElevated = Color(0xFF1A2230)
    val CardSubtle = Color(0xFF0F131B)
    val BorderHairline = Color(0x1CFFFFFF)
    val Accent = Color(0xFFDC2626)
    val AccentFocus = Color(0xFFEF4444)
    val AccentSoft = Color(0x28DC2626)
    val NeonCyan = Color(0xFF38BDF8)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
    val Success = Color(0xFF4ADE80)
    val Warning = Color(0xFFFBBF24)
    val Danger = Color(0xFFF87171)
}

fun formatPlayTime(ms: Long): String {
    if (ms < 60_000L) {
        val secs = (ms / 1000L).coerceAtLeast(0L)
        return if (secs == 0L) "Neu" else "${secs}s"
    }
    val totalMinutes = ms / 60_000L
    val hours = totalMinutes / 60L
    val mins = totalMinutes % 60L
    return if (hours > 0L) "${hours}h ${mins}m" else "${mins} Min."
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPrimary: Boolean = false,
    isActive: Boolean = false,
    isDanger: Boolean = false,
    fontSizeSp: Int = 14
) {
    val container = when {
        isPrimary -> TvColors.Accent
        isActive -> TvColors.AccentSoft
        isDanger -> Color(0x26EF4444)
        else -> Color(0xFF1D2432)
    }
    val focusedContainer = when {
        isDanger -> Color(0xFFDC2626)
        else -> TvColors.AccentFocus
    }
    val content = when {
        isPrimary -> Color.White
        isActive -> Color(0xFFFCA5A5)
        isDanger -> Color(0xFFFCA5A5)
        else -> TvColors.TextPrimary
    }
    val borderColor = when {
        isPrimary -> TvColors.AccentFocus
        isActive -> TvColors.Accent
        isDanger -> Color(0x55EF4444)
        else -> Color(0x1FFFFFFF)
    }

    Button(
        onClick = onClick,
        modifier = modifier,
        shape = ButtonDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ButtonDefaults.colors(
            containerColor = container,
            contentColor = content,
            focusedContainerColor = focusedContainer,
            focusedContentColor = Color.White,
            pressedContainerColor = TvColors.Accent,
            pressedContentColor = Color.White
        ),
        border = ButtonDefaults.border(
            border = Border(BorderStroke(1.dp, borderColor)),
            focusedBorder = Border(BorderStroke(2.dp, Color.White))
        )
    ) {
        Text(text = text, fontSize = fontSizeSp.sp, maxLines = 1)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvInfoRow(label: String, value: String, valueColor: Color = TvColors.TextPrimary) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = TvColors.TextMuted, fontSize = 12.sp)
        Text(text = value, color = valueColor, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun TvSectionCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .background(TvColors.Card, RoundedCornerShape(16.dp))
            .border(1.dp, TvColors.BorderHairline, RoundedCornerShape(16.dp))
            .padding(20.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            content()
        }
    }
}
