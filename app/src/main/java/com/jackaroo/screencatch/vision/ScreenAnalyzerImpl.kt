package com.jackaroo.screencatch.vision

import android.content.res.Resources
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.jackaroo.screencatch.model.AutoClickTarget
import com.jackaroo.screencatch.model.CenterCard
import com.jackaroo.screencatch.model.FrameReading
import com.jackaroo.screencatch.model.HandCardObservation
import com.jackaroo.screencatch.model.IDeckTracker
import com.jackaroo.screencatch.model.IScreenAnalyzer
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.RoiBox
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ScreenAnalyzerImpl(tracker: IDeckTracker) : IScreenAnalyzer {
    private val events = FrameEvents(tracker)
    private val autoClick = AutoClickGate()
    private var autoClickListener: ((AutoClickTarget) -> Unit)? = null
    private data class Zones(val hand: RoiBox, val center: RoiBox, val paused: Boolean)
    private val empty = RoiBox(0f, 0f, 0f, 0f)
    @Volatile private var zones = Zones(empty, empty, false)
    @Volatile private var lastFrameMs = 0L
    private val pendingFrames = SnapshotQueue<Snapshot>()
    private data class Snapshot(val config: Zones, val hand: CardArea, val center: CardArea, val time: Long)
    private var projection: MediaProjection? = null
    @Volatile private var reader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var handlerThread: HandlerThread? = null
    private var scope: CoroutineScope? = null
    private var recognizer: TextRecognizer? = null

    override fun setAutoClickListener(listener: ((AutoClickTarget) -> Unit)?) {
        autoClickListener = listener
        autoClick.invalidate()
    }

    // Configuration, the final check before publishing and FrameEvents all run on the main thread.
    override fun updateRoi(handBox: RoiBox, centerBox: RoiBox) {
        zones = Zones(handBox, centerBox, zones.paused)
        pendingFrames.clear()
        events.invalidate()
        autoClick.invalidate()
        lastFrameMs = 0L
    }

    override fun setCalibrating(active: Boolean) {
        if (active == zones.paused) return
        zones = zones.copy(paused = active)
        pendingFrames.clear()
        events.invalidate()
        autoClick.invalidate()
        lastFrameMs = 0L
    }

    override fun clearObservations() {
        zones = zones.copy()
        pendingFrames.clear()
        events.reset()
        autoClick.invalidate()
        lastFrameMs = 0L
    }

    override fun start(projection: MediaProjection, width: Int, height: Int) {
        stop()
        this.projection = projection
        try {
            val thread = HandlerThread("ScreenAnalyzer").also { it.start() }
            handlerThread = thread
            val handler = Handler(thread.looper)
            val source = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader = source
            val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer = client
            val faces = FaceReader(client)
            val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            scope = work
            val busy = AtomicBoolean()
            var handReadAt = 0L
            var handConfig: Zones? = null
            var recentButton: IntArray? = null
            var recentButtonConfig: Zones? = null
            var recentButtonAt = 0L
            fun schedule() {
                if (!busy.compareAndSet(false, true)) return
                val job = work.launch {
                    while (true) {
                        val (snapshot, gap) = pendingFrames.take() ?: break
                        val config = snapshot.config
                        if (zones !== config || source !== reader || config.paused) continue
                        val button = snapshot.hand.discardButtonBounds()
                        if (button != null) {
                            recentButton = button
                            recentButtonConfig = config
                            recentButtonAt = snapshot.time
                        }
                        val layout = handSlots(snapshot.hand, snapshot.center, button)
                        val readHand = button != null || events.needsTenHandRead || events.needsDiscardHandRead ||
                            handConfig !== config || snapshot.time - handReadAt >= 500L
                        if (readHand) {
                            handReadAt = snapshot.time
                            handConfig = config
                        }
                        val result = readSafely {
                            faces.readFrame(snapshot.hand.takeIf { readHand }, snapshot.center, snapshot.time, button)
                        }
                        val row = result?.hand ?: layout?.map { HandCardObservation(null, null) }
                        val card = result?.center
                        val blank = card == null && snapshot.center.isEmptyPile()
                        val board = card != null || snapshot.center.onBoard()
                        // Only animation classification may ignore the known control's fading gold.
                        val animationButton = button ?: recentButton?.takeIf {
                            events.needsDiscardHandRead && recentButtonConfig === config &&
                                snapshot.time - recentButtonAt in 0..3000
                        }
                        val animation = snapshot.hand.hasDealAnimation(animationButton, snapshot.center)
                        val controls = if (animation) null else if (button != null) true else if (board) false else null
                        val banner = if (result != null) result.tenDiscardVisible else snapshot.center.tenDiscardBanner()
                        withContext(Dispatchers.Main) {
                            if (zones === config && source === reader) {
                                if (gap) {
                                    events.invalidate()
                                    autoClick.invalidate()
                                }
                                val reading = FrameReading(row, card, controls, banner)
                                events.frame(reading, snapshot.time,
                                    ranksRead = readHand && result?.hand != null, boardVisible = board,
                                    dealAnimation = animation, emptyPile = blank)
                                val target = button?.let {
                                    AutoClickTarget(
                                        snapshot.hand.left + (it[0] + it[2]) / 2f,
                                        snapshot.hand.top + (it[1] + it[3]) / 2f,
                                        snapshot.time, width, height,
                                    )
                                }
                                val listener = autoClickListener
                                autoClick.observe(target, row, controls,
                                    ready = readHand && result?.hand != null && events.autoClickReady(row),
                                    boardVisible = board, dealAnimation = animation,
                                    enabled = listener != null, capturedAtMs = snapshot.time,
                                    nowMs = SystemClock.elapsedRealtime())?.let {
                                        events.onAutoClickRequested(it.capturedAtMs)
                                        listener?.invoke(it)
                                    }
                            }
                        }
                    }
                }
                job.invokeOnCompletion {
                    busy.set(false)
                    if (source === reader && pendingFrames.size > 0) schedule()
                }
            }
            source.setOnImageAvailableListener({ images ->
                val image = try { images.acquireLatestImage() } catch (_: IllegalStateException) { null }
                    ?: return@setOnImageAvailableListener
                val config = zones
                val now = SystemClock.elapsedRealtime()
                image.use {
                    if (images !== reader || config.paused || now - lastFrameMs < 350L) {
                        return@setOnImageAvailableListener
                    }
                    lastFrameMs = now
                    try {
                        val hand = image.crop(config.hand)
                        val center = image.crop(config.center)
                        pendingFrames.offer(Snapshot(config, hand, center, now),
                            center.signature() xor java.lang.Long.rotateLeft(hand.signature(), 13))
                        schedule()
                    } catch (_: RuntimeException) {
                        // A rotated or changing projection can briefly expose an incompatible plane.
                    }
                }
            }, handler)
            virtualDisplay = projection.createVirtualDisplay(
                "jackaroo-screen", width, height, Resources.getSystem().displayMetrics.densityDpi.coerceAtLeast(1),
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, source.surface, null, handler,
            )
        } catch (_: RuntimeException) {
            stop()
        }
    }

    override fun stop() {
        val old = reader
        reader = null
        pendingFrames.clear()
        scope?.cancel()
        scope = null
        virtualDisplay?.release()
        virtualDisplay = null
        old?.setOnImageAvailableListener(null, null)
        // An in-flight callback owns a direct buffer until its image.use block finishes.
        val thread = handlerThread
        if (thread == null || !Handler(thread.looper).post { old?.close() }) old?.close()
        thread?.quitSafely()
        handlerThread = null
        runCatching { recognizer?.close() }
        recognizer = null
        runCatching { projection?.stop() }
        projection = null
        pendingFrames.clear()
        events.invalidate()
        autoClick.invalidate()
        lastFrameMs = 0L
    }

}

