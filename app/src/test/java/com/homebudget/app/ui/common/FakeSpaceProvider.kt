package com.homebudget.app.ui.common

import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A space that tests can fix to Shared or Private. */
class FakeSpaceProvider(space: Space) : SpaceProvider {
    override val current: StateFlow<Space> = MutableStateFlow(space)
}
