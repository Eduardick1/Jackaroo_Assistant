package com.jackaroo.screencatch.vision

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.SystemClock
import com.jackaroo.screencatch.domain.DeckTrackerImpl
import com.jackaroo.screencatch.model.CenterCard
import com.jackaroo.screencatch.model.FrameReading
import com.jackaroo.screencatch.model.HandCardObservation
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.RoiBox
import com.jackaroo.screencatch.model.Suit
import org.json.JSONObject
import java.io.File

/** Saved stills establish pixels; all timing below is synthetic. No capture grant or gesture. */
internal fun runTenBannerReplay(
    instrumentation: Instrumentation,
    reader: FaceReader,
    report: (String) -> Unit,
): Pair<Int, Int> {
    val context = instrumentation.targetContext
    val root = File(context.filesDir, "ten-banner")
    val manifest = JSONObject(File(root, "manifest.json").readText())
    val output = File(context.filesDir, "ten-banner-${System.currentTimeMillis()}")
    check(output.mkdirs())
    report("TEN_BANNER_ARTIFACTS files/${output.name}")
    var checked = 0
    var failed = 0
    val lines = mutableListOf<String>()
    fun verify(name: String, expected: Any?, actual: Any?) {
        checked++
        val ok = expected == actual
        if (!ok) failed++
        val line = "${if (ok) "OK" else "FAIL"} $name expected=$expected got=$actual"
        lines += line
        report(line)
    }
    val originals = manifest.getJSONArray("originals")
    val originalNames = (0 until originals.length()).map { originals.getJSONObject(it).getString("file") }.toSet()
    val installedOriginals = context.dataDir.listFiles().orEmpty().filter {
        it.isFile && it.extension.lowercase() in setOf("jpg", "png")
    }.map { it.name }.toSet()
    verify("ordinary fixture inventory unchanged", originalNames, installedOriginals)
    val boxes = manifest.getJSONObject("center_rois")
    val zones = listOf("phone", "default", "legacy").map { name ->
        val box = boxes.getJSONArray(name)
        name to RoiBox(box.getDouble(0).toFloat(), box.getDouble(1).toFloat(),
            box.getDouble(2).toFloat(), box.getDouble(3).toFloat())
    }
    val week = manifest.getJSONArray("week")
    var positiveReadings = 0
    File(output, "detector.csv").bufferedWriter().use { detections ->
        File(output, "readings.csv").bufferedWriter().use { readings ->
            detections.appendLine("fixture,roi,expectedBanner,actualBanner,error")
            readings.appendLine("fixture,roi,actualBanner,centerRank,centerSuit,corroborated,faceBits,cornerBits,tenRemaining,totalRemaining,latencyMs,error")
            for (index in 0 until week.length() + originals.length()) {
                val weekly = index < week.length()
                val entry = if (weekly) week.getJSONObject(index) else originals.getJSONObject(index - week.length())
                val source = if (weekly) File(root, entry.getString("file")) else File(context.dataDir, entry.getString("file"))
                val fixture = "${if (weekly) "week" else "original"}/${source.name}"
                val expected = entry.getBoolean("ten_discard_banner")
                try {
                    val image = requireNotNull(BitmapFactory.decodeFile(source.path)) { source.path }
                    try {
                        val areas = image.tenBannerCrops(zones.map { it.second })
                        for ((zoneIndex, area) in areas.withIndex()) {
                            val name = zones[zoneIndex].first
                            val detected = area.tenDiscardBanner()
                            detections.appendLine("$fixture,$name,$expected,$detected,")
                            verify("detector $fixture roi=$name", true,
                                if (expected) detected == true else detected != true)
                            if (!weekly || !expected) continue
                            val id = entry.getString("id")
                            val begin = SystemClock.elapsedRealtime()
                            val reading = reader.readFrame(null, area, 1_000L)
                            val elapsed = SystemClock.elapsedRealtime() - begin
                            verify("saved reading $id roi=$name preserves banner", true, reading.tenDiscardVisible)
                            val board = reading.center != null || area.onBoard()
                            verify("saved reading $id roi=$name actual board visible", true, board)
                            val tracker = DeckTrackerImpl()
                            val events = FrameEvents(tracker)
                            repeat(6) { step ->
                                val time = 1_000L + step * 350L
                                events.frame(reading.copy(hand = null, discardAllVisible = false,
                                    center = reading.center?.copy(capturedAtMs = time)), time,
                                    ranksRead = false, boardVisible = board)
                                verify("SYNTHETIC still repeat $id roi=$name step=$step Ten once", 3,
                                    tracker.state.value.remaining.getValue(Rank.TEN))
                            }
                            val card = reading.center
                            readings.appendLine(listOf(id, name, reading.tenDiscardVisible, card?.rank,
                                card?.suit, card?.corroborated, card?.faceBits?.toULong()?.toString(16),
                                card?.cornerBits?.toULong()?.toString(16),
                                tracker.state.value.remaining.getValue(Rank.TEN),
                                tracker.state.value.totalLeft, elapsed, "").joinToString(",") { it?.toString() ?: "null" })
                            area.saveTenBannerCrop(File(output, "$id-$name.png"))
                            positiveReadings++
                        }
                    } finally { image.recycle() }
                } catch (e: Throwable) {
                    verify("saved fixture $fixture exception", "none", e.stackTraceToString())
                    detections.appendLine("$fixture,exception,$expected,null,${e.javaClass.simpleName}")
                }
                detections.flush()
                readings.flush()
            }
        }
    }
    verify("seven positives across three ROIs read", 21, positiveReadings)
    try {
        verifyTenBannerSequences(::verify)
    } catch (e: Throwable) {
        verify("SYNTHETIC sequence exception", "none", e.stackTraceToString())
    }
    File(output, "checks.txt").writeText(lines.joinToString("\n"))
    report("TEN_BANNER SUMMARY checks=$checked failures=$failed; real stills, simulated transitions, no gestures")
    return checked to failed
}

