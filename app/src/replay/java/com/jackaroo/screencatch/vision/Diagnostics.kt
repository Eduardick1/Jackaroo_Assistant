package com.jackaroo.screencatch.vision

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.jackaroo.screencatch.model.RoiBox
import java.io.File

/** Private diagnostic output exists only in the isolated local replay package. */
internal fun diagnoseFrames(
    instrumentation: Instrumentation,
    reader: FaceReader,
    report: (String) -> Unit,
) {
    val context = instrumentation.targetContext
    val auto = RoiBox(.36f, .31f, .64f, .48f)
    val saved = RoiBox(.3564815f, .28333333f, .6675926f, .46458334f)
    val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
        val cases = listOf(
            Triple("090723", 0, saved), Triple("090723", 0, auto),
            Triple("090855", 0, saved.copy(topPct = .344f)),
            Triple("091044", 17, auto), Triple("091159", 45, auto),
            Triple("092131", 0, auto), Triple("092131", 45, auto),
            Triple("092131", 90, auto), Triple("092131", 225, auto), Triple("091334", 0, saved),
            Triple("091121", 0, saved), Triple("091121", 0, auto),
            Triple("083235", 0, saved), Triple("081945", 135, auto),
            Triple("091159", 191, auto),
            Triple("091334", 9, auto), Triple("091334", 120, auto),
            Triple("091334", 153, auto),
            Triple("091044", 4, auto), Triple("091044", 5, auto),
            Triple("091044", 7, auto), Triple("091044", 8, auto),
            Triple("091044", 153, auto), Triple("091044", 163, auto),
        )
        for ((index, item) in cases.withIndex()) {
            val (id, angle, roi) = item
            val file = context.dataDir.listFiles()?.firstOrNull {
                it.name.contains("_$id") && it.name.endsWith(".jpg")
            } ?: continue
            val source = requireNotNull(BitmapFactory.decodeFile(file.path))
            val bitmap = if (angle == 0) source else {
                Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888).also {
                    Canvas(it).apply {
                        rotate(angle.toFloat(), source.width * .5f, source.height * .382f)
                        drawBitmap(source, 0f, 0f, null)
                    }
                }
            }
            val bounds = roi.bounds(bitmap.width, bitmap.height)
            val pixels = IntArray(bounds.width() * bounds.height())
            bitmap.getPixels(pixels, 0, bounds.width(), bounds.left, bounds.top, bounds.width(), bounds.height())
            val area = CardArea(pixels, bounds.width(), bounds.height(), bitmap.width, bounds.left, bounds.top)
            val locator = CenterFace(pixels, bounds.width(), bounds.height(), bitmap.width)
            val face = locator.locate()
            val actual = reader.centerCard(area)
            if (face == null) {
                val status = listOf("best", "x", "y", "angle", "burn", "obscuredRows").joinToString(" ") { name ->
                    val field = CenterFace::class.java.getDeclaredField(name).apply { isAccessible = true }
                    val v = field.get(locator)
                    "$name=" + if (v is BooleanArray) v.indices.filter { v[it] }.let {
                        "count=" + it.size + " range=" + it.firstOrNull() + ".." + it.lastOrNull()
                    } else v
                }
                report("DIAG $id/$angle/$index noface actual=$actual $status")
            } else {
                val sheet = Bitmap.createBitmap(110, 195, Bitmap.Config.ARGB_8888)
                Canvas(sheet).apply {
                    drawColor(Color.WHITE)
                    face.draw(this, 0, Paint(Paint.FILTER_BITMAP_FLAG))
                }
                val text = Tasks.await(client.process(InputImage.fromBitmap(sheet, 0)))
                val maskField = Face::class.java.getDeclaredField("mask").apply { isAccessible = true }
                val mask = maskField.get(face) as IntArray
                val image = Bitmap.createBitmap(mask, 100, 142, Bitmap.Config.ARGB_8888)
                File(context.filesDir, "diag-$id-$angle-$index.png").outputStream().use {
                    image.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                image.recycle()
                sheet.recycle()
                val pose = listOf("angle", "x", "y", "best", "burn").joinToString(" ") { name ->
                    val field = CenterFace::class.java.getDeclaredField(name).apply { isAccessible = true }
                    "$name=" + field.get(locator)
                }
                val poseAngle = CenterFace::class.java.getDeclaredField("angle").apply { isAccessible = true }.getInt(locator)
                val extract = CenterFace::class.java.getDeclaredMethod("extract", Int::class.javaPrimitiveType).apply { isAccessible = true }
                val options = listOf(extract.invoke(locator, poseAngle) as Face, extract.invoke(locator, poseAngle + 180) as Face)
                val directions = options.mapIndexed { direction, option ->
                    val optionSheet = Bitmap.createBitmap(110, 195, Bitmap.Config.ARGB_8888)
                    Canvas(optionSheet).apply {
                        drawColor(Color.WHITE)
                        option.draw(this, 0, Paint(Paint.FILTER_BITMAP_FLAG))
                    }
                    val optionText = Tasks.await(client.process(InputImage.fromBitmap(optionSheet, 0))).text.replace("\n", "|")
                    optionSheet.recycle()
                    val optionMask = maskField.get(option) as IntArray
                    val optionImage = Bitmap.createBitmap(optionMask, 100, 142, Bitmap.Config.ARGB_8888)
                    File(context.filesDir, "diag-$id-$angle-$index-direction$direction.png").outputStream().use {
                        optionImage.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    optionImage.recycle()
                    "dir$direction ink=" + option.cornerInk + " picture=" + option.picture() +
                        " numeral=" + option.numeral() + " raw=" + optionText
                }
                report("DIAG directions $id/$angle/$index " + directions.joinToString(" || "))
                report("DIAG $id/$angle/$index actual=$actual picture=" + face.picture() +
                    " numeral=" + face.numeral() + " tenCorner=" + face.tenCorner() + " strayInk=" + face.strayInk + " raw=" + text.text.replace("\n", "|") +
                    " $pose")
            }
            if (bitmap !== source) bitmap.recycle()
            source.recycle()
        }
    } finally {
        client.close()
    }
}
