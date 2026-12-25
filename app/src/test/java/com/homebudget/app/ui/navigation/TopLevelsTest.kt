package com.homebudget.app.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

/** The list behind the bottom bar (A5). */
class TopLevelsTest {
    @Test
    fun fiveTabsInOrderWithoutAccounts() {
        assertEquals(
            listOf("Dashboard", "Transactions", "Reports", "Household", "Settings"),
            topLevels.map { it.label },
        )
        assertEquals(
            listOf(HomeRoute::class, TransactionsRoute::class, ReportsRoute::class, HouseholdRoute::class, SettingsRoute::class),
            topLevels.map { it.routeClass },
        )
    }

    @Test
    fun everyTabHasItsOwnIcon() {
        assertEquals(topLevels.size, topLevels.map { it.icon }.toSet().size)
    }
}
