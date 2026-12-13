package com.homebudget.app.ui.common

import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A space that tests can set to Shared or Private, also while a screen is open. */
class FakeSpaceProvider(space: Space) : SpaceProvider {
    private val flow = MutableStateFlow(space)
    override val current: StateFlow<Space> = flow

    fun switchTo(space: Space) {
        flow.value = space
    }
}
