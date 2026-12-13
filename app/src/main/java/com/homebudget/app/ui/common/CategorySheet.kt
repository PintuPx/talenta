package com.homebudget.app.ui.common

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.category.CategorySteps
import com.homebudget.app.domain.model.Category

/**
 * Two-level category picker. Main groups are shown first; tapping one that has groups opens its
 * groups plus an "All <main group>" option to use the main group itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategorySheet(
    categories: List<Category>,
    selectedId: Long?,
    onSelect: (Category) -> Unit,
    onManage: (() -> Unit)?,
    onDismiss: () -> Unit,
    title: String = "Choose category",
) {
    val steps = remember(categories) { CategorySteps(categories) }
    var openMainId by rememberSaveable { mutableStateOf(steps.initialOpenMain(selectedId)) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val main = openMainId?.let { id -> steps.mains.firstOrNull { it.id == id } }
            if (main != null) {
                IconButton(onClick = { openMainId = null }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to main groups")
                }
                Text(main.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            } else {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 8.dp))
            }
            if (onManage != null) TextButton(onClick = onManage) { Text("Manage") }
        }
        if (categories.isEmpty()) {
            Text("No active categories of this type. Use Manage to add one.", modifier = Modifier.padding(16.dp))
        }
        CategoryStepsGrid(
            steps = steps,
            openMainId = openMainId,
            selectedId = selectedId,
            onOpen = { openMainId = it },
            onSelect = onSelect,
            modifier = Modifier.navigationBarsPadding(),
        )
    }
}
