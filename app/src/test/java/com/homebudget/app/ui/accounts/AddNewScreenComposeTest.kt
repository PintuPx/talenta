package com.homebudget.app.ui.accounts

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The choices of what + on Accounts can add. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class AddNewScreenComposeTest {
    @get:Rule val compose = createComposeRule()

    private val picked = mutableListOf<AddNewKind>()
    private var closed = 0

    private val order = listOf(
        AddNewKind.BANK,
        AddNewKind.CREDIT_CARD,
        AddNewKind.GIFT_CARD,
        AddNewKind.RELOADABLE_CARD,
        AddNewKind.VOUCHER,
        AddNewKind.REWARD_PROGRAM,
    )

    @Before
    fun setUp() {
        compose.setContent { AppTheme { AddNewScreen(onBack = { closed++ }, onPick = { picked += it }) } }
    }

    @Test
    fun sixKindsAreShownInOrder() {
        assertEquals(order, AddNewKind.entries.toList())
        val tops = order.map {
            val row = compose.onNodeWithTag("addNew_${it.name}")
            row.assertIsDisplayed()
            row.fetchSemanticsNode().boundsInRoot.top
        }
        assertEquals(tops.sorted(), tops)
    }

    @Test
    fun eachRowReportsItsKind() {
        order.forEach { compose.onNodeWithTag("addNew_${it.name}").performClick() }

        assertEquals(order, picked)
    }

    @Test
    fun closeGoesBackWithoutAChoice() {
        compose.onNodeWithContentDescription("Close").performClick()

        assertEquals(1, closed)
        assertEquals(emptyList<AddNewKind>(), picked)
    }
}
