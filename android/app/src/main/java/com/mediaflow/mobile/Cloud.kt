package com.mediaflow.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Settings for transcription and translation (Settings screen). */
object AiPrefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("ai", Context.MODE_PRIVATE)
    fun groqKey(ctx: Context) = p(ctx).getString("groq", "")!!.trim()
    fun setGroqKey(ctx: Context, k: String) = p(ctx).edit().putString("groq", k.trim()).apply()
    fun model(ctx: Context) = p(ctx).getString("model", "whisper-large-v3")!!
    fun setModel(ctx: Context, m: String) = p(ctx).edit().putString("model", m).apply()
    fun get(ctx: Context, k: String, def: String) = p(ctx).getString(k, def)!!
    fun set(ctx: Context, k: String, v: String) = p(ctx).edit().putString(k, v).apply()
}

class CanceledError : Exception("Canceled")

object Cloud {
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    class HttpResult(val code: Int, val body: String, val retryAfter: Double)

    private fun read(c: HttpURLConnection): HttpResult {
        val code = c.responseCode
        val s = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        val ra = c.getHeaderField("retry-after")?.toDoubleOrNull() ?: 0.0
        c.disconnect()
        return HttpResult(code, s, ra)
    }

    private fun errMsg(body: String) = try { JSONObject(body).getJSONObject("error").optString("message", body) } catch (_: Exception) { body }.take(300)

    // ----------------------------------------------------------- Groq Whisper
    /** Until when (wall clock, ms) each Whisper model is blocked by the free-plan limit. */
    private val limitedUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** "Please try again in 1h2m3.5s" → seconds. */
    private fun waitFromMessage(m: String): Double? {
        val r = Regex("try again in\\s+([\\d.]+ms|(?:\\d+h)?(?:\\d+m)?(?:[\\d.]+s)?)", RegexOption.IGNORE_CASE).find(m) ?: return null
        val t = r.groupValues[1]
        var sec = 0.0
        Regex("(\\d+)h").find(t)?.let { sec += it.groupValues[1].toDouble() * 3600 }
        Regex("(\\d+)m(?!s)").find(t)?.let { sec += it.groupValues[1].toDouble() * 60 }
        Regex("([\\d.]+)s").find(t)?.let { if (!t.endsWith("ms")) sec += it.groupValues[1].toDouble() }
        Regex("([\\d.]+)ms$").find(t)?.let { sec += it.groupValues[1].toDouble() / 1000 }
        return sec
    }

