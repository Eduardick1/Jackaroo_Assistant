package com.jackaroo.screencatch.vision

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.SystemClock
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.jackaroo.screencatch.domain.DeckTrackerImpl
import com.jackaroo.screencatch.model.CenterCard
import com.jackaroo.screencatch.model.FrameReading
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.RoiBox
import com.jackaroo.screencatch.model.Suit
import java.io.File

/** Actual saved pixels and ML Kit; still repetitions below are explicitly synthetic timing. */
internal fun runUnavailableReplay(
    instrumentation: Instrumentation,
    reader: FaceReader,
    report: (String) -> Unit,
): Pair<Int, Int> {
    val context = instrumentation.targetContext
    val root = File(context.filesDir, "unavailable/raw")
    val output = File(context.filesDir, "unavailable-${System.currentTimeMillis()}")
    check(output.mkdirs())
    report("UNAVAILABLE_ARTIFACTS files/${output.name}")
    val zones = listOf(
        "phone" to RoiBox(.34814814f, .29f, .66851854f, .47875f),
        "default" to RoiBox(.36f, .31f, .64f, .48f),
        "legacy" to RoiBox(.3564815f, .28333333f, .6675926f, .46458334f),
    )
    val hand = RoiBox(.04f, .70f, .96f, .85f)
    val hands = linkedMapOf("195255" to "QTJ", "195311" to "QTJ", "195317" to "QJ",
        "195340" to "Q", "195606" to "3")
    val tops = mapOf("195311" to Rank.SEVEN, "195317" to Rank.QUEEN,
        "195340" to Rank.EIGHT, "195606" to Rank.NINE)
    val suits = mapOf("195311" to Suit.HEARTS, "195340" to Suit.DIAMONDS, "195606" to Suit.HEARTS)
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
    val diagnosticClient = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
        File(output, "readings.csv").bufferedWriter().use { csv ->
            File(output, "face-diagnostics.csv").bufferedWriter().use { diagnostics ->
                csv.appendLine("fixture,roi,expectedHand,actualHand,expectedTop,centerRank,centerSuit,corroborated,settled,angle,x,y,faceBits,cornerBits,button,banner,animation,board,firstTotal,repeatTotal,latencyMs")
                diagnostics.appendLine("fixture,roi,pose,cornerInk,strayInk,picture,numeral,tenCorner,cornerSixNine,rawText,symbols")
                for ((id, expectedHand) in hands) {
                    val name = "Screenshot_20261224_${id}_WePlay.jpg"
                    val bitmap = requireNotNull(BitmapFactory.decodeFile(File(root, name).path)) { name }
                    try {
                        val areas = bitmap.unavailableCrops(listOf(hand) + zones.map { it.second })
                        val rowArea = areas.first()
                        for ((index, zone) in zones.withIndex()) {
                            val zoneName = zone.first
                            val center = areas[index + 1]
                            val label = "$id/$zoneName"
                            val started = SystemClock.elapsedRealtime()
                            val reading = reader.readFrame(rowArea, center, 1_000L)
                            val elapsed = SystemClock.elapsedRealtime() - started
                            val card = reading.center
                            val actualHand = reading.hand?.joinToString("") {
                                it.rank?.let { rank -> "A23456789TJQK"[rank.ordinal].toString() } ?: "?"
                            } ?: "!"
                            val board = card != null || center.onBoard()
                            val button = rowArea.discardButtonBounds()
                            val animation = rowArea.hasDealAnimation(button, center)
                            verify("saved $label hand", expectedHand, actualHand)
                            verify("saved $label board", true, board)
                            if (id != "195317") verify("saved $label banner", id == "195255", reading.tenDiscardVisible)
                            tops[id]?.let { expected ->
                                verify("saved $label top", expected, card?.rank)
                                verify("saved $label corroborated", true, card?.corroborated)
                            }
                            suits[id]?.let { verify("saved $label suit", it, card?.suit) }
                            val tracker = DeckTrackerImpl()
                            val events = FrameEvents(tracker)
                            events.frame(reading, 1_000L, boardVisible = board, dealAnimation = animation,
                                emptyPile = card == null && center.isEmptyPile())
                            val firstTotal = tracker.state.value.totalLeft
                            // One usable frame followed by missing OCR models a fast play, not a live transition.
                            events.frame(reading.copy(center = null, hand = null, tenDiscardVisible = null), 1_350L,
                                ranksRead = false, boardVisible = board)
                            if (tops[id] != null || id == "195255") {
                                verify("SYNTHETIC single usable frame $label counts once", 51, firstTotal)
                                verify("SYNTHETIC unknown after $label cannot invent play", firstTotal,
                                    tracker.state.value.totalLeft)
                            }
                            repeat(3) { step ->
                                val time = 1_700L + step * 350L
                                events.frame(reading.copy(center = card?.copy(capturedAtMs = time)), time,
                                    boardVisible = board, dealAnimation = animation,
                                    emptyPile = card == null && center.isEmptyPile())
                            }
                            if (tops[id] != null || id == "195255")
                                verify("SYNTHETIC repeated still $label counts once", 51, tracker.state.value.totalLeft)
                            if (id == "195317") unavailableQueenSettling(reading, zoneName, output, ::verify)
                            csv.appendLine(listOf(id, zoneName, expectedHand, actualHand, tops[id], card?.rank,
                                card?.suit, card?.corroborated, card?.settled, card?.angle, card?.x, card?.y,
                                card?.faceBits?.toULong()?.toString(16), card?.cornerBits?.toULong()?.toString(16),
                                reading.discardAllVisible, reading.tenDiscardVisible, animation, board,
                                firstTotal, tracker.state.value.totalLeft, elapsed).unavailableCsv())
                            center.unavailableSave(File(output, "$id-$zoneName-center.png"))
                            val locator = CenterFace(center.pixels, center.width, center.height, center.screenWidth)
                            val face = locator.locate()
                            val pose = listOf("best", "angle", "x", "y", "faceUnit", "burn").joinToString(" ") {
                                val field = CenterFace::class.java.getDeclaredField(it).apply { isAccessible = true }
                                "$it=${field.get(locator)}"
                            }
                            if (face == null) {
                                diagnostics.appendLine(listOf(id, zoneName, pose, null, null, null, null, null, null, null, null).unavailableCsv())
                            } else {
                                val sheet = Bitmap.createBitmap(110, 195, Bitmap.Config.ARGB_8888)
                                try {
                                    Canvas(sheet).apply {
                                        drawColor(Color.WHITE)
                                        face.draw(this, 0, Paint(Paint.FILTER_BITMAP_FLAG))
                                    }
                                    val text = Tasks.await(diagnosticClient.process(InputImage.fromBitmap(sheet, 0)))
                                    val symbols = text.textBlocks.flatMap { it.lines }.flatMap { it.elements }
                                        .joinToString(" | ") { "${it.text}@${it.boundingBox}" }
                                    diagnostics.appendLine(listOf(id, zoneName, pose, face.cornerInk, face.strayInk,
                                        face.picture(), face.numeral(), face.tenCorner(), face.cornerSixNine(),
                                        text.text, symbols).unavailableCsv())
                                    sheet.unavailableSave(File(output, "$id-$zoneName-sheet.png"))
                                    val field = Face::class.java.getDeclaredField("mask").apply { isAccessible = true }
                                    val normalized = Bitmap.createBitmap(field.get(face) as IntArray, 100, 142, Bitmap.Config.ARGB_8888)
                                    try { normalized.unavailableSave(File(output, "$id-$zoneName-face.png")) }
                                    finally { normalized.recycle() }
                                } finally { sheet.recycle() }
                            }
                            csv.flush()
                            diagnostics.flush()
                            report("SAVED $label center=$card banner=${reading.tenDiscardVisible} animation=$animation firstTotal=$firstTotal repeatTotal=${tracker.state.value.totalLeft} $pose")
                            if (id == "195317") unavailableGrayDiagnostics(reader, diagnosticClient, rowArea,
                                center, output, zoneName, report)
                        }
                    } finally { bitmap.recycle() }
                }
            }
        }
    } finally { diagnosticClient.close() }
    unavailableGrayNegatives(instrumentation, reader, output, ::verify)
    File(output, "checks.txt").writeText(lines.joinToString("\n"))
    report("UNAVAILABLE SUMMARY checks=$checked failures=$failed; five saved stills, synthetic repetitions, no gestures")
    return checked to failed
}

