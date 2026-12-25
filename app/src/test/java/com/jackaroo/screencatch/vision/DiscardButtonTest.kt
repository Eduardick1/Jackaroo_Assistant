package com.jackaroo.screencatch.vision

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test

class DiscardButtonTest {
    private val root = sequenceOf(File("."), File(".."))
        .firstOrNull { File(it, "model-lab/screenshots").isDirectory }

    private fun area(file: File, center: Boolean = false): CardArea {
        // Android's compile classpath omits desktop codecs; these tests run on the host JVM.
        val image = Class.forName("javax.imageio.ImageIO").getMethod("read", File::class.java).invoke(null, file)
        val type = image.javaClass
        val screenWidth = type.getMethod("getWidth").invoke(image) as Int
        val screenHeight = type.getMethod("getHeight").invoke(image) as Int
        val left = (screenWidth * if (center) .3564815f else .04f).toInt()
        val top = (screenHeight * if (center) .28333333f else .70f).toInt()
        val width = (screenWidth * if (center) .6675926f else .96f).toInt() - left
        val height = (screenHeight * if (center) .46458334f else .85f).toInt() - top
        val number = Int::class.javaPrimitiveType!!
        val pixels = type.getMethod("getRGB", number, number, number, number, IntArray::class.java, number, number)
            .invoke(image, left, top, width, height, null, 0, width) as IntArray
        return CardArea(pixels, width, height, screenWidth, left, top)
    }

    @Test fun goldGeometryWithoutTheVerifiedTextNeverEstablishesTheButton() {
        val width = 993
        val height = 360
        val pixels = IntArray(width * height) { 0xff146446.toInt() }
        for (y in 138 until 248) for (x in 301 until 692) pixels[y * width + x] = 0xffffaf20.toInt()
        val crop = CardArea(pixels, width, height, 1080, 43, 1680)
        assertNull(crop.discardButtonBounds())
        assertEquals(true, crop.hasDealAnimation(null))
    }

    @Test fun allFiveRealPositivesHaveTheButtonAndItsMaskPreservesTheGoldGuard() {
        val positives = root?.resolve("model-lab/screenshots/discard-all/positive")
        assumeTrue("Private discard screenshots are required", positives?.isDirectory == true)
        val files = positives!!.listFiles { file -> file.extension.equals("jpg", true) }!!
        assertEquals(5, files.size)
        for (file in files) {
            val crop = area(file)
            val button = crop.discardButtonBounds()
            assertNotNull(file.name, button)
            assertEquals(file.name, true, crop.hasDealAnimation(null))
            assertFalse(file.name, crop.hasDealAnimation(button))
        }
    }

    @Test fun theFullWeekCorpusHasExactlyTheFiveVerifiedPositives() {
        val raw = root?.resolve("app/build/discard-investigation-20261222/raw")
        val positive = root?.resolve("model-lab/screenshots/discard-all/positive")
        assumeTrue("Private weekly screenshot corpus is required", raw?.isDirectory == true && positive?.isDirectory == true)
        val expected = positive!!.listFiles()!!.map { it.name }.toSet()
        val files = raw!!.listFiles { file -> file.extension.equals("jpg", true) }!!
        assertEquals(42, files.size)
        for (file in files) assertEquals(file.name, file.name in expected, area(file).discardButtonBounds() != null)
    }

    @Test fun theOriginal52SavedFramesRemainButtonNegatives() {
        val images = root?.resolve("model-lab/screenshots")
        assumeTrue("Private original screenshots are required", images?.isDirectory == true)
        val files = images!!.listFiles { file -> file.extension.lowercase() in setOf("png", "jpg") }!!
        assertEquals(52, files.size)
        for (file in files) assertNull(file.name, area(file).discardButtonBounds())
    }

    @Test fun theSavedNewDealBacksInvalidateControlEvidenceWithoutUsingTheHandRow() {
        val selected = root?.resolve("model-lab/screenshots/discard-all")
        assumeTrue("Private selected screenshots are required", selected?.isDirectory == true)
        val files = selected!!.walkTopDown().filter { it.isFile && it.extension.equals("jpg", true) }.toList()
        assertEquals(9, files.size)
        for (file in files) {
            val hand = area(file)
            val expected = file.name.contains("20261222_113909")
            assertEquals(file.name, expected, hand.hasDealAnimation(hand.discardButtonBounds(), area(file, center = true)))
        }
    }

    private fun fadingControl(): CardArea {
        val pixels = IntArray(100 * 100) { 0xff146446.toInt() }
        for (y in 40 until 70) for (x in 20 until 80) pixels[y * 100 + x] = 0xffffaf20.toInt()
        return CardArea(pixels, 100, 100, 1080, 0, 1680)
    }

    private fun centerPixels(color: Int) = CardArea(IntArray(100 * 100) { color }, 100, 100, 1080, 390, 700)

    @Test fun theKnownFadingControlIsNotADealButStillCannotEstablishAnEmptyHand() {
        val hand = fadingControl()
        val center = centerPixels(0xffe6ba76.toInt())
        val knownControl = intArrayOf(20, 40, 80, 70)
        assertNull(hand.discardButtonBounds())
        assertEquals(true, hand.hasDealAnimation(null, center))
        assertFalse(hand.hasDealAnimation(knownControl, center))
        assertNull(handSlots(hand, center))
    }

    @Test fun goldOutsideTheKnownControlStillEstablishesAnUnavailableDealLayout() {
        val hand = fadingControl()
        for (y in 3 until 30) for (x in 3 until 25) hand.pixels[y * 100 + x] = 0xffffaf20.toInt()
        assertEquals(true, hand.hasDealAnimation(intArrayOf(20, 40, 80, 70), centerPixels(0xffe6ba76.toInt())))
    }

    @Test fun centerBacksStillInvalidateTheHandEvenWithTheFadingControlMasked() {
        assertEquals(true, fadingControl().hasDealAnimation(
            intArrayOf(20, 40, 80, 70), centerPixels(0xffb5782e.toInt())))
    }
}
