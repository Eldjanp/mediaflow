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
        LaunchedEffect(shared) { if (shared != null) { tab = 0; settings = false } }
        LaunchedEffect(sharedFiles) { if (sharedFiles.isNotEmpty()) { tab = 1; settings = false } }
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
                                Text(if (settings) "Settings" else if (tab == 0) "Downloader" else "Converter", fontSize = 12.sp, color = Muted)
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
                    NavigationBarItem(selected = tab == 0 && !settings, onClick = { tab = 0; settings = false }, icon = { Icon(painterResource(R.drawable.ic_download), null) }, label = { Text("Downloads") },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = Acc.copy(alpha = .25f)))
                    NavigationBarItem(selected = tab == 1 && !settings, onClick = { tab = 1; settings = false }, icon = { Icon(painterResource(R.drawable.ic_convert), null) }, label = { Text("Converter") },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = Acc.copy(alpha = .25f)))
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when {
                    settings -> SettingsScreen()
                    tab == 0 -> DownloadsScreen(shared) { act.sharedUrl.value = null }
                    else -> ConverterScreen(sharedFiles) { act.sharedFiles.value = emptyList() }
                }
            }
        }
    }
}
