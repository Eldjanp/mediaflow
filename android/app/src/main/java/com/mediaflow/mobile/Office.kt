package com.mediaflow.mobile

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Html
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A word (or a piece of text) with its box on the page / picture. */
data class Word(val text: String, val l: Float, val t: Float, val r: Float, val b: Float) {
    val cy get() = (t + b) / 2f
    val h get() = (b - t).coerceAtLeast(1f)
}

typealias Table = List<List<String>>

/** Turns loose words with positions into rows and columns. */
object Tables {
    fun build(words: List<Word>): Table {
        if (words.isEmpty()) return emptyList()
        val medH = words.map { it.h }.sorted()[words.size / 2]
        // 1. rows: words whose middles are at the same height
        val rows = mutableListOf<MutableList<Word>>()
        for (w in words.sortedBy { it.cy }) {
            val last = rows.lastOrNull()
            if (last != null && abs(last.map { it.cy }.average().toFloat() - w.cy) < medH * 0.55f) last += w else rows += mutableListOf(w)
        }
        // 2. cells: words close to each other in a row belong together
        val rowCells = rows.map { r ->
            val cells = mutableListOf<Word>()
            for (w in r.sortedBy { it.l }) {
                val c = cells.lastOrNull()
                if (c != null && w.l - c.r < medH * 1.1f) cells[cells.size - 1] = Word(c.text + " " + w.text, c.l, min(c.t, w.t), max(c.r, w.r), max(c.b, w.b))
                else cells += w
            }
            cells
        }
        // 3. columns: left edges that line up
        val lefts = rowCells.flatten().map { it.l }.sorted()
        val anchors = mutableListOf<Float>()
        var group = mutableListOf<Float>()
        for (x in lefts) {
            if (group.isNotEmpty() && x - group.last() > medH * 1.5f) { anchors += group.average().toFloat(); group = mutableListOf() }
            group += x
        }
        if (group.isNotEmpty()) anchors += group.average().toFloat()
        val grid = rowCells.map { cells ->
            val out = MutableList(anchors.size) { "" }
            for (c in cells) {
                val i = anchors.indices.minBy { abs(anchors[it] - c.l) }
                out[i] = if (out[i].isEmpty()) c.text else out[i] + " " + c.text
            }
            out
        }
        val keep = anchors.indices.filter { i -> grid.any { it[i].isNotBlank() } }
        return grid.map { r -> keep.map { r[it] } }
    }
}

