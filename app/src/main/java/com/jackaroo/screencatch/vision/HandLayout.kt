package com.jackaroo.screencatch.vision

import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.roundToInt

/** Rectangles are relative to the crop. Only a clear green table means an empty hand. */
internal fun handLayout(
    pixels: IntArray, width: Int, height: Int, screenWidth: Int, button: IntArray? = null,
): List<Rect>? {
    if (width <= 0 || height <= 0 || screenWidth <= 0 || pixels.size != width * height) return null
    val rows = IntArray(height)
    val columns = IntArray(width)
    val preview = screenshotPreview(pixels, width, height, screenWidth)
    var green = 0
    var gold = 0
    var observed = 0
    var i = 0
    for (y in rows.indices) for (x in columns.indices) {
        val color = pixels[i++]
        if (preview != null && x in preview) continue
        if (button != null && x in button[0] until button[2] && y in button[1] until button[3]) continue
        observed++
        val r = color shr 16 and 255
        val g = color shr 8 and 255
        val b = color and 255
        val low = minOf(r, g, b)
        if (low > 130 && maxOf(r, g, b) - low < 42) {
            rows[y]++
            columns[x]++
        } else if (g > 65 && g - r > 23 && g - b in 5..51) {
            green++
        } else if (r - b > 65 && g - b > 28) {
            gold++
        }
    }
    // The backs during a deal and the results banner have broad gold areas.
    if (gold > observed * 0.02f) return null

    // Both layouts use the same face size. Four spaced cards span as much as five overlapping ones.
    val cardWidth = (screenWidth * 0.172f).roundToInt().coerceAtLeast(1)
    val cardHeight = (screenWidth * 0.245f).roundToInt().coerceAtLeast(1)
    if (button != null) {
        // Masking the body can leave a one-pixel corner-ink notch in an otherwise solid slot.
        for (x in button[0] + 1 until button[2] - 1) {
            if (columns[x] <= cardHeight / 4 && columns[x - 1] > cardHeight / 4 &&
                columns[x + 1] > cardHeight / 4) columns[x] = minOf(columns[x - 1], columns[x + 1])
        }
    }
    // A thumbnail can hide a real card and leave only a narrow paper strip beside its frame.
    if (preview != null && columns.bands(cardHeight / 4, cardWidth / 40).any { span ->
            span.last + 1 - span.first < cardWidth / 10 &&
                (abs(span.last - preview.first) <= 3 || abs(span.first - preview.last) <= 3)
        }) return null
    val spans = columns.bands(cardHeight / 4, cardWidth / 10)
    if (spans.isEmpty()) return if (button == null && green > observed * 0.96f) emptyList() else null
    rows.fill(0)
    // Floating screenshot controls outside the card columns must not lengthen the row.
    for (y in rows.indices) for (span in spans) for (x in span) {
        if (button != null && x in button[0] until button[2] && y in button[1] until button[3]) continue
        val color = pixels[y * width + x]
        val r = color shr 16 and 255
        val g = color shr 8 and 255
        val b = color and 255
        val low = minOf(r, g, b)
        if (low > 130 && maxOf(r, g, b) - low < 42) rows[y]++
    }
    if (button != null) {
        // Join only the verified occlusion, with real paper required on both sides.
        if ((0 until button[1]).count { rows[it] > cardWidth / 3 } < cardHeight / 6 ||
            (button[3] until height).count { rows[it] > cardWidth / 3 } < cardHeight / 6) return null
        for (y in button[1] until button[3]) rows[y] = maxOf(rows[y], cardWidth / 3 + 1)
    }
    // The ace's divider can cross the whole face and separate two white bands.
    val row = rows.bands(cardWidth / 3, cardHeight / 3, cardHeight / 20).singleOrNull() ?: return null
    val top = row.origin(height, cardHeight) ?: return null
    val cards = ArrayList<Rect>(5)
    val step = (screenWidth * 0.135f).roundToInt().coerceAtLeast(1)
    for (span in spans) {
        val extra = (span.last + 1 - span.first - cardWidth).coerceAtLeast(0)
        val count = if (spans.size == 1) 1 + (extra + step / 2) / step else 1
        if (cards.size + count > 5) return null
        val left = span.origin(width, cardWidth + (count - 1) * step) ?: return null
        repeat(count) {
            val x = left + it * step
            cards.add(Rect(x, top, x + cardWidth, top + cardHeight))
        }
    }
    return cards
}

/** Samsung's screenshot preview is narrower than a card and extends below the hand crop. */
private fun screenshotPreview(pixels: IntArray, width: Int, height: Int, screenWidth: Int): IntRange? {
    fun white(x: Int, y: Int): Boolean {
        val color = pixels[y * width + x]
        val r = color shr 16 and 255
        val g = color shr 8 and 255
        val b = color and 255
        return minOf(r, g, b) > 185 && maxOf(r, g, b) - minOf(r, g, b) < 35
    }
    val searchWidth = minOf(width, (screenWidth * .24f).toInt())
    val rails = IntArray(searchWidth) { x ->
        if (!white(x, height - 1)) 0 else (0 until height).count { white(x, it) }
    }.bands(height * 2 / 3, 0).filter { it.last - it.first < screenWidth * .012f }
    for (left in rails) for (right in rails) {
        val span = right.last - left.first
        if (span < screenWidth * .13f || span > screenWidth * .16f) continue
        val margin = (screenWidth * .008f).toInt()
        return (left.first - margin).coerceAtLeast(0)..(right.last + margin).coerceAtMost(width - 1)
    }
    return null
}

/** Allow clipping at one crop edge. Reject stray fragments and faces still moving into place. */
private fun IntRange.origin(limit: Int, expected: Int): Int? {
    val end = last + 1
    val length = end - first
    if (first == 0 && end == limit) return null
    if (length < expected && first == 0) return end - expected
    if (length < expected && end == limit) return first
    return first.takeIf { abs(length - expected) <= expected / 10 }
}

private fun IntArray.bands(minPixels: Int, minLength: Int, maxGap: Int = 0): List<IntRange> = buildList {
    var start = 0
    var end = -1
    for (i in 0..this@bands.size) {
        if (i < this@bands.size && this@bands[i] > minPixels) {
            if (end < 0) start = i
            end = i
        } else if (end >= 0 && (i == this@bands.size || i - end > maxGap)) {
            if (end + 1 - start > minLength) add(start..end)
            end = -1
        }
    }
}
