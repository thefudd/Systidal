package com.pulseline.core

import kotlin.math.abs
import kotlin.math.sqrt

/** One cuff reading matched with the pulse shape recorded at the same time. */
class TrainingPair(val timeSec: Long, val features: DoubleArray, val systolic: Int, val diastolic: Int)

/** Ridge regression on standardized features. */
class Ridge private constructor(
    private val mean: DoubleArray,
    private val scale: DoubleArray,
    private val coef: DoubleArray,
    private val intercept: Double,
) {
    fun predict(x: DoubleArray): Double {
        var y = intercept
        for (j in coef.indices) y += coef[j] * (x[j] - mean[j]) / scale[j]
        return y
    }

    companion object {
        fun fit(xs: List<DoubleArray>, ys: DoubleArray, lambda: Double): Ridge {
            val n = xs.size; val p = xs[0].size
            val mean = DoubleArray(p) { j -> xs.sumOf { it[j] } / n }
            val scale = DoubleArray(p) { j ->
                val s = sqrt(xs.sumOf { (it[j] - mean[j]) * (it[j] - mean[j]) } / n)
                if (s > 1e-12) s else 1.0
            }
            val ym = ys.average()
            val a = Array(p) { DoubleArray(p) }
            val b = DoubleArray(p)
            for (i in 0 until n) {
                val z = DoubleArray(p) { (xs[i][it] - mean[it]) / scale[it] }
                for (r in 0 until p) {
                    b[r] += z[r] * (ys[i] - ym)
                    for (c in 0 until p) a[r][c] += z[r] * z[c]
                }
            }
            for (r in 0 until p) a[r][r] += lambda
            return Ridge(mean, scale, solve(a, b), ym)
        }

        /** Gaussian elimination with partial pivoting (matrix is positive definite here). */
        private fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray {
            val n = b.size
            val m = Array(n) { r -> DoubleArray(n + 1) { c -> if (c < n) a[r][c] else b[r] } }
            for (col in 0 until n) {
                val piv = (col until n).maxByOrNull { abs(m[it][col]) }!!
                val t = m[col]; m[col] = m[piv]; m[piv] = t
                val d = m[col][col]
                if (abs(d) < 1e-12) continue
                for (r in 0 until n) if (r != col) {
                    val f = m[r][col] / d
                    if (f != 0.0) for (c in col..n) m[r][c] -= f * m[col][c]
                }
            }
            return DoubleArray(n) { if (abs(m[it][it]) < 1e-12) 0.0 else m[it][n] / m[it][it] }
        }
    }
}

/**
 * Where estimates can be trusted: near the pulse shapes and cuff readings the model learned from.
 * Outside that the model is only extrapolating, and can produce impossible numbers.
 */
class EstimateLimits(pairs: List<TrainingPair>) {
    private val mean = DoubleArray(pairs[0].features.size) { j -> pairs.sumOf { it.features[j] } / pairs.size }
    private val sd = DoubleArray(mean.size) { j ->
        sqrt(pairs.sumOf { (it.features[j] - mean[j]) * (it.features[j] - mean[j]) } / pairs.size).takeIf { it > 1e-12 } ?: 1.0
    }
    private val systolic = pairs.minOf { it.systolic } - MARGIN..pairs.maxOf { it.systolic } + MARGIN
    private val diastolic = pairs.minOf { it.diastolic } - MARGIN..pairs.maxOf { it.diastolic } + MARGIN

    fun allow(features: DoubleArray, sys: Int, dia: Int): Boolean =
        features.indices.all { abs(features[it] - mean[it]) / sd[it] <= MAX_SD } &&
            sys in systolic && dia in diastolic && dia < sys

    private companion object {
        /** How far, in mmHg, an estimate may go beyond the cuff readings the model learned from. */
        const val MARGIN = 15
        /** How far a pulse shape may be from the average one, in standard deviations. */
        const val MAX_SD = 4.0
    }
}

data class TargetResult(
    val name: String,
    val modelError: Double?,
    val baselineError: Double?,
    val passes: Boolean,
)

data class ModelReport(
    val pairsUsed: Int,
    val daysUsed: Int,
    /** Share of no-skill shuffles that did as well as the real model (lower is better). */
    val chanceOfFluke: Double,
    val systolic: TargetResult,
    val diastolic: TargetResult,
    private val sysModel: Ridge?,
    private val diaModel: Ridge?,
    private val limits: EstimateLimits? = null,
) {
    /** Estimates are offered only when both targets pass the day-by-day test. */
    val usable: Boolean get() = systolic.passes && diastolic.passes && sysModel != null && diaModel != null

    /** Enough pairs and days for the test to run at all. */
    val tested: Boolean get() = systolic.modelError != null

    /** Null while the model isn't usable, and for a pulse unlike the ones it learned from. */
    fun estimate(features: DoubleArray): Pair<Int, Int>? {
        if (!usable) return null
        val sys = Math.round(sysModel!!.predict(features)).toInt()
        val dia = Math.round(diaModel!!.predict(features)).toInt()
        return if (limits != null && limits.allow(features, sys, dia)) sys to dia else null
    }
}

