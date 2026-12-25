package com.homebudget.app.domain.bill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which way a bill lies, from made-up OCR lines. */
class BillOrientationTest {

    private fun line(angle: Float, text: String = "Green Basket Fresh Vegetables") = OcrLine(text, angleDegrees = angle)

    @Test
    fun theTurnUndoesTheTextAngle() {
        assertEquals(0, BillOrientation.correction(listOf(line(3f))))
        assertEquals(270, BillOrientation.correction(listOf(line(88f))))
        assertEquals(90, BillOrientation.correction(listOf(line(-92f))))
        assertEquals(180, BillOrientation.correction(listOf(line(178f))))
    }

    @Test
    fun anglesEitherSideOfHalfATurnCountTogether() {
        assertEquals(180, BillOrientation.correction(listOf(line(179f), line(-179f), line(0f, "Stamp"))))
    }

    @Test
    fun aFewStrayLinesDoNotOutweighTheBill() {
        assertEquals(0, BillOrientation.correction(listOf(line(0f), line(90f, "ab"), line(90f, "cd"), line(90f, "ef"))))
    }

    @Test
    fun noMajorityLeavesThePhotoAsItIs() {
        assertEquals(0, BillOrientation.correction(listOf(line(0f), line(90f))))
    }

    @Test
    fun tooLittleTextCannotBeJudged() {
        assertNull(BillOrientation.correction(emptyList()))
        assertNull(BillOrientation.correction(listOf(line(90f, "Tea 10.00"))))
    }

    @Test
    fun onlyUprightLettersAreCounted() {
        assertEquals(3, BillOrientation.uprightLetters(listOf(line(4f, "Tea 10.00"), line(90f, "Rice"))))
    }

    @Test
    fun aSidewaysBillIsReadOnceTurnedByTheCorrection() {
        // A two-column bill on a 600 x 400 photo, then the same paper lying a quarter turn clockwise.
        // The names are long enough for the sideways reading to run rows together.
        fun box(text: String, x: Int, y: Int) = OcrLine(text, x, y, x + text.length * 12, y + 24)
        val upright = listOf(
            box("GREEN BASKET", 20, 40),
            box("Fresh Green Veggie Pack", 20, 100), box("40.00", 450, 100),
            box("Ripe Red Tomato Large", 20, 140), box("32.00", 450, 140),
            box("Grand Total", 20, 200), box("72.00", 450, 200),
        )
        // Upright image coordinates (x, y) land at (400 - y, x) on the sideways photo.
        val sideways = upright.map { OcrLine(it.text, 400 - it.bottom, it.left, 400 - it.top, it.right, 90f) }
        val turn = BillOrientation.correction(sideways)
        assertEquals(270, turn)
        // Turning the 400 x 600 photo 270 degrees clockwise sends (x, y) to (y, 400 - x).
        val turned = sideways.map { OcrLine(it.text, it.top, 400 - it.right, it.bottom, 400 - it.left, 0f) }

        val receipt = ReceiptParser.parse(turned)

        assertTrue(ReceiptParser.parse(sideways).items != receipt.items)
        assertEquals("GREEN BASKET", receipt.merchant)
        assertEquals(listOf(ParsedItem("Fresh Green Veggie Pack", 4_000), ParsedItem("Ripe Red Tomato Large", 3_200)), receipt.items)
        assertEquals(7_200L, receipt.total)
    }
}
