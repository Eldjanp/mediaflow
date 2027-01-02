package com.mediaflow.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

/** How the subtitles look in the video. */
data class SubStyle(
    val show: String = "translation",   // original | translation | both
    val size: String = "m",              // s | m | l | xl
    val color: String = "white",         // white | yellow | cyan
    val bg: String = "outline",          // outline | box | none
    val pos: String = "bottom",          // bottom | top
    val names: Boolean = false,          // write the speaker name before the line
    val colors: Boolean = true,          // a different colour per speaker
    val output: String = "soft",         // soft = subtitle tracks attached to a copy of the video | srt = only files | burn
    val res: String = "orig",            // orig | 720 | 1080
) {
    fun toJson() = JSONObject().put("show", show).put("size", size).put("color", color).put("bg", bg).put("pos", pos).put("names", names).put("colors", colors).put("output", output).put("res", res)
    companion object {
        fun from(o: JSONObject?) = if (o == null) SubStyle() else SubStyle(o.optString("show", "translation"), o.optString("size", "m"), o.optString("color", "white"), o.optString("bg", "outline"), o.optString("pos", "bottom"), o.optBoolean("names", false), o.optBoolean("colors", true), o.optString("output", "soft"), o.optString("res", "orig"))
    }
}

/** A transcription that stays on the phone until it is deleted (so it can be edited and played again). */
class TProject(val id: String, val dir: File) {
    var title by mutableStateOf("")
    var sourceName = ""
    var lang = "auto"          // language chosen
    var detected = ""          // language found by Whisper
    var target = ""            // translation language ("" = none)
    var speakersMode = "auto"  // off | auto | 2..6
    var duration = 0.0
    var created = System.currentTimeMillis()
    var style by mutableStateOf(SubStyle())
    val cues = mutableStateListOf<Cue>()
    val names = mutableStateListOf<String>()
    var videoUri by mutableStateOf<String?>(null)   // last video with subtitles (in Download/MediaFlow)
    var ready by mutableStateOf(false)               // the transcription finished
    var timing by mutableStateOf("")
    val source get() = dir.listFiles()?.firstOrNull { it.name.startsWith("source.") }

    fun hasTranslation() = cues.any { !it.translation.isNullOrBlank() }
    fun showMode() = if (!hasTranslation()) "original" else style.show

    fun save() {
        val o = JSONObject().put("title", title).put("sourceName", sourceName).put("lang", lang).put("detected", detected).put("target", target)
            .put("speakersMode", speakersMode).put("duration", duration).put("created", created).put("style", style.toJson())
            .put("cues", Subs.toJson(cues)).put("names", JSONArray(names.toList())).put("videoUri", videoUri ?: "").put("ready", ready).put("timing", timing)
        File(dir, "project.json.tmp").apply { writeText(o.toString()); renameTo(File(dir, "project.json")) }
    }

    /** Subtitle file for the player (the way the style shows them). */
    fun playerSrt(): File = File(dir, "player.srt").apply { writeText(Subs.toSrt(cues, showMode(), names, style.names)) }

    /** The subtitles for the player, with the other choices (original / translation / both) to switch in the player. */
    fun playItem(): PItem? {
        val src = source ?: return null
        val alts = mutableListOf<Pair<String, File>>()
        if (hasTranslation()) {
            val tn = Cloud.LANGS.firstOrNull { it.first == target }?.second ?: target
            val on = Cloud.LANGS.firstOrNull { it.first == detected }?.second ?: "Original"
            alts += tn to File(dir, "player_tr.srt").apply { writeText(Subs.toSrt(cues, "translation", names, style.names)) }
            alts += on to File(dir, "player_orig.srt").apply { writeText(Subs.toSrt(cues, "original", names, style.names)) }
            alts += "$tn + $on" to File(dir, "player_both.srt").apply { writeText(Subs.toSrt(cues, "both", names, style.names)) }
        }
        return PItem(android.net.Uri.fromFile(src), title, playerSrt(), false, alts)
    }

    companion object {
        fun load(dir: File): TProject? = try {
            val o = JSONObject(File(dir, "project.json").readText())
            TProject(dir.name, dir).apply {
                title = o.optString("title"); sourceName = o.optString("sourceName"); lang = o.optString("lang", "auto"); detected = o.optString("detected")
                target = o.optString("target"); speakersMode = o.optString("speakersMode", "auto"); duration = o.optDouble("duration", 0.0)
                created = o.optLong("created", dir.lastModified()); style = SubStyle.from(o.optJSONObject("style"))
                cues.addAll(Subs.fromJson(o.optJSONArray("cues") ?: JSONArray()))
                o.optJSONArray("names")?.let { a -> for (i in 0 until a.length()) names += a.getString(i) }
                videoUri = o.optString("videoUri").ifEmpty { null }; ready = o.optBoolean("ready", cues.isNotEmpty()); timing = o.optString("timing")
            }
        } catch (_: Exception) { null }
    }
}

object Transcriber {
    val projects = mutableStateListOf<TProject>()
    /** project id → its running job */
    val running = mutableStateOf(mapOf<String, Job>())
    private val procs = java.util.concurrent.ConcurrentHashMap<String, MutableSet<Process>>()
    private val canceled = HashSet<String>()

