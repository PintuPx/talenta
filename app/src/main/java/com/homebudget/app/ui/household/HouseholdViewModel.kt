package com.homebudget.app.ui.household

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** Null until the setting is read, so neither the Stock row nor the note flashes and disappears. */
data class HouseholdUiState(val stockOn: Boolean? = null)

@HiltViewModel
class HouseholdViewModel @Inject constructor(settings: SettingsRepository) : ViewModel() {
    val state: StateFlow<HouseholdUiState> = settings.settings
        .map { HouseholdUiState(it.householdStock) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HouseholdUiState())
}
