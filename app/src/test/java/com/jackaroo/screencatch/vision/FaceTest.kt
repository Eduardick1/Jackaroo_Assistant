package com.jackaroo.screencatch.vision

import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.Suit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FaceTest {
    @Test
    fun theActualPromptNineAndSixCornerMasksHaveOppositeApertures() {
        val nine = """
            ....#####....
            ...#######...
            ..#########..
            .###########.
            ############.
            #####...#####
            #####...#####
            #####...#####
            #####...#####
            #####...#####
            #####...#####
            #############
            .############
            .############
            ..###########
            ........#####
            ........#####
            .......#####.
            .###########.
            .##########..
            .##########..
            ..#######....
        """.trimIndent().lines()
        val six = """
            ......######..
            .....########.
            ...##########.
            ..###########.
            ..###########.
            .######.......
            .#####........
            .#########....
            ############..
            #############.
            #############.
            #############.
            ######...#####
            ######...#####
            ######...#####
            ######...#####
            .#####...#####
            .#####..######
            .############.
            ..###########.
            ..##########..
            ...#######....
        """.trimIndent().lines()
        fun face(glyph: List<String>) = Face(cornerOnly = true) { x, y ->
            if (glyph.getOrNull(y - 7)?.getOrNull(x - 11) == '#') -0x1000000 else -1
        }
        assertEquals(Rank.NINE, face(nine).cornerSixNine())
        assertEquals(Rank.SIX, face(six).cornerSixNine())
        val open = nine.toMutableList().also { it[8] = "......" + it[8].drop(6) }
        assertNull(face(open).cornerSixNine())
    }

    @Test
    fun aVerifiedPromptCanCoverWhitespaceBelowACompleteSuitCrown() {
        val spade = listOf(2, 6, 8, 10, 12, 12, 14, 15, 16, 14, 14, 10)
        val face = suitProfile(spade, 35, 47)
        assertEquals(Suit.SPADES, face.suit())
        assertNull(suitProfile(spade, 35, 39).suit())
    }

    @Test
    fun theVisibleFlatClubCrownSurvivesTheVerifiedPromptEdge() {
        val club = listOf(2, 5, 7, 9, 9, 9, 11, 13, 15, 15, 15, 14, 13)
        assertEquals(Suit.CLUBS, suitProfile(club, 33, 45).suit())
    }

    private fun suitProfile(widths: List<Int>, top: Int, hiddenFrom: Int) = Face(cornerOnly = true) { x, y ->
        val width = widths.getOrElse(y - top) { 0 }
        when {
            y >= hiddenFrom -> 0
            x >= 18 - width / 2 && x < 18 - width / 2 + width -> -0x1000000
            else -> -1
        }
    }

    @Test
    fun aCornerFingerprintIgnoresTheCoveredBody() {
        fun face(body: Boolean) = Face { x, y ->
            val corner = x in 7..21 && (y in 6..11 || y in 22..27 || y in 35..42)
            if (corner || body && x in 15..75 && y in 55..120) -0x1000000 else -1
        }
        assertNotEquals(0L, face(false).cornerFingerprint())
        assertEquals(face(false).cornerFingerprint(), face(true).cornerFingerprint())
        assertNotEquals(face(false).fingerprint(), face(true).fingerprint())
    }

    @Test
    fun aClippedCornerCannotSupplyAnIdentityFingerprint() {
        val face = Face { x, y -> if (x < 12 && y < 45) 0 else -0x1000000 }
        assertEquals(0L, face.cornerFingerprint())
    }

    @Test
    fun aSuitTailCannotExpandTheLargeFiveBounds() {
        val face = Face { x, y ->
            val five = x in 36..64 && (y in 63..69 || y in 85..91 || y in 107..113) ||
                x in 36..42 && y in 63..91 || x in 58..64 && y in 85..113
            val suitTail = x in 17..18 && y == 52
            if (five || suitTail) -0x1000000 else -1
        }
        assertEquals(Rank.FIVE, face.numeral())
    }

    @Test
    fun isolatedSuitPixelsCannotEstablishANumeral() {
        val face = Face { x, y -> if (x in 17..18 && y == 52) -0x1000000 else -1 }
        assertNull(face.numeral())
    }

    @Test
    fun separatePictureShapesAreNotAnAceDivider() {
        fun face(realRule: Boolean) = Face { x, y ->
            val rule = if (realRule) x in 19..74 && y in 97..99
                else (x in 20..43 || x in 48..70) && y in 98..102
            val lowerMarks = x in 30..63 && y in 110..113
            if (rule || lowerMarks) -0x1000000 else -1
        }
        assertNull(face(false).picture())
        assertEquals(Rank.ACE, face(true).picture())
    }

    @Test
    fun sparseRowsCannotBecomeAnAceDividerThroughTheirUnion() {
        val face = Face { x, y ->
            val sparsePicture = x in 19..36 && y == 97 || x in 37..54 && y == 98 ||
                x in 55..74 && y == 99
            val lowerMarks = x in 30..63 && y in 110..113
            if (sparsePicture || lowerMarks) -0x1000000 else -1
        }
        assertNull(face.picture())
    }

    @Test
    fun aBroadUnverifiedPictureCannotDefaultToAce() {
        assertNull(dividedPicture(true).picture())
    }

    @Test
    fun aCenteredMarbleWithADividerStillEstablishesAce() {
        assertEquals(Rank.ACE, dividedPicture(false).picture())
    }

    private fun dividedPicture(broad: Boolean) = Face { x, y ->
        val picture = if (broad) (x in 25..35 || x in 66..76) && y in 60..82
            else x in 42..57 && y in 68..85
        val rule = x in 19..74 && y in 97..99
        val lowerMarks = x in 30..63 && y in 110..113
        if (picture || rule || lowerMarks) -0x1000000 else -1
    }
}
