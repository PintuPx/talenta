package com.homebudget.app.ui.navigation

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Create expense on the shopping list, with the real navigation library. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class OpenExpenseFromListTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var nav: NavHostController

    private class Holder(val handle: SavedStateHandle) : ViewModel()

    @Before
    fun showList() {
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = ShoppingListRoute) {
                composable<ShoppingListRoute> {}
                composable<EditTransactionRoute> {}
            }
        }
        compose.waitForIdle()
    }

    /** The route as the expense form's view model reads it: from its saved state. */
    private fun listUidsInTheForm(): List<String> {
        val factory = viewModelFactory { initializer { Holder(createSavedStateHandle()) } }
        val handle = ViewModelProvider(nav.currentBackStackEntry!!, factory)[Holder::class.java].handle
        return handle.toRoute<EditTransactionRoute>().listUids
    }

    @Test
    fun theFormGetsEveryTickedItem() {
        listOf(emptyList(), listOf("a-1"), listOf("a-1", "b/2 &", "c,3")).forEach { uids ->
            compose.runOnIdle { nav.openExpenseFromList(uids) }
            compose.runOnIdle {
                assertEquals(uids, listUidsInTheForm())
                nav.popBackStack()
            }
        }
    }

    @Test
    fun twoQuickTapsOpenOneForm() {
        compose.runOnIdle {
            nav.openExpenseFromList(listOf("a-1"))
            nav.openExpenseFromList(listOf("a-1"))
        }
        compose.runOnIdle {
            assertTrue(nav.currentDestination!!.hasRoute<EditTransactionRoute>())
            nav.popBackStack()
        }
        compose.runOnIdle { assertTrue(nav.currentDestination!!.hasRoute<ShoppingListRoute>()) }
    }
}
