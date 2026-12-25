package com.jackaroo.screencatch.vision

import com.jackaroo.screencatch.model.IDeckTracker
import com.jackaroo.screencatch.model.Rank

/** Slot counts establish deals. Only readable ranks affect the dots. */
internal class HandEvents(private val tracker: IDeckTracker) {
    private var active = false
    private var awaitingDeal = false
    private var previousSize: Int? = null
    private var previousReadable: Set<Rank>? = null
    private var emptyConfirmed = false

    val hasActiveHand get() = active
    val isConfirmedEmpty get() = emptyConfirmed

    /** True once when an active hand is confirmed empty. Size probes keep OCR evidence intact. */
    fun hand(slots: List<Rank?>?, ranksRead: Boolean = true): Boolean {
        if (slots == null || slots.size > 5) {
            invalidate()
            return false
        }
        val size = slots.size
        val prior = previousSize
        previousSize = size
        if (size == 0) {
            previousReadable = null
            if (prior != 0) {
                emptyConfirmed = false
                return false
            }
            emptyConfirmed = true
            val boundary = active
            if (active || tracker.state.value.handRanks.isNotEmpty()) {
                active = false
                awaitingDeal = true
                tracker.onHandObserved(emptySet())
            }
            return boundary
        }
        emptyConfirmed = false

        // After an empty row, short rows can still be cards moving into the new deal.
        val starting = !active && (size == 5 || size == 4 && prior == 4 ||
            !awaitingDeal && size < 4 && prior == size)
        if (!active && !starting && size < 4) return false
        val dealSize = size.takeIf { starting }
        if (starting) active = true
        val visible = slots.filterNotNull().toSet()
        val held = tracker.state.value.handRanks
        // A missing corner can hide any rank. Require two complete readings to remove a dot.
        val complete = visible.takeIf { null !in slots }
        val priorRanks = previousReadable
        val ranks = when {
            !ranksRead -> held
            starting -> visible
            complete == null || priorRanks == null -> held + visible
            else -> held.intersect(priorRanks) + visible
        }
        if (ranksRead) previousReadable = complete
        if (dealSize != null || ranks != held) tracker.onHandObserved(ranks, dealSize)
        return false
    }

    fun invalidate() {
        emptyConfirmed = false
        previousSize = null
        previousReadable = null
    }

    fun reset() {
        invalidate()
        active = false
        awaitingDeal = false
    }
}
