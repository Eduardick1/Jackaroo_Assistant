package com.jackaroo.screencatch.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TenDiscardBannerTest {
    @Test fun flatWoodHasNoWord() {
        assertEquals(false, tenDiscardBanner(IntArray(344 * 120) { 0xffe6ba76.toInt() },
            344, 120, 1080, 368, 848))
    }

    @Test fun redRectangleIsUnknownRatherThanAPlayedTenOrReliableAbsence() {
        assertNull(tenDiscardBanner(IntArray(344 * 120) { 0xffdf432a.toInt() },
            344, 120, 1080, 368, 848))
    }

    @Test fun isolatedRedNumeralCannotEstablishBanner() {
        val pixels = IntArray(344 * 120) { 0xfff0eeee.toInt() }
        for (y in 25..90) for (x in 140..180) pixels[y * 344 + x] = 0xffb02020.toInt()
        assertEquals(false, tenDiscardBanner(pixels, 344, 120, 1080, 368, 848))
    }

    @Test fun clippedOrMisplacedRegionCannotConfirmAbsence() {
        assertNull(tenDiscardBanner(IntArray(200 * 120), 200, 120, 1080, 440, 848))
        assertNull(tenDiscardBanner(IntArray(344 * 60), 344, 60, 1080, 368, 890))
        assertNull(tenDiscardBanner(IntArray(10), 344, 120, 1080, 368, 848))
    }
}
