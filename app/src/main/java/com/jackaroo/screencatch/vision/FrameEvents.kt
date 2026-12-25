package com.jackaroo.screencatch.vision

import com.jackaroo.screencatch.model.CenterCard
import com.jackaroo.screencatch.model.FrameReading
import com.jackaroo.screencatch.model.HandCardObservation
import com.jackaroo.screencatch.model.IDeckTracker
import com.jackaroo.screencatch.model.Rank
import java.util.ArrayDeque

/** Hand and center observations from one snapshot are published in source order. */
internal class FrameEvents(private val tracker: IDeckTracker) {
    private val hands = HandEvents(tracker)
    private var pending: CenterCard? = null
    private var last: CenterCard? = null
    private val recent = ArrayDeque<CenterCard>()
    private var latestMs = 0L
    private var blanks = 0
    private var betweenDeals = false
    private var handVisible = false
    private var frameLatestMs = 0L
    private var centerSequence = 0L
    private var lastSequence = 0L
    private var confirmedSequence: Long? = null
    private var confirmedCard: CenterCard? = null
    private var promptHand: List<HandCardObservation>? = null
    private var promptReadings = 0
    private var discard: Discard? = null
    private var blockedPromptHand: List<HandCardObservation>? = null
    private var blockedSinglePrompt: HandCardObservation? = null
    private var tenBannerSeen = false
    private var tenBannerAbsences = 0
    private var tenBannerBlocksInput = false
    private var tenClaimBarrier = 0L
    private class TenPlay(
        val sequence: Long, val time: Long, var claimed: Boolean, var card: CenterCard? = null,
    ) {
        var handProbe: List<HandCardObservation>? = null
        var handReadings = 0
        val held = mutableListOf<HeldTen>()
        fun clearHandProof() {
            handProbe = null
            handReadings = 0
            held.clear()
        }
    }
    private class HeldTen(val card: HandCardObservation, var absent: Int = 0)
    private var lastTenPlay: TenPlay? = null
    private var unboundBannerTen: TenPlay? = null
    private var bannerTenEpisode: TenPlay? = null
    @Volatile var needsTenHandRead = false
        private set
    @Volatile var needsDiscardHandRead = false
        private set

    private class Discard(val cards: List<HandCardObservation>, var armedAfterEvent: Long) {
        var arming = true
        var requestedAt: Long? = null
        var fadeAt: Long? = null
        var transitionAt: Long? = null
        var transitionAfterEvent = armedAfterEvent
        var emptySeen = false
        var associatedTop: Pair<Long, CenterCard>? = null
        val credits = mutableMapOf<Long, Int>()
        val unresolved = mutableSetOf<Long>()
    }

    /** Hand boundaries and controls precede ordinary center counting from this same snapshot. */
    fun frame(
        reading: FrameReading,
        capturedAtMs: Long = reading.center?.capturedAtMs ?: 0L,
        ranksRead: Boolean = true,
        boardVisible: Boolean = true,
        dealAnimation: Boolean = false,
        emptyPile: Boolean = false,
    ) {
        if (capturedAtMs > 0) {
            if (capturedAtMs <= frameLatestMs) return
            frameLatestMs = capturedAtMs
        }
        hand(reading.hand?.takeUnless { dealAnimation && it.size in 1..3 }?.map { it.rank }, ranksRead)
        observeDiscard(reading, capturedAtMs, ranksRead, boardVisible, dealAnimation)
        observeTenBanner(reading.tenDiscardVisible, reading.center, capturedAtMs, boardVisible, dealAnimation)
        observeBannerHand(reading, ranksRead, boardVisible, dealAnimation)
        if (reading.center != null || emptyPile) centerCard(reading.center) else unknownCenter()
        val candidate = discard ?: return
        if (candidate.arming) {
            candidate.arming = false
            candidate.armedAfterEvent = centerSequence
            candidate.transitionAfterEvent = centerSequence
        }
        // Unknown OCR preserves accepted proof; any observed face or empty pile must renew it.
        if (reading.center != null || emptyPile) {
            val event = confirmedSequence
            val top = confirmedCard
            val index = candidate.credits[event]
            candidate.associatedTop = if (event != null && top != null && index != null &&
                associated(candidate.cards[index], top)) event to top else null
        }
        val (event, top) = candidate.associatedTop ?: return
        if (candidate.transitionAt != null && candidate.emptySeen && hands.isConfirmedEmpty &&
            reading.hand?.isEmpty() == true && reading.discardAllVisible == false &&
            event == lastSequence &&
            event > candidate.transitionAfterEvent && event > candidate.armedAfterEvent &&
            candidate.unresolved.isEmpty() && event in candidate.credits &&
            associated(candidate.cards[candidate.credits.getValue(event)], top)) {
            val remainder = candidate.cards.indices.filter { it !in candidate.credits.values }
                .map { candidate.cards[it].rank!! }
            cancelDiscard()
            tracker.onHandDiscarded(remainder)
        }
    }

