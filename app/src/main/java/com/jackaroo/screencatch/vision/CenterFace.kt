package com.jackaroo.screencatch.vision

import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.CenterCard
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Search the four edges of one face, not the outer contour of a pile of rotated cards. */
internal class CenterFace(
    private val pixels: IntArray,
    private val width: Int,
    private val height: Int,
    screenWidth: Int,
) {
    private val obscuredRows = burnRows()
    private val burn = obscuredRows.any { it }
    private val unit = screenWidth * .00138f
    private var faceUnit = unit
    private var best = 0f
    private var angle = 0
    private var x = 0f
    private var y = 0f
    private data class Pose(val x: Float, val y: Float, val angle: Int, val scale: Float, val score: Int)
    private val candidates = mutableMapOf<Pair<Int, Boolean>, Pose>()

    fun locate(): Face? {
        // The wood and the backs are warm. Only a white or dimmed gray face can be a card.
        var n = 0
        var sx = 0L
        var sy = 0L
        for (row in 0 until height step 3) for (col in 0 until width step 3) {
            if (!obscuredRows[row] && paper(pixels[row * width + col])) {
                sx += col
                sy += row
                n++
            }
        }
        if (n < (if (burn) 200 else 550) * unit * unit) return null
        val mx = sx.toFloat() / n
        val my = sy.toFloat() / n
        search(mx, my, -90..89 step 5, -30..30 step 6, unit)
        // A newly played card is larger while settling on the pile.
        search(mx, my, -90..89 step 5, -24..24 step 6, unit * 1.17f)
        if (best < (if (burn) 3f else 6f)) return null
        search(x, y, angle - 5..angle + 5, -6..6 step 2, faceUnit)
        if (best < (if (burn) 6f else 10f)) return null
        selectCoherentFace()
        return orientedFace()
    }

    private fun orientedFace(): Face {
        val upright = extract(angle)
        val reversed = extract(angle + 180)
        // The corner label and its suit distinguish the two possible orientations.
        return if (upright.cornerInk >= reversed.cornerInk) upright else reversed
    }

    /** A discarded dimmed face can still be smaller and displaced from the pile. */
    fun locateGray(): Face? {
        if (burn) return null
        fun gray(i: Int): Boolean {
            val p = pixels[i]
            val r = p ushr 16 and 255
            val g = p ushr 8 and 255
            val b = p and 255
            return g in 155..214 && abs(r - b) < 36 && abs(g - b) < 30
        }
        val seen = BooleanArray(pixels.size)
        val queue = IntArray(pixels.size)
        var largest = IntArray(0)
        for (start in pixels.indices) {
            if (seen[start] || !gray(start)) continue
            var take = 0
            var put = 1
            queue[0] = start
            seen[start] = true
            while (take < put) {
                val i = queue[take++]
                val col = i % width
                val row = i / width
                for (next in intArrayOf(if (col > 0) i - 1 else -1,
                    if (col + 1 < width) i + 1 else -1, if (row > 0) i - width else -1,
                    if (row + 1 < height) i + width else -1)) {
                    if (next < 0 || seen[next] || !gray(next)) continue
                    seen[next] = true
                    queue[put++] = next
                }
            }
            if (put > largest.size) largest = queue.copyOf(put)
        }
        if (largest.size < 5000 * unit * unit || largest.size > 13000 * unit * unit) return null
        val mx = largest.sumOf { (it % width).toLong() }.toFloat() / largest.size
        val my = largest.sumOf { (it / width).toLong() }.toFloat() / largest.size
        search(mx, my, -90..89 step 2, -12..12 step 4, unit * .85f)
        if (best < 6f) return null
        search(x, y, angle - 5..angle + 5, -6..6 step 2, faceUnit)
        if (best < 10f) return null
        selectCoherentFace()
        val component = BooleanArray(pixels.size)
        largest.forEach { component[it] = true }
        val radians = Math.toRadians(angle.toDouble())
        val c = cos(radians).toFloat() * faceUnit
        val s = sin(radians).toFloat() * faceUnit
        var samples = 0
        var neutral = 0
        var dimmed = 0
        for (v in -59..59 step 8) for (u in -38..38 step 8) {
            samples++
            val col = (x + u * c - v * s).roundToInt()
            val row = (y + u * s + v * c).roundToInt()
            if (col !in 0 until width || row !in 0 until height) continue
            val i = row * width + col
            if (!paper(pixels[i])) continue
            neutral++
            if (component[i]) dimmed++
        }
        // A lower gray corner cannot borrow the white top's paper or other gray pieces.
        if (neutral * 2 < samples || dimmed * 10 < neutral * 9) return null
        return orientedFace()
    }

    fun separateFrom(other: CenterFace): Boolean =
        kotlin.math.hypot(x - other.x, y - other.y) >= unit * 40

    fun card(rank: Rank, face: Face, area: CardArea): CenterCard = CenterCard(
        rank, face.suit(), angle,
        (area.left + x) / (100 * unit), (area.top + y) / (100 * unit),
        settled = !burn && faceUnit == unit, faceBits = face.fingerprint(),
        cornerBits = face.cornerFingerprint(),
    )

    private fun search(mx: Float, my: Float, angles: IntProgression, offsets: IntProgression, scale: Float) {
        for (degrees in angles) {
            val a = Math.toRadians(degrees.toDouble())
            val c = cos(a).toFloat() * scale
            val s = sin(a).toFloat() * scale
            for (dx in offsets) for (dy in offsets) {
                val cx = mx + dx * unit
                val cy = my + dy * unit
                var score = 0
                for (i in -40..40 step 8) {
                    val tx = i * c
                    val ty = i * s
                    for (sign in -1..1 step 2) {
                        val u = c * sign
                        val v = s * sign
                        score += edge(cx + tx - v * 66, cy + ty + u * 66, -v, u)
                        score += edge(cx - ty * 1.45f + u * 45, cy + tx * 1.45f + v * 45, u, v)
                    }
                }
                // A lower card can expose two excellent edges. Check for the top face's
                // aligned short label and suit, allowing either end to be uppermost.
                if (score < 44 * (if (burn) 2 else 5)) continue
                score += maxOf(cornerScore(cx, cy, c, s), cornerScore(cx, cy, -c, -s))
                val key = degrees to (scale > unit * 1.1f)
                if (score > (candidates[key]?.score ?: Int.MIN_VALUE)) {
                    candidates[key] = Pose(cx, cy, degrees, scale, score)
                }
                if (score > best * 44) {
                    best = score / 44f
                    x = cx
                    y = cy
                    angle = degrees
                    faceUnit = scale
                }
            }
        }
    }

    private fun recognizable(face: Face): Boolean = face.picture() != null || face.numeral() != null

    /** Validate a small number of different geometric fits against a correctly aligned body. */
    private fun selectCoherentFace(): Boolean {
        if (burn || recognizable(orientedFace())) return false
        val shortlist = ArrayList<Pose>(8)
        for (pose in candidates.values.sortedByDescending { it.score }) {
            if (shortlist.any {
                    val difference = abs(it.angle - pose.angle) % 180
                    it.scale == pose.scale && minOf(difference, 180 - difference) < 12 &&
                        kotlin.math.hypot(it.x - pose.x, it.y - pose.y) < unit * 15
                }) continue
            shortlist.add(pose)
            if (shortlist.size == 8) break
        }
        val original = Pose(x, y, angle, faceUnit, (best * 44).roundToInt())
        for (pose in shortlist) {
            setPose(pose)
            val coherentCoarse = recognizable(orientedFace())
            // A coarse fit can hide the narrow strokes that identify J until it is refined.
            search(x, y, angle - 5..angle + 5, -6..6 step 2, faceUnit)
            if (recognizable(orientedFace())) return true
            // The strongest edge can clip a body stroke. Reuse the local fits already searched.
            val localFits = candidates.values.filter {
                it.scale == pose.scale && it.angle in pose.angle - 5..pose.angle + 5 &&
                    abs(it.x - pose.x) <= unit * 6.01f && abs(it.y - pose.y) <= unit * 6.01f
            }.sortedByDescending { it.score }.take(11)
            for (local in localFits) {
                setPose(local)
                if (recognizable(orientedFace())) return true
            }
            if (coherentCoarse) {
                setPose(pose)
                return true
            }
        }
        setPose(original)
        return false
    }

    private fun setPose(pose: Pose) {
        x = pose.x
        y = pose.y
        angle = pose.angle
        faceUnit = pose.scale
        best = pose.score / 44f
    }

    private fun cornerScore(cx: Float, cy: Float, c: Float, s: Float): Int {
        fun dark(dx: Int, dy: Int): Boolean {
            val color = pixel(cx + dx * c - dy * s, cy + dx * s + dy * c)
            return color != 0 && (color ushr 8 and 255) < 115
        }
        var mark = 0
        var suit = 0
        var stray = 0
        var body = 0
        for (u in -37..-29 step 4) {
            for (v in -60..-46 step 4) if (dark(u, v)) mark++
            for (v in -34..-26 step 4) if (dark(u, v)) suit++
            for (v in -59..-31 step 4) if (dark(-u, v) || dark(-u, -v)) stray++
        }
        for (u in -15..15 step 5) for (v in -5..35 step 5) if (dark(u, v)) body++
        return minOf(mark, 6) * 23 + minOf(suit, 5) * 31 - stray * 22 + minOf(body, 19) * 17
    }

    // A shadow along the border separates two white cards. A cut-off side is neutral.
    private fun edge(x: Float, y: Float, u: Float, v: Float): Int {
        val inner = pixel(x, y)
        if (inner == 0) return 0
        if (!paper(inner)) return -30
        val outer = pixel(x + u * 6, y + v * 6)
        if (outer == 0) return 0
        val mid = pixel(x + u * 4, y + v * 4)
        val level = (inner ushr 8) and 255
        return maxOf(abs(level - ((outer ushr 8) and 255)),
            abs(level - ((mid ushr 8) and 255))).coerceAtMost(24)
    }

    private fun paper(color: Int): Boolean {
        val r = color ushr 16 and 255
        val g = color ushr 8 and 255
        val b = color and 255
        return g >= 155 && abs(r - b) < (if (burn) 90 else 36) && abs(g - b) < 30
    }

    private fun pixel(x: Float, y: Float): Int {
        val px = x.roundToInt()
        val py = y.roundToInt()
        return if (px in 0 until width && py in 0 until height && !obscuredRows[py]) pixels[py * width + px] else 0
    }

    /** The red/yellow banner is unavailable image evidence, including its tinted card body. */
    private fun burnRows(): BooleanArray {
        var yellow = 0
        var red = 0
        val rows = BooleanArray(height)
        for (y in 0 until height) {
            var lineYellow = 0
            var lineRed = 0
            for (x in 0 until width) {
                val p = pixels[y * width + x]
                val r = p ushr 16 and 255
                val g = p ushr 8 and 255
                val b = p and 255
                if (r > 220 && g in 131..239 && b < 120 && r > g + 10) lineYellow++
                if (r > 150 && g < 80 && b < 90) lineRed++
            }
            yellow += lineYellow
            red += lineRed
            rows[y] = lineRed > width * .15f
        }
        if (yellow < pixels.size * .08f || red < pixels.size * .04f) return BooleanArray(height)
        val top = rows.indexOfFirst { it }
        val bottom = rows.indexOfLast { it }
        if (top < 0) return BooleanArray(height)
        return BooleanArray(height) { it in (top - 3)..(bottom + 3) }
    }

    private fun extract(degrees: Int): Face {
        val a = Math.toRadians(degrees.toDouble())
        val c = cos(a).toFloat() * faceUnit
        val s = sin(a).toFloat() * faceUnit
        return Face(expandedCorner = burn) { i, j ->
            pixel(x + (i - 50) * c - (j - 71) * s, y + (i - 50) * s + (j - 71) * c)
        }
    }
}
