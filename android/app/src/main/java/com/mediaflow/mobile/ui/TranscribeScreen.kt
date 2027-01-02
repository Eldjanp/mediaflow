package com.mediaflow.mobile.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mediaflow.mobile.R
import com.mediaflow.mobile.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val LANG_CHIPS = Cloud.LANGS.map { it.first to it.second }

@Composable
fun TranscribeScreen(incoming: Uri?, consumed: () -> Unit, openSettings: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Transcriber.loadAll(ctx) } }
    var editing by remember { mutableStateOf<TProject?>(null) }
    editing?.let { p -> Editor(p) { editing = null }; return }

    var file by remember { mutableStateOf<Uri?>(null) }
    LaunchedEffect(incoming) { if (incoming != null) { file = incoming; consumed() } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) file = it }
    var lang by rememberSaveable { mutableStateOf(AiPrefs.get(ctx, "lang", "auto")) }
    var target by rememberSaveable { mutableStateOf(AiPrefs.get(ctx, "target", "sq")) }
    var speakers by rememberSaveable { mutableStateOf(AiPrefs.get(ctx, "speakers", "auto")) }
    var style by remember {
        // from this version on the default is "play in MediaFlow" (no slow burning)
        if (AiPrefs.get(ctx, "styleV", "") != "3") { AiPrefs.set(ctx, "styleV", "3"); AiPrefs.set(ctx, "style", runCatching { org.json.JSONObject(AiPrefs.get(ctx, "style", "{}")).put("output", "soft").toString() }.getOrDefault("{}")) }
        mutableStateOf(SubStyle.from(runCatching { org.json.JSONObject(AiPrefs.get(ctx, "style", "{}")) }.getOrNull()))
    }
    var key by remember { mutableStateOf(AiPrefs.groqKey(ctx)) }
    var advanced by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            MfCard {
                Text("Transcribe & translate", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Speech to subtitles (Groq Whisper), speakers, translation (Google Translate), subtitles inside the video. Long videos are cut into parts automatically.", color = Muted, fontSize = 13.sp)
                if (key.isEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    GroqKeyBox { key = it }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { pick.launch(arrayOf("video/*", "audio/*")) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                        Icon(painterResource(R.drawable.ic_video), null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                        Text(file?.let { Storage.displayName(ctx, it) } ?: "Choose a video or audio", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (file != null) {
                        Spacer(Modifier.width(8.dp))
                        IconButton(onClick = { file = null }, modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Panel)) {
                            Icon(painterResource(R.drawable.ic_delete), "Remove the video", tint = Bad, modifier = Modifier.size(20.dp))
                        }
                    }
                }
                FieldLabel("Language spoken in the video")
                Chips(listOf("auto" to "🔎 Find it") + LANG_CHIPS, lang) { lang = it }
                FieldLabel("Translate the subtitles to (Google Translate)")
                Chips(listOf("" to "No translation") + LANG_CHIPS, target) { target = it }
                if (target.isNotEmpty()) TranslatorChoice()
                FieldLabel("Speakers (who talks)")
                Chips(listOf("off" to "Off", "auto" to "Find them", "2" to "2", "3" to "3", "4" to "4", "5" to "5", "6" to "6"), speakers) { speakers = it }
                FieldLabel("Result")
                Chips(listOf("soft" to "Subtitles attached to the video (recommended)", "srt" to "Only subtitle files", "burn" to "Burned into the picture (slow)"), style.output) { style = style.copy(output = it) }
                Text(when (style.output) {
                    "srt" -> "The video is not changed. Only SRT files are saved; play them with the video in the Player."
                    "soft" -> "A copy of the video with the subtitles inside as tracks (translation + original). Fast – the video is not encoded again – and the subtitles stay in time when you skip. Works in MediaFlow, VLC, MX Player and others."
                    else -> "The words are drawn into the picture. Slow on phones: the whole video is encoded again."
                }, color = Muted, fontSize = 12.sp)
                TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide the look of the subtitles ▲" else "The look of the subtitles ▼") }
                if (advanced) StylePanel(style, target.isNotEmpty(), speakers != "off") { style = it }
                Spacer(Modifier.height(10.dp))
                GradientButton("Start", R.drawable.ic_mic, enabled = file != null && key.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                    AiPrefs.set(ctx, "lang", lang); AiPrefs.set(ctx, "target", target); AiPrefs.set(ctx, "speakers", speakers); AiPrefs.set(ctx, "style", style.toJson().toString())
                    Transcriber.start(ctx, file!!, Transcriber.Options(lang, target, speakers, style))
                    file = null
                }
                if (key.isEmpty()) Text("Add the Groq key above to start.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
        if (Transcriber.projects.isNotEmpty()) item { Text("Your transcriptions", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 4.dp)) }
        itemsIndexed(Transcriber.projects, key = { _, p -> p.id }) { _, p -> ProjectCard(p, onEdit = { editing = p }) }
    }
}

@Composable
fun GroqKeyBox(onSaved: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var k by remember { mutableStateOf(AiPrefs.groqKey(ctx)) }
    var msg by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel).padding(12.dp)) {
        Text("Groq API key (free)", fontWeight = FontWeight.SemiBold)
        Text("1. Open console.groq.com/keys and sign in (Google works).\n2. Press “Create API Key”, copy it.\n3. Paste it here and press Save.", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.groq.com/keys"))) }) { Text("Open console.groq.com/keys") }
        OutlinedTextField(k, { k = it.trim(); msg = null }, singleLine = true, placeholder = { Text("gsk_…") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                msg = "Checking…"
                scope.launch {
                    val r = withContext(Dispatchers.IO) { try { Cloud.testGroq(k) } catch (e: Exception) { "No internet: ${e.message}" } }
                    if (r == "ok") { AiPrefs.setGroqKey(ctx, k); msg = "Saved ✓ The key works."; onSaved(k) } else msg = r
                }
            }, enabled = k.length > 10) { Text("Save") }
            msg?.let { Text(it, color = if (it.startsWith("Saved")) Good else Muted, fontSize = 12.sp) }
        }
    }
}

