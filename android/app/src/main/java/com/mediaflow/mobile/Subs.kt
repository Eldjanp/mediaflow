package com.mediaflow.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** One subtitle line. Times are in seconds. */
data class Cue(
    var start: Double,
    var end: Double,
    var text: String,
    var speaker: Int = -1,          // -1 = unknown
    var translation: String? = null,
)

object Subs {
    private fun ts(t: Double, sep: Char): String {
        val ms = (t.coerceAtLeast(0.0) * 1000).toLong()
        return "%02d:%02d:%02d%c%03d".format(Locale.US, ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, sep, ms % 1000)
    }

    /** Text that a cue shows: translation, original, or both; with the speaker name when wanted. */
    fun shown(c: Cue, mode: String, names: List<String>?, withSpeaker: Boolean): String {
        val main = when (mode) {
            "translation" -> c.translation ?: c.text
            "both" -> if (c.translation.isNullOrBlank()) c.text else c.translation + "\n" + c.text
            else -> c.text
        }
        return if (withSpeaker && c.speaker >= 0 && names != null) "${names.getOrElse(c.speaker) { "Speaker ${c.speaker + 1}" }}: $main" else main
    }

    fun toSrt(cues: List<Cue>, mode: String = "original", names: List<String>? = null, withSpeaker: Boolean = false): String = buildString {
        cues.forEachIndexed { i, c ->
            append(i + 1).append('\n').append(ts(c.start, ',')).append(" --> ").append(ts(c.end, ',')).append('\n')
            append(shown(c, mode, names, withSpeaker).trim()).append("\n\n")
        }
    }

    fun toVtt(cues: List<Cue>, mode: String = "original", names: List<String>? = null, withSpeaker: Boolean = false): String = buildString {
        append("WEBVTT\n\n")
        cues.forEach { c -> append(ts(c.start, '.')).append(" --> ").append(ts(c.end, '.')).append('\n').append(shown(c, mode, names, withSpeaker).trim()).append("\n\n") }
    }

    fun toTxt(cues: List<Cue>, mode: String, names: List<String>?, withSpeaker: Boolean): String = buildString {
        var last = -2
        for (c in cues) {
            val t = (if (mode == "translation") c.translation ?: c.text else c.text).trim()
            if (withSpeaker && c.speaker >= 0 && names != null && c.speaker != last) { if (isNotEmpty()) append("\n\n"); append(names.getOrElse(c.speaker) { "Speaker ${c.speaker + 1}" }).append(": ") }
            else if (isNotEmpty()) append(' ')
            append(t); last = c.speaker
        }
    }

    private fun parseTime(s: String): Double? {
        val m = Regex("(?:(\\d+):)?(\\d{1,2}):(\\d{1,2})(?:[.,](\\d{1,3}))?").find(s.trim()) ?: return null
        val h = m.groupValues[1].toDoubleOrNull() ?: 0.0
        val frac = m.groupValues[4].let { if (it.isEmpty()) 0.0 else it.padEnd(3, '0').toDouble() / 1000 }
        return h * 3600 + m.groupValues[2].toDouble() * 60 + m.groupValues[3].toDouble() + frac
    }

    /** Reads SRT, VTT or ASS/SSA. */
    fun parse(text: String): List<Cue> {
        val t = text.removePrefix("\uFEFF").replace("\r", "")
        if (t.contains("[Events]") || t.contains("Dialogue:")) return parseAss(t)
        val out = mutableListOf<Cue>()
        for (block in t.split(Regex("\n\\s*\n"))) {
            val lines = block.lines().filter { it.isNotBlank() }
            val i = lines.indexOfFirst { it.contains("-->") }
            if (i < 0) continue
            val (a, b) = lines[i].split("-->").map { it.trim().split(' ').first() }
            val s = parseTime(a) ?: continue
            val e = parseTime(b) ?: continue
            val body = lines.drop(i + 1).joinToString("\n").replace(Regex("<[^>]+>"), "").replace(Regex("\\{\\\\[^}]*\\}"), "")
            if (body.isNotBlank()) out += Cue(s, e, body)
        }
        return out.sortedBy { it.start }
    }

    private fun parseAss(t: String): List<Cue> {
        var fmt = listOf("Layer", "Start", "End", "Style", "Name", "MarginL", "MarginR", "MarginV", "Effect", "Text")
        val out = mutableListOf<Cue>()
        for (l in t.lines()) {
            if (l.startsWith("Format:") && fmt.isNotEmpty() && l.contains("Text")) fmt = l.removePrefix("Format:").split(',').map { it.trim() }
            if (!l.startsWith("Dialogue:")) continue
            val parts = l.removePrefix("Dialogue:").split(',', limit = fmt.size)
            val s = parseTime(parts.getOrNull(fmt.indexOf("Start")) ?: continue) ?: continue
            val e = parseTime(parts.getOrNull(fmt.indexOf("End")) ?: continue) ?: continue
            val txt = (parts.getOrNull(fmt.indexOf("Text")) ?: "").replace(Regex("\\{[^}]*\\}"), "").replace("\\N", "\n").replace("\\n", "\n").trim()
            if (txt.isNotEmpty()) out += Cue(s, e, txt)
        }
        return out.sortedBy { it.start }
    }

    fun toJson(cues: List<Cue>): JSONArray = JSONArray().apply {
        cues.forEach { c -> put(JSONObject().put("s", c.start).put("e", c.end).put("t", c.text).put("sp", c.speaker).apply { c.translation?.let { put("tr", it) } }) }
    }

    fun fromJson(a: JSONArray): MutableList<Cue> = (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        Cue(o.getDouble("s"), o.getDouble("e"), o.getString("t"), o.optInt("sp", -1), if (o.has("tr")) o.getString("tr") else null)
    }.toMutableList()

    fun write(f: File, s: String) { f.parentFile?.mkdirs(); f.writeText(s) }
}