/** Diagnose each region in isolation and in the exact production batch, without selecting it. */
private fun unavailableGrayDiagnostics(
    reader: FaceReader,
    client: TextRecognizer,
    hand: CardArea,
    center: CardArea,
    output: File,
    zone: String,
    report: (String) -> Unit,
) {
    val primaryLocator = CenterFace(center.pixels, center.width, center.height, center.screenWidth)
    val primary = primaryLocator.locate()
    val grayLocator = CenterFace(center.pixels, center.width, center.height, center.screenWidth)
    val gray = grayLocator.locateGray()
    fun pose(locator: CenterFace) = listOf("best", "angle", "x", "y", "faceUnit", "burn").joinToString(" ") {
        val field = CenterFace::class.java.getDeclaredField(it).apply { isAccessible = true }
        "$it=${field.get(locator)}"
    }
    val button = hand.discardButtonBounds()
    val handFaces = handSlots(hand, center, button).orEmpty().map { rect ->
        Face(cornerOnly = button != null) { u, v ->
            val x = rect.left + u * rect.width() / 100
            val y = rect.top + v * rect.height() / 142
            if (x !in 0 until hand.width || y !in 0 until hand.height ||
                button != null && x in button[0] until button[2] && y in button[1] until button[3]) 0
            else hand.pixels[y * hand.width + x]
        }
    }
    val batches = linkedMapOf(
        "primary-alone" to listOfNotNull(primary),
        "gray-alone" to listOfNotNull(gray),
        "primary-gray" to listOfNotNull(primary, gray),
        "primary-gray-hand" to listOfNotNull(primary, gray) + handFaces,
        "gray-primary-hand" to listOfNotNull(gray, primary) + handFaces,
        "gray-hand" to listOfNotNull(gray) + handFaces,
    )
    val header = "primaryPresent=${primary != null} grayPresent=${gray != null}" +
        " separate=${gray != null && (primary == null || grayLocator.separateFrom(primaryLocator))}" +
        " primaryPose=${pose(primaryLocator)} grayPose=${pose(grayLocator)}"
    File(output, "gray-diagnostic-$zone.txt").writeText(header)
    report("GRAY_DIAGNOSTIC $zone $header")
    File(output, "gray-diagnostic-$zone.csv").bufferedWriter().use { csv ->
        csv.appendLine("batch,cell,rank,corroborated,suit,picture,numeral,cornerSixNine,cornerInk,strayInk,rawText")
        for ((name, faces) in batches) {
            if (faces.isEmpty()) continue
            val evidence = reader.readEvidence(faces)
            val sheet = Bitmap.createBitmap(faces.size * 110, 195, Bitmap.Config.ARGB_8888)
            val raw: String
            try {
                Canvas(sheet).apply {
                    drawColor(Color.WHITE)
                    faces.forEachIndexed { index, face -> face.draw(this, index * 110, Paint(Paint.FILTER_BITMAP_FLAG)) }
                }
                raw = Tasks.await(client.process(InputImage.fromBitmap(sheet, 0))).text
                sheet.unavailableSave(File(output, "gray-diagnostic-$zone-$name-sheet.png"))
            } finally { sheet.recycle() }
            faces.forEachIndexed { index, face ->
                csv.appendLine(listOf(name, index, evidence[index].rank, evidence[index].corroborated,
                    face.suit(), face.picture(), face.numeral(), face.cornerSixNine(), face.cornerInk,
                    face.strayInk, raw).unavailableCsv())
                val field = Face::class.java.getDeclaredField("mask").apply { isAccessible = true }
                val bitmap = Bitmap.createBitmap(field.get(face) as IntArray, 100, 142, Bitmap.Config.ARGB_8888)
                try { bitmap.unavailableSave(File(output, "gray-diagnostic-$zone-$name-face$index.png")) }
                finally { bitmap.recycle() }
            }
            report("GRAY_DIAGNOSTIC $zone/$name evidence=$evidence raw=${raw.replace("\n", "|")}")
        }
    }
}

