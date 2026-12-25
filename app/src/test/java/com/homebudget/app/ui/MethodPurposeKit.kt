package com.homebudget.app.ui

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.homebudget.app.data.TestRepositories
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.repository.PaymentMethodRepository
import com.homebudget.app.data.repository.PurposeCreate
import com.homebudget.app.data.repository.PurposeRepository
import com.homebudget.app.data.settings.Space
import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import com.homebudget.app.domain.model.ExpenseLine
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.model.Transaction
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.ui.common.FakeSpaceProvider
import com.homebudget.app.ui.common.UserMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Collections

/** Database, repositories and made-up records shared by the payment method report and purpose tests. */
internal class MethodPurposeKit {
    val clock: Clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
        .addCallback(SeedDefaultsCallback())
        .allowMainThreadQueries()
        .build()
    val repos = TestRepositories(db, clock)
    val space = FakeSpaceProvider(Space.SHARED)
    val methods = PaymentMethodRepository(db, clock, repos.writer, space)
    val purposes = PurposeRepository(db, clock, repos.writer, space)
    val transactions = repos.transactions(space)
    val accounts = repos.accounts(space)
    val categories = repos.categories(space)
    val viewModels = TestViewModels()
    val messages = UserMessages()
    val shown: MutableList<String> = Collections.synchronizedList(mutableListOf<String>())

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val collectors = mutableListOf<Job>()

    init {
        collectors += scope.launch { messages.messages.collect { shown += it.text } }
    }

    fun collect(flow: Flow<*>) {
        collectors += scope.launch { flow.collect { } }
    }

    /** Call first in @After, before Dispatchers.resetMain(). */
    fun close() {
        viewModels.clear()
        collectors.forEach { it.cancel() }
        db.close()
    }

    fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        assertTrue(condition())
    }

    /** Waits for [actual] to become [expected]; a timeout shows both. */
    fun <T> waitForEquals(expected: T, actual: () -> T) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && actual() != expected) Thread.sleep(10)
        assertEquals(expected, actual())
    }

    suspend fun account(name: String, type: AccountType): Long = accounts.save(Account(name = name, type = type))

    suspend fun category(name: String, kind: CategoryKind = CategoryKind.EXPENSE): Long =
        categories.save(Category(name = name, kind = kind, iconKey = "other", colorArgb = 0xFF455A64))

    suspend fun method(name: String, vararg accountIds: Long, type: PaymentMethodType = PaymentMethodType.UPI): Long =
        methods.save(PaymentMethod(name = name, type = type, accountIds = accountIds.toSet()))

    suspend fun purpose(name: String): Long = (purposes.create(name) as PurposeCreate.Created).id

    suspend fun expense(
        account: Long,
        amount: Long,
        category: Long?,
        at: LocalDateTime,
        method: Long? = null,
        purpose: Long? = null,
        refund: Boolean = false,
        lines: List<ExpenseLine> = emptyList(),
        members: Set<String> = emptySet(),
    ): Long = transactions.save(
        Transaction(
            type = TransactionType.EXPENSE, amount = amount, accountId = account, categoryId = category,
            occurredAt = at, isRefund = refund, lines = lines, paymentMethodId = method, purposeId = purpose,
        ),
        memberUids = members,
    )

    fun at(month: Int, day: Int, year: Int = 2026): LocalDateTime = LocalDateTime.of(year, month, day, 12, 0)

    data class ReportData(
        val bank: Long,
        val category: Long,
        val upi: Long,
        val card: Long,
        val upiFirst: Long,
        val upiSecond: Long,
        val upiRefund: Long,
        val notSet: Long,
    )

    /**
     * November 2026: "UPI app X" 650.00 and 350.00 with a refund of 100.00, 200.00 without a method, income
     * 50,000.00 and a transfer of 5,000.00. December 2026: "Card Y" (made inactive) 500.00 and a refund of 80.00
     * without a method.
     */
    suspend fun reportData(): ReportData {
        val bank = account("Test Bank", AccountType.SAVINGS)
        val other = account("Test Other", AccountType.OTHER)
        val category = category("Test Food")
        val salary = category("Test Pay", CategoryKind.INCOME)
        val upi = method("UPI app X", bank)
        val card = method("Card Y", bank, type = PaymentMethodType.CARD)
        val first = expense(bank, 65_000, category, at(11, 3), method = upi)
        val second = expense(bank, 35_000, category, at(11, 5), method = upi)
        val refund = expense(bank, 10_000, category, at(11, 7), method = upi, refund = true)
        val notSet = expense(bank, 20_000, category, at(11, 9))
        transactions.save(
            Transaction(type = TransactionType.INCOME, amount = 5_000_000, accountId = bank, categoryId = salary, occurredAt = at(11, 1)),
        )
        transactions.save(
            Transaction(type = TransactionType.TRANSFER, amount = 500_000, accountId = bank, toAccountId = other, occurredAt = at(11, 2)),
        )
        expense(bank, 50_000, category, at(12, 4), method = card)
        expense(bank, 8_000, category, at(12, 6), refund = true)
        methods.setActive(card, false)
        return ReportData(bank, category, upi, card, first, second, refund, notSet)
    }
}
