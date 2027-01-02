package com.mediaflow.mobile

import android.content.Context
import android.content.Intent
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Something to play. */
data class PItem(val uri: Uri, val title: String, val subs: File? = null, val isAudio: Boolean = false, val alts: List<Pair<String, File>> = emptyList())

/** The one player of the app (keeps playing in the background, controls in the notification). */
@OptIn(UnstableApi::class)
object PlayerHolder {
    private var exo: ExoPlayer? = null
    private var session: MediaSession? = null
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())

    var fullscreen by mutableStateOf(false)
    var current by mutableStateOf<PItem?>(null)
    val queue = mutableStateListOf<PItem>()
    var isPlaying by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var videoSize by mutableStateOf(0 to 0)

    // external subtitles (our own drawing: delay, size, colour…)
    val subCues = mutableStateListOf<Cue>()
    var subName by mutableStateOf<String?>(null)
    var subDelay by mutableStateOf(0.0)          // seconds (+ later, − earlier)
    var subSize by mutableStateOf(1f)
    var subColor by mutableStateOf(0xFFFFFFFF.toInt())
    var subBg by mutableStateOf(false)
    var subPos by mutableStateOf(0f)             // 0 = bottom, 1 = higher

    // repeat A-B, sleep timer, boost
    var abA by mutableStateOf<Long?>(null)
    var abB by mutableStateOf<Long?>(null)
    var sleepAt by mutableStateOf<Long?>(null)   // wall clock, or -1 = end of this video
    var boost by mutableStateOf(0)               // 0, 50, 100 (%)
    var eqPreset by mutableStateOf(-1)
    private var enhancer: LoudnessEnhancer? = null
    private var equalizer: Equalizer? = null

    fun player(ctx: Context): ExoPlayer {
        exo?.let { return it }
        app = ctx.applicationContext
        val rf = DefaultRenderersFactory(app).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER).setEnableDecoderFallback(true)
        val p = ExoPlayer.Builder(app, rf)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000)
            .build()
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing; if (!playing) savePos() }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val i = p.currentMediaItemIndex
                queue.getOrNull(i)?.let { selectItem(it) }
                abA = null; abB = null
                if (sleepAt == -1L && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) { p.pause(); sleepAt = null }
            }
            override fun onPlayerError(e: PlaybackException) { error = "This file cannot be played (${e.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')})" }
            override fun onVideoSizeChanged(v: androidx.media3.common.VideoSize) { videoSize = v.width to v.height }
            override fun onAudioSessionIdChanged(id: Int) { attachEffects(id) }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                // subtitles inside the video: show the first track by itself (the user can turn it off)
                if (!autoText || subCues.isNotEmpty()) return
                val g = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.isSupported } ?: return
                autoText = false
                if (tracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }) return
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup, 0)).build()
            }
        })
        exo = p
        session = MediaSession.Builder(app, p).setSessionActivity(
            android.app.PendingIntent.getActivity(app, 5, Intent(app, MainActivity::class.java).putExtra("openPlayer", true), android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        ).build()
        tick()
        return p
    }

    fun session(ctx: Context): MediaSession { player(ctx); return session!! }

    private fun tick() {
        main.postDelayed({
            exo?.let { p ->
                val a = abA; val b = abB
                if (a != null && b != null && p.currentPosition >= b) p.seekTo(a)
                val s = sleepAt
                if (s != null && s > 0 && System.currentTimeMillis() >= s) { p.pause(); sleepAt = null }
                if (p.isPlaying && System.currentTimeMillis() % 5000 < 300) savePos()
            }
            tick()
        }, 250)
    }

    private var autoText = true

    private fun selectItem(it: PItem) {
        autoText = true
        current = it
        error = null
        subCues.clear(); subName = null; subDelay = 0.0
        val f = it.subs
        if (f != null && f.exists()) loadSubs(f.readText(), it.alts.firstOrNull()?.first ?: f.name)
        else exo?.let { e -> e.trackSelectionParameters = e.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build() }
    }

    /** A saved transcription of this video (same name) → play it with its subtitles. */
    private fun withSavedSubs(ctx: Context, i: PItem): PItem {
        if (i.subs != null || i.isAudio) return i
        try { Transcriber.loadAll(ctx) } catch (_: Exception) {}
        val t = i.title.substringBeforeLast('.').trim()
        val p = Transcriber.projects.firstOrNull { it.ready && (it.title.equals(t, true) || it.sourceName.substringBeforeLast('.').equals(t, true)) } ?: return i
        val pi = p.playItem() ?: return i
        return i.copy(subs = pi.subs, alts = pi.alts)
    }

    fun open(ctx: Context, items0: List<PItem>, index: Int = 0, full: Boolean = true) {
        if (items0.isEmpty()) return
        val items = items0.mapIndexed { k, it -> if (k == index) withSavedSubs(ctx, it) else it }
        val p = player(ctx)
        savePos()
        queue.clear(); queue.addAll(items)
        p.setMediaItems(items.map { item(it) }, index.coerceIn(0, items.size - 1), resumePos(items[index.coerceIn(0, items.size - 1)].uri))
        p.prepare(); p.play()
        selectItem(items[index.coerceIn(0, items.size - 1)])
        addRecent(items[index.coerceIn(0, items.size - 1)])
        fullscreen = full && !items[index.coerceIn(0, items.size - 1)].isAudio
        try { app.startService(Intent(app, PlaybackService::class.java)) } catch (_: Exception) {}
    }

    private fun item(i: PItem) = MediaItem.Builder().setUri(i.uri).setMediaId(i.uri.toString())
        .setMediaMetadata(MediaMetadata.Builder().setTitle(i.title).setDisplayTitle(i.title).build()).build()

    fun stop() { savePos(); exo?.stop(); exo?.clearMediaItems(); current = null; queue.clear(); fullscreen = false; isPlaying = false; subCues.clear() }

    fun loadSubs(text: String, name: String) {
        val c = Subs.parse(text).filter { it.end > it.start }.sortedBy { it.start }
        subCues.clear(); subCues.addAll(c); subName = name
        // our own subtitles replace the ones inside the file
        exo?.let { it.trackSelectionParameters = it.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build() }
    }

    /** The external subtitle line at a time (ms). */
    fun cueAt(posMs: Long): Cue? {
        val t = posMs / 1000.0 - subDelay
        val list = subCues
        if (list.isEmpty()) return null
        // last line that starts before t, then look back a little (lines can overlap)
        var lo = 0; var hi = list.size - 1; var k = -1
        while (lo <= hi) { val m = (lo + hi) ushr 1; if (list[m].start <= t) { k = m; lo = m + 1 } else hi = m - 1 }
        var i = k
        while (i >= 0 && i >= k - 8) { val c = list[i]; if (t >= c.start && t <= c.end) return c; i-- }
        return null
    }

    /** Switch to another subtitle file of the same video (original / translation / both). */
    fun useSubs(f: File, name: String) { try { loadSubs(f.readText(), name) } catch (_: Exception) {} }

    // --- sound effects
    private fun attachEffects(id: Int) {
        try { enhancer?.release(); equalizer?.release() } catch (_: Exception) {}
        enhancer = null; equalizer = null
        if (id == C.AUDIO_SESSION_ID_UNSET) return
        try { enhancer = LoudnessEnhancer(id).apply { setTargetGain(boost * 12); enabled = boost > 0 } } catch (_: Exception) {}
        try { equalizer = Equalizer(0, id).apply { if (eqPreset >= 0) { usePreset(eqPreset.toShort()); enabled = true } } } catch (_: Exception) {}
    }

    fun setBoostLevel(b: Int) { boost = b; try { enhancer?.setTargetGain(b * 12); enhancer?.enabled = b > 0 } catch (_: Exception) {} }

    fun eqPresets(): List<String> = try { equalizer?.let { e -> (0 until e.numberOfPresets).map { e.getPresetName(it.toShort()) } } ?: emptyList() } catch (_: Exception) { emptyList() }

    fun setEq(i: Int) { eqPreset = i; try { equalizer?.let { if (i < 0) it.enabled = false else { it.usePreset(i.toShort()); it.enabled = true } } } catch (_: Exception) {} }

    // --- remember where each video was stopped, and the recent list
    fun init(ctx: Context) { if (!::app.isInitialized) app = ctx.applicationContext }
    private fun prefs() = app.getSharedPreferences("player", Context.MODE_PRIVATE)

    fun savePos() {
        val p = exo ?: return
        val c = current ?: return
        val d = p.duration; val pos = p.currentPosition
        if (d <= 0) return
        val e = prefs().edit()
        if (pos > 15_000 && pos < d - 20_000 && d > 60_000) e.putLong("pos:" + c.uri, pos) else e.remove("pos:" + c.uri)
        e.putLong("dur:" + c.uri, d).apply()
    }

    fun resumePos(u: Uri): Long = if (!::app.isInitialized) 0 else prefs().getLong("pos:$u", 0)
    fun progressOf(u: Uri): Float { if (!::app.isInitialized) return 0f; val d = prefs().getLong("dur:$u", 0); return if (d <= 0) 0f else prefs().getLong("pos:$u", 0).toFloat() / d }

    private fun addRecent(i: PItem) {
        val a = try { JSONArray(prefs().getString("recent", "[]")) } catch (_: Exception) { JSONArray() }
        val out = JSONArray().put(JSONObject().put("u", i.uri.toString()).put("t", i.title).put("a", i.isAudio).put("s", i.subs?.path ?: ""))
        for (k in 0 until a.length()) { val o = a.getJSONObject(k); if (o.getString("u") != i.uri.toString() && out.length() < 30) out.put(o) }
        prefs().edit().putString("recent", out.toString()).apply()
    }

    fun recent(ctx: Context): List<PItem> {
        val a = try { JSONArray(ctx.getSharedPreferences("player", Context.MODE_PRIVATE).getString("recent", "[]")) } catch (_: Exception) { JSONArray() }
        return (0 until a.length()).map { a.getJSONObject(it) }.map { o -> PItem(Uri.parse(o.getString("u")), o.getString("t"), o.optString("s").ifEmpty { null }?.let { File(it) }?.takeIf { it.exists() }, o.optBoolean("a")) }
    }

    fun clearRecent(ctx: Context) { ctx.getSharedPreferences("player", Context.MODE_PRIVATE).edit().putString("recent", "[]").apply() }
}

/** Lets music and videos keep playing with the screen off, with controls in the notification. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    override fun onCreate() { super.onCreate(); addSession(PlayerHolder.session(this)) }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = PlayerHolder.session(this)
    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = PlayerHolder.session(this).player
        if (!p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }
}