    /** A banner confirms a play, but supplies no invented physical face or hand identity. */
    private fun observeTenBanner(
        visible: Boolean?, center: CenterCard?, time: Long, board: Boolean, animation: Boolean,
    ) {
        tenBannerBlocksInput = visible != false
        if (visible != false) cancelDiscard()
        if (!board || animation || visible == null) {
            tenBannerAbsences = 0
            return
        }
        if (!visible) {
            if (++tenBannerAbsences >= 2) tenBannerSeen = false
            return
        }
        tenBannerAbsences = 0
        if (tenBannerSeen) return
        tenBannerSeen = true
        val prior = lastTenPlay?.takeIf {
            !it.claimed && it.sequence > tenClaimBarrier &&
                !(center?.rank == Rank.TEN && center.corroborated && center.suit != null &&
                    it.card?.suit != null && center.suit != it.card?.suit) &&
                (time > 0 && it.time > 0 && time - it.time in 0..1500 ||
                    samePhysicalTen(it.card, center))
        }
        // A new appearance replaces any unresolved identity from the preceding appearance.
        unboundBannerTen = null
        if (prior != null) {
            prior.claimed = true
            if (lastSequence == prior.sequence) unboundBannerTen = prior
            bannerTenEpisode = prior
        } else {
            val play = TenPlay(++centerSequence, time, true)
            lastTenPlay = play
            unboundBannerTen = play
            bannerTenEpisode = play
            tracker.onCenterCardPlayed(Rank.TEN)
        }
        needsTenHandRead = true
    }

    /** A copy reliably held after the effect cannot be its already-counted ten. */
    private fun observeBannerHand(reading: FrameReading, ranksRead: Boolean, board: Boolean, animation: Boolean) {
        val episode = bannerTenEpisode ?: return
        val row = reading.hand
        if (reading.tenDiscardVisible != false || !board || animation || row == null ||
            !ranksRead && row.isNotEmpty() ||
            row.size > 5 || row.any { it.rank == null || it.suit == null || it.cornerBits == 0L }) {
            episode.handProbe = null
            episode.handReadings = 0
            episode.held.forEach { it.absent = 0 }
            return
        }
        episode.held.forEach { held ->
            held.absent = if (row.any { it.rank == held.card.rank && it.suit == held.card.suit }) 0
                else held.absent + 1
        }
        episode.handReadings = if (sameHand(episode.handProbe, row)) episode.handReadings + 1 else 1
        episode.handProbe = row.toList()
        if (episode.handReadings < 2) return
        for (card in row.filter { it.rank == Rank.TEN }) {
            if (episode.held.none { it.card.rank == card.rank && it.card.suit == card.suit }) {
                episode.held.add(HeldTen(card))
            }
        }
    }

    private fun clearBannerTenEpisode() {
        unboundBannerTen = null
        bannerTenEpisode = null
        needsTenHandRead = false
    }

    private fun compatibleCorner(a: Long, b: Long): Boolean = a != 0L && b != 0L &&
        java.lang.Long.bitCount(a xor b) <= 6 &&
        java.lang.Long.bitCount(a and b) * 4 >= java.lang.Long.bitCount(a or b) * 3

    private fun sameCopy(a: HandCardObservation, b: HandCardObservation) =
        a.rank == b.rank && a.suit == b.suit && compatibleCorner(a.cornerBits, b.cornerBits)

    private fun associated(held: HandCardObservation, top: CenterCard) =
        held.rank == top.rank && held.suit != null && held.suit == top.suit &&
            compatibleCorner(held.cornerBits, top.cornerBits)

    private fun couldBeHeld(held: HandCardObservation, top: CenterCard) =
        held.rank == top.rank && (top.suit == null || held.suit == null || held.suit == top.suit)

