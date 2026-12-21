package com.pulseline.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class SignalQuality { GOOD, FAIR, POOR }

/** Pulse-shape measurements from the averaged beat. Order matches [NAMES]. */
class PulseFeatures(val values: DoubleArray) {
    companion object {
        val NAMES = listOf(
            "heart_rate_bpm", "rise_time_ms", "rise_fraction", "half_rise_fraction",
            "width_25", "width_50", "width_75", "decay_area", "max_slope_fraction",
        )
    }
}

class PulseAnalysis(
    val heartRate: Double?,
    val cleanBeats: Int,
    val beatVariation: Double?,
    val motionFraction: Double,
    val quality: SignalQuality,
    val templateMatch: Double?,
    val features: PulseFeatures?,
    /** Filtered, correctly oriented signal for display (pulses point up). */
    val display: FloatArray,
    /**
     * Heart rate variability (RMSSD, milliseconds) from beat-to-beat timing. Only for good
     * recordings. Beats are timed where each upstroke reaches half its height, interpolated
     * between samples, because the 10 ms sample spacing is too coarse on its own.
     */
    val rmssdMs: Double? = null,
) {
    /** The same results without the signal, which is large and only needed to draw one recording. */
    fun withoutDisplay() = PulseAnalysis(
        heartRate, cleanBeats, beatVariation, motionFraction, quality, templateMatch, features, FloatArray(0), rmssdMs,
    )
}

object Dsp {
    private const val FS = 100.0
    private const val BEAT_POINTS = 100

    // ---------- filters ----------

