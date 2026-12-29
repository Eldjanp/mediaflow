package com.mediaflow.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID

/** The conversion tools of the phone version (same set as MediaFlow for Windows, where a phone can do it). */
object Converter {
    data class Opt(val key: String, val label: String, val choices: List<Pair<String, String>>, val def: String, val text: Boolean = false, val hint: String = "")
    data class Tool(
        val id: String, val group: String, val title: String, val desc: String, val icon: Int, val mimes: Array<String>,
        val multi: Boolean = true, val opts: List<Opt> = emptyList(), val range: Boolean = false, val ordered: Boolean = false,
    )

    private val VIDEO = arrayOf("video/*")
    private val AUDIO = arrayOf("audio/*")
    private val MEDIA = arrayOf("video/*", "audio/*")
    private val IMAGE = arrayOf("image/*")
    private val PDF = arrayOf("application/pdf")
    private val IMAGE_PDF = arrayOf("image/*", "application/pdf")
    private const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    private val SHEETS = arrayOf(XLSX, "text/csv", "text/comma-separated-values", "application/csv", "text/tab-separated-values")
    private val WORDS = arrayOf(
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/vnd.oasis.opendocument.text",
        "application/rtf", "text/rtf", "text/plain", "text/markdown", "text/x-markdown", "text/html", "application/octet-stream",
    )

    private val ON_OFF = listOf("1" to "On", "0" to "Off")
    private val Q = Opt("q", "Quality", listOf("18" to "High", "23" to "Good", "28" to "Small file"), "23")
    private val ABR = Opt("br", "Bitrate", listOf("320" to "320 kbps", "256" to "256 kbps", "192" to "192 kbps", "128" to "128 kbps"), "192")
    private val AFMT = listOf("mp3" to "MP3", "m4a" to "M4A", "aac" to "AAC", "wav" to "WAV", "flac" to "FLAC", "ogg" to "OGG", "opus" to "OPUS")
    private val SIZE = Opt("w", "Size", listOf("0" to "Same size", "3840" to "Max 3840 px", "2560" to "Max 2560 px", "1920" to "Max 1920 px", "1280" to "Max 1280 px", "800" to "Max 800 px"), "0")

    val GROUPS = listOf("Video & audio", "Images", "Documents")

