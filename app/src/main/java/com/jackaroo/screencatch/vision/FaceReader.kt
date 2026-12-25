package com.jackaroo.screencatch.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognizer
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.RankReading
import com.jackaroo.screencatch.model.Suit

/** Project a face onto a 100 × 142 grid so masks are independent of screen size and fan spacing. */
internal class Face(
    val expandedCorner: Boolean = false,
    val cornerOnly: Boolean = false,
    private val sample: (Int, Int) -> Int,
) {
    private val mask = IntArray(100 * 142) { p ->
        val color = sample(p % 100, p / 100)
        val r = color ushr 16 and 255
        val g = color ushr 8 and 255
        val b = color and 255
        val ink = color != 0 && g < 125 &&
            (r > g + 35 && r > b + 35 || b >= g && r < 115 && b > r - 12)
        if (ink) Color.BLACK else Color.WHITE
    }

    private fun count(l: Int, t: Int, r: Int, b: Int): Int {
        var n = 0
        for (y in t until b) for (x in l until r) if (mask[y * 100 + x] == Color.BLACK) n++
        return n
    }

    val strayInk = count(55, 3, 97, 46)
    val cornerInk = count(3, 3, 31, 32) + count(9, 33, 25, 46)

    /** ML Kit can invert 6/9 even upright. Compare the two apertures in the short label alone. */
    fun cornerSixNine(): Rank? {
        var left = 30
        var right = 0
        var top = 32
        var bottom = 0
        for (y in 3 until 32) for (x in 3 until 30) {
            if (sample(x, y) == 0) return null
            if (mask[y * 100 + x] != Color.BLACK) continue
            left = minOf(left, x)
            right = maxOf(right, x + 1)
            top = minOf(top, y)
            bottom = maxOf(bottom, y + 1)
        }
        val w = right - left
        val h = bottom - top
        if (w !in 8..22 || h !in 17..29) return null
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var holes = 0
        var holeY = 0f
        for (start in seen.indices) {
            if (seen[start] || mask[(top + start / w) * 100 + left + start % w] == Color.BLACK) continue
            var size = 1
            stack[0] = start
            seen[start] = true
            var area = 0
            var sumY = 0
            var edge = false
            while (size > 0) {
                val p = stack[--size]
                val x = p % w
                val y = p / w
                area++
                sumY += y
                if (x == 0 || x == w - 1 || y == 0 || y == h - 1) edge = true
                for (dy in -1..1) for (dx in -1..1) {
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) != 1) continue
                    val u = x + dx
                    val v = y + dy
                    if (u !in 0 until w || v !in 0 until h) continue
                    val next = v * w + u
                    if (!seen[next] && mask[(top + v) * 100 + left + u] == Color.WHITE) {
                        seen[next] = true
                        stack[size++] = next
                    }
                }
            }
            if (!edge && area >= 3) {
                holes++
                holeY = sumY.toFloat() / area
            }
        }
        if (holes != 1) return null
        fun stroke(u: Int, v: Int): Int {
            val x = left + w * u / 100
            val y = top + h * v / 100
            return count(x - 1, y - 2, x + 2, y + 3)
        }
        val upperRight = stroke(80, 30)
        val lowerLeft = stroke(20, 70)
        return when {
            upperRight >= 11 && lowerLeft <= 6 && holeY < h * .45f -> Rank.NINE
            lowerLeft >= 11 && upperRight <= 6 && holeY > h * .55f -> Rank.SIX
            else -> null
        }
    }

    /** Ten has two complete corner glyphs, a narrow upright and an enclosed oval. */
    fun tenCorner(): Boolean {
        val right = if (expandedCorner) 44 else 36
        val bottom = if (expandedCorner) 42 else 35
        val seen = BooleanArray(mask.size)
        val groups = mutableListOf<List<Int>>()
        for (y in 3 until bottom) for (x in 3 until right) {
            val start = y * 100 + x
            if (seen[start] || mask[start] != Color.BLACK) continue
            val group = mutableListOf<Int>()
            val stack = java.util.ArrayDeque<Int>()
            stack.add(start)
            seen[start] = true
            while (stack.isNotEmpty()) {
                val p = stack.removeLast()
                group.add(p)
                val u = p % 100
                val v = p / 100
                for (dy in -1..1) for (dx in -1..1) {
                    val a = u + dx
                    val b = v + dy
                    if (a !in 3 until right || b !in 3 until bottom) continue
                    val next = b * 100 + a
                    if (!seen[next] && mask[next] == Color.BLACK) {
                        seen[next] = true
                        stack.add(next)
                    }
                }
            }
            if (group.size >= 12 && group.maxOf { it / 100 } - group.minOf { it / 100 } >= 15) {
                groups.add(group)
            }
        }
        if (groups.size != 2) return false
        val sorted = groups.sortedBy { group -> group.minOf { it % 100 } }
        fun bounds(group: List<Int>) = intArrayOf(group.minOf { it % 100 }, group.minOf { it / 100 },
            group.maxOf { it % 100 }, group.maxOf { it / 100 })
        val one = bounds(sorted[0])
        val zero = bounds(sorted[1])
        val ow = one[2] - one[0] + 1
        val zw = zero[2] - zero[0] + 1
        val oh = one[3] - one[1] + 1
        val zh = zero[3] - zero[1] + 1
        // A partly covered face can retain a slant, so the glyph bounds may overlap horizontally.
        val ordered = if (expandedCorner) {
            val oneX = sorted[0].sumOf { it % 100 }.toFloat() / sorted[0].size
            val zeroX = sorted[1].sumOf { it % 100 }.toFloat() / sorted[1].size
            zero[0] > one[0] && zeroX - oneX >= zw * .5f
        } else zero[0] > one[2]
        if (one[0] <= 3 || zero[2] >= right - 1 || one[1] <= 3 || zero[1] <= 3 ||
            one[3] >= bottom - 1 || zero[3] >= bottom - 1 || oh < 16 || zh < 16 ||
            kotlin.math.abs(oh - zh) > 4 || ow > zw * .75f || zw < 9 || !ordered) return false
        // Flood the oval's background from its bounding-box edges. Its inner hole stays unvisited.
        val outside = BooleanArray(mask.size)
        val stack = java.util.ArrayDeque<Int>()
        for (y in zero[1]..zero[3]) for (x in zero[0]..zero[2]) {
            if (x != zero[0] && x != zero[2] && y != zero[1] && y != zero[3]) continue
            val p = y * 100 + x
            if (mask[p] == Color.WHITE && !outside[p]) {
                outside[p] = true
                stack.add(p)
            }
        }
        while (stack.isNotEmpty()) {
            val p = stack.removeLast()
            for ((dx, dy) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                val x = p % 100 + dx
                val y = p / 100 + dy
                if (x !in zero[0]..zero[2] || y !in zero[1]..zero[3]) continue
                val next = y * 100 + x
                if (!outside[next] && mask[next] == Color.WHITE) {
                    outside[next] = true
                    stack.add(next)
                }
            }
        }
        return (zero[1]..zero[3]).sumOf { y ->
            (zero[0]..zero[2]).count { x -> mask[y * 100 + x] == Color.WHITE && !outside[y * 100 + x] }
        } >= 12
    }

    /** A clipped or ambiguous suit is never evidence for a repeat play. */
    fun suit(): Suit? {
        fun width(y: Int) = count(6, y, 30, y + 1)
        val top = (33..39).firstOrNull { width(it) > 0 } ?: return null
        if (width(top - 1) != 0 || count(6, top, 30, top + 14) !in 66..175) return null
        var red = 0
        var black = 0
        for (y in top until top + 13) for (x in 6..29) {
            val pixel = sample(x, y)
            if (pixel == 0) {
                if (!cornerOnly || y < top + 6) return null
                continue
            }
            if (mask[y * 100 + x] == Color.BLACK) {
                if ((pixel ushr 16 and 255) > (pixel and 255) + 35) red++ else black++
            }
        }
        if (red > 4 * black) {
            // Hearts start with two broad lobes, diamonds with a narrow point.
            val crown = count(6, top, 30, top + 5)
            return when {
                crown >= 45 -> Suit.HEARTS
                crown <= 31 -> Suit.DIAMONDS
                else -> null
            }
        }
        if (black <= 4 * red) return null
        // The club's round upper lobe stays nearly constant in width. A spade widens.
        val growth = width(top + 4) + width(top + 5) - width(top + 1) - width(top + 2)
        return when {
            growth <= 5 -> Suit.CLUBS
            cornerOnly && growth == 6 && width(top + 3) >= width(top + 5) - 1 -> Suit.CLUBS
            growth >= 9 -> Suit.SPADES
            else -> null
        }
    }

    private val clipped = sample(75, 98) == 0 || sample(19, 98) == 0
    private val divider = if (clipped) {
        (94..101).any { count(16, it, 84, it + 1) >= 28 } && count(30, 109, 72, 124) > 44
    } else {
        (91..103).any { count(19, it, 75, it + 1) >= 45 && continuousDivider(it) } &&
            count(30, 110, 64, 124) > 65
    }

    private fun continuousDivider(y: Int): Boolean {
        var run = 0
        for (x in 19 until 75) {
            // Three rows retain a slanted rule, while separate picture shapes keep a gap.
            if ((y - 1..y + 1).any { mask[it * 100 + x] == Color.BLACK }) {
                if (++run >= 45) return true
            } else run = 0
        }
        return false
    }

    /** A suit or a lower card's corner cannot contribute to the face picture. */
    fun picture(): Rank? {
        if (divider) {
            val sides = count(22, 54, 38, 89) + count(63, 54, 78, 89)
            val wide = if (clipped) sides > 100 else count(20, 54, 80, 89) > 700
            // An ace's single centered marble cannot occupy both outside picture bands.
            return when {
                wide -> Rank.TEN
                sides <= 100 -> Rank.ACE
                else -> null
            }
        }
        // The separate minus and the vertical stem of the 4.
        if (count(10, 85, 35, 99) > 78 && count(22, 59, 41, 82) < 20 &&
            count(58, 65, 74, 108) > 280) return Rank.FOUR
        // The 1 of 12 has an uninterrupted upright, unlike the swap picture.
        if ((30..41).any { count(it, 68, it + 1, 108) > 36 } &&
            count(48, 101, 74, 109) > 110 && count(62, 64, 74, 78) > 82) return Rank.QUEEN
        // Two marbles on opposite corners of the swap picture and a gap between the arrows.
        if (count(28, 93, 40, 105) > 106 && count(60, 64, 72, 76) > 106 &&
            count(45, 78, 55, 88) < 15 && count(25, 55, 45, 85) > 85 &&
            count(55, 84, 75, 115) > 85) return Rank.JACK
        // A single centered marble under a triangle. An ace also has a rule and 1/11 below.
        if (count(39, 93, 61, 105) > 205 && count(41, 58, 59, 65) > 81 && count(43, 68, 56, 74) >= 35 &&
            count(22, 56, 32, 113) + count(68, 56, 78, 113) < 22 &&
            count(40, 77, 60, 82) < 43 && count(37, 116, 63, 130) < 16) return Rank.KING
        return null
    }

    /** Check the four sides and bottom stroke of one large numeral. In particular ML Kit
     * sometimes turns both 6 marks upside down, even when the card itself is upright. */
    fun numeral(): Rank? {
        var left = 100
        var right = 0
        var top = 142
        var bottom = 0
        for (y in 52..114) {
            // The very end of a suit can leave one or two pixels above the large numeral.
            if (count(12, y, 79, y + 1) <= 2) continue
            for (x in 12..78) {
                if (mask[y * 100 + x] == Color.WHITE) continue
                left = minOf(left, x)
                right = maxOf(right, x + 1)
                top = minOf(top, y)
                bottom = maxOf(bottom, y + 1)
            }
        }
        val w = right - left
        val h = bottom - top
        if (w !in 24..39 || h !in 43..56) return null
        fun stroke(x: Int, y: Int): Boolean {
            val cx = left + w * x / 100
            val cy = top + h * y / 100
            return count(cx - 3, cy - 3, cx + 4, cy + 4) >= 24
        }
        if (!stroke(55, 7)) return null
        val upperLeft = stroke(17, 30)
        val upperRight = stroke(82, 30)
        val lowerLeft = stroke(17, 70)
        val lowerRight = stroke(82, 70)
        if (!stroke(64, 92)) {
            return if (!upperLeft && !lowerRight && stroke(48, 49)) Rank.SEVEN else null
        }
        return when {
            upperLeft && upperRight && lowerRight -> if (lowerLeft) Rank.EIGHT else Rank.NINE
            upperLeft && !upperRight && lowerRight -> if (lowerLeft) Rank.SIX else Rank.FIVE
            !upperLeft && upperRight && !lowerLeft -> if (lowerRight) Rank.THREE else Rank.TWO
            else -> null
        }
    }

    /** Coarse normalized ink occupancy survives rotation correction and small fitting jitter. */
    fun fingerprint(): Long {
        var bits = 0L
        for (row in 0 until 8) for (col in 0 until 8) {
            val l = 12 + col * 8
            val t = 48 + row * 10
            if (count(l, t, l + 8, t + 10) >= 20) bits = bits or (1L shl (row * 8 + col))
        }
        return bits
    }

    /** Rank and suit only; body artwork can be hidden by the discard button. */
    fun cornerFingerprint(): Long {
        if ((3 until 45).any { y -> (3 until 36).any { x -> sample(x, y) == 0 } }) return 0L
        var bits = 0L
        for (row in 0 until 8) for (col in 0 until 8) {
            val l = 3 + col * 4
            val t = 3 + row * 5
            if (count(l, t, l + 4, t + 5) >= 5) bits = bits or (1L shl (row * 8 + col))
        }
        return bits
    }

    fun draw(canvas: Canvas, col: Int, paint: Paint) {
        val image = Bitmap.createBitmap(mask, 100, 142, Bitmap.Config.ARGB_8888)
        try {
            // Discard the suit. Keep each corner and body in different OCR cells.
            val corner = when {
                expandedCorner -> Rect(3, 3, 44, 42)
                cornerOnly && tenCorner() -> Rect(3, 3, 36, 35)
                cornerOnly -> Rect(3, 3, 30, 32)
                picture() == Rank.TEN || tenCorner() -> Rect(3, 3, 36, 35)
                else -> Rect(3, 3, 30, 32)
            }
            canvas.drawBitmap(image, corner, Rect(col + 21, 12, col + 83, 80), paint)
            if (!cornerOnly) {
                val body = if (divider) Rect(24, 103, 76, 127) else Rect(10, 50, 81, 115)
                val h = if (divider) 40 else 68
                canvas.drawBitmap(image, body, Rect(col + 14, 147 - h / 2, col + 96, 147 + h / 2), paint)
            }
        } finally {
            image.recycle()
        }
    }
}