    fun root(ctx: Context) = File(ctx.filesDir, "transcripts").apply { mkdirs() }

    fun loadAll(ctx: Context) {
        if (projects.isNotEmpty()) return
        val list = root(ctx).listFiles()?.filter { it.isDirectory }?.mapNotNull { TProject.load(it) }?.sortedByDescending { it.created } ?: emptyList()
        projects.addAll(list)
    }

    fun delete(p: TProject) { cancel(p); projects.remove(p); p.dir.deleteRecursively() }

    fun cancel(p: TProject) {
        synchronized(canceled) { canceled += p.id }
        procs[p.id]?.forEach { it.destroy() }
        running.value[p.id]?.let { it.state = Job.State.CANCELED; it.status = "Canceled" }
    }

    private fun isCanceled(id: String) = synchronized(canceled) { id in canceled }

    data class Options(val lang: String, val target: String, val speakers: String, val style: SubStyle)

    /** Import → analyse → find speakers → transcribe → translate → subtitles into the video. */
    fun start(ctx: Context, uri: Uri, o: Options) {
        val app = ctx.applicationContext
        val id = UUID.randomUUID().toString().take(12)
        val p = TProject(id, File(root(app), id).apply { mkdirs() })
        p.sourceName = Storage.displayName(app, uri); p.title = p.sourceName.substringBeforeLast('.')
        p.lang = o.lang; p.target = o.target; p.speakersMode = o.speakers; p.style = o.style
        p.save()
        projects.add(0, p)
        launch(app, p, "Transcribe") { job -> transcribe(app, p, uri, job); render(app, p, job) }
    }

    /** Transcribe the same video again (new settings), from the copy kept in the app. */
    fun redo(ctx: Context, p: TProject, o: Options) = launch(ctx.applicationContext, p, "Transcribe") { job ->
        p.lang = o.lang; p.target = o.target; p.speakersMode = o.speakers; p.style = o.style
        transcribe(ctx.applicationContext, p, null, job); render(ctx.applicationContext, p, job)
    }

    /** Make the video / files again after editing the text or the style. */
    fun rerender(ctx: Context, p: TProject) = launch(ctx.applicationContext, p, "Subtitles") { job -> render(ctx.applicationContext, p, job) }

    /** Translate again (another language) and make the files again. */
    fun retranslate(ctx: Context, p: TProject, target: String) = launch(ctx.applicationContext, p, "Translate") { job ->
        p.target = target
        translate(p, job)
        render(ctx.applicationContext, p, job)
    }

    private fun launch(app: Context, p: TProject, what: String, block: suspend (Job) -> Unit) {
        if (running.value.containsKey(p.id)) return
        synchronized(canceled) { canceled -= p.id }
        val job = Job(p.id, "transcribe", "$what · ${p.title}")
        running.value = running.value + (p.id to job)
        MediaFlowApp.scope.launch {
            Jobs.add(Jobs.transcriptions, job)
            job.worker = MediaFlowApp.scope.launch(Dispatchers.IO) {
                try {
                    var waited = 0
                    while (!MediaFlowApp.engineReady.value && MediaFlowApp.engineError.value == null && waited < 600) { job.status = "Preparing…"; kotlinx.coroutines.delay(500); waited++ }
                    block(job)
                    job.progress = 1f; job.state = Job.State.DONE
                    if (job.status.isBlank() || !(job.status.startsWith("Saved") || job.status.startsWith("Ready"))) job.status = "Done"
                    WorkService.done(app, "Subtitles ready", p.title)
                } catch (e: Throwable) {
                    if (e is CanceledError || isCanceled(p.id)) { job.state = Job.State.CANCELED; job.status = "Canceled" }
                    else { job.state = Job.State.FAILED; job.status = "Failed"; job.error = (if (e is OutOfMemoryError) "Not enough memory on the phone." else e.message ?: e.toString()).take(400) }
                } finally {
                    File(p.dir, "audio.pcm").delete()
                    p.dir.listFiles()?.filter { it.name.startsWith("piece") || it.name.startsWith("sub_") || it.name == "list.txt" }?.forEach { it.delete() }
                    File(p.dir, "png").deleteRecursively()
                    p.save()
                    withContext(Dispatchers.Main) { running.value = running.value - p.id }
                    Jobs.refreshNotification(app)
                }
            }
        }
    }

    private fun step(app: Context, job: Job, status: String, prog: Float) { job.status = status; job.progress = prog; Jobs.refreshNotification(app) }

    private fun ff(app: Context, p: TProject, args: List<String>, dur: Double, prog: (Float) -> Unit): Ffmpeg.Result {
        if (isCanceled(p.id)) throw CanceledError()
        var proc: Process? = null
        val r = Ffmpeg.run(app, args, dur, prog, onProcess = { proc = it; procs.getOrPut(p.id) { java.util.Collections.synchronizedSet(mutableSetOf()) }.add(it) })
        proc?.let { procs[p.id]?.remove(it) }
        if (isCanceled(p.id)) throw CanceledError()
        return r
    }

    private fun elapsed(from: Long): String { val s = (System.currentTimeMillis() - from) / 1000; return "%d:%02d".format(s / 60, s % 60) }

