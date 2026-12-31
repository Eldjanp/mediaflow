package com.mediaflow.mobile

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Analysis of the audio (16 kHz mono PCM): loudness for finding pauses, and voice "colour"
 * (MFCC) for telling speakers apart. Runs on the phone, no internet.
 */
class AudioAnalysis(val win: Double, val energy: FloatArray, val count: IntArray, val sum: Array<FloatArray>, val sq: Array<FloatArray>) {
    val windows get() = energy.size
    val duration get() = windows * win

    /** Where to cut long audio into pieces of about [target] seconds, at a pause. */
    fun cuts(target: Double = 600.0): List<Pair<Double, Double>> {
        val d = duration
        if (d <= target + 90) return listOf(0.0 to d)
        val out = mutableListOf<Double>(0.0)
        var pos = 0.0
        while (d - pos > target + 90) {
            val ideal = pos + target
            val a = ((ideal - 120) / win).toInt().coerceAtLeast(0)
            val b = ((ideal + 45) / win).toInt().coerceAtMost(windows - 1)
            var best = (ideal / win).toInt().coerceIn(0, windows - 1)
            var bestE = Float.MAX_VALUE
            for (i in a..b) { val e = energy[i] + (abs(i * win - ideal) / 600.0).toFloat(); if (e < bestE) { bestE = e; best = i } }
            pos = best * win + win / 2
            out += pos
        }
        out += d
        return out.zipWithNext()
    }

    companion object {
        const val NC = 19 // MFCC 1..19
        private const val SR = 16000
        private const val N = 512
        private const val HOP = 320

        fun run(pcm: File, voices: Boolean, progress: (Float) -> Unit, canceled: () -> Boolean): AudioAnalysis {
            val win = 0.1
            val perWin = (win * SR / HOP).toInt() // frames per window (25)
            val totalFrames = (pcm.length() / 2 / HOP).toInt()
            val nw = totalFrames / perWin + 1
            val energy = FloatArray(nw) { -100f }
            val count = IntArray(nw)
            val sum = Array(nw) { FloatArray(NC) }
            val sq = Array(nw) { FloatArray(NC) }
            // mel filter bank 100..7000 Hz, 26 bands
            val nb = 26
            fun mel(f: Double) = 2595 * log10(1 + f / 700)
            fun imel(m: Double) = 700 * (Math.pow(10.0, m / 2595) - 1)
            val pts = (0..nb + 1).map { imel(mel(100.0) + (mel(7000.0) - mel(100.0)) * it / (nb + 1)) * N / SR }
            val fb = Array(nb) { b -> FloatArray(N / 2 + 1) { k -> val l = pts[b]; val c = pts[b + 1]; val r = pts[b + 2]; (if (k < l || k > r) 0.0 else if (k <= c) (k - l) / (c - l) else (r - k) / (r - c)).toFloat() } }
            val lo = IntArray(nb) { b -> fb[b].indexOfFirst { it > 0 }.coerceAtLeast(0) }
            val hi = IntArray(nb) { b -> fb[b].indexOfLast { it > 0 }.coerceAtLeast(0) }
            val dct = Array(NC) { i -> FloatArray(nb) { j -> cos(PI * (i + 1) * (j + 0.5) / nb).toFloat() } }
            val hann = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }
            val re = DoubleArray(N); val im = DoubleArray(N)
            val buf = FloatArray(N)
            val bytes = ByteArray(HOP * 2)
            val melE = DoubleArray(nb)
            val c = FloatArray(NC)
            var filled = 0; var frame = 0
            BufferedInputStream(FileInputStream(pcm), 1 shl 16).use { inp ->
                while (true) {
                    var got = 0
                    while (got < bytes.size) { val n = inp.read(bytes, got, bytes.size - got); if (n < 0) break; got += n }
                    if (got < bytes.size) break
                    // slide the buffer by HOP samples
                    System.arraycopy(buf, HOP, buf, 0, N - HOP)
                    for (i in 0 until HOP) buf[N - HOP + i] = ((bytes[2 * i].toInt() and 0xFF) or (bytes[2 * i + 1].toInt() shl 8)).toShort() / 32768f
                    filled += HOP
                    if (filled < N) continue
                    var en = 0.0
                    for (i in 0 until N) { re[i] = (buf[i] * hann[i]).toDouble(); im[i] = 0.0; en += buf[i] * buf[i] }
                    val db = (10 * log10(en / N + 1e-10)).toFloat()
                    val w = min(frame / perWin, nw - 1)
                    energy[w] = if (frame % perWin == 0) db else max(energy[w], db) // loudest frame of the window
                    if (voices && db > -50) { // voiced enough for voice colour (only needed for speakers)
                        fft(re, im)
                        for (b in 0 until nb) { var s = 0.0; val f = fb[b]; for (k in lo[b]..hi[b]) s += f[k] * (re[k] * re[k] + im[k] * im[k]); melE[b] = ln(s + 1e-9) }
                        for (i in 0 until NC) { var s = 0.0; for (j in 0 until nb) s += dct[i][j] * melE[j]; c[i] = s.toFloat() }
                        count[w]++
                        for (i in 0 until NC) { sum[w][i] += c[i]; sq[w][i] += c[i] * c[i] }
                    }
                    frame++
                    if (frame % 5000 == 0) { progress(frame.toFloat() / totalFrames.coerceAtLeast(1)); if (canceled()) throw CanceledError() }
                }
            }
            return AudioAnalysis(win, energy, count, sum, sq)
        }

