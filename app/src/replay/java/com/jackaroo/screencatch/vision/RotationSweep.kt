package com.jackaroo.screencatch.vision

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import com.jackaroo.screencatch.domain.DeckTrackerImpl
import com.jackaroo.screencatch.model.CenterCard
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.RoiBox
import java.io.File

/** Local saved-frame test. Every angle is resampled once from the unchanged original. */
internal fun runRotationSweep(
    instrumentation: Instrumentation,
    reader: FaceReader,
    rankFilter: String?,
    angles: IntRange,
    report: (String) -> Unit,
): Pair<Int, Int> {
    val fixtures = linkedMapOf(
        "A" to "20261217_195149", "J" to "20261218_092131",
        "Q" to "20261218_092212", "K" to "20261218_091044",
        "T" to "20261218_091334", "5" to "20261218_091159",
        "4" to "20261217_081422",
    )
    require(rankFilter == null || rankFilter in fixtures) { "Unknown rotation rank $rankFilter" }
    require(!angles.isEmpty() && angles.first >= 0 && angles.last <= 359) { "Invalid rotation angles $angles" }
    val selected = fixtures.filterKeys { rankFilter == null || it == rankFilter }
    val output = File(instrumentation.targetContext.filesDir, "rotation-${System.currentTimeMillis()}")
    check(output.mkdirs()) { "Cannot create $output" }
    report("ROTATION_ARTIFACTS files/${output.name}")
    var checked = 0
    var readingFailures = 0
    var eventFailures = 0
    val summaries = mutableListOf<String>()
    File(output, "results.csv").bufferedWriter().use { csv ->
        csv.appendLine("fixture,rank,angle,actual,suit,corroborated,poseAngle,x,y,settled,faceBits,remaining,rankRemaining,latencyMs,readingOK,eventCountChanged,error")
        for ((expected, id) in selected) {
            val badAngles = mutableListOf<Int>()
            val extraCounts = mutableListOf<Int>()
            val times = mutableListOf<Long>()
            val tracker = DeckTrackerImpl()
            val events = FrameEvents(tracker)
            val full = tracker.state.value.totalLeft
            val expectedRank = Rank.values()["A23456789TJQK".indexOf(expected)]
            val source = requireNotNull(BitmapFactory.decodeFile(
                File(instrumentation.targetContext.dataDir, "Screenshot_${id}_WePlay.jpg").path))
            var lastArea: CardArea? = null
            try {
                report("ROTATION START rank=$expected fixture=$id angles=${angles.first}..${angles.last}")
                for (angle in angles) {
                    checked++
                    var turned: Bitmap? = null
                    var area: CardArea? = null
                    var card: CenterCard? = null
                    var error = ""
                    val before = tracker.state.value.totalLeft
                    val started = SystemClock.elapsedRealtime()
                    try {
                        turned = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
                        // Keep the pivot and ROI identical to the existing saved-frame rotations.
                        Canvas(turned).apply {
                            rotate(angle.toFloat(), source.width * .5f, source.height * .382f)
                            drawBitmap(source, 0f, 0f, null)
                        }
                        area = turned.rotationArea()
                        lastArea = area
                        val timestamp = 1_000L + (angle - angles.first + 1) * 350L
                        card = reader.frame(null, area, timestamp).second
                        if (card == null) events.unknownCenter() else events.centerCard(card)
                    } catch (e: Throwable) {
                        error = e.stackTraceToString()
                        events.unknownCenter()
                    } finally {
                        turned?.recycle()
                    }
                    val elapsed = SystemClock.elapsedRealtime() - started
                    times.add(elapsed)
                    val actual = card?.rank?.let { "A23456789TJQK"[it.ordinal].toString() } ?: "-"
                    val readingOK = error.isEmpty() && actual == expected
                    val remaining = tracker.state.value.totalLeft
                    val countChanged = remaining != before
                    val extraCount = countChanged && remaining < full - 1
                    if (!readingOK) { readingFailures++; badAngles.add(angle) }
                    if (extraCount) extraCounts.add(angle)
                    csv.appendLine(listOf(id, expected, angle, actual, card?.suit, card?.corroborated,
                        card?.angle, card?.x, card?.y, card?.settled,
                        card?.faceBits?.let(java.lang.Long::toHexString), remaining,
                        tracker.state.value.remaining[expectedRank], elapsed, readingOK, countChanged, error)
                        .joinToString(",") { "\"" + (it?.toString() ?: "").replace("\"", "\"\"") + "\"" })
                    if (!readingOK || extraCount) {
                        report("ROTATION FAIL rank=$expected angle=$angle actual=$actual remaining=$remaining card=$card" +
                            if (error.isEmpty()) "" else " error=${error.lineSequence().first()}")
                        if (area != null) saveRotationFailure(area, output, "$expected-$angle", error)
                    }
                    if ((angle - angles.first + 1) % 30 == 0 || angle == angles.last) {
                        csv.flush()
                        report("ROTATION PROGRESS rank=$expected done=${angle - angles.first + 1}/${angles.count()} readingFailures=${badAngles.size} remaining=$remaining")
                    }
                }
            } finally {
                source.recycle()
            }
            checked++
            val state = tracker.state.value
            val countedOnce = state.totalLeft == full - 1 && state.remaining.all { (rank, count) ->
                count == tracker.copiesPerRank - if (rank == expectedRank) 1 else 0
            }
            if (!countedOnce) {
                eventFailures++
                lastArea?.let { saveRotationFailure(it, output, "$expected-event-final", "Expected one seen copy; state=$state") }
            }
            val sortedTimes = times.sorted()
            val summary = "ROTATION RANK $expected ${angles.count() - badAngles.size}/${angles.count()}" +
                " failedAngles=${rotationRanges(badAngles)} countedOnce=$countedOnce remaining=${state.totalLeft}" +
                " extraCountAngles=${rotationRanges(extraCounts)} median=${sortedTimes[sortedTimes.size / 2]}ms" +
                " p95=${sortedTimes[((sortedTimes.size - 1) * .95).toInt()]}ms"
            summaries.add(summary)
            File(output, "summary.txt").writeText(summaries.joinToString("\n", postfix = "\n"))
            report(summary)
        }
    }
    val readings = selected.size * angles.count()
    val total = "ROTATION TOTAL readings=$readings passed=${readings - readingFailures}" +
        " readingFailures=$readingFailures eventFailures=$eventFailures"
    File(output, "summary.txt").appendText("$total\n")
    report(total)
    return checked to readingFailures + eventFailures
}

