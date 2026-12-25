package com.homebudget.app.ui.edit

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.repository.RecurringRepository
import com.homebudget.app.data.settings.SettingsRepository
import com.homebudget.app.data.settings.SharedSpaceProvider
import com.homebudget.app.domain.finance.MissedItemGroupReason
import com.homebudget.app.domain.finance.MissedItemResult
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.RepeatOption
import com.homebudget.app.domain.validation.TxField
import com.homebudget.app.ui.common.BackDecision
import com.homebudget.app.ui.common.UserMessages
import com.homebudget.app.ui.TestViewModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset

/** Add items lines, the Missed item check and Duplicate confirmation of [EditTransactionViewModel]. Made-up data only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditTransactionLinesTest {
    private val viewModels = TestViewModels()
    @get:Rule val tmp = TemporaryFolder()

    private val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    private val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private lateinit var db: AppDatabase
    private lateinit var repos: TestRepositories
    private lateinit var settings: SettingsRepository
    private lateinit var recurring: RecurringRepository
    private var accountId = 0L
    private var veg = 0L
    private var dairy = 0L
    private var oldGroup = 0L
    private var mainGroup = 0L
    private var incomeCat = 0L

    private val messages = UserMessages()
    private val store = DiscardedEntryStore()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repos = TestRepositories(db, clock)
        settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope) { File(tmp.root, "s.preferences_pb") })
        recurring = RecurringRepository(db, repos.transactions(), clock, repos.writer, SharedSpaceProvider, repos.monthLocks)
        runBlocking {
            accountId = repos.accounts().save(Account(name = "Bank", type = AccountType.CURRENT, openingBalance = 100_000))
            mainGroup = repos.categories().save(Category(name = "Stuff", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699))
            veg = repos.categories().save(Category(name = "Vegetables", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699, parentId = mainGroup))
            dairy = repos.categories().save(Category(name = "Dairy", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699, parentId = mainGroup))
            oldGroup = repos.categories().save(Category(name = "Old", kind = CategoryKind.EXPENSE, iconKey = "home", colorArgb = 0xFF336699, parentId = mainGroup))
            incomeCat = repos.categories().save(Category(name = "Pay", kind = CategoryKind.INCOME, iconKey = "home", colorArgb = 0xFF336699))
        }
    }

    @After
    fun tearDown() {
        viewModels.clear()
        db.close()
        dsScope.cancel()
        Dispatchers.resetMain()
    }

    private fun retireOldGroup() = runBlocking {
        val c = repos.categories().observeCategories().first().first { it.id == oldGroup }
        repos.categories().save(c.copy(active = false))
    }

    private fun handle(id: Long = 0, duplicateOf: Long = 0, restoreToken: Long = 0) = SavedStateHandle(
        mapOf(
            "id" to id, "type" to "EXPENSE", "duplicateOf" to duplicateOf, "recurringId" to 0L, "repeat" to false,
            "restoreToken" to restoreToken,
        ),
    )

    private fun open(handle: SavedStateHandle = handle()): EditTransactionViewModel {
        val vm = viewModels.track(EditTransactionViewModel(
            handle, repos.transactions(), recurring, repos.accounts(), repos.categories(),
            settings, messages, repos.monthLocks, repos.expenseFamily, repos.bills(), store,
            methodRepository = repos.paymentMethods(), purposeRepository = repos.purposes(),
        ))
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val s = vm.state.value
            if (!s.loading && s.allAccounts.isNotEmpty() && s.allCategories.size >= 5) break
            Thread.sleep(10)
        }
        assertTrue(!vm.state.value.loading)
        return vm
    }

    private fun saveAndWait(vm: EditTransactionViewModel) = runBlocking {
        vm.save()
        withTimeout(10_000) { vm.done.first() }
    }

    private fun waitForDone(vm: EditTransactionViewModel, action: () -> Unit) = runBlocking {
        action()
        withTimeout(10_000) { vm.done.first() }
    }

    private fun stored() = runBlocking { repos.transactions().observeAll().first() }.sortedBy { it.id }

    private fun uid(vm: EditTransactionViewModel, index: Int) = vm.state.value.lines[index].uid

    /** A form with a total and lines of (item, amount, group); the first line comes from Add items. */
    private fun withLines(total: String, vararg lines: Triple<String, String, Long?>): EditTransactionViewModel {
        val vm = open()
        vm.setAmount(total)
        vm.addItems()
        lines.forEachIndexed { i, (item, amount, group) ->
            if (i > 0) vm.addLine()
            val uid = uid(vm, i)
            vm.setLineItem(uid, item)
            vm.setLineAmount(uid, amount)
            if (group != null) vm.setLineCategory(uid, group)
        }
        return vm
    }

    private fun saveOriginal(lines: List<ExpenseLine> = emptyList(), amount: Long = 50_000, category: Long? = veg, payee: String = "Shop A"): Long =
        runBlocking {
            repos.transactions().save(
                Transaction(
                    type = TransactionType.EXPENSE, amount = amount, accountId = accountId,
                    categoryId = if (lines.isEmpty()) category else null, payee = payee, lines = lines,
                    occurredAt = LocalDateTime.of(2026, 11, 1, 9, 30),
                ),
            )
        }

    // Add items

    @Test
    fun addItemsKeepsTheOtherFieldsAndMakesTheTypedGroupLineOne() {
        val vm = open()
        vm.setAmount("100+50")
        vm.setPayee("Shop A")
        vm.setNote("Made-up note")
        vm.setDate(LocalDate.of(2026, 11, 3))
        vm.setTime(LocalTime.of(8, 15))
        vm.setCategory(veg)

        vm.addItems()

        val s = vm.state.value
        assertEquals("150", s.amountText)
        assertEquals("Shop A", s.payee)
        assertEquals("Made-up note", s.note)
        assertEquals(accountId, s.accountId)
        assertEquals(LocalDate.of(2026, 11, 3), s.date)
        assertEquals(LocalTime.of(8, 15), s.time)
        assertNull(s.categoryId)
        val line = s.lines.single()
        assertEquals(veg, line.categoryId)
        assertEquals("", line.item)
        assertEquals("", line.amountText)
        assertEquals(line.uid, s.pendingFocusUid)
        assertTrue(s.showLines)
        vm.onLineFocusHandled()
        assertNull(vm.state.value.pendingFocusUid)
    }

    @Test
    fun addItemsDoesNotUseAnInactiveTypedGroupAndIsRefusedWhereLinesAreNotAllowed() {
        retireOldGroup()
        val vm = open()
        vm.setAmount("5")
        vm.setCategory(oldGroup)
        vm.addItems()
        assertNull(vm.state.value.lines.single().categoryId)

        val refund = open()
        refund.setRefund(true)
        refund.addItems()
        assertTrue(refund.state.value.lines.isEmpty())
        val repeating = open()
        repeating.setRepeat(RepeatOption.MONTHLY)
        repeating.addItems()
        assertTrue(repeating.state.value.lines.isEmpty())
    }

    @Test
    fun aNewLineTakesThePreviousLinesGroupAndAtypedItemSuggestsAGroupUntilOneIsPicked() {
        val vm = open()
        vm.setAmount("5")
        vm.addItems()
        vm.setLineCategory(uid(vm, 0), dairy)
        vm.addLine()
        assertEquals(dairy, vm.state.value.lines[1].categoryId)
        assertFalse(vm.state.value.lines[1].groupPicked)

        // Built-in item suggestions (the ones bill review starts from): "tomato" belongs to Vegetables.
        vm.setLineItem(uid(vm, 1), "tomato")
        assertEquals(veg, vm.state.value.lines[1].categoryId)
        // Once the user picks, typing never changes the group again.
        vm.setLineCategory(uid(vm, 1), dairy)
        vm.setLineItem(uid(vm, 1), "tomato soup")
        assertEquals(dairy, vm.state.value.lines[1].categoryId)
    }

    @Test
    fun lineItemIsCappedAndALineSumIsCommittedWhenLeft() {
        val vm = open()
        vm.addItems()
        val uid = uid(vm, 0)
        vm.setLineItem(uid, "x".repeat(200))
        assertEquals(com.homebudget.app.data.repository.TransactionRepository.MAX_LINE_ITEM, vm.state.value.lines[0].item.length)
        vm.setLineAmount(uid, "100+50")
        assertEquals("100+50", vm.state.value.lines[0].amountText)
        vm.commitLineAmount(uid)
        assertEquals("150", vm.state.value.lines[0].amountText)
    }

    @Test
    fun removingTheLastLineGoesBackToOneGroupAndKeepsTheTotal() {
        val vm = withLines("500", Triple("a", "300", veg), Triple("b", "200", dairy))
        vm.removeLine(uid(vm, 0))
        assertEquals(1, vm.state.value.lines.size)
        vm.removeLine(uid(vm, 0))
        val s = vm.state.value
        assertTrue(s.lines.isEmpty())
        assertEquals("500", s.amountText)
        assertEquals(dairy, s.categoryId)
        assertFalse(s.showLines)
    }

    @Test
    fun removingTheLastLineDropsAGroupThatIsNoLongerUsed() {
        val vm = open()
        vm.setAmount("5")
        vm.addItems()
        vm.setLineCategory(uid(vm, 0), oldGroup)
        retireOldGroup()
        val deadline = System.currentTimeMillis() + 10_000
        while (vm.state.value.allCategories.firstOrNull { it.id == oldGroup }?.active != false && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals("Old · Stuff (inactive)", vm.state.value.lineCategoryLabel(vm.state.value.lines[0]))
        vm.removeLine(uid(vm, 0))
        assertNull(vm.state.value.categoryId)
        assertEquals("5", vm.state.value.amountText)
    }

    // Hidden lines

    @Test
    fun linesStayButAreHiddenAndNotSavedWhileRefundRepeatOrAnotherTypeIsOn() {
        // Refund and Repeat can't be switched on while lines exist, so the forms start from a saved state that has both.
        fun withLinesAnd(isRefund: Boolean, repeat: RepeatOption?): EditTransactionViewModel {
            val d = EditFormDraft(
                type = "EXPENSE", amountText = "500", accountId = accountId, date = "2026-11-20", time = "10:00",
                isRefund = isRefund, repeat = repeat?.name, privateSpace = false,
                lines = listOf(DraftLine(uid = "l1", item = "a", amountText = "500", categoryId = veg, groupPicked = true)),
            )
            return open(handle().also { it["editForm"] = d.encode(); it["editFormBaseline"] = d.encode() })
        }
        val vm = withLinesAnd(isRefund = true, repeat = null)
        assertFalse(vm.state.value.showLines)
        assertEquals(1, vm.state.value.lines.size)
        vm.setCategory(dairy)
        saveAndWait(vm)
        val tx = stored().single()
        assertTrue(tx.isRefund)
        assertTrue(tx.lines.isEmpty())
        assertEquals(dairy, tx.categoryId)

        val other = withLinesAnd(isRefund = false, repeat = RepeatOption.MONTHLY)
        assertFalse(other.state.value.showLines)
        assertTrue(other.state.value.linesUnavailableReason)
        other.setRepeat(null)
        assertTrue(other.state.value.showLines)
        other.setType(TransactionType.INCOME)
        assertFalse(other.state.value.showLines)
        assertEquals(1, other.state.value.lines.size)
        other.setType(TransactionType.EXPENSE)
        assertTrue(other.state.value.showLines)
    }

    // Loading and saving

    @Test
    fun editLoadsTheLinesAndSavingKeepsIdsUidsQuantityAndUnit() {
        val id = saveOriginal(
            lines = listOf(
                ExpenseLine(item = "Rice", categoryId = veg, amount = 30_000, quantityMilli = 2_000, unit = "KG"),
                ExpenseLine(item = "Missed item", categoryId = dairy, amount = 20_000, systemAdded = true),
            ),
        )
        val before = stored().single().lines
        val vm = open(handle(id = id))
        val s = vm.state.value
        assertTrue(s.showLines)
        assertNull(s.categoryId)
        // 3c: a saved line whose amount is exactly quantity x rate reopens as the split (2 kg x 150).
        assertEquals(listOf("2×150", "200"), s.lines.map { it.amountText })
        assertEquals(before.map { it.uid }, s.lines.map { it.uid })
        assertEquals(before.map { it.id }, s.lines.map { it.id })
        assertTrue(s.lines[1].systemAdded)

        vm.setLineItem(uid(vm, 0), "Brown rice")
        saveAndWait(vm)

        val after = stored().single().lines
        assertEquals(before.map { it.id }, after.map { it.id })
        assertEquals(before.map { it.uid }, after.map { it.uid })
        assertEquals("Brown rice", after[0].item)
        assertEquals(2_000L, after[0].quantityMilli)
        assertEquals("KG", after[0].unit)
        assertTrue(after[1].systemAdded)
    }

    @Test
    fun savingLinesStoresThemInOrderWithNoGroupOnTheExpense() {
        val vm = withLines("500", Triple(" Beans ", "300", veg), Triple("Milk bag", "200", dairy))
        saveAndWait(vm)
        val tx = stored().single()
        assertNull(tx.categoryId)
        assertEquals(50_000L, tx.amount)
        assertEquals(listOf("Beans", "Milk bag"), tx.lines.map { it.item })
        assertEquals(listOf(30_000L, 20_000L), tx.lines.map { it.amount })
        assertEquals(listOf(veg, dairy), tx.lines.map { it.categoryId })
        assertTrue(tx.lines.none { it.systemAdded })
    }

    @Test
    fun duplicateCopiesTheLinesWithNewUidsAndNoIdsKeepingTheFlag() {
        val id = saveOriginal(
            lines = listOf(
                ExpenseLine(item = "Rice", categoryId = veg, amount = 30_000),
                ExpenseLine(item = "Missed item", categoryId = dairy, amount = 20_000, systemAdded = true),
            ),
        )
        val original = stored().single().lines
        val vm = open(handle(duplicateOf = id))
        val s = vm.state.value
        assertEquals(0L, s.editingId)
        assertEquals(id, s.duplicateOfId)
        assertEquals(listOf("Rice", "Missed item"), s.lines.map { it.item })
        assertTrue(s.lines.all { it.id == 0L })
        assertTrue(s.lines.map { it.uid }.none { it in original.map { l -> l.uid } })
        assertEquals(listOf(false, true), s.lines.map { it.systemAdded })
    }

    // Saved state

    @Test
    fun linesAndAnOpenDialogSurviveRecreation() {
        val h = handle()
        val vm = open(h)
        vm.setAmount("500")
        vm.addItems()
        val uid = uid(vm, 0)
        vm.setLineItem(uid, "Beans")
        vm.setLineAmount(uid, "480")
        vm.setLineCategory(uid, veg)
        vm.save()
        assertEquals(SaveDialog.MISSED_ITEM, vm.state.value.pendingDialog)

        val restored = open(h)
        assertEquals(SaveDialog.MISSED_ITEM, restored.state.value.pendingDialog)
        assertEquals(vm.state.value.lines, restored.state.value.lines)
        assertTrue(restored.state.value.missedItemCheck() is MissedItemResult.Short)

        restored.dismissDialog()
        assertNull(open(h).state.value.pendingDialog)
    }

    @Test
    fun anOlderSavedDraftWithoutLinesStillDecodes() {
        val draft = decodeEditFormDraft("""{"type":"EXPENSE","amountText":"5","date":"2026-11-20","time":"10:00"}""")!!
        assertTrue(draft.lines.isEmpty())
        assertEquals(0L, draft.duplicateOfId)
    }

    @Test
    fun aRestoredEntryIsNotADuplicate() {
        val token = store.keep(EditFormDraft(amountText = "5", duplicateOfId = 9, accountId = accountId, date = "2026-11-20", time = "10:00", privateSpace = false))
        val vm = open(handle(restoreToken = token))
        assertEquals(0L, vm.state.value.duplicateOfId)
    }

    // Line validation

    @Test
    fun saveNamesTheLineWithAProblemAndDoesNotDemandTheExpensesOwnGroup() {
        val vm = withLines("500", Triple("c", "200", null), Triple("b", "", dairy), Triple("a", "300", veg))
        vm.save()
        val s = vm.state.value
        assertEquals("Line 1: pick a group", s.lineErrors[s.lines[0].uid])
        assertEquals("Line 2: enter an amount above ${s.currencySymbol}0.", s.lineErrors[s.lines[1].uid])
        assertNull(s.lineErrors[s.lines[2].uid])
        assertFalse(TxField.CATEGORY in s.errors)
        assertNull(s.pendingDialog)
        assertTrue(stored().isEmpty())

        // Editing a line clears its message.
        vm.setLineAmount(s.lines[1].uid, "100")
        assertNull(vm.state.value.lineErrors[s.lines[1].uid])
    }

    @Test
    fun aLineWithAZeroAmountIsRefused() {
        val vm = withLines("500", Triple("a", "0", veg))
        vm.save()
        assertEquals(1, vm.state.value.lineErrors.size)
        assertTrue(stored().isEmpty())
    }

    @Test
    fun backOnALinesFormUsesTheLineChecks() {
        val valid = withLines("500", Triple("a", "500", veg))
        assertEquals(BackDecision.ASK_DISCARD, valid.onBack())
        val missingGroup = withLines("500", Triple("a", "500", null))
        assertEquals(BackDecision.LEAVE_AND_KEEP, missingGroup.onBack())
    }

    // Missed item

    @Test
    fun shortLinesAskAndCancelChangesNothing() {
        val vm = withLines("500", Triple("a", "480", veg))
        vm.save()
        assertEquals(SaveDialog.MISSED_ITEM, vm.state.value.pendingDialog)
        val check = vm.state.value.missedItemCheck() as MissedItemResult.Short
        assertEquals(2_000L, check.difference)
        assertEquals(veg, check.categoryId)
        val before = vm.state.value.lines

        vm.dismissDialog()

        assertNull(vm.state.value.pendingDialog)
        assertEquals(before, vm.state.value.lines)
        assertTrue(stored().isEmpty())
    }

    @Test
    fun addAppendsAFlaggedLineWithoutSaving() {
        val vm = withLines("500", Triple("a", "480", veg))
        vm.save()
        vm.addMissedItem()
        val s = vm.state.value
        assertNull(s.pendingDialog)
        val added = s.lines.last()
        assertEquals(2, s.lines.size)
        assertEquals("Missed item", added.item)
        assertEquals("20", added.amountText)
        assertEquals(veg, added.categoryId)
        assertTrue(added.systemAdded)
        assertTrue(s.lines.first().let { !it.systemAdded })
        assertTrue(stored().isEmpty())
    }

    @Test
    fun addAndSaveAppendsTheLineAndSaves() {
        val vm = withLines("500", Triple("a", "480", veg))
        vm.save()
        waitForDone(vm) { vm.addMissedItemAndSave() }
        val tx = stored().single()
        assertEquals(50_000L, tx.amount)
        assertEquals(listOf("a", "Missed item"), tx.lines.map { it.item })
        assertEquals(listOf(false, true), tx.lines.map { it.systemAdded })
        assertEquals(50_000L, tx.lines.sumOf { it.amount })
    }

    @Test
    fun theMissedItemGroupReasonFollowsTheLines() {
        fun reason(vararg groups: Long): MissedItemGroupReason {
            val vm = withLines("1000", *groups.mapIndexed { i, g -> Triple("i$i", "10", g) }.toTypedArray())
            return (vm.state.value.missedItemCheck() as MissedItemResult.Short).reason
        }
        assertEquals(MissedItemGroupReason.MOST_LINES, reason(veg, veg, dairy))
        assertEquals(MissedItemGroupReason.TIED_FIRST_LINE_FIRST, reason(veg, dairy, veg, dairy))
        assertEquals(MissedItemGroupReason.FIRST_LINE, reason(veg, dairy))
        assertEquals("(the group with the most lines)", missedReasonText(MissedItemGroupReason.MOST_LINES))
        assertEquals("(tied for most lines; its first line comes first)", missedReasonText(MissedItemGroupReason.TIED_FIRST_LINE_FIRST))
        assertEquals("(the first line's group)", missedReasonText(MissedItemGroupReason.FIRST_LINE))
    }

    @Test
    fun linesOverTheTotalAskAndCancelKeepsTheForm() {
        val vm = withLines("500", Triple("a", "300", veg), Triple("b", "235", dairy))
        vm.save()
        assertEquals(SaveDialog.MISSED_ITEM, vm.state.value.pendingDialog)
        assertEquals(3_500L, (vm.state.value.missedItemCheck() as MissedItemResult.Over).difference)
        assertEquals(53_500L, vm.state.value.linesSum)

        vm.dismissDialog()
        assertEquals("500", vm.state.value.amountText)
        assertTrue(stored().isEmpty())
    }

    @Test
    fun useTheLinesTotalSetsTheTotalAndSaves() {
        val vm = withLines("500", Triple("a", "300", veg), Triple("b", "235", dairy))
        vm.save()
        waitForDone(vm) { vm.useLinesTotal() }
        val tx = stored().single()
        assertEquals(53_500L, tx.amount)
        assertEquals(2, tx.lines.size)
    }

    @Test
    fun linesOverTheLargestAmountShowTheAmountErrorInsteadOfTheDialog() {
        val vm = withLines("1", Triple("a", "999999999999", veg), Triple("b", "1000", dairy))
        vm.save()
        val s = vm.state.value
        assertNull(s.pendingDialog)
        assertEquals("Amount is too large", s.errors[TxField.AMOUNT])
        assertTrue(stored().isEmpty())
    }

    @Test
    fun matchingLinesSaveWithoutAsking() {
        val vm = withLines("500", Triple("a", "500", veg))
        saveAndWait(vm)
        assertEquals(1, stored().size)
    }

    // Duplicate confirmation

    @Test
    fun anUnchangedDuplicateAsksAndDuplicateSaves() {
        val id = saveOriginal()
        val vm = open(handle(duplicateOf = id))
        vm.save()
        assertEquals(SaveDialog.DUPLICATE, vm.state.value.pendingDialog)
        assertEquals(1, stored().size)

        waitForDone(vm) { vm.confirmDuplicate() }
        assertEquals(2, stored().size)
        assertNull(vm.state.value.pendingDialog)
    }

    @Test
    fun cancelOnTheDuplicateQuestionKeepsTheForm() {
        val id = saveOriginal()
        val vm = open(handle(duplicateOf = id))
        vm.save()
        vm.dismissDialog()
        assertNull(vm.state.value.pendingDialog)
        assertEquals("500", vm.state.value.amountText)
        assertEquals("Shop A", vm.state.value.payee)
        assertEquals(1, stored().size)
    }

    @Test
    fun theDuplicateQuestionSurvivesRecreation() {
        val id = saveOriginal()
        val h = handle(duplicateOf = id)
        val vm = open(h)
        vm.save()
        val restored = open(h)
        assertEquals(SaveDialog.DUPLICATE, restored.state.value.pendingDialog)
        assertEquals(id, restored.state.value.duplicateOfId)
    }

    @Test
    fun aChangedDuplicateSavesWithoutAsking() {
        val id = saveOriginal()
        val vm = open(handle(duplicateOf = id))
        vm.setAmount("501")
        saveAndWait(vm)
        assertEquals(2, stored().size)
    }

    @Test
    fun changingDateOrTimeOnlyStillAsks() {
        val id = saveOriginal()
        val vm = open(handle(duplicateOf = id))
        vm.setDate(LocalDate.of(2026, 10, 1))
        vm.setTime(LocalTime.of(1, 2))
        vm.save()
        assertEquals(SaveDialog.DUPLICATE, vm.state.value.pendingDialog)
    }

    @Test
    fun changedAndChangedBackStillMatches() {
        val id = saveOriginal()
        val vm = open(handle(duplicateOf = id))
        vm.setPayee("Shop B")
        vm.setPayee("Shop A")
        vm.save()
        assertEquals(SaveDialog.DUPLICATE, vm.state.value.pendingDialog)
    }

    @Test
    fun aDuplicateWithAChangedLineOrGroupSavesDirectly() {
        val id = saveOriginal(
            lines = listOf(
                ExpenseLine(item = "Rice", categoryId = veg, amount = 30_000),
                ExpenseLine(item = "Oil", categoryId = dairy, amount = 20_000),
            ),
        )
        val same = open(handle(duplicateOf = id))
        same.save()
        assertEquals(SaveDialog.DUPLICATE, same.state.value.pendingDialog)

        val changed = open(handle(duplicateOf = id))
        changed.setLineCategory(changed.state.value.lines[1].uid, veg)
        saveAndWait(changed)
        assertEquals(2, stored().size)
    }

    @Test
    fun newEntriesAndEditsNeverAsk() {
        val fresh = open()
        fresh.setAmount("5")
        fresh.setCategory(veg)
        saveAndWait(fresh)

        val id = stored().single().id
        val edit = open(handle(id = id))
        edit.setPayee("Shop A")
        saveAndWait(edit)
        assertEquals(1, stored().size)
    }

    @Test
    fun turningRepeatOnCountsAsAChange() {
        val id = saveOriginal()
        val vm = open(handle(duplicateOf = id))
        vm.setRepeat(RepeatOption.MONTHLY)
        saveAndWait(vm)
        assertNull(vm.state.value.pendingDialog)
        assertEquals(1, stored().size)
        assertTrue(runBlocking { recurring.hasLiveRules() })
    }

    // A group that is no longer used

    private val retiredOnLine2 = "Line 2: this group is no longer used, pick another"

    private fun twoLinesOneInOldGroup() = saveOriginal(
        lines = listOf(
            ExpenseLine(item = "Rice", categoryId = veg, amount = 30_000),
            ExpenseLine(item = "Soap", categoryId = oldGroup, amount = 20_000),
        ),
    )

    @Test
    fun aDuplicateWithALineInARetiredGroupIsFlaggedOnThatLine() {
        val id = twoLinesOneInOldGroup()
        retireOldGroup()
        val vm = open(handle(duplicateOf = id))
        vm.save()
        assertEquals(retiredOnLine2, vm.state.value.lineErrors[uid(vm, 1)])
        assertNull(vm.state.value.generalError)
        assertNull(vm.state.value.pendingDialog)
        assertEquals(1, stored().size)
    }

    @Test
    fun anExistingExpenseMayKeepItsOwnRetiredLineGroup() {
        val id = twoLinesOneInOldGroup()
        retireOldGroup()
        val vm = open(handle(id = id))
        vm.setPayee("Shop B")
        saveAndWait(vm)
        assertEquals("Shop B", stored().single().payee)
    }

    @Test
    fun quantityTimesRateTypedOnAnExistingExpenseKeepsItsGroup() {
        val id = saveOriginal(amount = 10_000, category = veg)
        val vm = open(handle(id = id))
        vm.setAmount("2*50")
        vm.commitAmount()
        assertEquals(veg, vm.state.value.lines.single().categoryId)
        assertTrue(vm.state.value.lineErrors.isEmpty())
        saveAndWait(vm)
        assertEquals(veg, stored().single().lines.single().categoryId)
    }

    @Test
    fun quantityTimesRateInARetiredGroupKeepsTheGroupAndFlagsTheLine() {
        retireOldGroup()
        val vm = open()
        vm.setCategory(oldGroup)
        vm.setAmount("2*50")
        vm.commitAmount()
        val line = vm.state.value.lines.single()
        assertEquals(oldGroup, line.categoryId)
        val message = "Line 1: this group is no longer used, pick another"
        assertEquals(message, vm.state.value.lineErrors[line.uid])
        vm.save()
        assertEquals(message, vm.state.value.lineErrors[line.uid])
        assertTrue(stored().isEmpty())
    }
}
