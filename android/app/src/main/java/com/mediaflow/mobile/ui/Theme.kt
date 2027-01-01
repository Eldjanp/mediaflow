package com.mediaflow.mobile.ui

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/** Colours of one look (dark or light). */
data class Palette(
    val dark: Boolean,
    val bg: Color, val bg2: Color, val panel: Color, val line: Color,
    val muted: Color, val txt: Color, val txt2: Color,
)

val DarkPalette = Palette(true, Color(0xFF090B12), Color(0xFF12151F), Color(0xFF1A1E2C), Color(0xFF262B3D), Color(0xFF8C93AB), Color(0xFFF1F3FA), Color(0xFFC6CBDC))
val LightPalette = Palette(false, Color(0xFFF3F4FB), Color(0xFFFFFFFF), Color(0xFFEDEFF7), Color(0xFFDDE1EC), Color(0xFF5E6678), Color(0xFF12151F), Color(0xFF394052))

val LocalPal = staticCompositionLocalOf { DarkPalette }

val Bg: Color @Composable @ReadOnlyComposable get() = LocalPal.current.bg
val Bg2: Color @Composable @ReadOnlyComposable get() = LocalPal.current.bg2
val Panel: Color @Composable @ReadOnlyComposable get() = LocalPal.current.panel
val Line: Color @Composable @ReadOnlyComposable get() = LocalPal.current.line
val Muted: Color @Composable @ReadOnlyComposable get() = LocalPal.current.muted
val Txt: Color @Composable @ReadOnlyComposable get() = LocalPal.current.txt
val Txt2: Color @Composable @ReadOnlyComposable get() = LocalPal.current.txt2

val Acc = Color(0xFF7C5CFF)
val Cyan = Color(0xFF21D4FD)
val Good = Color(0xFF1FA463)
val Bad = Color(0xFFE5484D)
val Pink = Color(0xFFFF4FA3)
val Orange = Color(0xFFFF8A3D)
val Green = Color(0xFF22C58B)
val BrandGradient = Brush.linearGradient(listOf(Acc, Color(0xFFB04BFF), Pink))
val BrandGradientH = Brush.horizontalGradient(listOf(Acc, Color(0xFFB04BFF), Pink))

/** The colour of each part of the app. */
data class Module(val key: String, val title: String, val sub: String, val icon: Int, val a: Color, val b: Color) {
    val brush get() = Brush.linearGradient(listOf(a, b))
}
val MODULES = listOf(
    Module("home", "Home", "Everything in one place", com.mediaflow.mobile.R.drawable.ic_spark, Acc, Pink),
    Module("download", "Downloads", "Videos & music from links", com.mediaflow.mobile.R.drawable.ic_download, Color(0xFF2F80FF), Cyan),
    Module("player", "Player", "Watch with subtitles", com.mediaflow.mobile.R.drawable.ic_play, Acc, Color(0xFFB04BFF)),
    Module("transcribe", "Transcribe", "Speech → subtitles → translation", com.mediaflow.mobile.R.drawable.ic_mic, Pink, Orange),
    Module("convert", "Converter", "29 tools for video, images, PDF", com.mediaflow.mobile.R.drawable.ic_convert, Green, Color(0xFF1FB5C9)),
)

/** "system", "dark" or "light" – saved between starts. */
object ThemeMode {
    val mode = mutableStateOf("system")
    fun load(ctx: Context) { mode.value = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE).getString("theme", "system") ?: "system" }
    fun set(ctx: Context, m: String) { mode.value = m; ctx.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putString("theme", m).apply() }
}

@Composable
fun MediaFlowTheme(content: @Composable () -> Unit) {
    val dark = when (ThemeMode.mode.value) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val p = if (dark) DarkPalette else LightPalette
    val view = LocalView.current
    if (!view.isInEditMode) SideEffect {
        val w = (view.context as? Activity)?.window ?: return@SideEffect
        @Suppress("DEPRECATION")
        w.statusBarColor = p.bg.toArgb()
        @Suppress("DEPRECATION")
        w.navigationBarColor = p.bg2.toArgb()
        w.decorView.setBackgroundColor(p.bg.toArgb())
        WindowCompat.getInsetsController(w, view).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
    val scheme = if (dark) darkColorScheme(
        primary = Acc, onPrimary = Color.White, secondary = Cyan, background = p.bg, surface = p.bg2,
        surfaceVariant = p.panel, onSurface = p.txt, onBackground = p.txt, onSurfaceVariant = p.txt2, outline = p.line, error = Bad,
    ) else lightColorScheme(
        primary = Acc, onPrimary = Color.White, secondary = Color(0xFF0091B8), background = p.bg, surface = p.bg2,
        surfaceVariant = p.panel, onSurface = p.txt, onBackground = p.txt, onSurfaceVariant = p.txt2, outline = p.line, error = Bad,
        secondaryContainer = Color(0xFFE4DEFF), onSecondaryContainer = Color(0xFF2B1C7A),
    )
    CompositionLocalProvider(LocalPal provides p) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