    private fun complete(cards: List<HandCardObservation>?) = cards != null && cards.size in 2..5 &&
        cards.all { it.rank != null && it.suit != null && it.cornerBits != 0L }

    private fun sameHand(a: List<HandCardObservation>?, b: List<HandCardObservation>) =
        a != null && a.size == b.size && a.indices.all { sameCopy(a[it], b[it]) }

    private fun sameBag(a: List<HandCardObservation>?, b: List<HandCardObservation>) =
        a != null && a.groupingBy { it.rank to it.suit }.eachCount() == b.groupingBy { it.rank to it.suit }.eachCount()

    private fun possibleRemainder(held: List<HandCardObservation>, row: List<HandCardObservation>): Boolean {
        if (row.size > held.size) return false
        val choices = row.map { card ->
            held.indices.filter { index ->
                val copy = held[index]
                (card.rank == null || card.rank == copy.rank) &&
                    (card.suit == null || card.suit == copy.suit)
            }
        }.sortedBy { it.size }
        // At most five slots: an unreadable slot must not steal the only match of a known one.
        fun assign(next: Int, used: Int): Boolean {
            if (next == choices.size) return true
            return choices[next].any { index ->
                val bit = 1 shl index
                used and bit == 0 && assign(next + 1, used or bit)
            }
        }
        return assign(0, 0)
    }

    private fun observeDiscard(
        reading: FrameReading, time: Long, ranksRead: Boolean, board: Boolean, animation: Boolean,
    ) {
        if (!board || animation) {
            blockedPromptHand = null
            blockedSinglePrompt = null
            cancelDiscard()
            return
        }
        if (reading.discardAllVisible == false) {
            blockedPromptHand = null
            blockedSinglePrompt = null
        }
        val candidate = discard
        val row = reading.hand
        val startedAt = candidate?.requestedAt ?: candidate?.fadeAt ?: candidate?.transitionAt
        if (time > 0 && startedAt != null && startedAt > 0 && time - startedAt > 3000) {
            cancelDiscard()
            return
        }
        if (candidate != null && candidate.emptySeen && row?.isNotEmpty() == true) {
            cancelDiscard()
            return
        }
        if (candidate?.transitionAt != null) {
            if (row?.isNotEmpty() == true && (candidate.emptySeen ||
                    !possibleRemainder(candidate.cards, row))) {
                cancelDiscard()
                return
            }
            if (row?.isEmpty() == true && hands.isConfirmedEmpty) candidate.emptySeen = true
            return
        }
        if (candidate != null && reading.discardAllVisible == false) {
            if (row != null && row.isNotEmpty() &&
                !possibleRemainder(candidate.cards, row)) {
                cancelDiscard()
                return
            }
            candidate.transitionAt = time
            candidate.emptySeen = candidate.emptySeen || row?.isEmpty() == true && hands.isConfirmedEmpty
            promptHand = null
            promptReadings = 0
            return
        }
        if (candidate != null) {
            // A verified control can outlive its fading hand after either kind of input.
            if (row != null && !possibleRemainder(candidate.cards, row)) cancelDiscard()
            if (row?.isEmpty() == true && hands.isConfirmedEmpty) candidate.emptySeen = true
            if (candidate.requestedAt == null && candidate.fadeAt == null &&
                (reading.discardAllVisible != true || !ranksRead || row == null || !sameHand(candidate.cards, row))) {
                candidate.fadeAt = time
            }
            return
        }
        if (reading.discardAllVisible != true || !ranksRead || !complete(row)) {
            cancelDiscard()
            return
        }
        val cards = row!!
        if (sameBag(blockedPromptHand, cards) || last?.let { top -> cards.any { couldBeHeld(it, top) } } == true) {
            blockedPromptHand = cards.toList()
            cancelDiscard()
            return
        }
        blockedPromptHand = null
        if (sameHand(promptHand, cards)) promptReadings++ else promptReadings = 1
        promptHand = cards.toList()
        if (promptReadings >= 2 && hands.hasActiveHand) {
            discard = Discard(cards.toList(), centerSequence)
            needsDiscardHandRead = true
        }
    }

