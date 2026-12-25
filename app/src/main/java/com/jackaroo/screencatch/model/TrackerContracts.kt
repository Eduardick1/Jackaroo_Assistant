package com.jackaroo.screencatch.model

import android.media.projection.MediaProjection
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.hypot

/** Ace marks, the Four mark, and the Queen mark are not extra ranks. */
enum class Rank(val shortLabel: String) {
    ACE("A"),
    TWO("2"),
    THREE("3"),
    FOUR("4"),
    FIVE("5"),
    SIX("6"),
    SEVEN("7"),
    EIGHT("8"),
    NINE("9"),
    TEN("10"),
    JACK("J"),
    QUEEN("12"),
    KING("K");

    /** Label on the overlay cell. Ten and the queen stay 10 and 12 on the card face. */
    fun panelLabel(): String = when (this) {
        TEN -> "0"
        QUEEN -> "D"
        else -> shortLabel
    }
}

internal enum class Suit { CLUBS, SPADES, HEARTS, DIAMONDS }

/** Position is measured from the screen origin in card widths, independent of calibration. */
internal data class CenterCard(
    val rank: Rank,
    val suit: Suit? = null,
    val angle: Int = 0,
    val x: Float = 0f,
    val y: Float = 0f,
    val settled: Boolean = true,
    val corroborated: Boolean = false,
    val capturedAtMs: Long = 0L,
    val faceBits: Long = 0L,
    val cornerBits: Long = 0L,
) {
    // A clipped corner can flip the inferred reading direction without a play.
    private fun tilt(other: CenterCard): Int {
        val delta = abs(angle - other.angle) % 180
        return minOf(delta, 180 - delta)
    }

    fun steadyWith(other: CenterCard) =
        tilt(other) <= 5 && hypot(x - other.x, y - other.y) <= .05f

    fun movedFrom(other: CenterCard) =
        tilt(other) >= 15 || hypot(x - other.x, y - other.y) >= .15f
}

/** Independent marks on the same extracted face agree when corroborated is true. */
internal data class RankReading(val rank: Rank?, val corroborated: Boolean = false)

/** One physical hand slot. Unknown evidence never supplies a missing copy. */
internal data class HandCardObservation(
    val rank: Rank?,
    val suit: Suit?,
    val cornerBits: Long = 0L,
)

/** Button absence is reliable only when discardAllVisible is false, not null. */
internal data class FrameReading(
    val hand: List<HandCardObservation>?,
    val center: CenterCard?,
    val discardAllVisible: Boolean?,
    /** Verified central "СБРОС!" artwork confirms one Ten play; null means ambiguous. */
    val tenDiscardVisible: Boolean? = false,
)

data class DeckState(
    val round: Int,
    val remaining: Map<Rank, Int>,
    val totalLeft: Int,
    val isSynced: Boolean,
    val handRanks: Set<Rank>,
)

/** Fractions of the screen. */
data class RoiBox(
    val leftPct: Float,
    val topPct: Float,
    val rightPct: Float,
    val bottomPct: Float,
)

interface IDeckTracker {
    val state: StateFlow<DeckState>

    /**
     * Publish the visible ranks without subtracting them. FrameEvents supplies [dealSize]
     * once for the initial hand, or a full new hand after two reliable empty frames.
     * An initial size of 1–3 records an active hand without changing its round or counts.
     * Only 4 or 5 names a deal. Active-hand changes omit the size, updating the hand alone.
     */
    fun onHandObserved(handRanks: Set<Rank>, dealSize: Int? = null)

    /** Subtract one copy for every confirmed new center card, including a play from the hand. */
    fun onCenterCardPlayed(card: Rank)

    /**
     * Atomically subtract the still-uncounted copies of one confirmed whole-hand discard.
     * Vision excludes copies already counted as center cards and supplies this remainder once.
     * Preserve duplicate ranks, round, synced status and hand dots. An empty list changes nothing.
     */
    fun onHandDiscarded(cards: List<Rank>)

    /** Manual plus or minus for one Rank. */
    fun adjustCard(rank: Rank, delta: Int)

    /** Reset. Clears Synced. */
    fun resetAll()

    /** Sets Round to 1, 2, or 3, marks Synced, and leaves Remaining unchanged. */
    fun setRound(round: Int)
}

/** Latest verified button center in full-screen pixels. Never an accounting event. */
data class AutoClickTarget(
    val x: Float,
    val y: Float,
    val capturedAtMs: Long,
    val screenWidth: Int,
    val screenHeight: Int,
)

interface IScreenAnalyzer {
    fun start(projection: MediaProjection, width: Int, height: Int)
    fun stop()
    fun updateRoi(handBox: RoiBox, centerBox: RoiBox)
    fun setCalibrating(active: Boolean)
    fun clearObservations()

    /** Synchronous main-thread delivery from the current capture and zones, once per appearance. */
    fun setAutoClickListener(listener: ((AutoClickTarget) -> Unit)?)
}
