package com.homebudget.app.ui.accounts.rewards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.ui.common.LoadingState
import java.time.LocalDate

@Composable
fun RewardProgramEditScreen(
    onDone: () -> Unit,
    vm: RewardProgramEditViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val finished by vm.finished.collectAsStateWithLifecycle()
    LaunchedEffect(finished) { if (finished) onDone() }
    RewardProgramEditContent(
        state,
        RewardProgramEditActions(
            setName = vm::setName, setPoints = vm::setPoints, setPointsAsOf = vm::setPointsAsOf,
            setExpiresOn = vm::setExpiresOn, setActive = vm::setActive, setNote = vm::setNote,
            save = vm::save, cancel = onDone,
        ),
    )
}

internal class RewardProgramEditActions(
    val setName: (String) -> Unit,
    val setPoints: (String) -> Unit,
    val setPointsAsOf: (LocalDate?) -> Unit,
    val setExpiresOn: (LocalDate?) -> Unit,
    val setActive: (Boolean) -> Unit,
    val setNote: (String) -> Unit,
    val save: () -> Unit,
    val cancel: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RewardProgramEditContent(state: RewardProgramEditUiState, actions: RewardProgramEditActions) {
    val form = state.form
    val focus = LocalFocusManager.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (form == null || form.isNew) "Add reward program" else "Edit reward program") },
                navigationIcon = {
                    IconButton(onClick = actions.cancel) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        if (form == null) {
            LoadingState(Modifier.padding(padding))
            return@Scaffold
        }
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = form.name,
                onValueChange = actions.setName,
                label = { Text("Program name *") },
                isError = form.nameError != null,
                supportingText = form.nameError?.let { { Text(it) } },
                modifier = Modifier.fillMaxWidth().testTag("programName"),
            )
            OutlinedTextField(
                value = form.pointsText,
                onValueChange = actions.setPoints,
                label = { Text("Points (optional)") },
                isError = form.pointsError != null,
                supportingText = form.pointsError?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("programPointsField"),
            )
            DateField(
                label = "Points as of", date = form.pointsAsOf, today = state.today,
                onPick = { focus.clearFocus(); actions.setPointsAsOf(it) }, tag = "pointsAsOf",
                onClear = { actions.setPointsAsOf(null) }, latest = state.today, error = form.pointsAsOfError,
            )
            Text("Required when points are entered.", style = MaterialTheme.typography.bodySmall)
            DateField(
                label = "Expiry date (optional)", date = form.expiresOn, today = state.today,
                onPick = { focus.clearFocus(); actions.setExpiresOn(it) }, tag = "expiresOn",
                onClear = { actions.setExpiresOn(null) },
            )
            SwitchRow(
                label = "Active", checked = form.active, onChange = actions.setActive, tag = "programActive",
                supporting = "Show this program as active.",
            )
            OutlinedTextField(
                value = form.note,
                onValueChange = actions.setNote,
                label = { Text("Note (optional)") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth().testTag("programNote"),
            )
            form.saveError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("saveError")) }
            FormButtons(onCancel = actions.cancel, onSave = { focus.clearFocus(); actions.save() }, saving = form.saving)
        }
    }
}
