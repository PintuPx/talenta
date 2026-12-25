package com.homebudget.app.domain.bill

import kotlin.math.roundToInt

/**
 * Which way up a bill lies in its photo, judged from the slope of the recognised text. All turns are in
 * degrees clockwise. Letters are counted, so a few stray marks do not outweigh the bill's text.
 */
object BillOrientation {

    /** Fewer letters than this is too little to judge from, or to trust a turned reading. */
    const val MIN_LETTERS = 20

    /** Turns to try when a first reading has too little text to judge. */
    val TRIALS = listOf(90, 270, 180)

    /** Letters on lines that read the right way up (small tilts included). */
    fun uprightLetters(lines: List<OcrLine>): Int = lines.filter { quarter(it) == 0 }.sumOf(::letters)

    /**
     * The turn that makes the text upright: 0, 90, 180 or 270; null when there is too little text to judge.
     * The direction is the one most letters lie in (the median text angle, without the wrap at 180°);
     * with no majority the photo is left as it is.
     */
    fun correction(lines: List<OcrLine>): Int? {
        val byQuarter = IntArray(4)
        lines.forEach { byQuarter[quarter(it)] += letters(it) }
        val total = byQuarter.sum()
        if (total < MIN_LETTERS) return null
        val main = byQuarter.indices.firstOrNull { byQuarter[it] * 2 > total } ?: return 0
        return (360 - main * 90) % 360
    }

    /** Quarter turns (clockwise) the line's text lies at. */
    private fun quarter(line: OcrLine): Int = (line.angleDegrees / 90f).roundToInt().mod(4)

    private fun letters(line: OcrLine): Int = line.text.count { it.isLetter() }
}
