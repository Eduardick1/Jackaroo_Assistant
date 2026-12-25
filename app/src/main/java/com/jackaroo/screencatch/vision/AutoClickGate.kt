package com.jackaroo.screencatch.vision

import com.jackaroo.screencatch.model.AutoClickTarget
import com.jackaroo.screencatch.model.HandCardObservation
import kotlin.math.abs

/** One attempt per observed button appearance, regardless of the gesture's outcome. */
internal class AutoClickGate {
    private var attempted = false
    private var absent = 0
    private var previous: AutoClickTarget? = null
    private var previousHand: List<HandCardObservation>? = null
    private var stable = 0
    private var latestMs = 0L

    /** Break tentative evidence without allowing another tap on a button already attempted. */
    fun invalidate() {
        absent = 0
        previous = null
        previousHand = null
        stable = 0
    }

    fun observe(
        target: AutoClickTarget?,
        hand: List<HandCardObservation>?,
        buttonVisible: Boolean?,
        ready: Boolean,
        boardVisible: Boolean,
        dealAnimation: Boolean,
        enabled: Boolean,
        capturedAtMs: Long,
        nowMs: Long,
    ): AutoClickTarget? {
        if (capturedAtMs <= latestMs || nowMs - capturedAtMs !in 0..1000) {
            invalidate()
            return null
        }
        latestMs = capturedAtMs
        if (boardVisible && !dealAnimation && buttonVisible == false) {
            previous = null
            previousHand = null
            stable = 0
            if (++absent >= 2) attempted = false
            return null
        }
        absent = 0
        if (!enabled || !boardVisible || dealAnimation || buttonVisible != true || target == null ||
            target.capturedAtMs != capturedAtMs || target.screenWidth <= 0 || target.screenHeight <= 0 ||
            !target.x.isFinite() || !target.y.isFinite() ||
            target.x !in 0f..<target.screenWidth.toFloat() || target.y !in 0f..<target.screenHeight.toFloat() ||
            hand == null || hand.size !in 1..5 ||
            hand.any { it.rank == null || it.suit == null || it.cornerBits == 0L }) {
            invalidate()
            return null
        }
        val old = previous
        val oldHand = previousHand
        val sameHand = oldHand != null && oldHand.size == hand.size && hand.indices.all {
            val a = oldHand[it]
            val b = hand[it]
            a.rank == b.rank && a.suit == b.suit &&
                java.lang.Long.bitCount(a.cornerBits xor b.cornerBits) <= 6 &&
                java.lang.Long.bitCount(a.cornerBits and b.cornerBits) * 4 >=
                    java.lang.Long.bitCount(a.cornerBits or b.cornerBits) * 3
        }
        val sameTarget = old != null && capturedAtMs - old.capturedAtMs in 1..1000 &&
            old.screenWidth == target.screenWidth && old.screenHeight == target.screenHeight &&
            abs(old.x - target.x) <= 4f && abs(old.y - target.y) <= 4f
        stable = if (sameHand && sameTarget) stable + 1 else 1
        previous = target
        previousHand = hand.toList()
        if (!ready || stable < 2 || attempted) return null
        attempted = true
        return target
    }
}
