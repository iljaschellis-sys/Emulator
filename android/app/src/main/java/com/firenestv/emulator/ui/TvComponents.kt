package com.firenestv.emulator.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
    val CardSubtle = Color(0xFF0F131B)
    val BorderHairline = Color(0x1CFFFFFF)
    val Accent = Color(0xFFDC2626)
    val AccentFocus = Color(0xFFEF4444)
    val AccentSoft = Color(0x28DC2626)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
    val Success = Color(0xFF4ADE80)
    val Warning = Color(0xFFFBBF24)
    val Danger = Color(0xFFF87171)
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
