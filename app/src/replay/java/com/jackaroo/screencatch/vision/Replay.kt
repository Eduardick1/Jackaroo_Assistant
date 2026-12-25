package com.jackaroo.screencatch.vision

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Bundle
import android.os.SystemClock
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.jackaroo.screencatch.domain.DeckTrackerImpl
import com.jackaroo.screencatch.model.CenterCard
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.RoiBox
import com.jackaroo.screencatch.ui.checkPanel

/** Local-only replay, using production ImageReader crops, batch OCR and event filtering. */
class Replay : Instrumentation() {
    private var extra = false
    private var panelOnly = false
    private var diagnostics = false
    private var discardAll = false
    private var tenBanner = false
    private var unavailable = false
    private var unavailableSweep = false
    private var unavailableLanding = false
    private var rotationSweep = false
    private var rotationRank: String? = null
    private var rotationStart = 0
    private var rotationEnd = 359
    private var failed = 0
    private var checked = 0
    private var clock = 1_000L
    private val hand = RoiBox(.04f, .70f, .96f, .85f)
    private val center = RoiBox(.3564815f, .28333333f, .6675926f, .46458334f)
    private val anchor = RoiBox(.36f, .31f, .64f, .48f)
    private val frames = linkedMapOf(
        "20261217_081422" to "Q8/4", "20261217_081945" to "524/5",
        "20261217_082710" to "5225A/-", "20261217_083235" to "K97/T",
        "20261217_182812" to "J35/4", "20261217_182911" to "63Q5/-",
        "20261217_195149" to "Q2Q/A", "20261217_195234" to "/J",
        "20261217_195504" to "3A6A/5", "20261217_195518" to "!/-",
        "20261217_200229" to "KQ5TA/4", "20261217_200402" to "QQJ2/-",
        "20261217_200631" to "J6/-", "20261217_200705" to "J/Q",
        "20261217_200735" to "/A", "20261217_200738" to "!/-",
        "20261217_200746" to "5TK8A/-", "20261217_200821" to "58A/T",
        "20261217_200858" to "5A/2", "20261217_200912" to "5A/9",
        "20261217_200926" to "5/A", "20261217_200956" to "/3",
        "20261217_201009" to "!/-", "20261217_201055" to "!/-",
        "20261217_201107" to "!/-",
        "session-0814-queen-center" to "Q8/4", "session-0827-hand5" to "5225A/-",
        "session-0832-king-center10" to "K97/T", "session-1829-overlay" to "63Q5/-",
        "20261218_003153" to "736/2", "20261218_015345" to "5898/6",
        "20261218_015622" to "77/9", "20261218_090448" to "!/-",
        "20261218_090514" to "6J2T/J", "20261218_090611" to "62/6",
        "20261218_090723" to "9AK/T", "20261218_090855" to "8253/T",
        "20261218_090949" to "53/T", "20261218_091017" to "56A/-",
        "20261218_091044" to "5A4/K", "20261218_091112" to "5A/T",
        "20261218_091121" to "5A/2", "20261218_091159" to "A/5",
        "20261218_091334" to "98/T", "20261218_091406" to "/T",
        "20261218_091615" to "/8", "20261218_091736" to "TA/T",
        "20261218_091744" to "A/T", "20261218_092131" to "98/J",
        "20261218_092137" to "98/3", "20261218_092212" to "/Q",
        "20261218_092214" to "/2",
    )
    private val filenames get() = frames.keys.associateWith(::filename)

