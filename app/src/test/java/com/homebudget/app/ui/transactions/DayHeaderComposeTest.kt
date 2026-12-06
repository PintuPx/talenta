package com.homebudget.app.ui.transactions

import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.finance.PeriodSummary
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** The day heading shows that day's spent and income and reads as one line. */
@RunWith(AndroidJUnit4::class)
class DayHeaderComposeTest {
    @get:Rule val compose = createComposeRule()

    private val day = LocalDate.of(2026, 11, 19)
    private val label get() = DateFormats.dayLabel(day)
    private val fmt = MoneyFormatter(MoneyFormatter.DEFAULT_CURRENCY)

    @Test
    fun showsSpentAndIncomeAndOneSpokenLine() {
        compose.setContent { AppTheme { DayHeader(day, PeriodSummary(income = 500_00, grossExpense = 1400_00, refunds = 150_00)) } }

        compose.onNode(hasText("Spent ${fmt.format(1250_00)}", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("Income ${fmt.format(500_00)}", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("Spent", substring = true))
            .assertContentDescriptionEquals("$label, spent ${fmt.format(1250_00)}, income ${fmt.format(500_00)}")
    }

    @Test
    fun aDayWithOnlyIncomeHasNoSpentText() {
        compose.setContent { AppTheme { DayHeader(day, PeriodSummary(income = 500_00, grossExpense = 0, refunds = 0)) } }

        compose.onNode(hasText("Spent", substring = true)).assertDoesNotExist()
        compose.onNode(hasText("Income ${fmt.format(500_00)}", substring = true))
            .assertContentDescriptionEquals("$label, income ${fmt.format(500_00)}")
    }

    @Test
    fun aTransferOnlyDayShowsNoTotals() {
        compose.setContent { AppTheme { DayHeader(day, PeriodSummary.ZERO) } }

        compose.onNode(hasText("Spent", substring = true)).assertDoesNotExist()
        compose.onNode(hasText("Income", substring = true)).assertDoesNotExist()
        compose.onNode(hasText(label)).assertContentDescriptionEquals(label)
    }
}
