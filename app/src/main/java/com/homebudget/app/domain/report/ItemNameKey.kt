package com.homebudget.app.domain.report

import java.util.Locale

/**
 * Stable key for an item name in any script, used to group bill lines in the price history.
 *
 * A word is a run of letters plus combining marks (vowel signs and viramas in Malayalam and other
 * Indic scripts are marks) and ZWJ/ZWNJ; digits, punctuation, symbols and whitespace separate words.
 * A letter with its marks counts as one. A word of a single Latin letter (accented letters are
 * Latin) is dropped; a single letter of any other script is a word, such as a Hindi consonant with
 * its vowel sign or one Chinese character. English unit words ("kg", "pcs", "x"...) are dropped,
 * text is lower-cased with [Locale.ROOT] and words are joined with single spaces.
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
        var lastLetter = 0

        fun flush() {
            if (word.isNotEmpty()) {
                val w = word.toString().lowercase(Locale.ROOT)
                if ((letters >= 2 || !isLatin(lastLetter)) && w !in unitWords) words.add(w)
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
                    lastLetter = cp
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

    private fun isLatin(cp: Int): Boolean = Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN

    private fun isMark(cp: Int): Boolean = when (Character.getType(cp).toByte()) {
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
        else -> false
    }
}
