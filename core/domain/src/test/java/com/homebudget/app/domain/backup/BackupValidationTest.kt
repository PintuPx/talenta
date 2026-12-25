package com.homebudget.app.domain.backup

import com.homebudget.app.domain.finance.ExpenseLineRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupValidationTest {

    private fun validFile() = BackupFile(
        exportedAtEpochMillis = 1L,
        currencyCode = "INR",
        accounts = listOf(
            BackupAccount(1, "Cash", "CASH", 0, true, false, 0, 1, 1, uid = "acc-1"),
            BackupAccount(2, "Card", "CREDIT_CARD", -500, true, false, 1, 1, 1, uid = "acc-2"),
        ),
        categories = listOf(
            BackupCategory(10, "Food", "EXPENSE", "dining", 0xFF000000, 0, true, 1, 1, uid = "cat-10"),
            BackupCategory(20, "Salary", "INCOME", "salary", 0xFF000000, 0, true, 1, 1, uid = "cat-20"),
        ),
        transactions = listOf(
            BackupTransaction(1, "EXPENSE", 1_000, 1, categoryId = 10, occurredAtIso = "2026-11-01T10:00:00", createdAt = 1, updatedAt = 1, uid = "tx-1"),
            BackupTransaction(2, "INCOME", 5_000, 1, categoryId = 20, occurredAtIso = "2026-11-01T10:00", createdAt = 1, updatedAt = 1, uid = "tx-2"),
            BackupTransaction(3, "TRANSFER", 500, 1, toAccountId = 2, occurredAtIso = "2026-11-02T10:00:00", createdAt = 1, updatedAt = 1, uid = "tx-3"),
            BackupTransaction(4, "EXPENSE", 200, 2, categoryId = 10, isRefund = true, occurredAtIso = "2026-11-03T10:00:00", createdAt = 1, updatedAt = 1, uid = "tx-4"),
        ),
        budgets = listOf(BackupBudget(1, 202611, 10, 10_000, uid = "bud-1"), BackupBudget(2, 202611, null, 50_000, uid = "bud-2")),
    )

    @Test
    fun `valid file passes and round trips through the codec`() {
        val f = validFile()
        assertNull(BackupValidator.validate(f))
        val decoded = BackupCodec.decode(BackupCodec.encode(f).bytes, BackupValidator::validate)
        assertEquals(BackupDecodeResult.Valid(f), decoded)
    }

    private fun invalid(f: BackupFile): String {
        val reason = BackupValidator.validate(f)
        assertTrue("expected invalid", reason != null)
        return reason!!
    }

    @Test
    fun `rejects broken references and financial rules`() {
        val base = validFile()
        invalid(base.copy(transactions = base.transactions + BackupTransaction(9, "EXPENSE", 1, 99, categoryId = 10, occurredAtIso = "2026-11-01T00:00", createdAt = 0, updatedAt = 0, uid = "tx-9")))
        invalid(base.copy(transactions = base.transactions + BackupTransaction(9, "EXPENSE", 0, 1, categoryId = 10, occurredAtIso = "2026-11-01T00:00", createdAt = 0, updatedAt = 0, uid = "tx-9")))
        invalid(base.copy(transactions = base.transactions + BackupTransaction(9, "EXPENSE", 5, 1, categoryId = 20, occurredAtIso = "2026-11-01T00:00", createdAt = 0, updatedAt = 0, uid = "tx-9")))
        invalid(base.copy(transactions = base.transactions + BackupTransaction(9, "TRANSFER", 5, 1, toAccountId = 1, occurredAtIso = "2026-11-01T00:00", createdAt = 0, updatedAt = 0, uid = "tx-9")))
        invalid(base.copy(transactions = base.transactions + BackupTransaction(9, "TRANSFER", 5, 1, toAccountId = 2, categoryId = 10, occurredAtIso = "2026-11-01T00:00", createdAt = 0, updatedAt = 0, uid = "tx-9")))
        invalid(base.copy(transactions = base.transactions + BackupTransaction(9, "INCOME", 5, 1, categoryId = 20, isRefund = true, occurredAtIso = "2026-11-01T00:00", createdAt = 0, updatedAt = 0, uid = "tx-9")))
        invalid(base.copy(transactions = base.transactions + BackupTransaction(9, "EXPENSE", 5, 1, categoryId = 10, occurredAtIso = "not a date", createdAt = 0, updatedAt = 0, uid = "tx-9")))
        invalid(base.copy(transactions = base.transactions + base.transactions.first()))
        invalid(base.copy(accounts = base.accounts + base.accounts.first()))
        invalid(base.copy(accounts = base.accounts + BackupAccount(5, "X", "PIGGY", 0, true, false, 0, 0, 0)))
        invalid(base.copy(currencyCode = "KWD"))
        invalid(base.copy(budgets = listOf(BackupBudget(1, 202613, null, 1))))
        invalid(base.copy(budgets = listOf(BackupBudget(1, 202611, 20, 1))))
    }

    @Test
    fun `investment accounts accept transfers but not income or expenses`() {
        val base = validFile()
        val investment = BackupAccount(5, "Investments", "INVESTMENT", 0, true, false, 2, 1, 1, uid = "acc-5")
        val withInvestment = base.copy(accounts = base.accounts + investment)
        val investmentTransfer = BackupTransaction(
            10, "TRANSFER", 100, 1, toAccountId = 5, occurredAtIso = "2026-11-04T10:00:00", createdAt = 1, updatedAt = 1, uid = "tx-10",
        )
        assertEquals(null, BackupValidator.validate(withInvestment.copy(transactions = withInvestment.transactions + investmentTransfer)))

        val income = BackupTransaction(
            11, "INCOME", 100, 5, categoryId = 20, occurredAtIso = "2026-11-04T10:00:00", createdAt = 1, updatedAt = 1, uid = "tx-11",
        )
        val expense = BackupTransaction(
            12, "EXPENSE", 100, 5, categoryId = 10, occurredAtIso = "2026-11-04T10:00:00", createdAt = 1, updatedAt = 1, uid = "tx-12",
        )
        assertTrue(BackupValidator.validate(withInvestment.copy(transactions = withInvestment.transactions + income)) != null)
        assertTrue(BackupValidator.validate(withInvestment.copy(transactions = withInvestment.transactions + expense)) != null)
    }

    @Test
    fun `stable identities are required from format 5 but older formats restore without them`() {
        val current = validFile()
        val legacy = current.copy(
            formatVersion = 4,
            accounts = current.accounts.map { it.copy(uid = "") },
            categories = current.categories.map { it.copy(uid = "") },
            transactions = current.transactions.map { it.copy(uid = "") },
            budgets = current.budgets.map { it.copy(uid = "") },
        )
        assertNull(BackupValidator.validate(legacy))
        assertEquals("Accounts have missing or duplicate identities", BackupValidator.validate(legacy.copy(formatVersion = 5)))
        invalid(current.copy(accounts = current.accounts.map { it.copy(uid = "acc-1") }))
        invalid(current.copy(transactions = current.transactions.mapIndexed { i, t -> if (i == 0) t.copy(uid = "") else t }))
    }

    private fun tx(id: Long = 9, note: String = "", payee: String = "", account: Long = 1, isPrivate: Boolean = false) =
        BackupTransaction(
            id, "EXPENSE", 5, account, categoryId = 10, occurredAtIso = "2026-11-01T00:00", note = note, payee = payee,
            createdAt = 0, updatedAt = 0, uid = "tx-$id", isPrivate = isPrivate,
        )

    private fun withPrivateAccount(base: BackupFile) =
        base.copy(accounts = base.accounts + BackupAccount(3, "Hidden", "CASH", 0, true, false, 2, 1, 1, uid = "acc-3", isPrivate = true))

    @Test
    fun `opening balance range is enforced`() {
        val base = validFile()
        fun withBalance(v: Long) = base.copy(accounts = base.accounts + BackupAccount(5, "X", "CASH", v, true, false, 2, 1, 1, uid = "acc-5"))
        invalid(withBalance(Long.MIN_VALUE))
        assertNull(BackupValidator.validate(withBalance(-com.homebudget.app.domain.money.Money.MAX_AMOUNT)))
        assertNull(BackupValidator.validate(withBalance(com.homebudget.app.domain.money.Money.MAX_AMOUNT)))
        invalid(withBalance(com.homebudget.app.domain.money.Money.MAX_AMOUNT + 1))
    }

    @Test
    fun `row id limit is enforced`() {
        val base = validFile()
        invalid(base.copy(transactions = base.transactions + tx(id = BackupLimits.MAX_ID + 1)))
        assertNull(BackupValidator.validate(base.copy(transactions = base.transactions + tx(id = BackupLimits.MAX_ID))))
        val accountOverLimit = BackupAccount(BackupLimits.MAX_ID + 1, "X", "CASH", 0, true, false, 2, 1, 1, uid = "acc-x")
        invalid(base.copy(accounts = base.accounts + accountOverLimit))
    }

    @Test
    fun `note payee and ocr text length limits are enforced`() {
        val base = validFile()
        invalid(base.copy(transactions = base.transactions + tx(note = "n".repeat(BackupLimits.MAX_NOTE + 1))))
        assertNull(BackupValidator.validate(base.copy(transactions = base.transactions + tx(note = "n".repeat(BackupLimits.MAX_NOTE)))))
        invalid(base.copy(transactions = base.transactions + tx(payee = "p".repeat(BackupLimits.MAX_PAYEE + 1))))
        assertNull(BackupValidator.validate(base.copy(transactions = base.transactions + tx(payee = "p".repeat(BackupLimits.MAX_PAYEE)))))

        fun bill(ocr: String) = BackupBill(
            1, "Shop", "2026-11-01T10:00:00", ocrText = ocr, status = "DRAFT", createdAt = 1, updatedAt = 1, uid = "bill-1",
        )
        invalid(base.copy(bills = listOf(bill("o".repeat(BackupLimits.MAX_OCR_TEXT + 1)))))
        assertNull(BackupValidator.validate(base.copy(bills = listOf(bill("o".repeat(BackupLimits.MAX_OCR_TEXT))))))
    }

    private fun version(
        id: Long = 1, entityType: String = "transaction", kind: String = "CREATE", snapshot: String = "{\"a\":1}",
    ) = BackupEntityVersion(
        id = id, entityType = entityType, entityUid = "tx-1", version = 1, status = "APPROVED", baseVersion = 0,
        kind = kind, deleted = false, snapshot = snapshot, snapshotFormat = 1, authorId = "me", authorName = "You",
        createdAt = 1, eventUid = "event-$id",
    )

    @Test
    fun `history entries need a valid type kind and object snapshot`() {
        val base = validFile().copy(formatVersion = 5)
        assertNull(BackupValidator.validate(base.copy(entityVersions = listOf(version()))))
        invalid(base.copy(entityVersions = listOf(version(entityType = "Transaction"))))
        invalid(base.copy(entityVersions = listOf(version(entityType = "a-b"))))
        invalid(base.copy(entityVersions = listOf(version(entityType = "a".repeat(41)))))
        invalid(base.copy(entityVersions = listOf(version(kind = "create"))))
        invalid(base.copy(entityVersions = listOf(version(kind = "A".repeat(41)))))
        invalid(base.copy(entityVersions = listOf(version(snapshot = "[1,2]"))))
        invalid(base.copy(entityVersions = listOf(version(snapshot = "\"text\""))))
        invalid(base.copy(entityVersions = listOf(version(snapshot = "{not json"))))
    }

    @Test
    fun `shared rows cannot use a private account but private rows can`() {
        val base = withPrivateAccount(validFile())
        invalid(base.copy(transactions = base.transactions + tx(account = 3, isPrivate = false)))
        invalid(
            base.copy(
                transactions = base.transactions + BackupTransaction(
                    9, "TRANSFER", 5, 1, toAccountId = 3, occurredAtIso = "2026-11-01T00:00",
                    createdAt = 0, updatedAt = 0, uid = "tx-9", isPrivate = false,
                ),
            ),
        )
        assertNull(BackupValidator.validate(base.copy(transactions = base.transactions + tx(account = 3, isPrivate = true))))

        fun rule(isPrivate: Boolean) = v10Rule(isPrivate = isPrivate, accountId = 3)
        invalid(base.copy(recurringRules = listOf(rule(false))))
        assertNull(BackupValidator.validate(base.copy(recurringRules = listOf(rule(true)))))

        fun bill(isPrivate: Boolean) = BackupBill(
            1, "Shop", "2026-11-01T10:00:00", accountId = 3, status = "DRAFT", createdAt = 1, updatedAt = 1,
            uid = "bill-1", isPrivate = isPrivate,
        )
        invalid(base.copy(bills = listOf(bill(false))))
        assertNull(BackupValidator.validate(base.copy(bills = listOf(bill(true)))))
    }

    private fun linkedTx(billId: Long? = null, recurringId: Long? = null, isPrivate: Boolean) =
        BackupTransaction(
            9, "EXPENSE", 5, 1, categoryId = 10, occurredAtIso = "2026-11-01T00:00", createdAt = 0, updatedAt = 0,
            uid = "tx-9", billId = billId, recurringId = recurringId, isPrivate = isPrivate,
        )

    private fun linkBill(isPrivate: Boolean) = BackupBill(
        1, "Shop", "2026-11-01T10:00:00", status = "DRAFT", createdAt = 1, updatedAt = 1, uid = "bill-1", isPrivate = isPrivate,
    )

    /** A format 10 rule with one expense version (the shared helper of the new rules; more cases are in BackupValidationV10Test). */
    private fun v10Rule(isPrivate: Boolean, accountId: Long = 1) = BackupRecurringRule(
        id = 1, createdAt = 1, updatedAt = 1, uid = "rule-1", isPrivate = isPrivate, executionMode = "ASK",
        versions = listOf(
            BackupRuleVersion(
                id = 1, uid = "ver-1", effectiveFromCycle = 0, type = "EXPENSE", amountMode = "FIXED", amount = 5,
                accountId = accountId, categoryId = 10, frequency = "MONTHLY", interval = 1, startAt = "2026-11-01T00:00",
                anchorCycle = 0, createdAt = 1,
            ),
        ),
    )

    private fun linkRule(isPrivate: Boolean) = v10Rule(isPrivate)

    @Test
    fun `shared transaction cannot point to a private bill`() {
        val base = validFile().copy(bills = listOf(linkBill(isPrivate = true)))
        invalid(base.copy(transactions = base.transactions + linkedTx(billId = 1, isPrivate = false)))
    }

    @Test
    fun `shared transaction cannot point to a private repeating rule`() {
        val base = validFile().copy(recurringRules = listOf(linkRule(isPrivate = true)))
        invalid(base.copy(transactions = base.transactions + linkedTx(recurringId = 1, isPrivate = false)))
    }

    @Test
    fun `private transaction can point to a private bill and a private repeating rule`() {
        val base = validFile().copy(bills = listOf(linkBill(true)), recurringRules = listOf(linkRule(true)))
        assertNull(BackupValidator.validate(base.copy(transactions = base.transactions + linkedTx(billId = 1, recurringId = 1, isPrivate = true))))
    }

    @Test
    fun `shared transaction can point to a shared bill and a shared repeating rule`() {
        val base = validFile().copy(bills = listOf(linkBill(false)), recurringRules = listOf(linkRule(false)))
        assertNull(BackupValidator.validate(base.copy(transactions = base.transactions + linkedTx(billId = 1, recurringId = 1, isPrivate = false))))
    }

    private val duplicateBudgetMessage = "Backup has two budgets for the same month and category"

    @Test
    fun `duplicate category budget in the same month and space is refused`() {
        val base = validFile()
        val duplicate = BackupBudget(3, 202611, 10, 20_000, uid = "bud-3")
        assertEquals(duplicateBudgetMessage, BackupValidator.validate(base.copy(budgets = base.budgets + duplicate)))
    }

    @Test
    fun `duplicate overall budget in the same month and space is refused`() {
        val base = validFile()
        val duplicate = BackupBudget(3, 202611, null, 60_000, uid = "bud-3")
        assertEquals(duplicateBudgetMessage, BackupValidator.validate(base.copy(budgets = base.budgets + duplicate)))
    }

    @Test
    fun `duplicate private budgets in the same month are refused`() {
        val base = validFile()
        val budgets = base.budgets + listOf(
            BackupBudget(3, 202611, 10, 1_000, uid = "bud-3", isPrivate = true),
            BackupBudget(4, 202611, 10, 2_000, uid = "bud-4", isPrivate = true),
        )
        assertEquals(duplicateBudgetMessage, BackupValidator.validate(base.copy(budgets = budgets)))
    }

    @Test
    fun `same category budget in a different month is accepted`() {
        val base = validFile()
        val budgets = base.budgets + listOf(
            BackupBudget(3, 202612, 10, 10_000, uid = "bud-3"),
            BackupBudget(4, 202612, null, 50_000, uid = "bud-4"),
        )
        assertNull(BackupValidator.validate(base.copy(budgets = budgets)))
    }

    @Test
    fun `shared and private budgets for the same month and category are accepted`() {
        val base = validFile()
        val budgets = base.budgets + listOf(
            BackupBudget(3, 202611, 10, 3_000, uid = "bud-3", isPrivate = true),
            BackupBudget(4, 202611, null, 9_000, uid = "bud-4", isPrivate = true),
        )
        assertNull(BackupValidator.validate(base.copy(budgets = budgets)))
    }

    @Test
    fun `overall budget and category budget in the same month are accepted`() {
        // validFile() already holds one category budget and one overall budget for 2026-11.
        assertNull(BackupValidator.validate(validFile()))
    }

    @Test
    fun `codec rejects garbage, foreign and future files`() {
        val v = BackupValidator::validate
        assertTrue(BackupCodec.decode(ByteArray(0), v) is BackupDecodeResult.Invalid)
        assertTrue(BackupCodec.decode("hello".toByteArray(), v) is BackupDecodeResult.Invalid)
        assertTrue(BackupCodec.decode("{\"a\":1}".toByteArray(), v) is BackupDecodeResult.Invalid)
        val foreign = BackupCodec.encode(validFile().copy(format = "other.app")).bytes
        assertTrue(BackupCodec.decode(foreign, v) is BackupDecodeResult.Invalid)
        val future = BackupCodec.encode(validFile().copy(formatVersion = BackupFile.CURRENT_FORMAT_VERSION + 1)).bytes
        val r = BackupCodec.decode(future, v)
        assertTrue(r is BackupDecodeResult.Invalid && r.reason.contains("newer version"))
    }

    // --- Format 9: expense lines ---

    private fun line(id: Long, uid: String, amount: Long, categoryId: Long = 10, position: Int = 0) =
        BackupExpenseLine(id = id, uid = uid, position = position, item = "Item $id", categoryId = categoryId, amount = amount)

    private fun withLinesTx(
        lines: List<BackupExpenseLine>,
        amount: Long = lines.sumOf { it.amount },
        type: String = "EXPENSE",
        categoryId: Long? = null,
        isRefund: Boolean = false,
    ) = BackupTransaction(
        9, type, amount, 1, categoryId = categoryId, isRefund = isRefund,
        occurredAtIso = "2026-11-05T10:00:00", createdAt = 1, updatedAt = 1, uid = "tx-9", lines = lines,
    )

    private fun validate(tx: BackupTransaction): String? {
        val base = validFile()
        return BackupValidator.validate(base.copy(transactions = base.transactions + tx))
    }

    private val twoLines = listOf(line(1, "line-1", 600), line(2, "line-2", 400, position = 1))

    @Test
    fun `an expense with lines that add up is accepted and round trips through the codec`() {
        val base = validFile()
        val f = base.copy(transactions = base.transactions + withLinesTx(twoLines))
        assertNull(BackupValidator.validate(f))
        assertEquals(BackupDecodeResult.Valid(f), BackupCodec.decode(BackupCodec.encode(f).bytes, BackupValidator::validate))
    }

    @Test
    fun `lines that do not add up to the amount are refused`() {
        assertEquals("Expense 9: The items don't add up to the amount", validate(withLinesTx(twoLines, amount = 1_001)))
        assertEquals("Expense 9: The items don't add up to the amount", validate(withLinesTx(twoLines, amount = 999)))
    }

    @Test
    fun `an expense with both a group and lines is refused`() {
        assertEquals("Expense 9 has both a group and items", validate(withLinesTx(twoLines, categoryId = 10)))
    }

    @Test
    fun `lines on an income or a refund are refused`() {
        assertEquals(
            "Transaction 9 has items but is not an expense that can have them",
            validate(withLinesTx(twoLines, type = "INCOME")),
        )
        assertEquals(
            "Transaction 9 has items but is not an expense that can have them",
            validate(withLinesTx(twoLines, isRefund = true)),
        )
    }

    @Test
    fun `a line in a missing or income category is refused`() {
        val reason = "Expense 9 has an item with a missing or non-expense group"
        assertEquals(reason, validate(withLinesTx(listOf(line(1, "line-1", 1_000, categoryId = 99)))))
        assertEquals(reason, validate(withLinesTx(listOf(line(1, "line-1", 1_000, categoryId = 20)))))
    }

    @Test
    fun `duplicate line ids and duplicate or blank line uids are refused`() {
        assertEquals("Duplicate or invalid item id 1", validate(withLinesTx(listOf(line(1, "line-1", 600), line(1, "line-2", 400)))))
        assertEquals("Items have missing or duplicate identities", validate(withLinesTx(listOf(line(1, "same", 600), line(2, "same", 400)))))
        assertEquals("Items have missing or duplicate identities", validate(withLinesTx(listOf(line(1, "", 600), line(2, "line-2", 400)))))
        assertEquals("Items have missing or duplicate identities", validate(withLinesTx(listOf(line(1, "  ", 600), line(2, "line-2", 400)))))
    }

    @Test
    fun `a line id or uid used by another expense is refused`() {
        val base = validFile()
        val first = withLinesTx(listOf(line(1, "line-1", 1_000)))
        val second = withLinesTx(listOf(line(2, "line-1", 500))).copy(id = 10, uid = "tx-10")
        assertEquals(
            "Items have missing or duplicate identities",
            BackupValidator.validate(base.copy(transactions = base.transactions + first + second)),
        )
    }

    @Test
    fun `a line amount of zero or less is refused`() {
        assertEquals(
            "Expense 9: Each item must have an amount",
            validate(withLinesTx(listOf(line(1, "line-1", 1_000), line(2, "line-2", 0)), amount = 1_000)),
        )
        // A line above the total can't be balanced by a negative one.
        assertEquals(
            "Expense 9: The items don't add up to the amount",
            validate(withLinesTx(listOf(line(1, "line-1", 1_100), line(2, "line-2", -100)), amount = 1_000)),
        )
    }

    @Test
    fun `more lines than the limit are refused, so their sum can never overflow`() {
        val many = (1..ExpenseLineRules.MAX_LINES + 1).map { line(it.toLong(), "line-$it", 1) }
        assertEquals("Expense 9: Too many items", validate(withLinesTx(many, amount = many.size.toLong())))
    }

    @Test
    fun `lines on an expense from a bill are refused`() {
        val base = validFile().copy(bills = listOf(linkBill(isPrivate = false)))
        val tx = withLinesTx(twoLines).copy(billId = 1)
        assertEquals(
            "Expense 9: An expense from a bill can't have items",
            BackupValidator.validate(base.copy(transactions = base.transactions + tx)),
        )
    }

    @Test
    fun `a line with a unit but no quantity is refused`() {
        val bad = listOf(line(1, "line-1", 600).copy(unit = "KG"), line(2, "line-2", 400))
        assertEquals("Expense 9: Enter a quantity for the unit", validate(withLinesTx(bad)))
    }
}