@Composable
fun TranslatorChoice() {
    val ctx = LocalContext.current
    var eng by remember { mutableStateOf(AiPrefs.get(ctx, "trEngine", "ai")) }
    FieldLabel("Translate with")
    Chips(listOf("ai" to "AI on Groq (best)", "google" to "Google Translate"), eng) { eng = it; AiPrefs.set(ctx, "trEngine", it) }
    Text(if (eng == "ai") "Uses the same Groq key. Understands the whole conversation, so the translation reads naturally." else "Whole sentences are translated together, then shared out over the lines.", color = Muted, fontSize = 12.sp)
}

@Composable
private fun StylePanel(s: SubStyle, translated: Boolean, speakers: Boolean, set: (SubStyle) -> Unit) {
    if (translated) {
        FieldLabel("Show")
        Chips(listOf("translation" to "Translation", "both" to "Translation + original", "original" to "Original only"), s.show) { set(s.copy(show = it)) }
    }
    FieldLabel("Text size")
    Chips(listOf("s" to "Small", "m" to "Normal", "l" to "Big", "xl" to "Very big"), s.size) { set(s.copy(size = it)) }
    FieldLabel("Colour")
    Chips(listOf("white" to "White", "yellow" to "Yellow", "cyan" to "Blue"), s.color) { set(s.copy(color = it)) }
    FieldLabel("Background")
    Chips(listOf("outline" to "Black outline", "box" to "Dark box", "none" to "Shadow"), s.bg) { set(s.copy(bg = it)) }
    FieldLabel("Position")
    Chips(listOf("bottom" to "Bottom", "top" to "Top"), s.pos) { set(s.copy(pos = it)) }
    if (speakers) {
        Row(verticalAlignment = Alignment.CenterVertically) { Switch(s.colors, { set(s.copy(colors = it)) }); Spacer(Modifier.width(8.dp)); Text("A colour for each speaker", fontSize = 13.sp) }
        Row(verticalAlignment = Alignment.CenterVertically) { Switch(s.names, { set(s.copy(names = it)) }); Spacer(Modifier.width(8.dp)); Text("Write the speaker's name", fontSize = 13.sp) }
    }
    if (s.output == "burn") {
        FieldLabel("Video size (smaller = faster)")
        Chips(listOf("orig" to "Same as the video", "1080" to "1080p", "720" to "720p (fastest)"), s.res) { set(s.copy(res = it)) }
    }
}

