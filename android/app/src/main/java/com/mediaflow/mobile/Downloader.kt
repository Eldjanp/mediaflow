package com.mediaflow.mobile

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Downloads with yt-dlp (+ ffmpeg for merging and audio). */
object Downloader {
    data class Options(
        val audioOnly: Boolean = false,
        val quality: String = "best",      // best, 2160, 1440, 1080, 720, 480, 360
        val audioFormat: String = "mp3",   // mp3, m4a, opus, best
        val playlist: Boolean = false,
        val subtitles: Boolean = false,
    )

    private val running = java.util.concurrent.atomic.AtomicInteger(0)

    fun start(ctx: Context, url: String, o: Options) {
        val app = ctx.applicationContext
        val id = UUID.randomUUID().toString()
        val job = Job(id, "download", url)
        MediaFlowApp.scope.launch {
            Jobs.add(Jobs.downloads, job)
            job.worker = MediaFlowApp.scope.launch(Dispatchers.IO) { run(app, job, url, o) }
        }
    }

    fun cancel(job: Job) {
        try { YoutubeDL.destroyProcessById(job.id) } catch (_: Exception) {}
        job.state = Job.State.CANCELED
        job.status = "Canceled"
    }

    private suspend fun run(ctx: Context, job: Job, url: String, o: Options) {
        // wait until yt-dlp / python are unpacked (first start only)
        var waited = 0
        while (!MediaFlowApp.engineReady.value && MediaFlowApp.engineError.value == null && waited < 600) { job.status = "Preparing the downloader (first start)…"; delay(500); waited++ }
        MediaFlowApp.engineError.value?.let { fail(ctx, job, "The downloader could not start: $it"); return }
        val dir = File(Storage.workDir(ctx, "downloads"), job.id).apply { mkdirs() }
        try {
            running.incrementAndGet()
            job.status = "Reading the link…"
            Jobs.refreshNotification(ctx)
            if (!o.playlist) {
                try {
                    val info = YoutubeDL.getInfo(YoutubeDLRequest(url).addOption("--no-playlist"))
                    info.title?.let { job.title = it }
                    job.thumb = info.thumbnail
                } catch (_: Exception) { /* some sites don't give info: just download */ }
            }
            val r = YoutubeDLRequest(url)
            r.addOption("-o", dir.absolutePath + "/%(title).120B [%(id)s].%(ext)s")
            r.addOption("--no-mtime")
            r.addOption("--windows-filenames")
            r.addOption("--newline")
            r.addOption("-N", 4)
            if (!o.playlist) r.addOption("--no-playlist") else r.addOption("--yes-playlist")
            if (o.audioOnly) {
                r.addOption("-f", "ba/b")
                if (o.audioFormat != "best") { r.addOption("-x"); r.addOption("--audio-format", o.audioFormat); r.addOption("--audio-quality", "0") }
                r.addOption("--embed-metadata")
            } else {
                val h = o.quality.toIntOrNull()
                r.addOption("-f", if (h != null) "bv*[height<=$h]+ba/b[height<=$h]/bv*+ba/b" else "bv*+ba/b")
                r.addOption("-S", "vcodec:h264,res,acodec:m4a")
                r.addOption("--merge-output-format", "mp4")
                if (o.subtitles) { r.addOption("--write-subs"); r.addOption("--sub-langs", "sq,en.*"); r.addOption("--embed-subs") }
            }
            job.status = "Downloading…"
            YoutubeDL.execute(r, job.id) { progress, eta, line ->
                if (progress >= 0) job.progress = (progress / 100f).coerceIn(0f, 1f)
                val speed = Regex("at\\s+([\\d.]+\\s*\\w+/s)").find(line)?.groupValues?.get(1)
                job.status = when {
                    line.contains("[Merger]") || line.contains("[ExtractAudio]") || line.contains("[VideoConvertor]") -> "Finishing (ffmpeg)…"
                    speed != null -> "Downloading · $speed · ${fmtEta(eta)} left"
                    else -> job.status
                }
                Jobs.refreshNotification(ctx)
            }
            val files = dir.listFiles()?.filter { it.isFile && it.length() > 0 && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".vtt") } ?: emptyList()
            if (files.isEmpty()) throw Exception("Nothing was downloaded")
            job.status = "Saving…"
            for (f in files.sortedBy { it.name }) {
                val name = f.name.replace(Regex(" \\[[A-Za-z0-9_-]{6,}]\\."), ".")
                val uri = Storage.publish(ctx, f, name)
                withContext(Dispatchers.Main) { job.outputs.add(uri to name) }
            }
            job.progress = 1f
            job.state = Job.State.DONE
            job.status = if (files.size > 1) "${files.size} files saved in Download/MediaFlow" else "Saved in Download/MediaFlow"
            WorkService.done(ctx, "Download finished", job.title)
        } catch (e: YoutubeDL.CanceledException) {
            job.state = Job.State.CANCELED; job.status = "Canceled"
        } catch (e: Exception) {
            if (job.state != Job.State.CANCELED) fail(ctx, job, friendly(e.message ?: e.toString()))
        } finally {
            dir.deleteRecursively()
            running.decrementAndGet()
            Jobs.refreshNotification(ctx)
        }
    }

    private fun fail(ctx: Context, job: Job, msg: String) {
        job.state = Job.State.FAILED
        job.error = msg
        job.status = "Failed"
        Jobs.refreshNotification(ctx)
    }

    private fun friendly(raw: String): String {
        val line = raw.lines().lastOrNull { it.contains("ERROR") } ?: raw.lines().firstOrNull { it.isNotBlank() } ?: raw
        return when {
            line.contains("Unsupported URL", true) -> "This link is not supported."
            line.contains("Private video", true) || line.contains("login", true) || line.contains("sign in", true) -> "This video is private or needs a login."
            line.contains("Unable to download webpage", true) || line.contains("Failed to resolve", true) -> "No internet, or the site did not answer."
            line.contains("HTTP Error 403", true) -> "The site refused the download (403). Try “Update the downloader” in Settings."
            else -> line.removePrefix("ERROR:").trim().take(300)
        }
    }

    private fun fmtEta(s: Long): String = if (s <= 0) "—" else if (s < 60) "${s}s" else if (s < 3600) "${s / 60}m ${s % 60}s" else "${s / 3600}h ${(s % 3600) / 60}m"
}
