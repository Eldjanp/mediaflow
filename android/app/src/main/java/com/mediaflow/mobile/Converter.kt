package com.mediaflow.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** The conversion tools of the phone version. */
object Converter {
    enum class Kind { VIDEO, AUDIO, IMAGE, PDF, MEDIA }

    data class Opt(val key: String, val label: String, val choices: List<Pair<String, String>>, val def: String)
    data class Tool(val id: String, val group: String, val title: String, val desc: String, val accept: Kind, val multi: Boolean = true, val opts: List<Opt> = emptyList(), val range: Boolean = false)

    private val Q = Opt("q", "Quality", listOf("18" to "High", "23" to "Good", "28" to "Small file"), "23")
    val TOOLS = listOf(
        Tool("tomp4", "Video", "Video → MP4", "Any video to MP4 (plays everywhere)", Kind.VIDEO, opts = listOf(Q)),
        Tool("compress", "Video", "Compress video", "Make videos much smaller", Kind.VIDEO, opts = listOf(
            Opt("h", "Size", listOf("0" to "Same size", "1080" to "1080p", "720" to "720p", "480" to "480p"), "720"),
            Opt("q", "Compression", listOf("24" to "Light", "28" to "Medium", "32" to "Strong"), "28"))),
        Tool("cut", "Video", "Cut / trim", "Keep only a part of a video or audio", Kind.MEDIA, multi = false, range = true, opts = listOf(
            Opt("fast", "Mode", listOf("1" to "Fast (no quality loss)", "0" to "Exact (re-encode)"), "1"))),
        Tool("toaudio", "Video", "Video → Audio", "Take the sound out of a video", Kind.VIDEO, opts = listOf(
            Opt("f", "Format", listOf("mp3" to "MP3", "m4a" to "M4A", "wav" to "WAV"), "mp3"))),
        Tool("gif", "Video", "Video → GIF", "Short animated GIF", Kind.VIDEO, multi = false, range = true, opts = listOf(
            Opt("w", "Width", listOf("320" to "320 px", "480" to "480 px", "640" to "640 px"), "480"),
            Opt("fps", "Frames per second", listOf("10" to "10", "15" to "15", "20" to "20"), "15"))),
        Tool("mute", "Video", "Remove the sound", "Video without audio", Kind.VIDEO),
        Tool("rotate", "Video", "Rotate / flip video", "Turn a sideways video", Kind.VIDEO, opts = listOf(
            Opt("r", "Turn", listOf("cw" to "90° right", "ccw" to "90° left", "180" to "180°", "hflip" to "Mirror"), "cw"))),
        Tool("speed", "Video", "Speed up / slow down", "0.5× to 2×", Kind.VIDEO, opts = listOf(
            Opt("s", "Speed", listOf("0.5" to "0.5×", "0.75" to "0.75×", "1.5" to "1.5×", "2" to "2×"), "2"))),
        Tool("audio", "Audio", "Convert audio", "MP3, M4A, WAV, OGG, FLAC", Kind.AUDIO, opts = listOf(
            Opt("f", "Format", listOf("mp3" to "MP3", "m4a" to "M4A", "wav" to "WAV", "ogg" to "OGG", "flac" to "FLAC"), "mp3"))),
        Tool("image", "Images", "Convert pictures", "JPG, PNG, WEBP · resize", Kind.IMAGE, opts = listOf(
            Opt("f", "Format", listOf("jpg" to "JPG", "png" to "PNG", "webp" to "WEBP"), "jpg"),
            Opt("w", "Size", listOf("0" to "Same size", "2560" to "Max 2560 px", "1920" to "Max 1920 px", "1280" to "Max 1280 px", "800" to "Max 800 px"), "0"))),
        Tool("imgpdf", "Images", "Pictures → PDF", "Put pictures in one PDF", Kind.IMAGE, opts = listOf(
            Opt("p", "Page", listOf("fit" to "Size of the picture", "a4" to "A4"), "a4"))),
        Tool("pdfimg", "Documents", "PDF → pictures", "Every page as a JPG", Kind.PDF, multi = false, opts = listOf(
            Opt("dpi", "Quality", listOf("100" to "Normal", "150" to "High", "220" to "Very high"), "150"))),
    )

