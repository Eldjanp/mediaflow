package com.mediaflow.mobile

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File

/** Saves results to the phone's public Download/MediaFlow folder and opens / shares them. */
object Storage {
    const val FOLDER = "MediaFlow"

    fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when (ext) {
            "mkv" -> "video/x-matroska"; "opus" -> "audio/ogg"; "m4a" -> "audio/mp4"; "webm" -> "video/webm"; "3gp" -> "video/3gpp"; "flac" -> "audio/flac"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"; "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "csv" -> "text/csv"; "txt", "srt", "vtt" -> "text/plain"; "ico" -> "image/x-icon"; "tiff" -> "image/tiff"; "bmp" -> "image/bmp"; else -> "application/octet-stream"
        }
    }

    /** Moves a finished file from the app's work folder to Download/MediaFlow. Returns a content Uri (or file Uri). */
    fun publish(ctx: Context, src: File, displayName: String = src.name): Uri {
        val name = uniqueName(ctx, displayName)
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mimeOf(name))
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = ctx.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Cannot create the file in Downloads")
            resolver.openOutputStream(uri)!!.use { out -> src.inputStream().use { it.copyTo(out, 1 shl 16) } }
            values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            src.delete()
            return uri
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER)
            dir.mkdirs()
            val dst = File(dir, name)
            if (!src.renameTo(dst)) { src.copyTo(dst, true); src.delete() }
            return FileProvider.getUriForFile(ctx, ctx.packageName + ".files", dst)
        }
    }

    private fun uniqueName(ctx: Context, wanted: String): String {
        val clean = wanted.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim().ifEmpty { "file" }.take(150)
        if (Build.VERSION.SDK_INT < 29) {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER)
            var n = clean; var i = 1
            while (File(dir, n).exists()) { n = clean.substringBeforeLast('.') + " ($i)." + clean.substringAfterLast('.'); i++ }
            return n
        }
        return clean // MediaStore adds " (1)" by itself when needed
    }

    fun open(ctx: Context, uri: Uri, name: String) {
        val m = mimeOf(name)
        if (m.startsWith("video") || m.startsWith("audio")) { PlayerHolder.open(ctx, listOf(PItem(uri, name.substringBeforeLast('.'), null, m.startsWith("audio")))); return }
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(Intent.createChooser(i, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    fun share(ctx: Context, uri: Uri, name: String) {
        val i = Intent(Intent.ACTION_SEND).setType(mimeOf(name)).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Opens the Download/MediaFlow folder in the phone's file manager (best effort). */
    fun openFolder(ctx: Context) {
        val tries = listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload%2F$FOLDER"), "vnd.android.document/directory"),
            Intent("android.intent.action.VIEW_DOWNLOADS"),
        )
        for (t in tries) {
            try { ctx.startActivity(t.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)); return } catch (_: Exception) {}
        }
    }

    fun displayName(ctx: Context, uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) { val s = c.getString(0); if (!s.isNullOrBlank()) return s }
            }
        } catch (_: Exception) {}
        return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    }

    /** Copies a picked file (content Uri) into the app's work folder so ffmpeg can read it. */
    fun importToWork(ctx: Context, uri: Uri, dir: File): File {
        dir.mkdirs()
        val name = displayName(ctx, uri).replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val f = File(dir, name)
        ctx.contentResolver.openInputStream(uri)!!.use { inp -> f.outputStream().use { inp.copyTo(it, 1 shl 16) } }
        return f
    }

    fun workDir(ctx: Context, sub: String): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, sub).apply { mkdirs() }
}
