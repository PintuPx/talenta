package com.homebudget.app.ui.navigation

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import javax.inject.Inject
import javax.inject.Singleton

/** A screen to open from outside the navigation graph. */
sealed interface NavigationRequest {
    /** The repeating calendar on today's view (`RecurringRoute`). */
    data object RepeatingCalendar : NavigationRequest

    /**
     * The same screen for one tapped item ([NavigationRequests.openCycleWhenReady]). The calendar opens that item's
     * details itself, so unlike [RepeatingCalendar] this must not close an open sheet: it may arrive after it opened.
     */
    data object RepeatingCalendarItem : NavigationRequest
}

/** The item whose details the repeating calendar should open. */
data class CycleToOpen(val ruleId: Long, val cycle: Int)

/**
 * App-wide navigation requests, collected by `AppRoot`, so code without a navigation callback can open a screen:
 * the start-up snackbar's **Review** action (MainViewModel, D3.7) and the upgrade notice's
 * **Open repeating transactions** (Home, M050-22). Same pattern as [com.homebudget.app.ui.common.UserMessages].
 */
@Singleton
class NavigationRequests @Inject constructor() {
    private val _requests = MutableSharedFlow<NavigationRequest>(extraBufferCapacity = 8)
    val requests: SharedFlow<NavigationRequest> = _requests.asSharedFlow()

    fun open(request: NavigationRequest) {
        _requests.tryEmit(request)
    }

    /** A request waiting for the navigation to be ready. */
    private val kept = MutableStateFlow<NavigationRequest?>(null)

    private val _cycleToOpen = MutableStateFlow<CycleToOpen?>(null)

    /** The item the calendar still has to open; it takes it with [takeCycleToOpen]. */
    val cycleToOpen: StateFlow<CycleToOpen?> = _cycleToOpen.asStateFlow()

    /**
     * Like [open], but kept until the navigation can follow it, for a request that may arrive while the app is still
     * starting. A plain calendar request drops an item kept before.
     */
    fun openWhenReady(request: NavigationRequest) {
        if (request == NavigationRequest.RepeatingCalendar) _cycleToOpen.value = null
        kept.value = request
    }

    /** Opens the calendar as [openWhenReady] does, then the details of cycle [cycle] of rule [ruleId]. */
    fun openCycleWhenReady(ruleId: Long, cycle: Int) {
        _cycleToOpen.value = CycleToOpen(ruleId, cycle)
        kept.value = NavigationRequest.RepeatingCalendarItem
    }

    /** The kept item, once: later calls return null until a new one is kept. */
    fun takeCycleToOpen(): CycleToOpen? = _cycleToOpen.getAndUpdate { null }

    /**
     * Passes each kept request on through [open], once. Run it only where [requests] is already collected for the
     * navigation itself; it does not return.
     */
    suspend fun passOnKept() {
        kept.collect { request ->
            if (request != null && kept.compareAndSet(request, null)) open(request)
        }
    }
}
