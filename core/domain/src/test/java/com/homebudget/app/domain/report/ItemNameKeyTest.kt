package com.homebudget.app.domain.report

import com.homebudget.app.domain.bill.CategorySuggester
import org.junit.Assert.assertEquals
import org.junit.Test

class ItemNameKeyTest {

    @Test
    fun `malayalam word keeps its vowel signs and drops quantity`() {
        assertEquals("പഴം", ItemNameKey.of("പഴം 1 kg"))
        assertEquals("പാൽ", ItemNameKey.of("പാൽ"))
        assertEquals("അരി", ItemNameKey.of("അരി 5kg"))
    }

    @Test
    fun `mixed scripts keep both words`() {
        assertEquals("banana പഴം", ItemNameKey.of("Banana പഴം 500g"))
    }

    @Test
    fun `case variants give the same key`() {
        assertEquals(ItemNameKey.of("SUGAR"), ItemNameKey.of("sugar"))
        assertEquals("sugar", ItemNameKey.of("SuGaR"))
    }

    @Test
    fun `digits symbols unit words and single letters are dropped`() {
        assertEquals("", ItemNameKey.of("12 ₹ 3.5 % x kg pcs a"))
        assertEquals("rice flour", ItemNameKey.of("Rice, 2 kg - flour (x) #7"))
    }

    @Test
    fun `a single consonant with a vowel sign is kept`() {
        assertEquals("घी", ItemNameKey.of("घी 1 kg"))
        assertEquals("चा", ItemNameKey.of("चा"))
    }

    @Test
    fun `a single letter of a non latin script is kept`() {
        assertEquals("米", ItemNameKey.of("米 5kg"))
        assertEquals("酒", ItemNameKey.of("酒 x2"))
        assertEquals("milk 卵", ItemNameKey.of("Milk 卵"))
    }

    @Test
    fun `a single latin letter is dropped with or without an accent`() {
        // Precomposed, then a plain letter followed by a combining accent.
        assertEquals("", ItemNameKey.of("é É ñ"))
        assertEquals("", ItemNameKey.of("é"))
        assertEquals("thé", ItemNameKey.of("Thé à 2"))
    }

    @Test
    fun `zero width joiners stay inside a word`() {
        val word = "ന‍ന"
        assertEquals(word, ItemNameKey.of(word + " 1"))
        val withZwnj = "ക‌ക"
        assertEquals(withZwnj, ItemNameKey.of(withZwnj))
    }

    @Test
    fun `any unicode whitespace separates words`() {
        assertEquals("പഴം അരി", ItemNameKey.of("പഴം  അരി"))
    }

    @Test
    fun `english text matches the category suggester key`() {
        listOf(
            "SUGAR", "Sugar 1kg", "sugar 1 kg", "Milk", "Rice", "1 kg", "123", "Tea", "Bread",
            "Chilli Powder 100 g", "  Toor   Dal 500gm ", "Soap x3", "Rs 50 Biscuits", "Oil-1ltr", "a b",
        ).forEach { assertEquals(it, CategorySuggester.key(it), ItemNameKey.of(it)) }
    }
}