    private suspend fun transcribe(app: Context, p: TProject, uri: Uri?, job: Job) {
        val t0 = System.currentTimeMillis()
        val timing = mutableListOf<String>()
        var tStep = t0
        fun lap(name: String) { timing += "$name ${elapsed(tStep)}"; tStep = System.currentTimeMillis() }
        // 1. the video is copied into the app, so it can be edited and played later
        val src: File
        if (uri != null) {
            step(app, job, "Importing the video…", -1f)
            val ext = p.sourceName.substringAfterLast('.', "mp4").lowercase().take(5)
            src = File(p.dir, "source.$ext")
            app.contentResolver.openInputStream(uri)!!.use { i -> src.outputStream().use { o -> i.copyTo(o, 1 shl 16) } }
            lap("import")
        } else src = p.source ?: throw Exception("The copy of the video was deleted")
        tStep = System.currentTimeMillis()
        p.detected = if (p.lang != "auto") p.lang else ""
        p.duration = Converter.durationOf(app, Uri.fromFile(src))
        // 2. audio for analysis and for Whisper
        val pcm = File(p.dir, "audio.pcm")
        step(app, job, "Reading the audio…", 0f)
        var r = ff(app, p, listOf("-i", src.path, "-vn", "-ac", "1", "-ar", "16000", "-f", "s16le", pcm.path), p.duration) { job.progress = it * 0.08f; Jobs.refreshNotification(app) }
        if (r.code != 0 || pcm.length() < 3200) throw Exception(if (r.log.contains("does not contain any stream") || r.log.contains("matches no streams")) "This video has no sound." else "Could not read the audio: " + r.log.lines().filter { it.isNotBlank() }.takeLast(2).joinToString(" "))
        if (p.duration <= 0) p.duration = pcm.length() / 32000.0
        lap("audio")
        // 3. analyse: pauses (to cut long audio) and voices (for the speakers)
        step(app, job, "Analysing the audio…", 0.08f)
        val an = AudioAnalysis.run(pcm, p.speakersMode != "off", { job.progress = 0.08f + it * 0.1f; Jobs.refreshNotification(app) }) { isCanceled(p.id) }
        lap("analysis")
        val pieces = an.cuts(300.0)
        // 4. transcribe piece by piece (5-minute pieces: Whisper skips less in short pieces)
        val useMp3 = Ffmpeg.has(app, "libmp3lame")
        var lang = p.lang
        val cues = mutableListOf<Cue>()
        // loudness above which a window counts as "someone may be talking"
        val sorted = an.energy.filter { it > -99f }.sorted()
        val floor = if (sorted.isEmpty()) -60f else sorted[(sorted.size * 0.15).toInt().coerceIn(0, sorted.size - 1)]
        val thr = maxOf(floor + 12f, -48f)
        fun speechIn(x: Double, y: Double): Double {
            val s0 = (x / an.win).toInt().coerceAtLeast(0); val s1 = (y / an.win).toInt().coerceAtMost(an.windows - 1)
            var n = 0; for (w in s0..s1) if (an.energy[w] > thr) n++
            return n * an.win
        }
        val idx = java.util.concurrent.atomic.AtomicInteger(0)
        fun whisper(x: Double, y: Double, prompt: String?, strict: Boolean = false, onStatus: (String) -> Unit = { st -> job.status = st; Jobs.refreshNotification(app) }): MutableList<Cue> {
            val l = lang
            val cache = File(p.dir, "cache/${l}_${f3(x)}_${f3(y)}.json")
            val res = if (cache.exists()) JSONObject(cache.readText()) else {
                val piece = File(p.dir, "piece${idx.getAndIncrement()}." + if (useMp3) "mp3" else "m4a")
                val rr = ff(app, p, listOf("-f", "s16le", "-ar", "16000", "-ac", "1", "-ss", f3(x), "-t", f3(y - x), "-i", pcm.path) +
                    (if (useMp3) listOf("-c:a", "libmp3lame", "-b:a", "64k") else listOf("-c:a", "aac", "-b:a", "64k")) + piece.path, 0.0) {}
                if (rr.code != 0) throw Exception("Could not prepare the audio")
                // finished parts are kept, so "Transcribe again" after a stop does not send them again
                Cloud.transcribe(app, piece, l, prompt, onStatus) { isCanceled(p.id) }.also { piece.delete(); cache.parentFile?.mkdirs(); cache.writeText(it.toString()) }
            }
            val dl = LANG_CODES[res.optString("language").lowercase()] ?: res.optString("language").take(2)
            synchronized(this@Transcriber) { if (p.detected.isEmpty() && dl.isNotEmpty()) { p.detected = dl; if (lang == "auto" && dl.length == 2) lang = dl } }
            val sg = mutableListOf<JSONObject>(); val wd = mutableListOf<JSONObject>()
            res.optJSONArray("segments")?.let { arr -> for (k in 0 until arr.length()) arr.getJSONObject(k).let { o -> o.put("start", o.getDouble("start") + x); o.put("end", o.getDouble("end") + x); sg += o } }
            res.optJSONArray("words")?.let { arr -> for (k in 0 until arr.length()) arr.getJSONObject(k).let { o -> o.put("start", o.getDouble("start") + x); o.put("end", o.getDouble("end") + x); wd += o } }
            return buildCues(sg, wd, strict)
        }
        // 4a. each part: Groq (3 parts at a time) → missed-speech check → translation, all overlapping
        val results = arrayOfNulls<MutableList<Cue>>(pieces.size)
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val translated = java.util.concurrent.atomic.AtomicInteger(0)
        val wantTr = p.target.isNotEmpty()
        fun progressText() = (if (pieces.size > 1) "Groq: ${done.get()}/${pieces.size} parts" else "Transcribing (Groq)") +
            (if (wantTr) " · translated ${translated.get()}/${pieces.size}" else "") + " · ${elapsed(t0)}"
        step(app, job, progressText(), 0.18f)
        val tGroq = System.currentTimeMillis()
        var startAt = 0
        if (lang == "auto") { results[0] = whisper(pieces[0].first, pieces[0].second, null); startAt = 1 }
        coroutineScope {
            val gate = kotlinx.coroutines.sync.Semaphore(3)
            val trGate = kotlinx.coroutines.sync.Semaphore(2)
            pieces.indices.map { i ->
                async(Dispatchers.IO) {
                    val (a, b) = pieces[i]
                    val pc = gate.withPermit {
                        val pc = if (i < startAt) results[i]!! else whisper(a, b, null)
                        // places where someone talks but no text came back (only very sure text is kept)
                        var tries = 0
                        while (tries < 3) {
                            val edges = listOf(a) + pc.sortedBy { it.start }.flatMap { listOf(it.start, it.end) } + listOf(b)
                            val gap = edges.chunked(2).filter { it.size == 2 }.map { it[0] to it[1] }
                                .firstOrNull { (x, y) -> y - x >= 8.0 && speechIn(x, y) >= 4.0 && !checked(x, y) } ?: break
                            tries++
                            synchronized(checkedGaps) { markChecked(gap.first, gap.second) }
                            val gx = (gap.first - 0.4).coerceAtLeast(0.0); val gy = (gap.second + 0.4).coerceAtMost(an.duration)
                            val more = whisper(gx, gy, null, strict = true)
                            pc += more.filter { c -> c.start >= gap.first - 0.5 && c.end <= gap.second + 0.5 && pc.none { o -> o.start < c.end && c.start < o.end } }
                        }
                        pc.sortBy { it.start }
                        pc
                    }
                    results[i] = pc
                    done.incrementAndGet()
                    job.progress = 0.18f + 0.6f * (done.get() + translated.get()) / (pieces.size * (if (wantTr) 2 else 1))
                    job.status = progressText(); Jobs.refreshNotification(app)
                    // translate this part now, while the next parts are being transcribed
                    if (wantTr && pc.isNotEmpty()) trGate.withPermit {
                        val sl = lang.takeIf { it.length == 2 } ?: p.detected.takeIf { it.length == 2 } ?: "auto"
                        if (p.target != sl) {
                            val tr = translateLines(app, pc, sl, p.target, {}, { st -> job.status = st; Jobs.refreshNotification(app) }) { isCanceled(p.id) }
                            pc.forEachIndexed { k, c -> c.translation = tr[k] }
                        }
                        translated.incrementAndGet()
                        job.progress = 0.18f + 0.6f * (done.get() + translated.get()) / (pieces.size * 2)
                        job.status = progressText(); Jobs.refreshNotification(app)
                    }
                }
            }.awaitAll()
        }
        timing += "Groq${if (wantTr) " + translation" else ""} ${elapsed(tGroq)}"
        pieces.indices.forEach { cues += results[it] ?: mutableListOf() }
        checkedGaps.clear()
        fixCues(cues)
        // 4c. subtitles only while someone talks: trim lines to the sound, drop lines over silence
        tighten(cues, an, thr)
        if (cues.isEmpty()) throw Exception("No speech was found in this video.")
        // 5. speakers
        if (p.speakersMode != "off") {
            step(app, job, "Detecting the speakers…", 0.82f)
            tStep = System.currentTimeMillis()
            val n = Speakers.detect(an, cues, p.speakersMode.toIntOrNull() ?: 0)
            withContext(Dispatchers.Main) { p.names.clear(); for (k in 0 until n) p.names += "Speaker ${k + 1}" }
            lap("speakers")
        }
        withContext(Dispatchers.Main) { p.cues.clear(); p.cues.addAll(cues); p.ready = true }
        pcm.delete()
        p.save()
        // 6. translation of anything still missing
        tStep = System.currentTimeMillis()
        translate(p, job, onlyMissing = true)
        p.timing = "Done in ${elapsed(t0)} (" + timing.joinToString(" · ") + ")"
    }

