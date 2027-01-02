package com.mediaflow.mobile.ui

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.mediaflow.mobile.PItem
import com.mediaflow.mobile.PlayerHolder
import com.mediaflow.mobile.R
import com.mediaflow.mobile.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LibItem(val uri: Uri, val title: String, val folder: String, val durMs: Long, val size: Long, val added: Long, val audio: Boolean, val artist: String = "")

object MediaLib {
    fun query(ctx: Context, audio: Boolean): List<LibItem> {
        val base = if (audio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val proj = mutableListOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED, "duration")
        if (Build.VERSION.SDK_INT >= 29) proj += MediaStore.MediaColumns.RELATIVE_PATH else proj += MediaStore.MediaColumns.DATA
        if (audio) proj += MediaStore.Audio.Media.ARTIST
        val out = mutableListOf<LibItem>()
        try {
            ctx.contentResolver.query(base, proj.toTypedArray(), null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val path = c.getString(5) ?: ""
                    val folder = if (Build.VERSION.SDK_INT >= 29) path.trimEnd('/').substringAfterLast('/').ifEmpty { "Phone" } else path.substringBeforeLast('/').substringAfterLast('/')
                    out += LibItem(ContentUris.withAppendedId(base, id), c.getString(1) ?: "?", folder, c.getLong(4), c.getLong(2), c.getLong(3), audio, if (audio) c.getString(6) ?: "" else "")
                }
            }
        } catch (_: Exception) {}
        return out
    }

    private val thumbs = LruCache<String, Bitmap>(120)
    suspend fun thumb(ctx: Context, it: LibItem): Bitmap? {
        thumbs.get(it.uri.toString())?.let { b -> return b }
        return withContext(Dispatchers.IO) {
            try {
                val b = if (Build.VERSION.SDK_INT >= 29) ctx.contentResolver.loadThumbnail(it.uri, Size(320, 180), null)
                else @Suppress("DEPRECATION") MediaStore.Video.Thumbnails.getThumbnail(ctx.contentResolver, ContentUris.parseId(it.uri), MediaStore.Video.Thumbnails.MINI_KIND, null)
                b?.also { x -> thumbs.put(it.uri.toString(), x) }
            } catch (_: Exception) { null }
        }
    }
}

