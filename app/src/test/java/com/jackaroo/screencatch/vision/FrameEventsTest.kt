package com.jackaroo.screencatch.vision

import com.jackaroo.screencatch.domain.DeckTrackerImpl
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.CenterCard
import com.jackaroo.screencatch.model.Suit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameEventsTest {
    private val tracker = DeckTrackerImpl()
    private val events = FrameEvents(tracker)
    private val state get() = tracker.state.value
    private val full = state.totalLeft
    private val ten = CenterCard(Rank.TEN, Suit.SPADES, 18, 3.57f, 6.01f)
    private val hand = listOf(Rank.TEN, Rank.TEN, Rank.JACK, Rank.FOUR)

    private fun show(card: CenterCard?) = repeat(2) { events.centerCard(card) }
    private fun clearHand() = repeat(2) { events.hand(emptyList()) }

    @Test
    fun eachNewTenCountsRegardlessOfWhoPlayedIt() {
        repeat(2) { events.hand(hand) }
        assertEquals(full, state.totalLeft)
        assertEquals(hand.toSet(), state.handRanks)
        show(ten)
        assertEquals(full - 1, state.totalLeft)
        assertTrue(Rank.TEN in state.handRanks)
        repeat(2) { events.hand(hand.drop(1)) }
        show(ten.copy(suit = Suit.CLUBS))
        assertEquals(full - 2, state.totalLeft)
        assertTrue(Rank.TEN in state.handRanks)
        repeat(2) { events.hand(hand.drop(2)) }
        assertFalse(Rank.TEN in state.handRanks)
        assertEquals(full - 2, state.totalLeft)
        show(ten.copy(suit = Suit.DIAMONDS))
        assertEquals(tracker.copiesPerRank - 3, state.remaining[Rank.TEN])
        assertEquals(full - 3, state.totalLeft)
    }

    @Test
    fun twoMatchingFramesAreRequiredEvenWhenOneRankIsHeld() {
        repeat(2) { events.hand(hand) }
        events.centerCard(ten)
        events.unknownCenter()
        events.centerCard(ten)
        events.invalidate()
        events.centerCard(ten)
        assertEquals(full, state.totalLeft)
        events.centerCard(ten)
        repeat(10) { events.centerCard(ten) }
        assertEquals(full - 1, state.totalLeft)
        show(ten.copy(rank = Rank.JACK))
        show(ten)
        assertEquals(full - 3, state.totalLeft)
    }

    @Test
    fun twoReliableSameRankSuitChangesAreRequired() {
        show(ten)
        val next = ten.copy(suit = Suit.CLUBS)
        events.centerCard(next)
        events.centerCard(ten.copy(suit = null))
        events.centerCard(next)
        assertEquals(full - 1, state.totalLeft)
        events.centerCard(next)
        assertEquals(full - 2, state.totalLeft)
        show(next.copy(suit = null))
        show(next)
        assertEquals(full - 2, state.totalLeft)
    }

    @Test
    fun stableChangesInAngleOrPositionProveARepeatPlay() {
        show(ten)
        val turned = ten.copy(angle = -22)
        events.centerCard(turned)
        assertEquals(full - 1, state.totalLeft)
        events.centerCard(turned.copy(angle = -21))
        show(turned)
        assertEquals(full - 2, state.totalLeft)
        val shifted = turned.copy(x = ten.x + .21f)
        show(shifted)
        show(shifted.copy(x = shifted.x + .01f, y = shifted.y - .02f))
        assertEquals(full - 3, state.totalLeft)
    }

    @Test
    fun jitterClippingAndUnstableMotionDoNotMakeRepeatPlays() {
        show(ten)
        show(ten.copy(angle = 21, x = ten.x + .04f))
        show(ten.copy(suit = null, angle = 198))
        events.centerCard(ten.copy(angle = 55))
        events.centerCard(ten.copy(angle = 76))
        events.centerCard(ten.copy(angle = 82))
        show(ten.copy(angle = 80, settled = false))
        show(ten)
        events.invalidate()
        show(ten)
        assertEquals(full - 1, state.totalLeft)
    }

    @Test
    fun anEnlargedCardSettlesWithoutCountingTwice() {
        show(ten.copy(settled = false, x = 2f, angle = 60))
        show(ten)
        show(ten)
        assertEquals(full - 1, state.totalLeft)
        show(ten.copy(angle = 60))
        assertEquals(full - 2, state.totalLeft)
    }

    @Test
    fun aDifferentConfirmedSuitCountsEvenIfThePreviousCardWasEnlarged() {
        show(ten.copy(settled = false))
        val next = ten.copy(suit = Suit.CLUBS)
        events.centerCard(next)
        assertEquals(full - 1, state.totalLeft)
        events.centerCard(next)
        show(next)
        assertEquals(full - 2, state.totalLeft)
    }

    @Test
    fun identicalCardOnlyRearmsAcrossConfirmedBoundaryAndTwoTrueBlanks() {
        repeat(2) { events.hand(hand) }
        show(ten)
        show(null)
        show(ten)
        assertEquals(full - 1, state.totalLeft)
        clearHand()
        events.centerCard(null)
        events.unknownCenter()
        events.centerCard(null)
        repeat(2) { events.hand(hand) }
        show(ten)
        assertEquals(full - 1, state.totalLeft)
        show(null)
        show(ten)
        assertEquals(full - 1, state.totalLeft)
        clearHand()
        show(ten)
        show(null)
        events.hand(hand + Rank.ACE)
        show(ten)
        assertEquals(full - 2, state.totalLeft)
    }

    @Test
    fun aCenterStillVisibleAtNewCycleDoesNotConsumeTheNewDeck() {
        events.hand(hand + Rank.ACE)
        show(ten)
        assertEquals(3, state.round)
        clearHand()
        repeat(2) { events.hand(hand) }
        show(ten)
        assertEquals(1, state.round)
        assertEquals(full, state.totalLeft)
        show(ten.copy(suit = Suit.HEARTS))
        assertEquals(full - 1, state.totalLeft)
    }

    @Test
    fun resetDropsBothPendingAndConfirmedEvidence() {
        repeat(2) { events.hand(hand) }
        show(ten)
        events.centerCard(ten.copy(rank = Rank.JACK))
        events.reset()
        tracker.resetAll()
        events.centerCard(ten.copy(rank = Rank.JACK))
        assertEquals(full, state.totalLeft)
        assertTrue(state.handRanks.isEmpty())
        show(ten)
        assertEquals(full - 1, state.totalLeft)
    }

    @Test
    fun corroboratedFastTenJackFiveNeedOneFrameEach() {
        for ((i, rank) in listOf(Rank.TEN, Rank.JACK, Rank.FIVE).withIndex()) {
            events.centerCard(CenterCard(rank, corroborated = true, capturedAtMs = 1000L + i * 250))
        }
        assertEquals(full - 3, state.totalLeft)
        for (rank in listOf(Rank.TEN, Rank.JACK, Rank.FIVE)) {
            assertEquals(tracker.copiesPerRank - 1, state.remaining[rank])
        }
    }

    @Test
    fun timestampsRejectRepeatedAndOutOfOrderResults() {
        events.centerCard(ten.copy(corroborated = true, capturedAtMs = 1000))
        events.centerCard(ten.copy(rank = Rank.JACK, corroborated = true, capturedAtMs = 900))
        events.centerCard(ten.copy(rank = Rank.JACK, corroborated = true, capturedAtMs = 1000))
        assertEquals(full - 1, state.totalLeft)
        events.centerCard(ten.copy(rank = Rank.JACK, corroborated = true, capturedAtMs = 1100))
        assertEquals(full - 2, state.totalLeft)
    }

    @Test
    fun theSamePrintedCardCannotBecomeASecondPlayThroughMotionOrWeakOcr() {
        val printed = ten.copy(corroborated = true, faceBits = 0x4455L)
        events.centerCard(printed)
        show(printed.copy(angle = 65))
        show(printed.copy(rank = Rank.JACK, corroborated = false))
        events.unknownCenter()
        events.centerCard(printed)
        assertEquals(full - 1, state.totalLeft)
    }

    @Test
    fun gradualFullRotationAndFingerprintDriftCountOnePlayBeforeAnAbruptRepeat() {
        // These fingerprints both came from one ace during the phone's rotation sweep.
        val prints = listOf(0x78003038303030L, 0x878f43038303000L)
        var card = ten.copy(rank = Rank.ACE, suit = Suit.DIAMONDS, corroborated = true)
        for (angle in 0 until 360) {
            card = card.copy(angle = angle - 47, x = 3.646f - angle * .001f,
                faceBits = prints[angle / 17 % prints.size], capturedAtMs = 1000L + angle * 350L)
            events.centerCard(card)
            assertEquals("same ace at $angle degrees", full - 1, state.totalLeft)
        }

        val next = card.copy(angle = card.angle + 40, faceBits = 0x1234567890L,
            capturedAtMs = card.capturedAtMs + 350)
        events.centerCard(next)
        assertEquals(full - 1, state.totalLeft)
        events.centerCard(next.copy(capturedAtMs = next.capturedAtMs + 350))
        assertEquals(full - 2, state.totalLeft)
    }

    @Test
    fun corroboratedSixAndNineWinOverACoarseFingerprintCollision() {
        val six = ten.copy(rank = Rank.SIX, faceBits = 0x4455L, corroborated = true)
        val nine = six.copy(rank = Rank.NINE)
        events.centerCard(six)
        events.centerCard(nine)
        assertEquals(full - 2, state.totalLeft)
    }

    @Test
    fun aPreviousTopReappearingDuringThePileAnimationStaysCounted() {
        val first = ten.copy(faceBits = 0x4455L, corroborated = true, capturedAtMs = 1000)
        val next = first.copy(rank = Rank.FIVE, faceBits = 0x6666L, capturedAtMs = 1250)
        events.centerCard(first)
        events.centerCard(next)
        events.centerCard(first.copy(capturedAtMs = 1500))
        assertEquals(full - 2, state.totalLeft)
    }

    @Test
    fun aStrongRankDoesNotConfirmASingleChangingSuit() {
        val printed = ten.copy(corroborated = true, faceBits = 0x4455L)
        events.centerCard(printed)
        events.centerCard(printed.copy(suit = Suit.CLUBS))
        events.centerCard(printed)
        assertEquals(full - 1, state.totalLeft)
        events.centerCard(printed.copy(suit = Suit.CLUBS))
        events.centerCard(printed.copy(suit = Suit.CLUBS))
        assertEquals(full - 2, state.totalLeft)
    }
}