    fun mimeTypes(k: Kind): Array<String> = when (k) {
        Kind.VIDEO -> arrayOf("video/*")
        Kind.AUDIO -> arrayOf("audio/*")
        Kind.IMAGE -> arrayOf("image/*")
        Kind.PDF -> arrayOf("application/pdf")
        Kind.MEDIA -> arrayOf("video/*", "audio/*")
    }

    fun durationOf(ctx: Context, uri: Uri): Double = try {
        MediaMetadataRetriever().run { setDataSource(ctx, uri); val d = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDoubleOrNull() ?: 0.0; release(); d / 1000.0 }
    } catch (_: Exception) { 0.0 }

    fun start(ctx: Context, tool: Tool, uris: List<Uri>, opts: Map<String, String>, range: Pair<Double, Double>?) {
        val app = ctx.applicationContext
        val title = if (uris.size == 1) Storage.displayName(app, uris[0]) else "${uris.size} files"
        val job = Job(UUID.randomUUID().toString(), tool.id, "${tool.title} · $title")
        MediaFlowApp.scope.launch {
            Jobs.add(Jobs.conversions, job)
            job.worker = MediaFlowApp.scope.launch(Dispatchers.IO) {
                val dir = File(Storage.workDir(app, "convert"), job.id).apply { mkdirs() }
                try {
                    job.status = "Preparing…"
                    var waited = 0
                    if (tool.accept != Kind.IMAGE && tool.accept != Kind.PDF) while (!MediaFlowApp.engineReady.value && MediaFlowApp.engineError.value == null && waited < 600) { delayMs(500); waited++ }
                    Jobs.refreshNotification(app)
                    val outs = mutableListOf<File>()
                    when (tool.id) {
                        "imgpdf" -> outs += imagesToPdf(app, uris, dir, opts["p"] ?: "a4", job)
                        "pdfimg" -> outs += pdfToImages(app, uris[0], dir, (opts["dpi"] ?: "150").toInt(), job)
                        "image" -> uris.forEachIndexed { i, u -> job.status = "Picture ${i + 1}/${uris.size}"; job.progress = i.toFloat() / uris.size; outs += convertImage(app, u, dir, opts["f"] ?: "jpg", (opts["w"] ?: "0").toInt()) }
                        else -> uris.forEachIndexed { i, u ->
                            if (job.state == Job.State.CANCELED) return@forEachIndexed
                            job.status = if (uris.size > 1) "File ${i + 1}/${uris.size}" else "Converting…"
                            outs += media(app, tool, u, dir, opts, range) { p -> job.progress = (i + p) / uris.size; Jobs.refreshNotification(app) }
                        }
                    }
                    if (job.state == Job.State.CANCELED) return@launch
                    job.status = "Saving…"
                    for (f in outs) { val uri = Storage.publish(app, f, f.name); withContext(Dispatchers.Main) { job.outputs.add(uri to f.name) } }
                    job.progress = 1f; job.state = Job.State.DONE
                    job.status = if (outs.size > 1) "${outs.size} files saved in Download/MediaFlow" else "Saved in Download/MediaFlow"
                    WorkService.done(app, "Conversion finished", job.title)
                } catch (e: Exception) {
                    if (job.state != Job.State.CANCELED) { job.state = Job.State.FAILED; job.status = "Failed"; job.error = (e.message ?: e.toString()).take(400) }
                } finally {
                    dir.deleteRecursively()
                    Jobs.refreshNotification(app)
                }
            }
        }
    }

    fun cancel(job: Job) { job.state = Job.State.CANCELED; job.status = "Canceled"; Ffmpeg.cancel() }

    private suspend fun delayMs(ms: Long) = kotlinx.coroutines.delay(ms)

    private fun base(name: String) = name.substringBeforeLast('.').ifEmpty { "file" }

