package com.jackaroo.screencatch.vision

/** Red outline and yellow fill of the central СБРОС! artwork, sampled at 48 × 12. */
private val tenBannerRed = longArrayOf(
    0x5bc1f1fdfef8L, 0x83209030304L, 0xc81406030202L, 0xd98ce263f371L,
    0xdfc8f263f3f9L, 0x57c9d22102f9L, 0x5e49320203f9L, 0x7e08a3e27371L,
    0xd18c45e23223L, 0x881e04020307L, 0xdc7f1ce7838eL, 0xf7f7fc3ffffeL,
)
private val tenBannerYellow = longArrayOf(
    0xc00000001L, 0x27c9f0fcfcf8L, 0x27e3f9fcfdfcL, 0x2673199c0c8cL,
    0x20360d9c0c06L, 0x20360ddcfc06L, 0x20360cfdfc06L, 0x371c1d8c8eL,
    0x2e7398198dccL, 0x77e1f818fcf8L, 0x2180e0000070L, 0x0L,
)

internal fun CardArea.tenDiscardBanner(): Boolean? = tenDiscardBanner(
    pixels, width, height, screenWidth, left, top,
)

/** Unknown partial artwork cannot establish either a play or an appearance boundary. */
internal fun tenDiscardBanner(
    pixels: IntArray, width: Int, height: Int, screenWidth: Int, left: Int, top: Int,
): Boolean? {
    val scale = screenWidth / 1080f
    val w = 344 * scale
    val h = (80 * scale).toInt()
    if (width <= 0 || height <= 0 || screenWidth < 240 || pixels.size != width * height) return null
    val expectedX = 368 * scale - left
    val expectedY = (868 * scale).toInt() - top
    val drift = (12 * scale).toInt().coerceAtLeast(1)
    val step = (2 * scale).toInt().coerceAtLeast(1)
    fun red(p: Int): Boolean {
        val r = p ushr 16 and 255
        val g = p ushr 8 and 255
        val b = p and 255
        return r > 170 && g < 125 && b < 115 && r > g + 60
    }
    fun yellow(p: Int): Boolean {
        val r = p ushr 16 and 255
        val g = p ushr 8 and 255
        val b = p and 255
        return r > 235 && g > 165 && b < 210 && r > g + 5
    }
    val visibleLeft = maxOf(0, expectedX.toInt())
    val visibleRight = minOf(width, (expectedX + w).toInt())
    val visibleWidth = visibleRight - visibleLeft
    if (visibleWidth < w * .72f || expectedY < 0 || expectedY + h > height) return null
    var suspiciousRows = 0
    for (y in maxOf(0, expectedY - drift)..minOf(height - 1, expectedY + h + drift) step step) {
        var first = width
        var last = -1
        var n = 0
        for (x in visibleLeft until visibleRight step step) if (red(pixels[y * width + x])) {
            first = minOf(first, x)
            last = x
            n++
        }
        if (last - first > visibleWidth * .78f && n * step > visibleWidth * .16f) suspiciousRows++
    }
    for (x in expectedX.toInt() - drift..expectedX.toInt() + drift step step) {
        var columns = 0
        for (col in 0 until 48) if ((x + (col + .5f) * w / 48).toInt() in 0 until width) columns++
        if (columns < 35 || height < h) continue
        for (y in maxOf(0, expectedY - drift)..minOf(height - h, expectedY + drift) step step) {
            var anchors = 0
            var observed = 0
            for (col in intArrayOf(3, 7, 11, 15, 19, 23, 27, 31, 35, 39, 43, 46)) {
                val u = (x + (col + .5f) * w / 48).toInt()
                if (u !in 0 until width || tenBannerRed[0] and (1L shl col) == 0L) continue
                observed++
                if (red(pixels[(y + h / 24) * width + u])) anchors++
            }
            if (observed < 5 || anchors * 4 < observed * 3) continue
            var errors = 0
            var samples = 0
            for (row in 0 until 12) {
                val v = y + ((row + .5f) * h / 12).toInt()
                for (col in 0 until 48) {
                    val u = (x + (col + .5f) * w / 48).toInt()
                    if (u !in 0 until width) continue
                    val p = pixels[v * width + u]
                    if (red(p) != (tenBannerRed[row] and (1L shl col) != 0L)) errors++
                    if (yellow(p) != (tenBannerYellow[row] and (1L shl col) != 0L)) errors++
                    samples += 2
                }
            }
            if (errors * 100 <= samples * 12) return true
        }
    }
    return if (suspiciousRows * step >= h * .12f) null else false
}
