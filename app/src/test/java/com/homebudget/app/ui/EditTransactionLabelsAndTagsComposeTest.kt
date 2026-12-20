package com.homebudget.app.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.family.ExpensePerson
import com.homebudget.app.domain.family.ExpensePersonTag
import com.homebudget.app.domain.family.ExpenseTag
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.ui.edit.EditFormState
import com.homebudget.app.ui.edit.EditLineState
import com.homebudget.app.domain.validation.TxField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The category fields with long names, and the For chips, on the Expense form. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class EditTransactionLabelsAndTagsComposeTest {

    @get:Rule val compose = createComposeRule()

    private val longName = "Plumbing and bathroom fittings and accessories for the new flat"
    private val main = Category(1, "Household maintenance", CategoryKind.EXPENSE, "home", 0xFF336699)
    private val group = Category(2, longName, CategoryKind.EXPENSE, "home", 0xFF336699, parentId = 1)

    private fun expense() = EditFormState(
        loading = false, accountId = 1, allAccounts = listOf(Account(1, "Cash", AccountType.CASH)),
        allCategories = listOf(main, group),
    )

    private fun show(state: EditFormState) {
        val h = mutableStateOf(state)
        compose.setContent { HarnessForm(get = { h.value }, set = { h.value = it }) }
    }

    /** The text takes more than one line and every character of it is drawn. */
    private fun assertWrappedNotCut(text: String) {
        val results = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results) }
        val result = results.single()
        val last = result.lineCount - 1
        assertTrue("$text should wrap", result.lineCount > 1)
        assertFalse("$text is ellipsized", result.isLineEllipsized(last))
        assertEquals(text.length, result.getLineEnd(last, visibleEnd = false))
    }

    @Test
    @Config(qualifiers = "w320dp-h1600dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text sizes, so a large font really is large
    fun theCategoryFieldShowsTheWholeGroupNameWithItsMainGroupUnderIt() {
        RuntimeEnvironment.setFontScale(2f)
        show(expense().copy(categoryId = 2))
        assertWrappedNotCut(longName)
        compose.onNodeWithText("Household maintenance", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Category, $longName, in Household maintenance").assertExists()
    }

    @Test
    fun anErrorReplacesTheCaption() {
        show(expense().copy(categoryId = 2, errors = mapOf(TxField.CATEGORY to "Choose an active category")))
        compose.onNodeWithText("Choose an active category", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Household maintenance", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun theLineGroupFieldUsesTheSameLabels() {
        show(expense().copy(lines = listOf(EditLineState(uid = "u1", categoryId = 2))))
        compose.onNodeWithText(longName, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Household maintenance", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Group, $longName, in Household maintenance").assertExists()
    }

    private val people = listOf(ExpensePerson("a", "Alex", true), ExpensePerson("s", "Sam", true), ExpensePerson("k", "Kim", true))

    private fun family(selected: Set<String>) = expense().copy(
        familyPeople = people,
        familyTags = listOf(ExpenseTag("p", "Parents", true), ExpenseTag("o", "Old", true), ExpenseTag("e", "Empty", true)),
        familyTagLinks = listOf(ExpensePersonTag("p", "a"), ExpensePersonTag("p", "s"), ExpensePersonTag("o", "gone")),
        selectedFamilyMemberUids = selected,
    )

    @Test
    fun aTagShowsAsPickedOnlyForExactlyItsPeopleAndAnEmptyTagIsNotShown() {
        show(family(setOf("a", "s", "k")))
        compose.onNodeWithText("All").assertIsSelected()
        compose.onNodeWithText("Parents (2)").assertIsNotSelected()
        compose.onNodeWithText("Old (", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Empty (", substring = true).assertDoesNotExist()
    }

    @Test
    fun theLeftOutPeopleAreNamed() {
        show(
            family(setOf("a", "s")).copy(
                inactiveFamilyPeople = listOf(ExpensePerson("r", "Robin", false)),
                leftOutMemberUids = setOf("r"),
            ),
        )
        compose.onNodeWithText("Parents (2)").assertIsSelected()
        compose.onNodeWithText("All").assertIsNotSelected()
        compose.onNodeWithText("Inactive people were left out: Robin.").assertExists()
    }
}
