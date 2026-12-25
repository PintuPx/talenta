package com.homebudget.app.reminder

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.ui.navigation.CycleToOpen
import com.homebudget.app.ui.navigation.NavigationRequest
import com.homebudget.app.ui.navigation.NavigationRequests
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class ReminderIntentsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val navigation = NavigationRequests()

    private fun TestScope.opened(): List<NavigationRequest> {
        val seen = mutableListOf<NavigationRequest>()
        backgroundScope.launch(Dispatchers.Unconfined) { navigation.requests.collect { seen += it } }
        backgroundScope.launch(Dispatchers.Unconfined) { navigation.passOnKept() }
        return seen
    }

    @Test
    fun aTapOnAnItemKeepsItAndOpensTheCalendar() = runTest {
        ReminderIntents.handle(ReminderIntents.open(context, 4, 0), navigation)
        assertEquals(listOf<NavigationRequest>(NavigationRequest.RepeatingCalendarItem), opened())
        assertEquals(CycleToOpen(4, 0), navigation.takeCycleToOpen())
    }

    @Test
    fun unusableIdsOnlyOpenTheCalendar() = runTest {
        val seen = opened()
        val bad = listOf(
            ReminderIntents.open(context),
            ReminderIntents.open(context, 0, 1),
            ReminderIntents.open(context, -5, 1),
            ReminderIntents.open(context, 2, -1),
            ReminderIntents.open(context).putExtra(ReminderIntents.EXTRA_RULE_ID, "text"),
        )
        bad.forEach {
            ReminderIntents.handle(it, navigation)
            assertNull(navigation.takeCycleToOpen())
        }
        assertEquals(bad.size, seen.size)
    }

    @Test
    fun otherStartsAndStartsFromTheRecentListAreIgnored() = runTest {
        val seen = opened()
        ReminderIntents.handle(null, navigation)
        ReminderIntents.handle(Intent(Intent.ACTION_MAIN), navigation)
        ReminderIntents.handle(
            ReminderIntents.open(context, 4, 1).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY),
            navigation,
        )
        assertTrue(seen.isEmpty())
        assertNull(navigation.takeCycleToOpen())
    }
}
