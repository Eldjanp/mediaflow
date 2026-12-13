package com.mediaflow.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

val Bg = Color(0xFF0F1117)
val Bg2 = Color(0xFF151823)
val Panel = Color(0xFF1B1F2D)
val Line = Color(0xFF2A2F40)
val Muted = Color(0xFF8A92A8)
val Acc = Color(0xFF7C5CFF)
val Cyan = Color(0xFF21D4FD)
val Good = Color(0xFF1FA463)
val Bad = Color(0xFFE5484D)
val BrandGradient = Brush.horizontalGradient(listOf(Acc, Cyan))

@Composable
fun MediaFlowTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Acc, onPrimary = Color.White, secondary = Cyan, background = Bg, surface = Bg2,
            surfaceVariant = Panel, onSurface = Color(0xFFE8EBF4), onBackground = Color(0xFFE8EBF4), outline = Line, error = Bad,
        ),
        content = content,
    )
}