    private fun translateLines(app: Context, cues: List<Cue>, sl: String, tl: String, prog: (Float) -> Unit, status: (String) -> Unit, canceled: () -> Boolean): List<String> =
        if (AiPrefs.get(app, "trEngine", "ai") == "ai") Cloud.translateAi(app, cues.map { it.text.replace('\n', ' ') }, sl, tl, prog, status, canceled)
        else translateBySentence(cues, sl, tl, prog, canceled)

    private suspend fun translate(p: TProject, job: Job, onlyMissing: Boolean = false) {
        if (p.target.isEmpty() || p.target == p.detected) { withContext(Dispatchers.Main) { p.cues.forEach { it.translation = null } }; return }
        val app = MediaFlowApp.instance
        val list = p.cues.toList().filter { !onlyMissing || it.translation.isNullOrBlank() }
        if (list.isEmpty()) return
        val tname = Cloud.LANGS.firstOrNull { it.first == p.target }?.second ?: p.target
        job.status = "Translating to $tname…"
        val sl = p.detected.takeIf { it.length == 2 } ?: "auto"
        val tr = translateLines(app, list, sl, p.target, { job.progress = 0.84f + it * 0.1f; Jobs.refreshNotification(app) }, { st -> job.status = st; Jobs.refreshNotification(app) }) { isCanceled(p.id) }
        withContext(Dispatchers.Main) {
            list.forEachIndexed { i, c -> c.translation = tr[i] }
            val copy = p.cues.toList(); p.cues.clear(); p.cues.addAll(copy)
        }
        p.save()
    }