    private fun media(ctx: Context, tool: Tool, uri: Uri, dir: File, o: Map<String, String>, range: Pair<Double, Double>?, prog: (Float) -> Unit): File {
        val input = Storage.importToWork(ctx, uri, File(dir, "in"))
        val dur = durationOf(ctx, uri)
        val b = base(input.name)
        val q = (o["q"] ?: "23").toInt()
        val args = mutableListOf<String>()
        val out: File
        var total = dur
        when (tool.id) {
            "tomp4" -> { out = File(dir, "$b.mp4"); args += listOf("-i", input.path) + Ffmpeg.h264(ctx, q) + listOf("-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart", out.path) }
            "compress" -> {
                out = File(dir, "$b (small).mp4")
                val h = (o["h"] ?: "720").toInt()
                args += listOf("-i", input.path)
                if (h > 0) args += listOf("-vf", "scale=-2:'min($h,ih)'")
                args += Ffmpeg.h264(ctx, (o["q"] ?: "28").toInt()) + listOf("-c:a", "aac", "-b:a", "96k", "-movflags", "+faststart", out.path)
            }
            "cut" -> {
                val (s, e) = range ?: (0.0 to dur)
                total = e - s
                val ext = input.extension.ifEmpty { "mp4" }
                out = File(dir, "$b (cut).$ext")
                args += listOf("-ss", "%.3f".format(java.util.Locale.US, s), "-i", input.path, "-t", "%.3f".format(java.util.Locale.US, e - s))
                args += if (o["fast"] == "1") listOf("-c", "copy", "-avoid_negative_ts", "make_zero") else (if (isAudio(ext)) listOf("-c:a", "aac", "-b:a", "192k") else Ffmpeg.h264(ctx, 20) + listOf("-c:a", "aac", "-b:a", "160k"))
                args += out.path
            }
            "toaudio" -> {
                val f = o["f"] ?: "mp3"
                out = File(dir, "$b.$f")
                args += listOf("-i", input.path, "-vn") + when (f) { "mp3" -> Ffmpeg.mp3(ctx); "wav" -> listOf("-c:a", "pcm_s16le"); else -> listOf("-c:a", "aac", "-b:a", "192k") } + out.path
            }
            "gif" -> {
                val (s, e) = range ?: (0.0 to minOf(dur, 6.0))
                total = e - s
                out = File(dir, "$b.gif")
                val w = o["w"] ?: "480"; val fps = o["fps"] ?: "15"
                args += listOf("-ss", "%.3f".format(java.util.Locale.US, s), "-t", "%.3f".format(java.util.Locale.US, e - s), "-i", input.path,
                    "-vf", "fps=$fps,scale=$w:-1:flags=lanczos,split[a][b];[a]palettegen=stats_mode=diff[p];[b][p]paletteuse=dither=bayer:bayer_scale=4", "-loop", "0", out.path)
            }
            "mute" -> { out = File(dir, "$b (no sound).mp4"); args += listOf("-i", input.path, "-an", "-c:v", "copy", out.path) }
            "rotate" -> {
                out = File(dir, "$b (rotated).mp4")
                val vf = when (o["r"]) { "ccw" -> "transpose=2"; "180" -> "transpose=1,transpose=1"; "hflip" -> "hflip"; else -> "transpose=1" }
                args += listOf("-i", input.path, "-vf", vf) + Ffmpeg.h264(ctx, 20) + listOf("-c:a", "copy", out.path)
            }
            "speed" -> {
                val s = (o["s"] ?: "2").toDouble()
                total = dur / s
                out = File(dir, "$b (${o["s"]}x).mp4")
                var at = s; val af = mutableListOf<String>()
                while (at > 2.0) { af += "atempo=2.0"; at /= 2.0 }
                while (at < 0.5) { af += "atempo=0.5"; at /= 0.5 }
                af += "atempo=$at"
                args += listOf("-i", input.path, "-filter_complex", "[0:v]setpts=PTS/$s[v];[0:a]${af.joinToString(",")}[a]", "-map", "[v]", "-map", "[a]") + Ffmpeg.h264(ctx, 20) + listOf("-c:a", "aac", out.path)
            }
            "audio" -> {
                val f = o["f"] ?: "mp3"
                out = File(dir, "$b.$f")
                args += listOf("-i", input.path, "-vn") + when (f) {
                    "mp3" -> Ffmpeg.mp3(ctx); "wav" -> listOf("-c:a", "pcm_s16le"); "flac" -> listOf("-c:a", "flac")
                    "ogg" -> if (Ffmpeg.has(ctx, "libvorbis")) listOf("-c:a", "libvorbis", "-q:a", "6") else listOf("-c:a", "libopus", "-b:a", "160k")
                    else -> listOf("-c:a", "aac", "-b:a", "192k")
                } + out.path
            }
            else -> error("Unknown tool")
        }
        var r = Ffmpeg.run(ctx, args, total, prog)
        // a "speed" video without sound: try again without the audio part
        if (r.code != 0 && tool.id == "speed" && r.log.contains("matches no streams")) {
            val a2 = listOf("-i", input.path, "-vf", "setpts=PTS/${o["s"]}", "-an") + Ffmpeg.h264(ctx, 20) + out.path
            r = Ffmpeg.run(ctx, a2, total, prog)
        }
        input.delete()
        if (r.code != 0 || !out.exists() || out.length() == 0L) throw Exception("The conversion failed: " + r.log.lines().filter { it.isNotBlank() }.takeLast(3).joinToString(" "))
        return out
    }

