package com.mediaflow.mobile.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mediaflow.mobile.Downloader
import com.mediaflow.mobile.Jobs
import com.mediaflow.mobile.MediaFlowApp
import com.mediaflow.mobile.R

@Composable
fun DownloadsScreen(shared: String?, consumed: () -> Unit) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    val prefs = remember { ctx.getSharedPreferences("dl", Context.MODE_PRIVATE) }
    var url by rememberSaveable { mutableStateOf("") }
    var audio by remember { mutableStateOf(prefs.getBoolean("audio", false)) }
    var quality by remember { mutableStateOf(prefs.getString("quality", "1080")!!) }
    var afmt by remember { mutableStateOf(prefs.getString("afmt", "mp3")!!) }
    var playlist by remember { mutableStateOf(false) }
    var subs by remember { mutableStateOf(false) }
    val ready by MediaFlowApp.engineReady.collectAsState()
    LaunchedEffect(shared) { if (shared != null) { url = shared; consumed() } }
    fun save() = prefs.edit().putBoolean("audio", audio).putString("quality", quality).putString("afmt", afmt).apply()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            MfCard {
                Text("Paste a link", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("YouTube, TikTok, Instagram, Facebook, X, Vimeo and 1000+ sites. Tip: in any app press Share → MediaFlow.", color = Muted, fontSize = 12.sp)
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = url, onValueChange = { url = it }, singleLine = true, placeholder = { Text("https://…") },
                        modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    FilledTonalIconButton(onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.let { t -> Regex("https?://\\S+").find(t)?.let { url = it.value } ?: run { url = t.trim() } }
                    }, modifier = Modifier.size(52.dp)) { Icon(painterResource(R.drawable.ic_paste), "Paste") }
                }
                FieldLabel("What to download")
                Chips(listOf("video" to "🎬 Video", "audio" to "🎵 Music / audio"), if (audio) "audio" else "video") { audio = it == "audio"; save() }
                if (!audio) {
                    FieldLabel("Quality")
                    Chips(listOf("best" to "Best", "2160" to "4K", "1080" to "1080p", "720" to "720p", "480" to "480p", "360" to "360p"), quality) { quality = it; save() }
                } else {
                    FieldLabel("Format")
                    Chips(listOf("mp3" to "MP3", "m4a" to "M4A", "opus" to "OPUS", "best" to "Original"), afmt) { afmt = it; save() }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = playlist, onCheckedChange = { playlist = it }); Spacer(Modifier.width(8.dp)); Text("Whole playlist / channel", fontSize = 13.sp)
                }
                if (!audio) Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = subs, onCheckedChange = { subs = it }); Spacer(Modifier.width(8.dp)); Text("Subtitles (Albanian / English) inside the video", fontSize = 13.sp)
                }
                Spacer(Modifier.height(12.dp))
                GradientButton(if (ready) "Download" else "Download (preparing…)", R.drawable.ic_download, enabled = url.startsWith("http")) {
                    focus.clearFocus()
                    Downloader.start(ctx, url.trim(), Downloader.Options(audioOnly = audio, quality = quality, audioFormat = afmt, playlist = playlist, subtitles = subs))
                    url = ""
                }
                Spacer(Modifier.height(6.dp))
                Text("Files are saved in Download/MediaFlow.", color = Muted, fontSize = 11.sp)
            }
        }
        if (Jobs.downloads.isNotEmpty()) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Downloads", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { Jobs.downloads.removeAll { it.state != com.mediaflow.mobile.Job.State.RUNNING } }) { Text("Clear finished", color = Muted) }
            }
        }
        items(Jobs.downloads, key = { it.id }) { j ->
            JobCard(j, onCancel = { Downloader.cancel(j) }, onRemove = { Jobs.downloads.remove(j) })
        }
    }
}