object Office {
    // ---------- helpers ----------
    private val bad = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\uFFFE\\uFFFF]")
    fun esc(s: String) = s.replace(bad, "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun ZipOutputStream.put(name: String, text: String) { putNextEntry(ZipEntry(name)); write(text.toByteArray(Charsets.UTF_8)); closeEntry() }

    fun colName(i: Int): String { var n = i + 1; val sb = StringBuilder(); while (n > 0) { val m = (n - 1) % 26; sb.insert(0, ('A' + m)); n = (n - 1) / 26 }; return sb.toString() }
    private fun colIndex(ref: String): Int { var n = 0; for (ch in ref) { if (!ch.isLetter()) break; n = n * 26 + (ch.uppercaseChar() - 'A' + 1) }; return n - 1 }

    private fun asNumber(s: String): String? {
        val t = s.trim().replace(" ", "").replace(" ", "")
        if (t.isEmpty() || t.length > 15) return null
        if (Regex("^-?\\d+$").matches(t)) return if (t.length > 1 && t.trimStart('-').startsWith("0")) null else t
        if (Regex("^-?\\d+[.,]\\d+$").matches(t)) return t.replace(',', '.')
        if (Regex("^-?\\d{1,3}(,\\d{3})+(\\.\\d+)?$").matches(t)) return t.replace(",", "")
        if (Regex("^-?\\d{1,3}(\\.\\d{3})+(,\\d+)?$").matches(t)) return t.replace(".", "").replace(',', '.')
        return null
    }

    private fun sheetName(n: String, used: MutableSet<String>): String {
        var s = n.replace(Regex("[\\\\/?*\\[\\]:]"), " ").trim().take(31).ifEmpty { "Sheet" }
        var i = 2
        val b = s
        while (!used.add(s.lowercase())) { s = (b.take(27) + " ($i)"); i++ }
        return s
    }

    // ---------- Excel ----------
    fun writeXlsx(out: File, sheets: List<Pair<String, Table>>) {
        val used = mutableSetOf<String>()
        val names = sheets.map { sheetName(it.first, used) }
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            z.put("[Content_Types].xml", buildString {
                append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""")
                sheets.indices.forEach { append("""<Override PartName="/xl/worksheets/sheet${it + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""") }
                append("</Types>")
            })
            z.put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            z.put("xl/workbook.xml", buildString {
                append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>""")
                names.forEachIndexed { i, n -> append("""<sheet name="${esc(n)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""") }
                append("</sheets></workbook>")
            })
            z.put("xl/_rels/workbook.xml.rels", buildString {
                append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
                sheets.indices.forEach { append("""<Relationship Id="rId${it + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${it + 1}.xml"/>""") }
                append("""<Relationship Id="rId${sheets.size + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""")
            })
            z.put("xl/styles.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/></cellXfs></styleSheet>""")
            sheets.forEachIndexed { si, (_, rows) ->
                val sb = StringBuilder()
                sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
                val ncol = rows.maxOfOrNull { it.size } ?: 0
                if (ncol > 0) {
                    sb.append("<cols>")
                    for (c in 0 until ncol) {
                        val w = rows.take(300).maxOf { r -> r.getOrNull(c)?.length ?: 0 }.coerceIn(6, 60) + 2
                        sb.append("""<col min="${c + 1}" max="${c + 1}" width="$w" customWidth="1"/>""")
                    }
                    sb.append("</cols>")
                }
                sb.append("<sheetData>")
                rows.forEachIndexed { ri, r ->
                    sb.append("""<row r="${ri + 1}">""")
                    r.forEachIndexed { ci, v ->
                        if (v.isNotEmpty()) {
                            val ref = colName(ci) + (ri + 1)
                            val num = asNumber(v)
                            val st = if (ri == 0 && rows.size > 1) " s=\"1\"" else ""
                            if (num != null) sb.append("""<c r="$ref"$st><v>$num</v></c>""")
                            else sb.append("""<c r="$ref" t="inlineStr"$st><is><t xml:space="preserve">${esc(v)}</t></is></c>""")
                        }
                    }
                    sb.append("</row>")
                }
                sb.append("</sheetData></worksheet>")
                z.put("xl/worksheets/sheet${si + 1}.xml", sb.toString())
            }
        }
    }

    private fun parser(input: InputStream): XmlPullParser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false); setInput(input, null)
    }

    fun readXlsx(file: File): List<Pair<String, Table>> = ZipFile(file).use { zip ->
        fun entry(name: String) = zip.getEntry(name.removePrefix("/"))
        // shared strings
        val shared = mutableListOf<String>()
        entry("xl/sharedStrings.xml")?.let { e ->
            val p = parser(zip.getInputStream(e)); var cur: StringBuilder? = null; var inT = false; var inPh = false
            while (p.next() != XmlPullParser.END_DOCUMENT) when (p.eventType) {
                XmlPullParser.START_TAG -> when (p.name) { "si" -> cur = StringBuilder(); "t" -> inT = true; "rPh" -> inPh = true }
                XmlPullParser.END_TAG -> when (p.name) { "si" -> { shared += cur.toString(); cur = null }; "t" -> inT = false; "rPh" -> inPh = false }
                XmlPullParser.TEXT -> if (inT && !inPh) cur?.append(p.text)
            }
        }
        // sheets and their files
        val rels = mutableMapOf<String, String>()
        entry("xl/_rels/workbook.xml.rels")?.let { e ->
            val p = parser(zip.getInputStream(e))
            while (p.next() != XmlPullParser.END_DOCUMENT) if (p.eventType == XmlPullParser.START_TAG && p.name == "Relationship") {
                val t = p.getAttributeValue(null, "Target") ?: continue
                rels[p.getAttributeValue(null, "Id") ?: continue] = if (t.startsWith("/")) t.removePrefix("/") else "xl/$t"
            }
        }
        val sheets = mutableListOf<Pair<String, String>>()
        entry("xl/workbook.xml")?.let { e ->
            val p = parser(zip.getInputStream(e))
            while (p.next() != XmlPullParser.END_DOCUMENT) if (p.eventType == XmlPullParser.START_TAG && p.name == "sheet") {
                val id = p.getAttributeValue(null, "r:id") ?: continue
                sheets += (p.getAttributeValue(null, "name") ?: "Sheet") to (rels[id] ?: continue)
            }
        }
        if (sheets.isEmpty()) throw Exception("This is not an .xlsx workbook (old .xls files are not supported on the phone)")
        sheets.mapNotNull { (name, path) ->
            val e = entry(path) ?: return@mapNotNull null
            val cells = HashMap<Long, String>(); var maxR = -1; var maxC = -1
            val p = parser(zip.getInputStream(e))
            var ref = ""; var type = ""; var v = StringBuilder(); var inV = false; var rowNo = 0; var colNo = -1
            while (p.next() != XmlPullParser.END_DOCUMENT) when (p.eventType) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "row" -> { rowNo = p.getAttributeValue(null, "r")?.toIntOrNull()?.minus(1) ?: (rowNo + 1); colNo = -1 }
                    "c" -> { ref = p.getAttributeValue(null, "r") ?: ""; type = p.getAttributeValue(null, "t") ?: ""; v = StringBuilder(); colNo = if (ref.isNotEmpty()) colIndex(ref) else colNo + 1 }
                    "v", "t" -> inV = true
                }
                XmlPullParser.END_TAG -> when (p.name) {
                    "v", "t" -> inV = false
                    "c" -> {
                        val raw = v.toString()
                        val value = when (type) { "s" -> shared.getOrNull(raw.trim().toIntOrNull() ?: -1) ?: ""; "b" -> if (raw == "1") "TRUE" else "FALSE"; else -> raw }
                        if (value.isNotEmpty() && rowNo < 50000 && colNo in 0..999) { cells[rowNo.toLong() * 1000 + colNo] = value; maxR = max(maxR, rowNo); maxC = max(maxC, colNo) }
                    }
                }
                XmlPullParser.TEXT -> if (inV) v.append(p.text)
            }
            val grid = (0..maxR).map { r -> (0..maxC).map { c -> cells[r.toLong() * 1000 + c] ?: "" } }
            name to grid
        }
    }

    fun readCsv(file: File): Table {
        var text = file.readText(Charsets.UTF_8).removePrefix("﻿")
        val first = text.lineSequence().firstOrNull() ?: ""
        val d = listOf(',', ';', '\t').maxBy { c -> first.count { it == c } }
        val rows = mutableListOf<List<String>>(); var row = mutableListOf<String>(); val cell = StringBuilder(); var q = false; var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (q) { if (ch == '"') { if (i + 1 < text.length && text[i + 1] == '"') { cell.append('"'); i++ } else q = false } else cell.append(ch) }
            else when (ch) {
                '"' -> q = true
                d -> { row += cell.toString(); cell.clear() }
                '\r' -> {}
                '\n' -> { row += cell.toString(); cell.clear(); rows += row; row = mutableListOf() }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); rows += row }
        text = ""
        return rows
    }

    fun writeCsv(out: File, rows: Table) {
        out.bufferedWriter(Charsets.UTF_8).use { w ->
            w.write("﻿")
            rows.forEach { r -> w.write(r.joinToString(",") { v -> if (v.any { it == ',' || it == '"' || it == '\n' || it == ';' }) "\"" + v.replace("\"", "\"\"") + "\"" else v }); w.write("\r\n") }
        }
    }

    // ---------- Word ----------
    /** pages → paragraphs; a page break between pages. */
    fun writeDocx(out: File, pages: List<List<String>>) {
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            z.put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""")
            z.put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""")
            val sb = StringBuilder("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")
            val rpr = """<w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:cs="Calibri"/><w:sz w:val="22"/></w:rPr>"""
            pages.forEachIndexed { pi, paras ->
                if (pi > 0) sb.append("""<w:p><w:r><w:br w:type="page"/></w:r></w:p>""")
                paras.forEach { para ->
                    sb.append("""<w:p><w:pPr><w:spacing w:after="120"/></w:pPr>""")
                    para.split('\n').forEachIndexed { li, line ->
                        sb.append("<w:r>").append(rpr)
                        if (li > 0) sb.append("<w:br/>")
                        sb.append("""<w:t xml:space="preserve">${esc(line)}</w:t></w:r>""")
                    }
                    sb.append("</w:p>")
                }
            }
            sb.append("""<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr></w:body></w:document>""")
            z.put("word/document.xml", sb.toString())
        }
    }

    /** Text of one page → paragraphs (wrapped lines are joined again). */
    fun paragraphs(pageText: String): List<String> {
        val lines = pageText.replace("\r", "").lines()
        val longest = lines.maxOfOrNull { it.trim().length } ?: 0
        val out = mutableListOf<String>(); val cur = StringBuilder()
        for (raw in lines) {
            val l = raw.trimEnd()
            if (l.isBlank()) { if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() }; continue }
            if (cur.isEmpty()) cur.append(l.trim())
            else {
                val prevLong = (cur.lines().last().length >= longest * 0.7)
                if (prevLong && !cur.endsWith(":")) { if (cur.endsWith("-")) cur.setLength(cur.length - 1) else cur.append(' '); cur.append(l.trim()) }
                else cur.append('\n').append(l.trim())
            }
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    private fun bold(sb: SpannableStringBuilder, from: Int, big: Float = 1f) {
        if (from >= sb.length) return
        sb.setSpan(StyleSpan(Typeface.BOLD), from, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (big != 1f) sb.setSpan(RelativeSizeSpan(big), from, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    fun readDocx(file: File): CharSequence = ZipFile(file).use { zip ->
        val e = zip.getEntry("word/document.xml") ?: throw Exception("This is not a .docx document (old .doc files are not supported on the phone)")
        val p = parser(zip.getInputStream(e))
        val sb = SpannableStringBuilder(); var pStart = 0; var heading = false; var inRPr = false; var runBold = false; var inT = false; var cellText = false
        while (p.next() != XmlPullParser.END_DOCUMENT) when (p.eventType) {
            XmlPullParser.START_TAG -> when (p.name) {
                "w:p" -> { pStart = sb.length; heading = false }
                "w:pStyle" -> { val v = p.getAttributeValue(null, "w:val") ?: ""; heading = v.contains("Heading", true) || v.contains("Title", true) || v.contains("Titull", true) }
                "w:r" -> runBold = false
                "w:rPr" -> inRPr = true
                "w:b" -> if (inRPr) { val v = p.getAttributeValue(null, "w:val"); runBold = v == null || (v != "0" && v != "false") }
                "w:t" -> inT = true
                "w:tab" -> if (!inRPr) sb.append('\t')
                "w:br", "w:cr" -> sb.append('\n')
                "w:tc" -> cellText = true
            }
            XmlPullParser.END_TAG -> when (p.name) {
                "w:t" -> inT = false
                "w:rPr" -> inRPr = false
                "w:p" -> { if (heading) bold(sb, pStart, 1.35f); sb.append('\n'); if (!cellText) sb.append('\n') }
                "w:tc" -> { cellText = false }
                "w:tr" -> sb.append('\n')
            }
            XmlPullParser.TEXT -> if (inT) { val s = sb.length; sb.append(p.text); if (runBold) sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        }
        sb
    }

    fun readOdt(file: File): CharSequence = ZipFile(file).use { zip ->
        val e = zip.getEntry("content.xml") ?: throw Exception("This is not an .odt document")
        val p = parser(zip.getInputStream(e))
        val sb = SpannableStringBuilder(); var start = 0; var depth = 0
        while (p.next() != XmlPullParser.END_DOCUMENT) when (p.eventType) {
            XmlPullParser.START_TAG -> when (p.name) {
                "text:p", "text:h" -> { if (depth == 0) start = sb.length; depth++ }
                "text:s" -> sb.append(" ".repeat(p.getAttributeValue(null, "text:c")?.toIntOrNull() ?: 1))
                "text:tab" -> sb.append('\t'); "text:line-break" -> sb.append('\n')
            }
            XmlPullParser.END_TAG -> when (p.name) {
                "text:h" -> { depth--; bold(sb, start, 1.35f); sb.append("\n\n") }
                "text:p" -> { depth--; sb.append("\n\n") }
            }
            XmlPullParser.TEXT -> if (depth > 0) sb.append(p.text)
        }
        sb
    }

    fun readRtf(file: File): CharSequence {
        val s = file.readText(Charsets.ISO_8859_1)
        val out = StringBuilder(); var i = 0; var skipDepth = -1; var depth = 0; var uc = 1; var skipChars = 0
        val skipGroups = setOf("fonttbl", "colortbl", "stylesheet", "info", "pict", "header", "footer", "listtable", "listoverridetable", "themedata", "colorschememapping", "datastore", "latentstyles", "generator", "xmlnstbl", "rsidtbl")
        while (i < s.length) {
            val c = s[i]
            when {
                c == '{' -> { depth++; i++ }
                c == '}' -> { if (depth == skipDepth) skipDepth = -1; depth--; i++ }
                c == '\\' -> {
                    i++
                    if (i >= s.length) break
                    val n = s[i]
                    if (n == '*') { if (skipDepth < 0) skipDepth = depth; i++ }
                    else if (n == '\'') { val hex = s.substring(i + 1, min(i + 3, s.length)); if (skipDepth < 0) { if (skipChars > 0) skipChars-- else hex.toIntOrNull(16)?.let { out.append(byteArrayOf(it.toByte()).toString(charset("windows-1252"))) } }; i += 3 }
                    else if (n == '\\' || n == '{' || n == '}') { if (skipDepth < 0) out.append(n); i++ }
                    else if (n.isLetter()) {
                        val st = i; while (i < s.length && s[i].isLetter()) i++
                        val word = s.substring(st, i)
                        val ns = i; if (i < s.length && (s[i] == '-' || s[i].isDigit())) { i++; while (i < s.length && s[i].isDigit()) i++ }
                        val num = s.substring(ns, i).toIntOrNull()
                        if (i < s.length && s[i] == ' ') i++
                        if (word in skipGroups && skipDepth < 0) skipDepth = depth
                        if (skipDepth >= 0) continue
                        when (word) {
                            "par", "line" -> out.append('\n'); "tab" -> out.append('\t'); "cell" -> out.append('\t'); "row" -> out.append('\n')
                            "uc" -> uc = num ?: 1
                            "u" -> { var cp = num ?: 0; if (cp < 0) cp += 65536; out.append(cp.toChar()); skipChars = uc }
                            "emdash" -> out.append('—'); "endash" -> out.append('–'); "bullet" -> out.append('•')
                            "lquote" -> out.append('‘'); "rquote" -> out.append('’'); "ldblquote" -> out.append('“'); "rdblquote" -> out.append('”')
                        }
                    } else i++
                }
                c == '\r' || c == '\n' -> i++
                else -> { if (skipDepth < 0) { if (skipChars > 0) skipChars-- else out.append(c) }; i++ }
            }
        }
        return out.toString()
    }

    fun readMarkdown(file: File): CharSequence {
        val sb = SpannableStringBuilder()
        for (raw in file.readText().lines()) {
            val h = Regex("^(#{1,6})\\s+(.*)").find(raw)
            val start = sb.length
            if (h != null) { sb.append(h.groupValues[2]); bold(sb, start, (1.6f - h.groupValues[1].length * 0.1f).coerceAtLeast(1.05f)); sb.append('\n'); continue }
            var line = raw.replace(Regex("^\\s*[-*+]\\s+"), "• ")
            line = line.replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
            var rest = line
            while (true) {
                val m = Regex("(\\*\\*|__)(.+?)\\1").find(rest) ?: break
                sb.append(rest.substring(0, m.range.first).replace("`", ""))
                val bs = sb.length; sb.append(m.groupValues[2]); sb.setSpan(StyleSpan(Typeface.BOLD), bs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                rest = rest.substring(m.range.last + 1)
            }
            sb.append(rest.replace("`", "")).append('\n')
        }
        return sb
    }

    fun readHtml(file: File): CharSequence = Html.fromHtml(file.readText(), Html.FROM_HTML_MODE_LEGACY)

    // ---------- PDF ----------
    /** Writes text (with bold / bigger parts) to A4 pages. */
    fun textToPdf(text: CharSequence, out: File) {
        val pw = 595; val ph = 842; val m = 50
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f; color = Color.BLACK }
        val t = if (text.isEmpty()) " " else text
        val layout = StaticLayout.Builder.obtain(t, 0, t.length, paint, pw - 2 * m).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(2f, 1f).build()
        val doc = PdfDocument(); var line = 0; var pageNo = 1; val avail = ph - 2 * m
        while (line < layout.lineCount) {
            val top = layout.getLineTop(line)
            var last = line
            while (last + 1 < layout.lineCount && layout.getLineBottom(last + 1) - top <= avail) last++
            val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, pageNo++).create())
            val c = page.canvas
            c.drawColor(Color.WHITE)
            c.save(); c.translate(m.toFloat(), (m - top).toFloat())
            c.clipRect(0, top, pw - 2 * m, layout.getLineBottom(last))
            layout.draw(c); c.restore()
            doc.finishPage(page)
            line = last + 1
        }
        out.outputStream().use { doc.writeTo(it) }
        doc.close()
    }

    /** Tables → landscape A4 pages with a grid. */
    fun tablesToPdf(sheets: List<Pair<String, Table>>, out: File) {
        val pw = 842; val ph = 595; val m = 30f
        val doc = PdfDocument(); var pageNo = 1
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        val grid = Paint().apply { color = Color.rgb(190, 195, 205); strokeWidth = 0.5f }
        val head = Paint().apply { color = Color.rgb(235, 238, 245) }
        val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(60, 60, 80); textSize = 12f; typeface = Typeface.DEFAULT_BOLD }
        for ((name, rows0) in sheets) {
            val rows = rows0.filter { r -> r.any { it.isNotBlank() } }
            val ncol = rows.maxOfOrNull { it.size } ?: 0
            if (ncol == 0) continue
            paint.textSize = 9f
            val widths = FloatArray(ncol) { c -> min(200f, max(24f, rows.take(500).maxOf { r -> paint.measureText(r.getOrNull(c) ?: "") } + 8f)) }
            val k = min(1f, (pw - 2 * m) / widths.sum())
            val fs = max(4f, 9f * k)
            paint.textSize = fs
            for (i in widths.indices) widths[i] *= k
            val rh = fs * 1.7f
            var r = 0
            while (r < rows.size) {
                val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, pageNo++).create())
                val c = page.canvas
                c.drawColor(Color.WHITE)
                c.drawText(name, m, m - 10f, titleP)
                var y = m
                val firstOnPage = r
                while (r < rows.size && y + rh <= ph - m) {
                    if (r == 0) c.drawRect(m, y, m + widths.sum(), y + rh, head)
                    var x = m
                    for (ci in 0 until ncol) {
                        val v = rows[r].getOrNull(ci) ?: ""
                        if (v.isNotEmpty()) {
                            paint.typeface = if (r == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                            val s = TextUtils.ellipsize(v.replace('\n', ' '), paint, widths[ci] - 6f, TextUtils.TruncateAt.END).toString()
                            c.drawText(s, x + 3f, y + rh * 0.68f, paint)
                        }
                        x += widths[ci]
                    }
                    c.drawLine(m, y, m + widths.sum(), y, grid)
                    y += rh; r++
                }
                c.drawLine(m, y, m + widths.sum(), y, grid)
                var x = m
                for (w in widths) { c.drawLine(x, m, x, y, grid); x += w }
                c.drawLine(x, m, x, y, grid)
                doc.finishPage(page)
                if (r == firstOnPage) break
            }
        }
        if (pageNo == 1) { val p = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, 1).create()); doc.finishPage(p) }
        out.outputStream().use { doc.writeTo(it) }
        doc.close()
    }
}
