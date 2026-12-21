package com.pulseline.core

/** What the screens need to know about a recording, without its samples. */
data class RecordInfo(
    val id: String,
    val endTimeSec: Long,
    val isOnDemand: Boolean,
    val headerHex: String,
    val sampleCount: Int,
    val sizeBytes: Int,
) {
    companion object {
        fun of(r: WaveformRecord) = RecordInfo(r.id, r.endTimeSec, r.isOnDemand, r.header.toHex(), r.sampleCount, r.raw.size)
    }
}

/**
 * The saved index of every recording's analysis, so the app doesn't reread and reanalyse every
 * waveform each time a screen refreshes. One line per recording, tab separated. The display
 * waveform isn't stored: it is redrawn from the recording when one is shown.
 *
 * [VERSION] goes up whenever the analysis changes, which makes the app rebuild the index.
 * Version 2 stopped counting a pulse's second wave as a beat; the columns are the same as in 1.
 */
object RecordIndex {
    const val VERSION = 2
    private const val MAGIC = "#pulseline-index"

    fun encode(entries: Collection<Pair<RecordInfo, PulseAnalysis>>): String = buildString {
        append(MAGIC).append(" v").append(VERSION).append('\n')
        for ((r, a) in entries.sortedBy { it.first.endTimeSec }) {
            val cols = listOf(
                r.id, r.endTimeSec.toString(), if (r.isOnDemand) "1" else "0", r.headerHex.replace(" ", ""),
                r.sampleCount.toString(), r.sizeBytes.toString(),
                d(a.heartRate), a.cleanBeats.toString(), d(a.beatVariation), d(a.motionFraction),
                a.quality.name, d(a.templateMatch),
                a.features?.values?.joinToString(",") { it.toString() } ?: "",
                d(a.rmssdMs),
            )
            append(cols.joinToString("\t")).append('\n')
        }
    }

    /**
     * Parses [text]; returns null if it was written by a different analysis version. Bad lines are
     * skipped. [allowOlder] also accepts earlier versions, for measurements whose waveforms are
     * gone: they can't be worked out again, so older ones are better than none.
     */
    fun decode(text: String, allowOlder: Boolean = false): List<Pair<RecordInfo, PulseAnalysis>>? {
        val lines = text.lines()
        val version = lines.first().trim().removePrefix("$MAGIC v").toIntOrNull() ?: return null
        if (version != VERSION && !(allowOlder && version in 1 until VERSION)) return null
        return lines.drop(1).filter { it.isNotBlank() }.mapNotNull { line ->
            runCatching {
                val c = line.split('\t')
                val info = RecordInfo(c[0], c[1].toLong(), c[2] == "1", spaced(c[3]), c[4].toInt(), c[5].toInt())
                val features = c[12].takeIf { it.isNotEmpty() }?.split(',')?.map { it.toDouble() }?.toDoubleArray()?.let { PulseFeatures(it) }
                val a = PulseAnalysis(
                    heartRate = c[6].toDoubleOrNull(),
                    cleanBeats = c[7].toInt(),
                    beatVariation = c[8].toDoubleOrNull(),
                    motionFraction = c[9].toDouble(),
                    quality = SignalQuality.valueOf(c[10]),
                    templateMatch = c[11].toDoubleOrNull(),
                    features = features,
                    display = FloatArray(0),
                    rmssdMs = c[13].toDoubleOrNull(),
                )
                info to a
            }.getOrNull()
        }
    }

    private fun d(v: Double?) = v?.toString() ?: ""
    private fun spaced(hex: String) = hex.chunked(2).joinToString(" ")
}
