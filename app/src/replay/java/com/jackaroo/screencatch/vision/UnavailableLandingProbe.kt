package com.jackaroo.screencatch.vision

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.SystemClock
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.RoiBox
import java.io.File

/** Experimental seeding only. Never used by capture or production face selection. */
internal fun runUnavailableLandingProbe(
    instrumentation: Instrumentation,
    reader: FaceReader,
    report: (String) -> Unit,
): Pair<Int, Int> {
    val context = instrumentation.targetContext
    val source = requireNotNull(BitmapFactory.decodeFile(File(context.filesDir,
        "unavailable/raw/Screenshot_20261224_195317_WePlay.jpg").path))
    val output = File(context.filesDir, "unavailable-landing-${System.currentTimeMillis()}")
    check(output.mkdirs())
    report("UNAVAILABLE_LANDING_ARTIFACTS files/${output.name}")
    val zones = listOf(
        "phone" to RoiBox(.34814814f, .29f, .66851854f, .47875f),
        "default" to RoiBox(.36f, .31f, .64f, .48f),
        "legacy" to RoiBox(.3564815f, .28333333f, .6675926f, .46458334f),
    )
    var checked = 0
    var failed = 0
    fun verify(name: String, expected: Any?, actual: Any?) {
        checked++
        if (expected != actual) failed++
        report("${if (expected == actual) "OK" else "FAIL"} LANDING SPIKE $name expected=$expected got=$actual")
    }
    try {
        val areas = source.landingCrops(zones.map { it.second })
        File(output, "landing.csv").bufferedWriter().use { csv ->
            csv.appendLine("roi,mode,grayComponents,chosenComponent,pose,rank,corroborated,suit,cornerInk,picture,numeral,tenCorner,cornerSixNine,latencyMs")
            for ((index, zone) in zones.withIndex()) {
                val area = areas[index]
                val components = area.landingGrayComponents().sortedByDescending { it.size }
                val chosen = components.firstOrNull()
                verify("${zone.first} has a large gray component", true, (chosen?.size ?: 0) > 10_000)
                area.landingSave(File(output, "${zone.first}-center.png"))
                var queenRead = false
                var queenCorroborated = false
                for (mode in listOf("production", "gray-seed-0.75", "gray-seed-0.85", "gray-seed-0.90",
                        "gray-seed-1.00", "gray-seed-1.17")) {
                    val start = SystemClock.elapsedRealtime()
                    val locator = CenterFace(area.pixels, area.width, area.height, area.screenWidth)
                    val face = if (mode == "production") locator.locate()
                        else chosen?.let { locator.landingGraySeed(it.x, it.y, mode.substringAfterLast('-').toFloat()) }
                    val evidence = face?.let { reader.readEvidence(listOf(it)).single() }
                    val pose = listOf("best", "angle", "x", "y", "faceUnit", "burn").joinToString(" ") {
                        "$it=${locator.landingField(it)}"
                    }
                    val elapsed = SystemClock.elapsedRealtime() - start
                    val line = listOf(zone.first, mode, components.take(4).joinToString(" | "), chosen,
                        pose, evidence?.rank, evidence?.corroborated, face?.suit(), face?.cornerInk,
                        face?.picture(), face?.numeral(), face?.tenCorner(), face?.cornerSixNine(), elapsed)
                    csv.appendLine(line.joinToString(",") { "\"${(it?.toString() ?: "null").replace("\"", "\"\"")}\"" })
                    csv.flush()
                    if (face != null) {
                        val mask = Face::class.java.getDeclaredField("mask").apply { isAccessible = true }
                            .get(face) as IntArray
                        val normalized = Bitmap.createBitmap(mask, 100, 142, Bitmap.Config.ARGB_8888)
                        try { normalized.landingSave(File(output, "${zone.first}-$mode-face.png")) }
                        finally { normalized.recycle() }
                        val sheet = Bitmap.createBitmap(110, 195, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(sheet).apply {
                                drawColor(Color.WHITE)
                                face.draw(this, 0, Paint(Paint.FILTER_BITMAP_FLAG))
                            }
                            sheet.landingSave(File(output, "${zone.first}-$mode-sheet.png"))
                        } finally { sheet.recycle() }
                    }
                    if (mode != "production" && evidence?.rank == Rank.QUEEN) {
                        queenRead = true
                        if (evidence.corroborated) queenCorroborated = true
                    }
                    report("LANDING SPIKE ${zone.first}/$mode component=$chosen $pose evidence=$evidence suit=${face?.suit()} latency=${elapsed}ms")
                }
                verify("${zone.first} at least one seeded Queen", true, queenRead)
                verify("${zone.first} at least one corroborated seeded Queen", true, queenCorroborated)
            }
        }
    } finally { source.recycle() }
    report("LANDING SPIKE SUMMARY checks=$checked failures=$failed; replay-only alternate seed, unchanged production geometry, no gestures")
    return checked to failed
}

