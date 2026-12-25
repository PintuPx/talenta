package com.homebudget.app.ui.accounts.rewards

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.RewardProgram
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.rewards.VoucherGroup
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Menus and the delete question of voucher and program pages, and the vouchers list (made-up data). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class RewardScreensComposeTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.of(2026, 11, 20)
    private var deleted = 0

    private fun showVoucher(archived: Boolean = false) {
        val voucher = Voucher(id = 3, name = "Fake Voucher", archived = archived)
        val actions = VoucherActions(
            edit = {}, toggleArchived = {}, delete = { deleted++ }, openUsedDialog = {}, setUsedDate = {},
            dismissUsedDialog = {}, markUsed = {}, markActive = {},
        )
        compose.setContent {
            AppTheme { VoucherContent(VoucherUiState(voucher = voucher, today = today), actions, onBack = {}) }
        }
    }

    private fun showProgram(active: Boolean = true) {
        val program = RewardProgram(id = 4, name = "Fake Points", active = active)
        val actions = RewardProgramActions(
            edit = {}, openHistory = {}, toggleActive = {}, delete = { deleted++ }, openPointsDialog = {},
            setNewPoints = {}, setNewPointsDate = {}, dismissPointsDialog = {}, savePoints = {},
        )
        compose.setContent {
            AppTheme { RewardProgramContent(RewardProgramUiState(program = program, today = today), actions, onBack = {}) }
        }
    }

    private fun showList(groups: Map<VoucherGroup, List<Voucher>>) {
        val state = VouchersUiState(loading = false, groups = groups, today = today)
        compose.setContent { AppTheme { VouchersContent(state, onBack = {}, onAdd = {}, onOpen = {}) } }
    }

    private fun openMenu() = compose.onNodeWithTag("menu").performClick()

    private fun click(text: String) = compose.onNodeWithText(text).performClick()

    @Test
    fun deletingAVoucherAsksFirst() {
        showVoucher()
        openMenu()
        click("Delete")

        compose.onNodeWithText("Delete voucher?").assertIsDisplayed()
        assertEquals(0, deleted)

        click("Delete")
        assertEquals(1, deleted)
    }

    @Test
    fun cancellingTheVoucherQuestionDeletesNothing() {
        showVoucher()
        openMenu()
        click("Delete")

        click("Cancel")

        compose.onNodeWithText("Delete voucher?").assertDoesNotExist()
        assertEquals(0, deleted)
    }

    @Test
    fun deletingAProgramAsksFirst() {
        showProgram()
        openMenu()
        click("Delete")

        compose.onNodeWithText("Delete reward program?").assertIsDisplayed()
        assertEquals(0, deleted)

        click("Delete")
        assertEquals(1, deleted)
    }

    @Test
    fun aVouchersMenuOffersArchive() {
        showVoucher()
        openMenu()

        compose.onNodeWithText("Archive").assertIsDisplayed()
        compose.onNodeWithText("Restore").assertDoesNotExist()
    }

    @Test
    fun anArchivedVouchersMenuOffersRestore() {
        showVoucher(archived = true)
        openMenu()

        compose.onNodeWithText("Restore").assertIsDisplayed()
        compose.onNodeWithText("Archive").assertDoesNotExist()
    }

    @Test
    fun anActiveProgramsMenuOffersMakeInactive() {
        showProgram()
        openMenu()

        compose.onNodeWithText("Make inactive").assertIsDisplayed()
        compose.onNodeWithText("Make active").assertDoesNotExist()
    }

    @Test
    fun anInactiveProgramsMenuOffersMakeActive() {
        showProgram(active = false)
        openMenu()

        compose.onNodeWithText("Make active").assertIsDisplayed()
        compose.onNodeWithText("Make inactive").assertDoesNotExist()
    }

    @Test
    fun aFailedReadIsNotShownAsNoVouchers() {
        val state = VouchersUiState(loading = false, error = "Could not load the vouchers", today = today)
        compose.setContent { AppTheme { VouchersContent(state, onBack = {}, onAdd = {}, onOpen = {}) } }

        compose.onNodeWithText("Could not load the vouchers").assertIsDisplayed()
        compose.onNodeWithText("No vouchers yet").assertDoesNotExist()
    }

    @Test
    fun aListWithoutVouchersShowsTheEmptyState() {
        showList(emptyMap())

        compose.onNodeWithText("No vouchers yet").assertIsDisplayed()
        compose.onNodeWithTag("addVoucher").assertIsDisplayed()
        compose.onNodeWithTag("group_active").assertDoesNotExist()
    }

    @Test
    fun groupsWithoutVouchersAreHidden() {
        showList(mapOf(VoucherGroup.ACTIVE to listOf(Voucher(id = 3, name = "Fake Voucher"))))

        compose.onNodeWithTag("group_active").assertIsDisplayed()
        compose.onNodeWithTag("group_used").assertDoesNotExist()
        compose.onNodeWithTag("group_expired").assertDoesNotExist()
        compose.onNodeWithTag("group_archived").assertDoesNotExist()
        compose.onNodeWithText("No vouchers yet").assertDoesNotExist()
    }

    @Test
    fun archivedStartsClosedAndOpensOnATap() {
        showList(mapOf(VoucherGroup.ARCHIVED to listOf(Voucher(id = 5, name = "Fake Old Voucher", archived = true))))
        compose.onNodeWithTag("voucher_5").assertDoesNotExist()

        compose.onNodeWithTag("group_archived").performClick()

        compose.onNodeWithTag("voucher_5").assertIsDisplayed()
    }
}
