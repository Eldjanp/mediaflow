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
        val kind: String = "video",        // video, audio, thumb, subs
        val quality: String = "best",      // best, 4320, 2160, 1440, 1080, 720, 480, 360, 240, 144
        val videoFormat: String = "mp4",   // mp4, mkv, webm, mov, avi, flv
        val fps: String = "any",           // any, 60, 30
        val audioFormat: String = "mp3",   // mp3, m4a, aac, opus, vorbis, flac, wav, alac, best
        val audioQuality: String = "0",    // 0 (best), 320K, 256K, 192K, 128K, 96K
        val playlist: Boolean = false,
        val subtitles: Boolean = false,
        val subLangs: String = "sq,en.*",
        val subFormat: String = "srt",     // srt, vtt, ass, lrc
    ) { val audioOnly get() = kind == "audio" }

    private val running = java.util.concurrent.atomic.AtomicInteger(0)

    fun start(ctx: Context, url: String, o: Options) {
        val app = ctx.applicationContext
        val id = UUID.randomUUID().toString()
        val job = Job(id, "download", url)
        job.retry = { Jobs.downloads.remove(job); start(app, url, o) }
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
                    val ir = YoutubeDLRequest(url).addOption("--no-playlist")
                    cookieFile(ctx).takeIf { it.length() > 0 }?.let { ir.addOption("--cookies", it.absolutePath) }
                    val info = YoutubeDL.getInfo(ir)
                    info.title?.let { job.title = it }
                    job.thumb = info.thumbnail
                } catch (_: Exception) { /* some sites don't give info: just download */ }
            }
            var attempt = 0
            while (true) {
                val r = buildRequest(ctx, url, o, dir, attempt)
                job.status = if (attempt == 0) "Downloading…" else "YouTube blocked the first try – trying another way ($attempt/$RETRIES)…"
                try {
                    YoutubeDL.execute(r, job.id) { progress, eta, line ->
                        if (progress >= 0) job.progress = (progress / 100f).coerceIn(0f, 1f)
                        val speed = Regex("at\\s+([\\d.]+\\s*\\w+/s)").find(line)?.groupValues?.get(1)
                        job.status = when {
                            line.contains("[Merger]") || line.contains("[ExtractAudio]") || line.contains("[VideoConvertor]") || line.contains("[VideoRemuxer]") || line.contains("[EmbedSubtitle]") || line.contains("[EmbedThumbnail]") -> "Finishing (ffmpeg)…"
                            speed != null -> "Downloading · $speed · ${fmtEta(eta)} left"
                            else -> job.status
                        }
                        Jobs.refreshNotification(ctx)
                    }
                    break
                } catch (e: YoutubeDL.CanceledException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.message ?: ""
                    if (job.state == Job.State.CANCELED || attempt >= RETRIES || !retryable(msg)) throw e
                    attempt++
                    dir.listFiles()?.forEach { it.deleteRecursively() }
                    // a newer yt-dlp often fixes YouTube changes: update once, then try again
                    if (attempt == 1) { job.status = "Updating the downloader…"; updateEngine(ctx, force = true) }
                }
            }
            val skipVtt = o.kind != "subs" || o.subFormat != "vtt"
            var files = dir.listFiles()?.filter { it.isFile && it.length() > 0 && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !(skipVtt && it.name.endsWith(".vtt")) && !it.name.endsWith(".webp") } ?: emptyList()
            if (files.isEmpty() && o.kind == "subs") files = dir.listFiles()?.filter { it.isFile && it.length() > 0 && it.name.endsWith(".vtt") } ?: emptyList()
            if (files.isEmpty() && o.kind == "thumb") files = dir.listFiles()?.filter { it.isFile && it.length() > 0 } ?: emptyList()
            if (files.isEmpty() && o.kind == "subs") throw Exception("This video has no subtitles in the chosen languages")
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


    private const val RETRIES = 3

    /** Errors where another YouTube "client", a newer yt-dlp or the saved login can help. */
    private fun retryable(m: String) = listOf("confirm you", "not a bot", "HTTP Error 403", "Sign in", "Requested format is not available", "Signature", "nsig", "Precondition", "PO Token", "player response", "This content isn")
        .any { m.contains(it, true) } && !m.contains("Private video", true)

    /** YouTube player clients to try, one set per attempt. */
    private val CLIENTS = listOf(null, "youtube:player_client=default,android_vr,tv", "youtube:player_client=android_vr,mweb,web_safari", "youtube:player_client=tv,ios,web_embedded")

    fun cookieFile(ctx: Context) = File(ctx.filesDir, "cookies.txt")

    private fun buildRequest(ctx: Context, url: String, o: Options, dir: File, attempt: Int): YoutubeDLRequest {
        val r = YoutubeDLRequest(url)
        r.addOption("-o", dir.absolutePath + "/%(title).120B [%(id)s].%(ext)s")
        r.addOption("--no-mtime")
        r.addOption("--windows-filenames")
        r.addOption("--newline")
        r.addOption("-N", 4)
        if (!o.playlist) r.addOption("--no-playlist") else r.addOption("--yes-playlist")
        when (o.kind) {
            "audio" -> {
                r.addOption("-f", "ba/b")
                if (o.audioFormat != "best") { r.addOption("-x"); r.addOption("--audio-format", o.audioFormat); r.addOption("--audio-quality", o.audioQuality) }
                r.addOption("--embed-metadata")
                if (o.audioFormat == "mp3") { r.addOption("--embed-thumbnail"); r.addOption("--convert-thumbnails", "jpg") }
            }
            "thumb" -> {
                r.addOption("--skip-download"); r.addOption("--write-thumbnail"); r.addOption("--convert-thumbnails", "jpg")
            }
            "subs" -> {
                r.addOption("--skip-download"); r.addOption("--write-subs"); r.addOption("--write-auto-subs")
                r.addOption("--sub-langs", o.subLangs); r.addOption("--convert-subs", o.subFormat)
            }
            else -> {
                val h = o.quality.toIntOrNull()
                val hf = if (h != null) "[height<=$h]" else ""
                val ff = when (o.fps) { "60" -> "[fps>30]"; "30" -> "[fps<=30]"; else -> "" }
                val fmt = when (o.videoFormat) {
                    "webm" -> "bv*[ext=webm]$hf$ff+ba[ext=webm]/bv*$hf$ff+ba/bv*$hf+ba/b$hf/b"
                    else -> "bv*$hf$ff+ba/bv*$hf+ba/b$hf/bv*+ba/b"
                }
                r.addOption("-f", fmt)
                when (o.videoFormat) {
                    "mkv" -> { r.addOption("-S", "res,fps,vcodec:h264,acodec:m4a"); r.addOption("--merge-output-format", "mkv"); r.addOption("--remux-video", "mkv") }
                    "webm" -> { r.addOption("-S", "res,fps,vcodec:vp9,acodec:opus"); r.addOption("--merge-output-format", "webm"); r.addOption("--recode-video", "webm") }
                    "mov" -> { r.addOption("-S", "res,fps,vcodec:h264,acodec:m4a"); r.addOption("--merge-output-format", "mp4"); r.addOption("--remux-video", "mov") }
                    "avi" -> { r.addOption("-S", "res,fps,vcodec:h264,acodec:m4a"); r.addOption("--merge-output-format", "mp4"); r.addOption("--recode-video", "avi") }
                    "flv" -> { r.addOption("-S", "res,fps,vcodec:h264,acodec:m4a"); r.addOption("--merge-output-format", "mp4"); r.addOption("--remux-video", "flv") }
                    else -> { r.addOption("-S", "res,fps,vcodec:h264,acodec:m4a"); r.addOption("--merge-output-format", "mp4"); r.addOption("--remux-video", "mp4") }
                }
                if (o.subtitles) {
                    r.addOption("--write-subs"); r.addOption("--sub-langs", o.subLangs)
                    if (o.videoFormat in setOf("mp4", "mkv", "webm", "mov")) r.addOption("--embed-subs")
                }
                r.addOption("--embed-metadata")
            }
        }
        val cookies = cookieFile(ctx)
        if (cookies.exists() && cookies.length() > 0) r.addOption("--cookies", cookies.absolutePath)
        CLIENTS.getOrNull(attempt)?.let { r.addOption("--extractor-args", it) }
        return r
    }

    private val lastUpdate = java.util.concurrent.atomic.AtomicLong(0)

    /** Updates yt-dlp (at most once an hour when forced, once a day otherwise). */
    fun updateEngine(ctx: Context, force: Boolean = false) {
        val prefs = ctx.getSharedPreferences("engine", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = maxOf(lastUpdate.get(), prefs.getLong("updated", 0))
        if (now - last < (if (force) 3_600_000L else 86_400_000L)) return
        lastUpdate.set(now)
        try {
            YoutubeDL.updateYoutubeDL(ctx.applicationContext, YoutubeDL.UpdateChannel.STABLE)
            prefs.edit().putLong("updated", now).apply()
            MediaFlowApp.ytdlpVersion.value = YoutubeDL.versionName(ctx.applicationContext) ?: MediaFlowApp.ytdlpVersion.value
        } catch (_: Throwable) { }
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
            line.contains("confirm you", true) || line.contains("not a bot", true) -> "YouTube asks to confirm you are not a bot. Open Settings → “Sign in to YouTube”, then download again. (Mobile data is blocked more often than Wi-Fi.)"
            line.contains("Private video", true) -> "This video is private."
            line.contains("confirm your age", true) || line.contains("age-restricted", true) || line.contains("inappropriate for some users", true) -> "This video is age-restricted. Sign in to YouTube in Settings, then try again."
            line.contains("members", true) && line.contains("only", true) -> "This video is for channel members only."
            line.contains("login", true) || line.contains("sign in", true) -> "The site asks for a login. Sign in to YouTube in Settings, then try again.\n" + line.removePrefix("ERROR:").trim().take(160)
            line.contains("Unable to download webpage", true) || line.contains("Failed to resolve", true) -> "No internet, or the site did not answer."
            line.contains("Requested format is not available", true) -> "This quality / format is not available for this video. Choose “Best” or another format."
            line.contains("HTTP Error 403", true) -> "The site refused the download (403). Try “Update the downloader” or “Sign in to YouTube” in Settings."
            else -> line.removePrefix("ERROR:").trim().take(300)
        }
    }

    private fun fmtEta(s: Long): String = if (s <= 0) "—" else if (s < 60) "${s}s" else if (s < 3600) "${s / 60}m ${s % 60}s" else "${s / 3600}h ${(s % 3600) / 60}m"
}