/** Edited saved pixels test that old gray paper and controls never override the ordinary top. */
private fun unavailableGrayNegatives(
    instrumentation: Instrumentation,
    reader: FaceReader,
    output: File,
    verify: (String, Any?, Any?) -> Unit,
) {
    val file = File(instrumentation.targetContext.filesDir,
        "unavailable/raw/Screenshot_20261224_195317_WePlay.jpg")
    val source = requireNotNull(BitmapFactory.decodeFile(file.path))
    val original = try { source.unavailableCrops(listOf(RoiBox(.34814814f, .29f, .66851854f, .47875f))).single() }
        finally { source.recycle() }
    fun edit(change: (Int, Int, Int) -> Int) = CardArea(IntArray(original.pixels.size) {
        change(it % original.width, it / original.width, original.pixels[it])
    }, original.width, original.height, original.screenWidth, original.left, original.top)
    val cases = linkedMapOf(
        "old-gray-white-occluder" to edit { x, y, p ->
            if (x in 145..345 && y in 200..279) 0xfff5f5f5.toInt() else p
        },
        "split-gray-component" to edit { x, _, p -> if (x in 219..221) 0xfff5f5f5.toInt() else p },
        "thin-gray-control" to edit { x, y, _ ->
            if (x in 15 until 330 && y in 180 until 220) 0xffbcbcbc.toInt() else 0xff17684f.toInt()
        },
    )
    File(output, "gray-negative-manifest.txt").writeText(
        "SYNTHETIC negative composites; source=${file.name}; phone ROI=.34814814,.29,.66851854,.47875\n" +
            "Coordinates below are pixels relative to that unscaled ImageReader crop.\n" +
            "old-gray-white-occluder: replace inclusive x145..345,y200..279 with #f5f5f5.\n" +
            "split-gray-component: replace inclusive x219..221 for all rows with #f5f5f5.\n" +
            "thin-gray-control: synthetic #17684f background; #bcbcbc rectangle x15..<330,y180..<220.\n" +
            "These edited images are negative controls, not observed gameplay.\n")
    File(output, "gray-negative-readings.csv").bufferedWriter().use { csv ->
        csv.appendLine("case,grayPresent,primaryRank,primaryCorroborated,actualRank,actualCorroborated,primaryTotal,actualTotal,primaryQueenRemaining,actualQueenRemaining")
        for ((name, area) in cases) {
            area.unavailableSave(File(output, "gray-negative-$name.png"))
            val grayLocator = CenterFace(area.pixels, area.width, area.height, area.screenWidth)
            val gray = grayLocator.locateGray()
            verify("SYNTHETIC gray negative/$name gray candidate rejected", null, gray)
            val primaryLocator = CenterFace(area.pixels, area.width, area.height, area.screenWidth)
            val primary = primaryLocator.locate()
            val primaryEvidence = primary?.let { reader.readEvidence(listOf(it)).single() }
            val rank = primaryEvidence?.rank
            val expected = if (rank != null && primary != null) primaryLocator.card(rank, primary, area)
                .copy(corroborated = primaryEvidence?.corroborated == true, capturedAtMs = 1_000L) else null
            val actual = reader.readFrame(null, area, 1_000L).center
            if (name == "old-gray-white-occluder")
                verify("SYNTHETIC gray negative/$name primary is deliberately weak", false, primaryEvidence?.corroborated == true)
            verify("SYNTHETIC gray negative/$name exact ordinary top preserved", expected, actual)
            verify("SYNTHETIC gray negative/$name cannot promote weak primary", primaryEvidence?.corroborated == true,
                actual?.corroborated == true)
            val expectedTracker = DeckTrackerImpl()
            val actualTracker = DeckTrackerImpl()
            val expectedEvents = FrameEvents(expectedTracker)
            val actualEvents = FrameEvents(actualTracker)
            repeat(4) { step ->
                val time = 1_000L + step * 350L
                expectedEvents.centerCard(expected?.copy(capturedAtMs = time))
                actualEvents.centerCard(actual?.copy(capturedAtMs = time))
            }
            verify("SYNTHETIC gray negative/$name ordinary total unchanged", expectedTracker.state.value.totalLeft,
                actualTracker.state.value.totalLeft)
            verify("SYNTHETIC gray negative/$name no extra Queen", expectedTracker.state.value.remaining[Rank.QUEEN],
                actualTracker.state.value.remaining[Rank.QUEEN])
            csv.appendLine(listOf(name, gray != null, primaryEvidence?.rank, primaryEvidence?.corroborated,
                actual?.rank, actual?.corroborated, expectedTracker.state.value.totalLeft,
                actualTracker.state.value.totalLeft, expectedTracker.state.value.remaining[Rank.QUEEN],
                actualTracker.state.value.remaining[Rank.QUEEN]).unavailableCsv())
        }
    }
}

