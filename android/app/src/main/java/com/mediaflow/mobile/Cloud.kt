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
    /** Sends one audio file to Groq and returns the verbose JSON (segments + words). */
    fun transcribe(ctx: Context, file: File, lang: String?, prompt: String?, status: (String) -> Unit, canceled: () -> Boolean): JSONObject {
        val key = AiPrefs.groqKey(ctx)
        if (key.isEmpty()) throw Exception("Add your free Groq API key in Settings → Transcription first.")
        val model = AiPrefs.model(ctx)
        for (attempt in 0 until 14) {
            if (canceled()) throw CanceledError()
            val boundary = "----MediaFlow" + System.nanoTime()
            val body = ByteArrayOutputStream()
            fun field(n: String, v: String) { body.write("--$boundary\r\nContent-Disposition: form-data; name=\"$n\"\r\n\r\n$v\r\n".toByteArray()) }
            field("model", model)
            field("response_format", "verbose_json")
            field("timestamp_granularities[]", "segment")
            field("timestamp_granularities[]", "word")
            field("temperature", "0")
            if (!lang.isNullOrEmpty() && lang != "auto") field("language", lang)
            if (!prompt.isNullOrBlank()) field("prompt", prompt)
            body.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${file.name}\"\r\nContent-Type: ${if (file.extension == "mp3") "audio/mpeg" else "audio/mp4"}\r\n\r\n".toByteArray())
            body.write(file.readBytes())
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
                if (attempt >= 5) throw Exception("No internet connection to Groq: ${e.message}")
                status("Connection problem, trying again…"); sleep(5.0 * (attempt + 1), canceled); continue
            }
            if (r.code in 200..299) return JSONObject(r.body)
            if (r.code == 401) throw Exception("Groq: the API key is not valid. Check it in Settings → Transcription.")
            if (r.code == 413) throw Exception("Groq: the audio piece is too big.")
            if (r.code == 429 || r.code >= 500) {
                val wait = minOf(120.0, maxOf(r.retryAfter, 4.0 * (1 shl minOf(attempt, 5))))
                status(if (r.code == 429) "Groq limit reached, waiting ${wait.toInt()}s… (free plan: about 2 hours of audio per hour)" else "Groq is busy, retrying in ${wait.toInt()}s…")
                sleep(wait, canceled); continue
            }
            throw Exception("Groq error ${r.code}: ${errMsg(r.body)}")
        }
        throw Exception("Groq did not answer, try again later")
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
            if (r.code == 429 || r.code >= 500) { sleep(5.0 * (1 shl attempt), canceled); continue }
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
        // lines still the same as the original (or empty): once more, alone, then with automatic language
        val bad = lines.indices.filter { k -> val o = norm(lines[k]); o.length >= 4 && (out[k].isBlank() || norm(out[k]) == o) }
        bad.take(400).forEachIndexed { n, k ->
            val one = lines[k].replace('\n', ' ')
            var t = googleBatch(listOf(one), sl, tl, canceled).first.joinToString(" ")
            if ((t.isBlank() || norm(t) == norm(one)) && sl != "auto") t = googleBatch(listOf(one), "auto", tl, canceled).first.joinToString(" ")
            if (t.isNotBlank()) out[k] = t
            progress(0.9f + 0.1f * (n + 1) / bad.size.coerceAtLeast(1))
        }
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
        val pref = listOf("moonshotai/kimi-k2-instruct-0905", "moonshotai/kimi-k2-instruct", "openai/gpt-oss-120b", "llama-3.3-70b-versatile", "meta-llama/llama-4-maverick-17b-128e-instruct", "openai/gpt-oss-20b")
        val m = pref.firstOrNull { it in ids } ?: ids.firstOrNull { id -> listOf("whisper", "guard", "tts", "orpheus", "prompt", "compound").none { id.contains(it) } } ?: "llama-3.3-70b-versatile"
        chatModel = m
        return m
    }

    private fun chat(key: String, model: String, system: String, user: String, canceled: () -> Boolean): String {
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
            if (r.code == 429 || r.code >= 500) { sleep(minOf(90.0, maxOf(r.retryAfter, 4.0 * (1 shl minOf(attempt, 4)))), canceled); continue }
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
    fun translateAi(ctx: Context, lines: List<String>, sl: String, tl: String, progress: (Float) -> Unit, canceled: () -> Boolean): List<String> {
        val key = AiPrefs.groqKey(ctx)
        if (key.isEmpty()) throw Exception("Add your Groq API key in Settings first.")
        val model = pickModel(key)
        val sys = "You are a professional film and TV subtitle translator. Translate subtitles from ${langName(sl)} into ${langName(tl)}. " +
            "The lines are consecutive parts of one conversation: a sentence may continue on the next line, so read the context and translate the meaning, " +
            "natural and spoken, like a native ${langName(tl)} subtitler would. Keep each line's content in that same line (do not move words between lines), " +
            "keep names, keep it short enough to read. Do not add notes. Answer only with a JSON object that has exactly the same keys as the input, " +
            "each value the translated line."
        val out = MutableList(lines.size) { "" }
        val step = 30
        var i = 0
        while (i < lines.size) {
            val j = minOf(lines.size, i + step)
            val ctxLines = (maxOf(0, i - 4) until i).joinToString("\n") { k -> lines[k] + "  =>  " + out[k] }
            val input = JSONObject(); for (k in i until j) input.put((k - i + 1).toString(), lines[k])
            val user = (if (ctxLines.isNotEmpty()) "Previous lines (already translated, for context only):\n$ctxLines\n\n" else "") + "Translate:\n$input"
            try {
                val txt = chat(key, model, sys, user, canceled).trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                val o = JSONObject(txt.substring(txt.indexOf('{').coerceAtLeast(0), txt.lastIndexOf('}') + 1))
                for (k in i until j) out[k] = o.optString((k - i + 1).toString(), "").trim()
            } catch (e: CanceledError) { throw e } catch (e: Exception) {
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