    private fun confirmTop(card: CenterCard, event: Long) {
        confirmedCard = card
        confirmedSequence = event
        val candidate = discard ?: return
        if (candidate.arming) {
            if (event > candidate.armedAfterEvent && candidate.cards.any { couldBeHeld(it, card) }) {
                blockedPromptHand = candidate.cards
                cancelDiscard()
            }
            return
        }
        if (candidate.transitionAt == null && candidate.requestedAt == null && candidate.fadeAt == null) {
            if (candidate.cards.none { couldBeHeld(it, card) }) {
                candidate.armedAfterEvent = event
                candidate.transitionAfterEvent = event
                return
            }
            candidate.fadeAt = frameLatestMs
        }
        if (event <= candidate.transitionAfterEvent ||
            event <= candidate.armedAfterEvent || event in candidate.credits) return
        val index = candidate.cards.indices.firstOrNull {
            it !in candidate.credits.values && associated(candidate.cards[it], card)
        }
        if (index == null) {
            if (candidate.cards.indices.any {
                    it !in candidate.credits.values && couldBeHeld(candidate.cards[it], card)
                }) {
                // A landing face may reveal its suit/corner later, under the same accepted event ID.
                candidate.unresolved.add(event)
                if (candidate.unresolved.size + candidate.credits.size > candidate.cards.size) cancelDiscard()
            } else cancelDiscard()
            return
        }
        candidate.unresolved.remove(event)
        candidate.credits[event] = index
        if (candidate.unresolved.size + candidate.credits.size > candidate.cards.size) cancelDiscard()
    }

    private fun cancelDiscard() {
        discard = null
        promptHand = null
        promptReadings = 0
        needsDiscardHandRead = false
    }

    /** Preserve this exact armed hand before input; a request is never discard confirmation. */
    fun onAutoClickRequested(capturedAtMs: Long): Boolean {
        val candidate = discard ?: return false
        if (capturedAtMs <= 0 || capturedAtMs != frameLatestMs || candidate.requestedAt != null ||
            !autoClickReady(candidate.cards)) return false
        candidate.requestedAt = capturedAtMs
        candidate.transitionAfterEvent = centerSequence
        needsDiscardHandRead = true
        return true
    }

    /** Input readiness never counts a copy. Call after this snapshot's center has been processed. */
    fun autoClickReady(cards: List<HandCardObservation>?): Boolean {
        if (tenBannerBlocksInput) return false
        if (!hands.hasActiveHand || cards == null || cards.size !in 1..5 ||
            cards.any { it.rank == null || it.suit == null || it.cornerBits == 0L }) return false
        if (cards.size == 1) {
            val held = cards.single()
            if (blockedSinglePrompt?.let { it.rank == held.rank && it.suit == held.suit } == true ||
                last?.let { couldBeHeld(held, it) } == true) {
                blockedSinglePrompt = held
                return false
            }
            return true
        }
        val candidate = discard ?: return false
        return candidate.transitionAt == null && candidate.fadeAt == null && promptReadings >= 2 &&
            sameHand(candidate.cards, cards) && !sameBag(blockedPromptHand, cards)
    }

    fun hand(slots: List<Rank?>?, ranksRead: Boolean = true) {
        if (slots != null) handVisible = slots.isNotEmpty()
        val wasActive = hands.hasActiveHand
        if (hands.hand(slots, ranksRead)) {
            betweenDeals = true
            if (blanks >= 2) forgetCenter()
        }
        // A prior round's ordinary ten cannot pay for a new banner after a new deal.
        if (!wasActive && hands.hasActiveHand) {
            if (discard != null) cancelDiscard()
            tenClaimBarrier = centerSequence
            bannerTenEpisode?.let {
                it.clearHandProof()
                if (lastSequence == it.sequence) unboundBannerTen = it
            }
        }
    }

    private fun samePrint(a: CenterCard, b: CenterCard): Boolean =
        a.faceBits != 0L && b.faceBits != 0L &&
            java.lang.Long.bitCount(a.faceBits xor b.faceBits) <= 4

    private fun samePhysicalTen(a: CenterCard?, b: CenterCard?): Boolean =
        a?.rank == Rank.TEN && b?.rank == Rank.TEN && a.suit != null && a.suit == b.suit &&
            compatibleCorner(a.cornerBits, b.cornerBits) && (samePrint(a, b) || a.steadyWith(b))

