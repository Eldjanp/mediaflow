package com.mediaflow.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.mediaflow.mobile.ui.MediaFlowRoot

class MainActivity : FragmentActivity() {
    /** a link or files shared from another app */
    val sharedUrl = mutableStateOf<String?>(null)
    val sharedFiles = mutableStateOf<List<Uri>>(emptyList())
    val transcribeUri = mutableStateOf<Uri?>(null)
    val openPlayer = mutableStateOf(false)
    val inPip = mutableStateOf(false)

    fun enterPip() {
        if (Build.VERSION.SDK_INT < 26) return
        val (w, h) = PlayerHolder.videoSize
        val r = if (w > 0 && h > 0) android.util.Rational(w, h).let { x -> if (x.toFloat() > 2.39f) android.util.Rational(239, 100) else if (x.toFloat() < 0.42f) android.util.Rational(42, 100) else x } else android.util.Rational(16, 9)
        try { enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().setAspectRatio(r).build()) } catch (_: Exception) {}
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (PlayerHolder.fullscreen && PlayerHolder.isPlaying && getSharedPreferences("player", MODE_PRIVATE).getBoolean("autoPip", true)) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip.value = isInPictureInPictureMode
    }

    override fun onStop() {
        super.onStop()
        // a video stops when the app is left (unless picture-in-picture or "keep playing" is on); music goes on
        val c = PlayerHolder.current
        if (c != null && !c.isAudio && !inPip.value && !getSharedPreferences("player", MODE_PRIVATE).getBoolean("bgVideo", false) && !isChangingConfigurations) PlayerHolder.player(this).pause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT <= 28) perms += Manifest.permission.WRITE_EXTERNAL_STORAGE
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) ActivityCompat.requestPermissions(this, missing.toTypedArray(), 1)
        com.mediaflow.mobile.ui.ThemeMode.load(this)
        setContent { MediaFlowRoot(this) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent?) {
        if (i == null) return
        if (i.getBooleanExtra("openPlayer", false)) { openPlayer.value = true; if (PlayerHolder.current?.isAudio == false) PlayerHolder.fullscreen = true; return }
        if (i.action == Intent.ACTION_VIEW && i.data != null) {
            val u = i.data!!
            if (u.scheme == "http" || u.scheme == "https") { if ((i.type ?: "").startsWith("video") || (i.type ?: "").startsWith("audio")) PlayerHolder.open(this, listOf(PItem(u, u.lastPathSegment ?: "Stream"))) else sharedUrl.value = u.toString(); return }
            val type = i.type ?: contentResolver.getType(u) ?: ""
            val name = try { Storage.displayName(this, u) } catch (_: Exception) { u.lastPathSegment ?: "Video" }
            if (type.startsWith("application/x-subrip") || name.lowercase().endsWith(".srt")) return
            PlayerHolder.open(this, listOf(PItem(u, name.substringBeforeLast('.'), null, type.startsWith("audio"))))
            openPlayer.value = true
            return
        }
        if (i.action == Intent.ACTION_SEND && i.type == "text/plain") {
            val t = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
            Regex("https?://\\S+").find(t)?.let { sharedUrl.value = it.value }
        } else if (i.action == Intent.ACTION_SEND) {
            @Suppress("DEPRECATION")
            val u = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            if (u != null) sharedFiles.value = listOf(u)
        } else if (i.action == Intent.ACTION_SEND_MULTIPLE) {
            @Suppress("DEPRECATION")
            val list = i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
            if (!list.isNullOrEmpty()) sharedFiles.value = list
        }
    }
}
