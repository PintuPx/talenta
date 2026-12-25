package com.homebudget.app.ui.accounts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.RewardProgram
import com.homebudget.app.domain.rewards.RewardCounts
import com.homebudget.app.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The cards, vouchers and rewards section of the Accounts page (made-up data). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h2000dp")
class RewardsSectionComposeTest {
    @get:Rule val compose = createComposeRule()

    private var openedProgram: Long? = null

    private val sample = RewardsSectionState(
        counts = RewardCounts(gift = 2, reloadable = 2, vouchers = 2, programs = 1),
        giftTotal = 150_000,
        reloadableTotal = 313_000,
        activePrograms = listOf(RewardProgram(id = 7, name = "Fake Points")),
        anyGift = true,
        anyReloadable = true,
        anyVoucher = true,
    )

    private fun show(state: RewardsSectionState, fontScale: Float? = null) {
        compose.setContent {
            AppTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: density.fontScale)) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        RewardsSection(
                            state = state,
                            onOpenGiftCards = {},
                            onOpenReloadableCards = {},
                            onOpenVouchers = {},
                            onOpenProgram = { openedProgram = it },
                        )
                    }
                }
            }
        }
    }

    private fun click(tag: String) = compose.onNodeWithTag(tag).performClick()

    private fun assertState(tag: String, state: String) {
        compose.onNodeWithTag(tag).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state))
    }

    @Test
    fun theSectionStartsClosedWithItsRecordCount() {
        show(sample)

        compose.onNodeWithTag("rewardsHeader").assertTextContains("7 records")
        compose.onNodeWithTag("rewardsGift").assertDoesNotExist()
        compose.onNodeWithTag("rewardsPoints").assertDoesNotExist()
        assertState("rewardsHeader", "Closed")
    }

    @Test
    fun theSectionOpensAndClosesInPlace() {
        show(sample)

        click("rewardsHeader")
        compose.onNodeWithTag("rewardsGift").assertIsDisplayed()
        compose.onNodeWithTag("rewardsReloadable").assertIsDisplayed()
        compose.onNodeWithTag("rewardsVouchers").assertIsDisplayed()
        compose.onNodeWithTag("rewardsPoints").assertIsDisplayed()
        assertState("rewardsHeader", "Open")

        click("rewardsHeader")
        compose.onNodeWithTag("rewardsGift").assertDoesNotExist()
        assertState("rewardsHeader", "Closed")
    }

    @Test
    fun rewardPointsOpensInsideTheSection() {
        show(sample)
        click("rewardsHeader")
        compose.onNodeWithTag("rewardsProgram_7").assertDoesNotExist()
        assertState("rewardsPoints", "Closed")

        click("rewardsPoints")

        compose.onNodeWithTag("rewardsProgram_7").assertIsDisplayed()
        assertState("rewardsPoints", "Open")
    }

    @Test
    fun aProgramRowOpensItsPageAndSaysWhenPointsAreNotSet() {
        show(sample)
        click("rewardsHeader")
        click("rewardsPoints")

        compose.onNodeWithTag("rewardsProgram_7").assertTextContains("Not set")
        click("rewardsProgram_7")

        assertEquals(7L, openedProgram)
    }

    @Test
    fun withNothingStoredTheMessageShowsWithoutAnArrow() {
        show(RewardsSectionState())

        compose.onNodeWithTag("rewardsEmpty").assertIsDisplayed()
        compose.onNodeWithTag("rewardsHeader").assertHasNoClickAction()
        compose.onNodeWithTag("rewardsGift").assertDoesNotExist()
        compose.onNodeWithTag("rewardsVouchers").assertDoesNotExist()
        compose.onNodeWithTag("rewardsPoints").assertDoesNotExist()
    }

    @Test
    fun aKindHoldingOnlyArchivedRecordsStaysReachable() {
        show(RewardsSectionState(anyGift = true))

        compose.onNodeWithTag("rewardsEmpty").assertIsDisplayed()
        compose.onNodeWithTag("rewardsGift").assertIsDisplayed()
        compose.onNodeWithTag("rewardsReloadable").assertDoesNotExist()
        compose.onNodeWithTag("rewardsVouchers").assertDoesNotExist()
    }

    @Test
    fun aDueReloadShowsTheWordDue() {
        show(sample.copy(reloadDue = true))
        click("rewardsHeader")

        compose.onNodeWithTag("rewardsDue", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Due", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun withoutADueReloadThereIsNoDuePill() {
        show(sample)
        click("rewardsHeader")

        compose.onNodeWithTag("rewardsDue", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun longNamesAreDisplayedAtTheLargestFont() {
        val name = "Fake Very Long Reward Program Name That Has To Wrap Over Several Lines"
        show(
            sample.copy(reloadDue = true, activePrograms = listOf(RewardProgram(id = 7, name = name))),
            fontScale = 2f,
        )
        click("rewardsHeader")
        click("rewardsPoints")

        compose.onNodeWithText(name, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Due", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun aFailureShowsItsMessageAndNoRows() {
        show(RewardsSectionState(error = "Could not load cards, vouchers and rewards"))

        compose.onNodeWithTag("rewardsError").assertTextContains("Could not load cards, vouchers and rewards")
        compose.onNodeWithTag("rewardsEmpty").assertDoesNotExist()
        compose.onNodeWithTag("rewardsGift").assertDoesNotExist()
    }
}
