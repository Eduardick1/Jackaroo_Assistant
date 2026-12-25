package com.jackaroo.screencatch.vision

/** The saved button artwork, sampled only inside its outlined text (48 columns by 12 rows). */
private val discardText = longArrayOf(
    0x108L, 0x52L, 0x22105c488d2cL, 0x4c0822240230L,
    0x3ab9b6aaaaa0L, 0x58822233330L, 0x75ba22332220L, 0x88822a20202L,
    0x7579eb5ddb5cL, 0x200L, 0x600L, 0x0L,
)

/** Crop-relative bounds. Gold color alone never establishes the discard button. */
internal fun CardArea.discardButtonBounds(): IntArray? {
    val w = (screenWidth * 391f / 1080).toInt()
    val h = (screenWidth * 110f / 1080).toInt()
    if (w < 80 || h < 22 || height < h) return null
    val expectedLeft = (screenWidth - w) / 2 - left
    val drift = (screenWidth * .009f).toInt()
    fun pixel(x: Int, y: Int) = pixels[y * width + x]
    fun gold(p: Int): Boolean {
        val r = p ushr 16 and 255
        val g = p ushr 8 and 255
        val b = p and 255
        return r > 220 && g in 120..250 && b < 130 && r > g + 8
    }
    var best: IntArray? = null
    var difference = 50
    for (x in expectedLeft - drift..expectedLeft + drift) {
        if (x < 0 || x + w >= width) continue
        for (y in 0..height - h) {
            // Both long gold edges must surround the text, at the reference aspect ratio.
            var edges = 0
            for (i in 0 until 16) {
                val u = x + w * (i + 2) / 20
                if (gold(pixel(u, y + h * 9 / 100))) edges++
                if (gold(pixel(u, y + h * 91 / 100))) edges++
            }
            if (edges < 29) continue
            var changed = 0
            for (row in discardText.indices) {
                var bits = 0L
                for (col in 0 until 48) {
                    val u = x + ((22 + (col + .5f) * 349 / 48) * w / 391).toInt()
                    val v = y + ((24 + (row + .5f) * 66 / 12) * h / 110).toInt()
                    val p = pixel(u, v)
                    if ((p ushr 8 and 255) < 120 && (p and 255) < 85) {
                        bits = bits or (1L shl col)
                    }
                }
                changed += java.lang.Long.bitCount(bits xor discardText[row])
                if (changed >= difference) break
            }
            if (changed < difference) {
                difference = changed
                best = intArrayOf(x, y, x + w, y + h)
            }
        }
    }
    return best
}

/** Broad gold outside a verified control is the same unavailable layout rejected before. */
internal fun CardArea.hasDealAnimation(button: IntArray?, center: CardArea? = null): Boolean {
    var gold = 0
    var observed = 0
    for (y in 0 until height step 3) for (x in 0 until width step 3) {
        if (button != null && x in button[0] until button[2] && y in button[1] until button[3]) continue
        val p = pixels[y * width + x]
        val r = p ushr 16 and 255
        val g = p ushr 8 and 255
        val b = p and 255
        val low = minOf(r, g, b)
        observed++
        if (!(low > 130 && maxOf(r, g, b) - low < 42) && r - b > 65 && g - b > 28) gold++
    }
    return gold > observed * .02f || center?.hasCenterBacks() == true
}

/** Warm card backs with cream lettering differ from the broad neutral paper of a top face. */
private fun CardArea.hasCenterBacks(): Boolean {
    var back = 0
    var paper = 0
    var observed = 0
    for (y in 0 until height step 3) for (x in 0 until width step 3) {
        val p = pixels[y * width + x]
        val r = p ushr 16 and 255
        val g = p ushr 8 and 255
        val b = p and 255
        if (r > 150 && g in 66..154 && b < 80 && r - g > 45 && g - b > 20) back++
        if (minOf(r, g, b) > 180 && maxOf(r, g, b) - minOf(r, g, b) < 35) paper++
        observed++
    }
    return back > observed * .10f && paper < observed * .04f
}