    private fun filename(id: String) =
        if (id.startsWith("20")) "Screenshot_${id}_WePlay.jpg" else "$id.png"

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        extra = arguments?.getString("extra") == "true"
        panelOnly = arguments?.getString("panelOnly") == "true"
        diagnostics = arguments?.getString("diagnostics") == "true"
        discardAll = arguments?.getString("discardAll") == "true"
        tenBanner = arguments?.getString("tenBanner") == "true"
        unavailable = arguments?.getString("unavailable") == "true"
        unavailableSweep = arguments?.getString("unavailableSweep") == "true"
        unavailableLanding = arguments?.getString("unavailableLanding") == "true"
        rotationSweep = arguments?.getString("rotationSweep") == "true"
        rotationRank = arguments?.getString("rotationRank")?.takeIf { it.isNotBlank() }
        rotationStart = arguments?.getString("rotationStart")?.toIntOrNull() ?: 0
        rotationEnd = arguments?.getString("rotationEnd")?.toIntOrNull() ?: 359
        start()
    }

    private fun report(s: String) = sendStatus(0, Bundle().apply { putString("frame", s) })

    override fun onStart() {
        val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            if (panelOnly) {
                checkPanel(this)
                report("TOTAL 1 checks, 0 failures; real widget/menu rendered offscreen, no gestures")
                finish(Activity.RESULT_OK, Bundle())
                return
            }
            val reader = FaceReader(client)
            if (unavailableSweep || unavailableLanding) {
                val (checks, failures) = if (unavailableSweep) runUnavailableSweep(this, reader, ::report)
                    else runUnavailableLandingProbe(this, reader, ::report)
                report("TOTAL $checks checks, $failures failures")
                finish(if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
                return
            }
            if (unavailable) {
                val (checks, failures) = runUnavailableReplay(this, reader, ::report)
                report("TOTAL $checks checks, $failures failures")
                finish(if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
                return
            }
            if (tenBanner) {
                val (checks, failures) = runTenBannerReplay(this, reader, ::report)
                report("TOTAL $checks checks, $failures failures")
                finish(if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
                return
            }
            if (discardAll) {
                val (checks, failures) = runDiscardReplay(this, reader, ::report)
                report("TOTAL $checks checks, $failures failures")
                finish(if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
                return
            }
            if (rotationSweep) {
                val (checks, failures) = runRotationSweep(this, reader, rotationRank,
                    rotationStart..rotationEnd, ::report)
                report("TOTAL $checks checks, $failures failures")
                finish(if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
                return
            }
            if (diagnostics) {
                diagnoseFrames(this, reader, ::report)
                for (id in listOf("20261218_091334", "20261218_092131", "20261218_091159")) {
                    val bitmap = requireNotNull(BitmapFactory.decodeFile(
                        java.io.File(targetContext.dataDir, filename(id)).path))
                    try {
                        val (handArea, centerArea) = bitmap.capture()
                        val t = SystemClock.elapsedRealtime()
                        val (row, card) = reader.frame(handArea, centerArea, t)
                        report("DIAG batch $id hand=${row.labels()} center=$card " +
                            "elapsed=${SystemClock.elapsedRealtime() - t}ms")
                    } finally {
                        bitmap.recycle()
                    }
                }
                finish(Activity.RESULT_OK, Bundle())
                return
            }
            val dir = targetContext.dataDir
            val actualFiles = dir.listFiles().orEmpty().filter {
                it.isFile && it.extension.lowercase() in setOf("jpg", "png")
            }.map { it.name }.toSet()
            checkReading("fixture inventory", filenames.values.toSortedSet().joinToString(","),
                actualFiles.toSortedSet().joinToString(","))
            val rows = mutableMapOf<String, List<Rank?>?>()
            val centers = mutableMapOf<String, CenterCard?>()
            val readTimes = mutableListOf<Long>()
            var passedFrames = 0
            for ((id, expected) in frames) {
                val file = java.io.File(dir, filename(id))
                val bitmap = requireNotNull(BitmapFactory.decodeFile(file.path)) { file.name }
                val (dealt, pile) = bitmap.capture()
                val t = SystemClock.elapsedRealtime()
                val (row, card) = reader.frame(dealt, pile, tick())
                val elapsed = SystemClock.elapsedRealtime() - t
                readTimes.add(elapsed)
                rows[id] = row
                centers[id] = card
                val actual = row.labels() + "/" + card?.rank.label()
                if (actual == expected) passedFrames++
                checkReading(id, expected, actual, " batch=${elapsed}ms center=$card")
                if (extra) {
                    val (cards, played) = expected.split("/")
                    val burnBanner = id == "20261218_090723"
                    if (cards.isNotEmpty() && cards != "!") {
                        val cut = bitmap.area(hand.copy(topPct = .751f))
                        checkReading("$id cut", cards, reader.hand(cut, pile).labels())
                    }
                    if (id == "20261217_200746") {
                        val old = bitmap.area(hand.copy(leftPct = .12314815f, rightPct = .86296296f))
                        checkReading("$id side", cards, reader.hand(old, pile).labels())
                    }
                    if (id in setOf("20261217_195234", "20261217_200705")) {
                        val cut = bitmap.area(center.copy(topPct = .35f))
                        checkReading("$id cut-center", played, reader.center(cut).label())
                    }
                    if (played in setOf("T", "A") && !burnBanner) {
                        val cut = bitmap.area(center.copy(topPct = .344f))
                        checkReading("$id cut-divider", played, reader.center(cut).label())
                    }
                    val auto = reader.centerCard(bitmap.area(anchor))
                    checkReading("$id auto", played, auto?.rank.label())
                    if (id == "20261217_083235") centers["auto"] = auto
                    if (played != "-" && !burnBanner && (!id.startsWith("session-") || played == "T")) {
                        for (angle in listOf(17, 45, 90, 135, 180, 225, 270, 315)) {
                            val turned = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                            val canvas = Canvas(turned)
                            canvas.rotate(angle.toFloat(), bitmap.width * .5f, bitmap.height * .382f)
                            canvas.drawBitmap(bitmap, 0f, 0f, null)
                            val rotated = reader.centerCard(turned.area(anchor))
                            checkReading("$id turn=$angle", played, rotated?.rank.label())
                            if (id == "20261217_200821" && angle == 90) centers["turned"] = rotated
                            if (angle == 315 && played in setOf("T", "A")) {
                                val cut = turned.area(anchor.copy(topPct = .344f))
                                checkReading("$id turn=$angle cut", played, reader.center(cut).label())
                            }
                            turned.recycle()
                        }
                    }
                }
                bitmap.recycle()
            }
            report("ORIGINALS $passedFrames/${frames.size}")
            report("BATCH latency median=${readTimes.sorted()[readTimes.size / 2]}ms p95=${readTimes.sorted()[(readTimes.size * .95).toInt()]}ms")
            if (extra) {
                runChecks("deal scenarios") { verifyDeals(rows, centers) }
                runChecks("rapid producer") { verifyRapidFrames(reader) }
                runChecks("panel rendering") {
                    checkPanel(this)
                    checkReading("panel", "OK", "OK", " single dots, duplicate tens, removal, fixed labels")
                }
            }
            report("TOTAL $checked checks, $failed failures")
            finish(if (failed == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
        } catch (e: Throwable) {
            failed++
            report(e.stackTraceToString())
            report("TOTAL $checked checks, $failed failures")
            finish(Activity.RESULT_CANCELED, Bundle())
        } finally {
            client.close()
        }
    }

    private fun tick(): Long { clock += 100; return clock }

    /** Independent saved readings form controlled scenarios, never an assumed continuous match. */
    private fun verifyDeals(rows: Map<String, List<Rank?>?>, centers: Map<String, CenterCard?>) {
        val tracker = DeckTrackerImpl()
        val events = FrameEvents(tracker)
        val full = tracker.state.value.totalLeft
        fun verify(tag: String, round: Int, seen: Int, dots: String) {
            val state = tracker.state.value
            val expected = dots.toSortedSet().joinToString("")
            val held = state.handRanks.map { it.label() }.sorted().joinToString("")
            checkReading(tag, "R$round/${full - seen}/$expected",
                "R${state.round}/${state.totalLeft}/$held", " round/total/dots")
        }
        fun row(time: String) = rows["20261217_$time"]
        fun clear() = repeat(2) { events.hand(emptyList()) }
        fun deal(cards: List<Rank?>?) = repeat(2) { events.hand(cards) }
        fun play(id: String, weak: Boolean = false) {
            val card = centers[id]?.copy(capturedAtMs = tick())
            if (card == null) events.unknownCenter()
            else events.centerCard(if (weak) card.copy(corroborated = false) else card)
        }
        fun reset() { events.reset(); tracker.resetAll() }
        deal(row("200402"))
        verify("initial QQJ2", 1, 0, "QJ2")
        events.invalidate()
        deal(row("200402"))
        repeat(2) { play("20261217_195234") }
        verify("held jack played", 1, 1, "QJ2")
        clear()
        deal(row("195504"))
        verify("next four", 2, 1, "3A6")
        clear()
        val five = row("200746")
        events.hand(five?.map { it.takeUnless { card -> card == Rank.KING } })
        verify("five with missing K", 3, 1, "5T8A")
        deal(five)
        verify("five completed", 3, 1, "5TK8A")
        events.hand(five?.filterNot { it == Rank.TEN })
        deal(row("200821"))
        verify("shrinking hand", 3, 1, "58A")
        clear()
        deal(row("182911"))
        verify("new cycle", 1, 0, "63Q5")
        checkReading("synced", "true", tracker.state.value.isSynced.toString())
        report("DEALS R1 > R2 > R3 > R1, remaining=${tracker.state.value.totalLeft}")

        reset()
        events.hand(five)
        verify("200746", 3, 0, "5TK8A")
        repeat(2) { events.hand(row("200821")); play("20261217_200821") }
        verify("200746 to 200821", 3, 1, "58A")
        events.hand(null)
        events.hand(listOf(Rank.FIVE, null, Rank.ACE))
        verify("short unreadable hand", 3, 1, "58A")

        reset()
        events.hand(five)
        checkReading("ten suits", "SPADES/CLUBS",
            "${centers["20261217_083235"]?.suit}/${centers["20261217_200821"]?.suit}")
        repeat(3) { play("20261217_083235") }
        events.invalidate()
        repeat(2) { play("auto") }
        verify("same center after crop change", 3, 1, "5TK8A")
        repeat(3) { play("20261217_200821") }
        verify("different suit", 3, 2, "5TK8A")
        repeat(3) { play("turned") }
        verify("same ten after rotation", 3, 2, "5TK8A")

        for (start in listOf(row("200402"), five)) {
            reset()
            deal(start)
            tracker.onCenterCardPlayed(Rank.TWO)
            val saved = tracker.state.value
            deal(start?.take(3))
            deal(row("195504"))
            checkReading("regrowth R${saved.round}", "${saved.round}/${full - 1}",
                "${tracker.state.value.round}/${tracker.state.value.totalLeft}")
            if (start?.size == 4) {
                deal(five)
                checkReading("active four to five", "1/${full - 1}",
                    "${tracker.state.value.round}/${tracker.state.value.totalLeft}")
            }
            events.hand(emptyList())
            events.hand(null)
            events.hand(emptyList())
            deal(row("195504"))
            checkReading("interrupted empty R${saved.round}", "${saved.round}/${full - 1}",
                "${tracker.state.value.round}/${tracker.state.value.totalLeft}")
        }

        reset()
        repeat(2) { play("20261218_015345") }
        repeat(2) { play("20261218_015622") }
        checkReading("similar six then nine", (full - 2).toString(), tracker.state.value.totalLeft.toString())
        checkReading("six counted", (tracker.copiesPerRank - 1).toString(),
            tracker.state.value.remaining[Rank.SIX].toString())
        checkReading("nine counted", (tracker.copiesPerRank - 1).toString(),
            tracker.state.value.remaining[Rank.NINE].toString())

        reset()
        val burnedTen = centers["20261218_090723"]
        checkReading("burned ten recovered", "T", burnedTen?.rank.label())
        // Keep the weak-confirmation test independent of a failed fixture-recognition check.
        val weakTen = requireNotNull(burnedTen ?: centers["20261217_083235"])
        events.centerCard(weakTen.copy(corroborated = false, capturedAtMs = tick()))
        checkReading("weak first frame", full.toString(), tracker.state.value.totalLeft.toString())
        events.unknownCenter()
        events.centerCard(weakTen.copy(corroborated = false, capturedAtMs = tick()))
        checkReading("weak interrupted", full.toString(), tracker.state.value.totalLeft.toString())
        events.centerCard(weakTen.copy(corroborated = false, capturedAtMs = tick()))
        checkReading("weak confirmed", (full - 1).toString(), tracker.state.value.totalLeft.toString())
    }

    /** A real 350 ms producer feeds the same bounded queue and batch OCR used by capture. */
    private fun verifyRapidFrames(reader: FaceReader) {
        val inputs = listOf("20261218_091334", "20261218_092131", "20261218_091159").map { id ->
            val bitmap = requireNotNull(BitmapFactory.decodeFile(java.io.File(targetContext.dataDir, filename(id)).path))
            try { bitmap.capture() } finally { bitmap.recycle() }
        }
        val queue = SnapshotQueue<Triple<CardArea, CardArea, Long>>()
        val tracker = DeckTrackerImpl()
        val events = FrameEvents(tracker)
        val start = SystemClock.elapsedRealtime()
        val producer = Thread {
            inputs.forEachIndexed { index, (handArea, centerArea) ->
                val due = start + index * 350L
                val wait = due - SystemClock.elapsedRealtime()
                if (wait > 0) SystemClock.sleep(wait)
                queue.offer(Triple(handArea, centerArea, SystemClock.elapsedRealtime()), centerArea.signature())
            }
        }
        val ranks = mutableListOf<Rank?>()
        val captureTimes = mutableListOf<Long>()
        val latencies = mutableListOf<Long>()
        producer.start()
        while (producer.isAlive || queue.size > 0) {
            val item = queue.take()
            if (item == null) { SystemClock.sleep(1); continue }
            val (frame, gap) = item
            if (gap) events.unknownCenter()
            val (handArea, centerArea, capturedAt) = frame
            val t = SystemClock.elapsedRealtime()
            val (row, card) = reader.frame(handArea, centerArea, capturedAt)
            latencies.add(SystemClock.elapsedRealtime() - t)
            ranks.add(card?.rank)
            captureTimes.add(capturedAt)
            events.hand(row)
            if (card != null) {
                checkReading("rapid strong ${card.rank}", "true", card.corroborated.toString())
                events.centerCard(card)
            } else events.unknownCenter()
        }
        producer.join()
        checkReading("rapid order", "T,J,5", ranks.joinToString(",") { it.label() })
        checkReading("rapid distinct count", "49", tracker.state.value.totalLeft.toString())
        checkReading("rapid queue overflow", "0", queue.dropped.toString())
        checkReading("rapid timestamps", "true", captureTimes.zipWithNext().all { (a, b) -> b > a }.toString())
        report("RAPID 350ms production queue, reads=${latencies.joinToString(",")}ms elapsed=${SystemClock.elapsedRealtime() - start}ms dropped=${queue.dropped}")
    }

    private inline fun runChecks(name: String, checks: () -> Unit) {
        try {
            checks()
        } catch (e: Throwable) {
            checked++
            failed++
            report("FAIL $name ${e.stackTraceToString()}")
        }
    }

    private fun checkReading(id: String, expected: String, actual: String, suffix: String = "") {
        checked++
        if (expected != actual) { failed++; report("FAIL $id expected=$expected got=$actual$suffix") }
        else if (suffix.isNotEmpty()) report("OK $id $actual$suffix")
    }

    private fun Rank?.label() = if (this == null) "-" else "A23456789TJQK"[ordinal].toString()
    private fun List<Rank?>?.labels() = this?.joinToString("") { it.label() } ?: "!"

    private fun Bitmap.capture(): Pair<CardArea, CardArea> {
        ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).use { images ->
            val canvas = images.surface.lockCanvas(null)
            canvas.drawBitmap(this, 0f, 0f, null)
            images.surface.unlockCanvasAndPost(canvas)
            return requireNotNull(images.acquireLatestImage()).use { it.crop(hand) to it.crop(center) }
        }
    }

    private fun Bitmap.area(roi: RoiBox): CardArea {
        val rect = roi.bounds(width, height)
        val data = IntArray(rect.width() * rect.height())
        getPixels(data, 0, rect.width(), rect.left, rect.top, rect.width(), rect.height())
        return CardArea(data, rect.width(), rect.height(), width, rect.left, rect.top)
    }
}
