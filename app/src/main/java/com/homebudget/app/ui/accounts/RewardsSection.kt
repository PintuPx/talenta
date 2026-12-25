package com.homebudget.app.ui.accounts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.model.RewardProgram
import com.homebudget.app.ui.common.EmptyState
import com.homebudget.app.ui.common.LocalMoneyFormatter
import com.homebudget.app.ui.accounts.rewards.GroupHeading
import com.homebudget.app.ui.theme.LocalStatusColors
import java.text.NumberFormat

/**
 * "Cards, Vouchers & Rewards" on the Accounts page. Closed at start; which parts are open is screen state only.
 * With nothing counted there is no arrow: the empty message shows, followed by the rows of the kinds that still
 * have archived, used, expired or inactive records.
 */
@Composable
internal fun RewardsSection(
    state: RewardsSectionState,
    onOpenGiftCards: () -> Unit,
    onOpenReloadableCards: () -> Unit,
    onOpenVouchers: () -> Unit,
    onOpenProgram: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var pointsOpen by rememberSaveable { mutableStateOf(false) }
    val fmt = LocalMoneyFormatter.current
    val counts = state.counts
    val ready = !state.loading && state.error == null
    val empty = ready && counts.total == 0

    Column(modifier.fillMaxWidth().testTag("rewardsSection")) {
        SectionRow(
            icon = Icons.Filled.AccountBalanceWallet,
            title = "Cards, Vouchers & Rewards",
            subtitle = "Gift cards · Reloadable cards · Vouchers · Points",
            extra = if (ready) countText(counts.total, "record") else null,
            tag = "rewardsHeader",
            expanded = if (ready && !empty) open else null,
            onClick = if (ready && !empty) ({ open = !open }) else null,
        )
        if (state.error != null) {
            Text(
                state.error,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("rewardsError"),
            )
        }
        if (empty) {
            EmptyState(
                icon = Icons.Filled.AccountBalanceWallet,
                title = "No cards, vouchers or rewards yet",
                message = "Add a record to keep track of gift cards, reloadable cards, vouchers or reward programs.\n" +
                    "Use + to get started.",
                modifier = Modifier.testTag("rewardsEmpty"),
            )
        }
        if (ready && (empty || open)) {
            Column(Modifier.padding(start = 12.dp)) {
                if (!empty || state.anyGift) {
                    SectionRow(
                        icon = Icons.Filled.CardGiftcard,
                        title = "Gift Cards",
                        subtitle = countText(counts.gift, "card"),
                        amount = if (counts.gift > 0) fmt.format(state.giftTotal) else null,
                        tag = "rewardsGift",
                        onClick = onOpenGiftCards,
                    )
                    HorizontalDivider()
                }
                if (!empty || state.anyReloadable) {
                    SectionRow(
                        icon = Icons.Filled.AccountBalanceWallet,
                        title = "Reloadable Cards",
                        subtitle = countText(counts.reloadable, "card"),
                        amount = if (counts.reloadable > 0) fmt.format(state.reloadableTotal) else null,
                        due = state.reloadDue,
                        tag = "rewardsReloadable",
                        onClick = onOpenReloadableCards,
                    )
                    HorizontalDivider()
                }
                if (!empty || state.anyVoucher) {
                    SectionRow(
                        icon = Icons.Filled.ConfirmationNumber,
                        title = "Vouchers",
                        subtitle = countText(counts.vouchers, "voucher"),
                        tag = "rewardsVouchers",
                        onClick = onOpenVouchers,
                    )
                    HorizontalDivider()
                }
                val hasPrograms = state.activePrograms.isNotEmpty() || state.inactivePrograms.isNotEmpty()
                if (!empty || hasPrograms) {
                    SectionRow(
                        icon = Icons.Filled.WorkspacePremium,
                        title = "Reward Points",
                        subtitle = countText(counts.programs, "program"),
                        tag = "rewardsPoints",
                        expanded = if (hasPrograms) pointsOpen else null,
                        onClick = if (hasPrograms) ({ pointsOpen = !pointsOpen }) else null,
                    )
                    if (hasPrograms && pointsOpen) Programs(state, onOpenProgram)
                }
            }
        }
    }
}

/** The active programs, then the inactive ones under their own heading. */
@Composable
private fun Programs(state: RewardsSectionState, onOpen: (Long) -> Unit) {
    Column(Modifier.padding(start = 24.dp)) {
        state.activePrograms.forEach { ProgramRow(it, onOpen) }
        if (state.inactivePrograms.isNotEmpty()) {
            GroupHeading(title = "Inactive", count = state.inactivePrograms.size, tag = "rewardsInactive")
            state.inactivePrograms.forEach { ProgramRow(it, onOpen) }
        }
    }
}

@Composable
private fun ProgramRow(program: RewardProgram, onOpen: (Long) -> Unit) {
    SectionRow(
        icon = null,
        title = program.name,
        amount = program.points?.let { "${NumberFormat.getIntegerInstance().format(it)} pts" } ?: "Not set",
        tag = "rewardsProgram_${program.id}",
        onClick = { onOpen(program.id) },
    )
    HorizontalDivider()
}

private fun countText(count: Int, noun: String): String = if (count == 1) "1 $noun" else "$count ${noun}s"

/**
 * One row of the section. [expanded] not null = the row opens in place (down arrow closed, up arrow open);
 * null with [onClick] = the row opens a page (right arrow).
 */
@Composable
private fun SectionRow(
    icon: ImageVector?,
    title: String,
    tag: String,
    onClick: (() -> Unit)?,
    subtitle: String? = null,
    extra: String? = null,
    amount: String? = null,
    due: Boolean = false,
    expanded: Boolean? = null,
) {
    // At the largest font the amount and the pill move under the text so nothing is cut.
    val large = LocalDensity.current.fontScale >= 1.5f
    val action = when {
        onClick == null -> Modifier.semantics(mergeDescendants = true) {}
        expanded == null -> Modifier.clickable(role = Role.Button, onClickLabel = "Open", onClick = onClick)
        else -> Modifier
            .clickable(role = Role.Button, onClickLabel = if (expanded) "Close" else "Open", onClick = onClick)
            .semantics { stateDescription = if (expanded) "Open" else "Closed" }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(tag).then(action).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) Secondary(subtitle)
            if (extra != null) Secondary(extra)
            if (large) {
                if (amount != null) Text(amount, style = MaterialTheme.typography.bodyLarge)
                if (due) DuePill()
            }
        }
        if (!large && (amount != null || due)) {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (amount != null) Text(amount, style = MaterialTheme.typography.bodyLarge)
                if (due) DuePill()
            }
        }
        if (onClick != null) {
            val arrow = when (expanded) {
                true -> Icons.Filled.ExpandLess
                false -> Icons.Filled.ExpandMore
                null -> Icons.AutoMirrored.Filled.KeyboardArrowRight
            }
            Icon(arrow, contentDescription = null)
        }
    }
}

@Composable
private fun Secondary(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DuePill() {
    val color = LocalStatusColors.current.open
    Surface(color = color.fill, contentColor = color.onFill, shape = MaterialTheme.shapes.small) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 2.dp).testTag("rewardsDue"),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(14.dp))
            Text("Due", style = MaterialTheme.typography.labelMedium)
        }
    }
}
