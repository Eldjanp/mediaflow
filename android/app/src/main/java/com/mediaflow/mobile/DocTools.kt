package com.mediaflow.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import kotlin.math.min

/** Text recognition on the phone (no internet needed). */
object Ocr {
    private val client by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    fun read(bmp: Bitmap): Text = Tasks.await(client.process(InputImage.fromBitmap(bmp, 0)))

    fun words(t: Text): List<Word> = t.textBlocks.flatMap { it.lines }.flatMap { it.elements }.mapNotNull { e ->
        e.boundingBox?.let { Word(e.text, it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }
    }

    /** Text in reading order: lines grouped into paragraphs. */
    fun text(t: Text): String = t.textBlocks.joinToString("\n\n") { b -> b.lines.joinToString("\n") { it.text } }
}

object PdfTools {
    @Volatile private var ready = false
    private fun init(ctx: Context) { if (!ready) { PDFBoxResourceLoader.init(ctx.applicationContext); ready = true } }

    fun pageCount(file: File): Int = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { it.pageCount }

    /** Draws every page and gives it to [each] (page number from 1). */
    fun render(file: File, dpi: Int, maxSide: Int = 4000, each: (Int, Int, Bitmap) -> Unit) {
        PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { r ->
            for (i in 0 until r.pageCount) r.openPage(i).use { pg ->
                var k = dpi / 72f
                val big = maxOf(pg.width, pg.height) * k
                if (big > maxSide) k *= maxSide / big
                val bmp = Bitmap.createBitmap((pg.width * k).toInt().coerceAtLeast(1), (pg.height * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                try { each(i + 1, r.pageCount, bmp) } finally { bmp.recycle() }
            }
        }
    }

    /** The text of each page (empty for scanned pages). */
    fun pageTexts(ctx: Context, file: File): List<String> {
        init(ctx)
        return PDDocument.load(file).use { d ->
            val s = PDFTextStripper().apply { sortByPosition = true }
            (1..d.numberOfPages).map { s.startPage = it; s.endPage = it; s.getText(d) }
        }
    }

    private class WordStripper : PDFTextStripper() {
        val words = mutableListOf<Word>()
        init { sortByPosition = true }
        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            val cur = StringBuilder(); var l = 0f; var t = 0f; var r = 0f; var b = 0f
            fun flush() { if (cur.isNotBlank()) words += Word(cur.toString().trim(), l, t, r, b); cur.clear() }
            for (p in textPositions ?: return) {
                val u = p.unicode ?: continue
                if (u.isBlank()) { flush(); continue }
                val x = p.xDirAdj; val y = p.yDirAdj; val h = p.heightDir.coerceAtLeast(1f)
                if (cur.isNotEmpty() && x - r > h * 0.35f) flush()
                if (cur.isEmpty()) { l = x; t = y - h; b = y }
                cur.append(u); r = x + p.widthDirAdj
            }
            flush()
        }
    }

    /** Words with positions, page by page. */
    fun pageWords(ctx: Context, file: File): List<List<Word>> {
        init(ctx)
        return PDDocument.load(file).use { d ->
            val s = WordStripper()
            (1..d.numberOfPages).map { s.words.clear(); s.startPage = it; s.endPage = it; s.getText(d); s.words.toList() }
        }
    }

    fun merge(ctx: Context, files: List<File>, out: File) {
        init(ctx)
        val m = PDFMergerUtility()
        files.forEach { m.addSource(it) }
        m.destinationFileName = out.absolutePath
        m.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
    }

    /** "1-3, 5, 8-" → page ranges (from 1). */
    fun parseRanges(text: String, pages: Int): List<IntRange> = text.split(',', ';', ' ').map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { part ->
        val m = Regex("^(\\d*)\\s*-\\s*(\\d*)$").find(part)
        val (a, b) = if (m != null) (m.groupValues[1].toIntOrNull() ?: 1) to (m.groupValues[2].toIntOrNull() ?: pages) else (part.toIntOrNull() ?: return@mapNotNull null).let { it to it }
        val s = a.coerceIn(1, pages); val e = b.coerceIn(1, pages)
        if (s <= e) s..e else null
    }

    fun split(ctx: Context, file: File, ranges: List<IntRange>, dir: File, base: String): List<File> {
        init(ctx)
        return PDDocument.load(file).use { src ->
            ranges.map { r ->
                val out = File(dir, if (r.first == r.last) "$base - page ${r.first}.pdf" else "$base - pages ${r.first}-${r.last}.pdf")
                PDDocument().use { d -> for (i in r) d.importPage(src.getPage(i - 1)); d.save(out) }
                out
            }
        }
    }

    fun everyN(pages: Int, n: Int): List<IntRange> = (1..pages step n).map { it..min(pages, it + n - 1) }
}
