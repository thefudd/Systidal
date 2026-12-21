package com.pulseline.data

import com.pulseline.core.ModelReport
import com.pulseline.core.PulseAnalysis
import com.pulseline.core.RecordInfo
import com.pulseline.core.SignalQuality

/** A recording with its analysis, and its blood pressure estimate if there is one. */
data class RecordingItem(
    val record: RecordInfo,
    val analysis: PulseAnalysis,
    val estimate: Pair<Int, Int>?,
    val pairId: String?,
)

/** True if this recording is clear enough for an estimate, but it was held back as unreliable. */
fun ModelReport?.hidesEstimateOf(item: RecordingItem): Boolean =
    this != null && usable && item.estimate == null && item.analysis.quality != SignalQuality.POOR && item.analysis.features != null

/** A cuff reading with the best of the recordings taken with it. [usable] means the model can learn from it. */
data class PairItem(val pair: SavedPair, val best: RecordingItem?, val usable: Boolean)