    /**
     * Google translates half-sentences badly. Lines that belong to one sentence are translated together,
     * then the translation is shared out over the lines again.
     */
    private fun translateBySentence(cues: List<Cue>, sl: String, tl: String, prog: (Float) -> Unit, canceled: () -> Boolean): List<String> =
        // lines now follow sentences, so each line is translated as it is and stays exactly under its own time
        Cloud.translate(cues.map { it.text.replace('\n', ' ').trim() }, sl, tl, prog, canceled)

    /** Cuts [text] into pieces with the same proportions as [lens], at spaces (after a comma if one is near). */
    private fun splitLike(text: String, lens: List<Int>): List<String> {
        val t = text.trim()
        val total = lens.sum().coerceAtLeast(1)
        val cuts = mutableListOf<Int>()
        var acc = 0
        for (k in 0 until lens.size - 1) {
            acc += lens[k]
            val ideal = (t.length.toDouble() * acc / total).toInt().coerceIn(1, t.length - 1)
            val from = (cuts.lastOrNull() ?: 0) + 1
            val window = (maxOf(from, ideal - 14))..minOf(t.length - 1, ideal + 14)
            val punct = window.filter { i -> t[i] == ' ' && i > 0 && t[i - 1] in ",;:—–" }.minByOrNull { kotlin.math.abs(it - ideal) }
            val space = punct ?: (0..t.length).asSequence().flatMap { d -> sequenceOf(ideal - d, ideal + d) }.firstOrNull { it in from until t.length && t[it] == ' ' } ?: ideal
            cuts += space.coerceAtLeast(from)
        }
        val res = mutableListOf<String>(); var st = 0
        for (cpos in cuts) { res += t.substring(st, cpos.coerceIn(st, t.length)).trim(); st = cpos.coerceIn(st, t.length) }
        res += t.substring(st).trim()
        // never an empty line: borrow a word from a neighbour
        for (k in res.indices) if (res[k].isEmpty()) res[k] = "…"
        return res
    }

    /** Subtitle files + the video with subtitles (as chosen in the style). */
    private suspend fun render(app: Context, p: TProject, job: Job) {
        val st = p.style
        val mode = p.showMode()
        val base = p.title.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifEmpty { "video" }
        // subtitle files
        step(app, job, "Saving the subtitles…", 0.94f)
        val tag = if (mode == "original") (p.detected.ifEmpty { "orig" }) else if (mode == "both") "${p.target}+${p.detected}" else p.target
        val srt = File(p.dir, "sub_$base.$tag.srt").apply { writeText(Subs.toSrt(p.cues, mode, p.names, st.names)) }
        val outs = mutableListOf(srt)
        if (p.hasTranslation() && mode != "original") outs += File(p.dir, "sub_$base.${p.detected.ifEmpty { "orig" }}.srt").apply { writeText(Subs.toSrt(p.cues, "original", p.names, st.names)) }
        outs += File(p.dir, "sub_$base.txt").apply { writeText(Subs.toTxt(p.cues, if (mode == "original") "original" else "translation", p.names, p.names.size > 1)) }
        for (f in outs) Storage.publish(app, f, f.name.removePrefix("sub_"))
        val src = p.source ?: throw Exception("The original video was removed")
        if (st.output == "srt") { job.status = "Ready – press “Play with subtitles” (SRT files saved in Download/MediaFlow)"; return }
        val isVideo = hasVideo(app, src)
        if (!isVideo) { job.status = "Saved the subtitles (the file has no picture)"; return }
        val out: File
        if (st.output == "soft") {
            // subtitles attached to a copy of the video as tracks (no re-encoding: fast, exact times when skipping)
            step(app, job, "Attaching the subtitles to the video…", -1f)
            val mkv = src.extension.lowercase() in setOf("mkv", "webm", "avi", "flv", "wmv")
            out = File(p.dir, "sub_$base (subtitles).${if (mkv) "mkv" else "mp4"}")
            val tracks = mutableListOf<Pair<File, String>>()   // file → language
            if (p.hasTranslation()) {
                tracks += File(p.dir, "sub_t.srt").apply { writeText(Subs.toSrt(p.cues, "translation", p.names, st.names)) } to p.target
                tracks += File(p.dir, "sub_o.srt").apply { writeText(Subs.toSrt(p.cues, "original", p.names, st.names)) } to p.detected
            } else tracks += File(p.dir, "sub_o.srt").apply { writeText(Subs.toSrt(p.cues, "original", p.names, st.names)) } to p.detected
            fun args(audio: String): List<String> {
                val a = mutableListOf("-i", src.path)
                tracks.forEach { a += listOf("-i", it.first.path) }
                a += listOf("-map", "0:v:0", "-map", "0:a?")
                tracks.indices.forEach { a += listOf("-map", "${it + 1}:0") }
                a += listOf("-c:v", "copy", "-c:a", audio, "-c:s", if (mkv) "srt" else "mov_text")
                tracks.forEachIndexed { i, (_, lang) ->
                    val name = Cloud.LANGS.firstOrNull { it.first == lang }?.second ?: lang
                    a += listOf("-metadata:s:s:$i", "language=${iso3(lang)}", "-metadata:s:s:$i", "title=$name", "-disposition:s:$i", if (i == 0) "default" else "0")
                }
                if (!mkv) a += listOf("-movflags", "+faststart")
                a += out.path
                return a
            }
            var r = ff(app, p, args("copy"), p.duration) { job.progress = it; Jobs.refreshNotification(app) }
            if (r.code != 0) { out.delete(); r = ff(app, p, args("aac"), p.duration) { job.progress = it; Jobs.refreshNotification(app) } }
            tracks.forEach { it.first.delete() }
            if (r.code != 0 || !out.exists()) throw Exception("Could not attach the subtitles: " + r.log.lines().filter { it.isNotBlank() }.takeLast(2).joinToString(" "))
        } else {
            out = burn(app, p, src, base, job)
        }
        step(app, job, "Saving the video…", 0.99f)
        val uri = Storage.publish(app, out, out.name.removePrefix("sub_"))
        out.delete()
        p.videoUri = uri.toString()
        job.outputs.add(uri to out.name.removePrefix("sub_"))
        job.status = "Saved in Download/MediaFlow"
    }