/** The initial gray face is real; a matching white reveal's geometry is an explicit assumption. */
private fun unavailableQueenSettling(
    saved: FrameReading,
    zone: String,
    output: File,
    verify: (String, Any?, Any?) -> Unit,
) {
    val gray = saved.center
    if (gray?.rank != Rank.QUEEN) return
    val tracker = DeckTrackerImpl()
    val events = FrameEvents(tracker)
    var time = 650L
    val steps = mutableListOf("step,evidence,rank,settled,x,y,total,queenRemaining,heldQueen")
    fun send(step: String, evidence: String, card: CenterCard?) {
        time += 350L
        events.frame(saved.copy(center = card?.copy(capturedAtMs = time),
            discardAllVisible = false, tenDiscardVisible = false), time, boardVisible = true)
        val state = tracker.state.value
        steps += listOf(step, evidence, card?.rank, card?.settled, card?.x, card?.y,
            state.totalLeft, state.remaining[Rank.QUEEN], Rank.QUEEN in state.handRanks).unavailableCsv()
    }
    send("held-1", "actual QJ hand; synthetic absent center", null)
    send("held-2", "actual QJ hand; synthetic absent center", null)
    verify("SYNTHETIC gray Queen/$zone holding Queen never subtracts", 52, tracker.state.value.totalLeft)
    verify("SYNTHETIC gray Queen/$zone held Queen dot before play", true, Rank.QUEEN in tracker.state.value.handRanks)
    send("gray-first", "actual gray Queen from 195317", gray)
    verify("SYNTHETIC gray Queen/$zone actual gray counts immediately", 51, tracker.state.value.totalLeft)
    verify("SYNTHETIC gray Queen/$zone still-held Queen cannot suppress play", true, Rank.QUEEN in tracker.state.value.handRanks)
    send("unknown", "synthetic missing OCR", null)
    verify("SYNTHETIC gray Queen/$zone unknown preserves count", 51, tracker.state.value.totalLeft)
    repeat(2) {
        send("gray-repeat-$it", "repeated actual gray still", gray)
        verify("SYNTHETIC gray Queen/$zone gray repeat=$it counts once", 51, tracker.state.value.totalLeft)
    }
    // No matching white Queen frame was recorded. Preserve the observed rank, suit and
    // fingerprints, moving that SAME copy to an assumed settled pose on the center pile.
    val whiteReveal = gray.copy(settled = true, x = 3.62f, y = 6.15f, angle = -15)
    repeat(3) {
        send("white-reveal-$it", "SYNTHETIC white geometry; observed physical fingerprints retained", whiteReveal)
        verify("SYNTHETIC gray Queen/$zone same-copy settled reveal=$it counts once", 51, tracker.state.value.totalLeft)
    }
    verify("SYNTHETIC gray Queen/$zone exact Queen remaining", 3,
        tracker.state.value.remaining.getValue(Rank.QUEEN))
    verify("SYNTHETIC gray Queen/$zone held Queen dot survives other Queen play", true,
        Rank.QUEEN in tracker.state.value.handRanks)
    File(output, "queen-settling-$zone.csv").writeText(steps.joinToString("\n", postfix = "\n"))
}

