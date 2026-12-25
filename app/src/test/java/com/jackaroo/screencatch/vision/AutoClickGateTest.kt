package com.jackaroo.screencatch.vision

import com.jackaroo.screencatch.domain.DeckTrackerImpl
import com.jackaroo.screencatch.model.AutoClickTarget
import com.jackaroo.screencatch.model.CenterCard
import com.jackaroo.screencatch.model.FrameReading
import com.jackaroo.screencatch.model.HandCardObservation
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.Suit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoClickGateTest {
    private val gate = AutoClickGate()
    private val cards = listOf(
        HandCardObservation(Rank.EIGHT, Suit.SPADES, 0x0f3f0f3fL),
        HandCardObservation(Rank.SEVEN, Suit.DIAMONDS, 0x77777777L),
    )
    private var time = 0L

    private fun observe(
        hand: List<HandCardObservation>? = cards,
        button: Boolean? = true,
        ready: Boolean = true,
        board: Boolean = true,
        animation: Boolean = false,
        enabled: Boolean = true,
        x: Float = 540f,
        captured: Long = time + 350,
        now: Long = captured,
    ): AutoClickTarget? {
        time = maxOf(time, captured)
        val target = if (button == true) AutoClickTarget(x, 1873f, captured, 1080, 2400) else null
        return gate.observe(target, hand, button, ready, board, animation, enabled, captured, now)
    }

    @Test fun twoStablePhysicalReadingsReturnOnlyTheLatestTargetOnce() {
        assertNull(observe())
        val target = observe()
        assertNotNull(target)
        assertEquals(time, target!!.capturedAtMs)
        assertEquals(540f, target.x)
        assertEquals(1873f, target.y)
        repeat(12) { assertNull(observe()) }
    }

    @Test fun oneCardStillRequiresTwoCompleteReadings() {
        assertNull(observe(cards.take(1)))
        assertNotNull(observe(cards.take(1)))
        repeat(3) { assertNull(observe(cards.take(1))) }
    }

    @Test fun readinessCanBecomeTrueOnTheSecondStableFrame() {
        assertNull(observe(ready = false))
        assertNotNull(observe(ready = true))
    }

    @Test fun anIneligibleHandNeverTriggersEvenWhenTheButtonPersists() {
        repeat(5) { assertNull(observe(ready = false)) }
    }

    @Test fun disabledObservationsDoNotPrimeATap() {
        repeat(3) { assertNull(observe(enabled = false)) }
        assertNull(observe())
        assertNotNull(observe())
    }

    @Test fun invalidationAndDisableCannotRepeatAnAttemptedAppearance() {
        observe()
        assertNotNull(observe())
        // ROI changes, calibration, queue gaps, reset and capture stop all use this path.
        repeat(5) {
            gate.invalidate()
            observe(enabled = false)
            repeat(3) { assertNull(observe()) }
        }
    }

    @Test fun twoReliableAbsentReadingsPermitTheNextAppearance() {
        observe()
        assertNotNull(observe())
        assertNull(observe(button = false))
        assertNull(observe(button = false))
        assertNull(observe())
        assertNotNull(observe())
    }

    @Test fun oneAbsentReadingCannotRepeatAnAttemptedAppearance() {
        observe()
        observe()
        observe(button = false)
        repeat(4) { assertNull(observe()) }
    }

    @Test fun unknownEvidenceBreaksConsecutiveAbsence() {
        observe()
        observe()
        observe(button = false)
        observe(button = null)
        observe(button = false)
        repeat(4) { assertNull(observe()) }
    }

    @Test fun unknownBoardAndAnimationCannotRearmAnAttempt() {
        observe()
        observe()
        repeat(3) { observe(button = false, board = false) }
        repeat(3) { observe(button = false, animation = true) }
        repeat(4) { assertNull(observe()) }
    }

    @Test fun partialHandsNeverAuthorizeInput() {
        val badHands = listOf(null, emptyList(), listOf(cards[0].copy(rank = null)),
            listOf(cards[0].copy(suit = null)), listOf(cards[0].copy(cornerBits = 0L)), List(6) { cards[0] })
        for (hand in badHands) repeat(3) { assertNull(observe(hand)) }
        assertNull(observe())
        assertNotNull(observe())
    }

    @Test fun unknownButtonBoardOrAnimationBreaksTentativeStability() {
        for (interrupt in listOf<() -> Unit>(
            { observe(button = null) }, { observe(board = false) }, { observe(animation = true) },
            { gate.invalidate() },
        )) {
            gate.invalidate()
            assertNull(observe())
            interrupt()
            assertNull(observe())
        }
        assertNotNull(observe())
    }

    @Test fun aChangingHandOrButtonPositionNeedsNewStableEvidence() {
        assertNull(observe())
        assertNull(observe(hand = cards.reversed()))
        assertNull(observe(hand = cards.reversed(), x = 560f))
        assertNotNull(observe(hand = cards.reversed(), x = 561f))
    }

    @Test fun staleFutureAndOutOfOrderFramesCannotTrigger() {
        observe()
        assertNull(observe(captured = time + 350, now = time + 1400))
        assertNull(observe())
        assertNull(observe(captured = time + 350, now = time + 349))
        assertNull(observe())
        assertNull(observe(captured = time - 1))
        assertNull(observe())
        assertNotNull(observe())
    }

    @Test fun aLongUnobservedGapBreaksStability() {
        observe()
        assertNull(observe(captured = time + 1001))
        assertNotNull(observe())
    }

    @Test fun invalidCoordinatesCannotAuthorizeInput() {
        for (x in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f, 1080f)) {
            repeat(2) { assertNull(observe(x = x)) }
        }
    }

    @Test fun multiCardReadinessRequiresTheExistingArmedCandidate() {
        val deck = DeckTrackerImpl()
        val events = FrameEvents(deck)
        events.frame(FrameReading(cards, null, true), 350)
        assertFalse(events.autoClickReady(cards))
        events.frame(FrameReading(cards, null, true), 700)
        assertTrue(events.autoClickReady(cards))
        assertEquals(52, deck.state.value.totalLeft)
        events.invalidate()
        assertFalse(events.autoClickReady(cards))
        events.frame(FrameReading(cards, null, true), 1050)
        assertFalse(events.autoClickReady(cards))
        events.frame(FrameReading(cards, null, true), 1400)
        assertTrue(events.autoClickReady(cards))
    }

    @Test fun singleCardReadinessDoesNotCountTheHeldCopyOrRequireABatch() {
        val deck = DeckTrackerImpl()
        val events = FrameEvents(deck)
        val single = cards.take(1)
        repeat(2) { events.frame(FrameReading(single, null, true), (it + 1) * 350L) }
        assertTrue(events.autoClickReady(single))
        assertEquals(52, deck.state.value.totalLeft)
        val top = CenterCard(Rank.EIGHT, Suit.SPADES, corroborated = true,
            cornerBits = single[0].cornerBits, capturedAtMs = 1050)
        events.frame(FrameReading(emptyList(), top, false), 1050)
        events.frame(FrameReading(emptyList(), top.copy(capturedAtMs = 1400), false), 1400)
        assertEquals(51, deck.state.value.totalLeft)
    }

    @Test fun aCurrentAcceptedPossiblyHeldCenterBlocksBothSingleAndMultiInput() {
        for (hand in listOf(cards, cards.take(1))) for (suit in listOf(Suit.SPADES, null)) {
            val events = FrameEvents(DeckTrackerImpl())
            repeat(2) { events.frame(FrameReading(hand, null, true), (it + 1) * 350L) }
            assertTrue(events.autoClickReady(hand))
            val top = CenterCard(Rank.EIGHT, suit, corroborated = true, capturedAtMs = 1050)
            events.frame(FrameReading(hand, top, true), 1050)
            assertFalse(events.autoClickReady(hand))
            val unrelated = CenterCard(Rank.KING, Suit.HEARTS, corroborated = true, capturedAtMs = 1400)
            events.frame(FrameReading(hand, unrelated, true), 1400)
            assertFalse(events.autoClickReady(hand))
        }
    }

    @Test fun aKnownDifferentSuitOldCenterDoesNotBlockAnUncountedHand() {
        for (hand in listOf(cards, cards.take(1))) {
            val events = FrameEvents(DeckTrackerImpl())
            repeat(2) {
                val t = (it + 1) * 350L
                val old = CenterCard(Rank.EIGHT, Suit.HEARTS, corroborated = true, capturedAtMs = t)
                events.frame(FrameReading(hand, old, true), t)
            }
            assertTrue(events.autoClickReady(hand))
        }
    }
}