/** One ML Kit call for the row. Each element belongs to a physical card, even for equal ranks. */
internal class FaceReader(private val client: TextRecognizer) {
    fun read(faces: List<Face>): List<Rank?> = readEvidence(faces).map { it.rank }

    fun readEvidence(faces: List<Face>): List<RankReading> {
        if (faces.isEmpty()) return emptyList()
        val sheet = Bitmap.createBitmap(faces.size * 110, 195, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(sheet)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            faces.forEachIndexed { index, face -> face.draw(canvas, index * 110, paint) }
            val text = Tasks.await(client.process(InputImage.fromBitmap(sheet, 0)))
            val corners = Array(faces.size) { "" }
            val bodies = Array(faces.size) { "" }
            for (block in text.textBlocks) for (line in block.lines) for (element in line.elements) {
                fun append(box: Rect?, glyph: String) {
                    if (box == null || box.height() > 91) return
                    val i = box.centerX() / 110
                    if (i !in faces.indices) return
                    val cells = if (box.centerY() < 95) corners else bodies
                    cells[i] += glyph
                }
                if (element.symbols.isEmpty()) append(element.boundingBox, element.text)
                else for (symbol in element.symbols) append(symbol.boundingBox, symbol.text)
            }
            return faces.mapIndexed { i, face ->
                val raw = corners[i]
                val corner = if (face.tenCorner() && (tokenRank(raw) == null ||
                    raw.trim().uppercase() in setOf("I", "11", "1", "0"))) "10" else raw
                val reading = if (face.cornerOnly) {
                    val rank = tokenRank(corner)
                    RankReading(if (rank == Rank.SIX || rank == Rank.NINE) face.cornerSixNine() else rank)
                }
                    else {
                        val digit = face.numeral()
                        faceReading(corner, bodies[i], face.picture(), digit,
                            if (digit == Rank.SIX || digit == Rank.NINE) face.cornerSixNine() else null)
                    }
                if (face.expandedCorner) reading.copy(corroborated = false) else reading
            }
        } finally {
            sheet.recycle()
        }
    }
}
