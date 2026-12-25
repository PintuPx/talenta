package com.homebudget.app.ui.navigation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NavigationRequestsTest {
    private val navigation = NavigationRequests()
    private val calendar = listOf<NavigationRequest>(NavigationRequest.RepeatingCalendar)

    /** Listens the way the navigation does: first to the requests, then for the kept ones. */
    private fun TestScope.listen(): Pair<List<NavigationRequest>, List<Job>> {
        val seen = mutableListOf<NavigationRequest>()
        val jobs = listOf(
            backgroundScope.launch(Dispatchers.Unconfined) { navigation.requests.collect { seen += it } },
            backgroundScope.launch(Dispatchers.Unconfined) { navigation.passOnKept() },
        )
        return seen to jobs
    }

    @Test
    fun aKeptRequestReachesALaterListenerOnce() = runTest {
        navigation.openWhenReady(NavigationRequest.RepeatingCalendar)

        val (first, jobs) = listen()
        assertEquals(calendar, first)
        jobs.forEach { it.cancel() }

        val (second, _) = listen()
        assertEquals("not repeated after a recreation", emptyList<NavigationRequest>(), second)
    }

    @Test
    fun aRequestKeptWhileListeningIsPassedOnEveryTime() = runTest {
        val (seen, _) = listen()
        navigation.openWhenReady(NavigationRequest.RepeatingCalendar)
        navigation.openWhenReady(NavigationRequest.RepeatingCalendar)
        assertEquals(calendar + calendar, seen)
    }

    @Test
    fun aKeptItemIsTakenOnce() {
        navigation.openCycleWhenReady(3, 2)
        assertEquals(CycleToOpen(3, 2), navigation.cycleToOpen.value)
        assertEquals(CycleToOpen(3, 2), navigation.takeCycleToOpen())
        assertNull(navigation.takeCycleToOpen())
    }

    @Test
    fun aKeptItemAsksForTheCalendarInItsOwnWay() = runTest {
        val (seen, _) = listen()
        navigation.openCycleWhenReady(3, 2)
        navigation.openWhenReady(NavigationRequest.RepeatingCalendar)
        assertEquals(listOf(NavigationRequest.RepeatingCalendarItem, NavigationRequest.RepeatingCalendar), seen)
    }

    @Test
    fun aPlainCalendarRequestDropsAKeptItem() {
        navigation.openCycleWhenReady(3, 2)
        navigation.openWhenReady(NavigationRequest.RepeatingCalendar)
        assertNull(navigation.cycleToOpen.value)
    }
}
