package com.homebudget.app.ui.household

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homebudget.app.R

/** The Household tab. The shopping list is always here; Stock only while Household stock is on. */
@Composable
fun HouseholdScreen(
    onOpenShopping: () -> Unit,
    onOpenStock: () -> Unit,
    vm: HouseholdViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    HouseholdContent(state, onOpenShopping, onOpenStock)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HouseholdContent(
    state: HouseholdUiState,
    onOpenShopping: () -> Unit,
    onOpenStock: () -> Unit,
) {
    Scaffold(topBar = { TopAppBar(title = { Text("Household") }) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            Text(
                "Shopping and stock management",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            )
            HorizontalDivider()
            HouseholdRow(
                icon = R.drawable.ic_shopping_basket,
                title = "Shopping list",
                description = "Manage items, quantities and priorities.",
                onClick = onOpenShopping,
            )
            HorizontalDivider()
            if (state.stockOn == true) {
                HouseholdRow(
                    icon = R.drawable.ic_box,
                    title = "Stock",
                    description = "View stock levels and purchase suggestions.",
                    onClick = onOpenStock,
                )
                HorizontalDivider()
            }
            if (state.stockOn == false) {
                Text(
                    "Shopping list remains available even when stock tracking is disabled.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

/** Read as one button: the icon and the arrow are decorative. */
@Composable
private fun HouseholdRow(
    @DrawableRes icon: Int,
    title: String,
    description: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(ImageVector.vectorResource(icon), contentDescription = null)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            ImageVector.vectorResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