/**
 * The honest test, day by day. Each day's readings are predicted by a model fitted only on the
 * other days, and compared with simply guessing the other days' average.
 *
 * Working by day matters: readings taken minutes apart are nearly identical, so a model tested
 * on readings from a session it learned from looks far better than it really is.
 *
 * To pass, both numbers must be predicted at least 10% better than the average, and that
 * improvement must beat 95% of 199 shuffles in which each day's cuff readings are swapped onto
 * another day's pulse recordings. The shuffles show how well a model with no real skill scores
 * on data shaped like yours, which keeps false passes near 5% even with few days.
 */
object BpModel {
    const val MIN_PAIRS = 12
    const val MIN_DAYS = 7
    private const val LAMBDA = 10.0
    private const val SHUFFLES = 199
    private const val MIN_GAIN = 0.10

    private class Day(val features: List<DoubleArray>, val sys: IntArray, val dia: IntArray)

    /** Leave-one-day-out errors (model, average-guess) for one target. */
    private fun lodo(days: List<Day>, targets: List<IntArray>): Pair<Double, Double> {
        var modelSum = 0.0; var baseSum = 0.0; var count = 0
        for (i in days.indices) {
            val xs = ArrayList<DoubleArray>(); val ys = ArrayList<Double>()
            for (k in days.indices) if (k != i) {
                xs.addAll(days[k].features); targets[k].forEach { ys += it.toDouble() }
            }
            val m = Ridge.fit(xs, ys.toDoubleArray(), LAMBDA)
            val base = ys.average()
            days[i].features.forEachIndexed { j, f ->
                val y = targets[i][j]
                modelSum += abs(m.predict(f) - y); baseSum += abs(base - y); count++
            }
        }
        return modelSum / count to baseSum / count
    }

    /** Gives day i the cuff values of day perm[i], repeated or cut to day i's number of readings. */
    private fun shuffled(days: List<Day>, perm: IntArray, pick: (Day) -> IntArray): List<IntArray> =
        days.indices.map { i -> val src = pick(days[perm[i]]); IntArray(days[i].features.size) { src[it % src.size] } }

    fun evaluate(
        allPairs: List<TrainingPair>,
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
        seed: Long = 42,
    ): ModelReport {
        val pairs = allPairs.sortedBy { it.timeSec }
        val n = pairs.size
        val byDay = pairs.groupBy { java.time.Instant.ofEpochSecond(it.timeSec).atZone(zone).toLocalDate() }
        val none = { name: String -> TargetResult(name, null, null, false) }
        if (n < MIN_PAIRS || byDay.size < MIN_DAYS) {
            return ModelReport(n, byDay.size, 1.0, none("Systolic"), none("Diastolic"), null, null)
        }
        val days = byDay.values.map { d -> Day(d.map { it.features }, d.map { it.systolic }.toIntArray(), d.map { it.diastolic }.toIntArray()) }

        val (sysModel, sysBase) = lodo(days, days.map { it.sys })
        val (diaModel, diaBase) = lodo(days, days.map { it.dia })
        fun gain(m: Double, b: Double) = if (b > 0) 1 - m / b else 0.0
        val realGain = minOf(gain(sysModel, sysBase), gain(diaModel, diaBase))

        // How often does a model with no real link to the pulse shape do as well?
        val rnd = java.util.Random(seed)
        var asGood = 0
        repeat(SHUFFLES) {
            val perm = IntArray(days.size) { it }
            for (i in perm.size - 1 downTo 1) { val j = rnd.nextInt(i + 1); val t = perm[i]; perm[i] = perm[j]; perm[j] = t }
            val (sm, sb) = lodo(days, shuffled(days, perm) { it.sys })
            val (dm, db) = lodo(days, shuffled(days, perm) { it.dia })
            if (minOf(gain(sm, sb), gain(dm, db)) >= realGain) asGood++
        }
        val pValue = (asGood + 1.0) / (SHUFFLES + 1)
        val significant = pValue <= 0.05

        val sysPass = gain(sysModel, sysBase) >= MIN_GAIN && significant
        val diaPass = gain(diaModel, diaBase) >= MIN_GAIN && significant
        fun full(pick: (TrainingPair) -> Int) = Ridge.fit(pairs.map { it.features }, DoubleArray(n) { pick(pairs[it]).toDouble() }, LAMBDA)
        return ModelReport(
            n, days.size, pValue,
            TargetResult("Systolic", sysModel, sysBase, sysPass),
            TargetResult("Diastolic", diaModel, diaBase, diaPass),
            full { it.systolic }, full { it.diastolic }, EstimateLimits(pairs),
        )
    }
}
