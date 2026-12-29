package com.mediaflow.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mediaflow.mobile.MainActivity
import com.mediaflow.mobile.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaFlowRoot(act: MainActivity) {
    MediaFlowTheme {
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var settings by remember { mutableStateOf(false) }
        val shared by act.sharedUrl
        val sharedFiles by act.sharedFiles
        val toTranscribe by act.transcribeUri
        LaunchedEffect(shared) { if (shared != null) { tab = 0; settings = false } }
        LaunchedEffect(sharedFiles) { if (sharedFiles.isNotEmpty()) { tab = 3; settings = false } }
        LaunchedEffect(toTranscribe) { if (toTranscribe != null) { tab = 2; settings = false } }
        LaunchedEffect(act.openPlayer.value) { if (act.openPlayer.value) { tab = 1; settings = false; act.openPlayer.value = false } }
        if (com.mediaflow.mobile.PlayerHolder.fullscreen && com.mediaflow.mobile.PlayerHolder.current != null) {
            PlayerFull(act.inPip.value) { u -> act.transcribeUri.value = u }
            return@MediaFlowTheme
        }
        Scaffold(
            containerColor = Bg,
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(BrandGradient), contentAlignment = Alignment.Center) {
                                Icon(painterResource(R.drawable.ic_play), null, tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("MediaFlow", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(if (settings) "Settings" else listOf("Downloader", "Player", "Transcribe", "Converter")[tab], fontSize = 12.sp, color = Muted)
                            }
                        }
                    },
                    actions = {
                        val dark = LocalPal.current.dark
                        IconButton(onClick = { ThemeMode.set(act, if (dark) "light" else "dark") }) { Icon(painterResource(if (dark) R.drawable.ic_sun else R.drawable.ic_moon), "Dark / light") }
                        IconButton(onClick = { settings = !settings }) { Icon(painterResource(if (settings) R.drawable.ic_close else R.drawable.ic_tune), "Settings") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg),
                )
            },
            bottomBar = {
                NavigationBar(containerColor = Bg2) {
                    listOf(Triple("Downloads", R.drawable.ic_download, 0), Triple("Player", R.drawable.ic_play, 1), Triple("Transcribe", R.drawable.ic_mic, 2), Triple("Converter", R.drawable.ic_convert, 3)).forEach { (label, icon, i) ->
                        NavigationBarItem(selected = tab == i && !settings, onClick = { tab = i; settings = false }, icon = { Icon(painterResource(icon), null) }, label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                            colors = NavigationBarItemDefaults.colors(indicatorColor = Acc.copy(alpha = .25f)))
                    }
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when {
                    settings -> SettingsScreen()
                    tab == 0 -> DownloadsScreen(shared) { act.sharedUrl.value = null }
                    tab == 1 -> PlayerLibrary { u -> act.transcribeUri.value = u }
                    tab == 2 -> TranscribeScreen(toTranscribe, { act.transcribeUri.value = null }) { settings = true }
                    else -> ConverterScreen(sharedFiles) { act.sharedFiles.value = emptyList() }
                }
            }
        }
    }
}