    val TOOLS = listOf(
        // ---------- video & audio ----------
        Tool("venhance", "Video & audio", "Video enhancer", "Sharper, cleaner, steadier, brighter · upscale · 60 fps · clear sound", R.drawable.ic_spark, VIDEO, opts = listOf(
            Opt("sh", "Sharpen", ON_OFF, "1"), Opt("dn", "Remove noise", ON_OFF, "1"), Opt("col", "Brighter colours", ON_OFF, "1"),
            Opt("stab", "Steady (less shaking)", ON_OFF, "0"),
            Opt("up", "Upscale", listOf("0" to "No", "720" to "To 720p", "1080" to "To 1080p", "1440" to "To 1440p"), "0"),
            Opt("fps", "Smooth motion", listOf("0" to "No", "60" to "60 fps"), "0"),
            Opt("snd", "Clear sound", ON_OFF, "1"))),
        Tool("vconvert", "Video & audio", "Convert video", "MP4, MKV, WEBM, MOV, AVI · resize · compress", R.drawable.ic_video, VIDEO, opts = listOf(
            Opt("f", "Format", listOf("mp4" to "MP4", "mkv" to "MKV", "webm" to "WEBM", "mov" to "MOV", "avi" to "AVI", "3gp" to "3GP"), "mp4"),
            Opt("h", "Size", listOf("0" to "Same size", "2160" to "4K", "1080" to "1080p", "720" to "720p", "480" to "480p", "360" to "360p"), "0"), Q)),
        Tool("compress", "Video & audio", "Compress video", "Make videos much smaller", R.drawable.ic_video, VIDEO, opts = listOf(
            Opt("h", "Size", listOf("0" to "Same size", "1080" to "1080p", "720" to "720p", "480" to "480p"), "720"),
            Opt("q", "Compression", listOf("24" to "Light", "28" to "Medium", "32" to "Strong"), "28"))),
        Tool("cut", "Video & audio", "Cut / trim", "Keep only a part of a video or audio", R.drawable.ic_video, MEDIA, multi = false, range = true, opts = listOf(
            Opt("fast", "Mode", listOf("1" to "Fast (no quality loss)", "0" to "Exact (re-encode)"), "1"))),
        Tool("vimages", "Video & audio", "Video → Images", "Extract frames as JPG or PNG", R.drawable.ic_image, VIDEO, multi = false, opts = listOf(
            Opt("every", "One picture every", listOf("0.5" to "0.5 s", "1" to "1 s", "2" to "2 s", "5" to "5 s", "10" to "10 s"), "1"),
            Opt("f", "Format", listOf("jpg" to "JPG", "png" to "PNG"), "jpg"))),
        Tool("gif", "Video & audio", "Video → GIF", "Animated GIF from a part of a video", R.drawable.ic_image, VIDEO, multi = false, range = true, opts = listOf(
            Opt("w", "Width", listOf("320" to "320 px", "480" to "480 px", "640" to "640 px", "800" to "800 px"), "480"),
            Opt("fps", "Frames per second", listOf("10" to "10", "15" to "15", "20" to "20", "25" to "25"), "15"))),
        Tool("toaudio", "Video & audio", "Video → Audio", "Extract the sound as MP3, M4A, WAV, FLAC…", R.drawable.ic_music, VIDEO, opts = listOf(Opt("f", "Format", AFMT, "mp3"), ABR)),
        Tool("audio", "Video & audio", "Convert audio", "MP3, M4A, AAC, WAV, FLAC, OGG, OPUS", R.drawable.ic_music, AUDIO, opts = listOf(Opt("f", "Format", AFMT, "mp3"), ABR)),
        Tool("volume", "Video & audio", "Louder / even volume", "Fix quiet or uneven sound in video or audio", R.drawable.ic_music, MEDIA, opts = listOf(
            Opt("m", "Change", listOf("norm" to "Even out (normalize)", "6" to "+6 dB", "10" to "+10 dB", "-6" to "−6 dB"), "norm"))),
        Tool("mute", "Video & audio", "Remove the sound", "Video without audio", R.drawable.ic_video, VIDEO),
        Tool("rotate", "Video & audio", "Rotate / flip video", "Turn a sideways video", R.drawable.ic_video, VIDEO, opts = listOf(
            Opt("r", "Turn", listOf("cw" to "90° right", "ccw" to "90° left", "180" to "180°", "hflip" to "Mirror", "vflip" to "Upside down"), "cw"))),
        Tool("speed", "Video & audio", "Speed up / slow down", "0.25× to 4×", R.drawable.ic_video, VIDEO, opts = listOf(
            Opt("s", "Speed", listOf("0.25" to "0.25×", "0.5" to "0.5×", "0.75" to "0.75×", "1.25" to "1.25×", "1.5" to "1.5×", "2" to "2×", "4" to "4×"), "2"))),
        // ---------- images ----------
        Tool("image", "Images", "Convert images", "JPG, PNG, WEBP, BMP, GIF, TIFF, ICO · resize", R.drawable.ic_image, IMAGE, opts = listOf(
            Opt("f", "Format", listOf("jpg" to "JPG", "png" to "PNG", "webp" to "WEBP", "bmp" to "BMP", "gif" to "GIF", "tiff" to "TIFF", "ico" to "ICO"), "jpg"), SIZE)),
        Tool("imgcompress", "Images", "Compress / resize images", "Smaller files for web, email or social media", R.drawable.ic_image, IMAGE, opts = listOf(
            Opt("c", "Compression", listOf("85" to "Light", "70" to "Medium", "50" to "Strong"), "70"),
            Opt("w", "Size", listOf("0" to "Same size", "2560" to "Max 2560 px", "1920" to "Max 1920 px", "1280" to "Max 1280 px", "1080" to "Max 1080 px", "800" to "Max 800 px"), "1920"),
            Opt("f", "Save as", listOf("jpg" to "JPG", "webp" to "WEBP (smallest)"), "jpg"))),
        Tool("imgvideo", "Images", "Images → Video", "Slideshow video (MP4). Pick a song too to add music", R.drawable.ic_video, arrayOf("image/*", "audio/*"), ordered = true, opts = listOf(
            Opt("d", "Each picture", listOf("1" to "1 s", "2" to "2 s", "3" to "3 s", "5" to "5 s", "8" to "8 s"), "3"),
            Opt("sz", "Shape", listOf("1920x1080" to "Wide 16:9", "1080x1920" to "Tall 9:16 (Reels)", "1080x1080" to "Square", "1080x1350" to "4:5"), "1920x1080"),
            Opt("fade", "Fade between pictures", ON_OFF, "1"))),
        Tool("imgpdf", "Images", "Images → PDF", "One PDF with all images, or one PDF per image", R.drawable.ic_doc, IMAGE, ordered = true, opts = listOf(
            Opt("one", "Result", listOf("1" to "One PDF", "0" to "One PDF per image"), "1"),
            Opt("p", "Page", listOf("a4" to "A4", "fit" to "Size of the picture"), "a4"))),
        Tool("imgenhance", "Images", "Image enhancer", "Upscale ×2/×4, remove noise, sharpen, better colours", R.drawable.ic_spark, IMAGE, opts = listOf(
            Opt("k", "Upscale", listOf("1" to "No", "2" to "×2", "4" to "×4"), "2"),
            Opt("s", "Strength", listOf("1" to "Light", "2" to "Normal", "3" to "Strong"), "2"))),
        Tool("imgexcel", "Images", "Image → Excel (OCR)", "Tables from photos, screenshots or scanned PDFs to .xlsx", R.drawable.ic_table, IMAGE_PDF),
        Tool("pngexcel", "Images", "PNG → Excel", "Tables in PNG pictures or screenshots to an .xlsx workbook", R.drawable.ic_table, arrayOf("image/png")),
        Tool("jpgexcel", "Images", "JPG / JPEG → Excel", "Tables in photos (JPG, JPEG) to an .xlsx workbook", R.drawable.ic_table, arrayOf("image/jpeg")),
        Tool("imgtext", "Images", "Image → Text / Word (OCR)", "Read the text in photos, screenshots or scanned PDFs", R.drawable.ic_doc, IMAGE_PDF, opts = listOf(
            Opt("f", "Save as", listOf("docx" to "Word (.docx)", "txt" to "Text (.txt)"), "docx"))),
        // ---------- documents ----------
        Tool("pdfword", "Documents", "PDF → Word", "Editable .docx document", R.drawable.ic_doc, PDF),
        Tool("pdfexcel", "Documents", "PDF → Excel", "Tables to an .xlsx workbook", R.drawable.ic_table, PDF),
        Tool("pdfimg", "Documents", "PDF → Images", "Each page as PNG, JPG or WEBP", R.drawable.ic_image, PDF, multi = false, opts = listOf(
            Opt("f", "Format", listOf("jpg" to "JPG", "png" to "PNG", "webp" to "WEBP"), "jpg"),
            Opt("dpi", "Quality", listOf("100" to "Normal", "150" to "High", "220" to "Very high", "300" to "Print"), "150"))),
        Tool("pdftext", "Documents", "PDF → Text", "Plain text (.txt)", R.drawable.ic_doc, PDF),
        Tool("wordpdf", "Documents", "Word → PDF", "DOCX, ODT, RTF, TXT, Markdown, HTML", R.drawable.ic_doc, WORDS),
        Tool("excelpdf", "Documents", "Excel → PDF", "XLSX, CSV", R.drawable.ic_table, SHEETS),
        Tool("pdfmerge", "Documents", "Merge PDFs", "Join several PDFs into one (use ▲▼ to order)", R.drawable.ic_doc, PDF, ordered = true),
        Tool("pdfsplit", "Documents", "Split PDF", "One file per page, or by page ranges", R.drawable.ic_doc, PDF, multi = false, opts = listOf(
            Opt("m", "Split", listOf("1" to "Every page", "2" to "Every 2 pages", "5" to "Every 5 pages", "10" to "Every 10 pages", "r" to "My ranges"), "1"),
            Opt("ranges", "My ranges (when “My ranges” is chosen)", emptyList(), "", text = true, hint = "e.g. 1-3, 4, 5-10"))),
        Tool("sheet", "Documents", "Excel ↔ CSV", "XLSX → CSV, or CSV → XLSX", R.drawable.ic_table, SHEETS),
    )

