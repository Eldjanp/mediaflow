package com.mediaflow.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mediaflow.mobile.MediaFlowApp
import com.mediaflow.mobile.Downloader
import com.mediaflow.mobile.LoginActivity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.mediaflow.mobile.R
import com.mediaflow.mobile.Storage
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ready by MediaFlowApp.engineReady.collectAsState()
    val err by MediaFlowApp.engineError.collectAsState()
    val ver by MediaFlowApp.ytdlpVersion.collectAsState()
    var updating by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    val appVer = remember { try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "" } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MfCard {
            Text("Appearance", fontWeight = FontWeight.Bold)
            Text("Dark or light look for the app.", color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Chips(listOf("system" to "📱 Like the phone", "dark" to "🌙 Dark", "light" to "☀️ Light"), ThemeMode.mode.value) { ThemeMode.set(ctx, it) }
        }
        MfCard {
            Text("Downloader engine", fontWeight = FontWeight.Bold)
            Text(when { err != null -> "Error: $err"; ready -> "Ready · yt-dlp $ver"; else -> "Preparing (first start, takes a few seconds)…" }, color = if (err != null) Bad else Muted, fontSize = 13.sp)
            Spacer(Modifier.height(10.dp))
            Text("Sites change often. If downloads from a site stop working, update the downloader.", color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            GradientButton(if (updating) "Updating…" else "Update the downloader", R.drawable.ic_download, enabled = ready && !updating) {
                updating = true; msg = ""
                scope.launch {
                    msg = withContext(Dispatchers.IO) {
                        try {
                            when (YoutubeDL.updateYoutubeDL(ctx.applicationContext, YoutubeDL.UpdateChannel.STABLE)) {
                                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "Already up to date."
                                else -> "Updated ✓"
                            }
                        } catch (e: Exception) { "Update failed: ${e.message}" }
                    }
                    MediaFlowApp.ytdlpVersion.value = YoutubeDL.versionName(ctx.applicationContext) ?: ver
                    updating = false
                }
            }
            if (msg.isNotEmpty()) Text(msg, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        }
        MfCard {
            var signed by remember { mutableStateOf(Downloader.cookieFile(ctx).length() > 0) }
            val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { signed = Downloader.cookieFile(ctx).length() > 0 }
            Text("YouTube account", fontWeight = FontWeight.Bold)
            Text(
                if (signed) "Signed in ✓ Downloads use your login, so YouTube does not ask “confirm you're not a bot”."
                else "If YouTube says “confirm you're not a bot” or “sign in”, sign in here once. Your login stays only on this phone.",
                color = if (signed) Good else Muted, fontSize = 13.sp,
            )
            Spacer(Modifier.height(10.dp))
            GradientButton(if (signed) "Sign in again" else "Sign in to YouTube", R.drawable.ic_play) { login.launch(Intent(ctx, LoginActivity::class.java)) }
            if (signed) OutlinedButton(onClick = { LoginActivity.signOut(ctx); signed = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Sign out") }
        }
        MfCard {
            Text("Your files", fontWeight = FontWeight.Bold)
            Text("Everything is saved in the phone's Download/MediaFlow folder.", color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = { Storage.openFolder(ctx) }, modifier = Modifier.fillMaxWidth()) { Text("Open the folder") }
        }
        MfCard {
            Text("About", fontWeight = FontWeight.Bold)
            Text("MediaFlow for Android $appVer — Downloader and Converter.\nDownload only content you have the right to use.", color = Muted, fontSize = 13.sp)
        }
    }
}
