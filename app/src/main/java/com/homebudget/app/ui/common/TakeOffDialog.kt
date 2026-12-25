package com.homebudget.app.ui.common

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.homebudget.app.domain.shopping.ListOffer

/**
 * Asked after an expense or a bill approval bought items that are on the list but didn't come from it.
 * Nothing is removed without a yes; closing is a no. [onYes] calls ShoppingRepository.takeOff(offer).
 */
@Composable
fun TakeOffDialog(offer: ListOffer, onYes: () -> Unit, onNo: () -> Unit) {
    val count = offer.entries.size
    val what = if (count == 1) "1 bought item" else "$count bought items"
    AlertDialog(
        onDismissRequest = onNo,
        title = { Text("Take $what off the list?") },
        text = { Text(offer.entries.joinToString(", ") { it.name }) },
        confirmButton = { TextButton(onClick = onYes) { Text("Yes") } },
        dismissButton = { TextButton(onClick = onNo) { Text("No") } },
    )
}