    private fun hasVideo(ctx: Context, f: File) = try {
        MediaMetadataRetriever().run { setDataSource(f.path); val v = extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO); release(); v == "yes" }
    } catch (_: Exception) { true }

    /** Draws every line as a picture and lays the pictures over the video with ffmpeg. */
    private fun burn(app: Context, p: TProject, src: File, base: String, job: Job): File {
        step(app, job, "Drawing the subtitles…", 0f)
        val mmr = MediaMetadataRetriever(); mmr.setDataSource(src.path)
        var w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1280
        var h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 720
        val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        mmr.release()
        if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
        // smaller output: scale first, draw subtitles at the final size
        val limit = p.style.res.toIntOrNull()
        var scale: String? = null
        if (limit != null && minOf(w, h) > limit) {
            val k = limit.toDouble() / minOf(w, h)
            w = ((w * k).toInt() / 2) * 2; h = ((h * k).toInt() / 2) * 2
            scale = "scale=$w:$h"
        }
        val st = p.style
        val mode = p.showMode()
        val short = minOf(w, h).toFloat()
        val fontPx = short * when (st.size) { "s" -> 0.042f; "l" -> 0.068f; "xl" -> 0.082f; else -> 0.054f }
        val bandH = (minOf(h * 0.45f, fontPx * 1.3f * (if (mode == "both") 5.2f else 3.4f) + fontPx)).toInt().coerceAtLeast(16) / 2 * 2
        val margin = (h * 0.045f).toInt()
        val pngDir = File(p.dir, "png").apply { deleteRecursively(); mkdirs() }
        val blank = File(pngDir, "blank.png")
        Bitmap.createBitmap(w, bandH, Bitmap.Config.ARGB_8888).apply { blank.outputStream().use { o -> compress(Bitmap.CompressFormat.PNG, 100, o) }; recycle() }
        val list = StringBuilder("ffconcat version 1.0\n")
        var t = 0.0
        val cues = p.cues.toList().sortedBy { it.start }
        cues.forEachIndexed { i, c ->
            val s = maxOf(c.start, t)
            val e = minOf(c.end, cues.getOrNull(i + 1)?.start ?: c.end).coerceAtLeast(s + 0.05)
            if (s - t > 0.001) list.append("file '${blank.path}'\nduration ${f3(s - t)}\n")
            val f = File(pngDir, "c$i.png")
            drawCue(c, p, w, bandH, fontPx, f)
            list.append("file '${f.path}'\nduration ${f3(e - s)}\n")
            t = e
            if (i % 20 == 0) { job.progress = 0.15f * i / cues.size; Jobs.refreshNotification(app); if (isCanceled(p.id)) throw CanceledError() }
        }
        list.append("file '${blank.path}'\nduration ${f3(maxOf(1.0, p.duration - t + 1))}\nfile '${blank.path}'\n")
        val lf = File(p.dir, "list.txt").apply { writeText(list.toString()) }
        val y = if (st.pos == "top") "$margin" else "H-h-$margin"
        val pre = if (scale != null) "[0:v]$scale[b];[b]" else "[0:v]"
        val out = File(p.dir, "sub_$base (subtitles).mp4")
        step(app, job, "Putting the subtitles into the video…", 0.15f)
        val r = ff(app, p, listOf("-i", src.path, "-f", "concat", "-safe", "0", "-i", lf.path,
            "-filter_complex", "[1:v]format=rgba[s];$pre[s]overlay=0:$y:eof_action=pass:repeatlast=0:format=auto,format=yuv420p[v]",
            "-map", "[v]", "-map", "0:a?") + Ffmpeg.h264(app, 21) + listOf("-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", out.path), p.duration) { job.progress = 0.15f + it * 0.84f; Jobs.refreshNotification(app) }
        pngDir.deleteRecursively(); lf.delete()
        if (r.code != 0 || !out.exists() || out.length() == 0L) throw Exception("Could not make the video: " + r.log.lines().filter { it.isNotBlank() }.takeLast(2).joinToString(" "))
        return out
    }

    val SPEAKER_COLORS = intArrayOf(Color.WHITE, Color.rgb(255, 214, 10), Color.rgb(80, 220, 255), Color.rgb(140, 255, 120), Color.rgb(255, 150, 200), Color.rgb(255, 170, 90))

    private fun drawCue(c: Cue, p: TProject, w: Int, bandH: Int, fontPx: Float, out: File) {
        val st = p.style
        val mode = p.showMode()
        val baseColor = when (st.color) { "yellow" -> Color.rgb(255, 214, 10); "cyan" -> Color.rgb(80, 220, 255); else -> Color.WHITE }
        val col = if (st.colors && p.names.size > 1 && c.speaker >= 0) SPEAKER_COLORS[c.speaker % SPEAKER_COLORS.size].let { if (c.speaker == 0) baseColor else it } else baseColor
        val name = if (st.names && c.speaker >= 0 && p.names.isNotEmpty()) p.names.getOrElse(c.speaker) { "Speaker ${c.speaker + 1}" } + ": " else ""
        val main = name + (if (mode == "original") c.text else c.translation ?: c.text).trim()
        val second = if (mode == "both" && !c.translation.isNullOrBlank()) c.text.trim() else null
        val bmp = Bitmap.createBitmap(w, bandH, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val maxW = (w * 0.9f).toInt()
        var fs = fontPx
        fun layouts(size: Float): List<Pair<StaticLayout, TextPaint>> {
            val pts = mutableListOf<Pair<String, Float>>(main to size)
            if (second != null) pts += second to size * 0.78f
            return pts.map { (txt, sz) ->
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = sz; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }
                StaticLayout.Builder.obtain(txt, 0, txt.length, tp, maxW).setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.05f).build() to tp
            }
        }
        var ls = layouts(fs)
        while (ls.sumOf { it.first.height } + fs * 0.6f > bandH && fs > 10) { fs *= 0.9f; ls = layouts(fs) }
        val total = ls.sumOf { it.first.height } + (ls.size - 1) * (fs * 0.15f).toInt()
        var y = if (st.pos == "top") (fs * 0.3f) else bandH - total - fs * 0.3f
        ls.forEachIndexed { i, (l, tp) ->
            val left = (w - maxW) / 2f
            if (st.bg == "box") {
                var minL = Float.MAX_VALUE; var maxR = 0f
                for (k in 0 until l.lineCount) { minL = minOf(minL, l.getLineLeft(k)); maxR = maxOf(maxR, l.getLineRight(k)) }
                val pad = tp.textSize * 0.3f
                cv.drawRoundRect(RectF(left + minL - pad, y - pad * 0.5f, left + maxR + pad, y + l.height + pad * 0.5f), pad, pad, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 0, 0, 0) })
            }
            cv.save(); cv.translate(left, y)
            if (st.bg == "outline") {
                tp.style = Paint.Style.STROKE; tp.strokeWidth = tp.textSize * 0.14f; tp.strokeJoin = Paint.Join.ROUND; tp.color = Color.BLACK
                l.draw(cv)
            }
            tp.style = Paint.Style.FILL; tp.color = if (i == 0) col else Color.rgb(225, 225, 225)
            if (st.bg == "none") tp.setShadowLayer(tp.textSize * 0.12f, 0f, tp.textSize * 0.05f, Color.BLACK)
            l.draw(cv)
            cv.restore()
            y += l.height + fs * 0.15f
        }
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    // ----------------------------------------------------------- lines from Whisper words
    private val checkedGaps = mutableListOf<Pair<Double, Double>>()
    private fun checked(x: Double, y: Double) = synchronized(checkedGaps) { checkedGaps.toList() }.any { abs(it.first - x) < 0.6 && abs(it.second - y) < 0.6 }
    private fun markChecked(x: Double, y: Double) { checkedGaps += x to y }
    private fun fmt(t: Double) = "%d:%02d".format((t / 60).toInt(), (t % 60).toInt())

    /**
     * Whisper's times are loose: the last word often "lasts" over the silence or the action after it.
     * Each line is cut to the part where there is voice, and is not kept longer than needed to read it.
     */
    private fun tighten(cues: MutableList<Cue>, an: AudioAnalysis, thr: Float) {
        // No line is removed here (in films the voice is often not louder than the music, so loudness cannot decide).
        // Only the end is shortened: a line stays on screen as long as the words last, plus reading time – not over the action after them.
        for (c in cues) {
            val chars = c.text.replace("\n", " ").length
            val read = 1.4 + chars * 0.08
            c.end = minOf(c.end + 0.2, c.start + read + 1.0)
            if (c.end - c.start < 0.9) c.end = c.start + 0.9
        }
        for (i in 0 until cues.size - 1) if (cues[i].end > cues[i + 1].start) cues[i].end = maxOf(cues[i].start + 0.3, cues[i + 1].start - 0.04)
    }

    /** Sorted, no overlaps, no lines repeated again and again (Whisper "loops"). */
    private fun fixCues(cues: MutableList<Cue>) {
        cues.sortBy { it.start }
        var i = 2
        while (i < cues.size) { if (cues[i].text == cues[i - 1].text && cues[i].text == cues[i - 2].text) cues.removeAt(i) else i++ }
        for (k in 0 until cues.size - 1) if (cues[k].end > cues[k + 1].start) cues[k].end = maxOf(cues[k].start + 0.2, cues[k + 1].start)
    }

    /** Text Whisper often "hears" in music, noise or silence. */
    private val HALLUCINATIONS = listOf(
        "thanks for watching", "thank you for watching", "subtitles by", "subtitled by", "amara.org", "please subscribe", "subscribe to", "like and subscribe",
        "transcribed by", "transcript by", "www.", "http", "copyright", "©", "faleminderit që na ndoqët", "faleminderit që shikuat", "faleminderit për vëmendjen",
        "titrat nga", "titra nga", "abonohu", "përkthyer nga", "sottotitoli", "untertitel", "sous-titres",
    )

    private fun isHallucination(t: String): Boolean {
        val l = t.lowercase().trim()
        if (l.isEmpty()) return true
        if (Regex("^[\\[(♪*#\\s].*[\\])♪*#\\s]$").matches(l) && l.length < 40) return true          // [Music] (laughs) ♪ ♪
        if (l.all { !it.isLetterOrDigit() }) return true
        return HALLUCINATIONS.any { l.contains(it) }
    }

    /** Keep a Whisper segment only when it is real speech. */
    private fun goodSegment(s: JSONObject, strict: Boolean): Boolean {
        val ns = s.optDouble("no_speech_prob", 0.0); val lp = s.optDouble("avg_logprob", 0.0); val cr = s.optDouble("compression_ratio", 1.0)
        if (isHallucination(s.optString("text"))) return false
        if (cr > 2.4) return false                       // the same words again and again
        if (strict) return ns < 0.4 && lp > -0.6
        return !(ns > 0.6 && lp < -1.0) && lp > -1.6
    }

    private fun buildCues(segs: List<JSONObject>, words: List<JSONObject>, strict: Boolean = false): MutableList<Cue> {
        val maxChars = 84
        val bad = segs.filter { !goodSegment(it, strict) }.map { it.getDouble("start") to it.getDouble("end") }
        fun inBad(t: Double) = bad.any { t >= it.first && t <= it.second }
        val cues = mutableListOf<Cue>()
        if (words.isNotEmpty()) {
            var cur: Cue? = null
            for (w in words.sortedBy { it.getDouble("start") }) {
                val tx = w.optString("word").trim()
                val s = w.getDouble("start"); val e = w.getDouble("end")
                if (tx.isEmpty() || inBad((s + e) / 2)) continue
                val c = cur
                if (c == null) { cur = Cue(s, e, tx); continue }
                val cand = c.text + " " + tx
                val endsSentence = Regex("[.?!…][\"'»)]*$").containsMatchIn(c.text)
                val endsClause = Regex("[,;:]$").containsMatchIn(c.text) && c.text.length > maxChars * 0.5
                if (cand.length > maxChars || s - c.end > 0.7 || e - c.start > 6 || endsSentence || endsClause) { cues += c; cur = Cue(s, e, tx) }
                else { c.text = cand; c.end = e }
            }
            cur?.let { cues += it }
        } else {
            for (s in segs) {
                val t = s.optString("text").trim()
                if (t.isEmpty() || !goodSegment(s, strict)) continue
                cues += Cue(s.getDouble("start"), s.getDouble("end"), t)
            }
        }
        // two lines on screen: break long lines in the middle
        cues.forEach { c ->
            if (c.text.length > 42) {
                val mid = c.text.length / 2
                val sp = (0 until mid).map { mid - it }.firstOrNull { c.text.getOrNull(it) == ' ' } ?: c.text.indexOf(' ', mid)
                if (sp > 0) c.text = c.text.substring(0, sp) + "\n" + c.text.substring(sp + 1)
            }
            if (c.end - c.start < 0.7) c.end = c.start + 0.7
        }
        // no overlaps
        for (i in 0 until cues.size - 1) if (cues[i].end > cues[i + 1].start) cues[i].end = maxOf(cues[i].start + 0.2, cues[i + 1].start)
        return cues
    }

    private fun f3(d: Double) = "%.3f".format(Locale.US, d)
    private fun iso3(c: String) = try { Locale(c).isO3Language } catch (_: Exception) { "und" }

    private val LANG_CODES = mapOf(
        "albanian" to "sq", "english" to "en", "italian" to "it", "german" to "de", "french" to "fr", "spanish" to "es", "greek" to "el", "turkish" to "tr",
        "serbian" to "sr", "croatian" to "hr", "bosnian" to "bs", "macedonian" to "mk", "romanian" to "ro", "russian" to "ru", "ukrainian" to "uk", "polish" to "pl",
        "dutch" to "nl", "portuguese" to "pt", "swedish" to "sv", "arabic" to "ar", "chinese" to "zh", "japanese" to "ja", "korean" to "ko", "hindi" to "hi",
    )
}
