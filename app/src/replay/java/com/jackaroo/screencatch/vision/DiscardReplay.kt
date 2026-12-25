package com.jackaroo.screencatch.vision

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.media.ImageReader
import android.os.SystemClock
import com.jackaroo.screencatch.domain.DeckTrackerImpl
import com.jackaroo.screencatch.model.CenterCard
import com.jackaroo.screencatch.model.AutoClickTarget
import com.jackaroo.screencatch.model.FrameReading
import com.jackaroo.screencatch.model.HandCardObservation
import com.jackaroo.screencatch.model.IDeckTracker
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.RoiBox
import com.jackaroo.screencatch.model.Suit
import org.json.JSONObject
import java.io.File

/** Saved images establish readings; explicitly synthetic transitions exercise the event ledger. */
internal fun runDiscardReplay(
    instrumentation: Instrumentation,
    reader: FaceReader,
    report: (String) -> Unit,
): Pair<Int, Int> {
    val root = File(instrumentation.targetContext.filesDir, "discard-all")
    val manifest = JSONObject(File(root, "manifest.json").readText())
    val output = File(instrumentation.targetContext.filesDir, "discard-${System.currentTimeMillis()}")
    check(output.mkdirs())
    report("DISCARD_ARTIFACTS files/${output.name}")
    var checked = 0
    var failed = 0
    val lines = mutableListOf<String>()
    fun verify(name: String, expected: Any?, actual: Any?) {
        checked++
        val ok = expected == actual
        val line = "${if (ok) "OK" else "FAIL"} $name expected=$expected got=$actual"
        lines.add(line)
        if (!ok) failed++
        report(line)
    }
    val originals = manifest.getJSONArray("originals")
    val expectedOriginals = (0 until originals.length()).map { originals.getString(it) }.toSet()
    val actualOriginals = instrumentation.targetContext.dataDir.listFiles().orEmpty().filter {
        it.isFile && it.extension.lowercase() in setOf("jpg", "png")
    }.map { it.name }.toSet()
    verify("ordinary fixture inventory unchanged", expectedOriginals, actualOriginals)
    val week = manifest.getJSONArray("week")
    var positives = 0
    var negatives = 0
    for (i in 0 until week.length() + originals.length()) {
        val entry = if (i < week.length()) week.getJSONObject(i) else null
        val file = if (entry != null) File(root, entry.getString("file"))
            else File(instrumentation.targetContext.dataDir, originals.getString(i - week.length()))
        val image = requireNotNull(BitmapFactory.decodeFile(file.path)) { file.name }
        try {
            val hand = image.discardCapture().first
            val actual = hand.discardButtonBounds() != null
            val expected = entry?.getBoolean("button") ?: false
            verify("button ${file.name}", expected, actual)
            if (expected) positives++ else negatives++
        } finally { image.recycle() }
    }
    report("DISCARD DETECTOR $positives positive, $negatives negative saved images")
    val readings = linkedMapOf<String, FrameReading>()
    val clickTargets = linkedMapOf<String, AutoClickTarget>()
    val animations = mutableMapOf<String, Boolean>()
    val goldens = manifest.getJSONArray("golden")
    File(output, "readings.csv").bufferedWriter().use { csv ->
        csv.appendLine("fixture,repeat,button,animation,hand,handSuits,handCornerBits,center,centerSuit,centerCornerBits,centerFaceBits,corroborated,latencyMs,error")
        for (i in 0 until goldens.length()) {
            val fixture = goldens.getJSONObject(i)
            val id = fixture.getString("id")
            val expected = fixture.getJSONObject("expected")
            try {
            val source = requireNotNull(BitmapFactory.decodeFile(File(root, fixture.getString("file")).path))
            var previous: FrameReading? = null
            try {
                repeat(2) { repeat ->
                    val (hand, center) = source.discardCapture()
                    val button = hand.discardButtonBounds()
                    if (button != null) clickTargets[id] = AutoClickTarget(
                        hand.left + (button[0] + button[2]) / 2f,
                        hand.top + (button[1] + button[3]) / 2f,
                        0L, source.width, source.height,
                    )
                    val start = SystemClock.elapsedRealtime()
                    val reading = reader.readFrame(hand, center, 1_000L + i * 700L + repeat * 350L, button)
                    val elapsed = SystemClock.elapsedRealtime() - start
                    val animation = hand.hasDealAnimation(button, center)
                    animations[id] = animation
                    readings[id] = reading
                    val row = reading.hand
                    csv.appendLine(listOf(id, repeat, reading.discardAllVisible, animation,
                        row?.joinToString("|") { it.rank.toString() }, row?.joinToString("|") { it.suit.toString() },
                        row?.joinToString("|") { it.cornerBits.toULong().toString(16) }, reading.center?.rank,
                        reading.center?.suit, reading.center?.cornerBits?.toULong()?.toString(16),
                        reading.center?.faceBits?.toULong()?.toString(16), reading.center?.corroborated,
                        elapsed, "").joinToString(",") { it?.toString() ?: "!" })
                    csv.flush()
                    verify("$id repeat=$repeat reliable button state",
                        if (expected.getString("hand_status") == "unknown") null else expected.getBoolean("discard_all_button"),
                        reading.discardAllVisible)
                    if (expected.getString("hand_status") == "known") {
                        val cards = expected.getJSONArray("hand")
                        val ranks = (0 until cards.length()).map { cards.getJSONObject(it).getString("rank") }
                        val suits = (0 until cards.length()).map { cards.getJSONObject(it).getString("suit") }
                        verify("$id repeat=$repeat hand ranks", ranks, row?.map { it.rank?.name })
                        verify("$id repeat=$repeat hand suits", suits, row?.map { it.suit?.name })
                        verify("$id repeat=$repeat usable hand corners", true, row?.all { it.cornerBits != 0L } == true)
                    } else {
                        verify("$id animation detected", true, animation)
                        val ledger = DiscardLedger()
                        val events = FrameEvents(ledger)
                        repeat(2) { n ->
                            val time = 1_000L + n * 350
                            events.frame(reading.copy(center = reading.center?.copy(capturedAtMs = time)), time,
                                dealAnimation = animation)
                        }
                        verify("$id animation publishes no hand dots", emptySet<Rank>(), ledger.tracker.state.value.handRanks)
                        verify("$id animation keeps remaining", 52, ledger.tracker.state.value.totalLeft)
                    }
                    when (expected.getString("center_status")) {
                        "known" -> {
                            val card = expected.getJSONObject("center_card")
                            verify("$id repeat=$repeat center rank", card.getString("rank"), reading.center?.rank?.name)
                            verify("$id repeat=$repeat center suit", card.getString("suit"), reading.center?.suit?.name)
                            verify("$id repeat=$repeat usable center corner", true, reading.center?.cornerBits?.let { it != 0L } == true)
                        }
                        "empty" -> verify("$id repeat=$repeat empty center", null, reading.center)
                        // Unknown labels in the source are not invented center-card expectations.
                        else -> report("DISCARD UNKNOWN CENTER $id actual=${reading.center}")
                    }
                    if (previous != null) verify("$id repeated physical hand", previous!!.hand, row)
                    previous = reading
                    if (repeat == 0) {
                        hand.saveDiscardArea(File(output, "$id-hand.png"))
                        center.saveDiscardArea(File(output, "$id-center.png"))
                    }
                    report("DISCARD READ $id repeat=$repeat hand=$row center=${reading.center} button=${reading.discardAllVisible} animation=$animation latency=${elapsed}ms")
                }
            } finally { source.recycle() }
            } catch (e: Throwable) {
                verify("$id golden exception", "none", e.stackTraceToString())
                csv.appendLine((listOf(id) + List(12) { "" } + e.javaClass.simpleName).joinToString(","))
                csv.flush()
            }
        }
    }
    val fiveImage = requireNotNull(BitmapFactory.decodeFile(File(instrumentation.targetContext.dataDir,
        "Screenshot_20261217_200746_WePlay.jpg").path))
    try {
        val (hand, center) = fiveImage.discardCapture()
        val five = reader.readFrame(hand, center, 15_000L)
        readings["five"] = five
        verify("R3 source physical five ranks", listOf(Rank.FIVE, Rank.TEN, Rank.KING, Rank.EIGHT, Rank.ACE),
            five.hand?.map { it.rank })
        val animation = readings["20261222_113909"]
        if (animation != null) {
            val ledger = DiscardLedger()
            val events = FrameEvents(ledger)
            repeat(2) { n -> events.frame(animation, 1_000L + n * 350,
                dealAnimation = animations["20261222_113909"] == true) }
            events.frame(five, 1_700L)
            verify("animation cannot activate a hand before the real initial five", 3, ledger.tracker.state.value.round)
        }
    } finally { fiveImage.recycle() }
    try {
        verifyRenderedDiscardCorners(root, output, reader, readings, goldens, ::verify, report)
    } catch (e: Throwable) {
        verify("synthetic pixel render exception", "none", e.stackTraceToString())
    }
    try {
        verifyDiscardTransitions(readings, ::verify, report)
    } catch (e: Throwable) {
        verify("synthetic scenario exception", "none", e.stackTraceToString())
    }
    try {
        verifyAutoClicks(readings, clickTargets, animations, output, ::verify)
    } catch (e: Throwable) {
        verify("autoclick saved-frame readiness exception", "none", e.stackTraceToString())
    }
    try {
        verifyDiscardFixes(readings, clickTargets, output, ::verify)
    } catch (e: Throwable) {
        verify("whole-hand discard fix replay exception", "none", e.stackTraceToString())
    }
    File(output, "checks.txt").writeText(lines.joinToString("\n"))
    report("DISCARD SUMMARY checks=$checked failures=$failed; no saved post-press sequence is claimed")
    return checked to failed
}