    private val FFMPEG = setOf("venhance", "vconvert", "compress", "cut", "vimages", "gif", "toaudio", "audio", "volume", "mute", "rotate", "speed", "imgvideo", "imgenhance", "image")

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
                    if (tool.id in FFMPEG) while (!MediaFlowApp.engineReady.value && MediaFlowApp.engineError.value == null && waited < 600) { delayMs(500); waited++ }
                    Jobs.refreshNotification(app)
                    val outs = run(app, tool, uris, opts, range, dir, job)
                    if (job.state == Job.State.CANCELED) return@launch
                    if (outs.isEmpty()) throw Exception("Nothing was made")
                    job.status = "Saving…"
                    for (f in outs) { val uri = Storage.publish(app, f, f.name); withContext(Dispatchers.Main) { job.outputs.add(uri to f.name) } }
                    job.progress = 1f; job.state = Job.State.DONE
                    job.status = if (outs.size > 1) "${outs.size} files saved in Download/MediaFlow" else "Saved in Download/MediaFlow"
                    WorkService.done(app, "Conversion finished", job.title)
                } catch (e: Throwable) {
                    if (job.state != Job.State.CANCELED) {
                        job.state = Job.State.FAILED; job.status = "Failed"
                        job.error = (if (e is OutOfMemoryError) "Not enough memory on the phone for this file." else e.message ?: e.toString()).take(400)
                    }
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
    private fun f3(d: Double) = "%.3f".format(Locale.US, d)
    private fun isPdf(ctx: Context, u: Uri) = (ctx.contentResolver.getType(u) ?: "") == "application/pdf" || Storage.displayName(ctx, u).lowercase().endsWith(".pdf")

    private fun eachFile(ctx: Context, uris: List<Uri>, job: Job, word: String, block: (Int, Uri) -> List<File>): List<File> {
        val outs = mutableListOf<File>()
        uris.forEachIndexed { i, u ->
            if (job.state == Job.State.CANCELED) return outs
            job.status = if (uris.size > 1) "$word ${i + 1}/${uris.size}" else "Working…"
            job.progress = i.toFloat() / uris.size
            Jobs.refreshNotification(ctx)
            outs += block(i, u)
        }
        return outs
    }

    private fun run(ctx: Context, tool: Tool, uris: List<Uri>, o: Map<String, String>, range: Pair<Double, Double>?, dir: File, job: Job): List<File> = when (tool.id) {
        "image" -> eachFile(ctx, uris, job, "Picture") { _, u -> listOf(convertImage(ctx, u, dir, o["f"] ?: "jpg", (o["w"] ?: "0").toInt())) }
        "imgcompress" -> eachFile(ctx, uris, job, "Picture") { _, u -> listOf(compressImage(ctx, u, dir, (o["c"] ?: "70").toInt(), (o["w"] ?: "0").toInt(), o["f"] ?: "jpg")) }
        "imgenhance" -> eachFile(ctx, uris, job, "Picture") { _, u -> listOf(enhanceImage(ctx, u, dir, (o["k"] ?: "2").toInt(), (o["s"] ?: "2").toInt())) }
        "imgvideo" -> listOf(imagesToVideo(ctx, uris, dir, o, job))
        "imgpdf" -> if (o["one"] == "0") eachFile(ctx, uris, job, "Picture") { _, u -> listOf(imagesToPdf(ctx, listOf(u), dir, o["p"] ?: "a4", job)) } else listOf(imagesToPdf(ctx, uris, dir, o["p"] ?: "a4", job))
        "imgexcel", "pngexcel", "jpgexcel" -> listOf(ocrToExcel(ctx, uris, dir, job))
        "imgtext" -> listOf(ocrToText(ctx, uris, dir, o["f"] ?: "docx", job))
        "pdfword" -> eachFile(ctx, uris, job, "PDF") { _, u -> listOf(pdfToWordOrText(ctx, u, dir, "docx", job)) }
        "pdftext" -> eachFile(ctx, uris, job, "PDF") { _, u -> listOf(pdfToWordOrText(ctx, u, dir, "txt", job)) }
        "pdfexcel" -> eachFile(ctx, uris, job, "PDF") { _, u -> listOf(pdfToExcel(ctx, u, dir, job)) }
        "pdfimg" -> pdfToImages(ctx, uris[0], dir, (o["dpi"] ?: "150").toInt(), o["f"] ?: "jpg", job)
        "pdfmerge" -> {
            if (uris.size < 2) throw Exception("Choose at least 2 PDF files")
            job.status = "Joining ${uris.size} PDFs…"
            val ins = uris.mapIndexed { i, u -> Storage.importToWork(ctx, u, File(dir, "in$i")) }
            val out = File(dir, base(ins[0].name) + " (merged).pdf")
            PdfTools.merge(ctx, ins, out); listOf(out)
        }
        "pdfsplit" -> {
            val input = Storage.importToWork(ctx, uris[0], File(dir, "in"))
            val n = PdfTools.pageCount(input)
            val ranges = if (o["m"] == "r") PdfTools.parseRanges(o["ranges"] ?: "", n) else PdfTools.everyN(n, (o["m"] ?: "1").toInt())
            if (ranges.isEmpty()) throw Exception("Write the page ranges, e.g. 1-3, 4, 5-$n (the PDF has $n pages)")
            job.status = "Making ${ranges.size} files…"
            PdfTools.split(ctx, input, ranges, dir, base(input.name))
        }
        "wordpdf" -> eachFile(ctx, uris, job, "Document") { _, u -> listOf(wordToPdf(ctx, u, dir)) }
        "excelpdf" -> eachFile(ctx, uris, job, "Workbook") { _, u ->
            val input = Storage.importToWork(ctx, u, File(dir, "in"))
            val out = File(dir, base(input.name) + ".pdf")
            Office.tablesToPdf(readSheets(input), out); input.delete(); listOf(out)
        }
        "sheet" -> eachFile(ctx, uris, job, "File") { _, u ->
            val input = Storage.importToWork(ctx, u, File(dir, "in"))
            val res = if (isCsv(input)) {
                val out = File(dir, base(input.name) + ".xlsx"); Office.writeXlsx(out, listOf(base(input.name) to Office.readCsv(input))); listOf(out)
            } else {
                val sheets = Office.readXlsx(input)
                sheets.map { (n, rows) -> File(dir, if (sheets.size == 1) base(input.name) + ".csv" else base(input.name) + " - " + n.replace(Regex("[\\\\/:*?\"<>|]"), " ") + ".csv").also { Office.writeCsv(it, rows) } }
            }
            input.delete(); res
        }
        "vimages" -> media(ctx, tool, uris[0], dir, o, null) { job.progress = it; Jobs.refreshNotification(ctx) }
        else -> {
            val outs = mutableListOf<File>()
            uris.forEachIndexed { i, u ->
                if (job.state == Job.State.CANCELED) return@forEachIndexed
                job.status = if (uris.size > 1) "File ${i + 1}/${uris.size}" else "Converting…"
                outs += media(ctx, tool, u, dir, o, range) { p -> job.progress = (i + p) / uris.size; Jobs.refreshNotification(ctx) }
            }
            outs
        }
    }

    private fun isCsv(f: File) = f.extension.lowercase() in setOf("csv", "tsv", "txt")
    private fun readSheets(f: File) = if (isCsv(f)) listOf(base(f.name) to Office.readCsv(f)) else Office.readXlsx(f)

    // ================= ffmpeg tools =================
    private fun audioArgs(ctx: Context, f: String, br: String): List<String> = when (f) {
        "mp3" -> if (Ffmpeg.has(ctx, "libmp3lame")) listOf("-c:a", "libmp3lame", "-b:a", "${br}k") else throw Exception("MP3 is not available on this phone, choose M4A")
        "wav" -> listOf("-c:a", "pcm_s16le")
        "flac" -> listOf("-c:a", "flac")
        "ogg" -> if (Ffmpeg.has(ctx, "libvorbis")) listOf("-c:a", "libvorbis", "-b:a", "${br}k") else if (Ffmpeg.has(ctx, "libopus")) listOf("-c:a", "libopus", "-b:a", "${br.toInt().coerceAtMost(256)}k") else throw Exception("OGG is not available, choose MP3 or M4A")
        "opus" -> if (Ffmpeg.has(ctx, "libopus")) listOf("-c:a", "libopus", "-b:a", "${br.toInt().coerceAtMost(256)}k") else throw Exception("OPUS is not available, choose MP3 or M4A")
        else -> listOf("-c:a", "aac", "-b:a", "${br}k")
    }

    private fun media(ctx: Context, tool: Tool, uri: Uri, dir: File, o: Map<String, String>, range: Pair<Double, Double>?, prog: (Float) -> Unit): List<File> {
        val input = Storage.importToWork(ctx, uri, File(dir, "in"))
        val dur = durationOf(ctx, uri)
        val b = base(input.name)
        val q = (o["q"] ?: "23").toInt()
        val args = mutableListOf<String>()
        var out: File
        var total = dur
        var many: File? = null
        when (tool.id) {
            "vconvert" -> {
                val f = o["f"] ?: "mp4"
                out = File(dir, "$b.$f")
                val h = (o["h"] ?: "0").toInt()
                args += listOf("-i", input.path)
                val vf = mutableListOf<String>()
                if (h > 0) vf += "scale=-2:'min($h,ih)'"
                if (f == "3gp") vf += "scale='min(704,iw)':-2"
                if (vf.isNotEmpty()) args += listOf("-vf", vf.joinToString(","))
                args += when (f) {
                    "webm" -> when {
                        Ffmpeg.has(ctx, "libvpx-vp9") -> listOf("-c:v", "libvpx-vp9", "-crf", "${q + 9}", "-b:v", "0", "-deadline", "realtime", "-cpu-used", "8", "-row-mt", "1")
                        Ffmpeg.has(ctx, "libvpx") -> listOf("-c:v", "libvpx", "-crf", "${q + 6}", "-b:v", "3M", "-deadline", "realtime", "-cpu-used", "8")
                        else -> throw Exception("WEBM video is not available on this phone, choose MP4 or MKV")
                    } + when { Ffmpeg.has(ctx, "libopus") -> listOf("-c:a", "libopus", "-b:a", "128k"); Ffmpeg.has(ctx, "libvorbis") -> listOf("-c:a", "libvorbis", "-b:a", "160k"); else -> listOf("-an") }
                    "avi" -> listOf("-c:v", "mpeg4", "-vtag", "xvid", "-q:v", ((q - 14) / 3).coerceIn(2, 12).toString()) + (if (Ffmpeg.has(ctx, "libmp3lame")) listOf("-c:a", "libmp3lame", "-b:a", "192k") else listOf("-c:a", "ac3", "-b:a", "192k"))
                    "3gp" -> Ffmpeg.h264(ctx, q + 4) + listOf("-c:a", "aac", "-b:a", "64k", "-ac", "1", "-ar", "22050")
                    "mkv" -> Ffmpeg.h264(ctx, q) + listOf("-c:a", "aac", "-b:a", "192k")
                    else -> Ffmpeg.h264(ctx, q) + listOf("-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart")
                }
                args += out.path
            }
            "venhance" -> {
                out = File(dir, "$b (enhanced).mp4")
                val vf = mutableListOf<String>()
                if (o["stab"] == "1") vf += "deshake"
                if (o["dn"] != "0") vf += "hqdn3d=3:2:4:3"
                val up = (o["up"] ?: "0").toInt()
                if (up > 0) vf += "scale=-2:'max($up,ih)':flags=lanczos"
                if (o["sh"] != "0") vf += "unsharp=5:5:0.9:5:5:0"
                if (o["col"] != "0") vf += "eq=brightness=0.03:contrast=1.07:saturation=1.18:gamma=1.04"
                if (o["fps"] == "60") vf += "framerate=fps=60"
                vf += "format=yuv420p"
                args += listOf("-i", input.path, "-vf", vf.joinToString(",")) + Ffmpeg.h264(ctx, 19)
                if (o["snd"] != "0") args += listOf("-af", "highpass=f=70,afftdn=nf=-25,loudnorm=I=-16:TP=-1.5:LRA=11")
                args += listOf("-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", out.path)
            }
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
                args += listOf("-ss", f3(s), "-i", input.path, "-t", f3(e - s))
                args += if (o["fast"] == "1") listOf("-c", "copy", "-avoid_negative_ts", "make_zero") else (if (isAudio(ext)) listOf("-c:a", "aac", "-b:a", "192k") else Ffmpeg.h264(ctx, 20) + listOf("-c:a", "aac", "-b:a", "160k"))
                args += out.path
            }
            "vimages" -> {
                val every = (o["every"] ?: "1").toDouble()
                val f = o["f"] ?: "jpg"
                many = File(dir, "frames").apply { mkdirs() }
                out = File(many, "$b - %04d.$f")
                args += listOf("-i", input.path, "-vf", "fps=1/$every", "-frames:v", "600") + (if (f == "jpg") listOf("-q:v", "2") else emptyList()) + out.path
            }
            "toaudio", "audio" -> {
                val f = o["f"] ?: "mp3"
                out = File(dir, "$b.$f")
                args += listOf("-i", input.path, "-vn", "-map_metadata", "0") + audioArgs(ctx, f, o["br"] ?: "192") + out.path
            }
            "volume" -> {
                val ext = input.extension.lowercase().ifEmpty { "mp4" }
                val audioOnly = isAudio(ext)
                out = File(dir, "$b (louder).${if (audioOnly) (if (ext in setOf("mp3", "m4a", "wav", "flac", "ogg", "opus")) ext else "m4a") else "mp4"}")
                val af = if (o["m"] == "norm" || o["m"] == null) "loudnorm=I=-14:TP=-1:LRA=11" else "volume=${o["m"]}dB,alimiter=limit=0.97"
                args += listOf("-i", input.path, "-af", af)
                args += if (audioOnly) audioArgs(ctx, if (out.extension == "m4a") "m4a" else out.extension, "192") else listOf("-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart")
                args += out.path
            }
            "gif" -> {
                val (s, e) = range ?: (0.0 to minOf(dur, 6.0))
                total = e - s
                out = File(dir, "$b.gif")
                val w = o["w"] ?: "480"; val fps = o["fps"] ?: "15"
                args += listOf("-ss", f3(s), "-t", f3(e - s), "-i", input.path,
                    "-vf", "fps=$fps,scale=$w:-1:flags=lanczos,split[a][b];[a]palettegen=stats_mode=diff[p];[b][p]paletteuse=dither=bayer:bayer_scale=4", "-loop", "0", out.path)
            }
            "mute" -> { out = File(dir, "$b (no sound).mp4"); args += listOf("-i", input.path, "-an", "-c:v", "copy", out.path) }
            "rotate" -> {
                out = File(dir, "$b (rotated).mp4")
                val vf = when (o["r"]) { "ccw" -> "transpose=2"; "180" -> "transpose=1,transpose=1"; "hflip" -> "hflip"; "vflip" -> "vflip"; else -> "transpose=1" }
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
            else -> error("Unknown tool")
        }
        var r = Ffmpeg.run(ctx, args, total, prog)
        // a video without sound: try again without the audio part
        if (r.code != 0 && tool.id == "speed" && (r.log.contains("matches no streams") || r.log.contains("Stream specifier"))) {
            val a2 = listOf("-i", input.path, "-vf", "setpts=PTS/${o["s"]}", "-an") + Ffmpeg.h264(ctx, 20) + out.path
            r = Ffmpeg.run(ctx, a2, total, prog)
        }
        input.delete()
        if (many != null) {
            val list = many.listFiles()?.filter { it.length() > 0 }?.sortedBy { it.name } ?: emptyList()
            if (r.code != 0 || list.isEmpty()) throw Exception("The conversion failed: " + lastLines(r.log))
            return list
        }
        if (r.code != 0 || !out.exists() || out.length() == 0L) throw Exception("The conversion failed: " + lastLines(r.log))
        return listOf(out)
    }

    private fun lastLines(log: String) = log.lines().filter { it.isNotBlank() }.takeLast(3).joinToString(" ")
    private fun isAudio(ext: String) = ext.lowercase() in setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "wma", "amr")

    // ================= pictures =================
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

    private fun onWhite(bmp: Bitmap): Bitmap {
        if (!bmp.hasAlpha()) return bmp
        val c = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        Canvas(c).apply { drawColor(Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
        return c
    }

    private fun webp(lossless: Boolean = false): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= 30) (if (lossless) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP_LOSSY) else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP

    private fun writeBmp(bmp: Bitmap, out: File) {
        val w = bmp.width; val h = bmp.height; val rowSize = (w * 3 + 3) / 4 * 4
        val size = 54 + rowSize * h
        val hdr = ByteBuffer.allocate(54).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put('B'.code.toByte()).put('M'.code.toByte()).putInt(size).putInt(0).putInt(54)
        hdr.putInt(40).putInt(w).putInt(h).putShort(1).putShort(24).putInt(0).putInt(rowSize * h).putInt(2835).putInt(2835).putInt(0).putInt(0)
        val px = IntArray(w); val row = ByteArray(rowSize)
        FileOutputStream(out).buffered().use { s ->
            s.write(hdr.array())
            for (y in h - 1 downTo 0) {
                bmp.getPixels(px, 0, w, 0, y, w, 1)
                for (x in 0 until w) { val c = px[x]; row[x * 3] = (c and 0xFF).toByte(); row[x * 3 + 1] = (c shr 8 and 0xFF).toByte(); row[x * 3 + 2] = (c shr 16 and 0xFF).toByte() }
                s.write(row)
            }
        }
    }

    private fun writeIco(bmp: Bitmap, out: File) {
        val k = minOf(1f, 256f / maxOf(bmp.width, bmp.height))
        val sw = bmp.width * k; val sh = bmp.height * k
        val sideI = maxOf(sw, sh).toInt().coerceIn(16, 256)
        val sq = Bitmap.createBitmap(sideI, sideI, Bitmap.Config.ARGB_8888)
        val side = sideI.toFloat()
        Canvas(sq).drawBitmap(bmp, null, RectF((side - sw) / 2, (side - sh) / 2, (side + sw) / 2, (side + sh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        val png = ByteArrayOutputStream().also { sq.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val dim = if (sq.width >= 256) 0 else sq.width
        val hdr = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
        hdr.putShort(0).putShort(1).putShort(1)
        hdr.put(dim.toByte()).put(dim.toByte()).put(0).put(0).putShort(1).putShort(32).putInt(png.size).putInt(22)
        out.outputStream().use { it.write(hdr.array()); it.write(png) }
    }

    private fun convertImage(ctx: Context, uri: Uri, dir: File, fmt: String, maxSide: Int): File {
        var bmp = decode(ctx, uri, if (maxSide > 0) maxSide else 8000)
        val b = base(Storage.displayName(ctx, uri))
        val out = File(dir, "$b.$fmt")
        when (fmt) {
            "jpg" -> { bmp = onWhite(bmp); out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) } }
            "png" -> out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            "webp" -> out.outputStream().use { bmp.compress(webp(), 90, it) }
            "bmp" -> writeBmp(onWhite(bmp), out)
            "ico" -> writeIco(bmp, out)
            "gif", "tiff" -> {
                val tmp = File(dir, "tmp-$b.png"); tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                val a = if (fmt == "gif") listOf("-i", tmp.path, "-vf", "split[a][b];[a]palettegen[p];[b][p]paletteuse", out.path) else listOf("-i", tmp.path, "-compression_algo", "deflate", out.path)
                val r = Ffmpeg.run(ctx, a); tmp.delete()
                if (r.code != 0 || !out.exists()) throw Exception("Could not make ${fmt.uppercase()}: " + lastLines(r.log))
            }
        }
        bmp.recycle()
        return out
    }

    private fun compressImage(ctx: Context, uri: Uri, dir: File, quality: Int, maxSide: Int, fmt: String): File {
        val bmp = onWhite(decode(ctx, uri, if (maxSide > 0) maxSide else 8000))
        val out = File(dir, base(Storage.displayName(ctx, uri)) + " (small)." + fmt)
        out.outputStream().use { bmp.compress(if (fmt == "webp") webp() else Bitmap.CompressFormat.JPEG, quality, it) }
        bmp.recycle()
        return out
    }

    private fun enhanceImage(ctx: Context, uri: Uri, dir: File, scale: Int, strength: Int): File {
        val bmp = decode(ctx, uri, 4000)
        val name = base(Storage.displayName(ctx, uri))
        val tmp = File(dir, "src-$name.png"); tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val k = minOf(scale.toFloat(), 8000f / maxOf(bmp.width, bmp.height)).coerceAtLeast(1f)
        val w = ((bmp.width * k).toInt() / 2) * 2; val h = ((bmp.height * k).toInt() / 2) * 2
        val alpha = bmp.hasAlpha(); bmp.recycle()
        val sh = when (strength) { 1 -> "0.5"; 3 -> "1.4"; else -> "0.9" }
        val dn = when (strength) { 1 -> "1:1:2:2"; 3 -> "3:3:4:4"; else -> "2:2:3:3" }
        val sat = when (strength) { 1 -> "1.05"; 3 -> "1.22"; else -> "1.12" }
        val vf = "hqdn3d=$dn,scale=$w:$h:flags=lanczos,unsharp=5:5:$sh:5:5:0,eq=contrast=1.05:saturation=$sat:gamma=1.02"
        val out = File(dir, "$name (enhanced).${if (alpha) "png" else "jpg"}")
        val r = Ffmpeg.run(ctx, listOf("-i", tmp.path, "-vf", vf) + (if (alpha) emptyList() else listOf("-q:v", "2")) + out.path)
        tmp.delete()
        if (r.code != 0 || !out.exists()) throw Exception("Could not improve the picture: " + lastLines(r.log))
        return out
    }

    private fun imagesToVideo(ctx: Context, uris: List<Uri>, dir: File, o: Map<String, String>, job: Job): File {
        val pics = uris.filter { (ctx.contentResolver.getType(it) ?: "").startsWith("image") }
        val song = uris.firstOrNull { (ctx.contentResolver.getType(it) ?: "").startsWith("audio") }
        if (pics.isEmpty()) throw Exception("Choose some pictures")
        val (vw, vh) = (o["sz"] ?: "1920x1080").split('x').map { it.toInt() }
        val d = (o["d"] ?: "3").toDouble()
        val frames = File(dir, "frames").apply { mkdirs() }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val dim = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(0.45f, 0.45f, 0.45f, 1f) }) }
        pics.forEachIndexed { i, u ->
            job.status = "Picture ${i + 1}/${pics.size}"; job.progress = i * 0.3f / pics.size
            val src = decode(ctx, u, 2400)
            val frame = Bitmap.createBitmap(vw, vh, Bitmap.Config.ARGB_8888)
            val c = Canvas(frame); c.drawColor(Color.BLACK)
            // blurred background (tiny picture blown up), then the whole picture on top
            val cover = maxOf(vw.toFloat() / src.width, vh.toFloat() / src.height)
            val tiny = Bitmap.createScaledBitmap(src, (src.width / 24).coerceAtLeast(1), (src.height / 24).coerceAtLeast(1), true)
            val cw = src.width * cover; val ch = src.height * cover
            c.drawBitmap(tiny, null, RectF((vw - cw) / 2, (vh - ch) / 2, (vw + cw) / 2, (vh + ch) / 2), dim)
            val fit = minOf(vw.toFloat() / src.width, vh.toFloat() / src.height)
            val fw = src.width * fit; val fh = src.height * fit
            c.drawBitmap(src, null, RectF((vw - fw) / 2, (vh - fh) / 2, (vw + fw) / 2, (vh + fh) / 2), paint)
            File(frames, "f%04d.jpg".format(i)).outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            tiny.recycle(); src.recycle(); frame.recycle()
        }
        // repeat the last picture so it also stays on screen for its full time
        File(frames, "f%04d.jpg".format(pics.size - 1)).copyTo(File(frames, "f%04d.jpg".format(pics.size)))
        val total = d * pics.size
        val out = File(dir, (if (pics.size == 1) base(Storage.displayName(ctx, pics[0])) else "Slideshow") + ".mp4")
        val vf = mutableListOf("fps=30")
        if (o["fade"] != "0" && d >= 1.0) {
            // dip to black at every change of picture: a = 0 at the change, 1 in the middle
            val f = f3(minOf(0.4, d / 4)); val dd = f3(d)
            val a = "clip(min(mod(t,$dd),$dd-mod(t,$dd))/$f,0,1)"
            vf += "eq=brightness='$a-1':saturation='$a':eval=frame"
        }
        vf += "format=yuv420p"
        val args = mutableListOf("-framerate", "1/${f3(d)}", "-i", File(frames, "f%04d.jpg").path)
        if (song != null) args += listOf("-stream_loop", "-1", "-i", Storage.importToWork(ctx, song, File(dir, "song")).path)
        args += listOf("-vf", vf.joinToString(",")) + Ffmpeg.h264(ctx, 20) + listOf("-t", f3(total))
        if (song != null) args += listOf("-map", "0:v", "-map", "1:a", "-af", "afade=t=out:st=${f3((total - 2).coerceAtLeast(0.0))}:d=2", "-c:a", "aac", "-b:a", "192k")
        args += listOf("-movflags", "+faststart", out.path)
        job.status = "Making the video…"
        val r = Ffmpeg.run(ctx, args, total, onProgress = { job.progress = 0.3f + it * 0.7f; Jobs.refreshNotification(ctx) })
        if (r.code != 0 || !out.exists() || out.length() == 0L) throw Exception("The video failed: " + lastLines(r.log))
        return out
    }

    private fun imagesToPdf(ctx: Context, uris: List<Uri>, dir: File, page: String, job: Job): File {
        val doc = PdfDocument()
        uris.forEachIndexed { i, u ->
            if (uris.size > 1) { job.status = "Page ${i + 1}/${uris.size}"; job.progress = i.toFloat() / uris.size }
            val bmp = decode(ctx, u, 2400)
            val (pw, ph) = if (page == "a4") (if (bmp.width > bmp.height) 842 to 595 else 595 to 842) else bmp.width.coerceAtMost(2400) to bmp.height.coerceAtMost(2400)
            val p = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, i + 1).create())
            val k = minOf(pw.toFloat() / bmp.width, ph.toFloat() / bmp.height)
            val m = Matrix().apply { postScale(k, k); postTranslate((pw - bmp.width * k) / 2, (ph - bmp.height * k) / 2) }
            p.canvas.drawColor(Color.WHITE)
            p.canvas.drawBitmap(bmp, m, Paint(Paint.FILTER_BITMAP_FLAG))
            doc.finishPage(p)
            bmp.recycle()
        }
        var out = File(dir, (if (uris.size == 1) base(Storage.displayName(ctx, uris[0])) else "Pictures") + ".pdf")
        var n = 2
        while (out.exists()) out = File(dir, out.nameWithoutExtension.substringBefore(" (") + " ($n).pdf").also { n++ }
        out.outputStream().use { doc.writeTo(it) }
        doc.close()
        return out
    }

    // ================= OCR & documents =================
    /** Every picture (or every page of a PDF) read with OCR: name → result. */
    private fun ocrPages(ctx: Context, uris: List<Uri>, dir: File, job: Job, each: (String, Bitmap) -> Unit) {
        uris.forEachIndexed { i, u ->
            if (job.state == Job.State.CANCELED) return
            val name = base(Storage.displayName(ctx, u))
            if (isPdf(ctx, u)) {
                val f = Storage.importToWork(ctx, u, File(dir, "ocr$i"))
                PdfTools.render(f, 200, 3000) { p, n, bmp ->
                    job.status = "Reading ${if (uris.size > 1) "file ${i + 1}/${uris.size}, " else ""}page $p/$n…"
                    job.progress = (i + (p - 1f) / n) / uris.size; Jobs.refreshNotification(ctx)
                    each(if (n > 1) "$name p$p" else name, bmp)
                }
                f.delete()
            } else {
                job.status = if (uris.size > 1) "Reading picture ${i + 1}/${uris.size}…" else "Reading the picture…"
                job.progress = i.toFloat() / uris.size; Jobs.refreshNotification(ctx)
                val bmp = decode(ctx, u, 3000)
                each(name, bmp); bmp.recycle()
            }
        }
    }

    private fun ocrToExcel(ctx: Context, uris: List<Uri>, dir: File, job: Job): File {
        val sheets = mutableListOf<Pair<String, Table>>()
        ocrPages(ctx, uris, dir, job) { name, bmp -> sheets += name to Tables.build(Ocr.words(Ocr.read(bmp))) }
        if (sheets.all { it.second.isEmpty() }) throw Exception("No text was found in the picture")
        val out = File(dir, (if (uris.size == 1) base(Storage.displayName(ctx, uris[0])) else "Tables") + ".xlsx")
        Office.writeXlsx(out, sheets)
        return out
    }

    private fun ocrToText(ctx: Context, uris: List<Uri>, dir: File, fmt: String, job: Job): File {
        val pages = mutableListOf<String>()
        ocrPages(ctx, uris, dir, job) { _, bmp -> pages += Ocr.text(Ocr.read(bmp)) }
        if (pages.all { it.isBlank() }) throw Exception("No text was found")
        val out = File(dir, (if (uris.size == 1) base(Storage.displayName(ctx, uris[0])) else "Text") + "." + fmt)
        if (fmt == "txt") out.writeText(pages.joinToString("\n\n\u000C\n\n"))
        else Office.writeDocx(out, pages.map { pg -> pg.split("\n\n").filter { it.isNotBlank() } })
        return out
    }

    private fun pdfToWordOrText(ctx: Context, uri: Uri, dir: File, fmt: String, job: Job): File {
        val input = Storage.importToWork(ctx, uri, File(dir, "in"))
        job.status = "Reading the text…"
        var pages = PdfTools.pageTexts(ctx, input)
        if (pages.sumOf { it.trim().length } < 20 * pages.size.coerceAtLeast(1)) {
            // scanned PDF: read the pages with OCR
            val o = mutableListOf<String>()
            PdfTools.render(input, 200, 3000) { p, n, bmp -> job.status = "Scanned PDF – reading page $p/$n…"; job.progress = (p - 1f) / n; Jobs.refreshNotification(ctx); o += Ocr.text(Ocr.read(bmp)) }
            pages = o
        }
        val out = File(dir, base(input.name) + "." + fmt)
        if (fmt == "txt") out.writeText(pages.joinToString("\n\u000C\n") { it.trimEnd() })
        else Office.writeDocx(out, pages.map { Office.paragraphs(it) })
        input.delete()
        return out
    }

    private fun pdfToExcel(ctx: Context, uri: Uri, dir: File, job: Job): File {
        val input = Storage.importToWork(ctx, uri, File(dir, "in"))
        val b = base(input.name)
        job.status = "Finding the tables…"
        var pages = PdfTools.pageWords(ctx, input).map { Tables.build(it) }
        if (pages.all { it.isEmpty() }) {
            val o = mutableListOf<Table>()
            PdfTools.render(input, 200, 3000) { p, n, bmp -> job.status = "Scanned PDF – reading page $p/$n…"; job.progress = (p - 1f) / n; o += Tables.build(Ocr.words(Ocr.read(bmp))) }
            pages = o
        }
        val out = File(dir, "$b.xlsx")
        Office.writeXlsx(out, pages.mapIndexed { i, t -> "Page ${i + 1}" to t })
        input.delete()
        return out
    }

    private fun wordToPdf(ctx: Context, uri: Uri, dir: File): File {
        val input = Storage.importToWork(ctx, uri, File(dir, "in"))
        val ext = input.extension.lowercase()
        val mime = ctx.contentResolver.getType(uri) ?: ""
        val text: CharSequence = when {
            ext == "docx" || mime.contains("wordprocessingml") -> Office.readDocx(input)
            ext == "odt" || mime.contains("opendocument.text") -> Office.readOdt(input)
            ext == "rtf" || mime.contains("rtf") -> Office.readRtf(input)
            ext in setOf("md", "markdown") || mime.contains("markdown") -> Office.readMarkdown(input)
            ext in setOf("html", "htm") || mime == "text/html" -> Office.readHtml(input)
            ext == "doc" -> throw Exception("Old .doc files are not supported on the phone. Save it as .docx first.")
            else -> input.readText()
        }
        val out = File(dir, base(input.name) + ".pdf")
        Office.textToPdf(text, out)
        input.delete()
        return out
    }

    private fun pdfToImages(ctx: Context, uri: Uri, dir: File, dpi: Int, fmt: String, job: Job): List<File> {
        val input = Storage.importToWork(ctx, uri, File(dir, "in"))
        val outs = mutableListOf<File>()
        val b = base(input.name)
        val cf = when (fmt) { "png" -> Bitmap.CompressFormat.PNG; "webp" -> webp(); else -> Bitmap.CompressFormat.JPEG }
        PdfTools.render(input, dpi, 5000) { i, n, bmp ->
            job.status = "Page $i/$n"; job.progress = (i - 1f) / n; Jobs.refreshNotification(ctx)
            val f = File(dir, "$b - page $i.$fmt")
            f.outputStream().use { bmp.compress(cf, if (fmt == "png") 100 else 90, it) }
            outs += f
        }
        input.delete()
        return outs
    }
}
