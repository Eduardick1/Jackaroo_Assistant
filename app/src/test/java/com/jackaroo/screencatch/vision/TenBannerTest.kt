package com.jackaroo.screencatch.vision

import com.jackaroo.screencatch.domain.DeckTrackerImpl
import com.jackaroo.screencatch.model.CenterCard
import com.jackaroo.screencatch.model.FrameReading
import com.jackaroo.screencatch.model.HandCardObservation
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.Suit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TenBannerTest {
    private val tracker = DeckTrackerImpl()
    private val events = FrameEvents(tracker)
    private var time = 1_000L
    private val ten = CenterCard(Rank.TEN, Suit.SPADES, x = 4f, y = 8f,
        corroborated = true, faceBits = 0xff00ffL, cornerBits = 0x7fffL)
    private val two = ten.copy(rank = Rank.TWO, faceBits = 0x700000000L)
    private val held = listOf(
        HandCardObservation(Rank.TEN, Suit.SPADES, 0x7fffL),
        HandCardObservation(Rank.FIVE, Suit.CLUBS, 0x7fffL),
    )
    private val tens get() = tracker.state.value.remaining.getValue(Rank.TEN)

    private fun frame(
        banner: Boolean? = false,
        card: CenterCard? = null,
        hand: List<HandCardObservation>? = null,
        board: Boolean = true,
        animation: Boolean = false,
        empty: Boolean = false,
        button: Boolean? = false,
    ) {
        time += 350
        events.frame(FrameReading(hand, card?.copy(capturedAtMs = time), button, banner), time,
            boardVisible = board, dealAnimation = animation, emptyPile = empty)
    }

    @Test fun oneVerifiedBannerCountsWithoutAnyReadableCenter() {
        frame(true)
        repeat(12) { frame(true) }
        assertEquals(3, tens)
        assertEquals(51, tracker.state.value.totalLeft)
    }

    @Test fun tenAndBannerInSameFrameAreOnePlay() {
        frame(true, ten)
        repeat(4) { frame(true, ten) }
        frame(false, ten)
        frame(false, ten)
        assertEquals(3, tens)
    }

    @Test fun tenBeforeBannerIsNotCountedAgain() {
        frame(card = ten)
        frame(true)
        frame(true, ten)
        frame(false, ten)
        assertEquals(3, tens)
    }

    @Test fun knownTenCanSettleAtAnotherPoseAfterAnOccludedBannerAndGap() {
        frame(card = ten)
        frame(true)
        events.invalidate()
        frame(null)
        val settled = ten.copy(angle = 33, x = 4.2f, faceBits = 0xff0000L)
        frame(false, settled)
        frame(false, settled)
        assertEquals(3, tens)
    }

    @Test fun aLongUnreadableRevealRemainsTheSameExistingPlay() {
        frame(true)
        frame(false)
        frame(false)
        events.invalidate()
        time += 20_000
        frame(null)
        frame(false, ten)
        assertEquals(3, tens)
    }

    @Test fun reobservingTheOldNonTenDoesNotConsumeTheTenIdentity() {
        frame(card = two)
        frame(true, two)
        repeat(3) { frame(true, two) }
        frame(false, ten)
        assertEquals(3, tens)
        assertEquals(50, tracker.state.value.totalLeft)
    }

    @Test fun aNewNonTenDuringBannerRetiresTheOldTenIdentity() {
        frame(card = two)
        frame(true, two)
        frame(true, two.copy(rank = Rank.THREE, faceBits = 0x777000000L))
        frame(true, ten)
        assertEquals(2, tens)
        assertEquals(48, tracker.state.value.totalLeft)
    }

    @Test fun aRecentTenAlreadyCoveredByBurnedCardCanPayForItsLateBanner() {
        frame(card = ten)
        frame(card = two)
        frame(true, two)
        assertEquals(3, tens)
        assertEquals(50, tracker.state.value.totalLeft)
        time += 2_000
        frame(true, ten)
        assertEquals(2, tens)
        assertEquals(49, tracker.state.value.totalLeft)
    }

    @Test fun anOldCoveredTenCannotPayForAnUnrelatedLaterBanner() {
        frame(card = ten)
        frame(card = two)
        time += 5_000
        frame(true, two)
        assertEquals(2, tens)
    }

    @Test fun aTenFromTenSecondsAgoCannotPayForANewBannerWithoutPhysicalEvidence() {
        frame(card = ten)
        time += 10_000
        frame(true)
        assertEquals(2, tens)
    }

    @Test fun aDelayedBannerWithTheSamePhysicalTenStillCountsOneCopy() {
        frame(card = ten)
        time += 10_000
        frame(true, ten)
        repeat(3) { frame(true, ten) }
        assertEquals(3, tens)
    }

    @Test fun aKnownDifferentSuitIsStillARepeatPlayDuringBanner() {
        frame(card = ten)
        frame(true)
        val next = ten.copy(suit = Suit.HEARTS, faceBits = 0x7007L)
        frame(true, next)
        frame(true, next)
        assertEquals(2, tens)
        frame(false, next)
        frame(false, next)
        frame(true, next)
        assertEquals(2, tens)
        frame(false, next)
        frame(false, next)
        frame(true, next)
        assertEquals(1, tens)
    }

    @Test fun freshBannerAndStrongDifferentSuitCountEvenIfTheNewTenLastsOneFrame() {
        frame(card = ten)
        frame(true, ten.copy(suit = Suit.HEARTS, faceBits = 0x7f000070L))
        frame(true, two)
        assertEquals(2, tens)
        assertEquals(49, tracker.state.value.totalLeft)
    }

    @Test fun aResolvedPhysicalTenStillAllowsLaterPoseRepeat() {
        frame(true, ten)
        val next = ten.copy(angle = 40, x = 4.2f, faceBits = 0x7007L)
        frame(true, next)
        frame(true, next)
        assertEquals(2, tens)
    }

    @Test fun exactlyTwoReliableAbsencesPermitAnotherBanner() {
        frame(true, ten)
        frame(false, ten)
        frame(null, ten)
        frame(true, ten)
        assertEquals(3, tens)
        frame(false, ten)
        frame(false, ten)
        frame(true, ten)
        assertEquals(2, tens)
    }

    @Test fun unknownBoardOrAnimationCannotRearmOrCountBanner() {
        frame(true, board = false)
        frame(true, animation = true)
        assertEquals(4, tens)
        frame(true)
        repeat(2) { frame(false, board = false) }
        frame(true)
        repeat(2) { frame(false, animation = true) }
        frame(true)
        assertEquals(3, tens)
    }

    @Test fun invalidateAndObservationStopDoNotRearmPersistentBanner() {
        frame(true)
        repeat(4) {
            events.invalidate()
            frame(true)
        }
        assertEquals(3, tens)
    }

    @Test fun explicitResetStartsFreshBannerHistory() {
        frame(true)
        tracker.resetAll()
        events.reset()
        frame(card = ten)
        frame(true)
        assertEquals(3, tens)
    }

    @Test fun oldBannerAndLateTenDoNotConsumeFreshDeckAfterR3() {
        val five = List(5) { HandCardObservation(Rank.FIVE, Suit.CLUBS, 0x7fffL) }
        frame(hand = five)
        assertEquals(3, tracker.state.value.round)
        frame(true, hand = five)
        frame(true, hand = emptyList())
        frame(true, hand = emptyList())
        val four = five.take(4)
        frame(true, hand = four)
        frame(true, hand = four)
        assertEquals(1, tracker.state.value.round)
        assertEquals(4, tens)
        frame(true, ten, four)
        frame(false, ten, four)
        frame(false, ten, four)
        assertEquals(4, tens)
    }

    @Test fun newDealCannotReuseAnUnclaimedOrdinaryTenForANewBanner() {
        frame(hand = List(5) { held[1] })
        frame(card = ten)
        frame(hand = emptyList())
        frame(hand = emptyList())
        frame(hand = List(4) { held[1] })
        frame(hand = List(4) { held[1] })
        assertEquals(4, tens)
        frame(true)
        assertEquals(3, tens)
    }

    @Test fun confirmedEmptyPileRetiresUnresolvedTenIdentity() {
        frame(true)
        frame(false, empty = true)
        frame(false, empty = true)
        frame(false, ten)
        assertEquals(2, tens)
    }

    @Test fun staleSourceFramesCannotRearmOrCountAnEarlierAppearance() {
        frame(true)
        val stale = time - 350
        repeat(2) { events.frame(FrameReading(null, null, false, false), stale) }
        frame(true)
        assertEquals(3, tens)
    }

    @Test fun bannerAndUnknownArtworkBlockAutoClickWithoutBatchSubtracting() {
        repeat(2) { frame(hand = held, button = true) }
        frame(true, hand = held, button = true)
        assertFalse(events.autoClickReady(held))
        frame(null, hand = held, button = true)
        assertFalse(events.autoClickReady(held))
        repeat(2) { frame(false, ten, emptyList(), button = false) }
        assertEquals(3, tens)
        assertEquals(4, tracker.state.value.remaining.getValue(Rank.FIVE))
    }

    private fun bannerThenKnownHeldTen() {
        repeat(2) { frame(hand = held) }
        frame(true, hand = held)
        repeat(2) { frame(false, hand = held) }
    }

    @Test fun anOrdinaryPlayedHeldTenIsDistinctFromTheEarlierBannerTen() {
        bannerThenKnownHeldTen()
        assertEquals(3, tens)
        frame(false, ten, held.drop(1))
        frame(false, ten, held.drop(1))
        assertEquals(2, tens)
        repeat(3) { frame(false, ten, held.drop(1)) }
        assertEquals(2, tens)
        assertEquals(4, tracker.state.value.remaining.getValue(Rank.FIVE))
    }

    @Test fun centerArrivingBeforeFreshHandReadCanStillResolveTheDistinctPlay() {
        bannerThenKnownHeldTen()
        frame(false, ten, null)
        assertEquals(3, tens)
        repeat(2) { frame(false, ten, held.drop(1)) }
        assertEquals(2, tens)
    }

    @Test fun wholeHandDiscardAfterBannerCountsTheLaterHeldCopyAndRemainder() {
        bannerThenKnownHeldTen()
        repeat(2) { frame(false, hand = held, button = true) }
        frame(false, ten, emptyList(), button = false)
        frame(false, ten, emptyList(), button = false)
        assertEquals(2, tens)
        assertEquals(3, tracker.state.value.remaining.getValue(Rank.FIVE))
        assertEquals(49, tracker.state.value.totalLeft)
    }

    @Test fun oldTableTenRevealCannotSpendProofWhileTheHeldCopyIsStillPresent() {
        bannerThenKnownHeldTen()
        repeat(2) { frame(false, ten, held) }
        assertEquals(3, tens)
        repeat(2) { frame(false, ten, held.drop(1)) }
        assertEquals(2, tens)
    }

    @Test fun changedCornerBitsOnTheSameHeldRankAndSuitAreNotDeparture() {
        bannerThenKnownHeldTen()
        val changedCorner = listOf(held[0].copy(cornerBits = 0x7fff00000000L), held[1])
        repeat(3) { frame(false, ten, changedCorner) }
        assertEquals(3, tens)
    }

    @Test fun roiInvalidationRequiresNewHeldProofBeforeDepartureCanCount() {
        bannerThenKnownHeldTen()
        events.invalidate()
        repeat(2) { frame(false, ten, emptyList()) }
        assertEquals(3, tens)
    }

    @Test fun freshDeckHeldTenMustActuallyLeaveBeforeOldBannerTenBecomesANewPlay() {
        val five = List(5) { held[1] }
        frame(hand = five)
        frame(true, hand = five)
        repeat(2) { frame(true, hand = emptyList()) }
        val freshHand = held + listOf(held[1], held[1])
        repeat(3) { frame(false, hand = freshHand) }
        assertEquals(4, tens)
        repeat(2) { frame(false, ten, freshHand) }
        assertEquals(4, tens)
        repeat(2) { frame(false, ten, freshHand.drop(1)) }
        assertEquals(3, tens)
    }
}