    private fun fmtWait(sec: Long) = if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60) else "%d:%02d".format(sec / 60, sec % 60)

    /** Waits until a wall-clock time (keeps working after the phone was asleep), showing a countdown. */
    private fun waitUntil(until: Long, label: String, status: (String) -> Unit, canceled: () -> Boolean) {
        var last = 0L
        while (true) {
            val left = until - System.currentTimeMillis()
            if (left <= 0) return
            if (canceled()) throw CanceledError()
            if (System.currentTimeMillis() - last > 1000) { status("$label – continuing in ${fmtWait((left + 999) / 1000)}"); last = System.currentTimeMillis() }
            Thread.sleep(minOf(left, 500))
        }
    }

    /** Sends one audio file to Groq and returns the verbose JSON (segments + words). */
    fun transcribe(ctx: Context, file: File, lang: String?, prompt: String?, status: (String) -> Unit, canceled: () -> Boolean): JSONObject {
        val key = AiPrefs.groqKey(ctx)
        if (key.isEmpty()) throw Exception("Add your free Groq API key in Settings → Transcription first.")
        val preferred = AiPrefs.model(ctx)
        val other = if (preferred == "whisper-large-v3") "whisper-large-v3-turbo" else "whisper-large-v3"
        val bytes = file.readBytes()
        var netErrors = 0; var busy = 0
        val started = System.currentTimeMillis()
        while (true) {
            if (canceled()) throw CanceledError()
            // the free plan has a separate limit for each model: use the one that is free now
            val now = System.currentTimeMillis()
            val model = listOf(preferred, other).firstOrNull { (limitedUntil[it] ?: 0) <= now }
            if (model == null) {
                val until = minOf(limitedUntil[preferred] ?: now, limitedUntil[other] ?: now)
                if (until - now > 3 * 3600_000L || now - started > 6 * 3600_000L)
                    throw Exception("The Groq free plan daily limit is used up (about 8 hours of audio a day). Try again after ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(until))} with “Transcribe again” – the parts already done are kept.")
                waitUntil(until + 1500, "Groq free limit reached (about 2 hours of audio per hour)", status, canceled)
                continue
            }
            if (model != preferred) status("Groq limit for ${preferred.removePrefix("whisper-")} reached – using ${model.removePrefix("whisper-")} meanwhile…")
            val boundary = "----MediaFlow" + System.nanoTime()
            val body = java.io.ByteArrayOutputStream()
            fun field(n: String, v: String) { body.write("--$boundary\r\nContent-Disposition: form-data; name=\"$n\"\r\n\r\n$v\r\n".toByteArray()) }
            field("model", model)
            field("response_format", "verbose_json")
            field("timestamp_granularities[]", "segment")
            field("timestamp_granularities[]", "word")
            field("temperature", "0")
            if (!lang.isNullOrEmpty() && lang != "auto") field("language", lang)
            if (!prompt.isNullOrBlank()) field("prompt", prompt)
            body.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${file.name}\"\r\nContent-Type: ${if (file.extension == "mp3") "audio/mpeg" else "audio/mp4"}\r\n\r\n".toByteArray())
            body.write(bytes)
            body.write("\r\n--$boundary--\r\n".toByteArray())
            val r = try {
                val c = URL("https://api.groq.com/openai/v1/audio/transcriptions").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 30000; c.readTimeout = 300000
                c.setRequestProperty("Authorization", "Bearer $key")
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                c.setFixedLengthStreamingMode(body.size())
                c.outputStream.use { body.writeTo(it) }
                read(c)
            } catch (e: java.io.IOException) {
                netErrors++
                if (netErrors > 30) throw Exception("No internet connection to Groq: ${e.message}")
                waitUntil(System.currentTimeMillis() + minOf(60_000L, 5_000L * netErrors), "No internet – waiting", status, canceled); continue
            }
            if (r.code in 200..299) { limitedUntil.remove(model); return JSONObject(r.body) }
            if (r.code == 401) throw Exception("Groq: the API key is not valid. Check it in Settings → Transcription.")
            if (r.code == 413) throw Exception("Groq: the audio piece is too big.")
            if (r.code == 429) {
                val msg = errMsg(r.body)
                val sec = maxOf(r.retryAfter, waitFromMessage(msg) ?: 0.0, 5.0)
                limitedUntil[model] = System.currentTimeMillis() + (sec * 1000).toLong()
                continue
            }
            if (r.code >= 500 || r.code == 408) {
                busy++
                if (busy > 12) throw Exception("Groq is not answering now (error ${r.code}). Try again later with “Transcribe again”.")
                waitUntil(System.currentTimeMillis() + minOf(120_000L, 5_000L * busy), "Groq is busy", status, canceled); continue
            }
            throw Exception("Groq error ${r.code}: ${errMsg(r.body)}")
        }
    }

    /** Quick check that the key works. */
    fun testGroq(key: String): String {
        val c = URL("https://api.groq.com/openai/v1/models").openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        c.setRequestProperty("Authorization", "Bearer ${key.trim()}")
        val r = read(c)
        return when (r.code) { 200 -> "ok"; 401 -> "The key is not valid"; else -> "Groq answered ${r.code}: ${errMsg(r.body)}" }
    }

    // ----------------------------------------------------------- Google Translate (no key)
    private fun googleBatch(lines: List<String>, sl: String, tl: String, canceled: () -> Boolean): Pair<List<String>, String> {
        for (attempt in 0 until 6) {
            if (canceled()) throw CanceledError()
            val r = try {
                val c = URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=${URLEncoder.encode(sl, "UTF-8")}&tl=${URLEncoder.encode(tl, "UTF-8")}&dt=t").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 20000; c.readTimeout = 60000
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                c.setRequestProperty("User-Agent", UA)
                c.outputStream.use { it.write(("q=" + URLEncoder.encode(lines.joinToString("\n"), "UTF-8")).toByteArray()) }
                read(c)
            } catch (e: java.io.IOException) {
                if (attempt >= 4) throw Exception("No internet connection to Google Translate")
                sleep(3.0 * (attempt + 1), canceled); continue
            }
            if (r.code == 200) {
                val a = JSONArray(r.body)
                val parts = a.optJSONArray(0) ?: JSONArray()
                val sb = StringBuilder()
                for (i in 0 until parts.length()) sb.append(parts.optJSONArray(i)?.optString(0, "") ?: "")
                return sb.split('\n').map { it.trim() } to a.optString(2, "")
            }
            if (r.code == 429 || r.code >= 500) { sleep(minOf(30.0, 3.0 * (1 shl attempt)), canceled); continue }
            throw Exception("Google Translate error ${r.code}")
        }
        throw Exception("Google Translate is limiting requests now. Try again in a few minutes.")
    }

    /** Translates every line with Google Translate. Lines are sent in batches, keeping the line count. */
    private fun norm(x: String) = x.lowercase().filter { it.isLetterOrDigit() }

    /** Translates every line with Google Translate. Lines go in batches; lines that come back untranslated are tried again one by one. */
    fun translate(lines: List<String>, sl: String, tl: String, progress: (Float) -> Unit, canceled: () -> Boolean): List<String> {
        val out = MutableList(lines.size) { "" }
        var i = 0
        while (i < lines.size) {
            var j = i; var len = 0
            while (j < lines.size && j - i < 40 && len + lines[j].length < 3500) { len += lines[j].length + 1; j++ }
            if (j == i) j = i + 1
            val batch = lines.subList(i, j).map { it.replace('\n', ' ') }
            var res = googleBatch(batch, sl, tl, canceled).first
            if (res.size != batch.size) res = batch.map { googleBatch(listOf(it), sl, tl, canceled).first.joinToString(" ") } // line count changed: one by one
            for (k in batch.indices) out[i + k] = res.getOrElse(k) { "" }
            i = j
            progress(0.9f * i / lines.size)
        }
        // lines that came back unchanged: names, "OK", numbers… are fine. Real sentences (3+ words) are tried once more, together.
        val bad = lines.indices.filter { k -> val o = norm(lines[k]); (out[k].isBlank() && o.isNotEmpty()) || (o.length >= 10 && lines[k].trim().split(Regex("\\s+")).size >= 3 && norm(out[k]) == o) }.take(80)
        if (bad.isNotEmpty()) try {
            val again = googleBatch(bad.map { lines[it].replace('\n', ' ') }, "auto", tl, canceled).first
            if (again.size == bad.size) bad.forEachIndexed { n, k -> if (again[n].isNotBlank()) out[k] = again[n] }
        } catch (e: CanceledError) { throw e } catch (_: Exception) {}
        progress(1f)
        for (k in out.indices) if (out[k].isBlank()) out[k] = lines[k]
        return out
    }

    // ----------------------------------------------------------- AI translation (Groq chat, same key)
    @Volatile private var chatModel: String? = null

    private fun pickModel(key: String): String {
        chatModel?.let { return it }
        val c = URL("https://api.groq.com/openai/v1/models").openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000; c.setRequestProperty("Authorization", "Bearer $key")
        val r = read(c)
        val ids = try { JSONObject(r.body).getJSONArray("data").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } } } catch (_: Exception) { emptyList() }
        val pref = listOf("openai/gpt-oss-120b", "llama-3.3-70b-versatile", "moonshotai/kimi-k2-instruct-0905", "moonshotai/kimi-k2-instruct", "meta-llama/llama-4-maverick-17b-128e-instruct", "openai/gpt-oss-20b")
        val m = pref.firstOrNull { it in ids } ?: ids.firstOrNull { id -> listOf("whisper", "guard", "tts", "orpheus", "prompt", "compound").none { id.contains(it) } } ?: "llama-3.3-70b-versatile"
        chatModel = m
        return m
    }

    private class AiLimit : Exception("AI limit")

    private fun chat(key: String, model: String, system: String, user: String, status: (String) -> Unit, canceled: () -> Boolean): String {
        val body = JSONObject().put("model", model).put("temperature", 0.2)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", system)).put(JSONObject().put("role", "user").put("content", user)))
        if (model.contains("gpt-oss")) body.put("reasoning_effort", "low")
        for (attempt in 0 until 10) {
            if (canceled()) throw CanceledError()
            val r = try {
                val c = URL("https://api.groq.com/openai/v1/chat/completions").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 30000; c.readTimeout = 180000
                c.setRequestProperty("Authorization", "Bearer $key"); c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                read(c)
            } catch (e: java.io.IOException) { if (attempt >= 4) throw Exception("No internet connection to Groq"); sleep(4.0 * (attempt + 1), canceled); continue }
            if (r.code in 200..299) return JSONObject(r.body).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
            if (r.code == 401) throw Exception("Groq: the API key is not valid")
            if (r.code == 429) {
                val sec = maxOf(r.retryAfter, waitFromMessage(errMsg(r.body)) ?: 0.0, 3.0)
                if (sec > 300) throw AiLimit()
                waitUntil(System.currentTimeMillis() + (sec * 1000).toLong() + 500, "AI translation: Groq limit", status, canceled); continue
            }
            if (r.code >= 500) { sleep(minOf(90.0, 4.0 * (1 shl minOf(attempt, 4))), canceled); continue }
            if (r.code == 400 && body.has("response_format")) { body.remove("response_format"); continue }
            throw Exception("Groq error ${r.code}: ${errMsg(r.body)}")
        }
        throw Exception("Groq did not answer, try again later")
    }

    private fun langName(c: String) = LANGS.firstOrNull { it.first == c }?.second ?: if (c == "auto") "the original language" else c

    /**
     * Translates subtitle lines with an AI model on Groq: it sees the conversation around each line,
     * so the translation is natural. Lines it misses go to Google Translate.
     */
    fun translateAi(ctx: Context, lines: List<String>, sl: String, tl: String, progress: (Float) -> Unit, status: (String) -> Unit, canceled: () -> Boolean): List<String> {
        val key = AiPrefs.groqKey(ctx)
        if (key.isEmpty()) throw Exception("Add your Groq API key in Settings first.")
        val model = pickModel(key)
        val sys = "You are a professional film and TV subtitle translator. Translate subtitles from ${langName(sl)} into ${langName(tl)}. " +
            "The lines are consecutive parts of one conversation (often a film or a video); a sentence may continue on the next line, so read the context and translate the meaning, " +
            "not word by word, with correct grammar and the right tone (casual speech stays casual). " +
            "natural and spoken, like a native ${langName(tl)} subtitler would. Keep each line's content in that same line (do not move words between lines), " +
            "keep names, keep it short enough to read. Do not add notes. Answer only with a JSON object that has exactly the same keys as the input, " +
            "each value the translated line."
        val out = MutableList(lines.size) { "" }
        val step = 40
        var i = 0
        while (i < lines.size) {
            val j = minOf(lines.size, i + step)
            val ctxLines = (maxOf(0, i - 4) until i).joinToString("\n") { k -> lines[k] + "  =>  " + out[k] }
            val input = JSONObject(); for (k in i until j) input.put((k - i + 1).toString(), lines[k])
            val user = (if (ctxLines.isNotEmpty()) "Previous lines (already translated, for context only):\n$ctxLines\n\n" else "") + "Translate:\n$input"
            try {
                val txt = chat(key, model, sys, user, status, canceled).trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                val o = JSONObject(txt.substring(txt.indexOf('{').coerceAtLeast(0), txt.lastIndexOf('}') + 1))
                for (k in i until j) out[k] = o.optString((k - i + 1).toString(), "").trim()
            } catch (e: CanceledError) { throw e } catch (e: AiLimit) {
                status("AI translation limit reached – translating the rest with Google Translate…"); break
            } catch (e: Exception) {
                if (e.message?.contains("not valid") == true) throw e
            }
            i = j
            progress(0.9f * i / lines.size)
        }
        // what the AI did not give back: Google Translate
        val miss = lines.indices.filter { out[it].isBlank() }
        if (miss.isNotEmpty()) {
            val g = translate(miss.map { lines[it] }, sl, tl, {}, canceled)
            miss.forEachIndexed { n, k -> out[k] = g[n] }
        }
        progress(1f)
        return out
    }

    private fun sleep(sec: Double, canceled: () -> Boolean) {
        var left = (sec * 1000).toLong()
        while (left > 0) { if (canceled()) throw CanceledError(); Thread.sleep(minOf(left, 300)); left -= 300 }
    }

    val LANGS = listOf(
        "sq" to "Albanian", "en" to "English", "it" to "Italian", "de" to "German", "fr" to "French", "es" to "Spanish", "el" to "Greek", "tr" to "Turkish",
        "sr" to "Serbian", "hr" to "Croatian", "bs" to "Bosnian", "mk" to "Macedonian", "ro" to "Romanian", "ru" to "Russian", "uk" to "Ukrainian", "pl" to "Polish",
        "nl" to "Dutch", "pt" to "Portuguese", "sv" to "Swedish", "ar" to "Arabic", "zh" to "Chinese", "ja" to "Japanese", "ko" to "Korean", "hi" to "Hindi",
    )
}
