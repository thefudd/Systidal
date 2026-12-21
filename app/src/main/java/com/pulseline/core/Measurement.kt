package com.pulseline.core

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

object Measurement {
    /** How far the band's clock may differ from the phone's. Each sync sets it. */
    private const val CLOCK_TOLERANCE_SEC = 30L
    /** The band sends two on-demand recordings at once; their end times are this close. */
    private const val SAME_RECORDING_SEC = 5L

    /**
     * The recordings that belong to a measurement running from [startSec] to [endSec].
     *
     * The band also re-sends older recordings it is still holding, so being the newest is not
     * enough: if this measurement's recording was damaged, the newest one left is an old one.
     * [alreadySaved] holds the ids stored before the measurement began.
     */
    fun recordingsFrom(
        received: List<WaveformRecord>,
        alreadySaved: Set<String>,
        startSec: Long,
        endSec: Long,
    ): List<WaveformRecord> {
        val window = (startSec - CLOCK_TOLERANCE_SEC)..(endSec + CLOCK_TOLERANCE_SEC)
        val mine = received.filter { it.isOnDemand && it.endTimeSec in window && it.id !in alreadySaved }
        val newest = mine.maxOfOrNull { it.endTimeSec } ?: return emptyList()
        return mine.filter { it.endTimeSec >= newest - SAME_RECORDING_SEC }
    }

    /**
     * Runs [wait], then passes whatever [received] holds to [save], even if the wait was cancelled
     * or failed, so a cuff reading that has arrived is never lost by stopping early.
     */
    suspend fun <T> savingOnExit(received: () -> ByteArray?, save: suspend (ByteArray) -> Unit, wait: suspend () -> T): T =
        try {
            wait()
        } finally {
            withContext(NonCancellable) { received()?.let { save(it) } }
        }
}

object SyncCheck {
    /** Why a sync didn't fetch everything, or null if it did. [expectedBlocks] is null if the band didn't say. */
    fun problem(expectedBlocks: Int?, blocksSeen: Int, recordingsSaved: Boolean, activityComplete: Boolean): String? = when {
        expectedBlocks == null -> "the band didn't say what it's holding"
        expectedBlocks > 0 && blocksSeen < expectedBlocks -> "the recordings stopped partway"
        expectedBlocks > 0 && !recordingsSaved -> "not every recording could be saved"
        !activityComplete -> "the activity data didn't all arrive"
        else -> null
    }
}
