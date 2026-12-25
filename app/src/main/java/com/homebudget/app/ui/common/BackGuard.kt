package com.homebudget.app.ui.common

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

/** What Back does on a form. */
enum class BackDecision {
    /** Nothing to lose: leave. */
    LEAVE,

    /** Ask "Discard changes?" first. */
    ASK_DISCARD,

    /** Leave at once, but keep a copy so the previous screen can offer Restore. */
    LEAVE_AND_KEEP,
}

/**
 * Handles Back (the system gesture and the top-bar arrow) for a form. [onBack] says what to do;
 * "Discard changes?" is remembered across rotation and process death. Save and Delete never come here.
 */
@Composable
fun BackGuard(
    onBack: () -> BackDecision,
    onLeave: () -> Unit,
    content: @Composable (requestBack: () -> Unit) -> Unit,
) = BackGuardWithDuplicate(onBack, onLeave, onDuplicate = onLeave) { requestBack, _ -> content(requestBack) }

/**
 * [BackGuard] plus Duplicate: [requestDuplicate] asks the same question as Back ("Discard changes?" when
 * something changed) and calls [onDuplicate] only after Discard, or at once when nothing would be lost.
 */
@Composable
fun BackGuardWithDuplicate(
    onBack: () -> BackDecision,
    onLeave: () -> Unit,
    onDuplicate: () -> Unit,
    /** False while the form is still loading: Discard from a Duplicate question then does nothing and the dialog stays. */
    canDuplicate: () -> Boolean = { true },
    content: @Composable (requestBack: () -> Unit, requestDuplicate: () -> Unit) -> Unit,
) {
    // 0 = not asking, 1 = asking before Back, 2 = asking before Duplicate; kept across rotation and process death.
    var asking by rememberSaveable { mutableStateOf(0) }
    val requestBack = {
        when (onBack()) {
            BackDecision.ASK_DISCARD -> asking = 1
            BackDecision.LEAVE, BackDecision.LEAVE_AND_KEEP -> onLeave()
        }
    }
    val requestDuplicate = {
        when (onBack()) {
            BackDecision.ASK_DISCARD -> asking = 2
            BackDecision.LEAVE, BackDecision.LEAVE_AND_KEEP -> onDuplicate()
        }
    }
    BackHandler { requestBack() }
    content(requestBack, requestDuplicate)
    if (asking != 0) {
        AlertDialog(
            onDismissRequest = { asking = 0 },
            title = { Text("Discard changes?") },
            text = { Text("What you changed on this screen will be lost.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val then = asking
                        if (then == 2 && !canDuplicate()) return@TextButton
                        asking = 0
                        if (then == 2) onDuplicate() else onLeave()
                    },
                    modifier = Modifier.testTag("discard"),
                ) { Text("Discard") }
            },
            dismissButton = {
                TextButton(onClick = { asking = 0 }, modifier = Modifier.testTag("keepEditing")) { Text("Keep editing") }
            },
        )
    }
}