    private fun isAudio(ext: String) = ext.lowercase() in setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "wma")

    private fun decode(ctx: Context, uri: Uri, maxSide: Int): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            val src = ImageDecoder.createSource(ctx.contentResolver, uri)
            return ImageDecoder.decodeBitmap(src) { dec, info, _ ->
                dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width; val h = info.size.height
                if (maxSide > 0 && maxOf(w, h) > maxSide) { val k = maxSide.toFloat() / maxOf(w, h); dec.setTargetSize((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1)) }
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        if (maxSide > 0) while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: error("Cannot read this picture")
        if (maxSide > 0 && maxOf(bmp.width, bmp.height) > maxSide) { val k = maxSide.toFloat() / maxOf(bmp.width, bmp.height); return Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true) }
        return bmp
    }

    private fun convertImage(ctx: Context, uri: Uri, dir: File, fmt: String, maxSide: Int): File {
        var bmp = decode(ctx, uri, maxSide)
        val name = base(Storage.displayName(ctx, uri)) + "." + fmt
        val out = File(dir, name)
        if (fmt == "jpg" && bmp.hasAlpha()) { // JPG has no transparency: white background
            val c = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(c).apply { drawColor(Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
            bmp = c
        }
        val cf = when (fmt) { "png" -> Bitmap.CompressFormat.PNG; "webp" -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP; else -> Bitmap.CompressFormat.JPEG }
        out.outputStream().use { bmp.compress(cf, 92, it) }
        return out
    }

    private fun imagesToPdf(ctx: Context, uris: List<Uri>, dir: File, page: String, job: Job): File {
        val doc = PdfDocument()
        uris.forEachIndexed { i, u ->
            job.status = "Page ${i + 1}/${uris.size}"; job.progress = i.toFloat() / uris.size
            val bmp = decode(ctx, u, 2400)
            val (pw, ph) = if (page == "a4") (if (bmp.width > bmp.height) 842 to 595 else 595 to 842) else bmp.width.coerceAtMost(2400) to bmp.height.coerceAtMost(2400)
            val p = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, i + 1).create())
            val k = minOf(pw.toFloat() / bmp.width, ph.toFloat() / bmp.height)
            val m = Matrix().apply { postScale(k, k); postTranslate((pw - bmp.width * k) / 2, (ph - bmp.height * k) / 2) }
            p.canvas.drawColor(Color.WHITE)
            p.canvas.drawBitmap(bmp, m, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            doc.finishPage(p)
            bmp.recycle()
        }
        val out = File(dir, (if (uris.size == 1) base(Storage.displayName(ctx, uris[0])) else "Pictures") + ".pdf")
        out.outputStream().use { doc.writeTo(it) }
        doc.close()
        return out
    }

    private fun pdfToImages(ctx: Context, uri: Uri, dir: File, dpi: Int, job: Job): List<File> {
        val input = Storage.importToWork(ctx, uri, File(dir, "in"))
        val outs = mutableListOf<File>()
        val b = base(input.name)
        PdfRenderer(ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY)).use { r ->
            for (i in 0 until r.pageCount) {
                job.status = "Page ${i + 1}/${r.pageCount}"; job.progress = i.toFloat() / r.pageCount
                r.openPage(i).use { pg ->
                    val k = dpi / 72f
                    val bmp = Bitmap.createBitmap((pg.width * k).toInt().coerceAtMost(4000), (pg.height * k).toInt().coerceAtMost(4000), Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val f = File(dir, "$b - page ${i + 1}.jpg")
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                    bmp.recycle()
                    outs += f
                }
            }
        }
        input.delete()
        return outs
    }
}
