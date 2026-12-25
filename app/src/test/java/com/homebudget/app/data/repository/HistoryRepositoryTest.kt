package com.homebudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.data.db.AccountEntity
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.FamilyPersonEntity
import com.homebudget.app.data.db.RecurringRuleEntity
import com.homebudget.app.data.db.RecurringRuleVersionEntity
import com.homebudget.app.data.db.EntityVersionEntity
import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.data.db.MemberEntity
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.AppMode
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.Space
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.domain.family.FamilyRole
import com.homebudget.app.domain.history.AdminHistoryRow
import com.homebudget.app.domain.history.HistoryChange
import com.homebudget.app.domain.history.HistoryFilter
import com.homebudget.app.domain.history.HistoryKind
import com.homebudget.app.domain.history.HistoryList
import com.homebudget.app.domain.history.HistoryMarker
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.Frequency
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.domain.recurring.AmountMode
import com.homebudget.app.ui.common.DateFormats
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class HistoryRepositoryTest {
    private lateinit var db: AppDatabase
    private val space = TestSpaceProvider()
    private lateinit var repository: RoomHistoryRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(SeedDefaultsCallback())
            .allowMainThreadQueries()
            .build()
        repository = RoomHistoryRepository(db, space)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun editsAreOrderedNewestFirstWithFieldDiffsAndNoInternalFields() = runTest {
        insert("tx-1", 1, 1_000, """{"uid":"tx-1","accountUid":"acc-1","isPrivate":false,"payee":"Fake Cafe","amount":500,"occurredAt":$OCCURRED_1}""", kind = "ADD")
        insert("tx-1", 2, 2_000, """{"uid":"tx-1","accountUid":"acc-2","isPrivate":false,"payee":"Fake Cafe","amount":750,"occurredAt":$OCCURRED_1}""")
        insert("tx-1", 3, 3_000, """{"uid":"tx-1","accountUid":"acc-2","isPrivate":false,"payee":"Fake Deli","amount":750,"occurredAt":$OCCURRED_2}""")

        val entry = repository.observeEntity("transaction", "tx-1").first()!!

        assertEquals(listOf(3, 2, 1), entry.versions.map { it.version })
        assertEquals("Fake Deli", entry.label)

        val latest = entry.versions[0].changes
        assertEquals(listOf("Occurred at", "Payee"), latest.map { it.field })
        assertEquals("Fake Cafe", latest.single { it.field == "Payee" }.before)
        assertEquals("Fake Deli", latest.single { it.field == "Payee" }.after)
        assertEquals(floating(OCCURRED_1), latest.single { it.field == "Occurred at" }.before)
        assertEquals(floating(OCCURRED_2), latest.single { it.field == "Occurred at" }.after)

        val middle = entry.versions[1].changes
        assertEquals(listOf("Amount"), middle.map { it.field }) // accountUid change is internal and hidden
        assertEquals("₹5.00", middle.single().before)
        assertEquals("₹7.50", middle.single().after)

        val first = entry.versions[2].changes
        assertTrue(first.all { it.before == "—" })
        assertTrue(first.none { it.field in setOf("Uid", "Account uid", "Is private") })
        assertTrue(first.any { it.field == "Amount" && it.after == "₹5.00" })
    }

    @Test
    fun unknownEntityEmitsNullAndMergedRequestRowsAreHidden() = runTest {
        assertNull(repository.observeEntity("transaction", "missing").first())

        insert("tx-merge", 1, 1_000, """{"uid":"tx-merge","payee":"Fake"}""")
        insert("tx-merge", 1, 2_000, """{"uid":"tx-merge","payee":"Merged"}""", kind = "MERGED_REQUEST")

        val entry = repository.observeEntity("transaction", "tx-merge").first()!!
        assertEquals(1, entry.versions.size)
        assertEquals(1, repository.observeAll().first().size)
    }

    @Test
    fun deleteAndRestoreMarkersAreReported() = runTest {
        insert("tx-2", 1, 1_000, """{"uid":"tx-2","payee":"Fake"}""", kind = "ADD")
        insert("tx-2", 2, 2_000, """{"uid":"tx-2","payee":"Fake"}""", kind = "DELETE", deleted = true)
        insert("tx-2", 3, 3_000, """{"uid":"tx-2","payee":"Fake"}""", kind = "RESTORE")
        insert("tx-2", 4, 4_000, """{"uid":"tx-2","payee":"Fake"}""", kind = "UNDO")

        val markers = repository.observeEntity("transaction", "tx-2").first()!!.versions.associate { it.version to it.marker }

        assertEquals(HistoryMarker.NORMAL, markers[1])
        assertEquals(HistoryMarker.DELETED, markers[2])
        assertEquals(HistoryMarker.RESTORED, markers[3])
        assertEquals(HistoryMarker.RESTORED, markers[4])
        assertEquals(
            listOf(HistoryMarker.RESTORED, HistoryMarker.RESTORED, HistoryMarker.DELETED, HistoryMarker.NORMAL),
            repository.observeAll().first().map { it.marker },
        )
    }

    @Test
    fun entryLabelPrefersNameThenMerchantThenPayeeAndFallsBackToTypeAndUid() = runTest {
        insert("lbl-1", 1, 1, """{"uid":"lbl-1","payee":"Fake Payee","merchant":"Fake Merchant","name":"Fake Name"}""")
        insert("lbl-2", 1, 1, """{"uid":"lbl-2","payee":"Fake Payee","merchant":"Fake Merchant"}""")
        insert("lbl-3", 1, 1, """{"uid":"lbl-3","payee":"Fake Payee"}""")
        insert("lbl-4-long-uid", 1, 1, """{"uid":"lbl-4-long-uid","amount":5}""", type = "recurring_rule")

        assertEquals("Fake Name", repository.observeEntity("transaction", "lbl-1").first()!!.label)
        assertEquals("Fake Merchant", repository.observeEntity("transaction", "lbl-2").first()!!.label)
        assertEquals("Fake Payee", repository.observeEntity("transaction", "lbl-3").first()!!.label)
        assertEquals("recurring rule lbl-4-lo", repository.observeEntity("recurring_rule", "lbl-4-long-uid").first()!!.label)
    }

    @Test
    fun sharedSpaceHidesVersionsRecordedWhilePrivateAndPrivateSpaceShowsThem() = runTest {
        // Shared era (v1, v2), then made private: shared tombstone v3 and private copy v1, then a private edit v2.
        insert("tx-3", 1, 1_000, """{"uid":"tx-3","payee":"Fake Cafe","amount":500}""", kind = "ADD")
        insert("tx-3", 2, 2_000, """{"uid":"tx-3","payee":"Fake Cafe","amount":600}""")
        insert("tx-3", 3, 3_000, """{"uid":"tx-3","tombstone":true}""", kind = "MAKE_PRIVATE", deleted = true)
        insert("tx-3", 1, 3_000, """{"uid":"tx-3","payee":"Fake Cafe","amount":600}""", kind = "MAKE_PRIVATE", isPrivate = true)
        insert("tx-3", 2, 4_000, """{"uid":"tx-3","payee":"Secret Clinic","amount":99900}""", isPrivate = true)

        space.value.value = Space.SHARED
        val shared = repository.observeEntity("transaction", "tx-3").first()!!
        assertEquals(listOf(3, 2, 1), shared.versions.map { it.version })
        val sharedText = shared.versions.flatMap { it.changes }.joinToString { "${it.before}|${it.after}" }
        assertTrue("shared History lists shared rows only", !sharedText.contains("Secret Clinic"))
        assertTrue("shared History lists shared rows only", !sharedText.contains("99900"))
        assertTrue("shared History lists shared rows only", !sharedText.contains("₹999.00"))
        assertEquals(HistoryMarker.DELETED, shared.versions.first().marker)

        space.value.value = Space.PRIVATE
        val privateView = repository.observeEntity("transaction", "tx-3").first()!!
        assertEquals(listOf(2, 1), privateView.versions.map { it.version })
        assertEquals("Secret Clinic", privateView.label)
        val edit = privateView.versions.first().changes
        assertEquals(listOf("Amount", "Payee"), edit.map { it.field })
        assertEquals("₹999.00", edit.single { it.field == "Amount" }.after)
    }

    @Test
    fun entryThatOnlyExistsPrivatelyHasNoSharedHistory() = runTest {
        insert("tx-only-private", 1, 1_000, """{"uid":"tx-only-private","payee":"Secret"}""", isPrivate = true)

        space.value.value = Space.SHARED
        assertNull(repository.observeEntity("transaction", "tx-only-private").first())
        space.value.value = Space.PRIVATE
        assertEquals(1, repository.observeEntity("transaction", "tx-only-private").first()!!.versions.size)
    }

    @Test
    fun switchingTheSpaceFlowReEmitsTheNewSpacesVersions() = runTest {
        insert("tx-4", 1, 1_000, """{"uid":"tx-4","payee":"Fake Shared"}""")
        insert("tx-4", 1, 2_000, """{"uid":"tx-4","payee":"Fake Private"}""", isPrivate = true)
        insert("tx-4", 2, 3_000, """{"uid":"tx-4","payee":"Fake Private 2"}""", isPrivate = true)
        space.value.value = Space.SHARED

        var switched = false
        val emissions = repository.observeEntity("transaction", "tx-4")
            .onEach {
                if (!switched) {
                    switched = true
                    space.value.value = Space.PRIVATE
                }
            }
            .take(3)
            .toList()

        assertEquals(1, emissions[0]!!.versions.size)
        assertEquals("Fake Shared", emissions[0]!!.label)
        // Nothing of the earlier space while the new one loads.
        assertTrue(emissions[1]!!.loading)
        assertTrue(emissions[1]!!.versions.isEmpty())
        assertEquals("", emissions[1]!!.label)
        assertFalse(emissions[2]!!.loading)
        assertEquals(2, emissions[2]!!.versions.size)
        assertEquals("Fake Private 2", emissions[2]!!.label)
    }

    @Test
    fun anEntryWithNoHistoryInTheNewSpaceEndsInNullAfterLoading() = runTest {
        insert("tx-5", 1, 1_000, """{"uid":"tx-5","payee":"Fake Shared"}""")
        space.value.value = Space.SHARED

        var switched = false
        val emissions = repository.observeEntity("transaction", "tx-5")
            .onEach {
                if (!switched) {
                    switched = true
                    space.value.value = Space.PRIVATE
                }
            }
            .take(3)
            .toList()

        assertEquals(1, emissions[0]!!.versions.size)
        assertTrue(emissions[1]!!.loading)
        assertTrue(emissions[1]!!.versions.isEmpty())
        assertNull(emissions[2])
    }

    @Test
    fun theMemberListFollowsTheSpaceAndIsEmptyWhileTheNewOneLoads() = runTest {
        insert("tx-a", 1, 1_000, """{"uid":"tx-a"}""", author = "Alice")
        insert("tx-b", 1, 2_000, """{"uid":"tx-b"}""", author = "Bob", isPrivate = true)

        var switched = false
        val emissions = repository.observeMembers()
            .onEach {
                if (!switched) {
                    switched = true
                    space.value.value = Space.PRIVATE
                }
            }
            .take(3)
            .toList()

        assertEquals(listOf(listOf("Alice"), emptyList(), listOf("Bob")), emissions.map { list -> list.map { it.name } })
    }

    @Test
    fun privateModeListsOnlyPrivateRowsAndTheSharedViewOnlySharedOnes() = runTest {
        insert("tx-5", 1, 1_000, """{"uid":"tx-5","payee":"Fake Shared"}""")
        insert("tx-5", 1, 2_000, """{"uid":"tx-5","payee":"Secret"}""", isPrivate = true)
        insert("acc-5", 1, 3_000, """{"uid":"acc-5","name":"Secret Account"}""", type = "account", isPrivate = true)

        space.value.value = Space.SHARED
        val shared = list()
        assertEquals(listOf("Fake Shared"), shared.rows.map { it.entryLabel })
        assertFalse(shared.privateSpace)

        space.value.value = Space.PRIVATE
        val hidden = list()
        assertEquals(listOf("Secret Account", "Secret"), hidden.rows.map { it.entryLabel })
        assertTrue(hidden.privateSpace)
    }

    @Test
    fun theFirstEmissionIsAnEmptyLoadingListOfTheCurrentSpace() = runTest {
        insert("tx-first", 1, 1_000, """{"uid":"tx-first","payee":"Fake"}""")
        space.value.value = Space.PRIVATE

        val first = repository.observeList(HistoryFilter(), MutableStateFlow(1)).first()

        assertEquals(HistoryList(loading = true, privateSpace = true), first)
    }

    @Test
    fun aRareKindIsFoundBehindManyNewerEntries() = runTest {
        for (n in 1..3) insert("in-$n", 1, n * 1_000L, """{"uid":"in-$n","type":"INCOME"}""")
        for (n in 1..120) insert("ex-$n", 1, 10_000 + n * 1_000L, """{"uid":"ex-$n","type":"EXPENSE"}""")

        val income = repository.observeList(HistoryFilter(kind = HistoryKind.INCOME), MutableStateFlow(1))
            .first { !it.loading }

        assertEquals(listOf("in-3", "in-2", "in-1"), income.rows.map { it.entityUid })
        assertFalse(income.hasMore)
        val expenses = list(HistoryFilter(kind = HistoryKind.EXPENSE))
        assertEquals(120, expenses.rows.map { it.id }.toSet().size)
        assertTrue(expenses.rows.all { it.kind == HistoryKind.EXPENSE })
    }

    @Test
    fun eachVersionIsShownUnderItsOwnKind() = runTest {
        insert("tx-kind", 1, 1_000, """{"uid":"tx-kind","type":"EXPENSE"}""")
        insert("tx-kind", 2, 2_000, """{"uid":"tx-kind","type":"INCOME"}""")

        assertEquals(listOf(HistoryKind.INCOME, HistoryKind.EXPENSE), list().rows.map { it.kind })
        assertEquals(listOf(1), list(HistoryFilter(kind = HistoryKind.EXPENSE)).rows.map { it.version })
    }

    @Test
    fun aMovedEntryKeepsItsKind() = runTest {
        insert("tx-gone", 1, 1_000, """{"uid":"tx-gone","type":"TRANSFER"}""")
        insert("tx-gone", 2, 2_000, """{"uid":"tx-gone","tombstone":true}""", kind = "MAKE_PRIVATE", deleted = true)

        val rows = list(HistoryFilter(kind = HistoryKind.TRANSFER)).rows

        assertEquals(listOf(2, 1), rows.map { it.version })
    }

    @Test
    fun theMemberFilterIsByIdSoTwoMembersWithOneNameStayApart() = runTest {
        insert("tx-6", 1, 1_000, """{"uid":"tx-6"}""", authorId = "one")
        insert("tx-7", 1, 2_000, """{"uid":"tx-7"}""", authorId = "two")

        assertEquals(listOf("tx-6"), list(HistoryFilter(memberId = "one")).rows.map { it.entityUid })
        assertEquals(listOf("tx-7"), list(HistoryFilter(memberId = "two")).rows.map { it.entityUid })
        assertTrue(list(HistoryFilter(memberId = "nobody")).rows.isEmpty())
    }

    @Test
    fun theCurrentUserIsNamedYouInRowsAndComesFirstAmongTheMembers() = runTest {
        insert("tx-me", 1, 1_000, """{"uid":"tx-me","amount":500}""", authorId = "me", author = "Stored Name")
        insert("tx-other", 1, 2_000, """{"uid":"tx-other"}""", author = "Alice")
        insert("tx-secret", 1, 3_000, """{"uid":"tx-secret"}""", authorId = "me", author = "Stored Name", isPrivate = true)
        db.memberDao().insert(member("member-Bob", "Bob", active = true))
        db.memberDao().insert(member("member-Old", "Old Member", active = false))

        val rows = list().rows
        assertEquals(listOf("Alice", "You"), rows.map { it.member })
        assertEquals("₹5.00", rows.last().amount)
        assertNull(rows.first().amount)

        assertEquals(listOf("You", "Alice", "Bob"), repository.observeMembers().first().map { it.name })
        space.value.value = Space.PRIVATE
        assertEquals(listOf("You"), repository.observeMembers().first().map { it.name })
    }

    @Test
    fun vouchersRewardProgramsStockAndShoppingItemsHaveTheirOwnFilter() = runTest {
        val kinds = mapOf(
            "voucher" to HistoryKind.VOUCHER, "reward_program" to HistoryKind.REWARD_PROGRAM,
            "stock_item" to HistoryKind.STOCK_ITEM, "shopping_item" to HistoryKind.SHOPPING_ITEM,
        )
        kinds.keys.forEachIndexed { index, type ->
            val snapshot = """{"uid":"$type-1","name":"Fake $type"}"""
            insert("$type-1", 1, 1_000L + index, snapshot, type = type)
            insert("$type-1", 2, 2_000L + index, snapshot, kind = "DELETE", deleted = true, type = type)
        }

        kinds.forEach { (type, kind) ->
            val rows = list(HistoryFilter(kind = kind)).rows
            assertEquals(type, listOf(2, 1), rows.map { it.version })
            assertTrue(type, rows.all { it.kind == kind && it.entryLabel == "Fake $type" })
            assertEquals(type, HistoryMarker.DELETED, rows.first().marker)
            assertTrue(type, rows.first().changes.isEmpty())
        }
    }

    @Test
    fun anUnknownTypeShowsUnderAllOnly() = runTest {
        insert("new-1", 1, 1_000, """{"uid":"new-1","name":"Fake Thing"}""", type = "something_new")

        assertEquals(HistoryKind.OTHER, list().rows.single().kind)
        HistoryKind.entries.filter { it != HistoryKind.OTHER }.forEach { kind ->
            assertTrue(kind.name, list(HistoryFilter(kind = kind)).rows.isEmpty())
        }
    }

    @Test
    fun theDateRangeIncludesBothWholeDays() = runTest {
        val day = LocalDate.of(2026, 11, 18)
        val start = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val nextStart = day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        listOf("before" to start - 1, "first" to start, "last" to nextStart - 1, "after" to nextStart)
            .forEach { (uid, time) -> insert(uid, 1, time, """{"uid":"$uid"}""") }

        val rows = list(HistoryFilter(from = day, to = day)).rows

        assertEquals(listOf("last", "first"), rows.map { it.entityUid })
    }

    @Test
    fun householdHistoryRowsDiffAgainstThePreviousVersionEvenWhenFiltered() = runTest {
        insert("tx-8", 1, 1_000, """{"uid":"tx-8","amount":100,"payee":"Fake"}""", author = "Alice")
        insert("tx-8", 2, 2_000, """{"uid":"tx-8","amount":250,"payee":"Fake"}""", author = "Bob")

        val row = repository.observeAll(member = "member-Bob").first().single()

        assertEquals(2, row.version)
        assertEquals("Bob", row.member)
        assertEquals("transaction", row.entityType)
        val change = row.changes.single()
        assertEquals("Amount", change.field)
        assertEquals("₹1.00", change.before)
        assertEquals("₹2.50", change.after)
        assertEquals(HistoryMarker.NORMAL, row.marker)
        assertEquals("APPROVED", row.status)
    }

    @Test
    fun transactionDiffShowsFormattedMoneyReadableDatesSentenceCaseEnumsAndYesNo() = runTest {
        insert("tx-fmt", 1, 1_000, transactionJson(amount = 120_000, occurredAt = OCCURRED_1, type = "EXPENSE", isRefund = false))
        insert("tx-fmt", 2, 2_000, transactionJson(amount = 150_050, occurredAt = OCCURRED_2, type = "INCOME", isRefund = true))

        val versions = repository.observeEntity("transaction", "tx-fmt").first()!!.versions
        val edit = versions[0].changes.byField()

        assertEquals(listOf("Amount", "Occurred at", "Refund", "Type"), versions[0].changes.map { it.field })
        assertEquals("₹1,200.00" to "₹1,500.50", edit.getValue("Amount"))
        assertEquals(floating(OCCURRED_1) to floating(OCCURRED_2), edit.getValue("Occurred at"))
        assertEquals("No" to "Yes", edit.getValue("Refund"))
        assertEquals("Expense" to "Income", edit.getValue("Type"))

        val created = versions[1].changes
        assertTrue(created.any { it.field == "Amount" && it.after == "₹1,200.00" })
        val allText = versions.flatMap { it.changes }.joinToString { "${it.field}|${it.before}|${it.after}" }
        assertFalse("raw minor units shown", allText.contains("120000"))
        assertFalse("raw epoch seconds shown", allText.contains(OCCURRED_1.toString()))
        assertFalse(
            "internal fields shown",
            listOf("Uid", "Account uid", "Is private", "Created at", "Updated at", "Id|").any(allText::contains),
        )
    }

    @Test
    fun moneyUsesTheSelectedCurrency() = runTest {
        val usd = RoomHistoryRepository(db, space, FixedCurrency("USD"))
        insert("tx-usd", 1, 1_000, """{"uid":"tx-usd","amount":1234}""")
        insert("tx-usd", 2, 2_000, """{"uid":"tx-usd","amount":5678}""")

        val change = usd.observeEntity("transaction", "tx-usd").first()!!.versions.first().changes.single()

        val expected = MoneyFormatter("USD")
        assertEquals(expected.format(1234) to expected.format(5678), change.before to change.after)
        assertFalse(change.after.contains("₹"))
        assertEquals(expected.format(5678), usd.observeAll().first().first().changes.single().after)
    }

    @Test
    fun categoryDiffHidesColourIconAndSortOrder() = runTest {
        insert("cat-1", 1, 1_000, categoryJson(kind = "INCOME", color = 4_283_215_696, icon = "food", sortOrder = 1, active = true), type = "category")
        insert("cat-1", 2, 2_000, categoryJson(kind = "EXPENSE", color = 4_294_198_070, icon = "shopping", sortOrder = 7, active = false), type = "category")

        val changes = repository.observeEntity("category", "cat-1").first()!!.versions.first().changes
        assertEquals(listOf("Active", "Kind"), changes.map { it.field })
        assertEquals("Yes" to "No", changes.byField().getValue("Active"))
        assertEquals("Income" to "Expense", changes.byField().getValue("Kind"))
        val text = changes.joinToString { "${it.field}|${it.before}|${it.after}" }
        assertFalse(listOf("4283215696", "4294198070", "food", "shopping", "Color", "Icon", "Sort").any(text::contains))

        // A colour/icon/order-only edit has nothing to show.
        insert("cat-2", 1, 1_000, categoryJson(kind = "EXPENSE", color = 1, icon = "food", sortOrder = 1, active = true), type = "category")
        insert("cat-2", 2, 2_000, categoryJson(kind = "EXPENSE", color = 2, icon = "bus", sortOrder = 2, active = true), type = "category")
        assertTrue(repository.observeEntity("category", "cat-2").first()!!.versions.first().changes.isEmpty())
    }

    @Test
    fun accountRecurringBudgetMonthLockAndBillFieldsUseAppLabels() = runTest {
        insert("acc-f", 1, 1_000, """{"uid":"acc-f","name":"Fake Card","type":"SAVINGS","openingBalance":0,"includeInTotal":true,"sortOrder":0}""", type = "account")
        insert("acc-f", 2, 2_000, """{"uid":"acc-f","name":"Fake Card","type":"CREDIT_CARD","openingBalance":-50000,"includeInTotal":false,"sortOrder":3}""", type = "account")
        val account = repository.observeEntity("account", "acc-f").first()!!.versions.first().changes.byField()
        assertEquals(setOf("Include in total balance", "Opening balance", "Type"), account.keys)
        assertEquals("Savings account" to "Credit card", account.getValue("Type"))
        assertEquals("₹0.00" to "−₹500.00", account.getValue("Opening balance"))
        assertEquals("Yes" to "No", account.getValue("Include in total balance"))

        insert("rr-f", 1, 1_000, """{"uid":"rr-f","amount":99900,"frequency":"MONTHLY","interval":1,"startAt":$OCCURRED_1,"postedCount":2}""", type = "recurring_rule")
        insert("rr-f", 2, 2_000, """{"uid":"rr-f","amount":99900,"frequency":"MONTHLY","interval":3,"startAt":$OCCURRED_2,"postedCount":5}""", type = "recurring_rule")
        val rule = repository.observeEntity("recurring_rule", "rr-f").first()!!.versions.first().changes.byField()
        assertEquals(setOf("Repeats", "Start at"), rule.keys) // interval folds into Repeats; postedCount is internal
        assertEquals("Every month" to "Every 3 months", rule.getValue("Repeats"))
        assertEquals(floating(OCCURRED_1) to floating(OCCURRED_2), rule.getValue("Start at"))

        insert("bud-f", 1, 1_000, """{"uid":"bud-f","month":202611,"limitAmount":500000}""", type = "budget")
        insert("bud-f", 2, 2_000, """{"uid":"bud-f","month":202612,"limitAmount":750000}""", type = "budget")
        val budget = repository.observeEntity("budget", "bud-f").first()!!.versions.first().changes.byField()
        assertEquals("₹5,000.00" to "₹7,500.00", budget.getValue("Limit"))
        assertEquals("November 2026" to "December 2026", budget.getValue("Month"))

        val closed1 = 1_795_000_000_000L
        val closed2 = 1_795_100_000_000L
        insert("202611", 1, 1_000, """{"month":202611,"closedAt":$closed1,"closedBy":"Alice"}""", type = "month_lock")
        insert("202611", 2, 2_000, """{"month":202611,"closedAt":$closed2,"closedBy":"Alice"}""", type = "month_lock")
        val lock = repository.observeEntity("month_lock", "202611").first()!!
        assertEquals("November 2026", lock.label)
        assertEquals(instant(closed1) to instant(closed2), lock.versions.first().changes.byField().getValue("Closed at"))

        insert("bill-f", 1, 1_000, """{"uid":"bill-f","merchant":"Fake Mart","status":"DRAFT","total":null,"billDate":$OCCURRED_1}""", type = "bill")
        insert("bill-f", 2, 2_000, """{"uid":"bill-f","merchant":"Fake Mart","status":"POSTED","total":25050,"billDate":$OCCURRED_1}""", type = "bill")
        val bill = repository.observeEntity("bill", "bill-f").first()!!.versions.first().changes.byField()
        assertEquals(setOf("Status", "Total"), bill.keys)
        assertEquals("Draft" to "Added to expenses", bill.getValue("Status"))
        assertEquals("—" to "₹250.50", bill.getValue("Total"))
    }

    @Test
    fun aBillsScannedTextIsNeverShownAndAnUnchangedScanIsNotAChange() = runTest {
        insert("bill-t", 1, 1_000, """{"uid":"bill-t","merchant":"Fake Mart","status":"DRAFT","ocrText":"fake line one"}""", type = "bill")
        insert("bill-t", 2, 2_000, """{"uid":"bill-t","merchant":"Fake Mart","status":"POSTED","ocrText":"fake line one"}""", type = "bill")
        insert("bill-t", 3, 3_000, """{"uid":"bill-t","merchant":"Fake Mart","status":"POSTED","ocrText":"fake line two"}""", type = "bill")

        val versions = repository.observeEntity("bill", "bill-t").first()!!.versions
        assertEquals(listOf("Status"), versions[1].changes.map { it.field })
        assertTrue("a read-again of the text alone shows nothing", versions[0].changes.isEmpty())
        val text = versions.flatMap { it.changes }.joinToString { "${it.field}|${it.before}|${it.after}" }
        assertFalse(text.contains("fake line"))
        assertFalse(text.contains("Ocr text"))
    }

    @Test
    fun anEditThatChangedNothingWritesNoVersionSoOnlyTheFirstVersionIsACreate() = runTest {
        val identity = object : IdentityProvider {
            override suspend fun current() = WriteIdentity("me", "You", FamilyRole.ADMIN, AppMode.PERSONAL)
        }
        val clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneId.of("UTC"))
        val writer = VersionedWriter(db, clock, identity, space, SnapshotJsonCodec(db))
        val account = AccountEntity(
            name = "Fake Wallet", type = AccountType.CASH, openingBalance = 0, includeInTotal = true, archived = false,
            sortOrder = 70, createdAt = clock.millis(), updatedAt = clock.millis(), uid = "acc-once",
        )
        val stored = account.copy(id = db.accountDao().insert(account))
        writer.apply(writer.change("account", stored.uid, false, "ADD", stored) {})
        val touched = stored.copy(updatedAt = clock.millis() + 1_000)
        writer.apply(writer.change("account", stored.uid, false, "EDIT", touched) { db.accountDao().update(touched) })

        val versions = repository.observeEntity("account", stored.uid).first()!!.versions
        assertEquals(listOf(1), versions.map { it.version })
        assertTrue(versions.single().changes.isNotEmpty()) // the create shows its fields
        assertEquals(1, repository.observeAll().first().count { it.entityUid == stored.uid })
    }

    @Test
    fun cardFieldsHaveNamesAndTheDefaultPaymentAccountShowsItsName() = runTest {
        val payer = AccountEntity(
            name = "Fake Salary Account", type = AccountType.SAVINGS, openingBalance = 0, includeInTotal = true,
            archived = false, sortOrder = 71, createdAt = 1, updatedAt = 1, uid = "acc-payer",
        )
        db.accountDao().insert(payer)
        val balanceDate = FloatingTime.toStored(LocalDateTime.of(2026, 11, 1, 0, 0))
        insert(
            "acc-card", 1, 1_000,
            """{"uid":"acc-card","name":"Fake Card","type":"CREDIT_CARD","openingBalance":0,"includeInTotal":true}""",
            type = "account",
        )
        insert(
            "acc-card", 2, 2_000,
            """{"uid":"acc-card","name":"Fake Card","type":"CREDIT_CARD","openingBalance":0,"includeInTotal":true,""" +
                """"creditLimit":5000000,"balanceDate":$balanceDate,"statementDay":5,"paymentDueDays":20,""" +
                """"defaultPaymentAccountUid":"acc-payer"}""",
            type = "account",
        )

        val changes = repository.observeEntity("account", "acc-card").first()!!.versions.first().changes.byField()

        assertEquals(
            setOf("Credit limit", "Balance date", "Statement day", "Payment due after", "Default payment account"),
            changes.keys,
        )
        assertEquals("—" to "₹50,000.00", changes.getValue("Credit limit"))
        assertEquals("—" to LocalDateTime.of(2026, 11, 1, 0, 0).format(DateFormats.date), changes.getValue("Balance date"))
        assertEquals("—" to "5", changes.getValue("Statement day"))
        assertEquals("—" to "20", changes.getValue("Payment due after"))
        assertEquals("—" to "Fake Salary Account", changes.getValue("Default payment account"))
    }

    @Test
    fun repeatingRuleHistoryUsesTheNewWordingAndNamesEntriesAfterTheRule() = runTest {
        val now = 1_000L
        val start = LocalDateTime.of(2027, 1, 5, 9, 0)
        val ruleId = db.recurringDao().insert(RecurringRuleEntity(uid = "rule-hist", createdAt = now, updatedAt = now))
        db.recurringDao().insertVersion(
            RecurringRuleVersionEntity(
                uid = "rule-hist-v0", ruleId = ruleId, effectiveFromCycle = 0, anchorCycle = 0,
                type = TransactionType.EXPENSE, amountMode = AmountMode.FIXED, amount = 5_000,
                accountId = db.accountDao().getAll().first().id, toAccountId = null,
                categoryId = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE }.id,
                isRefund = false, note = "", payee = "Fake Rent", frequency = Frequency.MONTHLY, interval = 1,
                startAt = FloatingTime.toStored(start), billOffsetDays = null, createdAt = now,
            ),
        )
        db.familyAllocationDao().insertPerson(
            FamilyPersonEntity(name = "Fake Person", active = true, createdAt = now, updatedAt = now, uid = "person-hist"),
        )
        val startStored = FloatingTime.toStored(start)

        // A version effective from cycle 2: "Amount from <the due date of cycle 2>".
        insert(
            "rule-hist-v2", 1, 1_000,
            """{"uid":"rule-hist-v2","ruleUid":"rule-hist","effectiveFromCycle":2,"anchorCycle":0,"type":"EXPENSE",""" +
                """"amountMode":"FIXED","amount":7500,"frequency":"MONTHLY","interval":1,"startAt":$startStored,"payee":"Fake Rent"}""",
            type = "recurring_rule_version",
        )
        val version = repository.observeEntity("recurring_rule_version", "rule-hist-v2").first()!!
        assertEquals("Fake Rent", version.label)
        assertEquals(
            "₹75.00",
            version.versions.single().changes.byField().getValue("Amount from ${start.plusMonths(2).format(DateFormats.date)}").second,
        )

        // Skipped, kept and added cycles.
        insert("c-skip", 1, 2_000, """{"uid":"c-skip","ruleUid":"rule-hist","cycle":1,"state":"SKIPPED"}""", type = "recurring_cycle")
        insert("c-kept", 1, 2_000, """{"uid":"c-kept","ruleUid":"rule-hist","cycle":3,"state":"KEPT"}""", type = "recurring_cycle")
        val skipped = repository.observeEntity("recurring_cycle", "c-skip").first()!!
        assertEquals("Fake Rent", skipped.label)
        assertEquals(
            "Yes",
            skipped.versions.single().changes.byField().getValue("Skipped ${start.plusMonths(1).format(DateFormats.date)}").second,
        )
        val kept = repository.observeEntity("recurring_cycle", "c-kept").first()!!.versions.single().changes.byField()
        assertEquals(start.plusMonths(3).format(DateFormats.date), kept.getValue("Deleted, outstanding kept").second)

        // Pause, then resume.
        val pausedAt = 1_795_000_000_000L
        val resumedAt = 1_796_000_000_000L
        insert("p-1", 1, 3_000, """{"uid":"p-1","ruleUid":"rule-hist","fromCycle":2,"toCycle":null,"pausedAt":$pausedAt,"resumedAt":null}""", type = "recurring_pause")
        insert("p-1", 2, 4_000, """{"uid":"p-1","ruleUid":"rule-hist","fromCycle":2,"toCycle":4,"pausedAt":$pausedAt,"resumedAt":$resumedAt}""", type = "recurring_pause")
        val pause = repository.observeEntity("recurring_pause", "p-1").first()!!.versions
        fun day(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().format(DateFormats.date)
        assertEquals(listOf("Resumed"), pause[0].changes.map { it.field })
        assertEquals(day(resumedAt), pause[0].changes.single().after)
        assertEquals(listOf("Paused"), pause[1].changes.map { it.field })
        assertEquals(day(pausedAt), pause[1].changes.single().after)

        // A person of the rule is shown by name.
        insert("m-1", 1, 5_000, """{"uid":"m-1","ruleUid":"rule-hist","personUid":"person-hist","isPrivate":false}""", type = "recurring_rule_member")
        val member = repository.observeEntity("recurring_rule_member", "m-1").first()!!.versions.single().changes
        assertEquals(listOf(HistoryChange("For person", "—", "Fake Person")), member)
    }

    @Test
    fun aFormat1RuleIsShownAsItsV7FieldsAndNextToAFormat2HeaderOnlyCommonFieldsAreCompared() = runTest {
        insert(
            "rr-mix", 1, 1_000,
            """{"uid":"rr-mix","type":"EXPENSE","amount":99900,"accountUid":"a","toAccountUid":null,"categoryUid":null,""" +
                """"isRefund":false,"note":"","payee":"Fake Rent","frequency":"MONTHLY","interval":1,"startAt":$OCCURRED_1,""" +
                """"postedCount":2,"active":false,"createdAt":1,"updatedAt":2,"isPrivate":false,"amountChanges":true}""",
            type = "recurring_rule",
        )
        insert(
            "rr-mix", 2, 2_000,
            """{"id":1,"uid":"rr-mix","isPrivate":false,"createdAt":1,"updatedAt":3,"executionMode":"AUTO","trackedFromCycle":2}""",
            type = "recurring_rule", format = 2,
        )

        val versions = repository.observeEntity("recurring_rule", "rr-mix").first()!!.versions
        // Format 2 against format 1: only "When due" is comparable (the amount etc. now live in versions).
        assertEquals(listOf(HistoryChange("When due", "Ask me first", "Automatically add")), versions[0].changes)
        // The format 1 version as v7 fields: paused, an amount that changes (D3.3), no raw v6 counters.
        val first = versions[1].changes.byField()
        assertEquals("—" to "Yes", first.getValue("Paused"))
        assertEquals("—" to "Changes each time", first.getValue("Amount type"))
        assertEquals("—" to "₹999.00", first.getValue("Amount"))
        assertFalse(first.keys.any { it == "Posted count" || it == "Active" || it == "Amount changes" })
    }

    @Test
    fun aMoveBetweenSpacesShowsAsASpaceChangeNotAnEmptyVersion() = runTest {
        insert("tx-mv", 1, 1_000, """{"uid":"tx-mv","payee":"Fake Cafe","amount":500}""", kind = "ADD")
        insert("tx-mv", 2, 2_000, """{"uid":"tx-mv","tombstone":true}""", kind = "MAKE_PRIVATE", deleted = true)
        insert("tx-mv", 1, 2_000, """{"uid":"tx-mv","payee":"Fake Cafe","amount":500}""", kind = "MAKE_PRIVATE", isPrivate = true)
        insert("tx-mv", 2, 3_000, """{"uid":"tx-mv","tombstone":true}""", kind = "MAKE_SHARED", deleted = true, isPrivate = true)
        insert("tx-mv", 3, 3_000, """{"uid":"tx-mv","payee":"Fake Cafe","amount":500}""", kind = "MAKE_SHARED")

        space.value.value = Space.SHARED
        val shared = repository.observeEntity("transaction", "tx-mv").first()!!.versions
        assertEquals(listOf(3, 2, 1), shared.map { it.version })
        assertTrue(shared[0].changes.any { it.field == "Space" && it.before == "Private" && it.after == "Shared" })
        assertTrue(shared[1].changes.any { it.field == "Space" && it.before == "Shared" && it.after == "Private" })
        space.value.value = Space.PRIVATE
        val privateView = repository.observeEntity("transaction", "tx-mv").first()!!.versions
        assertTrue(privateView.first().changes.any { it.field == "Space" })
        assertTrue(privateView.all { it.changes.isNotEmpty() })
    }

    private fun List<HistoryChange>.byField(): Map<String, Pair<String, String>> = associate { it.field to (it.before to it.after) }

    /** Floating times as the rest of the app shows them (DateFormats, FloatingTime). */
    private fun floating(stored: Long): String = dateTime(FloatingTime.fromStored(stored))

    private fun instant(epochMillis: Long): String =
        dateTime(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDateTime())

    private fun dateTime(t: LocalDateTime) = "${t.format(DateFormats.date)} · ${t.format(DateFormats.time)}"

    private fun transactionJson(amount: Long, occurredAt: Long, type: String, isRefund: Boolean) =
        """{"id":7,"uid":"tx-fmt","type":"$type","amount":$amount,"accountUid":"acc-1","toAccountUid":null,""" +
            """"categoryUid":"cat-1","isRefund":$isRefund,"occurredAt":$occurredAt,"note":"","payee":"Fake Shop",""" +
            """"createdAt":1000,"updatedAt":$occurredAt,"billUid":null,"recurringUid":null,"isPrivate":false}"""

    private fun categoryJson(kind: String, color: Long, icon: String, sortOrder: Int, active: Boolean) =
        """{"id":3,"uid":"cat","name":"Fake Food","kind":"$kind","iconKey":"$icon","colorArgb":$color,""" +
            """"sortOrder":$sortOrder,"active":$active,"createdAt":1,"updatedAt":2,"parentUid":null}"""

    private suspend fun insert(
        uid: String,
        version: Int,
        createdAt: Long,
        snapshot: String,
        kind: String = if (version == 1) "ADD" else "EDIT",
        deleted: Boolean = false,
        isPrivate: Boolean = false,
        type: String = "transaction",
        author: String = "Alice",
        format: Int = 1,
        authorId: String = "member-$author",
    ) {
        db.entityVersionDao().insert(
            EntityVersionEntity(
                entityType = type,
                entityUid = uid,
                version = version,
                status = "APPROVED",
                baseVersion = version - 1,
                kind = kind,
                deleted = deleted,
                snapshot = snapshot,
                snapshotFormat = format,
                authorId = authorId,
                authorName = author,
                createdAt = createdAt,
                isPrivate = isPrivate,
                eventUid = "evt-$type-$uid-$version-$kind-$isPrivate-$createdAt",
            ),
        )
    }

    private suspend fun account(uid: String, name: String, isPrivate: Boolean) {
        db.accountDao().insert(
            AccountEntity(
                name = name, type = AccountType.SAVINGS, openingBalance = 0, includeInTotal = true, archived = false,
                sortOrder = 80, createdAt = 1, updatedAt = 1, uid = uid, isPrivate = isPrivate,
            ),
        )
    }

    private suspend fun rule(uid: String, payee: String, isPrivate: Boolean) {
        val ruleId = db.recurringDao().insert(
            RecurringRuleEntity(uid = uid, isPrivate = isPrivate, createdAt = 1, updatedAt = 1),
        )
        db.recurringDao().insertVersion(
            RecurringRuleVersionEntity(
                uid = "$uid-v0", ruleId = ruleId, effectiveFromCycle = 0, anchorCycle = 0,
                type = TransactionType.EXPENSE, amountMode = AmountMode.FIXED, amount = 5_000,
                accountId = db.accountDao().getAll().first().id, toAccountId = null,
                categoryId = db.categoryDao().getAll().first { it.kind == CategoryKind.EXPENSE }.id,
                isRefund = false, note = "", payee = payee, frequency = Frequency.MONTHLY, interval = 1,
                startAt = FloatingTime.toStored(LocalDateTime.of(2027, 1, 5, 9, 0)), billOffsetDays = null, createdAt = 1,
            ),
        )
    }

    @Test
    fun labelsComeFromTheSameSpaceAsTheList() = runTest {
        account("acc-one", "Fake Account One", isPrivate = false)
        account("acc-two", "Fake Account Two", isPrivate = true)
        rule("rule-one", "Fake Rent One", isPrivate = false)
        rule("rule-two", "Fake Rent Two", isPrivate = true)
        fun cycle(uid: String, ruleUid: String) = """{"uid":"$uid","ruleUid":"$ruleUid","cycle":1,"state":"SKIPPED"}"""
        fun card(uid: String, paidFrom: String) = """{"uid":"$uid","name":"Fake Card","defaultPaymentAccountUid":"$paidFrom"}"""
        insert("cyc-one", 1, 1_000, cycle("cyc-one", "rule-one"), type = "recurring_cycle")
        insert("cyc-two", 1, 2_000, cycle("cyc-two", "rule-two"), type = "recurring_cycle")
        insert(
            "ver-two", 1, 3_000, """{"uid":"ver-two","ruleUid":"rule-two","payee":"Fake Earlier"}""",
            type = "recurring_rule_version",
        )
        insert("card-one", 1, 4_000, card("card-one", "acc-two"), type = "account")
        insert("cyc-own", 1, 5_000, cycle("cyc-own", "rule-two"), type = "recurring_cycle", isPrivate = true)
        insert("card-two", 1, 6_000, card("card-two", "acc-one"), type = "account", isPrivate = true)
        insert("card-three", 1, 7_000, card("card-three", "acc-two"), type = "account", isPrivate = true)

        fun paidFrom(changes: List<HistoryChange>) = changes.single { it.field == "Default payment account" }.after

        space.value.value = Space.SHARED
        val shared = list().rows.associateBy { it.entityUid }
        assertEquals("Fake Rent One", shared.getValue("cyc-one").entryLabel)
        assertEquals("recurring cycle cyc-two", shared.getValue("cyc-two").entryLabel)
        assertEquals(listOf("Skipped cycle 2"), shared.getValue("cyc-two").changes.map { it.field })
        assertEquals("Fake Earlier", shared.getValue("ver-two").entryLabel)
        assertEquals("Linked entry acc-two", paidFrom(shared.getValue("card-one").changes))
        val sharedCycle = repository.observeEntity("recurring_cycle", "cyc-two").first()!!
        assertEquals("recurring cycle cyc-two", sharedCycle.label)
        assertEquals(listOf("Skipped cycle 2"), sharedCycle.versions.single().changes.map { it.field })
        assertEquals(
            "Linked entry acc-two",
            paidFrom(repository.observeEntity("account", "card-one").first()!!.versions.single().changes),
        )

        space.value.value = Space.PRIVATE
        val own = list().rows.associateBy { it.entityUid }
        assertEquals("Fake Rent Two", own.getValue("cyc-own").entryLabel)
        assertEquals("Fake Account One", paidFrom(own.getValue("card-two").changes))
        assertEquals("Fake Account Two", paidFrom(own.getValue("card-three").changes))
        assertEquals("Fake Rent Two", repository.observeEntity("recurring_cycle", "cyc-own").first()!!.label)
        assertEquals(
            "Fake Account One",
            paidFrom(repository.observeEntity("account", "card-two").first()!!.versions.single().changes),
        )
    }

    private suspend fun list(filter: HistoryFilter = HistoryFilter()): HistoryList =
        repository.observeList(filter, MutableStateFlow(Int.MAX_VALUE)).first { !it.loading }

    /** Every page of the list, newest first. */
    private fun RoomHistoryRepository.observeAll(member: String? = null): Flow<List<AdminHistoryRow>> =
        observeList(HistoryFilter(memberId = member), MutableStateFlow(Int.MAX_VALUE))
            .filter { !it.loading }
            .map { it.rows }

    private fun member(id: String, name: String, active: Boolean) = MemberEntity(
        memberId = id, email = "$id@example.invalid", name = name, role = "MEMBER", active = active,
        appVersionCode = 1, appVersionName = "1", syncFormat = 1,
    )

    private class FixedCurrency(code: String) : CurrencyProvider {
        override val currencyCode: Flow<String> = MutableStateFlow(code)
    }

    private companion object {
        /** Floating epoch seconds: 2026-11-26 00:23 and 2026-11-27 00:24 (local wall-clock time). */
        const val OCCURRED_1 = 1_795_652_580L
        const val OCCURRED_2 = 1_795_739_040L
    }

    private class TestSpaceProvider : SpaceProvider {
        val value = MutableStateFlow(Space.SHARED)
        override val current: StateFlow<Space> get() = value
    }
}