    private class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        fun run(x: DoubleArray): DoubleArray {
            val y = DoubleArray(x.size)
            var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
            for (i in x.indices) {
                val v = b0 * x[i] + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                x2 = x1; x1 = x[i]; y2 = y1; y1 = v
                y[i] = v
            }
            return y
        }
    }

    private fun lowPass(f: Double): Biquad {
        val w = 2 * PI * f / FS; val c = cos(w); val a = sin(w) / (2 * 0.7071067811865476)
        val a0 = 1 + a
        return Biquad((1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, -2 * c / a0, (1 - a) / a0)
    }

    private fun highPass(f: Double): Biquad {
        val w = 2 * PI * f / FS; val c = cos(w); val a = sin(w) / (2 * 0.7071067811865476)
        val a0 = 1 + a
        return Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - a) / a0)
    }

    /** Zero-phase band-pass: 4th-order high-pass and low-pass, run forward and backward. */
    fun bandPass(x: DoubleArray, lo: Double, hi: Double): DoubleArray {
        if (x.size < 4) return x.copyOf()
        val mean = x.average()
        val pad = minOf(300, x.size - 1)
        val n = x.size
        val ext = DoubleArray(n + 2 * pad)
        val first = x[0] - mean; val last = x[n - 1] - mean
        for (i in 0 until pad) {
            ext[i] = 2 * first - (x[pad - i] - mean)
            ext[n + pad + i] = 2 * last - (x[n - 2 - i] - mean)
        }
        for (i in 0 until n) ext[pad + i] = x[i] - mean
        val stages = listOf(highPass(lo), highPass(lo), lowPass(hi), lowPass(hi))
        var y = ext
        for (s in stages) y = s.run(y)
        y.reverse()
        for (s in stages) y = s.run(y)
        y.reverse()
        return y.copyOfRange(pad, pad + n)
    }

    // ---------- helpers ----------

    fun median(v: DoubleArray): Double {
        if (v.isEmpty()) return Double.NaN
        val s = v.sortedArray(); val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
    }

    private fun correlation(a: DoubleArray, b: DoubleArray): Double {
        val ma = a.average(); val mb = b.average()
        var sab = 0.0; var saa = 0.0; var sbb = 0.0
        for (i in a.indices) {
            val da = a[i] - ma; val db = b[i] - mb
            sab += da * db; saa += da * da; sbb += db * db
        }
        return if (saa <= 0 || sbb <= 0) 0.0 else sab / sqrt(saa * sbb)
    }

    /** Stretches one beat to [BEAT_POINTS] samples, so beats of different lengths can be averaged. */
    private fun resample(x: DoubleArray, from: Int, to: Int): DoubleArray {
        val out = DoubleArray(BEAT_POINTS)
        val span = (to - from).toDouble()
        for (k in 0 until BEAT_POINTS) {
            val pos = from + span * k / (BEAT_POINTS - 1)
            val i = pos.toInt().coerceIn(from, to)
            val j = minOf(i + 1, to)
            out[k] = x[i] + (x[j] - x[i]) * (pos - i)
        }
        return out
    }

    private fun minMax(v: DoubleArray): DoubleArray {
        val lo = v.min(); val hi = v.max()
        val r = hi - lo
        return DoubleArray(v.size) { if (r > 0) (v[it] - lo) / r else 0.0 }
    }

    // ---------- analysis ----------

    fun analyze(samples: DoubleArray): PulseAnalysis {
        val n = samples.size
        if (n < 1000) return poor(FloatArray(0))

        // The sensor reads reflected light, which falls as blood volume rises, so the signal is
        // flipped to make each pulse point up. This is fixed by physics; guessing it per
        // recording is fooled by movement.
        val inverted = DoubleArray(n) { -samples[it] }
        val hrBand = bandPass(inverted, 0.6, 4.0)
        val shape = bandPass(inverted, 0.5, 8.0)
        val display = FloatArray(n) { shape[it].toFloat() }

        // Motion: 1-second segments whose swing is far above the typical one.
        val seg = 100
        val segCount = n / seg
        val ranges = DoubleArray(segCount) { s ->
            var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
            for (i in s * seg until (s + 1) * seg) { if (shape[i] < lo) lo = shape[i]; if (shape[i] > hi) hi = shape[i] }
            hi - lo
        }
        val typical = median(ranges)
        val motionSeg = BooleanArray(segCount) { ranges[it] > 2.5 * typical }
        val motionFraction = motionSeg.count { it }.toDouble() / maxOf(1, segCount)
        fun inMotion(i: Int): Boolean {
            val s = i / seg
            if (s >= segCount) return true
            return motionSeg[s] || (s > 0 && motionSeg[s - 1] && i % seg < 20) ||
                (s + 1 < segCount && motionSeg[s + 1] && i % seg > 80)
        }

        // Beat peaks: local maxima at least 0.33 s apart, then drop small ones.
        val cands = (1 until n - 1).filter { hrBand[it] > hrBand[it - 1] && hrBand[it] >= hrBand[it + 1] }
        val taken = BooleanArray(n)
        val chosen = mutableListOf<Int>()
        for (c in cands.sortedByDescending { hrBand[it] }) {
            var ok = true
            for (k in maxOf(0, c - 33)..minOf(n - 1, c + 33)) if (taken[k]) { ok = false; break }
            if (ok) { taken[c] = true; chosen += c }
        }
        chosen.sort()
        fun amps(p: List<Int>): DoubleArray = DoubleArray(p.size) { k ->
            val from = if (k == 0) maxOf(0, p[k] - 100) else p[k - 1]
            var lo = Double.MAX_VALUE
            for (i in from..p[k]) if (hrBand[i] < lo) lo = hrBand[i]
            hrBand[p[k]] - lo
        }
        var peaks: List<Int> = chosen
        val a0 = amps(peaks)
        val cleanAmps = a0.filterIndexed { k, _ -> !inMotion(peaks[k]) }.toDoubleArray()
        val ref = if (cleanAmps.size >= 5) median(cleanAmps) else median(a0)
        peaks = peaks.filterIndexed { k, _ -> a0[k] >= 0.4 * ref }

        peaks = withoutSecondWaves(peaks, amps(peaks), hrBand, ::inMotion)

        val clean = peaks.map { !inMotion(it) }
        val ibis = intervals(peaks, ::inMotion)
        if (ibis.size < 8) return poor(display, motionFraction, ibis.size)

        val med = median(ibis)
        val hr = 60.0 * FS / med
        val cv = variation(ibis)

        val quality = when {
            ibis.size >= 15 && cv <= 0.12 && motionFraction <= 0.15 -> SignalQuality.GOOD
            ibis.size >= 10 && cv <= 0.25 && motionFraction <= 0.35 -> SignalQuality.FAIR
            else -> SignalQuality.POOR
        }

        // Averaged beat shape from clean, normal-length beats.
        val period = med.toInt()
        // Each beat runs from the lowest point before its peak to the lowest point before the next.
        val refined = peaks.map { p -> (maxOf(0, p - 10)..minOf(n - 1, p + 10)).maxByOrNull { shape[it] }!! }
        val feet = refined.mapIndexed { k, pk ->
            val from = if (k == 0) maxOf(0, pk - period) else refined[k - 1]
            (from..pk).minByOrNull { shape[it] }!!
        }
        val beats = mutableListOf<DoubleArray>()
        val lengths = mutableListOf<Double>()
        for (k in 0 until feet.size - 1) {
            if (!clean[k] || !clean[k + 1]) continue
            val len = feet[k + 1] - feet[k]
            if (len < 0.75 * period || len > 1.25 * period) continue
            beats += minMax(resample(shape, feet[k], feet[k + 1]))
            lengths += len.toDouble()
        }

        var features: PulseFeatures? = null
        var match: Double? = null
        if (beats.size >= 8 && quality != SignalQuality.POOR) {
            var template = DoubleArray(100) { i -> median(DoubleArray(beats.size) { beats[it][i] }) }
            val corrs = beats.map { correlation(it, template) }
            val keep = beats.indices.filter { corrs[it] >= 0.9 }
            if (keep.size >= 8) {
                template = minMax(DoubleArray(100) { i -> median(DoubleArray(keep.size) { beats[keep[it]][i] }) })
                match = keep.map { correlation(beats[it], template) }.average()
                // First crossings are used rather than the highest point, because some beats have
                // two humps of similar height and the highest point jumps between them.
                fun firstAbove(level: Double) = template.indexOfFirst { it >= level }.coerceAtLeast(0)
                val t90 = firstAbove(0.9)
                val t50 = firstAbove(0.5)
                val beatSec = median(DoubleArray(keep.size) { lengths[keep[it]] }) / FS
                fun width(level: Double) = template.count { it >= level } / 100.0
                val total = template.sum()
                val decay = if (total > 0) (t90 until 100).sumOf { template[it] } / total else 0.0
                val slope = (0 until 99).maxByOrNull { template[it + 1] - template[it] }!!
                features = PulseFeatures(
                    doubleArrayOf(
                        hr, t90 / 100.0 * beatSec * 1000.0, t90 / 100.0, t50 / 100.0,
                        width(0.25), width(0.5), width(0.75), decay, slope / 100.0,
                    )
                )
            }
        }

        val rmssd = if (quality == SignalQuality.GOOD) rmssd(shape, feet, refined, clean, med) else null
        return PulseAnalysis(hr, ibis.size + 1, cv, motionFraction, quality, match, features, display, rmssd)
    }

    /** Plausible gaps between neighbouring clean beats, in samples. */
    private fun intervals(peaks: List<Int>, inMotion: (Int) -> Boolean): DoubleArray =
        peaks.zipWithNext().filter { (a, b) -> !inMotion(a) && !inMotion(b) }
            .map { (a, b) -> (b - a).toDouble() }.filter { it in 33.0..200.0 }.toDoubleArray()

    /** Standard deviation as a share of the mean. */
    private fun variation(v: DoubleArray): Double {
        val mean = v.average()
        return sqrt(v.sumOf { (it - mean) * (it - mean) } / v.size) / mean
    }

    /**
     * Each pulse can have a smaller second wave, which at slower heart rates comes late enough to
     * look like a beat of its own. This splits the peaks into tall and short ones by [rises] and
     * drops the short ones, but only if the tall ones alone keep a steady rhythm, and that rhythm
     * either fits the signal clearly better or is much more even. Otherwise nothing is changed, so
     * beats that merely vary in height are kept.
     */
    private fun withoutSecondWaves(
        peaks: List<Int>, rises: DoubleArray, signal: DoubleArray, inMotion: (Int) -> Boolean,
    ): List<Int> {
        val sorted = rises.filterIndexed { k, _ -> !inMotion(peaks[k]) }.sorted()
        if (sorted.size < 12) return peaks
        // The split that best separates the two groups.
        val total = sorted.sum()
        var below = 0.0; var best = 0.0; var split = 0
        for (k in 1 until sorted.size) {
            below += sorted[k - 1]
            val gap = (total - below) / (sorted.size - k) - below / k
            val score = gap * gap * k * (sorted.size - k)
            if (score > best) { best = score; split = k }
        }
        if (split < sorted.size * 0.1) return peaks
        if (sorted.take(split).average() > 0.95 * sorted.drop(split).average()) return peaks

        val limit = (sorted[split - 1] + sorted[split]) / 2
        val tall = peaks.filterIndexed { k, _ -> rises[k] >= limit }
        val before = intervals(peaks, inMotion)
        val after = intervals(tall, inMotion)
        if (before.isEmpty() || after.size < 8 || variation(after) > 0.12) return peaks
        // The tall ones must run through the whole recording, not just parts of it.
        if (after.sum() < 0.9 * before.sum()) return peaks
        val gain = repeats(signal, median(after), inMotion) - repeats(signal, median(before), inMotion)
        // Either every beat was doubled, so the rhythm itself was wrong, or only some were, which
        // leaves the rhythm right but makes the gaps uneven.
        val allDoubled = gain >= 0.15
        val someDoubled = gain >= -0.05 && variation(after) <= 0.5 * variation(before)
        return if (allDoubled || someDoubled) tall else peaks
    }

    /** How well the still parts of [x] match themselves about [lag] samples later (1 = exactly). */
    private fun repeats(x: DoubleArray, lag: Double, inMotion: (Int) -> Boolean): Double =
        (lag.toInt() - 4..lag.toInt() + 4).maxOf { l ->
            var ab = 0.0; var aa = 0.0; var bb = 0.0
            for (i in 0 until x.size - l) {
                if (inMotion(i) || inMotion(i + l)) continue
                ab += x[i] * x[i + l]; aa += x[i] * x[i]; bb += x[i + l] * x[i + l]
            }
            if (aa > 0 && bb > 0) ab / sqrt(aa * bb) else 0.0
        }

    /** RMSSD from consecutive clean beats whose intervals are within 20% of the typical one. */
    private fun rmssd(shape: DoubleArray, feet: List<Int>, peaks: List<Int>, clean: List<Boolean>, typicalIbi: Double): Double? {
        // Time (in samples, fractional) where each upstroke crosses halfway from foot to peak.
        val t = DoubleArray(peaks.size) { k ->
            val f = feet[k]; val p = peaks[k]
            if (p <= f) return@DoubleArray Double.NaN
            val half = (shape[f] + shape[p]) / 2
            var i = f
            while (i < p && shape[i + 1] < half) i++
            if (i >= p) Double.NaN else {
                val a = shape[i]; val b = shape[i + 1]
                i + if (b != a) (half - a) / (b - a) else 0.0
            }
        }
        val ibis = DoubleArray(peaks.size) { Double.NaN } // ibis[k] = interval ending at beat k
        for (k in 1 until peaks.size) {
            if (!clean[k] || !clean[k - 1] || t[k].isNaN() || t[k - 1].isNaN()) continue
            val v = t[k] - t[k - 1]
            if (kotlin.math.abs(v - typicalIbi) <= 0.2 * typicalIbi) ibis[k] = v
        }
        val diffs = mutableListOf<Double>()
        for (k in 2 until peaks.size) {
            if (!ibis[k].isNaN() && !ibis[k - 1].isNaN()) diffs += (ibis[k] - ibis[k - 1]) * 1000.0 / FS
        }
        if (diffs.size < 10) return null
        return sqrt(diffs.sumOf { it * it } / diffs.size)
    }

    private fun poor(display: FloatArray, motion: Double = 1.0, beats: Int = 0) =
        PulseAnalysis(null, beats, null, motion, SignalQuality.POOR, null, null, display)

    /** Picks the better of several simultaneous recordings (on-demand ones come in pairs). */
    fun best(analyses: List<PulseAnalysis>): Int? {
        if (analyses.isEmpty()) return null
        fun score(a: PulseAnalysis): Double =
            (2 - a.quality.ordinal) * 1000.0 + (if (a.features != null) 500.0 else 0.0) +
                (a.templateMatch ?: 0.0) * 100.0 - (a.beatVariation ?: 1.0) * 100.0
        return analyses.indices.maxByOrNull { score(analyses[it]) }
    }

}
