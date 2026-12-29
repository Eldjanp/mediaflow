package com.mediaflow.mobile

import android.content.Context
import java.io.File

/** Runs the ffmpeg that ships with youtubedl-android directly, with progress. */
object Ffmpeg {
    private var encoders: String? = null
    @Volatile private var current: Process? = null

    private fun bin(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir, "libffmpeg.so")
    private fun libDir(ctx: Context) = File(ctx.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/lib")

    class Result(val code: Int, val log: String)

    fun run(ctx: Context, args: List<String>, durationSec: Double = 0.0, onProgress: (Float) -> Unit = {}, onProcess: ((Process) -> Unit)? = null): Result {
        val cmd = mutableListOf(bin(ctx).absolutePath, "-hide_banner", "-nostdin", "-y")
        cmd.addAll(args)
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        pb.environment()["LD_LIBRARY_PATH"] = libDir(ctx).absolutePath
        pb.environment()["TMPDIR"] = ctx.cacheDir.absolutePath
        val p = pb.start()
        if (onProcess != null) onProcess(p) else current = p
        val log = StringBuilder()
        val re = Regex("time=(\\d+):(\\d+):(\\d+(?:\\.\\d+)?)")
        p.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                if (log.length < 20000) log.append(line).append('\n') else { log.delete(0, 5000); log.append(line).append('\n') }
                if (durationSec > 0) re.find(line)?.let { m ->
                    val s = m.groupValues[1].toDouble() * 3600 + m.groupValues[2].toDouble() * 60 + m.groupValues[3].toDouble()
                    onProgress((s / durationSec).coerceIn(0.0, 1.0).toFloat())
                }
            }
        }
        val code = p.waitFor()
        if (onProcess == null) current = null
        return Result(code, log.toString())
    }

    fun cancel() { current?.destroy() }

    /** Which encoders this ffmpeg has (e.g. libx264, libmp3lame). */
    fun has(ctx: Context, encoder: String): Boolean {
        if (encoders == null) encoders = try { run(ctx, listOf("-encoders")).log } catch (_: Exception) { "" }
        return encoders!!.contains(" $encoder ")
    }

    fun h264(ctx: Context, crf: Int = 23): List<String> =
        if (has(ctx, "libx264")) listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", crf.toString(), "-pix_fmt", "yuv420p")
        else listOf("-c:v", "mpeg4", "-q:v", ((crf - 14) / 3).coerceIn(2, 12).toString())

    fun mp3(ctx: Context): List<String> = if (has(ctx, "libmp3lame")) listOf("-c:a", "libmp3lame", "-q:a", "2") else listOf("-c:a", "aac", "-b:a", "192k")
}
