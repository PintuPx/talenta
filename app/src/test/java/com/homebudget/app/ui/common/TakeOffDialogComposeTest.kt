package com.homebudget.app.ui.common

import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.shopping.ListOffer
import com.homebudget.app.domain.shopping.ShoppingEntry
import com.homebudget.app.domain.shopping.ShoppingPriority
import com.homebudget.app.ui.household.HouseholdComposeTestBase
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The question itself; when it is asked and what a yes does belong to the forms that show it. Made-up data only. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class TakeOffDialogComposeTest : HouseholdComposeTestBase() {
    private val answers = mutableListOf<String>()

    private fun ask(vararg names: String) {
        val entries = names.map { ShoppingEntry(it, it, null, null, ShoppingPriority.NEEDED, null, null) }
        show { TakeOffDialog(ListOffer(entries, emptyList()), onYes = { answers += "yes" }, onNo = { answers += "no" }) }
    }

    @Test
    fun oneItemIsNamedAndYesIsReported() {
        ask("Fake milk")
        text("Take 1 bought item off the list?").assertIsDisplayed()
        text("Fake milk").assertIsDisplayed()
        tap("Yes")
        assertEquals(listOf("yes"), answers)
    }

    @Test
    fun severalItemsAreCountedAndNoIsReported() {
        ask("Fake milk", "Fake rice")
        text("Take 2 bought items off the list?").assertIsDisplayed()
        text("Fake milk, Fake rice").assertIsDisplayed()
        tap("No")
        assertEquals(listOf("no"), answers)
    }
}
