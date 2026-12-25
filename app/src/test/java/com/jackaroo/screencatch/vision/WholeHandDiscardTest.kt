package com.jackaroo.screencatch.vision

import com.jackaroo.screencatch.domain.DeckTrackerImpl
import com.jackaroo.screencatch.model.CenterCard
import com.jackaroo.screencatch.model.FrameReading
import com.jackaroo.screencatch.model.HandCardObservation
import com.jackaroo.screencatch.model.IDeckTracker
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.Suit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WholeHandDiscardTest {
    private class RecordingTracker(val deck: DeckTrackerImpl = DeckTrackerImpl()) : IDeckTracker by deck {
        val discards = mutableListOf<List<Rank>>()
        val calls = mutableListOf<String>()
        override fun onHandDiscarded(cards: List<Rank>) {
            discards.add(cards)
            calls.add("discard")
            deck.onHandDiscarded(cards)
        }
        override fun onCenterCardPlayed(card: Rank) {
            calls.add("center")
            deck.onCenterCardPlayed(card)
        }
        override fun onHandObserved(handRanks: Set<Rank>, dealSize: Int?) {
            calls.add("hand")
            deck.onHandObserved(handRanks, dealSize)
        }
    }

    private val tracker = RecordingTracker()
    private val events = FrameEvents(tracker)
    private val state get() = tracker.state.value
    private var time = 0L
    private val held = listOf(
        HandCardObservation(Rank.EIGHT, Suit.SPADES, 0x0f3f0f3fL),
        HandCardObservation(Rank.SEVEN, Suit.DIAMONDS, 0x77777777L),
    )

    private fun top(card: HandCardObservation) = CenterCard(
        card.rank!!, card.suit, corroborated = true, faceBits = card.cornerBits,
        cornerBits = card.cornerBits,
    )

    private fun observe(
        row: List<HandCardObservation>?, button: Boolean?, card: CenterCard? = null,
        board: Boolean = true, animation: Boolean = false, ranksRead: Boolean = true,
        advance: Long = 350,
        emptyPile: Boolean = false,
    ) {
        time += advance
        events.frame(FrameReading(row, card?.copy(capturedAtMs = time), button), time,
            ranksRead = ranksRead, boardVisible = board, dealAnimation = animation, emptyPile = emptyPile)
    }

    private fun arm(cards: List<HandCardObservation> = held, center: CenterCard? = null) =
        repeat(2) { observe(cards, true, center) }

    private fun empty(card: CenterCard?) = repeat(2) { observe(emptyList(), false, card) }

    @Test fun aButtonAndHeldCardsNeverReduceRemaining() {
        arm()
        repeat(8) { observe(held, true) }
        assertEquals(52, state.totalLeft)
        assertEquals(held.map { it.rank }.toSet(), state.handRanks)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun buttonAbsenceAndTwoEmptyRowsCommitOnlyTheUncountedRemainderOnce() {
        arm()
        observe(emptyList(), false, top(held[0]))
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
        observe(emptyList(), false, top(held[0]))
        assertEquals(listOf(listOf(Rank.SEVEN)), tracker.discards)
        assertEquals(50, state.totalLeft)
        repeat(5) { observe(emptyList(), false, top(held[0])) }
        assertEquals(50, state.totalLeft)
        assertEquals(1, tracker.discards.size)
        assertEquals(listOf("hand", "center", "hand", "discard"), tracker.calls)
    }

    @Test fun anOldCenterOfAHeldRankCannotCreditAHeldCopy() {
        val old = top(held[0]).copy(suit = Suit.HEARTS)
        arm(center = old)
        empty(old)
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
        empty(top(held[1]))
        assertEquals(49, state.totalLeft)
        assertEquals(listOf(listOf(Rank.EIGHT)), tracker.discards)
    }

    @Test fun evenAnIdenticalPreArmPhysicalTopIsNotAResultingTop() {
        arm(center = top(held[0]))
        empty(top(held[0]))
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun aPreArmCenterThatCouldBeHeldDisablesTheWholeHandRemainder() {
        for (old in listOf(top(held[0]), top(held[0]).copy(suit = null), top(held[0]).copy(cornerBits = 0))) {
            events.reset()
            tracker.deck.resetAll()
            arm(center = old)
            empty(top(held[1]))
            assertEquals(50, state.totalLeft)
            assertTrue(tracker.discards.isEmpty())
        }
    }

    @Test fun aManualEarlyTopIsCreditedButUnresolvedEarlierCopiesStillBlock() {
        for (early in listOf(top(held[0]), top(held[0]).copy(suit = null), top(held[0]).copy(cornerBits = 0))) {
            events.reset()
            tracker.deck.resetAll()
            tracker.discards.clear()
            arm()
            observe(held, true, early)
            // Keep the original hand and require every accepted copy to resolve.
            repeat(3) { observe(held, true, early) }
            empty(top(held[1]))
            assertEquals(50, state.totalLeft)
            if (early.suit != null && early.cornerBits != 0L) {
                assertEquals(listOf(emptyList<Rank>()), tracker.discards)
            } else assertTrue(tracker.discards.isEmpty())
        }
    }

    @Test fun repeatedRanksKeepDifferentSuitsAndEachPhysicalSlot() {
        val copies = listOf(held[0], held[0].copy(suit = Suit.HEARTS), held[1])
        arm(copies)
        empty(top(copies[1]))
        assertEquals(listOf(listOf(Rank.EIGHT, Rank.SEVEN)), tracker.discards)
        assertEquals(2, state.remaining[Rank.EIGHT])
        assertEquals(49, state.totalLeft)
        // This later distinguishable play remains on the ordinary path.
        repeat(2) { observe(emptyList(), false, top(copies[0])) }
        assertEquals(1, state.remaining[Rank.EIGHT])
        assertEquals(48, state.totalLeft)
    }

    @Test fun aCenterCountedDuringTheDropIsExcludedAtCommit() {
        arm()
        observe(held.takeLast(1), false, top(held[0]))
        assertEquals(51, state.totalLeft)
        empty(top(held[0]))
        assertEquals(50, state.totalLeft)
        assertEquals(listOf(listOf(Rank.SEVEN)), tracker.discards)
    }

    @Test fun severalAcceptedCentersEachCreditOneDifferentPhysicalCopy() {
        val cards = held + listOf(
            HandCardObservation(Rank.THREE, Suit.CLUBS, 0x3333ffffL),
            HandCardObservation(Rank.FOUR, Suit.SPADES, 0x5555ffffL),
        )
        arm(cards)
        observe(cards.drop(1), false, top(cards[0]))
        observe(null, false, top(cards[1]))
        empty(top(cards[2]))
        assertEquals(listOf(listOf(Rank.FOUR)), tracker.discards)
        assertEquals(48, state.totalLeft)
        assertEquals(3, tracker.calls.count { it == "center" })
    }

    @Test fun aSecondAcceptedEventForOnePhysicalCopyCancelsTheAmbiguousDiscard() {
        val cards = held + HandCardObservation(Rank.THREE, Suit.CLUBS, 0x3333ffffL)
        arm(cards)
        observe(cards.drop(1), false, top(cards[0]))
        observe(cards.drop(1), false, top(cards[1]))
        observe(emptyList(), false, top(cards[0]).copy(x = .3f))
        observe(emptyList(), false, top(cards[0]).copy(x = .3f))
        assertTrue(tracker.discards.isEmpty())
        assertEquals(49, state.totalLeft)
    }

    @Test fun anUnidentifiableIntermediateCenterCancelsBeforeAnAssociatedFinalTop() {
        for (unknown in listOf(top(held[0]).copy(suit = null), top(held[0]).copy(cornerBits = 0))) {
            events.reset()
            tracker.deck.resetAll()
            arm()
            observe(held.takeLast(1), false, unknown)
            empty(top(held[1]))
            assertEquals(50, state.totalLeft)
            assertTrue(tracker.discards.isEmpty())
        }
    }

    @Test fun anAssociatedTopMayArriveAfterEmptyConfirmation() {
        arm()
        empty(null)
        assertEquals(52, state.totalLeft)
        observe(emptyList(), false, top(held[0]))
        assertEquals(50, state.totalLeft)
        assertEquals(1, tracker.discards.size)
    }

    @Test fun aSingleCardUsesOnlyTheOrdinaryCenterPath() {
        arm(held.take(1))
        empty(top(held[0]))
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun incompleteHandRankSuitOrCornerEvidenceFallsBackToCenterOnly() {
        val incomplete = listOf(
            held.toMutableList().also { it[1] = it[1].copy(rank = null) },
            held.toMutableList().also { it[1] = it[1].copy(suit = null) },
            held.toMutableList().also { it[1] = it[1].copy(cornerBits = 0) },
        )
        for (cards in incomplete) {
            events.reset()
            tracker.deck.resetAll()
            arm(cards)
            empty(top(held[0]))
            assertEquals(51, state.totalLeft)
            assertTrue(tracker.discards.isEmpty())
        }
    }

    @Test fun unknownControlsCannotEstablishButtonDisappearance() {
        arm()
        repeat(2) { observe(emptyList(), null, top(held[0])) }
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
        empty(top(held[0]))
        assertEquals(50, state.totalLeft)
        assertEquals(listOf(listOf(Rank.SEVEN)), tracker.discards)
    }

    @Test fun mismatchedTopSuitCornerOrMissingEvidenceFallsBackToCenterOnly() {
        for (card in listOf(
            top(held[0]).copy(suit = Suit.HEARTS),
            top(held[0]).copy(suit = null),
            top(held[0]).copy(cornerBits = 0),
            top(held[0]).copy(cornerBits = 0xf0c0f0c0L),
        )) {
            events.reset()
            tracker.deck.resetAll()
            arm()
            empty(card)
            assertEquals(51, state.totalLeft)
            assertTrue(tracker.discards.isEmpty())
        }
    }

    @Test fun aLatestUnassociatedCenterCannotCommitAPreviousAssociatedTop() {
        arm()
        observe(emptyList(), false, top(held[0]))
        observe(emptyList(), false, top(held[1]).copy(suit = Suit.CLUBS))
        assertEquals(50, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun aReturningHandAfterEmptyConfirmationCancelsADelayedTop() {
        arm()
        empty(null)
        observe(held.take(1), false)
        empty(top(held[0]))
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun aDealAnimationCancelsBeforeADeferredTopCanArrive() {
        arm()
        empty(null)
        observe(null, null, animation = true)
        empty(top(held[0]))
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun aReliableFullFiveStillEstablishesR3InDealContextWithoutArmingADiscard() {
        val five = held + List(3) { i -> HandCardObservation(Rank.entries[i], Suit.CLUBS, 0x3333ffffL) }
        repeat(2) { observe(five, true, animation = true) }
        assertEquals(3, state.round)
        assertEquals(five.map { it.rank }.toSet(), state.handRanks)
        assertEquals(52, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun shortFacesDuringADealAnimationCannotEstablishAnActiveHand() {
        repeat(2) { observe(held, null, animation = true) }
        assertEquals(1, state.round)
        assertTrue(state.handRanks.isEmpty())
        assertTrue(tracker.calls.isEmpty())
    }

    @Test fun reliableEmptyRowsInCenterBackContextStillOpenTheNextDealBoundary() {
        val five = held + List(3) { i -> HandCardObservation(Rank.entries[i], Suit.CLUBS, 0x3333ffffL) }
        observe(five, false)
        assertEquals(3, state.round)
        repeat(2) { observe(emptyList(), null, animation = true) }
        assertTrue(state.handRanks.isEmpty())
        tracker.deck.onCenterCardPlayed(Rank.KING)
        repeat(2) { observe(five.take(4), null, animation = true) }
        assertEquals(1, state.round)
        assertEquals(52, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun unknownBoardAndInvalidationAndResetCancelTentativeDiscards() {
        for (cancel in listOf<() -> Unit>(
            { observe(null, null, board = false) },
            { events.invalidate() },
            { events.reset() },
        )) {
            events.reset()
            tracker.deck.resetAll()
            arm()
            cancel()
            empty(top(held[0]))
            assertEquals(51, state.totalLeft)
            assertTrue(tracker.discards.isEmpty())
        }
    }

    @Test fun aTransitionExpiresWithoutKeepingAFutureRankCredit() {
        arm()
        empty(null)
        observe(emptyList(), false, top(held[0]), advance = 3100)
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun aShortGhostRowAfterConfirmedEmptyCannotArm() {
        arm()
        empty(null)
        arm()
        empty(top(held[0]))
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun aStaleSnapshotCannotChangeTheHandOrBeginADiscard() {
        arm()
        events.frame(FrameReading(emptyList(), top(held[0]), false), time - 1)
        assertEquals(52, state.totalLeft)
        assertEquals(held.map { it.rank }.toSet(), state.handRanks)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun theNextDealAfterR3RefillsBeforeAnyNewCenterAndKeepsTheLingeringTopCounted() {
        val five = held + listOf(
            HandCardObservation(Rank.THREE, Suit.CLUBS, 0x3333ffffL),
            HandCardObservation(Rank.FOUR, Suit.SPADES, 0x5555ffffL),
            HandCardObservation(Rank.FIVE, Suit.HEARTS, 0x3c3cffffL),
        )
        arm(five)
        assertEquals(3, state.round)
        empty(top(five[0]))
        assertEquals(47, state.totalLeft)
        repeat(2) { observe(five.take(4), false, top(five[0])) }
        assertEquals(1, state.round)
        assertEquals(52, state.totalLeft)
        val next = top(five[0]).copy(suit = Suit.HEARTS)
        repeat(2) { observe(five.take(4), false, next) }
        assertEquals(51, state.totalLeft)
        assertEquals(1, tracker.discards.size)
    }

    @Test fun anUncommittedR3RemainderNeverConsumesTheRefilledDeck() {
        val five = held + List(3) { i -> HandCardObservation(Rank.entries[i], Suit.CLUBS, 0x3333ffffL) }
        arm(five)
        empty(null)
        repeat(2) { observe(five.take(4), false) }
        empty(top(held[0]))
        assertEquals(1, state.round)
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun minorCornerSamplingJitterStillAssociatesTheSameKnownRankAndSuit() {
        arm()
        empty(top(held[0]).copy(cornerBits = held[0].cornerBits xor 3L))
        assertEquals(50, state.totalLeft)
        assertEquals(1, tracker.discards.size)
    }

    @Test fun aRequestedDiscardKeepsItsHandThroughButtonFadeAndUnreadableRows() {
        arm()
        assertTrue(events.onAutoClickRequested(time))
        assertTrue(events.needsDiscardHandRead)
        observe(null, true, top(held[0]))
        observe(held.takeLast(1), true, top(held[0]))
        observe(null, null, top(held[0]))
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
        empty(top(held[0]))
        assertEquals(50, state.totalLeft)
        assertEquals(listOf(listOf(Rank.SEVEN)), tracker.discards)
        assertFalse(events.needsDiscardHandRead)
        repeat(3) { observe(emptyList(), false, top(held[0])) }
        assertEquals(50, state.totalLeft)
    }

    @Test fun acceptedCopiesBeforeButtonAbsenceKeepTheRequestSequenceFloor() {
        val cards = held + HandCardObservation(Rank.THREE, Suit.CLUBS, 0x3333ffffL)
        arm(cards)
        assertTrue(events.onAutoClickRequested(time))
        observe(null, true, top(cards[0]))
        observe(cards.takeLast(1), null, top(cards[1]))
        empty(top(cards[1]))
        assertEquals(49, state.totalLeft)
        assertEquals(listOf(listOf(Rank.THREE)), tracker.discards)
        assertEquals(2, tracker.calls.count { it == "center" })
    }

    @Test fun aRequestedButtonCanFlickerDuringItsConfirmedDisappearance() {
        arm()
        assertTrue(events.onAutoClickRequested(time))
        observe(held.takeLast(1), false, top(held[0]))
        observe(null, true, top(held[0]))
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
        empty(top(held[0]))
        assertEquals(50, state.totalLeft)
        assertEquals(listOf(listOf(Rank.SEVEN)), tracker.discards)
    }

    @Test fun requestAloneAndAPersistentButtonCannotSubtractTheHand() {
        arm()
        assertTrue(events.onAutoClickRequested(time))
        assertFalse(events.onAutoClickRequested(time))
        repeat(5) { observe(held, true) }
        assertEquals(52, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
        observe(held, true, advance = 3100)
        assertFalse(events.needsDiscardHandRead)
        empty(top(held[0]))
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun aTopAndEmptyRowsBeforeButtonAbsenceCannotCommitARequestedDiscard() {
        arm()
        assertTrue(events.onAutoClickRequested(time))
        repeat(2) { observe(emptyList(), true, top(held[0])) }
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
        observe(emptyList(), false, top(held[0]))
        assertEquals(50, state.totalLeft)
        assertEquals(1, tracker.discards.size)
    }

    @Test fun anOldCenterInTheReadinessFrameCannotBecomeRequestCredit() {
        val old = top(held[0]).copy(suit = Suit.HEARTS)
        arm(center = old)
        assertTrue(events.onAutoClickRequested(time))
        empty(old)
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
        observe(emptyList(), false, top(held[1]))
        assertEquals(49, state.totalLeft)
        assertEquals(listOf(listOf(Rank.EIGHT)), tracker.discards)
    }

    @Test fun staleOrSingleCardRequestsCannotPinAHand() {
        arm()
        assertFalse(events.onAutoClickRequested(time - 1))
        assertEquals(52, state.totalLeft)
        assertTrue(events.onAutoClickRequested(time))
        empty(top(held[0]))
        assertEquals(50, state.totalLeft)
        events.reset()
        tracker.deck.resetAll()
        tracker.discards.clear()
        arm(held.take(1))
        assertFalse(events.onAutoClickRequested(time))
        empty(top(held[0]))
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun aChangedRankOrSuitAfterTheRequestCancelsItsFrozenHand() {
        for (replacement in listOf(
            held[0].copy(rank = Rank.KING), held[0].copy(suit = Suit.HEARTS),
        )) {
            events.reset()
            tracker.deck.resetAll()
            arm()
            assertTrue(events.onAutoClickRequested(time))
            observe(listOf(replacement, held[1]), true)
            empty(top(held[0]))
            assertEquals(51, state.totalLeft)
            assertTrue(tracker.discards.isEmpty())
        }
    }

    @Test fun handCornerDistortionDuringTheRequestedFadeDoesNotReplaceTheSavedEvidence() {
        arm()
        assertTrue(events.onAutoClickRequested(time))
        observe(held.map { it.copy(cornerBits = it.cornerBits.inv()) }, true)
        empty(top(held[0]))
        assertEquals(50, state.totalLeft)
        assertEquals(listOf(listOf(Rank.SEVEN)), tracker.discards)
    }

    @Test fun partialSlotsCanMatchWithoutStealingOrReusingAKnownHeldCopy() {
        val three = held.map { it.copy(suit = Suit.SPADES) }.let {
            listOf(it[0], it[0].copy(suit = Suit.HEARTS), it[1])
        }
        val cases = listOf(
            Triple(held, listOf(HandCardObservation(null, null), held[0]), true),
            Triple(held, listOf(held[0], held[0]), false),
            Triple(three, listOf(
                three[0].copy(suit = null, cornerBits = 0),
                HandCardObservation(null, Suit.SPADES),
                three[2].copy(suit = null, cornerBits = 0),
            ), true),
        )
        for ((cards, partial, valid) in cases) {
            events.reset()
            tracker.deck.resetAll()
            tracker.discards.clear()
            arm(cards)
            assertTrue(events.onAutoClickRequested(time))
            observe(partial, true)
            empty(top(cards[0]))
            assertEquals(if (valid) 52 - cards.size else 51, state.totalLeft)
            assertEquals(if (valid) 1 else 0, tracker.discards.size)
        }
    }

    @Test fun theSameAcceptedLandingTopCanLaterRevealItsMissingSuitOrCorner() {
        for (landing in listOf(
            top(held[0]).copy(suit = null), top(held[0]).copy(cornerBits = 0),
            top(held[0]).copy(cornerBits = held[0].cornerBits.inv()),
        )) {
            events.reset()
            tracker.deck.resetAll()
            tracker.discards.clear()
            arm()
            observe(emptyList(), false, landing)
            assertEquals(51, state.totalLeft)
            assertTrue(tracker.discards.isEmpty())
            observe(emptyList(), false, top(held[0]))
            assertEquals(50, state.totalLeft)
            assertEquals(listOf(listOf(Rank.SEVEN)), tracker.discards.takeLast(1))
        }
    }

    @Test fun aMissingLandingSuitCanResolveAfterTheRequestedEarlyTopAndEmptyConfirmation() {
        arm()
        assertTrue(events.onAutoClickRequested(time))
        val landing = top(held[0]).copy(suit = null, cornerBits = 0)
        observe(null, true, landing)
        empty(landing)
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
        observe(emptyList(), false, top(held[0]))
        assertEquals(50, state.totalLeft)
        assertEquals(listOf(listOf(Rank.SEVEN)), tracker.discards)
        assertEquals(1, tracker.calls.count { it == "center" })
    }

    @Test fun anUnresolvedEarlierCountedCopyBlocksEvenAStrictlyAssociatedFinalTop() {
        arm()
        assertTrue(events.onAutoClickRequested(time))
        observe(null, true, top(held[0]).copy(suit = null))
        empty(top(held[1]))
        assertEquals(50, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
        repeat(2) { observe(emptyList(), false, top(held[0])) }
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun provenUnrelatedCenterEvidenceCancelsARequestedDiscard() {
        for (unrelated in listOf(
            top(held[0]).copy(rank = Rank.KING), top(held[0]).copy(suit = Suit.HEARTS),
        )) {
            events.reset()
            tracker.deck.resetAll()
            arm()
            assertTrue(events.onAutoClickRequested(time))
            observe(null, true, unrelated)
            empty(top(held[1]))
            assertTrue(tracker.discards.isEmpty())
        }
    }

    @Test fun aReturningShortHandAfterPretransitionEmptyCancelsTheRequestedDiscard() {
        arm()
        assertTrue(events.onAutoClickRequested(time))
        repeat(2) { observe(emptyList(), true) }
        observe(held.take(1), true)
        empty(top(held[0]))
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun requestEvidenceCannotSurviveInvalidationResetOrDealAnimation() {
        for (cancel in listOf<() -> Unit>(
            { events.invalidate() }, { events.reset() }, { observe(null, null, animation = true) },
        )) {
            events.reset()
            tracker.deck.resetAll()
            arm()
            assertTrue(events.onAutoClickRequested(time))
            cancel()
            assertFalse(events.needsDiscardHandRead)
            empty(top(held[0]))
            assertEquals(51, state.totalLeft)
            assertTrue(tracker.discards.isEmpty())
        }
    }

    @Test fun anAssociatedTopBeforeEmptyConfirmationSurvivesUnknownCenterOcr() {
        for (auto in listOf(false, true)) {
            events.reset()
            tracker.deck.resetAll()
            tracker.discards.clear()
            arm()
            if (auto) assertTrue(events.onAutoClickRequested(time))
            observe(held.drop(1), false, top(held[0]))
            empty(null)
            assertEquals(50, state.totalLeft)
            assertEquals(listOf(listOf(Rank.SEVEN)), tracker.discards)
            repeat(3) { observe(emptyList(), false) }
            assertEquals(50, state.totalLeft)
            observe(emptyList(), false, top(held[1]).copy(suit = Suit.CLUBS))
            assertEquals(49, state.totalLeft)
            assertEquals(2, state.remaining[Rank.SEVEN])
        }
    }

    @Test fun observedWeakOrIncompatibleFacesBlockHistoricalProofUntilAValidReveal() {
        for (auto in listOf(false, true)) for (replacement in listOf(
            top(held[0]).copy(rank = Rank.KING, corroborated = false, faceBits = 0x5555L),
            top(held[0]).copy(suit = Suit.HEARTS, corroborated = false),
            top(held[0]).copy(cornerBits = 0x777777770000L),
        )) {
            events.reset()
            tracker.deck.resetAll()
            tracker.discards.clear()
            arm()
            if (auto) assertTrue(events.onAutoClickRequested(time))
            observe(held.drop(1), false, top(held[0]))
            observe(emptyList(), false, replacement)
            observe(emptyList(), false)
            assertEquals(51, state.totalLeft)
            assertTrue(tracker.discards.isEmpty())
            observe(emptyList(), false, top(held[0]))
            assertEquals(50, state.totalLeft)
            assertEquals(1, tracker.discards.size)
        }
    }

    @Test fun aReliableEmptyPileClearsHistoricalAssociationBeforeUnknownCenterFrames() {
        for (auto in listOf(false, true)) {
            events.reset()
            tracker.deck.resetAll()
            tracker.discards.clear()
            arm()
            if (auto) assertTrue(events.onAutoClickRequested(time))
            observe(held.drop(1), false, top(held[0]))
            observe(emptyList(), false, emptyPile = true)
            observe(emptyList(), false)
            assertEquals(51, state.totalLeft)
            assertTrue(tracker.discards.isEmpty())
        }
    }

    @Test fun aNewUnassociatedAcceptedTopPreventsHistoricalCommitOnLaterUnknownFrames() {
        arm()
        observe(held.drop(1), false, top(held[0]))
        observe(emptyList(), false, top(held[0]).copy(rank = Rank.KING, suit = Suit.HEARTS))
        observe(emptyList(), false)
        assertEquals(50, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun aManualFadeAfterALongStablePromptKeepsTheOriginalHandUntilFinalAbsence() {
        arm()
        assertTrue(events.needsDiscardHandRead)
        repeat(12) { observe(held, true) }
        observe(null, true)
        observe(held.takeLast(1), true, top(held[0]))
        observe(emptyList(), true)
        observe(emptyList(), true)
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
        observe(emptyList(), false)
        assertEquals(50, state.totalLeft)
        assertEquals(listOf(listOf(Rank.SEVEN)), tracker.discards)
        assertFalse(events.needsDiscardHandRead)
    }

    @Test fun aManualPartialFadeStillExpiresWithoutSubtractingTheRetainedHand() {
        arm()
        observe(null, true)
        observe(null, true, advance = 3101)
        assertFalse(events.needsDiscardHandRead)
        empty(top(held[0]))
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun aHeldCenterFirstAcceptedOnTheArmingFrameCannotBecomeManualCredit() {
        observe(held, true)
        observe(held, true, top(held[0]))
        empty(top(held[0]))
        assertEquals(51, state.totalLeft)
        assertTrue(tracker.discards.isEmpty())
    }

    @Test fun unrelatedPlaysDuringAStableManualPromptStayBeforeTheDiscardFloor() {
        arm()
        observe(held, true, top(held[0]).copy(rank = Rank.KING, suit = Suit.HEARTS))
        assertTrue(events.autoClickReady(held))
        repeat(10) { observe(held, true) }
        observe(null, true)
        empty(top(held[0]))
        assertEquals(49, state.totalLeft)
        assertEquals(listOf(listOf(Rank.SEVEN)), tracker.discards)
    }

    @Test fun aNewDealWhileEitherButtonFadesCannotConsumeTheRefilledDeck() {
        val five = held + listOf(
            HandCardObservation(Rank.THREE, Suit.CLUBS, 0x3333ffffL),
            HandCardObservation(Rank.FOUR, Suit.SPADES, 0x5555ffffL),
            HandCardObservation(Rank.FIVE, Suit.HEARTS, 0x3c3cffffL),
        )
        for (auto in listOf(false, true)) {
            events.reset()
            tracker.deck.resetAll()
            tracker.discards.clear()
            arm(five)
            if (auto) assertTrue(events.onAutoClickRequested(time))
            repeat(2) { observe(emptyList(), true) }
            repeat(2) { observe(five.take(4), true) }
            assertEquals(1, state.round)
            assertEquals(52, state.totalLeft)
            empty(top(five[0]))
            assertEquals(51, state.totalLeft)
            assertTrue(tracker.discards.isEmpty())
        }
    }
}
