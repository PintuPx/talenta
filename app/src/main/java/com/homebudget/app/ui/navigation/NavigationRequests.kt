package com.homebudget.app.ui.navigation

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton

/** A screen to open from outside the navigation graph. */
sealed interface NavigationRequest {
    /** The repeating calendar on today's view (`RecurringRoute`). */
    data object RepeatingCalendar : NavigationRequest
}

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
}