        private fun fft(re: DoubleArray, im: DoubleArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) { var bit = n shr 1; while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }; j = j xor bit; if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t } }
            var len = 2
            while (len <= n) {
                val ang = -2 * PI / len; val wr = cos(ang); val wi = sin(ang)
                var i = 0
                while (i < n) {
                    var cr = 1.0; var ci = 0.0
                    for (k in 0 until len / 2) {
                        val a = i + k; val b = a + len / 2
                        val xr = re[b] * cr - im[b] * ci; val xi = re[b] * ci + im[b] * cr
                        re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi
                        val t = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = t
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }
}

/** Groups the subtitle lines by voice. [wanted] = 0 finds the number of speakers by itself (1–6). */
object Speakers {
    fun detect(a: AudioAnalysis, cues: List<Cue>, wanted: Int): Int {
        if (cues.isEmpty()) return 0
        val nc = AudioAnalysis.NC
        val emb = ArrayList<FloatArray>(); val idx = ArrayList<Int>(); val weight = ArrayList<Float>()
        cues.forEachIndexed { ci, c ->
            val s = (c.start / a.win).toInt().coerceIn(0, a.windows - 1); val e = (c.end / a.win).toInt().coerceIn(s, a.windows - 1)
            var n = 0; val sm = DoubleArray(nc); val sq = DoubleArray(nc)
            for (w in s..e) { n += a.count[w]; for (i in 0 until nc) { sm[i] += a.sum[w][i]; sq[i] += a.sq[w][i] } }
            if (n < 15) return@forEachIndexed // too little voice
            val v = FloatArray(nc * 2)
            for (i in 0 until nc) { val m = sm[i] / n; v[i] = m.toFloat(); v[nc + i] = (sqrt(max(0.0, sq[i] / n - m * m)) * 0.5).toFloat() }
            emb += v; idx += ci; weight += min(8f, n / 50f)
        }
        if (emb.size < 4 || wanted == 1) { cues.forEach { it.speaker = 0 }; return 1 }
        // z-score every dimension, then unit length (cosine)
        val d = nc * 2
        for (k in 0 until d) {
            val m = emb.sumOf { it[k].toDouble() } / emb.size
            val sd = sqrt(emb.sumOf { (it[k] - m) * (it[k] - m) } / emb.size).coerceAtLeast(1e-6)
            emb.forEach { it[k] = ((it[k] - m) / sd).toFloat() }
        }
        emb.forEach { v -> val l = sqrt(v.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-6f); for (k in v.indices) v[k] /= l }

        val labels: IntArray
        if (wanted >= 2) labels = kmeans(emb, weight, wanted)
        else {
            var best = IntArray(emb.size); var bestScore = 0.10 // below this: one speaker
            for (k in 2..6) {
                if (emb.size < k * 3) break
                val l = kmeans(emb, weight, k)
                val s = silhouette(emb, l, k) - (k - 2) * 0.015
                if (s > bestScore) { bestScore = s; best = l }
            }
            labels = best
        }
        // give lines without enough voice the label of the nearest line
        val lab = IntArray(cues.size) { -1 }
        idx.forEachIndexed { i, ci -> lab[ci] = labels[i] }
        for (i in lab.indices) if (lab[i] < 0) lab[i] = (1 until lab.size).asSequence().flatMap { sequenceOf(i - it, i + it) }.firstOrNull { it in lab.indices && lab[it] >= 0 }?.let { lab[it] } ?: 0
        // smooth: a short line between two lines of the same speaker belongs to them
        for (i in 1 until lab.size - 1) if (lab[i - 1] == lab[i + 1] && lab[i] != lab[i - 1] && cues[i].end - cues[i].start < 1.2) lab[i] = lab[i - 1]
        // number the speakers in order of appearance
        val map = HashMap<Int, Int>()
        for (i in lab.indices) { val n = map.getOrPut(lab[i]) { map.size }; cues[i].speaker = n }
        return map.size
    }

    private fun dist(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return 1f - s }

    private fun kmeans(x: List<FloatArray>, w: List<Float>, k: Int): IntArray {
        val rnd = java.util.Random(7)
        var bestL = IntArray(x.size); var bestCost = Double.MAX_VALUE
        repeat(4) {
            // k-means++ start
            val cent = mutableListOf(x[rnd.nextInt(x.size)].copyOf())
            while (cent.size < k) {
                val dd = x.map { p -> cent.minOf { dist(p, it) }.toDouble().let { it * it } }
                var r = rnd.nextDouble() * dd.sum(); var pick = 0
                for (i in dd.indices) { r -= dd[i]; if (r <= 0) { pick = i; break } }
                cent += x[pick].copyOf()
            }
            val l = IntArray(x.size)
            for (iter in 0 until 30) {
                var changed = false
                for (i in x.indices) { val c = cent.indices.minBy { dist(x[i], cent[it]) }; if (c != l[i]) { l[i] = c; changed = true } }
                for (c in cent.indices) {
                    val v = FloatArray(x[0].size); var tw = 0f
                    for (i in x.indices) if (l[i] == c) { for (j in v.indices) v[j] += x[i][j] * w[i]; tw += w[i] }
                    if (tw > 0) { val len = sqrt(v.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-6f); for (j in v.indices) v[j] /= len; cent[c] = v }
                }
                if (!changed && iter > 0) break
            }
            val cost = x.indices.sumOf { dist(x[it], cent[l[it]]).toDouble() * w[it] }
            if (cost < bestCost) { bestCost = cost; bestL = l.copyOf() }
        }
        return bestL
    }

    private fun silhouette(x: List<FloatArray>, l: IntArray, k: Int): Double {
        val step = max(1, x.size / 500)
        val pick = x.indices.filter { it % step == 0 }
        var total = 0.0; var n = 0
        for (i in pick) {
            val sums = DoubleArray(k); val cnt = IntArray(k)
            for (j in pick) if (j != i) { sums[l[j]] += dist(x[i], x[j]); cnt[l[j]]++ }
            if (cnt[l[i]] == 0) continue
            val a = sums[l[i]] / cnt[l[i]]
            val b = (0 until k).filter { it != l[i] && cnt[it] > 0 }.minOfOrNull { sums[it] / cnt[it] } ?: continue
            total += (b - a) / max(a, b); n++
        }
        // clusters that are tiny do not count as speakers
        val sizes = IntArray(k).also { s -> l.forEach { s[it]++ } }
        if (sizes.any { it < max(3, x.size / 40) }) return -1.0
        return if (n == 0) -1.0 else total / n
    }
}