    fun centerCard(card: CenterCard?) {
        confirmedSequence = null
        confirmedCard = null
        if (card != null && card.capturedAtMs > 0) {
            if (card.capturedAtMs <= latestMs) return
            latestMs = card.capturedAtMs
        }
        val prior = pending
        pending = card
        if (card == null) {
            if (blanks >= 1 && !tenBannerBlocksInput) clearBannerTenEpisode()
            if (++blanks >= 2 && betweenDeals) forgetCenter()
            return
        }
        blanks = 0
        val confirmed = prior != null && prior.rank == card.rank && card.steadyWith(prior)
        if (!card.corroborated && !confirmed) return
        if (handVisible) betweenDeals = false

        val bannerTen = unboundBannerTen
        val departedHeldTen = card.rank == Rank.TEN && bannerTenEpisode?.held?.any {
            it.absent >= 2 && associated(it.card, card)
        } == true
        val knownTenSuit = bannerTen?.card?.suit
        if (!departedHeldTen && card.rank == Rank.TEN && bannerTen != null &&
            (knownTenSuit == null || card.suit == null || knownTenSuit == card.suit)) {
            unboundBannerTen = null
            bannerTen.card = card
            last = card
            lastSequence = bannerTen.sequence
            recent.addLast(card)
            while (recent.size > 3) recent.removeFirst()
            confirmTop(card, lastSequence)
            return
        }

        val counted = last
        if (counted != null && !departedHeldTen) {
            val suitChanged = card.suit != null && counted.suit != null && card.suit != counted.suit
            if (card.rank == counted.rank) {
                val stable = card.settled && (card.corroborated || confirmed && prior!!.settled)
                val provenSuit = suitChanged && confirmed && card.suit == prior?.suit
                val provenPose = counted.settled && !samePrint(counted, card) &&
                    confirmed && prior!!.settled && card.movedFrom(counted) && prior.movedFrom(counted)
                if (!stable || !provenSuit && !provenPose) {
                    if (stable && (!counted.settled || counted.suit == null || confirmed)) {
                        // Nearby observations follow one moving card. Keep its suit until
                        // a separate two-observation change proves a repeat play.
                        last = card.copy(suit = counted.suit ?: card.suit)
                    }
                    if (stable && !suitChanged) confirmTop(card, lastSequence)
                    return
                }
            } else if (!card.corroborated && counted.faceBits != 0L &&
                counted.faceBits == card.faceBits && !suitChanged) {
                // A different OCR result on the same extracted face cannot be another play.
                return
            }
        }

        // A settling pile can briefly expose the preceding top again.
        if (!departedHeldTen && card.capturedAtMs > 0 && recent.any {
                it.rank == card.rank && it.suit == card.suit && samePrint(it, card) &&
                    it.steadyWith(card) && card.capturedAtMs - it.capturedAtMs in 0..1500
            }) return
        last = card
        lastSequence = ++centerSequence
        clearBannerTenEpisode()
        if (card.rank == Rank.TEN) {
            lastTenPlay = TenPlay(lastSequence, card.capturedAtMs, false, card)
        }
        recent.addLast(card)
        while (recent.size > 3) recent.removeFirst()
        tracker.onCenterCardPlayed(card.rank)
        confirmTop(card, lastSequence)
    }

    private fun forgetCenter() {
        last = null
        recent.clear()
        tenClaimBarrier = centerSequence
    }

    /** Failures and a dropped queue item only break tentative evidence. */
    fun unknownCenter() {
        confirmedSequence = null
        confirmedCard = null
        pending = null
        blanks = 0
    }

    fun invalidate() {
        tenBannerAbsences = 0
        tenBannerBlocksInput = true
        bannerTenEpisode?.let {
            it.clearHandProof()
            if (lastSequence == it.sequence) unboundBannerTen = it
        }
        blockedPromptHand = null
        blockedSinglePrompt = null
        cancelDiscard()
        hands.invalidate()
        unknownCenter()
    }

    fun reset() {
        tenBannerSeen = false
        tenBannerAbsences = 0
        tenBannerBlocksInput = false
        lastTenPlay = null
        clearBannerTenEpisode()
        blockedPromptHand = null
        blockedSinglePrompt = null
        cancelDiscard()
        hands.reset()
        unknownCenter()
        forgetCenter()
        latestMs = 0L
        betweenDeals = false
        handVisible = false
        frameLatestMs = 0L
        centerSequence = 0L
        lastSequence = 0L
        tenClaimBarrier = 0L
    }
}
