package com.mediaflow.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mediaflow.mobile.Cloud
import com.mediaflow.mobile.PItem
import com.mediaflow.mobile.PlayerHolder
import com.mediaflow.mobile.R
import com.mediaflow.mobile.Storage
import com.mediaflow.mobile.Subs
import com.mediaflow.mobile.Transcriber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** All subtitles made by transcriptions: play, use with the current video, share. */
@Composable
fun SavedSubtitlesScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Transcriber.loadAll(ctx) } }
    val list = Transcriber.projects.filter { it.ready && it.cues.isNotEmpty() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Every transcription keeps its subtitles here. In the Player, the subtitles of a video are found by its name; you can also choose them from 💬 → “From my transcriptions”.",
                color = Muted, fontSize = 13.sp)
        }
        if (list.isEmpty()) item { Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { Text("No subtitles yet. Make them in Transcribe.", color = Muted) } }
        items(list, key = { it.id }) { p ->
            MfCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Acc.copy(alpha = .12f)), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_subtitles), null, tint = Acc, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val langs = listOfNotNull(Cloud.LANGS.firstOrNull { it.first == p.detected }?.second ?: p.detected.ifEmpty { null },
                            if (p.hasTranslation()) Cloud.LANGS.firstOrNull { it.first == p.target }?.second ?: p.target else null).joinToString(" + ")
                        Text("${p.cues.size} lines · $langs", color = Muted, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.horizontalScrollSafe(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (p.source != null) SmallAction("Play", R.drawable.ic_play) { p.playItem()?.let { PlayerHolder.open(ctx, listOf(it)) } }
                    val cur = PlayerHolder.current
                    if (cur != null && !cur.isAudio) SmallAction("Use with “${cur.title.take(14)}”", R.drawable.ic_subtitles) {
                        p.playItem()?.let { pi -> pi.subs?.let { f -> PlayerHolder.useSubs(f, pi.alts.firstOrNull()?.first ?: p.title); PlayerHolder.fullscreen = true } }
                    }
                    SmallAction("Share SRT", R.drawable.ic_share) {
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                val mode = if (p.hasTranslation()) "translation" else "original"
                                val tag = if (p.hasTranslation()) p.target else p.detected.ifEmpty { "orig" }
                                val f = File(ctx.cacheDir, "${p.title.replace(Regex("[\\\\/:*?\"<>|]"), " ")}.$tag.srt").apply { writeText(Subs.toSrt(p.cues, mode, p.names, p.style.names)) }
                                Storage.publish(ctx, f, f.name) to f.name
                            }
                            Storage.share(ctx, r.first, r.second)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HelpScreen() {
    val items = listOf(
        "Download" to "Copy a link (YouTube, Facebook, TikTok, Instagram…), open MediaFlow and press Paste on Home, or share the link to MediaFlow. Choose video or music, quality and format. Files go to Download/MediaFlow.",
        "YouTube says “not a bot”" to "Menu → Sign in to YouTube, log in once, press Done, then download again.",
        "Subtitles for a video" to "Transcribe → choose the video → its language → translate to → Start. With “Subtitles attached to the video” you get a copy of the video with the subtitles inside (translation + original). Open it in the Player: the subtitles stay in time when you skip.",
        "Groq key" to "Transcription uses Groq (free). Settings → Transcription → open console.groq.com/keys, create a key, paste it, Save. The same key is used for the AI translation.",
        "Subtitles in the Player" to "💬 in the player: turn subtitles on/off, choose the language, load an SRT file, change size, colour and timing. “Open a video + its subtitle file” in the Player opens both at once.",
        "Fix wrong words" to "Transcribe → Edit text: correct any line, tap the time to hear it, then Save.",
        "Fingerprint" to "Menu → Users & admin → turn on “Log in with my fingerprint”.",
        "Users" to "Menu → Users & admin (admin only): add users, change passwords, make someone admin, delete users.",
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(items) { (t, d) ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Bg2).border(1.dp, Line, RoundedCornerShape(18.dp)).padding(16.dp)) {
                Text(t, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Spacer(Modifier.height(4.dp))
                Text(d, color = Txt2, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }
}
