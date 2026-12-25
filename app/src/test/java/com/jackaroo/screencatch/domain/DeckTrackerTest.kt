package com.jackaroo.screencatch.domain

import com.jackaroo.screencatch.model.Rank
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DeckTrackerTest {
    private val tracker = DeckTrackerImpl()
    private val state get() = tracker.state.value
    private val copies = tracker.copiesPerRank
    private val full = Rank.entries.size * copies
    private val hand = setOf(Rank.TEN, Rank.JACK, Rank.FOUR)

    private fun assertFull() {
        assertEquals(Rank.entries.associateWith { copies }, state.remaining)
        assertEquals(full, state.totalLeft)
    }

    @Test
    fun startsWithAnEmptyHandAndFullDeckAtUnsyncedRoundOne() {
        assertEquals(1, state.round)
        assertFalse(state.isSynced)
        assertTrue(state.handRanks.isEmpty())
        assertFull()
    }

    @Test
    fun dotsAreSnapshotsAndNeverAffectRemaining() {
        val mutable = hand.toMutableSet()
        tracker.onHandObserved(mutable, 4)
        val dealt = state
        mutable.clear()
        assertEquals(hand, state.handRanks)
        tracker.onHandObserved(setOf(Rank.TEN))
        assertEquals(setOf(Rank.TEN), state.handRanks)
        tracker.onHandObserved(emptySet())
        assertEquals(hand, dealt.handRanks)
        assertTrue(state.handRanks.isEmpty())
        assertFull()
    }

    @Test
    fun everyConfirmedCenterCardCountsEvenWhenThatRankIsStillHeld() {
        tracker.onHandObserved(hand, 4)
        tracker.onCenterCardPlayed(Rank.TEN)
        assertEquals(copies - 1, state.remaining[Rank.TEN])
        assertEquals(full - 1, state.totalLeft)
        assertEquals(hand, state.handRanks)
        tracker.onCenterCardPlayed(Rank.TEN)
        assertEquals(copies - 2, state.remaining[Rank.TEN])
        tracker.onHandObserved(hand - Rank.TEN)
        assertEquals(full - 2, state.totalLeft)
        tracker.onCenterCardPlayed(Rank.TEN)
        assertEquals(copies - 3, state.remaining[Rank.TEN])
        assertEquals(full - 3, state.totalLeft)
        assertFalse(Rank.TEN in state.handRanks)
    }

    @Test
    fun aPlayAfterTheHandClearsCountsExactlyOnce() {
        tracker.onHandObserved(setOf(Rank.JACK))
        tracker.onHandObserved(emptySet())
        tracker.onCenterCardPlayed(Rank.JACK)
        tracker.onHandObserved(setOf(Rank.JACK), 4)
        assertEquals(copies - 1, state.remaining[Rank.JACK])
        assertEquals(full - 1, state.totalLeft)
    }

    @Test
    fun wholeHandDiscardCountsRepeatedRanksAndPreservesTheCurrentHandState() {
        tracker.onHandObserved(hand, 4)
        tracker.onCenterCardPlayed(Rank.TEN)
        val before = state

        tracker.onHandDiscarded(listOf(Rank.TEN, Rank.TEN, Rank.JACK))

        assertEquals(
            before.copy(
                remaining = before.remaining + mapOf(
                    Rank.TEN to copies - 3,
                    Rank.JACK to copies - 1,
                ),
                totalLeft = full - 4,
            ),
            state,
        )
        assertEquals(copies - 1, before.remaining[Rank.TEN])
        assertEquals(copies, before.remaining[Rank.JACK])
        tracker.onCenterCardPlayed(Rank.TEN)
        assertEquals(copies - 4, state.remaining[Rank.TEN])
        assertEquals(full - 5, state.totalLeft)
    }

    @Test
    fun wholeHandDiscardClampsEveryRankAndKeepsTheTotalAccurate() {
        tracker.onCenterCardPlayed(Rank.JACK)
        for (rank in Rank.entries) {
            tracker.onHandDiscarded(List(copies + 1) { rank })
            assertEquals(0, state.remaining[rank])
            assertTrue(state.remaining.values.all { it in 0..copies })
            assertEquals(state.remaining.values.sum(), state.totalLeft)
        }
        assertEquals(0, state.totalLeft)
    }

    @Test
    fun emptyWholeHandDiscardKeepsTheSameSnapshot() {
        tracker.setRound(2)
        tracker.onHandObserved(hand)
        tracker.onCenterCardPlayed(Rank.JACK)
        val before = state

        tracker.onHandDiscarded(emptyList())

        assertSame(before, state)
    }

    @Test
    fun wholeHandDiscardPreservesManualRoundAndFirstDealBookkeeping() {
        for (round in 1..3) {
            tracker.resetAll()
            tracker.setRound(round)
            tracker.onHandObserved(hand)
            val before = state

            tracker.onHandDiscarded(listOf(Rank.JACK))

            val discarded = before.copy(
                remaining = before.remaining + (Rank.JACK to copies - 1),
                totalLeft = full - 1,
            )
            assertEquals(discarded, state)
            tracker.onHandObserved(hand, 4)
            assertEquals(discarded, state)
        }
    }

    @Test
    fun wholeHandDiscardLeavesTheNextDealAfterFiveFresh() {
        tracker.onHandObserved(hand, 5)
        tracker.onCenterCardPlayed(Rank.TEN)
        tracker.onHandDiscarded(listOf(Rank.TEN, Rank.TEN, Rank.JACK))
        assertEquals(3, state.round)
        assertTrue(state.isSynced)
        assertEquals(hand, state.handRanks)
        assertEquals(full - 4, state.totalLeft)
        tracker.onHandObserved(emptySet())
        assertEquals(full - 4, state.totalLeft)

        tracker.onHandObserved(hand, 4)

        assertEquals(1, state.round)
        assertTrue(state.isSynced)
        assertEquals(hand, state.handRanks)
        assertFull()
        tracker.onCenterCardPlayed(Rank.TEN)
        assertEquals(copies - 1, state.remaining[Rank.TEN])
        assertEquals(full - 1, state.totalLeft)
    }

    @Test
    fun cycleRestoresOnTheDealAfterFiveAndRetainsNewDots() {
        tracker.onHandObserved(hand, 4)
        assertEquals(1, state.round)
        assertFalse(state.isSynced)
        tracker.onCenterCardPlayed(Rank.TEN)
        tracker.onHandObserved(hand, 4)
        assertEquals(2, state.round)
        assertTrue(state.isSynced)
        tracker.onCenterCardPlayed(Rank.JACK)
        tracker.onHandObserved(emptySet(), 5)
        assertEquals(3, state.round)
        assertTrue(state.isSynced)
        assertEquals(full - 2, state.totalLeft)
        tracker.onCenterCardPlayed(Rank.FOUR)
        tracker.onHandObserved(emptySet())
        assertEquals(3, state.round)
        assertEquals(full - 3, state.totalLeft)

        tracker.onHandObserved(hand, 4)
        assertEquals(1, state.round)
        assertTrue(state.isSynced)
        assertEquals(hand, state.handRanks)
        assertFull()
        tracker.onHandObserved(hand, 4)
        assertEquals(2, state.round)
        assertTrue(state.isSynced)
    }

    @Test
    fun openingOnRoundTwoOrThreePreservesTheCurrentDeckThroughFive() {
        for (startWithFour in listOf(false, true)) {
            tracker.resetAll()
            tracker.onCenterCardPlayed(Rank.FIVE)
            if (startWithFour) tracker.onHandObserved(hand, 4)
            tracker.onHandObserved(hand, 5)
            assertEquals(3, state.round)
            assertTrue(state.isSynced)
            assertEquals(full - 1, state.totalLeft)
            tracker.onHandObserved(hand, 4)
            assertEquals(1, state.round)
            assertTrue(state.isSynced)
            assertFull()
        }
    }

    @Test
    fun anotherConfirmedFiveRestoresTheDeckAndNamesRoundThree() {
        tracker.onHandObserved(hand, 5)
        tracker.onCenterCardPlayed(Rank.SIX)
        tracker.onHandObserved(emptySet(), 5)
        assertEquals(3, state.round)
        assertTrue(state.isSynced)
        assertFull()
        tracker.onCenterCardPlayed(Rank.SIX)
        tracker.onHandObserved(hand, 4)
        assertEquals(1, state.round)
        assertFull()
    }

    @Test
    fun shortOrInvalidSizesNeverChangeRoundsOrRestoreTheDeck() {
        tracker.onHandObserved(hand, 5)
        tracker.onCenterCardPlayed(Rank.JACK)
        for (size in listOf(null, 0, 1, 2, 3, 6)) {
            tracker.onHandObserved(setOf(Rank.KING), size)
            assertEquals(3, state.round)
            assertEquals(full - 1, state.totalLeft)
            assertEquals(setOf(Rank.KING), state.handRanks)
        }
    }

    @Test
    fun manualRoundNamesTheCurrentHandWithoutRestoringOrChangingDots() {
        tracker.onCenterCardPlayed(Rank.JACK)
        tracker.onHandObserved(hand)
        val before = state
        tracker.setRound(0)
        tracker.setRound(4)
        assertEquals(before, state)
        tracker.setRound(1)
        assertEquals(before.copy(isSynced = true), state)
        tracker.onHandObserved(hand, 4)
        assertEquals(1, state.round)
        tracker.onHandObserved(hand, 4)
        assertEquals(2, state.round)
        tracker.setRound(2)
        tracker.onHandObserved(hand, 4)
        tracker.onHandObserved(emptySet(), 4)
        assertEquals(2, state.round)
        assertTrue(state.handRanks.isEmpty())
        tracker.setRound(3)
        tracker.onHandObserved(hand, 4)
        assertEquals(3, state.round)
        assertEquals(full - 1, state.totalLeft)
        tracker.onHandObserved(hand, 5)
        assertEquals(full - 1, state.totalLeft)
        tracker.onHandObserved(hand, 4)
        assertEquals(1, state.round)
        assertFull()
    }

    @Test
    fun resetClearsDotsSyncAndPendingCycle() {
        tracker.onHandObserved(hand, 5)
        tracker.onCenterCardPlayed(Rank.ACE)
        tracker.resetAll()
        assertTrue(state.handRanks.isEmpty())
        assertEquals(1, state.round)
        assertFalse(state.isSynced)
        assertFull()
        tracker.onCenterCardPlayed(Rank.JACK)
        tracker.onHandObserved(hand, 4)
        assertEquals(1, state.round)
        assertFalse(state.isSynced)
        assertEquals(full - 1, state.totalLeft)
    }

    @Test
    fun manualAndCenterCountsClampAndKeepTheTotalAccurate() {
        tracker.onHandObserved(hand)
        tracker.adjustCard(Rank.JACK, Int.MAX_VALUE)
        assertFull()
        tracker.adjustCard(Rank.JACK, Int.MIN_VALUE)
        assertEquals(0, state.remaining[Rank.JACK])
        assertEquals(full - copies, state.totalLeft)
        tracker.adjustCard(Rank.JACK, 1)
        assertEquals(1, state.remaining[Rank.JACK])
        for (rank in Rank.entries) {
            repeat(copies + 1) { tracker.onCenterCardPlayed(rank) }
            assertEquals(0, state.remaining[rank])
            assertEquals(state.remaining.values.sum(), state.totalLeft)
        }
        assertEquals(0, state.totalLeft)
        assertEquals(hand, state.handRanks)
    }
}
