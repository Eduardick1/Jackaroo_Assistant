package com.jackaroo.screencatch.vision

import com.jackaroo.screencatch.model.Rank
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class RankTokensTest {
    @Test
    fun letterFacesAndTheAceMark() {
        assertEquals(Rank.JACK, tokenRank("J"))
        assertEquals(Rank.JACK, tokenRank("j"))
        assertEquals(Rank.JACK, tokenRank("J♦"))
        assertEquals(Rank.JACK, tokenRank("I"))
        assertEquals(Rank.QUEEN, tokenRank("Q"))
        assertEquals(Rank.QUEEN, tokenRank("12"))
        assertEquals(Rank.KING, tokenRank("K"))
        assertEquals(Rank.ACE, tokenRank("A"))
        assertEquals(Rank.ACE, tokenRank("1/11"))
        assertEquals(Rank.FOUR, tokenRank("-4"))
        assertEquals(Rank.TEN, tokenRank("10"))
        assertNull(tokenRank("1"))
    }

    @Test
    fun cornerLetterBeatsThePictureOnTheSameCard() {
        assertEquals(Rank.JACK, faceRank("J", "8", null, null))
        assertEquals(Rank.QUEEN, faceRank("Q", "12", null, null))
        assertEquals(Rank.JACK, faceRank("", "3", Rank.JACK, null))
        assertEquals(Rank.SIX, faceRank("9", "9", null, Rank.SIX))
        assertEquals(Rank.NINE, faceRank("", "6", null, Rank.NINE))
        assertNull(faceRank("", "", null, null))
    }

    @Test
    fun doubledOcrGlyphIsOneCardWhileElevenIsAnAceMark() {
        assertEquals(Rank.THREE, tokenRank("33"))
        assertEquals(Rank.TWO, tokenRank("22"))
        assertEquals(Rank.QUEEN, tokenRank("QQ"))
        assertEquals(Rank.ACE, tokenRank("11"))
        assertNull(tokenRank("23"))
    }

    @Test
    fun aVerifiedTenPictureAndLowerLabelCanRecoverAMisreadCorner() {
        for (lower in listOf("10", "1O", "I0", "IO", "l 0")) {
            assertEquals(Rank.TEN, faceRank("I", lower, Rank.TEN, null))
            assertEquals(Rank.TEN, faceRank("11", lower, Rank.TEN, null))
        }
        assertEquals(Rank.TEN, faceRank("1O", "", Rank.TEN, null))
        assertNull(tokenRank("IO"))
        assertNull(tokenRank("0"))
        assertEquals(Rank.JACK, faceRank("I", "IO", Rank.JACK, null))
        assertEquals(Rank.QUEEN, faceRank("Q", "12", Rank.QUEEN, null))
        assertEquals(Rank.ACE, faceRank("11", "1/11", Rank.ACE, null))
    }

    @Test
    fun separateCornerAndPictureCorroborateTheFace() {
        for ((corner, body, shape) in listOf(
            Triple("10", "10", Rank.TEN), Triple("J", "8", Rank.JACK),
            Triple("K", "", Rank.KING), Triple("Q", "12", Rank.QUEEN),
            Triple("5", "5", Rank.FIVE))) {
            val result = faceReading(corner, body, shape, null)
            assertEquals(shape, result.rank)
            assertTrue(result.corroborated)
        }
    }

    @Test
    fun weakCornersRequireMoreFramesAndConflictsCannotEstablishAPlay() {
        assertFalse(faceReading("I", "", null, null).corroborated)
        assertFalse(faceReading("11", "", null, null).corroborated)
        assertNull(faceReading("3", "5", null, Rank.FIVE).rank)
        assertNull(faceReading("K", "12", Rank.QUEEN, null).rank)
        assertTrue(faceReading("I", "10", Rank.TEN, null).corroborated)
        assertEquals(Rank.SIX, faceReading("9", "9", null, Rank.SIX).rank)
        assertFalse(faceReading("9", "9", null, Rank.SIX).corroborated)
    }

    @Test
    fun conflictingNumbersAndUnrelatedSixNineOverridesStayUnknown() {
        assertNull(faceReading("5", "3", null, null).rank)
        assertNull(faceReading("K", "6", null, Rank.SIX).rank)
        assertNull(faceReading("5", "9", null, Rank.NINE).rank)
        assertNull(faceReading("6", "5", null, Rank.SIX).rank)
        val jack = faceReading("J", "8", Rank.JACK, null)
        assertEquals(Rank.JACK, jack.rank)
        assertTrue(jack.corroborated)
        assertEquals(Rank.SIX, faceReading("9", "9", null, Rank.SIX).rank)
    }

    @Test
    fun separateCornerAndBodyDirectionsConfirmSixNineDespiteMissingOrInvertedOcr() {
        for (rank in listOf(Rank.SIX, Rank.NINE)) {
            val other = if (rank == Rank.SIX) "9" else "6"
            for ((corner, body) in listOf("" to "", other to other)) {
                val reading = faceReading(corner, body, null, rank, rank)
                assertEquals(rank, reading.rank)
                assertTrue(reading.corroborated)
            }
        }
    }

    @Test
    fun oneDirectionCannotConfirmASixNineAndOtherRankConflictsStayUnknown() {
        for (rank in listOf(Rank.SIX, Rank.NINE)) {
            val other = if (rank == Rank.SIX) Rank.NINE else Rank.SIX
            for (cornerDigit in listOf(null, other)) {
                val reading = faceReading("", "", null, rank, cornerDigit)
                assertEquals(rank, reading.rank)
                assertFalse(reading.corroborated)
            }
            assertNull(faceReading("5", "", null, rank, rank).rank)
            assertNull(faceReading("", "5", null, rank, rank).rank)
            assertFalse(faceReading("", "", null, null, rank).corroborated)
        }
    }

    @Test
    fun tenCornerRequiresTwoCompleteGlyphsAndAClosedZero() {
        val one = listOf("010", "110", "010", "010", "010", "010", "111")
        val zero = listOf("01110", "11011", "11011", "11011", "11011", "11011", "01110")
        val two = listOf("11110", "00011", "00011", "01110", "11000", "11000", "11111")
        fun corner(right: List<String>, left: Int = 5, top: Int = 5): Face = Face { x, y ->
            fun ink(glyph: List<String>, origin: Int): Boolean {
                val u = (x - origin)
                val v = (y - top)
                return u >= 0 && v >= 0 && v / 3 in glyph.indices &&
                    u / 3 in glyph[v / 3].indices && glyph[v / 3][u / 3] == '1'
            }
            if (ink(one, left) || ink(right, left + 12)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        assertTrue(corner(zero).tenCorner())
        assertTrue(corner(zero, top = 11).tenCorner())
        assertFalse(corner(two).tenCorner())
        assertFalse(corner(zero.toMutableList().apply { set(3, "00011") }).tenCorner())
        assertFalse(corner(zero, left = 2).tenCorner())
        assertFalse(corner(emptyList()).tenCorner())

        // A visible corner alone remains weak. The separate ten picture supplies corroboration.
        assertFalse(faceReading("10", "", null, null).corroborated)
        assertTrue(faceReading("10", "", Rank.TEN, null).corroborated)
    }

    @Test
    fun anExpandedCornerCanRecoverASlantedTenWithoutItsCoveredBody() {
        val one = listOf("010", "110", "010", "010", "010", "010", "111")
        val zero = listOf("01110", "11011", "11011", "11011", "11011", "11011", "01110")
        fun slanted(expanded: Boolean, oval: List<String> = zero): Face = Face(expandedCorner = expanded) { x, y ->
            val v = y - 7
            val u = x + v / 2
            fun ink(glyph: List<String>, left: Int): Boolean =
                v >= 0 && v / 3 in glyph.indices && u >= left &&
                    (u - left) / 3 in glyph[v / 3].indices && glyph[v / 3][(u - left) / 3] == '1'
            if (ink(one, 16) || ink(oval, 28)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        assertTrue(slanted(true).tenCorner())
        assertFalse(slanted(false).tenCorner())
        assertFalse(slanted(true, zero.toMutableList().apply { set(3, "00011") }).tenCorner())
        assertEquals(Rank.TEN, faceReading("10", "", null, null).rank)
        assertFalse(faceReading("10", "", null, null).corroborated)
    }
}
