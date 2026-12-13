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
    var kind by remember { mutableStateOf(prefs.getString("kind", if (prefs.getBoolean("audio", false)) "audio" else "video")!!) }
    var quality by remember { mutableStateOf(prefs.getString("quality", "1080")!!) }
    var vfmt by remember { mutableStateOf(prefs.getString("vfmt", "mp4")!!) }
    var fps by remember { mutableStateOf(prefs.getString("fps", "any")!!) }
    var afmt by remember { mutableStateOf(prefs.getString("afmt", "mp3")!!) }
    var aq by remember { mutableStateOf(prefs.getString("aq", "0")!!) }
    var langs by remember { mutableStateOf(prefs.getString("langs", "sq,en.*")!!) }
    var sfmt by remember { mutableStateOf(prefs.getString("sfmt", "srt")!!) }
    var playlist by remember { mutableStateOf(false) }
    var subs by remember { mutableStateOf(false) }
    val ready by MediaFlowApp.engineReady.collectAsState()
    LaunchedEffect(shared) { if (shared != null) { url = shared; consumed() } }
    fun save() = prefs.edit().putString("kind", kind).putString("quality", quality).putString("vfmt", vfmt).putString("fps", fps)
        .putString("afmt", afmt).putString("aq", aq).putString("langs", langs).putString("sfmt", sfmt).apply()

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
                Chips(listOf("video" to "🎬 Video", "audio" to "🎵 Music / audio", "thumb" to "🖼 Cover picture", "subs" to "💬 Subtitles only"), kind) { kind = it; save() }
                when (kind) {
                    "video" -> {
                        FieldLabel("Quality")
                        Chips(listOf("best" to "Best", "4320" to "8K", "2160" to "4K", "1440" to "1440p", "1080" to "1080p", "720" to "720p", "480" to "480p", "360" to "360p", "240" to "240p", "144" to "144p"), quality) { quality = it; save() }
                        FieldLabel("Format")
                        Chips(listOf("mp4" to "MP4", "mkv" to "MKV", "webm" to "WEBM", "mov" to "MOV", "avi" to "AVI", "flv" to "FLV"), vfmt) { vfmt = it; save() }
                        FieldLabel("Frame rate")
                        Chips(listOf("any" to "Best available", "60" to "60 fps if possible", "30" to "30 fps"), fps) { fps = it; save() }
                    }
                    "audio" -> {
                        FieldLabel("Format")
                        Chips(listOf("mp3" to "MP3", "m4a" to "M4A", "aac" to "AAC", "opus" to "OPUS", "vorbis" to "OGG", "flac" to "FLAC", "wav" to "WAV", "alac" to "ALAC", "best" to "Original"), afmt) { afmt = it; save() }
                        if (afmt in setOf("mp3", "m4a", "aac", "opus", "vorbis")) {
                            FieldLabel("Sound quality")
                            Chips(listOf("0" to "Best", "320K" to "320 kbps", "256K" to "256 kbps", "192K" to "192 kbps", "128K" to "128 kbps", "96K" to "96 kbps"), aq) { aq = it; save() }
                        }
                    }
                    "subs" -> {
                        FieldLabel("Subtitle format")
                        Chips(listOf("srt" to "SRT", "vtt" to "VTT", "ass" to "ASS", "lrc" to "LRC"), sfmt) { sfmt = it; save() }
                    }
                }
                if (kind == "subs" || (kind == "video" && subs)) {
                    FieldLabel("Subtitle languages")
                    Chips(listOf("sq,en.*" to "Albanian + English", "sq" to "Albanian", "en.*" to "English", "it" to "Italian", "de" to "German", "fr" to "French", "es" to "Spanish", "tr" to "Turkish", "all" to "All"), langs) { langs = it; save() }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = playlist, onCheckedChange = { playlist = it }); Spacer(Modifier.width(8.dp)); Text("Whole playlist / channel", fontSize = 13.sp)
                }
                if (kind == "video") Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = subs, onCheckedChange = { subs = it }); Spacer(Modifier.width(8.dp)); Text("Add subtitles to the video", fontSize = 13.sp)
                }
                Spacer(Modifier.height(12.dp))
                GradientButton(if (ready) "Download" else "Download (preparing…)", R.drawable.ic_download, enabled = url.startsWith("http")) {
                    focus.clearFocus()
                    Downloader.start(ctx, url.trim(), Downloader.Options(kind = kind, quality = quality, videoFormat = vfmt, fps = fps, audioFormat = afmt, audioQuality = aq, playlist = playlist, subtitles = subs, subLangs = langs, subFormat = sfmt))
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