private data class LandingComponent(val size: Int, val x: Float, val y: Float, val bounds: String)

private fun CardArea.landingGrayComponents(): List<LandingComponent> {
    val seen = BooleanArray(pixels.size)
    val queue = IntArray(pixels.size)
    fun gray(i: Int): Boolean {
        val p = pixels[i]
        val r = p ushr 16 and 255
        val g = p ushr 8 and 255
        val b = p and 255
        return g in 155..214 && kotlin.math.abs(r - b) < 36 && kotlin.math.abs(g - b) < 30
    }
    val result = mutableListOf<LandingComponent>()
    for (start in pixels.indices) {
        if (seen[start]) continue
        seen[start] = true
        if (!gray(start)) continue
        var take = 0
        var put = 1
        queue[0] = start
        var sx = 0L
        var sy = 0L
        var left = width
        var right = 0
        var top = height
        var bottom = 0
        while (take < put) {
            val i = queue[take++]
            val x = i % width
            val y = i / width
            sx += x
            sy += y
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = maxOf(bottom, y)
            for (next in intArrayOf(if (x > 0) i - 1 else -1, if (x + 1 < width) i + 1 else -1,
                    if (y > 0) i - width else -1, if (y + 1 < height) i + width else -1)) {
                if (next < 0 || seen[next]) continue
                seen[next] = true
                if (gray(next)) queue[put++] = next
            }
        }
        if (put >= 1000) result += LandingComponent(put, sx.toFloat() / put, sy.toFloat() / put,
            "$left:$top:$right:$bottom")
    }
    return result
}

private fun CenterFace.landingField(name: String): Any = CenterFace::class.java.getDeclaredField(name)
    .apply { isAccessible = true }.get(this)

private fun CenterFace.landingGraySeed(cx: Float, cy: Float, relativeScale: Float): Face? {
    val search = CenterFace::class.java.getDeclaredMethod("search", Float::class.javaPrimitiveType,
        Float::class.javaPrimitiveType, IntProgression::class.java, IntProgression::class.java,
        Float::class.javaPrimitiveType).apply { isAccessible = true }
    val unit = landingField("unit") as Float
    search.invoke(this, cx, cy, -90..89 step 5, -12..12 step 4, unit * relativeScale)
    if ((landingField("best") as Float) < 6f) return null
    val angle = landingField("angle") as Int
    search.invoke(this, landingField("x"), landingField("y"), angle - 5..angle + 5,
        -6..6 step 2, landingField("faceUnit"))
    if ((landingField("best") as Float) < 10f) return null
    CenterFace::class.java.getDeclaredMethod("selectCoherentFace").apply { isAccessible = true }.invoke(this)
    return CenterFace::class.java.getDeclaredMethod("orientedFace").apply { isAccessible = true }.invoke(this) as Face
}

private fun Bitmap.landingCrops(zones: List<RoiBox>): List<CardArea> {
    ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).use { images ->
        val canvas = images.surface.lockCanvas(null)
        canvas.drawBitmap(this, 0f, 0f, null)
        images.surface.unlockCanvasAndPost(canvas)
        return requireNotNull(images.acquireLatestImage()).use { image -> zones.map { image.crop(it) } }
    }
}

private fun CardArea.landingSave(file: File) {
    val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    try { bitmap.landingSave(file) } finally { bitmap.recycle() }
}

private fun Bitmap.landingSave(file: File) {
    file.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
}
