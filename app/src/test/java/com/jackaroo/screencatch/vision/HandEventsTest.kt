package com.jackaroo.screencatch.vision

import com.jackaroo.screencatch.domain.DeckTrackerImpl
import com.jackaroo.screencatch.model.Rank
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandEventsTest {
    private val tracker = DeckTrackerImpl()
    private val events = HandEvents(tracker)
    private val state get() = tracker.state.value
    private val full = state.totalLeft
    private val four = listOf(Rank.TEN, Rank.TEN, Rank.JACK, Rank.FOUR)
    private val five = listOf(Rank.FIVE, Rank.TEN, Rank.KING, Rank.EIGHT, Rank.ACE)

    private fun show(row: List<Rank?>) = repeat(2) { assertFalse(events.hand(row)) }

    @Test
    fun firstFourNeedsTwoReliableCountsButDotsCanAppearImmediately() {
        events.hand(four)
        assertEquals(four.toSet(), state.handRanks)
        tracker.setRound(1)
        events.hand(four)
        assertEquals(1, state.round)
        assertEquals(full, state.totalLeft)
        events.hand(emptyList())
        assertTrue(events.hand(emptyList()))
        events.hand(four)
        assertEquals(1, state.round)
        events.hand(four)
        assertEquals(2, state.round)
    }

    @Test
    fun initialFiveImmediatelyNamesRoundThreeEvenWithUnreadableCorners() {
        tracker.onCenterCardPlayed(Rank.TWO)
        assertFalse(events.hand(List(5) { null }))
        assertEquals(3, state.round)
        assertTrue(state.isSynced)
        assertTrue(state.handRanks.isEmpty())
        events.hand(five)
        assertEquals(five.toSet(), state.handRanks)
        show(five.reversed())
        assertEquals(full - 1, state.totalLeft)
    }

    @Test
    fun activeFourCannotBecomeRoundThreeFromANoisyFifthSlot() {
        show(four)
        tracker.onCenterCardPlayed(Rank.ACE)
        show(four + Rank.ACE)
        show(four)
        assertEquals(1, state.round)
        assertFalse(state.isSynced)
        assertEquals(full - 1, state.totalLeft)
        assertEquals(four.toSet(), state.handRanks)
    }

    @Test
    fun regrowingFourAfterSmallReadingsNeverAdvancesWithoutEmpty() {
        show(four)
        tracker.onCenterCardPlayed(Rank.JACK)
        show(four.take(3))
        show(four)
        show(four.take(1))
        events.invalidate()
        show(five)
        assertEquals(1, state.round)
        assertFalse(state.isSynced)
        assertEquals(full - 1, state.totalLeft)
    }

    @Test
    fun regrowingFiveCannotRestoreTheDeckWithoutEmpty() {
        events.hand(five)
        tracker.onCenterCardPlayed(Rank.EIGHT)
        show(five.take(3))
        show(four)
        show(five)
        show(five.take(1))
        show(five)
        assertEquals(3, state.round)
        assertEquals(full - 1, state.totalLeft)
    }

    @Test
    fun confirmedShortOpeningIsAnActiveHandAndLaterGrowthCannotNameADeal() {
        val short = four.drop(1)
        events.hand(short)
        events.hand(null)
        events.hand(short)
        events.invalidate()
        events.hand(short)
        assertTrue(state.handRanks.isEmpty())
        events.hand(short)
        assertEquals(short.toSet(), state.handRanks)
        show(four)
        show(five)
        assertFalse(state.isSynced)
        assertEquals(1, state.round)
        assertEquals(full, state.totalLeft)
    }

    @Test
    fun emptyUnknownAndEmptyDoNotConfirmABoundary() {
        show(four)
        events.hand(emptyList())
        events.hand(null)
        events.hand(emptyList())
        events.invalidate()
        events.hand(emptyList())
        assertEquals(four.toSet(), state.handRanks)
        show(five)
        assertEquals(1, state.round)
        assertFalse(events.hand(emptyList()))
        assertTrue(events.hand(emptyList()))
        assertTrue(state.handRanks.isEmpty())
        assertFalse(events.hand(emptyList()))
        events.hand(five)
        assertEquals(3, state.round)
    }

    @Test
    fun fullCycleUsesOnlyConfirmedEmptyHandsAndCountsOnlyTheCenter() {
        val unknownFour = List<Rank?>(4) { null }
        show(unknownFour)
        assertEquals(1, state.round)
        assertFalse(state.isSynced)
        tracker.onCenterCardPlayed(Rank.TEN)
        repeat(2) { events.hand(emptyList()) }
        show(unknownFour)
        assertEquals(2, state.round)
        assertTrue(state.isSynced)
        tracker.onCenterCardPlayed(Rank.JACK)
        repeat(2) { events.hand(emptyList()) }
        events.hand(List(5) { null })
        assertEquals(3, state.round)
        assertEquals(full - 2, state.totalLeft)
        tracker.onCenterCardPlayed(Rank.FIVE)
        repeat(2) { events.hand(emptyList()) }
        events.hand(four)
        assertEquals(3, state.round)
        assertEquals(full - 3, state.totalLeft)
        events.hand(four)
        assertEquals(1, state.round)
        assertEquals(full, state.totalLeft)
        assertTrue(state.isSynced)
    }

    @Test
    fun shortRowsDuringTheNextDealCannotEstablishItEarly() {
        events.hand(five)
        tracker.onCenterCardPlayed(Rank.FIVE)
        repeat(2) { events.hand(emptyList()) }
        show(five.take(1))
        show(five.take(3))
        assertEquals(3, state.round)
        assertEquals(full - 1, state.totalLeft)
        show(four)
        assertEquals(1, state.round)
        assertEquals(full, state.totalLeft)
    }

    @Test
    fun twoTensShareOneDotUntilBothAreGone() {
        show(four)
        tracker.onCenterCardPlayed(Rank.TEN)
        show(four.drop(1))
        assertTrue(Rank.TEN in state.handRanks)
        assertEquals(full - 1, state.totalLeft)
        events.hand(four.drop(2))
        assertTrue(Rank.TEN in state.handRanks)
        events.hand(four.drop(2))
        assertEquals(four.drop(2).toSet(), state.handRanks)
        assertEquals(full - 1, state.totalLeft)
    }

    @Test
    fun countOnlyProbesPreserveTheTwoReadableAbsenceObservations() {
        events.hand(List(4) { null }, ranksRead = false)
        events.hand(List(4) { null }, ranksRead = false)
        assertEquals(1, state.round)
        events.hand(four)
        events.hand(four.drop(2))
        repeat(3) { events.hand(List(2) { null }, ranksRead = false) }
        assertEquals(four.toSet(), state.handRanks)
        events.hand(four.drop(2))
        assertEquals(four.drop(2).toSet(), state.handRanks)
        assertEquals(full, state.totalLeft)
        events.hand(emptyList(), ranksRead = false)
        assertTrue(events.hand(emptyList(), ranksRead = false))
        events.hand(List(5) { null }, ranksRead = false)
        assertEquals(3, state.round)
        assertTrue(state.handRanks.isEmpty())
    }

    @Test
    fun unreadableSlotsCannotRemoveDots() {
        show(four)
        val missing = four.drop(2)
        events.hand(missing)
        repeat(3) { events.hand(missing + listOf(null)) }
        events.hand(missing)
        events.hand(null)
        events.hand(missing)
        events.invalidate()
        events.hand(missing)
        assertEquals(four.toSet(), state.handRanks)
        events.hand(missing)
        assertEquals(missing.toSet(), state.handRanks)
    }

    @Test
    fun namingAnAlreadyVisibleFourDoesNotHoldBackTheNextDeal() {
        show(four)
        tracker.onCenterCardPlayed(Rank.TEN)
        val before = state
        tracker.setRound(1)
        events.hand(four)
        assertEquals(before.copy(isSynced = true), state)
        repeat(2) { events.hand(emptyList()) }
        val next = five.takeLast(4)
        show(next)
        assertEquals(2, state.round)
        assertTrue(state.isSynced)
        assertEquals(next.toSet(), state.handRanks)
        assertEquals(before.remaining, state.remaining)
    }

    @Test
    fun namingAnInitialShortHandAppliesToThatHandBeforeTheNextDeal() {
        for (size in 1..3) {
            events.reset()
            tracker.resetAll()
            show(four.take(size))
            tracker.onCenterCardPlayed(Rank.TEN)
            tracker.setRound(1)
            val before = state.remaining
            repeat(2) { events.hand(emptyList()) }
            show(four)
            assertEquals(2, state.round)
            assertTrue(state.isSynced)
            assertEquals(before, state.remaining)
            assertEquals(four.toSet(), state.handRanks)
        }
    }

    @Test
    fun anUnreadableInitialShortHandStillRecordsAnActiveHand() {
        repeat(2) { events.hand(List(2) { null }, ranksRead = false) }
        assertTrue(state.handRanks.isEmpty())
        assertFalse(state.isSynced)
        tracker.setRound(1)
        repeat(2) { events.hand(emptyList(), ranksRead = false) }
        repeat(2) { events.hand(List(4) { null }, ranksRead = false) }
        assertEquals(2, state.round)
        assertTrue(state.isSynced)
        assertTrue(state.handRanks.isEmpty())
        assertEquals(full, state.totalLeft)
    }

    @Test
    fun invalidationBreaksAnUnconfirmedFourButKeepsAnActiveHand() {
        events.hand(four)
        events.invalidate()
        events.hand(four)
        events.hand(five)
        assertEquals(3, state.round)
        show(five.take(2))
        events.invalidate()
        show(four)
        assertEquals(3, state.round)
    }

    @Test
    fun resetForgetsBothPendingAndConfirmedHandSizes() {
        events.hand(five)
        show(five.take(2))
        events.reset()
        tracker.resetAll()
        show(four)
        assertEquals(1, state.round)
        assertFalse(state.isSynced)
        assertEquals(four.toSet(), state.handRanks)
        assertEquals(full, state.totalLeft)
    }

    @Test
    fun aScreenshotPreviewHidingAPaperStripCannotMakeTheRestACompleteHand() {
        val width = 993
        val height = 360
        val pixels = IntArray(width * height) { 0xFF146446.toInt() }
        fun paper(left: Int, top: Int, right: Int, bottom: Int) {
            for (y in top until bottom) for (x in left until right) {
                pixels[y * width + x] = 0xFFFFFFFF.toInt()
            }
        }
        paper(36, 50, 41, height)
        paper(199, 50, 204, height)
        paper(36, 50, 204, 55)
        paper(15, 51, 36, 316)
        paper(212, 51, 397, 316)
        paper(404, 51, 591, 316)
        assertEquals(null, handLayout(pixels, width, height, 1080))
    }
}