@Composable
private fun ProjectCard(p: TProject, onEdit: () -> Unit) {
    val ctx = LocalContext.current
    val job = Transcriber.running.value[p.id] ?: Jobs.transcriptions.firstOrNull { it.id == p.id }
    var confirmDel by remember { mutableStateOf(false) }
    MfCard {
        Row(verticalAlignment = Alignment.Top) {
            Icon(painterResource(R.drawable.ic_mic), null, tint = Acc, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(p.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val info = listOfNotNull(
                    if (p.cues.isNotEmpty()) "${p.cues.size} lines" else null,
                    if (p.duration > 0) fmtTime((p.duration * 1000).toLong()) else null,
                    p.detected.ifEmpty { null }?.let { d -> (Cloud.LANGS.firstOrNull { it.first == d }?.second ?: d) + (if (p.hasTranslation()) " → " + (Cloud.LANGS.firstOrNull { it.first == p.target }?.second ?: p.target) else "") },
                    if (p.names.size > 1) "${p.names.size} speakers" else null,
                ).joinToString(" · ")
                if (info.isNotEmpty()) Text(info, color = Muted, fontSize = 12.sp)
            }
            IconButton(onClick = { if (job?.state == Job.State.RUNNING) Transcriber.cancel(p) else confirmDel = true }, modifier = Modifier.size(32.dp)) {
                Icon(painterResource(if (job?.state == Job.State.RUNNING) R.drawable.ic_close else R.drawable.ic_delete), null, tint = Muted, modifier = Modifier.size(18.dp))
            }
        }
        if (job != null && job.state != Job.State.DONE) {
            Spacer(Modifier.height(6.dp))
            Text(job.error ?: job.status, color = when (job.state) { Job.State.FAILED -> Bad; else -> Muted }, fontSize = 12.sp, maxLines = 5)
            if (job.state == Job.State.RUNNING) {
                Spacer(Modifier.height(6.dp))
                if (job.progress >= 0) LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = Acc, trackColor = Panel)
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = Acc, trackColor = Panel)
            }
        }
        if (job?.state == Job.State.DONE) Text(job.status, color = Good, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        if (p.timing.isNotEmpty() && job?.state != Job.State.RUNNING) Text("⏱ " + p.timing, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
        if (job?.state != Job.State.RUNNING) {
            Spacer(Modifier.height(10.dp))
            if (p.ready && p.source != null) {
                GradientButton("Play with subtitles", R.drawable.ic_play, modifier = Modifier.fillMaxWidth()) { p.playItem()?.let { PlayerHolder.open(ctx, listOf(it)) } }
                Spacer(Modifier.height(8.dp))
            }
            Row(Modifier.horizontalScrollSafe(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                p.videoUri?.let { v -> SmallAction("Video with subtitles", R.drawable.ic_video) { PlayerHolder.open(ctx, listOf(PItem(Uri.parse(v), p.title + " (subtitles)"))) } }
                if (p.ready) SmallAction("Edit text", R.drawable.ic_edit) { onEdit() }
                if (p.ready && p.style.output != "srt") SmallAction("Make video again", R.drawable.ic_convert) { Transcriber.rerender(ctx, p) }
                if (p.source != null) SmallAction("Transcribe again", R.drawable.ic_mic) { Transcriber.redo(ctx, p, Transcriber.Options(p.lang, p.target, p.speakersMode, p.style)) }
                if (!p.ready && job?.state == Job.State.FAILED && p.source != null) SmallAction("Folder", R.drawable.ic_folder) { Storage.openFolder(ctx) }
                if (p.videoUri != null || p.ready) SmallAction("Files", R.drawable.ic_folder) { Storage.openFolder(ctx) }
            }
        }
    }
    if (confirmDel) AlertDialog(onDismissRequest = { confirmDel = false }, title = { Text("Delete this transcription?") },
        text = { Text("The copy of the video and the text inside MediaFlow are deleted. Files already saved in Download/MediaFlow stay.") },
        confirmButton = { TextButton(onClick = { Transcriber.delete(p); confirmDel = false }) { Text("Delete", color = Bad) } },
        dismissButton = { TextButton(onClick = { confirmDel = false }) { Text("Cancel") } })
}

@Composable
private fun Editor(p: TProject, close: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var style by remember { mutableStateOf(p.style) }
    var showStyle by remember { mutableStateOf(false) }
    var newTarget by remember { mutableStateOf(p.target) }
    var filter by remember { mutableStateOf("") }
    var version by remember { mutableIntStateOf(0) }
    fun save() { p.style = style; scope.launch(Dispatchers.IO) { p.save() } }
    BackHandler { save(); close() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { save(); close() }) { Icon(painterResource(R.drawable.ic_back), "Back") }
            Text(p.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            TextButton(onClick = { save(); p.playItem()?.let { PlayerHolder.open(ctx, listOf(it)) } }) { Text("▶ Play") }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(14.dp, 4.dp, 14.dp, 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                MfCard {
                    if (p.names.isNotEmpty()) {
                        Text("Speakers", fontWeight = FontWeight.SemiBold)
                        Text("Write their names. Tap the coloured name on a line to change who says it.", color = Muted, fontSize = 12.sp)
                        p.names.forEachIndexed { i, n ->
                            OutlinedTextField(n, { p.names[i] = it }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                leadingIcon = { Box(Modifier.size(14.dp).clip(RoundedCornerShape(50)).background(Color(Transcriber.SPEAKER_COLORS[i % 6]))) })
                        }
                        TextButton(onClick = { p.names += "Speaker ${p.names.size + 1}" }) { Text("+ Add a speaker") }
                    }
                    FieldLabel("Translation")
                    Chips(listOf("" to "None") + LANG_CHIPS, newTarget) { newTarget = it }
                    if (newTarget.isNotEmpty()) TranslatorChoice()
                    if (newTarget.isNotEmpty() || newTarget != p.target) TextButton(onClick = { save(); Transcriber.retranslate(ctx, p, newTarget); close() }) { Text("Translate again and make the video") }
                    TextButton(onClick = { showStyle = !showStyle }) { Text(if (showStyle) "Hide the look and result ▲" else "The look and the result ▼") }
                    if (showStyle) {
                        FieldLabel("Result")
                        Chips(listOf("soft" to "Attached to the video", "srt" to "Only files", "burn" to "Burned (slow)"), style.output) { style = style.copy(output = it) }
                        StylePanel(style, p.hasTranslation(), p.names.size > 1) { style = it }
                    }
                    Spacer(Modifier.height(8.dp))
                    GradientButton(if (style.output == "srt") "Save (subtitle files too)" else "Save and make the video again", R.drawable.ic_convert, modifier = Modifier.fillMaxWidth()) { save(); Transcriber.rerender(ctx, p); close() }
                    OutlinedTextField(filter, { filter = it }, singleLine = true, placeholder = { Text("Find a word…") }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
                }
            }
            val list = p.cues.withIndex().filter { filter.isBlank() || it.value.text.contains(filter, true) || (it.value.translation ?: "").contains(filter, true) }
            itemsIndexed(list, key = { _, iv -> "${iv.index}-$version" }) { _, iv ->
                val i = iv.index; val c = iv.value
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Bg2).padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${fmtTime((c.start * 1000).toLong())} → ${fmtTime((c.end * 1000).toLong())}", color = Muted, fontSize = 11.sp,
                            modifier = Modifier.clickable { save(); p.playItem()?.let { PlayerHolder.open(ctx, listOf(it)); PlayerHolder.player(ctx).seekTo((c.start * 1000).toLong()) } })
                        Spacer(Modifier.weight(1f))
                        if (p.names.isNotEmpty()) {
                            val sp = c.speaker.coerceAtLeast(0)
                            Text(p.names.getOrElse(sp) { "?" }, color = Color(Transcriber.SPEAKER_COLORS[sp % 6]).let { if (sp == 0) Txt else it }, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Panel).clickable { p.cues[i] = c.copy(speaker = (sp + 1) % p.names.size) }.padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                        IconButton(onClick = { p.cues.removeAt(i); version++ }, modifier = Modifier.size(28.dp)) { Icon(painterResource(R.drawable.ic_delete), "Delete line", tint = Muted, modifier = Modifier.size(16.dp)) }
                    }
                    var t by remember(i, version) { mutableStateOf(c.text) }
                    OutlinedTextField(t, { t = it; p.cues[i] = p.cues[i].copy(text = it) }, textStyle = LocalTextStyle.current.copy(fontSize = 14.sp), modifier = Modifier.fillMaxWidth())
                    if (c.translation != null) {
                        var tr by remember(i, version) { mutableStateOf(c.translation ?: "") }
                        OutlinedTextField(tr, { tr = it; p.cues[i] = p.cues[i].copy(translation = it) }, textStyle = LocalTextStyle.current.copy(fontSize = 14.sp, color = Acc), modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                }
            }
        }
    }
}
