package com.jackaroo.screencatch.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.jackaroo.screencatch.domain.DeckTrackerImpl
import com.jackaroo.screencatch.model.AutoClickTarget
import com.jackaroo.screencatch.model.CenterCard
import com.jackaroo.screencatch.model.FrameReading
import com.jackaroo.screencatch.model.HandCardObservation
import com.jackaroo.screencatch.model.IDeckTracker
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.Suit
import java.io.File

/** Real saved readings, synthetic timing only. Never dispatches a gesture or touches WePlay. */
internal fun verifyAutoClicks(
    readings: Map<String, FrameReading>,
    targets: Map<String, AutoClickTarget>,
    animations: Map<String, Boolean>,
    output: File,
    verify: (String, Any?, Any?) -> Unit,
) {
    File(output, "autoclick.csv").bufferedWriter().use { csv ->
        csv.appendLine("fixture,step,button,handSize,ready,targetCount,totalBeforeGate,totalAfterGate")
        for ((id, original) in readings.filterKeys { it != "five" }) {
            val tracker = DeckTrackerImpl()
            val events = FrameEvents(tracker)
            val gate = AutoClickGate()
            var targetsSent = 0
            val animation = animations[id] == true
            repeat(6) { index ->
                val time = 1_000L + index * 350L
                val reading = original.copy(center = original.center?.copy(capturedAtMs = time))
                events.frame(reading, time, dealAnimation = animation,
                    emptyPile = id == "20261221_154214")
                val ready = events.autoClickReady(reading.hand)
                val before = tracker.state.value.totalLeft
                val target = targets[id]?.copy(capturedAtMs = time)
                val reserved = gate.observe(target, reading.hand, reading.discardAllVisible, ready,
                        boardVisible = true, dealAnimation = animation, enabled = true,
                        capturedAtMs = time, nowMs = time + 150)
                if (reserved != null) {
                    targetsSent++
                    verify("autoclick $id records request only for a complete multi-card hand",
                        (reading.hand?.size ?: 0) in 2..5, events.onAutoClickRequested(reserved.capturedAtMs))
                }
                val after = tracker.state.value.totalLeft
                verify("autoclick $id step=$index never changes remaining", before, after)
                csv.appendLine(listOf(id, index, reading.discardAllVisible, reading.hand?.size,
                    ready, targetsSent, before, after).joinToString(","))
                if (index == 0) verify("autoclick $id first frame cannot tap", 0, targetsSent)
                // Emulate ROI/reset/gap/service-toggle invalidation after an attempted prompt.
                if (index == 3) gate.invalidate()
            }
            verify("autoclick $id one attempt for positive, none for negative",
                if (original.discardAllVisible == true && !animation) 1 else 0, targetsSent)
            val target = targets[id] ?: continue
            val hand = original.hand ?: continue
            val disabled = AutoClickGate()
            var offAttempts = 0
            repeat(3) { index ->
                val time = 10_000L + index * 350
                if (disabled.observe(target.copy(capturedAtMs = time), hand, true, ready = true,
                        boardVisible = true, dealAnimation = false, enabled = false,
                        capturedAtMs = time, nowMs = time) != null) offAttempts++
            }
            verify("autoclick $id setting off", 0, offAttempts)
        }
    }
    verifyRequestedDiscards(readings, targets, output, verify)
    verifyFadingButtonPixels(targets, output, verify)
}