fun fmtTime(ms: Long): String {
    if (ms < 0) return "0:00"
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun PlayerLibrary(onTranscribe: (Uri) -> Unit) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableStateOf("videos") }
    val perms = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    var granted by remember { mutableStateOf(perms.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> granted = r.values.any { it } || perms.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED } }
    var items by remember { mutableStateOf<List<LibItem>>(emptyList()) }
    var folder by rememberSaveable { mutableStateOf("All") }
    var refresh by remember { mutableIntStateOf(0) }
    var showUrl by remember { mutableStateOf(false) }
    var pendingVideo by remember { mutableStateOf<Uri?>(null) }
    val pickSubs = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { s ->
        val v = pendingVideo ?: return@rememberLauncherForActivityResult
        pendingVideo = null
        val name = Storage.displayName(ctx, v).substringBeforeLast('.')
        var file: java.io.File? = null
        if (s != null) try {
            file = java.io.File(ctx.filesDir, "subs/" + Storage.displayName(ctx, s)).apply { parentFile?.mkdirs(); ctx.contentResolver.openInputStream(s)!!.use { i -> outputStream().use { o -> i.copyTo(o) } } }
        } catch (_: Exception) {}
        PlayerHolder.open(ctx, listOf(PItem(v, name, file)))
    }
    val pickVideoForSubs = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { v ->
        if (v != null) { try { ctx.contentResolver.takePersistableUriPermission(v, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}; pendingVideo = v; pickSubs.launch(arrayOf("*/*")) }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { list ->
        if (list.isNotEmpty()) {
            list.forEach { try { ctx.contentResolver.takePersistableUriPermission(it, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {} }
            PlayerHolder.open(ctx, list.map { u -> val n = Storage.displayName(ctx, u); PItem(u, n.substringBeforeLast('.'), null, (ctx.contentResolver.getType(u) ?: "").startsWith("audio")) })
        }
    }
    LaunchedEffect(tab, granted, refresh) {
        if (granted && (tab == "videos" || tab == "music" || tab == "mediaflow")) items = withContext(Dispatchers.IO) {
            when (tab) {
                "music" -> MediaLib.query(ctx, true)
                "mediaflow" -> (MediaLib.query(ctx, false) + MediaLib.query(ctx, true)).filter { it.folder.equals("MediaFlow", true) }.sortedByDescending { it.added }
                else -> MediaLib.query(ctx, false)
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GradientButton("Open files", R.drawable.ic_folder, modifier = Modifier.weight(1f)) { pick.launch(arrayOf("video/*", "audio/*")) }
                OutlinedButton(onClick = { showUrl = true }, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(painterResource(R.drawable.ic_link), null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Play a link")
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { pickVideoForSubs.launch(arrayOf("video/*")) }, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)) {
                Icon(painterResource(R.drawable.ic_subtitles), null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Open a video + its subtitle file")
            }
            Spacer(Modifier.height(10.dp))
            Chips(listOf("videos" to "🎬 Videos", "music" to "🎵 Music", "mediaflow" to "📁 MediaFlow", "recent" to "🕘 Recent"), tab) { tab = it; folder = "All" }
        }
        val cur = PlayerHolder.current
        if (cur != null && !PlayerHolder.fullscreen) MiniPlayer(cur)
        if (tab == "recent") {
            val rec = remember(refresh) { PlayerHolder.recent(ctx) }
            if (rec.isEmpty()) Empty("Nothing played yet.")
            else LazyColumn(contentPadding = PaddingValues(14.dp, 4.dp, 14.dp, 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { TextButton(onClick = { PlayerHolder.clearRecent(ctx); refresh++ }) { Text("Clear the list") } }
                items(rec, key = { it.uri.toString() }) { r ->
                    LibRow(LibItem(r.uri, r.title, if (r.subs != null) "with subtitles" else "", 0, 0, 0, r.isAudio), onTranscribe = if (r.isAudio) null else ({ onTranscribe(r.uri) })) { PlayerHolder.open(ctx, listOf(r)) }
                }
            }
            return@Column
        }
        if (!granted) {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Allow MediaFlow to see the videos and music on this phone.", color = Muted, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                GradientButton("Allow") { ask.launch(perms) }
            }
            return@Column
        }
        val folders = remember(items) { listOf("All") + items.map { it.folder }.distinct().sortedBy { it.lowercase() } }
        if (folders.size > 2 && tab != "mediaflow") Box(Modifier.padding(horizontal = 14.dp)) { Chips(folders.map { it to it }, folder) { folder = it } }
        val shown = if (folder == "All") items else items.filter { it.folder == folder }
        if (shown.isEmpty()) Empty(if (tab == "mediaflow") "Your downloads and conversions will show here." else "Nothing found.")
        else LazyColumn(contentPadding = PaddingValues(14.dp, 8.dp, 14.dp, 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.uri.toString() }) { it2 ->
                LibRow(it2, onTranscribe = if (it2.audio) ({ onTranscribe(it2.uri) }) else ({ onTranscribe(it2.uri) })) {
                    val i = shown.indexOf(it2)
                    PlayerHolder.open(ctx, shown.map { x -> PItem(x.uri, x.title.substringBeforeLast('.'), null, x.audio) }, i)
                }
            }
        }
    }
    if (showUrl) {
        var url by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { showUrl = false }, title = { Text("Play a link") },
            text = { Column { Text("A direct link to a video, audio or a live stream (.mp4, .m3u8, .mp3…).", color = Muted, fontSize = 13.sp); Spacer(Modifier.height(8.dp)); OutlinedTextField(url, { url = it }, singleLine = true, placeholder = { Text("https://…") }) } },
            confirmButton = { TextButton(onClick = { if (url.startsWith("http")) { PlayerHolder.open(ctx, listOf(PItem(Uri.parse(url.trim()), url.trim().substringAfterLast('/').substringBefore('?').ifEmpty { "Stream" }))); showUrl = false } }) { Text("Play") } },
            dismissButton = { TextButton(onClick = { showUrl = false }) { Text("Cancel") } })
    }
}

@Composable
private fun Empty(t: String) = Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { Text(t, color = Muted) }

@Composable
private fun MiniPlayer(cur: PItem) {
    val ctx = LocalContext.current
    MfCard(Modifier.padding(horizontal = 14.dp, vertical = 4.dp).clickable { if (!cur.isAudio) PlayerHolder.fullscreen = true }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(if (cur.isAudio) R.drawable.ic_music else R.drawable.ic_video), null, tint = Acc)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(cur.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(if (PlayerHolder.isPlaying) "Playing" else "Paused", color = Muted, fontSize = 12.sp)
            }
            val p = PlayerHolder.player(ctx)
            IconButton(onClick = { p.seekToPreviousMediaItem() }) { Icon(painterResource(R.drawable.ic_prev), "Previous") }
            IconButton(onClick = { if (p.isPlaying) p.pause() else p.play() }) { Icon(painterResource(if (PlayerHolder.isPlaying) R.drawable.ic_pause else R.drawable.ic_play), "Play") }
            IconButton(onClick = { p.seekToNextMediaItem() }) { Icon(painterResource(R.drawable.ic_next), "Next") }
            IconButton(onClick = { PlayerHolder.stop() }) { Icon(painterResource(R.drawable.ic_close), "Stop", tint = Muted) }
        }
    }
}

@Composable
private fun LibRow(it: LibItem, onTranscribe: (() -> Unit)?, onClick: () -> Unit) {
    val ctx = LocalContext.current
    var bmp by remember(it.uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(it.uri) { if (!it.audio) bmp = MediaLib.thumb(ctx, it) }
    val prog = remember(it.uri, PlayerHolder.current) { PlayerHolder.progressOf(it.uri) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Bg2).clickable(onClick = onClick).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 112.dp, height = 63.dp).clip(RoundedCornerShape(10.dp)).background(Panel), contentAlignment = Alignment.Center) {
            val b = bmp
            if (b != null) Image(b.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(painterResource(if (it.audio) R.drawable.ic_music else R.drawable.ic_video), null, tint = Muted)
            if (it.durMs > 0) Text(fmtTime(it.durMs), fontSize = 10.sp, color = Color.White, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp))
            if (prog > 0.01f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(prog).height(3.dp).background(Acc))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(it.title.substringBeforeLast('.'), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            val sub = listOfNotNull(it.artist.ifEmpty { null }, it.folder.ifEmpty { null }, if (it.size > 0) "%.1f MB".format(it.size / 1048576.0) else null).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, color = Muted, fontSize = 12.sp, maxLines = 1)
        }
        if (onTranscribe != null) IconButton(onClick = onTranscribe) { Icon(painterResource(R.drawable.ic_mic), "Transcribe", tint = Muted) }
    }
}
