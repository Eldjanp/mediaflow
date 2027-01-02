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

val DarkPalette = Palette(true, Color(0xFF0E1116), Color(0xFF161A21), Color(0xFF1E232C), Color(0xFF2B313C), Color(0xFF8B93A3), Color(0xFFECEFF4), Color(0xFFC4CAD6))
val LightPalette = Palette(false, Color(0xFFF4F6F9), Color(0xFFFFFFFF), Color(0xFFEEF1F5), Color(0xFFDDE2EA), Color(0xFF5F6878), Color(0xFF111827), Color(0xFF374151))

val LocalPal = staticCompositionLocalOf { DarkPalette }

val Bg: Color @Composable @ReadOnlyComposable get() = LocalPal.current.bg
val Bg2: Color @Composable @ReadOnlyComposable get() = LocalPal.current.bg2
val Panel: Color @Composable @ReadOnlyComposable get() = LocalPal.current.panel
val Line: Color @Composable @ReadOnlyComposable get() = LocalPal.current.line
val Muted: Color @Composable @ReadOnlyComposable get() = LocalPal.current.muted
val Txt: Color @Composable @ReadOnlyComposable get() = LocalPal.current.txt
val Txt2: Color @Composable @ReadOnlyComposable get() = LocalPal.current.txt2

// One calm, professional accent colour; everything else is neutral.
val Acc = Color(0xFF2F6FED)
val AccDark = Color(0xFF2558C7)
val Cyan = Color(0xFF3C82F6)
val AccLight = Color(0xFF7EA6FF)
/** Accent for text and icons on a light tint: brighter in dark mode so it stays readable. */
val AccText: Color @Composable @ReadOnlyComposable get() = if (LocalPal.current.dark) AccLight else Acc
val Good = Color(0xFF1E9E5A)
val Bad = Color(0xFFD64545)
val Pink = AccDark
val Orange = AccDark
val Green = Acc
val BrandGradient = Brush.linearGradient(listOf(Acc, AccDark))
val BrandGradientH = Brush.horizontalGradient(listOf(Acc, AccDark))

/** A part of the app. */
data class Module(val key: String, val title: String, val sub: String, val icon: Int, val a: Color, val b: Color) {
    val brush get() = Brush.linearGradient(listOf(a, b))
}
val MODULES = listOf(
    Module("home", "Home", "Everything in one place", com.mediaflow.mobile.R.drawable.ic_home, Acc, AccDark),
    Module("download", "Downloads", "Videos & music from links", com.mediaflow.mobile.R.drawable.ic_download, Acc, AccDark),
    Module("player", "Player", "Watch with subtitles", com.mediaflow.mobile.R.drawable.ic_play, Acc, AccDark),
    Module("transcribe", "Transcribe", "Speech → subtitles → translation", com.mediaflow.mobile.R.drawable.ic_mic, Acc, AccDark),
    Module("convert", "Converter", "29 tools for video, images, PDF", com.mediaflow.mobile.R.drawable.ic_convert, Acc, AccDark),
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
        primary = Acc, onPrimary = Color.White, secondary = AccDark, background = p.bg, surface = p.bg2,
        surfaceVariant = p.panel, onSurface = p.txt, onBackground = p.txt, onSurfaceVariant = p.txt2, outline = p.line, error = Bad,
        secondaryContainer = Color(0xFFDCE7FD), onSecondaryContainer = Color(0xFF14326E),
    )
    CompositionLocalProvider(LocalPal provides p) {
        // every text/icon without its own colour follows the look (white-ish in dark, black-ish in light)
        MaterialTheme(colorScheme = scheme) { CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides p.txt, content = content) }
    }
}