private inline fun <T> readSafely(read: () -> T): T? = try {
    read()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

internal fun RoiBox.bounds(width: Int, height: Int) = Rect(
    (leftPct * width).toInt().coerceIn(0, width),
    (topPct * height).toInt().coerceIn(0, height),
    (rightPct * width).toInt().coerceIn(0, width),
    (bottomPct * height).toInt().coerceIn(0, height),
)

/** Read just the two boxes. The last row need not include the row-stride padding. */
internal fun Image.crop(box: RoiBox): CardArea {
    val rect = box.bounds(width, height)
    val plane = planes[0]
    require(plane.pixelStride == 4 && plane.rowStride % 4 == 0 && !rect.isEmpty)
    val buffer = plane.buffer.duplicate().order(ByteOrder.BIG_ENDIAN).asIntBuffer()
    val w = rect.width()
    val h = rect.height()
    val pixels = IntArray(w * h)
    for (row in 0 until h) {
        buffer.position((rect.top + row) * (plane.rowStride / 4) + rect.left)
        buffer.get(pixels, row * w, w)
    }
    // RGBA bytes, read big endian, become Android ARGB ints.
    for (i in pixels.indices) pixels[i] = Integer.rotateRight(pixels[i], 8)
    return CardArea(pixels, w, h, width, rect.left, rect.top)
}

internal class CardArea(
    val pixels: IntArray, val width: Int, val height: Int, val screenWidth: Int,
    val left: Int, val top: Int,
) {
    fun isEmptyPile(): Boolean {
        var wood = 0
        for (y in height / 4 until height * 3 / 4 step 3) for (x in width / 4 until width * 3 / 4 step 3) {
            val p = pixels[y * width + x]
            val r = p ushr 16 and 255
            val g = p ushr 8 and 255
            val b = p and 255
            if (r > 200 && g > 155 && r > g + 14 && g > b + 30) wood++
        }
        return wood * 36 > pixels.size * .90f
    }

    fun onBoard(): Boolean {
        var wood = 0
        for (i in pixels.indices step 13) {
            val p = pixels[i]
            val r = p ushr 16 and 255
            val g = p ushr 8 and 255
            val b = p and 255
            if (r > 165 && r > g + 14 && g > b + 30) wood++
        }
        return wood * 13 > pixels.size / 12
    }
}

/** A board-backed empty row differs from an unreadable or animated row. */
internal fun handSlots(
    area: CardArea, center: CardArea, button: IntArray? = area.discardButtonBounds(),
): List<Rect>? {
    val row = handLayout(area.pixels, area.width, area.height, area.screenWidth, button) ?: return null
    return row.takeUnless { it.isEmpty() && !center.onBoard() }
}

private fun CardArea.face(rect: Rect, button: IntArray? = null): Face = Face(cornerOnly = button != null) { u, v ->
    val x = rect.left + u * rect.width() / 100
    val y = rect.top + v * rect.height() / 142
    if (x !in 0 until width || y !in 0 until height ||
        button != null && x in button[0] until button[2] && y in button[1] until button[3]) 0
    else pixels[y * width + x]
}

internal fun FaceReader.hand(area: CardArea, center: CardArea): List<Rank?>? {
    val button = area.discardButtonBounds()
    val row = handSlots(area, center, button) ?: return null
    return readSafely { read(row.map { area.face(it, button) }) } ?: List(row.size) { null }
}

/** The first sheet cell is always the top center face. Hand labels share the same ML Kit task. */
internal fun FaceReader.frame(
    hand: CardArea?,
    center: CardArea,
    capturedAtMs: Long,
): Pair<List<Rank?>?, CenterCard?> {
    val reading = readFrame(hand, center, capturedAtMs)
    return reading.hand?.map { it.rank } to reading.center
}

internal fun FaceReader.readFrame(
    hand: CardArea?,
    center: CardArea,
    capturedAtMs: Long,
    button: IntArray? = hand?.discardButtonBounds(),
): FrameReading {
    val locator = CenterFace(center.pixels, center.width, center.height, center.screenWidth)
    val top = locator.locate()
    val grayLocator = CenterFace(center.pixels, center.width, center.height, center.screenWidth)
    val gray = grayLocator.locateGray()?.takeIf { top == null || grayLocator.separateFrom(locator) }
    val row = hand?.let { handSlots(it, center, button) }
    val handFaces = if (hand != null && row != null) row.map { hand.face(it, button) } else emptyList()
    val centerFaces = listOfNotNull(gray, top)
    val faces = centerFaces + handFaces
    val readings = readSafely { readEvidence(faces) } ?: faces.map { com.jackaroo.screencatch.model.RankReading(null) }
    val offset = centerFaces.size
    val labels = row?.indices?.map {
        HandCardObservation(readings[it + offset].rank, handFaces[it].suit(), handFaces[it].cornerFingerprint())
    }
    val reading = readings.getOrNull(if (gray == null) 0 else 1).takeIf { top != null }
    val grayReading = readings.firstOrNull().takeIf { gray != null }
    val useGray = grayReading?.corroborated == true && reading?.corroborated != true
    val face = if (useGray) gray else top
    val evidence = if (useGray) grayReading else reading
    val selected = if (useGray) grayLocator else locator
    val card = if (face != null && evidence?.rank != null) {
        selected.card(evidence.rank, face, center).copy(
            corroborated = evidence.corroborated, capturedAtMs = capturedAtMs)
    } else null
    val board = card != null || center.onBoard()
    val animation = hand?.hasDealAnimation(button, center) == true
    val visibility = if (animation) null else if (button != null) true else if (hand != null && board) false else null
    return FrameReading(labels, card, visibility, center.tenDiscardBanner())
}

internal fun FaceReader.center(area: CardArea): Rank? = centerCard(area)?.rank

internal fun FaceReader.centerCard(area: CardArea): CenterCard? = frame(null, area, 0L).second

/** Quantized samples only coalesce equivalent pending snapshots, not confirmed plays. */
internal fun CardArea.signature(): Long {
    var hash = -3750763034362895579L
    for (row in 0 until 20) for (col in 0 until 16) {
        val x = (col * width / 16).coerceAtMost(width - 1)
        val y = (row * height / 20).coerceAtMost(height - 1)
        val p = pixels[y * width + x]
        val sample = ((p ushr 21) and 7) or ((p ushr 10) and 56) or ((p ushr 3) and 448)
        hash = (hash xor sample.toLong()) * 1099511628211L
    }
    return hash
}
