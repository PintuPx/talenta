package com.homebudget.app.domain.report

import java.util.Locale

/**
 * Stable key for an item name in any script, used to group bill lines in the price history.
 *
 * A word is a run of letters plus combining marks (vowel signs and viramas in Malayalam and other
 * Indic scripts are marks) and ZWJ/ZWNJ; digits, punctuation, symbols and whitespace separate words.
 * Words with fewer than 2 letters and English unit words ("kg", "pcs", "x"...) are dropped, text is
 * lower-cased with [Locale.ROOT] and words are joined with single spaces.
 *
 * For English text this equals the category suggester's key; that one is kept separate because
 * learned bill groups are stored under it.
 */
object ItemNameKey {

    private val unitWords = setOf(
        "kg", "kgs", "g", "gm", "gms", "gram", "grams", "pc", "pcs", "nos", "no", "ltr", "lt", "l", "ml",
        "pkt", "pack", "each", "ea", "x", "rs",
    )

    fun of(text: String): String {
        val words = ArrayList<String>()
        val word = StringBuilder()
        var letters = 0

        fun flush() {
            if (word.isNotEmpty()) {
                val w = word.toString().lowercase(Locale.ROOT)
                if (letters >= 2 && w !in unitWords) words.add(w)
            }
            word.setLength(0)
            letters = 0
        }

        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when {
                Character.isLetter(cp) -> {
                    word.appendCodePoint(cp)
                    letters++
                }
                isMark(cp) || cp == ZWJ || cp == ZWNJ -> if (word.isNotEmpty()) word.appendCodePoint(cp)
                else -> flush()
            }
        }
        flush()
        return words.joinToString(" ")
    }

    private const val ZWJ = 0x200D
    private const val ZWNJ = 0x200C

    private fun isMark(cp: Int): Boolean = when (Character.getType(cp).toByte()) {
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
        else -> false
    }
}