private fun Bitmap.rotationArea(): CardArea {
    val rect = RoiBox(.36f, .31f, .64f, .48f).bounds(width, height)
    val pixels = IntArray(rect.width() * rect.height())
    getPixels(pixels, 0, rect.width(), rect.left, rect.top, rect.width(), rect.height())
    return CardArea(pixels, rect.width(), rect.height(), width, rect.left, rect.top)
}

private fun rotationRanges(angles: List<Int>): String {
    if (angles.isEmpty()) return "none"
    val ranges = mutableListOf<String>()
    var first = angles.first()
    var last = first
    fun append() { ranges.add(if (first == last) "$first" else "$first-$last") }
    for (angle in angles.drop(1)) {
        if (angle != last + 1) { append(); first = angle }
        last = angle
    }
    append()
    return ranges.joinToString(",")
}

/** Failure-only diagnostics follow Diagnostics.kt; none of this is compiled into the regular APK. */
private fun saveRotationFailure(area: CardArea, output: File, name: String, error: String) {
    val details = StringBuilder(error)
    fun save(bitmap: Bitmap, suffix: String) {
        try {
            File(output, "$name-$suffix.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { bitmap.recycle() }
    }
    try {
        save(Bitmap.createBitmap(area.pixels, area.width, area.height, Bitmap.Config.ARGB_8888), "roi")
        val locator = CenterFace(area.pixels, area.width, area.height, area.screenWidth)
        val face = locator.locate()
        for (fieldName in listOf("best", "x", "y", "angle", "burn", "faceUnit")) {
            val field = CenterFace::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
            details.append("\n$fieldName=${field.get(locator)}")
        }
        if (face != null) {
            val poseAngle = CenterFace::class.java.getDeclaredField("angle").apply { isAccessible = true }.getInt(locator)
            val extract = CenterFace::class.java.getDeclaredMethod("extract", Int::class.javaPrimitiveType)
                .apply { isAccessible = true }
            val options = listOf(face, extract.invoke(locator, poseAngle) as Face,
                extract.invoke(locator, poseAngle + 180) as Face)
            options.forEachIndexed { index, option ->
                val mask = Face::class.java.getDeclaredField("mask").apply { isAccessible = true }.get(option) as IntArray
                save(Bitmap.createBitmap(mask, 100, 142, Bitmap.Config.ARGB_8888), "face$index")
                val sheet = Bitmap.createBitmap(110, 195, Bitmap.Config.ARGB_8888)
                try {
                    Canvas(sheet).apply {
                        drawColor(Color.WHITE)
                        option.draw(this, 0, Paint(Paint.FILTER_BITMAP_FLAG))
                    }
                    File(output, "$name-sheet$index.png").outputStream().use {
                        check(sheet.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally { sheet.recycle() }
                details.append("\nface$index cornerInk=${option.cornerInk} picture=${option.picture()}" +
                    " numeral=${option.numeral()} tenCorner=${option.tenCorner()} strayInk=${option.strayInk}")
            }
        }
    } catch (e: Throwable) {
        details.append("\nDiagnostic failure: ${e.stackTraceToString()}")
    }
    File(output, "$name-details.txt").writeText(details.toString())
}