private fun verifyTenBannerSequences(verify: (String, Any?, Any?) -> Unit) {
    val ten = CenterCard(Rank.TEN, Suit.CLUBS, x = 5f, y = 8f, corroborated = true,
        faceBits = 0x12345678L, cornerBits = 0x111222L)
    val two = CenterCard(Rank.TWO, Suit.DIAMONDS, x = 5f, y = 8f, corroborated = true,
        faceBits = 0x19876543L, cornerBits = 0x444555L)
    val three = two.copy(rank = Rank.THREE, suit = Suit.HEARTS, faceBits = 0x17777777L)
    class Scenario(val name: String) {
        val tracker = DeckTrackerImpl()
        val events = FrameEvents(tracker)
        var time = 650L
        fun send(
            banner: Boolean?, card: CenterCard? = null, board: Boolean = true, animation: Boolean = false,
            hand: List<HandCardObservation>? = null, button: Boolean? = false,
        ) {
            time += 350L
            events.frame(FrameReading(hand, card?.copy(capturedAtMs = time), button, banner), time,
                ranksRead = hand != null, boardVisible = board, dealAnimation = animation)
        }
        fun tenCount(copies: Int, stage: String) = verify("SYNTHETIC $name $stage", 4 - copies,
            tracker.state.value.remaining.getValue(Rank.TEN))
        fun rankCount(rank: Rank, copies: Int, stage: String) = verify("SYNTHETIC $name $stage", 4 - copies,
            tracker.state.value.remaining.getValue(rank))
    }
    run {
        val s = Scenario("simultaneous banner and Ten")
        repeat(6) { s.send(true, ten); s.tenCount(1, "repeat=$it") }
    }
    run {
        val s = Scenario("ordinary Ten before banner")
        s.send(false, ten); s.tenCount(1, "ordinary source")
        repeat(4) { s.send(true, ten); s.tenCount(1, "banner repeat=$it") }
    }
    run {
        val s = Scenario("banner before ordinary Ten")
        s.send(true); s.tenCount(1, "banner source")
        repeat(2) { s.send(true, ten) }
        repeat(3) { s.send(false, ten); s.tenCount(1, "ordinary settling=$it") }
    }
    run {
        val s = Scenario("unknown and invalidation retain appearance")
        s.send(true); s.send(null); s.events.invalidate()
        repeat(3) { s.send(true); s.tenCount(1, "same appearance=$it") }
        s.send(false); s.send(null); s.send(true)
        s.tenCount(1, "one absent observation is insufficient")
        s.send(false); s.send(false); s.send(true)
        s.tenCount(2, "two reliable absences permit another appearance")
    }
    run {
        val s = Scenario("old physical center cannot retire pending association")
        s.send(false, two)
        s.send(true, two); s.tenCount(1, "covered Ten counted")
        s.rankCount(Rank.TWO, 1, "old Two not counted twice")
        repeat(2) { s.send(true, ten) }
        s.tenCount(1, "later corresponding Ten binds")
    }
    run {
        val s = Scenario("late corresponding Ten after unknown and ROI interruption")
        s.send(true)
        repeat(10) { s.send(null) }
        s.time += 20_000L
        s.events.invalidate()
        repeat(2) { s.send(false) }
        repeat(2) { s.send(false, ten) }
        s.tenCount(1, "unknown elapsed time does not create another copy")
    }
    run {
        val s = Scenario("one-frame changed Ten suit at a fresh banner")
        s.send(false, ten)
        val next = ten.copy(suit = Suit.HEARTS, faceBits = 0x1eeeeeeeL, cornerBits = 0x444888L)
        s.send(true, next)
        s.tenCount(2, "strong different-suit frame establishes another Ten")
        s.send(false, two)
        s.tenCount(2, "next non-Ten cannot hide the one-frame Ten")
        s.rankCount(Rank.TWO, 1, "following physical card still counts")
    }
    run {
        val s = Scenario("old ordinary Ten cannot pay for a fresh banner without identity")
        s.send(false, ten)
        s.time += 10_000L
        s.send(true)
        s.tenCount(2, "old unclaimed event is outside the banner claim window")
    }
    run {
        val s = Scenario("old ordinary Ten can match the same physical face at a banner")
        s.send(false, ten)
        s.time += 10_000L
        s.send(true, ten)
        s.tenCount(1, "matching known suit and corner proves the same copy")
    }
    val held = listOf(
        HandCardObservation(Rank.TEN, Suit.CLUBS, ten.cornerBits),
        HandCardObservation(Rank.FIVE, Suit.SPADES, 0x777777L),
    )
    for (firstHandUnreadable in listOf(false, true)) {
        val s = Scenario("own held Ten is distinct from earlier banner unreadableFirst=$firstHandUnreadable")
        s.send(true, hand = held)
        repeat(2) { s.send(false, hand = held) }
        s.tenCount(1, "holding Ten after banner never subtracts it")
        s.rankCount(Rank.FIVE, 0, "holding Five never subtracts it")
        if (firstHandUnreadable) s.send(false, ten)
        repeat(2) { s.send(false, ten, hand = held.drop(1)) }
        s.tenCount(2, "physical held Ten departure is another play")
        s.rankCount(Rank.FIVE, 0, "unplayed Five stays uncounted")
        verify("SYNTHETIC ${s.name} exact total", 50, s.tracker.state.value.totalLeft)
    }
    run {
        val s = Scenario("whole-hand discard after a separate banner Ten")
        s.send(true, hand = held)
        repeat(2) { s.send(false, hand = held) }
        repeat(2) { s.send(false, hand = held, button = true) }
        s.tenCount(1, "button and held Ten do not count another copy")
        s.rankCount(Rank.FIVE, 0, "button and held Five do not count another copy")
        repeat(2) { s.send(false, ten, hand = emptyList(), button = false) }
        s.tenCount(2, "discarded held Ten is distinct from the banner")
        s.rankCount(Rank.FIVE, 1, "covered held Five counted once")
        verify("SYNTHETIC ${s.name} exact total", 49, s.tracker.state.value.totalLeft)
        repeat(3) { s.send(false, ten, hand = emptyList(), button = false) }
        verify("SYNTHETIC ${s.name} lingering top cannot repeat subtraction", 49,
            s.tracker.state.value.totalLeft)
    }
    run {
        val s = Scenario("a new non-Ten retires pending association")
        s.send(false, two); s.send(true, two)
        repeat(2) { s.send(true, three) }
        s.rankCount(Rank.THREE, 1, "new Three still counts during banner")
        repeat(2) { s.send(false, ten) }
        s.tenCount(2, "unrelated later Ten is not suppressed")
    }
    run {
        val s = Scenario("ordinary Ten and burned card before banner")
        s.send(false, ten); s.send(false, two)
        s.send(true, two)
        s.tenCount(1, "nearby already counted Ten supplies banner")
        s.rankCount(Rank.TWO, 1, "burned card counted once")
    }
    run {
        val s = Scenario("distinguishable repeat Ten during same banner")
        s.send(false, ten); s.send(true, ten)
        val other = ten.copy(suit = Suit.HEARTS, x = 5.4f, faceBits = 0x1eeeeeeeL)
        repeat(2) { s.send(true, other) }
        s.tenCount(2, "new physical copy remains a play")
    }
    run {
        val s = Scenario("same old top across separate banners")
        s.send(true, ten); repeat(2) { s.send(false, ten) }
        s.send(true, ten)
        s.tenCount(2, "already claimed old Ten cannot credit a new banner")
    }
    run {
        val s = Scenario("unknown board and animation")
        s.send(true, board = false); s.tenCount(0, "board absent")
        s.send(true, animation = true); s.tenCount(0, "deal animation")
        s.send(true); s.tenCount(1, "reliable banner")
        repeat(3) { s.send(false, board = false) }
        s.send(true); s.tenCount(1, "unknown board never rearms")
    }
    run {
        val s = Scenario("out of order absence cannot rearm")
        s.send(true)
        repeat(2) { s.events.frame(FrameReading(null, null, false, false), s.time - 1) }
        s.send(true); s.tenCount(1, "older source ignored")
    }
    run {
        val s = Scenario("reset clears banner observation")
        s.send(true); s.events.reset(); s.tracker.resetAll()
        s.send(true); s.tenCount(1, "fresh reset source")
    }
}

/** Exercise the real ImageReader plane/crop path without requesting display capture. */
private fun Bitmap.tenBannerCrops(zones: List<RoiBox>): List<CardArea> {
    ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).use { images ->
        val canvas = images.surface.lockCanvas(null)
        canvas.drawBitmap(this, 0f, 0f, null)
        images.surface.unlockCanvasAndPost(canvas)
        return requireNotNull(images.acquireLatestImage()).use { image -> zones.map { image.crop(it) } }
    }
}

private fun CardArea.saveTenBannerCrop(file: File) {
    val image = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    try { file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    finally { image.recycle() }
}
