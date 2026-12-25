package com.homebudget.app.ui.history

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.homebudget.app.domain.history.HistoryKind
import com.homebudget.app.ui.theme.LocalFinanceColors

/** The name of a kind on a History row; chips use the same name except for [HistoryKind.MEMBER]. */
internal fun historyKindLabel(kind: HistoryKind): String = when (kind) {
    HistoryKind.EXPENSE -> "Expense"
    HistoryKind.INCOME -> "Income"
    HistoryKind.TRANSFER -> "Transfer"
    HistoryKind.ACCOUNT -> "Account"
    HistoryKind.CATEGORY -> "Category"
    HistoryKind.BUDGET -> "Budget"
    HistoryKind.BILL -> "Bill"
    HistoryKind.REPEATING -> "Repeating"
    HistoryKind.MONTH_CLOSE -> "Month close"
    HistoryKind.MEMBER -> "Member"
    HistoryKind.PAYMENT_METHOD -> "Payment method"
    HistoryKind.PURPOSE -> "Purpose"
    HistoryKind.VOUCHER -> "Voucher"
    HistoryKind.REWARD_PROGRAM -> "Reward program"
    HistoryKind.STOCK_ITEM -> "Stock item"
    HistoryKind.SHOPPING_ITEM -> "Shopping item"
    HistoryKind.OTHER -> "Other"
}

internal fun historyKindIcon(kind: HistoryKind): ImageVector = when (kind) {
    HistoryKind.EXPENSE -> Icons.Filled.Receipt
    HistoryKind.INCOME -> Icons.Filled.ArrowDownward
    HistoryKind.TRANSFER -> Icons.Filled.SwapHoriz
    HistoryKind.ACCOUNT -> Icons.Filled.AccountBalanceWallet
    HistoryKind.CATEGORY -> Icons.Filled.Category
    HistoryKind.BUDGET -> Icons.Filled.Savings
    HistoryKind.BILL -> Icons.AutoMirrored.Filled.ReceiptLong
    HistoryKind.REPEATING -> Icons.Filled.Repeat
    HistoryKind.MONTH_CLOSE -> Icons.Filled.CalendarToday
    HistoryKind.MEMBER -> Icons.Filled.Group
    HistoryKind.PAYMENT_METHOD -> Icons.Filled.Payments
    HistoryKind.PURPOSE -> Icons.Filled.Flag
    HistoryKind.VOUCHER -> Icons.Filled.ConfirmationNumber
    HistoryKind.REWARD_PROGRAM -> Icons.Filled.WorkspacePremium
    HistoryKind.STOCK_ITEM -> Icons.Filled.Inventory2
    HistoryKind.SHOPPING_ITEM -> Icons.Filled.ShoppingCart
    HistoryKind.OTHER -> Icons.AutoMirrored.Filled.HelpOutline
}

@Composable
internal fun historyKindColor(kind: HistoryKind): Color = when (kind) {
    HistoryKind.EXPENSE -> LocalFinanceColors.current.expense
    HistoryKind.INCOME, HistoryKind.ACCOUNT -> LocalFinanceColors.current.income
    HistoryKind.TRANSFER -> LocalFinanceColors.current.transfer
    HistoryKind.MONTH_CLOSE -> LocalFinanceColors.current.warning
    HistoryKind.BUDGET, HistoryKind.REPEATING -> MaterialTheme.colorScheme.primary
    HistoryKind.CATEGORY, HistoryKind.BILL, HistoryKind.MEMBER,
    HistoryKind.PAYMENT_METHOD, HistoryKind.PURPOSE, HistoryKind.VOUCHER, HistoryKind.REWARD_PROGRAM,
    HistoryKind.STOCK_ITEM, HistoryKind.SHOPPING_ITEM -> MaterialTheme.colorScheme.secondary
    HistoryKind.OTHER -> MaterialTheme.colorScheme.onSurfaceVariant
}
