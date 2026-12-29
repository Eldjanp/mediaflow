package com.mediaflow.mobile

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MediaFlowApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        PlayerHolder.init(this)
        // keep the details of a crash, to show them in Settings on the next start
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                java.io.File(filesDir, "crash.txt").writeText("MediaFlow ${packageManager.getPackageInfo(packageName, 0).versionName} · Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL}\n\n" + sw.toString().take(6000))
            } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads & conversions", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "Finished", NotificationManager.IMPORTANCE_DEFAULT))
        }
        scope.launch(Dispatchers.IO) {
            try {
                YoutubeDL.init(this@MediaFlowApp)
                FFmpeg.init(this@MediaFlowApp)
                try { Aria2c.init(this@MediaFlowApp) } catch (_: Throwable) {}
                engineReady.value = true
                ytdlpVersion.value = YoutubeDL.versionName(this@MediaFlowApp) ?: ""
                // keep yt-dlp fresh: sites like YouTube change often (at most once a day)
                Downloader.updateEngine(this@MediaFlowApp)
            } catch (e: Throwable) {
                engineError.value = e.message ?: e.toString()
            }
        }
    }

    companion object {
        lateinit var instance: MediaFlowApp
            private set
        const val CHANNEL = "work"
        const val CHANNEL_DONE = "done"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engineReady = MutableStateFlow(false)
        val engineError = MutableStateFlow<String?>(null)
        val ytdlpVersion = MutableStateFlow("")
    }
}
