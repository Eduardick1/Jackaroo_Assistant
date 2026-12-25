package com.jackaroo.screencatch.vision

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

/** Saved hand evidence with explicitly controlled transitions, not a photographed live discard. */
internal fun verifyDiscardFixes(
    readings: Map<String, FrameReading>,
    targets: Map<String, AutoClickTarget>,
    output: File,
    verify: (String, Any?, Any?) -> Unit,
) {
    val sources = readings.filter { (id, reading) -> id in targets && reading.discardAllVisible == true }
    verify("DISCARD FIX five saved physical hands available", 5, sources.size)
    File(output, "discard-fix.csv").bufferedWriter().use { csv ->
        csv.appendLine("scenario,sourceEvidence,mode,time,button,handSize,center,centerSuit,centerCorroborated,animation,emptyPile,totalRemaining,commits")
        class Scenario(val name: String, val source: FrameReading, val auto: Boolean,
                       val evidence: String = "saved_hand_synthetic_center_controlled_transition") {
            val deck = DeckTrackerImpl()
            val discards = mutableListOf<List<Rank>>()
            private val tracker = object : IDeckTracker by deck {
                override fun onHandDiscarded(cards: List<Rank>) {
                    discards.add(cards.toList())
                    deck.onHandDiscarded(cards)
                }
            }
            val events = FrameEvents(tracker)
            val cards = requireNotNull(source.hand)
            val ranks = cards.map { requireNotNull(it.rank) }
            val base = source.center?.let { listOf(it.rank) }.orEmpty()
            val landingIndex = cards.indexOfFirst { it.rank != source.center?.rank }.coerceAtLeast(0)
            val afterTop = cards.filterIndexed { index, _ -> index != landingIndex }
            var time = 650L
            fun send(row: List<HandCardObservation>? = cards, button: Boolean? = true,
                     card: CenterCard? = source.center, animation: Boolean = false,
                     emptyPile: Boolean = false, banner: Boolean? = false, advance: Long = 350L) {
                time += advance
                events.frame(FrameReading(row, card?.copy(capturedAtMs = time), button, banner), time,
                    ranksRead = row != null && row.all { it.rank != null }, boardVisible = true,
                    dealAnimation = animation, emptyPile = emptyPile)
                csv.appendLine(listOf(name, evidence, if (auto) "requested" else "manual", time,
                    button, row?.size, card?.rank, card?.suit, card?.corroborated, animation,
                    emptyPile, deck.state.value.totalLeft, discards.size).joinToString(","))
                csv.flush()
            }
            fun arm() {
                repeat(2) { send() }
                state("holding does not count", base, 0)
                verify("DISCARD FIX $name retained evidence flag", cards.size > 1, events.needsDiscardHandRead)
                if (auto) {
                    val before = deck.state.value
                    verify("DISCARD FIX $name request eligibility", cards.size > 1,
                        events.onAutoClickRequested(time))
                    verify("DISCARD FIX $name request never counts", before, deck.state.value)
                }
            }
            fun top(index: Int = landingIndex) = CenterCard(requireNotNull(cards[index].rank), cards[index].suit,
                x = (source.center?.x ?: 5f) + .4f, y = source.center?.y ?: 8f,
                corroborated = true, faceBits = 0x555555L xor (index.toLong() shl 40),
                cornerBits = cards[index].cornerBits)
            fun state(stage: String, seen: List<Rank>, commits: Int) {
                val expected = Rank.entries.associateWith { rank -> (4 - seen.count { it == rank }).coerceAtLeast(0) }
                verify("DISCARD FIX $name $stage per rank", expected, deck.state.value.remaining)
                verify("DISCARD FIX $name $stage total", expected.values.sum(), deck.state.value.totalLeft)
                verify("DISCARD FIX $name $stage commits", commits, discards.size)
            }
            fun empty(card: CenterCard? = null, button: Boolean? = false) = send(emptyList(), button, card)
        }

        // The physical hand is read by ML Kit above; only this disappearance ordering is simulated.
        for ((id, source) in sources) for (auto in listOf(false, true)) {
            val s = Scenario("$id-historical-top-${if (auto) "auto" else "manual"}", source, auto)
            s.arm()
            val top = s.top()
            s.send(s.afterTop, false, top)
            s.state("associated top accepted before emptiness", s.base + top.rank, 0)
            s.empty()
            s.state("one empty cannot finish", s.base + top.rank, 0)
            s.empty()
            s.state("second empty without center OCR", s.base + s.ranks, if (s.cards.size > 1) 1 else 0)
            repeat(2) { s.empty(top) }
            s.state("reveal still counted once", s.base + s.ranks, if (s.cards.size > 1) 1 else 0)
            val last = s.cards.last()
            val later = s.top(s.cards.lastIndex).copy(
                suit = Suit.entries.first { it != last.suit }, faceBits = 0x777777777777L, x = top.x + .4f)
            repeat(2) { s.empty(later) }
            s.state("later ordinary play of held rank still counts", s.base + s.ranks + later.rank,
                if (s.cards.size > 1) 1 else 0)
        }

        val multi = sources.filterValues { requireNotNull(it.hand).size > 1 }
        verify("DISCARD FIX three saved multi-card hands available", 3, multi.size)
        for ((id, source) in multi) {
            val target = targets.getValue(id)
            fun area(suffix: String, left: Float, top: Float): CardArea {
                val image = requireNotNull(BitmapFactory.decodeFile(File(output, "$id-$suffix.png").path))
                try {
                    val pixels = IntArray(image.width * image.height)
                    image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
                    return CardArea(pixels, image.width, image.height, target.screenWidth,
                        (left * target.screenWidth).toInt(), (top * target.screenHeight).toInt())
                } finally { image.recycle() }
            }
            val original = area("hand", .04f, .70f)
            val faded = area("synthetic-button-fade", .04f, .70f)
            val center = area("center", .3564815f, .28333333f)
            val bounds = requireNotNull(original.discardButtonBounds())
            verify("DISCARD FIX SYNTHETIC PIXELS $id text no longer matches", null, faded.discardButtonBounds())
            verify("DISCARD FIX SYNTHETIC PIXELS $id unmasked fade resembles a deal", true,
                faded.hasDealAnimation(null, center))
            for (auto in listOf(false, true)) {
                val s = Scenario("$id-pixel-fade-${if (auto) "auto" else "manual"}", source, auto,
                    "saved_hand_synthetic_fade_and_center_controlled_transition")
                s.arm()
                val animation = faded.hasDealAnimation(bounds.takeIf { s.events.needsDiscardHandRead }, center)
                verify("DISCARD FIX ${s.name} verified bounds reject false deal", false, animation)
                s.send(null, if (animation) null else false, null, animation)
                s.state("fade alone cannot subtract", s.base, 0)
                val top = s.top()
                s.send(s.afterTop, false, top)
                s.empty()
                s.empty()
                s.state("faded control and historical associated top", s.base + s.ranks, 1)
            }
            for (auto in listOf(false, true)) {
                val s = Scenario("$id-early-top-${if (auto) "auto" else "manual"}", source, auto)
                s.arm()
                s.send(null, true, null)
                s.send(s.cards.map { HandCardObservation(null, null) }, true, s.top())
                s.state("visible button cannot finish", s.base + s.top().rank, 0)
                s.empty()
                s.empty()
                s.state("final disappearance confirms saved hand", s.base + s.ranks, 1)
            }
        }

        val (id, source) = multi.entries.first().let { it.key to it.value }
        for (auto in listOf(false, true)) {
            val mode = if (auto) "auto" else "manual"
            fun start(name: String) = Scenario("$id-$name-$mode", source, auto).also { it.arm() }
            val duplicateCards = listOf(requireNotNull(source.hand)[0], source.hand!![0].let { card ->
                card.copy(suit = Suit.entries.first { it != card.suit })
            }, source.hand!!.last())
            val duplicate = Scenario("$id-duplicate-ranks-$mode", source.copy(hand = duplicateCards), auto,
                "explicit_synthetic_duplicate_hand_controlled_transition")
            duplicate.arm()
            duplicate.send(duplicate.cards.drop(1), false, duplicate.top())
            repeat(2) { duplicate.send(duplicate.cards.takeLast(1), false, duplicate.top(1)) }
            repeat(2) { duplicate.empty() }
            duplicate.state("each held copy counted once", duplicate.base + duplicate.ranks, 1)

            val persistent = start("persistent-button")
            persistent.send(null, true, persistent.top())
            repeat(2) { persistent.empty(button = true) }
            persistent.state("no actual button disappearance", persistent.base + persistent.top().rank, 0)

            val partial = start("never-empty")
            repeat(3) { partial.send(partial.afterTop, false, partial.top()) }
            partial.state("partial hand is not empty", partial.base + partial.top().rank, 0)

            for (boundary in listOf("gap", "reset", "banner", "animation", "expiry", "empty-pile", "weak-top", "unrelated-top")) {
                val s = start(boundary)
                val top = s.top()
                s.send(s.afterTop, false, top)
                val unrelated = CenterCard(Rank.TWO, Suit.CLUBS, x = top.x + .4f, y = top.y,
                    corroborated = true, faceBits = 0x3333ffffL, cornerBits = 0x3333ffffL)
                var seen = s.base + top.rank
                when (boundary) {
                    "gap" -> s.events.invalidate()
                    "reset" -> s.events.reset()
                    "banner" -> s.send(null, false, null, banner = null)
                    "animation" -> s.send(null, null, null, animation = true)
                    "expiry" -> s.send(emptyList(), false, null, advance = 3101)
                    "empty-pile" -> s.send(emptyList(), false, null, emptyPile = true)
                    "weak-top" -> s.send(emptyList(), false, unrelated.copy(corroborated = false))
                    "unrelated-top" -> {
                        s.send(emptyList(), false, unrelated)
                        seen = seen + unrelated.rank
                    }
                }
                repeat(3) { s.empty() }
                s.state("old association cannot survive $boundary", seen, 0)
            }
        }
    }
}
