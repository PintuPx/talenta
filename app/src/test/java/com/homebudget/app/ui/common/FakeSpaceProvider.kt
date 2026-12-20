package com.homebudget.app.ui.common

import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking

/** A space that tests can set to Shared or Private, also while a screen is open. */
class FakeSpaceProvider(space: Space) : SpaceProvider {
    private val flow = MutableStateFlow(space)
    override val current: StateFlow<Space> = flow

    private val mirrors = mutableListOf<SettingsRepository>()

    /** Keeps [settings] (the source screens read Private mode from) in step with this provider, now and on every switch. */
    fun mirrorTo(settings: SettingsRepository) {
        mirrors += settings
        runBlocking { settings.setPrivateMode(flow.value == Space.PRIVATE) }
    }

    fun switchTo(space: Space) {
        flow.value = space
        runBlocking { mirrors.forEach { it.setPrivateMode(space == Space.PRIVATE) } }
    }
}