/** Real saved card pixels are rendered into an empty saved pile; this is not a real play. */
private fun verifyRenderedDiscardCorners(
    root: File,
    output: File,
    reader: FaceReader,
    saved: Map<String, FrameReading>,
    goldens: org.json.JSONArray,
    verify: (String, Any?, Any?) -> Unit,
    report: (String) -> Unit,
) {
    report("SYNTHETIC PIXEL COMPOSITE: actual saved hand corner plus an independently labelled same-rank body donor; neutral paper brightened, corner ink preserved, saved empty wood background; no real post-press image.")
    val background = requireNotNull(BitmapFactory.decodeFile(File(root, "week/Screenshot_20261221_154214_WePlay.jpg").path))
    val wood = try { background.discardCapture().second } finally { background.recycle() }
    var timestamp = 100_000L
    var renderedCount = 0
    val associatedHands = mutableSetOf<String>()
    val donorSources = mapOf(
        Rank.SIX to ("20261218_090611" to 0), Rank.FOUR to ("20261218_091044" to 2),
        Rank.THREE to ("20261217_182812" to 1), Rank.JACK to ("20261217_182812" to 0),
        Rank.KING to ("20261217_083235" to 0), Rank.SEVEN to ("20261218_015622" to 0),
        Rank.NINE to ("20261218_091334" to 0), Rank.EIGHT to ("20261218_091334" to 1),
    )
    val donorPixels = donorSources.mapValues { (rank, donor) ->
        val bitmap = requireNotNull(BitmapFactory.decodeFile(File(instrumentationDataDir(root),
            "Screenshot_${donor.first}_WePlay.jpg").path))
        val (area, center) = try { bitmap.discardCapture() } finally { bitmap.recycle() }
        val rect = requireNotNull(handSlots(area, center))[donor.second]
        val read = reader.readFrame(area, center, timestamp).hand?.getOrNull(donor.second)?.rank
        verify("SYNTHETIC body donor ${donor.first} slot=${donor.second}", rank, read)
        IntArray(100 * 142) { index ->
            val x = rect.left + (index % 100) * rect.width() / 100
            val y = rect.top + (index / 100) * rect.height() / 142
            if (x in 0 until area.width && y in 0 until area.height) area.pixels[y * area.width + x] else Color.WHITE
        }
    }
    File(output, "rendered-corners.csv").bufferedWriter().use { csv ->
        csv.appendLine("fixture,slot,rotation,expectedRank,actualRank,expectedSuit,actualSuit,handCornerBits,centerCornerBits,hamming,intersection,union,commits,total,donor,compatible,error")
        for (id in listOf("20261221_142056", "20261221_144849", "20261221_154214", "20261221_203208", "20261222_113904")) {
            val source = requireNotNull(saved[id])
            val image = requireNotNull(BitmapFactory.decodeFile(File(root, "week/Screenshot_${id}_WePlay.jpg").path))
            val (hand, pile) = try { image.discardCapture() } finally { image.recycle() }
            val button = hand.discardButtonBounds()
            val slots = handSlots(hand, pile, button).orEmpty()
            val truth = (0 until goldens.length()).map { goldens.getJSONObject(it) }
                .first { it.getString("id") == id }.getJSONObject("expected").getJSONArray("hand")
            for ((slot, rect) in slots.withIndex()) for (angle in listOf(0, 17)) {
                val held = source.hand?.getOrNull(slot) ?: continue
                val expected = held.copy(rank = Rank.valueOf(truth.getJSONObject(slot).getString("rank")),
                    suit = Suit.valueOf(truth.getJSONObject(slot).getString("suit")))
                // This exact neutral-card pose has 13/18 shared bits, below the 75% guard.
                val ambiguous = id == "20261221_203208" && slot == 1 && angle == 0
                // These fixed composites retain a readable rank but an unknown center suit.
                val unknownSuit = id == "20261221_142056" && slot == 0
                renderedCount++
                try {
                val facePixels = IntArray(rect.width() * rect.height()) { index ->
                    val x = rect.left + index % rect.width()
                    val y = rect.top + index / rect.width()
                    val u = index % rect.width() * 100 / rect.width()
                    val v = index / rect.width() * 142 / rect.height()
                    val actualCorner = u < 36 && v < (if (ambiguous) 45 else 52) &&
                        x in 0 until hand.width && y in 0 until hand.height &&
                        !(button != null && x in button[0] until button[2] && y in button[1] until button[3])
                    val color = if (actualCorner) hand.pixels[y * hand.width + x]
                        else if (ambiguous) Color.WHITE
                        else requireNotNull(donorPixels[expected.rank])[v * 100 + u]
                    color.let { pixel ->
                        val r = pixel ushr 16 and 255
                        val g = pixel ushr 8 and 255
                        val b = pixel and 255
                        val low = minOf(r, g, b)
                        if (low > 130 && maxOf(r, g, b) - low < 42) Color.WHITE else pixel
                    }
                }
                val face = Bitmap.createBitmap(facePixels, rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
                val rendered = Bitmap.createBitmap(wood.width, wood.height, Bitmap.Config.ARGB_8888)
                rendered.setPixels(wood.pixels, 0, wood.width, 0, 0, wood.width, wood.height)
                val unit = wood.screenWidth * .00138f
                val cx = wood.width / 2f
                val cy = wood.height / 2f
                Canvas(rendered).apply {
                    rotate(angle.toFloat(), cx, cy)
                    drawBitmap(face, Rect(0, 0, face.width, face.height),
                        RectF(cx - 50 * unit, cy - 71 * unit, cx + 50 * unit, cy + 71 * unit),
                        Paint(Paint.FILTER_BITMAP_FLAG))
                }
                face.recycle()
                val pixels = IntArray(rendered.width * rendered.height)
                rendered.getPixels(pixels, 0, rendered.width, 0, 0, rendered.width, rendered.height)
                File(output, "$id-slot$slot-turn$angle.png").outputStream().use { rendered.compress(Bitmap.CompressFormat.PNG, 100, it) }
                rendered.recycle()
                val centerArea = CardArea(pixels, wood.width, wood.height, wood.screenWidth, wood.left, wood.top)
                val located = CenterFace(pixels, wood.width, wood.height, wood.screenWidth).locate()
                if (located != null) {
                    val diagnostic = Bitmap.createBitmap(110, 200, Bitmap.Config.ARGB_8888)
                    Canvas(diagnostic).apply { drawColor(Color.WHITE); located.draw(this, 0, Paint()) }
                    File(output, "$id-slot$slot-turn$angle-normalized.png").outputStream().use {
                        diagnostic.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    diagnostic.recycle()
                }
                timestamp += 350
                val top = reader.readFrame(null, centerArea, timestamp).center
                val bits = top?.cornerBits ?: 0L
                val hamming = java.lang.Long.bitCount(expected.cornerBits xor bits)
                val intersection = java.lang.Long.bitCount(expected.cornerBits and bits)
                val union = java.lang.Long.bitCount(expected.cornerBits or bits)
                val tag = "SYNTHETIC PIXELS $id slot=$slot angle=$angle"
                val compatible = expected.cornerBits != 0L && bits != 0L && hamming <= 6 && intersection * 4 >= union * 3
                val handSize = source.hand.size
                verify("$tag rank", expected.rank, top?.rank)
                if (handSize > 1) verify("$tag suit", if (unknownSuit) null else expected.suit, top?.suit)
                if (handSize > 1) verify("$tag ${if (ambiguous) "declared ambiguous" else "known positive"} normalized corners", !ambiguous, compatible)
                else verify("$tag ordinary single-card center corner", true, bits != 0L)
                val ledger = DiscardLedger()
                val events = FrameEvents(ledger)
                repeat(2) {
                    timestamp += 350
                    events.frame(source.copy(center = source.center?.copy(capturedAtMs = timestamp)), timestamp)
                }
                repeat(2) {
                    timestamp += 350
                    events.frame(FrameReading(emptyList(), top?.copy(capturedAtMs = timestamp), false), timestamp)
                }
                val fallback = ambiguous || unknownSuit
                val committed = handSize > 1 && !fallback
                verify("$tag ${if (fallback) "declared fallback" else "associated"} event commits", if (committed) 1 else 0, ledger.discarded.size)
                verify("$tag event total", 52 - (if (committed) handSize else if (top != null) 1 else 0) - if (source.center != null) 1 else 0,
                    ledger.tracker.state.value.totalLeft)
                if (ledger.discarded.size == 1 && compatible && top?.rank == expected.rank && top?.suit == expected.suit)
                    associatedHands.add(id)
                csv.appendLine(listOf(id, slot, angle, expected.rank, top?.rank, expected.suit, top?.suit,
                    expected.cornerBits.toULong().toString(16), bits.toULong().toString(16), hamming,
                    intersection, union, ledger.discarded.size, ledger.tracker.state.value.totalLeft,
                    if (ambiguous) "neutral-ambiguous" else donorSources[expected.rank]?.let { "${it.first}:${it.second}" }, compatible, "").joinToString(","))
                csv.flush()
                if (fallback && top != null) {
                    verify("$tag ordinary copy exactly once", 3, ledger.tracker.state.value.remaining[expected.rank])
                    timestamp += 350
                    val intervening = top.copy(rank = Rank.TEN, suit = Suit.CLUBS, corroborated = true,
                        faceBits = 0x55abcdef1L, capturedAtMs = timestamp)
                    events.frame(FrameReading(emptyList(), intervening, false), timestamp)
                    val next = top.copy(suit = if (top.suit == Suit.HEARTS) Suit.SPADES else Suit.HEARTS,
                        x = top.x + .4f, faceBits = top.faceBits.inv())
                    repeat(2) {
                        timestamp += 350
                        events.frame(FrameReading(emptyList(), next.copy(capturedAtMs = timestamp), false), timestamp)
                    }
                    verify("$tag later distinguishable same-rank play", 2, ledger.tracker.state.value.remaining[expected.rank])
                    verify("$tag intervening distinct play", 3, ledger.tracker.state.value.remaining[Rank.TEN])
                    verify("$tag no whole-hand debt", 0, ledger.discarded.size)
                    verify("$tag later play total", 49 - if (source.center != null) 1 else 0, ledger.tracker.state.value.totalLeft)
                }
                report("$tag located=${located != null} locatedSuit=${located?.suit()} cornerInk=${located?.cornerInk} " +
                    "handBits=${expected.cornerBits.toULong().toString(16)} locatedBits=${located?.cornerFingerprint()?.toULong()?.toString(16)} " +
                    "center=$top hamming=$hamming intersection=$intersection/$union")
                } catch (e: Throwable) {
                    verify("SYNTHETIC PIXELS $id slot=$slot angle=$angle exception", "none", e.stackTraceToString())
                    csv.appendLine((listOf(id, slot.toString(), angle.toString()) + List(13) { "" } +
                        e.javaClass.simpleName).joinToString(","))
                    csv.flush()
                }
            }
        }
    }
    verify("SYNTHETIC PIXELS all twelve saved hand cards at two angles", 24, renderedCount)
    for (id in listOf("20261221_142056", "20261221_154214", "20261221_203208"))
        verify("SYNTHETIC PIXELS $id must confirm a real-pixel whole-hand discard", true, id in associatedHands)
}

private fun instrumentationDataDir(root: File): File = requireNotNull(root.parentFile?.parentFile)

private class DiscardLedger(val tracker: DeckTrackerImpl = DeckTrackerImpl()) : IDeckTracker by tracker {
    val discarded = mutableListOf<List<Rank>>()
    override fun onHandDiscarded(cards: List<Rank>) {
        discarded.add(cards.toList())
        tracker.onHandDiscarded(cards)
    }
}

private fun verifyDiscardTransitions(
    saved: Map<String, FrameReading>,
    verify: (String, Any?, Any?) -> Unit,
    report: (String) -> Unit,
) {
    report("SYNTHETIC TRANSITIONS: actual saved hand observations; center events reuse their rank, suit and corner bits at simulated 350ms. They are not photographs of a discard result.")
    var time = 20_000L
    class Scenario(val label: String, val source: FrameReading) {
        val ledger = DiscardLedger()
        val events = FrameEvents(ledger)
        val tracker get() = ledger.tracker
        val base get() = source.center?.let { listOf(it.rank) }.orEmpty()
        fun send(row: List<HandCardObservation>? = source.hand, button: Boolean? = true,
                 card: CenterCard? = source.center, animation: Boolean = false) {
            time += 350
            events.frame(FrameReading(row, card?.copy(capturedAtMs = time), button), time,
                boardVisible = true, dealAnimation = animation)
        }
        fun arm(row: List<HandCardObservation>? = source.hand, button: Boolean? = true) {
            repeat(2) { send(row, button) }
        }
        fun empty(card: CenterCard? = null, button: Boolean? = false) = send(emptyList(), button, card)
        fun top(index: Int = 0, pose: Float = 0f): CenterCard {
            val held = requireNotNull(source.hand)[index]
            return CenterCard(requireNotNull(held.rank), requireNotNull(held.suit), x = pose,
                corroborated = true, faceBits = 0x555555L xor (index.toLong() shl 40), cornerBits = held.cornerBits)
        }
        fun state(tag: String, ranks: List<Rank>) {
            verify("SYNTHETIC $label $tag total", 52 - ranks.size, tracker.state.value.totalLeft)
            verify("SYNTHETIC $label $tag per rank", Rank.values().associateWith { 4 - ranks.count { r -> r == it } },
                tracker.state.value.remaining)
        }
        fun count(tag: String, number: Int) = verify("SYNTHETIC $label $tag commits", number, ledger.discarded.size)
    }
    fun required(id: String): FrameReading? {
        val frame = saved[id]
        val reliable = frame?.hand?.all { it.rank != null && it.suit != null && it.cornerBits != 0L } == true
        verify("SYNTHETIC $id physical source prerequisite", true, reliable)
        return frame.takeIf { reliable }
    }
    for (id in listOf("20261221_142056", "20261221_154214", "20261221_203208", "20261221_144849", "20261222_113904")) {
        val s = Scenario(id, required(id) ?: continue)
        val hand = requireNotNull(s.source.hand).map { requireNotNull(it.rank) }
        s.arm()
        s.state("button alone", s.base)
        s.count("button alone", 0)
        val top = s.top()
        s.empty(top)
        s.state("first empty ordinary top only", s.base +
            if (s.source.center?.rank == top.rank) emptyList() else listOf(top.rank))
        s.count("first empty", 0)
        s.empty(top)
        s.state("second empty", s.base + hand)
        s.count("confirmed", if (hand.size > 1) 1 else 0)
        repeat(3) { s.empty(top) }
        s.state("lingering resulting top", s.base + hand)
        val next = top.copy(suit = if (top.suit == Suit.HEARTS) Suit.CLUBS else Suit.HEARTS,
            faceBits = top.faceBits.inv(), cornerBits = top.cornerBits.inv())
        repeat(2) { s.empty(next) }
        s.state("later distinguishable play of same rank", s.base + hand + top.rank)
    }
    val multi = required("20261221_142056") ?: return
    val originalHand = requireNotNull(multi.hand)
    val handRanks = originalHand.map { requireNotNull(it.rank) }
    run {
        val s = Scenario("multiple accepted center credits", multi)
        s.arm(); s.empty(s.top(0)); s.empty(s.top(1))
        s.state("all copies once", s.base + handRanks)
        verify("SYNTHETIC multiple credits remainder", handRanks.drop(2), s.ledger.discarded.singleOrNull())
    }
    run {
        val s = Scenario("delayed associated top", multi)
        s.arm(); repeat(2) { s.empty() }; s.count("no associated top", 0)
        s.state("waiting", s.base)
        repeat(2) { s.empty(s.top()) }
        s.state("associated top arrives", s.base + handRanks); s.count("associated top arrives", 1)
    }
    run {
        val source = required("20261221_203208")
        val s = Scenario("old center has held rank", source ?: return@run)
        s.arm(); repeat(2) { s.empty(s.source.center) }; s.count("old top not associated", 0)
        s.state("old top only", s.base)
        repeat(2) { s.empty(s.top()) }
        s.state("new physical top", s.base + requireNotNull(s.source.hand).map { requireNotNull(it.rank) })
        s.count("new physical top", 1)
    }
    run {
        val first = originalHand.first()
        val repeated = originalHand.toMutableList().apply { this[1] = first.copy(suit = Suit.HEARTS, cornerBits = first.cornerBits.inv()) }
        val s = Scenario("controlled duplicate rank", multi.copy(hand = repeated))
        s.arm(); repeat(2) { s.empty(s.top(1)) }
        s.state("both repeated ranks counted", s.base + repeated.map { requireNotNull(it.rank) })
        verify("SYNTHETIC duplicate preserved in remainder", listOf(first.rank, originalHand[2].rank, originalHand[3].rank), s.ledger.discarded.singleOrNull())
    }
    for ((label, changed) in listOf(
        "unknown rank" to originalHand.mapIndexed { i, c -> if (i == 1) c.copy(rank = null) else c },
        "unknown suit" to originalHand.mapIndexed { i, c -> if (i == 1) c.copy(suit = null) else c },
        "unknown corner bits" to originalHand.mapIndexed { i, c -> if (i == 1) c.copy(cornerBits = 0L) else c },
    )) {
        val s = Scenario(label, multi)
        s.arm(changed); repeat(2) { s.empty(s.top()) }
        s.state("ordinary top fallback", s.base + s.top().rank); s.count("incomplete evidence", 0)
    }
    for (control in listOf<Boolean?>(null, false)) {
        val s = Scenario("unconfirmed button $control", multi)
        s.arm(button = control); repeat(2) { s.empty(s.top()) }
        s.state("ordinary top fallback", s.base + s.top().rank); s.count("no arm", 0)
    }
    run {
        val s = Scenario("unknown button after arm", multi)
        s.arm(); repeat(2) { s.empty(s.top(), null) }
        s.state("ordinary top fallback", s.base + s.top().rank); s.count("unknown disappearance", 0)
    }
    for (unknown in listOf("suit", "corner")) {
        val s = Scenario("unassociated top $unknown", multi)
        s.arm()
        val top = if (unknown == "suit") s.top().copy(suit = null) else s.top().copy(cornerBits = 0L)
        repeat(2) { s.empty(top) }
        s.state("ordinary top fallback", s.base + top.rank); s.count("missing physical evidence", 0)
    }
    run {
        val s = Scenario("latest top is not associated", multi)
        s.arm(); s.empty(s.top())
        val unrelated = s.top().copy(rank = Rank.TEN, suit = Suit.HEARTS, cornerBits = 0x12345678L)
        s.empty(unrelated)
        s.state("both ordinary plays", s.base + listOf(s.top().rank, unrelated.rank))
        s.count("older associated event is not resulting top", 0)
        repeat(2) { s.empty(s.top(1)) }
        s.state("later matching rank stays ordinary", s.base + listOf(s.top().rank, unrelated.rank, s.top(1).rank))
        s.count("unrelated event permanently cancelled candidate", 0)
    }
    run {
        val s = Scenario("one held copy cannot credit two center events", multi)
        s.arm()
        val shorter = originalHand.drop(1)
        val first = s.top()
        s.send(shorter, false, first)
        val distinct = first.copy(x = .5f, faceBits = first.faceBits.inv())
        repeat(2) { s.send(shorter, false, distinct) }
        repeat(2) { s.empty(s.top(1)) }
        s.state("every ordinary event retained", s.base + listOf(first.rank, distinct.rank, s.top(1).rank))
        s.count("excess event cancels whole-hand candidate", 0)
    }
    run {
        val s = Scenario("interrupted empty hand", multi)
        s.arm(); s.empty(s.top()); s.send(null, false, s.top()); s.empty(s.top())
        s.state("one reliable empty after interruption", s.base + s.top().rank)
        s.count("two consecutive empty frames required", 0)
    }
    run {
        val s = Scenario("button disappears while hand remains", multi)
        s.arm(); repeat(2) { s.send(button = false) }
        s.state("no empty transition", s.base); s.count("no empty transition", 0)
    }
    for (cancel in listOf("returning hand", "new deal animation", "calibration", "changed ROI", "queue gap", "stop", "reset")) {
        val s = Scenario("cancel $cancel", multi)
        s.arm(); repeat(2) { s.empty() }
        when (cancel) {
            "returning hand" -> s.send(button = false)
            "new deal animation" -> s.send(null, false, null, animation = true)
            "reset" -> { s.events.reset(); s.tracker.resetAll() }
            else -> s.events.invalidate()
        }
        repeat(2) { s.empty(s.top()) }
        s.count("late top cannot commit", 0)
        s.state("ordinary later top", (if (cancel == "reset") emptyList() else s.base) + s.top().rank)
    }
    run {
        val s = Scenario("R3 discard then new cycle", multi)
        s.send(requireNotNull(saved["five"]?.hand), false, null)
        s.arm(); repeat(2) { s.empty(s.top()) }
        verify("SYNTHETIC R3 discard keeps round", 3, s.tracker.state.value.round)
        val newHand = originalHand.mapIndexed { i, c -> c.copy(rank = Rank.values()[i]) }
        repeat(2) { s.send(newHand, false, s.top()) }
        verify("SYNTHETIC next deal starts R1", 1, s.tracker.state.value.round)
        verify("SYNTHETIC next deal restores 52", 52, s.tracker.state.value.totalLeft)
        repeat(2) { s.send(newHand, false, s.top()) }
        verify("SYNTHETIC lingering old top after new cycle", 52, s.tracker.state.value.totalLeft)
        val next = s.top().copy(rank = Rank.TEN, suit = Suit.CLUBS, faceBits = 0x3abcdef123L)
        repeat(2) { s.send(newHand, false, next) }
        verify("SYNTHETIC new rank in new cycle", 51, s.tracker.state.value.totalLeft)
        s.count("only original discard committed", 1)
    }
    run {
        val source = required("20261222_113904")
        val s = Scenario("real five-second pair is not a discard result", source ?: return@run)
        s.arm()
        val animation = requireNotNull(saved["20261222_113909"])
        repeat(2) { s.send(animation.hand, animation.discardAllVisible, animation.center, animation = true) }
        s.count("new deal cancels", 0)
        s.state("no invented nine top", s.base)
    }
}

private fun Bitmap.discardCapture(): Pair<CardArea, CardArea> {
    ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).use { images ->
        val canvas = images.surface.lockCanvas(null)
        canvas.drawBitmap(this, 0f, 0f, null)
        images.surface.unlockCanvasAndPost(canvas)
        return requireNotNull(images.acquireLatestImage()).use {
            it.crop(RoiBox(.04f, .70f, .96f, .85f)) to
                it.crop(RoiBox(.3564815f, .28333333f, .6675926f, .46458334f))
        }
    }
}

private fun CardArea.saveDiscardArea(file: File) {
    val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    finally { bitmap.recycle() }
}