/** Saved pixels with only the button text replaced: a simulated fade, not a photographed result. */
private fun verifyFadingButtonPixels(
    targets: Map<String, AutoClickTarget>, output: File, verify: (String, Any?, Any?) -> Unit,
) {
    var tested = 0
    for (id in listOf("20261221_142056", "20261221_154214", "20261221_203208")) {
        val target = targets.getValue(id)
        fun area(name: String, left: Float, top: Float): CardArea {
            val image = requireNotNull(BitmapFactory.decodeFile(File(output, "$id-$name.png").path))
            try {
                val pixels = IntArray(image.width * image.height)
                image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
                return CardArea(pixels, image.width, image.height, target.screenWidth,
                    (left * target.screenWidth).toInt(), (top * target.screenHeight).toInt())
            } finally { image.recycle() }
        }
        val hand = area("hand", .04f, .70f)
        val center = area("center", .3564815f, .28333333f)
        val bounds = hand.discardButtonBounds()
        verify("SYNTHETIC FADE $id saved button prerequisite", true, bounds != null)
        if (bounds == null) continue
        val pixels = hand.pixels.copyOf()
        val width = bounds[2] - bounds[0]
        val height = bounds[3] - bounds[1]
        val gold = 0xffffc92a.toInt()
        for (y in bounds[1] + height * 15 / 100 until bounds[1] + height * 85 / 100)
            for (x in bounds[0] + width * 2 / 100 until bounds[0] + width * 98 / 100)
                pixels[y * hand.width + x] = gold
        val faded = CardArea(pixels, hand.width, hand.height, hand.screenWidth, hand.left, hand.top)
        val actual = faded.discardButtonBounds()
        verify("SYNTHETIC FADE $id text no longer verifies the button", null, actual?.toList())
        verify("SYNTHETIC FADE $id unmasked gold looks like deal animation", true,
            faded.hasDealAnimation(actual, center))
        verify("SYNTHETIC FADE $id remembered button removes only that animation evidence", false,
            faded.hasDealAnimation(bounds, center))
        verify("SYNTHETIC FADE $id faded hand remains unknown rather than empty", true,
            handSlots(faded, center, actual) == null)
        verify("SYNTHETIC FADE $id original long edges unchanged", true,
            (bounds[0] until bounds[2]).all { x ->
                listOf(bounds[1] + height * 9 / 100, bounds[1] + height * 91 / 100).all { y ->
                    pixels[y * hand.width + x] == hand.pixels[y * hand.width + x]
                }
            })
        val outside = pixels.copyOf()
        val strip = minOf(bounds[0], hand.width / 8)
        for (y in 0 until hand.height) for (x in 0 until strip) outside[y * hand.width + x] = gold
        val actualOutside = CardArea(outside, hand.width, hand.height, hand.screenWidth, hand.left, hand.top)
        verify("SYNTHETIC FADE $id gold outside remembered bounds still signals animation", true,
            actualOutside.hasDealAnimation(bounds, center))
        val image = Bitmap.createBitmap(pixels, hand.width, hand.height, Bitmap.Config.ARGB_8888)
        try {
            File(output, "$id-synthetic-button-fade.png").outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally { image.recycle() }
        tested++
    }
    verify("SYNTHETIC FADE all three saved multi-card prompts checked", 3, tested)
}

private class AutoClickDiscardLedger(val deck: DeckTrackerImpl = DeckTrackerImpl()) : IDeckTracker by deck {
    val plays = mutableListOf<Rank>()
    val discards = mutableListOf<List<Rank>>()
    override fun onCenterCardPlayed(card: Rank) {
        plays += card
        deck.onCenterCardPlayed(card)
    }
    override fun onHandDiscarded(cards: List<Rank>) {
        discards += cards.toList()
        deck.onHandDiscarded(cards)
    }
}

/** Real saved hand evidence; all requests, fades, landing cards and transitions are simulated. */
private fun verifyRequestedDiscards(
    readings: Map<String, FrameReading>,
    targets: Map<String, AutoClickTarget>,
    output: File,
    verify: (String, Any?, Any?) -> Unit,
) {
    File(output, "autoclick-discard.csv").bufferedWriter().use { csv ->
        csv.appendLine("scenario,time,button,handSize,ranksRead,center,centerSuit,requests,acceptedRequests,totalRemaining,commits")
        class Scenario(val name: String, val source: FrameReading, val target: AutoClickTarget) {
            val ledger = AutoClickDiscardLedger()
            val tracker get() = ledger.deck
            val events = FrameEvents(ledger)
            val gate = AutoClickGate()
            var time = 650L
            var requests = 0
            var acceptedRequests = 0
            val cards = requireNotNull(source.hand)
            val ranks = cards.map { requireNotNull(it.rank) }
            val base = source.center?.let { listOf(it.rank) }.orEmpty()

            fun send(
                row: List<HandCardObservation>? = cards,
                button: Boolean? = true,
                card: CenterCard? = source.center,
                animation: Boolean = false,
                advance: Long = 350L,
            ) {
                time += advance
                val read = row != null && row.all { it.rank != null }
                val reading = FrameReading(row, card?.copy(capturedAtMs = time), button, false)
                events.frame(reading, time, ranksRead = read, boardVisible = true, dealAnimation = animation)
                val reserved = gate.observe(target.takeIf { button == true }?.copy(capturedAtMs = time),
                    row, button, events.autoClickReady(row), boardVisible = true,
                    dealAnimation = animation, enabled = true, capturedAtMs = time, nowMs = time + 100)
                if (reserved != null) {
                    requests++
                    val before = tracker.state.value.totalLeft
                    if (events.onAutoClickRequested(reserved.capturedAtMs)) acceptedRequests++
                    verify("SYNTHETIC REQUEST $name request never subtracts", before, tracker.state.value.totalLeft)
                }
                csv.appendLine(listOf(name, time, button, row?.size, read, card?.rank, card?.suit,
                    requests, acceptedRequests, tracker.state.value.totalLeft, ledger.discards.size).joinToString(","))
                csv.flush()
            }
            fun arm() {
                repeat(2) { send() }
                verify("SYNTHETIC REQUEST $name actual gate reserves once", 1, requests)
                verify("SYNTHETIC REQUEST $name multi-card request pinned",
                    if (cards.size > 1) 1 else 0, acceptedRequests)
                state("holding and request", base, 0)
            }
            fun top(index: Int = 0): CenterCard {
                val held = cards[index]
                return CenterCard(requireNotNull(held.rank), requireNotNull(held.suit),
                    x = (source.center?.x ?: 5f) + .4f, y = source.center?.y ?: 8f,
                    corroborated = true, faceBits = 0x555555L xor (index.toLong() shl 40),
                    cornerBits = held.cornerBits)
            }
            fun state(stage: String, seen: List<Rank>, commits: Int) {
                val expected = Rank.entries.associateWith { rank -> (4 - seen.count { it == rank }).coerceAtLeast(0) }
                verify("SYNTHETIC REQUEST $name $stage per rank", expected, tracker.state.value.remaining)
                verify("SYNTHETIC REQUEST $name $stage total", expected.values.sum(), tracker.state.value.totalLeft)
                verify("SYNTHETIC REQUEST $name $stage commits", commits, ledger.discards.size)
            }
            fun empty(card: CenterCard?) = send(emptyList(), false, card)
        }

        val sources = readings.filter { (id, frame) -> id in targets && frame.discardAllVisible == true }
        verify("SYNTHETIC REQUEST five real positive hands available", 5, sources.size)
        for ((id, source) in sources) {
            val s = Scenario("$id-button-fade", source, targets.getValue(id))
            s.arm()
            s.send(null, true)
            s.send(s.cards.map { HandCardObservation(null, null) }, true)
            val top = s.top()
            repeat(2) { s.send(card = top) }
            s.state("early center while button remains", s.base + top.rank, 0)
            s.empty(top)
            s.state("one empty is insufficient", s.base + top.rank, 0)
            s.empty(top)
            s.state("confirmed result", s.base + s.ranks, if (s.cards.size > 1) 1 else 0)
            repeat(3) { s.empty(top) }
            s.state("lingering result", s.base + s.ranks, if (s.cards.size > 1) 1 else 0)
            verify("SYNTHETIC REQUEST ${s.name} no second gesture request", 1, s.requests)
        }

        val multiSources = sources.filterValues { requireNotNull(it.hand).size > 1 }
        verify("SYNTHETIC REQUEST three real multi-card hands available", 3, multiSources.size)
        for ((id, source) in multiSources) {
            val s = Scenario("$id-weak-landing", source, targets.getValue(id))
            s.arm()
            val index = s.cards.indexOfFirst { it.rank != source.center?.rank }.coerceAtLeast(0)
            val top = s.top(index)
            val weak = top.copy(suit = null, cornerBits = 0L)
            repeat(2) { s.empty(weak) }
            s.state("empty but physical event unresolved", s.base + top.rank, 0)
            val plays = s.ledger.plays.size
            s.empty(top)
            s.state("same event becomes physically confirmed", s.base + s.ranks, 1)
            verify("SYNTHETIC REQUEST ${s.name} resolving event is not another play", plays, s.ledger.plays.size)
            repeat(3) { s.empty(top) }
            s.state("resolved event lingers", s.base + s.ranks, 1)
        }

        val source = sources.getValue("20261221_142056")
        val target = targets.getValue("20261221_142056")
        run {
            val s = Scenario("request-with-unknown-control", source, target)
            s.arm()
            s.send(null, null, s.top())
            repeat(2) { s.empty(s.top()) }
            s.state("reliable absence and empty later confirm", s.base + s.ranks, 1)
        }
        run {
            val s = Scenario("unknown-first-partial-hand-has-valid-assignment", source, target)
            s.arm()
            s.send(listOf(HandCardObservation(null, null), s.cards.first()), true)
            s.state("partial hand never subtracts", s.base, 0)
            repeat(2) { s.empty(s.top()) }
            s.state("unknown slot cannot consume the only matching held copy", s.base + s.ranks, 1)
        }
        run {
            val s = Scenario("unknown-first-partial-hand-has-unrelated-rank", source, target)
            s.arm()
            val unrelated = HandCardObservation(Rank.TEN, Suit.CLUBS, 0x7fffL)
            s.send(listOf(HandCardObservation(null, null), unrelated), true)
            s.state("unrelated held rank never subtracts", s.base, 0)
            repeat(2) { s.empty(s.top()) }
            s.state("no assignment leaves only ordinary center counting", s.base + s.top().rank, 0)
        }
        run {
            val s = Scenario("failed-request-button-and-hand-stay", source, target)
            s.arm()
            repeat(10) { s.send() }
            s.state("timeout never means discard", s.base, 0)
            verify("SYNTHETIC REQUEST ${s.name} no retry", 1, s.requests)
        }
        run {
            val s = Scenario("unresolved-event-times-out", source, target)
            s.arm()
            val top = s.top()
            val weak = top.copy(suit = null, cornerBits = 0L)
            repeat(2) { s.empty(weak) }
            s.state("missing physical evidence", s.base + top.rank, 0)
            s.send(emptyList(), false, weak, advance = 3_500L)
            repeat(2) { s.empty(top) }
            s.state("late reveal cannot revive expired remainder", s.base + top.rank, 0)
        }
        run {
            val s = Scenario("unresolved-earlier-event-blocks-remainder", source, target)
            s.arm()
            val first = s.top()
            s.empty(first.copy(suit = null, cornerBits = 0L))
            repeat(2) { s.empty(s.top(1)) }
            s.state("latest known top cannot erase earlier uncertainty", s.base + first.rank + s.top(1).rank, 0)
        }
        run {
            val first = requireNotNull(source.hand).first()
            val duplicate = requireNotNull(source.hand).toMutableList().apply {
                this[1] = first.copy(suit = if (first.suit == Suit.HEARTS) Suit.CLUBS else Suit.HEARTS,
                    cornerBits = first.cornerBits.inv())
            }
            val s = Scenario("duplicate-rank-request", source.copy(hand = duplicate), target)
            s.arm()
            s.send(null, true)
            repeat(2) { s.empty(s.top(1)) }
            s.state("covered duplicate copy counted once", s.base + s.ranks, 1)
        }
        for (cancel in listOf("ROI-gap-stop", "reset", "new-deal-animation")) {
            val s = Scenario("cancel-$cancel", source, target)
            s.arm()
            s.send(null, true)
            when (cancel) {
                "reset" -> { s.events.reset(); s.tracker.resetAll(); s.gate.invalidate() }
                "new-deal-animation" -> s.send(null, null, null, animation = true)
                else -> { s.events.invalidate(); s.gate.invalidate() }
            }
            repeat(2) { s.empty(s.top()) }
            s.state("only ordinary later top", (if (cancel == "reset") emptyList() else s.base) + s.top().rank, 0)
        }
        run {
            val s = Scenario("R3-request-cannot-survive-new-cycle", source, target)
            s.send(requireNotNull(readings.getValue("five").hand), false, null)
            s.arm()
            s.send(card = s.top())
            s.send(null, null, null, animation = true)
            repeat(2) { s.empty(s.top()) }
            val newHand = s.cards.mapIndexed { index, card -> card.copy(rank = Rank.entries[index]) }
            repeat(2) { s.send(newHand, false, s.top()) }
            verify("SYNTHETIC REQUEST ${s.name} starts R1", 1, s.tracker.state.value.round)
            s.state("fresh deck and lingering old top", emptyList(), 0)
            val next = s.top().copy(rank = Rank.TEN, suit = Suit.CLUBS, faceBits = 0x123abcdefL)
            repeat(2) { s.send(newHand, false, next) }
            s.state("new play has no old remainder", listOf(Rank.TEN), 0)
        }
    }
}
