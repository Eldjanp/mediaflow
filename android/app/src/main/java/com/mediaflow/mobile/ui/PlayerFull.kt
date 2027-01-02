package com.mediaflow.mobile.ui

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.view.LayoutInflater
import android.view.TextureView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.mediaflow.mobile.PlayerHolder
import com.mediaflow.mobile.R
import com.mediaflow.mobile.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

private val RESIZE = listOf(
    AspectRatioFrameLayout.RESIZE_MODE_FIT to "Fit", AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "Fill (crop)",
    AspectRatioFrameLayout.RESIZE_MODE_FILL to "Stretch",
)

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerFull(inPip: Boolean, onTranscribe: (android.net.Uri) -> Unit) {
    val ctx = LocalContext.current
    val act = ctx as Activity
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val p = remember { PlayerHolder.player(ctx) }
    val cur = PlayerHolder.current ?: return
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var buffered by remember { mutableLongStateOf(0L) }
    var controls by remember { mutableStateOf(true) }
    var lastTouch by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var locked by remember { mutableStateOf(false) }
    var resize by remember { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    var gestureText by remember { mutableStateOf<String?>(null) }
    var pv by remember { mutableStateOf<PlayerView?>(null) }
    val audio = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val prefs = remember { ctx.getSharedPreferences("player", Context.MODE_PRIVATE) }
    var orientation by remember { mutableStateOf(prefs.getString("orient", "auto")!!) }

    fun touch() { controls = true; lastTouch = System.currentTimeMillis() }
    fun close() {
        PlayerHolder.fullscreen = false
        if (!cur.isAudio && !prefs.getBoolean("bgVideo", false)) p.pause()
    }

    // full screen, no system bars
    DisposableEffect(Unit) {
        val wic = WindowCompat.getInsetsController(act.window, view)
        wic.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        wic.hide(WindowInsetsCompat.Type.systemBars())
        act.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            wic.show(WindowInsetsCompat.Type.systemBars())
            act.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            act.window.attributes = act.window.attributes.apply { screenBrightness = -1f }
        }
    }
    // turn the phone the way the video is
    LaunchedEffect(PlayerHolder.videoSize, orientation) {
        val (w, h) = PlayerHolder.videoSize
        act.requestedOrientation = when (orientation) {
            "land" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            "port" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> if (w > 0 && h > 0) (if (w > h) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT) else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            pos = p.currentPosition; dur = p.duration.coerceAtLeast(0); buffered = p.bufferedPosition
            if (controls && p.isPlaying && sheet == null && System.currentTimeMillis() - lastTouch > 3500) controls = false
            delay(100)
        }
    }
    BackHandler(enabled = !inPip) { if (sheet != null) sheet = null else if (locked) { locked = false; touch() } else close() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { c ->
                (LayoutInflater.from(c).inflate(R.layout.mf_player_view, null) as PlayerView).also { v ->
                    v.player = p
                    v.subtitleView?.setStyle(CaptionStyleCompat(android.graphics.Color.WHITE, 0, 0, CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, null))
                    pv = v
                }
            },
            update = { v -> v.resizeMode = RESIZE[resize].first; v.subtitleView?.setFractionalTextSize(0.0533f * PlayerHolder.subSize) },
            modifier = Modifier.fillMaxSize(),
        )
        if (inPip) { PipSubs(pos); return@Box }
        // gestures: tap, double tap ±10 s, swipe = seek / brightness / volume
        Box(Modifier.fillMaxSize()
            .pointerInput(locked) {
                detectTapGestures(
                    onTap = { if (controls) controls = false else touch() },
                    onDoubleTap = { o ->
                        if (locked) return@detectTapGestures
                        val w = size.width
                        when {
                            o.x < w * 0.35f -> { p.seekTo((p.currentPosition - 10_000).coerceAtLeast(0)); gestureText = "−10 s" }
                            o.x > w * 0.65f -> { p.seekTo(p.currentPosition + 10_000); gestureText = "+10 s" }
                            else -> if (p.isPlaying) p.pause() else p.play()
                        }
                        scope.launch { delay(700); gestureText = null }
                    },
                )
            }
            .pointerInput(locked) {
                if (locked) return@pointerInput
                var mode = 0 // 1 seek, 2 brightness, 3 volume
                var startX = 0f; var startPos = 0L; var acc = Offset.Zero; var startVal = 0f
                detectDragGestures(
                    onDragStart = { o -> mode = 0; acc = Offset.Zero; startX = o.x; startPos = p.currentPosition },
                    onDragEnd = { if (mode == 1) seeking?.let { p.seekTo(it.toLong()) }; seeking = null; mode = 0; scope.launch { delay(500); gestureText = null } },
                    onDragCancel = { seeking = null; mode = 0; gestureText = null },
                ) { change, d ->
                    change.consume()
                    acc += d
                    if (mode == 0 && (abs(acc.x) > 30 || abs(acc.y) > 30)) {
                        mode = if (abs(acc.x) > abs(acc.y)) 1 else if (startX < size.width / 2) 2 else 3
                        startVal = if (mode == 2) act.window.attributes.screenBrightness.let { if (it < 0) 0.5f else it } else audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                    }
                    when (mode) {
                        1 -> {
                            val t = (startPos + acc.x / size.width * 90_000).toLong().coerceIn(0, dur.coerceAtLeast(1))
                            seeking = t.toFloat()
                            val diff = (t - startPos) / 1000
                            gestureText = "${if (diff >= 0) "+" else "−"}${abs(diff)} s  ·  ${fmtTime(t)}"
                        }
                        2 -> {
                            val b = (startVal - acc.y / size.height * 1.4f).coerceIn(0.01f, 1f)
                            act.window.attributes = act.window.attributes.apply { screenBrightness = b }
                            gestureText = "☀ ${(b * 100).toInt()}%"
                        }
                        3 -> {
                            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                            val v = (startVal - acc.y / size.height * max * 1.4f).toInt().coerceIn(0, max)
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                            gestureText = "🔊 ${v * 100 / max.coerceAtLeast(1)}%"
                        }
                    }
                }
            })
        gestureText?.let { t ->
            Text(t, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center).background(Color(0x99000000), RoundedCornerShape(12.dp)).padding(horizontal = 18.dp, vertical = 10.dp))
        }
        PlayerHolder.error?.let { e ->
            Text(e, color = Color.White, modifier = Modifier.align(Alignment.Center).padding(30.dp).background(Color(0xCC3A0F12), RoundedCornerShape(12.dp)).padding(16.dp))
        }
        // controls
        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            if (locked) {
                Box(Modifier.fillMaxSize()) {
                    IconButton(onClick = { locked = false; touch() }, modifier = Modifier.align(Alignment.CenterStart).padding(16.dp).background(Color(0x88000000), RoundedCornerShape(50))) {
                        Icon(painterResource(R.drawable.ic_lock), "Unlock", tint = Color.White)
                    }
                }
                return@AnimatedVisibility
            }
            Box(Modifier.fillMaxSize().background(Color(0x55000000))) {
                // top
                Row(Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(horizontal = 6.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { close() }) { Icon(painterResource(R.drawable.ic_back), "Back", tint = Color.White) }
                    Text(cur.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TopBtn(R.drawable.ic_subtitles, "Subtitles") { sheet = "subs"; touch() }
                    TopBtn(R.drawable.ic_music, "Sound") { sheet = "audio"; touch() }
                    TopBtn(R.drawable.ic_speed, "Speed") { sheet = "speed"; touch() }
                    TopBtn(R.drawable.ic_more, "More") { sheet = "more"; touch() }
                }
                // centre
                Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    CBtn(R.drawable.ic_prev, 30) { p.seekToPrevious(); touch() }
                    CBtn(R.drawable.ic_rew10, 34) { p.seekBack(); touch() }
                    Box(Modifier.size(68.dp).clip(RoundedCornerShape(50)).background(BrandGradient).clickable { if (p.isPlaying) p.pause() else { if (p.playbackState == Player.STATE_ENDED) p.seekTo(0); p.play() }; touch() }, contentAlignment = Alignment.Center) {
                        Icon(painterResource(if (PlayerHolder.isPlaying) R.drawable.ic_pause else R.drawable.ic_play), "Play", tint = Color.White, modifier = Modifier.size(36.dp))
                    }
                    CBtn(R.drawable.ic_fwd10, 34) { p.seekForward(); touch() }
                    CBtn(R.drawable.ic_next, 30) { p.seekToNextMediaItem(); touch() }
                }
                // bottom
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(fmtTime(seeking?.toLong() ?: pos), color = Color.White, fontSize = 12.sp)
                        Slider(value = (seeking ?: pos.toFloat()).coerceIn(0f, dur.toFloat().coerceAtLeast(1f)), onValueChange = { seeking = it; touch() },
                            onValueChangeFinished = { seeking?.let { p.seekTo(it.toLong()) }; seeking = null },
                            valueRange = 0f..dur.toFloat().coerceAtLeast(1f), modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Acc, inactiveTrackColor = Color(0x55FFFFFF)))
                        Text(fmtTime(dur), color = Color.White, fontSize = 12.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TopBtn(R.drawable.ic_lock, "Lock") { locked = true; touch() }
                        TopBtn(R.drawable.ic_aspect, "Size") { resize = (resize + 1) % RESIZE.size; gestureText = RESIZE[resize].second; scope.launch { delay(900); gestureText = null }; touch() }
                        TopBtn(R.drawable.ic_rotate, "Rotate") {
                            orientation = when (orientation) { "auto" -> "land"; "land" -> "port"; else -> "auto" }
                            prefs.edit().putString("orient", orientation).apply()
                            gestureText = when (orientation) { "land" -> "Landscape"; "port" -> "Portrait"; else -> "Auto rotate" }
                            scope.launch { delay(900); gestureText = null }; touch()
                        }
                        if (android.os.Build.VERSION.SDK_INT >= 26) TopBtn(R.drawable.ic_pip, "Picture in picture") { (act as? com.mediaflow.mobile.MainActivity)?.enterPip() }
                        TopBtn(R.drawable.ic_ab, "A-B repeat") {
                            when {
                                PlayerHolder.abA == null -> { PlayerHolder.abA = p.currentPosition; gestureText = "A = ${fmtTime(p.currentPosition)}" }
                                PlayerHolder.abB == null -> { PlayerHolder.abB = p.currentPosition.coerceAtLeast(PlayerHolder.abA!! + 500); gestureText = "Repeat A–B" }
                                else -> { PlayerHolder.abA = null; PlayerHolder.abB = null; gestureText = "A–B off" }
                            }
                            scope.launch { delay(900); gestureText = null }; touch()
                        }
                        Spacer(Modifier.weight(1f))
                        val stat = listOfNotNull(
                            if (p.playbackParameters.speed != 1f) "${p.playbackParameters.speed}×" else null,
                            if (PlayerHolder.abA != null) "A–B" else null,
                            PlayerHolder.sleepAt?.let { if (it < 0) "⏾ end" else "⏾ ${((it - System.currentTimeMillis()) / 60000 + 1)} min" },
                            if (PlayerHolder.queue.size > 1) "${p.currentMediaItemIndex + 1}/${PlayerHolder.queue.size}" else null,
                        ).joinToString("  ·  ")
                        Text(stat, color = Color(0xCCFFFFFF), fontSize = 12.sp)
                    }
                }
            }
        }
        // our subtitles (loaded file / transcription)
        if (PlayerHolder.subCues.isNotEmpty() && sheet == null) {
            val c = PlayerHolder.cueAt(seeking?.toLong() ?: pos)
            if (c != null) Box(Modifier.fillMaxSize().padding(bottom = (if (controls && !inPip && !locked) 120.dp else 28.dp) + (PlayerHolder.subPos * 200).dp, start = 24.dp, end = 24.dp), contentAlignment = Alignment.BottomCenter) {
                val size = (if (inPip) 11f else 19f) * PlayerHolder.subSize
                val style = TextStyle(color = Color(PlayerHolder.subColor), fontSize = size.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    shadow = Shadow(Color.Black, Offset(0f, 2f), 6f))
                Box(if (PlayerHolder.subBg) Modifier.background(Color(0xAA000000), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp) else Modifier) {
                    if (!PlayerHolder.subBg) Text(c.text, style = style.copy(color = Color.Black, drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(width = size * 0.35f)))
                    Text(c.text, style = style)
                }
            }
        }
    }

    // ---------------- menus
    if (sheet != null) ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = Bg2) {
        Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 24.dp)) {
            when (sheet) {
                "subs" -> SubsMenu(p) { sheet = null }
                "audio" -> AudioMenu(p)
                "speed" -> {
                    Text("Speed", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    FieldLabel("Playback speed")
                    Chips(listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f).map { it.toString() to "${it}×" }, p.playbackParameters.speed.toString()) { p.setPlaybackSpeed(it.toFloat()) }
                }
                "more" -> MoreMenu(p, cur, pv, onTranscribe = { close(); onTranscribe(cur.uri) }) { sheet = it }
                "queue" -> {
                    Text("Playlist", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Spacer(Modifier.height(8.dp))
                    PlayerHolder.queue.forEachIndexed { i, q ->
                        Text("${i + 1}.  ${q.title}", color = if (i == p.currentMediaItemIndex) Acc else Txt, fontWeight = if (i == p.currentMediaItemIndex) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().clickable { p.seekTo(i, PlayerHolder.resumePos(q.uri)); sheet = null }.padding(vertical = 10.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun PipSubs(pos: Long) {
    val c = PlayerHolder.cueAt(pos) ?: return
    Box(Modifier.fillMaxSize().padding(bottom = 6.dp, start = 6.dp, end = 6.dp), contentAlignment = Alignment.BottomCenter) {
        Text(c.text, color = Color(PlayerHolder.subColor), fontSize = (11f * PlayerHolder.subSize).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            style = TextStyle(shadow = Shadow(Color.Black, Offset(0f, 2f), 6f)), modifier = Modifier.background(Color(0x88000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp))
    }
}

@Composable
private fun TopBtn(icon: Int, desc: String, onClick: () -> Unit) = IconButton(onClick = onClick) { Icon(painterResource(icon), desc, tint = Color.White, modifier = Modifier.size(22.dp)) }

@Composable
private fun CBtn(icon: Int, size: Int, onClick: () -> Unit) = IconButton(onClick = onClick, modifier = Modifier.size((size + 16).dp)) { Icon(painterResource(icon), null, tint = Color.White, modifier = Modifier.size(size.dp)) }

@OptIn(UnstableApi::class)
@Composable
private fun SubsMenu(p: Player, done: () -> Unit) {
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) try {
            val text = ctx.contentResolver.openInputStream(u)!!.use { it.readBytes().toString(Charsets.UTF_8) }
            PlayerHolder.loadSubs(text, Storage.displayName(ctx, u))
            if (PlayerHolder.subCues.isEmpty()) Toast.makeText(ctx, "No subtitles found in this file", Toast.LENGTH_LONG).show() else done()
        } catch (e: Exception) { Toast.makeText(ctx, "Cannot read: ${e.message}", Toast.LENGTH_LONG).show() }
    }
    Text("Subtitles", fontWeight = FontWeight.Bold, fontSize = 17.sp)
    val tracks = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    val textOff = p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
    FieldLabel("Show")
    val opts = mutableListOf("off" to "Off")
    PlayerHolder.subName?.let { opts += "ext" to "📄 ${it.take(28)}" }
    tracks.forEachIndexed { gi, g -> for (k in 0 until g.length) opts += "t$gi:$k" to (g.getTrackFormat(k).let { f -> f.label ?: f.language?.let { java.util.Locale(it).displayLanguage } ?: "Track ${gi + 1}" }) }
    val sel = when {
        PlayerHolder.subCues.isNotEmpty() -> "ext"
        textOff -> "off"
        else -> tracks.withIndex().firstNotNullOfOrNull { (gi, g) -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { "t$gi:$it" } } ?: "off"
    }
    Chips(opts, sel) { v ->
        when {
            v == "off" -> { PlayerHolder.subCues.clear(); PlayerHolder.subName = null; p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build() }
            v == "ext" -> {}
            else -> {
                val (gi, k) = v.removePrefix("t").split(':').map { it.toInt() }
                PlayerHolder.subCues.clear(); PlayerHolder.subName = null
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(tracks[gi].mediaTrackGroup, k)).build()
            }
        }
    }
    val alts = PlayerHolder.current?.alts ?: emptyList()
    if (alts.isNotEmpty()) {
        FieldLabel("Language of the subtitles")
        Chips(alts.map { it.first to it.first }, PlayerHolder.subName ?: "") { n -> alts.firstOrNull { it.first == n }?.let { PlayerHolder.useSubs(it.second, it.first) } }
    }
    // subtitles saved from earlier transcriptions
    val saved = com.mediaflow.mobile.Transcriber.projects.filter { it.ready }.take(12)
    if (saved.isNotEmpty()) {
        FieldLabel("From my transcriptions")
        Chips(saved.map { it.id to "📝 " + it.title.take(26) }, "") { id ->
            saved.firstOrNull { it.id == id }?.playItem()?.let { pi -> pi.subs?.let { f -> PlayerHolder.useSubs(f, pi.alts.firstOrNull()?.first ?: pi.title) } }
            done()
        }
    }
    Spacer(Modifier.height(10.dp))
    OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) { Text("Load a subtitle file (SRT, VTT, ASS)…") }
    FieldLabel("Size")
    Chips(listOf("0.75" to "Small", "1.0" to "Normal", "1.3" to "Big", "1.6" to "Very big"), PlayerHolder.subSize.toString()) { PlayerHolder.subSize = it.toFloat() }
    if (PlayerHolder.subCues.isNotEmpty()) {
        FieldLabel("Timing (if the words come too early or too late): ${"%+.1f".format(PlayerHolder.subDelay)} s")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(-1.0, -0.1, 0.1, 1.0).forEach { d -> OutlinedButton(onClick = { PlayerHolder.subDelay += d }) { Text("%+.1f".format(d)) } }
            TextButton(onClick = { PlayerHolder.subDelay = 0.0 }) { Text("Reset") }
        }
        FieldLabel("Colour")
        Chips(listOf(0xFFFFFFFF.toInt().toString() to "White", 0xFFFFD60A.toInt().toString() to "Yellow", 0xFF50DCFF.toInt().toString() to "Blue", 0xFF8CFF78.toInt().toString() to "Green"), PlayerHolder.subColor.toString()) { PlayerHolder.subColor = it.toInt() }
        FieldLabel("Background")
        Chips(listOf("0" to "Outline", "1" to "Dark box"), if (PlayerHolder.subBg) "1" else "0") { PlayerHolder.subBg = it == "1" }
        FieldLabel("Position")
        Chips(listOf("0.0" to "Bottom", "0.5" to "Higher", "1.0" to "Much higher"), PlayerHolder.subPos.toString()) { PlayerHolder.subPos = it.toFloat() }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun AudioMenu(p: Player) {
    Text("Sound", fontWeight = FontWeight.Bold, fontSize = 17.sp)
    val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    if (groups.sumOf { it.length } > 1) {
        FieldLabel("Audio track (language)")
        val opts = groups.flatMapIndexed { gi, g -> (0 until g.length).map { k -> "$gi:$k" to (g.getTrackFormat(k).let { f -> f.label ?: f.language?.let { java.util.Locale(it).displayLanguage } ?: "Track ${gi + 1}" }) } }
        val sel = groups.withIndex().firstNotNullOfOrNull { (gi, g) -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { "$gi:$it" } } ?: ""
        Chips(opts, sel) { v -> val (gi, k) = v.split(':').map { it.toInt() }; p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(groups[gi].mediaTrackGroup, k)).build() }
    }
    FieldLabel("Volume boost (for quiet videos)")
    Chips(listOf("0" to "Off", "50" to "+50%", "100" to "+100%", "150" to "+150%"), PlayerHolder.boost.toString()) { PlayerHolder.setBoostLevel(it.toInt()) }
    val presets = PlayerHolder.eqPresets()
    if (presets.isNotEmpty()) {
        FieldLabel("Equalizer")
        Chips(listOf("-1" to "Off") + presets.mapIndexed { i, n -> i.toString() to n }, PlayerHolder.eqPreset.toString()) { PlayerHolder.setEq(it.toInt()) }
    }
}

@Composable
private fun MoreMenu(p: Player, cur: com.mediaflow.mobile.PItem, pv: PlayerView?, onTranscribe: () -> Unit, open: (String?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = ctx.getSharedPreferences("player", Context.MODE_PRIVATE)
    var bg by remember { mutableStateOf(prefs.getBoolean("bgVideo", false)) }
    Text("More", fontWeight = FontWeight.Bold, fontSize = 17.sp)
    FieldLabel("Sleep timer")
    val sl = PlayerHolder.sleepAt
    Chips(listOf("off" to "Off", "15" to "15 min", "30" to "30 min", "45" to "45 min", "60" to "1 hour", "end" to "End of video"),
        when { sl == null -> "off"; sl < 0 -> "end"; else -> "" }) { v ->
        PlayerHolder.sleepAt = when (v) { "off" -> null; "end" -> -1L; else -> System.currentTimeMillis() + v.toLong() * 60_000 }
    }
    FieldLabel("Repeat")
    Chips(listOf(Player.REPEAT_MODE_OFF.toString() to "Off", Player.REPEAT_MODE_ONE.toString() to "This one", Player.REPEAT_MODE_ALL.toString() to "All"), p.repeatMode.toString()) { p.repeatMode = it.toInt() }
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) { Switch(p.shuffleModeEnabled, { p.shuffleModeEnabled = it }); Spacer(Modifier.width(8.dp)); Text("Shuffle") }
    Row(verticalAlignment = Alignment.CenterVertically) { Switch(bg, { bg = it; prefs.edit().putBoolean("bgVideo", it).apply() }); Spacer(Modifier.width(8.dp)); Text("Keep playing the sound when I leave the app") }
    Spacer(Modifier.height(10.dp))
    val btn = Modifier.fillMaxWidth().padding(vertical = 3.dp)
    if (PlayerHolder.queue.size > 1) OutlinedButton(onClick = { open("queue") }, modifier = btn) { Text("Playlist (${PlayerHolder.queue.size})") }
    OutlinedButton(onClick = {
        val tv = pv?.videoSurfaceView as? TextureView
        val bmp = tv?.bitmap
        if (bmp == null) { Toast.makeText(ctx, "No picture to save", Toast.LENGTH_SHORT).show(); return@OutlinedButton }
        scope.launch {
            withContext(Dispatchers.IO) {
                val f = File(ctx.cacheDir, "${cur.title.take(60).replace(Regex("[\\\\/:*?\"<>|]"), " ")} ${fmtTime(p.currentPosition).replace(':', '.')}.jpg")
                f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                Storage.publish(ctx, f, f.name); f.delete()
            }
            Toast.makeText(ctx, "Picture saved in Download/MediaFlow", Toast.LENGTH_SHORT).show()
        }
        open(null)
    }, modifier = btn) { Text("📸 Save this picture") }
    if (!cur.isAudio && cur.uri.scheme != "http" && cur.uri.scheme != "https") OutlinedButton(onClick = { open(null); onTranscribe() }, modifier = btn) { Text("🎙 Transcribe / translate this video") }
    val (w, h) = PlayerHolder.videoSize
    Spacer(Modifier.height(8.dp))
    Text("${cur.title}\n${if (w > 0) "$w × $h · " else ""}${fmtTime(p.duration)}", color = Muted, fontSize = 12.sp)
}
