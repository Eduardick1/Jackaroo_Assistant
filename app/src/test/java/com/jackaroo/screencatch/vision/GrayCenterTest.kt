package com.jackaroo.screencatch.vision

import com.jackaroo.screencatch.model.Rank
import java.io.DataInputStream
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test

class GrayCenterTest {
    private fun area(name: String = "gray-discard-center.argb.gz"): CardArea {
        val resource = javaClass.getResourceAsStream("/$name")
        assumeNotNull(resource)
        return DataInputStream(GZIPInputStream(requireNotNull(resource))).use { input ->
            val w = input.readInt()
            val h = input.readInt()
            val screen = input.readInt()
            val left = input.readInt()
            val top = input.readInt()
            CardArea(IntArray(w * h) { input.readInt() }, w, h, screen, left, top)
        }
    }

    private fun CardArea.locator() = CenterFace(pixels, width, height, screenWidth)

    @Test fun displacedSmallGrayQueenHasItsOwnFace() {
        val area = area()
        val ordinary = area.locator()
        assertNotNull(ordinary.locate())
        val gray = area.locator()
        val face = gray.locateGray()
        assertNotNull(face)
        assertEquals(Rank.QUEEN, face!!.picture())
        assertTrue(gray.separateFrom(ordinary))
    }

    @Test fun whiteTopCannotBorrowTheCoveredGrayCardsPaper() {
        val area = area()
        for (y in 200..279) for (x in 145..345) area.pixels[y * area.width + x] = -0xa0a0b
        assertNull(area.locator().locateGray())
    }

    @Test fun separateGrayFragmentsCannotSupplyOneFace() {
        val area = area()
        for (y in 0 until area.height) for (x in 219..221) area.pixels[y * area.width + x] = -0xa0a0b
        assertNull(area.locator().locateGray())
    }

    @Test fun aGrayFaceBetweenCoarseAnglesStillHasItsOwnGeometry() {
        val face = area("gray-discard-center-95.argb.gz").locator().locateGray()
        assertNotNull(face)
        assertEquals(Rank.QUEEN, face!!.picture())
    }
}