/** Separate full direction sweep; it does not add work to the five-still diagnosis above. */
internal fun runUnavailableSweep(
    instrumentation: Instrumentation,
    reader: FaceReader,
    report: (String) -> Unit,
): Pair<Int, Int> {
    val context = instrumentation.targetContext
    val fixtures = listOf(
        Rank.SIX to File(context.dataDir, "Screenshot_20261218_090611_WePlay.jpg"),
        Rank.NINE to File(context.filesDir, "unavailable/raw/Screenshot_20261224_195606_WePlay.jpg"),
    )
    val output = File(context.filesDir, "unavailable-sweep-${System.currentTimeMillis()}")
    check(output.mkdirs())
    report("UNAVAILABLE_SWEEP_ARTIFACTS files/${output.name}")
    var checked = 0
    var failed = 0
    var readings = 0
    var wrongReads = 0
    var strongReads = 0
    val summaries = mutableListOf<String>()
    fun verify(name: String, ok: Boolean) {
        checked++
        if (!ok) { failed++; report("UNAVAILABLE_SWEEP FAIL $name") }
    }
    File(output, "results.csv").bufferedWriter().use { csv ->
        csv.appendLine("fixture,expectedRank,rotation,actualRank,suit,corroborated,poseAngle,x,y,settled,faceBits,cornerBits,singleFrameTotal,remaining,readingOK,eventOK,latencyMs,error")
        for ((expected, file) in fixtures) {
            val source = requireNotNull(BitmapFactory.decodeFile(file.path)) { file.path }
            val tracker = DeckTrackerImpl()
            val events = FrameEvents(tracker)
            val badAngles = mutableListOf<Int>()
            val strongAngles = mutableListOf<Int>()
            val extraAngles = mutableListOf<Int>()
            val times = mutableListOf<Long>()
            try {
                report("UNAVAILABLE_SWEEP START rank=$expected fixture=${file.name} angles=0..359")
                for (angle in 0..359) {
                    val started = SystemClock.elapsedRealtime()
                    var turned: Bitmap? = null
                    var area: CardArea? = null
                    var card: CenterCard? = null
                    var error = ""
                    var singleFrameTotal: Int? = null
                    try {
                        turned = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
                        Canvas(turned).apply {
                            rotate(angle.toFloat(), source.width * .5f, source.height * .382f)
                            drawBitmap(source, 0f, 0f, null)
                        }
                        area = turned.unavailableSweepArea()
                        val time = 1_000L + angle * 350L
                        card = reader.frame(null, area, time).second
                        if (card == null) events.unknownCenter() else events.centerCard(card)
                        val singleTracker = DeckTrackerImpl()
                        val singleEvents = FrameEvents(singleTracker)
                        if (card != null) singleEvents.centerCard(card) else singleEvents.unknownCenter()
                        singleFrameTotal = singleTracker.state.value.totalLeft
                        if (card?.corroborated == true) {
                            strongReads++
                            strongAngles += angle
                            verify("$expected/$angle corroborated single frame total=$singleFrameTotal", singleFrameTotal == 51)
                        }
                        singleEvents.unknownCenter()
                        verify("$expected/$angle unknown cannot count another copy", singleFrameTotal == singleTracker.state.value.totalLeft)
                    } catch (e: Throwable) {
                        error = e.stackTraceToString()
                        events.unknownCenter()
                    } finally { turned?.recycle() }
                    readings++
                    val elapsed = SystemClock.elapsedRealtime() - started
                    times += elapsed
                    val readingOK = error.isEmpty() && card?.rank == expected
                    val state = tracker.state.value
                    val eventOK = state.totalLeft >= 51 && state.remaining.all { (rank, count) ->
                        if (rank == expected) count in 3..4 else count == 4
                    }
                    verify("$expected/$angle expected rank, actual=$card error=$error", readingOK)
                    verify("$expected/$angle one rotating copy total=${state.totalLeft}", eventOK)
                    if (!readingOK) { wrongReads++; badAngles += angle }
                    if (!eventOK) extraAngles += angle
                    csv.appendLine(listOf(file.name, expected, angle, card?.rank, card?.suit,
                        card?.corroborated, card?.angle, card?.x, card?.y, card?.settled,
                        card?.faceBits?.toULong()?.toString(16), card?.cornerBits?.toULong()?.toString(16),
                        singleFrameTotal, state.totalLeft, readingOK, eventOK, elapsed, error).unavailableCsv())
                    if ((!readingOK || !eventOK) && area != null) {
                        area.unavailableSave(File(output, "${expected.shortLabel}-$angle-center.png"))
                        val locator = CenterFace(area.pixels, area.width, area.height, area.screenWidth)
                        val face = locator.locate()
                        if (face != null) {
                            val field = Face::class.java.getDeclaredField("mask").apply { isAccessible = true }
                            val normalized = Bitmap.createBitmap(field.get(face) as IntArray, 100, 142, Bitmap.Config.ARGB_8888)
                            try { normalized.unavailableSave(File(output, "${expected.shortLabel}-$angle-face.png")) }
                            finally { normalized.recycle() }
                            File(output, "${expected.shortLabel}-$angle-details.txt").writeText(
                                "card=$card picture=${face.picture()} numeral=${face.numeral()}" +
                                    " cornerSixNine=${face.cornerSixNine()} strayInk=${face.strayInk}\n$error")
                        }
                    }
                    if ((angle + 1) % 30 == 0) {
                        csv.flush()
                        report("UNAVAILABLE_SWEEP PROGRESS rank=$expected done=${angle + 1}/360 wrongReads=${badAngles.size} corroborated=${strongAngles.size} remaining=${state.totalLeft}")
                    }
                }
            } finally { source.recycle() }
            val state = tracker.state.value
            val countedOnce = state.totalLeft == 51 && state.remaining.all { (rank, count) ->
                count == if (rank == expected) 3 else 4
            }
            verify("$expected final one seen copy state=$state", countedOnce)
            val sortedTimes = times.sorted()
            val summary = "UNAVAILABLE_SWEEP RANK $expected readings=360 correct=${360 - badAngles.size}" +
                " wrongReadAngles=${badAngles.joinToString(";")}" +
                " corroborated=${strongAngles.size} weak=${360 - strongAngles.size}" +
                " extraCountAngles=${extraAngles.joinToString(";")} countedOnce=$countedOnce" +
                " median=${sortedTimes[sortedTimes.size / 2]}ms p95=${sortedTimes[(sortedTimes.size * .95).toInt()]}ms"
            summaries += summary
            File(output, "summary.txt").writeText(summaries.joinToString("\n", postfix = "\n"))
            report(summary)
        }
    }
    val summary = "UNAVAILABLE_SWEEP SUMMARY readings=$readings wrongReads=$wrongReads corroborated=$strongReads checks=$checked failures=$failed; resampled saved pixels, synthetic single-copy timing, no gestures"
    File(output, "summary.txt").appendText("$summary\n")
    report(summary)
    return checked to failed
}

private fun Bitmap.unavailableSweepArea(): CardArea {
    val rect = RoiBox(.36f, .31f, .64f, .48f).bounds(width, height)
    val pixels = IntArray(rect.width() * rect.height())
    getPixels(pixels, 0, rect.width(), rect.left, rect.top, rect.width(), rect.height())
    return CardArea(pixels, rect.width(), rect.height(), width, rect.left, rect.top)
}

private fun Bitmap.unavailableCrops(zones: List<RoiBox>): List<CardArea> {
    ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).use { images ->
        val canvas = images.surface.lockCanvas(null)
        canvas.drawBitmap(this, 0f, 0f, null)
        images.surface.unlockCanvasAndPost(canvas)
        return requireNotNull(images.acquireLatestImage()).use { image -> zones.map { image.crop(it) } }
    }
}

private fun CardArea.unavailableSave(file: File) {
    val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    try { bitmap.unavailableSave(file) } finally { bitmap.recycle() }
}

private fun Bitmap.unavailableSave(file: File) {
    file.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
}

private fun List<Any?>.unavailableCsv() = joinToString(",") {
    "\"${(it?.toString() ?: "null").replace("\"", "\"\"").replace("\r", " ").replace("\n", "|")}\""
}
