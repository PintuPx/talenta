package com.homebudget.app.ui.stock

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.domain.inventory.StockRepository
import com.homebudget.app.domain.inventory.TrackedCategory
import com.homebudget.app.ui.common.CategoryIcons
import com.homebudget.app.ui.common.LoadingState
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.common.attempt
import com.homebudget.app.ui.common.help.HelpIcon
import com.homebudget.app.ui.common.help.HelpIds
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val OFF_REASON = "Turn on Household stock to change category settings."

data class TrackStockUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val enabled: Boolean = false,
    val categories: List<TrackedCategory> = emptyList(),
)

@HiltViewModel
class TrackStockViewModel @Inject constructor(
    private val stock: StockRepository,
    private val settings: SettingsRepository,
    private val messages: UserMessages,
) : ViewModel() {

    val state: StateFlow<TrackStockUiState> = combine(settings.settings, stock.observeTracking()) { s, categories ->
        TrackStockUiState(loading = false, enabled = s.householdStock, categories = categories)
    }
        .catch { emit(TrackStockUiState(loading = false, error = "Could not load the settings")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TrackStockUiState())

    // The switches show what is stored, so a failed save leaves them as they were.
    fun setEnabled(on: Boolean, onSaved: () -> Unit) {
        viewModelScope.launch {
            if (attempt({ messages.show("Couldn't save the change. Try again.") }) { settings.setHouseholdStock(on) }) {
                onSaved()
            }
        }
    }

    /** [track] null = same as the main category (groups only). */
    fun setTracking(categoryId: Long, track: Boolean?) {
        viewModelScope.launch { attempt(messages::show) { stock.setTracking(categoryId, track) } }
    }
}

/** [onTurnedOff] is set when the screen was opened from Stock, which is hidden once the switch is off. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackStockScreen(
    onBack: () -> Unit,
    onTurnedOff: (() -> Unit)?,
    vm: TrackStockViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var groupsOf by rememberSaveable { mutableStateOf<Long?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Track stock") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = { HelpIcon(HelpIds.STOCK_RECORDED_AND_ESTIMATED) },
            )
        },
    ) { padding ->
        if (state.loading) {
            LoadingState(Modifier.padding(padding))
            return@Scaffold
        }
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            SwitchRow(
                title = "Household stock",
                supporting = "Track quantities and get stock suggestions.",
                checked = state.enabled,
                onChange = { on -> vm.setEnabled(on) { if (!on) onTurnedOff?.invoke() } },
            )
            Text(
                "When off, stock and suggestions are hidden. Your shopping list still works, and saved stock is kept.",
                style = MaterialTheme.typography.bodySmall,
            )
            HorizontalDivider()
            Text("Categories to track", style = MaterialTheme.typography.titleSmall)
            if (!state.enabled) Text(OFF_REASON, style = MaterialTheme.typography.bodySmall)
            if (state.categories.isEmpty()) Text("Add a category first")
            state.categories.forEach { category ->
                SwitchRow(
                    title = category.name,
                    checked = category.effective,
                    enabled = state.enabled,
                    icon = CategoryIcons.of(category.iconKey),
                    tint = Color(category.colorArgb),
                    onChange = { vm.setTracking(category.categoryId, it) },
                )
                if (category.groups.isNotEmpty()) {
                    val differ = category.groups.count { it.effective != category.effective }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(enabled = state.enabled, onClickLabel = "Change groups") {
                                groupsOf = category.categoryId
                            }
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            when (differ) {
                                0 -> "Same as ${category.name}"
                                1 -> "1 group differs"
                                else -> "$differ groups differ"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                HorizontalDivider()
            }
            Note(
                Icons.Outlined.Inventory2,
                "When tracking is on",
                "New purchases in tracked categories are added to stock. Earlier purchases are not.",
            )
            Note(
                Icons.Outlined.Archive,
                "When tracking is turned off",
                "Existing stock and saved amounts are kept. New purchases no longer update those items. " +
                    "You can archive items yourself.",
            )
        }
    }

    val main = state.categories.firstOrNull { it.categoryId == groupsOf }
    if (main != null && state.enabled) {
        AlertDialog(
            onDismissRequest = { groupsOf = null },
            title = { Text("Groups of ${main.name}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    main.groups.forEach { group ->
                        Text(group.name, style = MaterialTheme.typography.titleSmall)
                        listOf(null to "Same as ${main.name}", true to "On", false to "Off").forEach { (value, label) ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .selectable(selected = group.track == value, role = Role.RadioButton) {
                                        vm.setTracking(group.categoryId, value)
                                    }
                                    .heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                RadioButton(selected = group.track == value, onClick = null)
                                Text(label)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { groupsOf = null }) { Text("Close") } },
        )
    }
}

/** Read as "Groceries, track stock, on". */
@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    supporting: String? = null,
    icon: ImageVector? = null,
    tint: Color = Color.Unspecified,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .semantics {
                stateDescription = listOfNotNull(
                    "track stock".takeIf { supporting == null },
                    if (checked) "on" else "off",
                    OFF_REASON.takeIf { !enabled },
                ).joinToString(", ")
            }
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = tint)
        Column(Modifier.weight(1f)) {
            Text(title)
            supporting?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun Note(icon: ImageVector, title: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null)
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodySmall)
        }
    }
}
