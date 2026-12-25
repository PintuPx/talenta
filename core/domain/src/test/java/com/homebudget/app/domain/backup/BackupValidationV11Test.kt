package com.homebudget.app.domain.backup

import com.homebudget.app.domain.finance.CardPaymentType
import com.homebudget.app.domain.inventory.ForecastRules
import com.homebudget.app.domain.inventory.InventoryRules
import com.homebudget.app.domain.model.PaymentMethodType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Format 11: household stock, shopping list, Track stock, card payment type, reminders, payment methods and purposes.
 * Each refusal asserts its exact message, so the check that fired is the one meant. Made-up data only.
 */
class BackupValidationV11Test {

    private fun baseFile() = BackupFile(
        exportedAtEpochMillis = 1L,
        currencyCode = "INR",
        accounts = listOf(
            account(1, "Cash", "CASH"),
            account(2, "Card", "CREDIT_CARD"),
            account(3, "Own cash", "CASH", isPrivate = true),
            account(4, "Fund", "INVESTMENT"),
            account(5, "Old", "CASH", archived = true),
            account(6, "Bank", "SAVINGS"),
        ),
        categories = listOf(
            BackupCategory(10, "Food", "EXPENSE", "dining", 0xFF000000, 0, true, 1, 1, uid = "cat-10"),
            BackupCategory(20, "Salary", "INCOME", "salary", 0xFF000000, 0, true, 1, 1, uid = "cat-20"),
        ),
        transactions = emptyList(),
    )

    private fun account(id: Long, name: String, type: String, isPrivate: Boolean = false, archived: Boolean = false) =
        BackupAccount(id, name, type, 0, true, archived, id.toInt(), 1, 1, uid = "acc-$id", isPrivate = isPrivate)

    private fun refusal(f: BackupFile, expected: String) = assertEquals(expected, BackupValidator.validate(f))

    private fun accepted(f: BackupFile) = assertNull(BackupValidator.validate(f))

    // ---- builders ----

    private fun item(
        id: Long = 1, uid: String = "item-$id", name: String = "Rice", nameKey: String = "rice $id", unit: String = "KG",
        isPrivate: Boolean = false,
    ) = BackupStockItem(id = id, uid = uid, name = name, nameKey = nameKey, unit = unit, isPrivate = isPrivate, createdAt = 1, updatedAt = 1)

    private fun withItems(vararg items: BackupStockItem) = baseFile().copy(stockItems = items.toList())

    private fun use(id: Long = 1, itemId: Long = 1, from: String = "2026-11-01", quantity: Long = 500, unit: String = "G", days: Int = 1, isPrivate: Boolean = false) =
        BackupStockUse(id, itemId, from, quantity, unit, days, isPrivate)

    private fun event(
        id: Long = 1, uid: String = "event-$id", itemId: Long = 1, kind: String = "COUNT", quantity: Long = 10_000,
        unit: String = "KG", at: String = "2026-11-01T10:15", isPrivate: Boolean = false,
    ) = BackupStockEvent(id, uid, itemId, kind, quantity, unit, at, isPrivate)

    private fun entry(id: Long = 1, uid: String = "list-$id", name: String = "Rice", isPrivate: Boolean = false) =
        BackupShoppingItem(id = id, uid = uid, name = name, priority = "NEEDED", isPrivate = isPrivate, createdAt = 1, updatedAt = 1)

    private fun expense(
        id: Long = 1, type: String = "EXPENSE", account: Long = 1, category: Long? = 10, isPrivate: Boolean = false,
        refund: Boolean = false, methodId: Long? = null, purposeId: Long? = null, billId: Long? = null,
        toAccount: Long? = null, lines: List<BackupExpenseLine> = emptyList(),
    ) = BackupTransaction(
        id, type, 1_000, account, toAccountId = toAccount, categoryId = category, isRefund = refund,
        occurredAtIso = "2026-11-02T10:00:00", createdAt = 1, updatedAt = 1, uid = "tx-$id", isPrivate = isPrivate,
        billId = billId, lines = lines, paymentMethodId = methodId, purposeId = purposeId,
    )

    private fun bill(
        isPrivate: Boolean = false, methodId: Long? = null, purposeId: Long? = null, status: String = "DRAFT",
        account: Long = 1,
    ) = BackupBill(
        1, "Sample shop", "2026-11-02T10:00:00", accountId = account, status = status, createdAt = 1, updatedAt = 1,
        uid = "bill-1", isPrivate = isPrivate, paymentMethodId = methodId, purposeId = purposeId,
    )

    private fun method(
        id: Long = 1, uid: String = "method-$id", name: String = "Phone pay", type: String = "UPI",
        active: Boolean = true, isPrivate: Boolean = false,
    ) = BackupPaymentMethod(id, uid, name, type, active, 0, isPrivate, 1, 1)

    private fun link(id: Long = 1, methodId: Long = 1, accountId: Long = 1, isDefault: Boolean = false) =
        BackupPaymentMethodAccount(id, methodId, accountId, isDefault)

    private fun purpose(id: Long = 1, uid: String = "purpose-$id", name: String = "Trip", active: Boolean = true, isPrivate: Boolean = false) =
        BackupPurpose(id, uid, name, active, isPrivate, 1, 1)

    // ---- Track stock and member order ----

    @Test
    fun `track stock is accepted on an expense category only`() {
        val base = baseFile()
        fun with(categoryId: Long, value: Boolean?) =
            base.copy(categories = base.categories.map { if (it.id == categoryId) it.copy(trackStock = value) else it })

        accepted(with(10, true))
        accepted(with(10, false))
        accepted(with(20, null))
        for (value in listOf(true, false)) {
            refusal(with(20, value), "Category 20 tracks stock but is not an expense category")
        }
    }

    // ---- stock items ----

    @Test
    fun `a stock item needs a unique id and identity and a name of up to 80 characters`() {
        refusal(withItems(item(0)), "Duplicate or invalid stock item id 0")
        refusal(withItems(item(1), item(1, uid = "item-b", nameKey = "other")), "Duplicate or invalid stock item id 1")
        refusal(withItems(item(1, uid = " ")), "Stock item 1 has a missing or duplicate identity")
        refusal(withItems(item(1), item(2, uid = "item-1")), "Stock item 2 has a missing or duplicate identity")
        refusal(withItems(item(name = "  ")), "Stock item 1 has an invalid name")
        refusal(withItems(item(name = "n".repeat(81))), "Stock item 1 has an invalid name")
        accepted(withItems(item(name = "n".repeat(80))))
    }

    @Test
    fun `a name key is present and unique in its space`() {
        val message = "Stock item 1 has a missing or duplicate name key"
        refusal(withItems(item(nameKey = "")), message)
        refusal(withItems(item(1, nameKey = "rice"), item(2, nameKey = "rice")), "Stock item 2 has a missing or duplicate name key")
        accepted(withItems(item(1, nameKey = "rice"), item(2, nameKey = "rice", isPrivate = true)))
    }

    @Test
    fun `a name key that differs from the name is accepted`() {
        accepted(withItems(item(name = "Rice", nameKey = "something else entirely")))
    }

    @Test
    fun `unit and pack size of a stock item are checked`() {
        val pack = "Stock item 1 has an invalid pack size"
        refusal(withItems(item(unit = "BAG")), "Stock item 1 has an unknown unit")
        refusal(withItems(item().copy(packMilli = 500_000)), pack)
        refusal(withItems(item().copy(packUnit = "G")), pack)
        refusal(withItems(item().copy(packMilli = 0, packUnit = "G")), pack)
        refusal(withItems(item().copy(packMilli = 500_000, packUnit = "PACK")), pack)
        refusal(withItems(item().copy(packMilli = 500_000, packUnit = "BAG")), pack)
        accepted(withItems(item(unit = "PACK").copy(packMilli = 500_000, packUnit = "G")))
    }

    @Test
    fun `low level, keep days and note of a stock item have bounds`() {
        val low = "Stock item 1 has an invalid low level"
        refusal(withItems(item().copy(lowStockMilli = -1)), low)
        refusal(withItems(item().copy(lowStockMilli = InventoryRules.MAX_QUANTITY_MILLI + 1)), low)
        accepted(withItems(item().copy(lowStockMilli = 0)))
        accepted(withItems(item().copy(lowStockMilli = InventoryRules.MAX_QUANTITY_MILLI)))

        val keep = "Stock item 1 has invalid keep days"
        refusal(withItems(item().copy(keepDays = 0)), keep)
        refusal(withItems(item().copy(keepDays = 3_651)), keep)
        accepted(withItems(item().copy(keepDays = 1)))
        accepted(withItems(item().copy(keepDays = 3_650)))
        assertEquals(3_650, ForecastRules.MAX_DAYS)

        refusal(withItems(item().copy(note = "n".repeat(201))), "Stock item 1 has a note that is too long")
        accepted(withItems(item().copy(note = "n".repeat(200))))
    }

    @Test
    fun `an item without a category and one with an expense category are accepted`() {
        accepted(withItems(item()))
        accepted(withItems(item().copy(categoryId = 10)))
        val message = "Stock item 1 refers to a missing or non-expense category"
        refusal(withItems(item().copy(categoryId = 20)), message)
        refusal(withItems(item().copy(categoryId = 99)), message)
    }

    @Test
    fun `a merge target is a known item of the same space without a loop`() {
        refusal(withItems(item(1).copy(mergedInto = 9)), "Stock item 1 is merged into a missing item")
        refusal(withItems(item(1).copy(mergedInto = 2), item(2, isPrivate = true)), "Stock item 1 is merged into an item of another space")
        refusal(withItems(item(1).copy(mergedInto = 1)), "Stock item 1 is merged into itself")
        refusal(withItems(item(1).copy(mergedInto = 2), item(2).copy(mergedInto = 1)), "Stock item 1 is merged into itself")
        accepted(withItems(item(1).copy(mergedInto = 2), item(2).copy(mergedInto = 3), item(3)))
    }

    // ---- use, aliases, not-stock names, events ----

    @Test
    fun `stock use is checked against its item`() {
        val base = withItems(item(1))
        fun with(vararg use: BackupStockUse) = base.copy(stockUse = use.toList())

        accepted(with(use(1), use(2, from = "2026-12-01")))
        accepted(with(use(quantity = 0)))
        accepted(with(use(days = 3_650)))
        refusal(with(use(0)), "Duplicate or invalid stock use id 0")
        refusal(with(use(1), use(1, from = "2026-12-01")), "Duplicate or invalid stock use id 1")
        refusal(with(use(itemId = 9)), "Stock use 1 refers to a missing stock item")
        refusal(with(use(isPrivate = true)), "Stock use 1 is in another space than its stock item")
        refusal(with(use(from = "01/11/2026")), "Stock use 1 has an invalid date")
        refusal(with(use(1), use(2)), "Stock use 2 repeats the date of another one")
        refusal(with(use(unit = "BAG")), "Stock use 1 has an unknown unit")
        refusal(with(use(quantity = -1)), "Stock use 1 has an invalid quantity")
        refusal(with(use(days = 0)), "Stock use 1 has an invalid number of days")
        refusal(with(use(days = 3_651)), "Stock use 1 has an invalid number of days")
    }

    @Test
    fun `aliases are unique in a space and belong to an item of that space`() {
        val base = withItems(item(1), item(2, isPrivate = true))
        fun with(vararg aliases: BackupItemAlias) = base.copy(itemAliases = aliases.toList())

        accepted(with(BackupItemAlias(1, "chawal", 1), BackupItemAlias(2, "chawal", 2, isPrivate = true)))
        refusal(with(BackupItemAlias(0, "a", 1)), "Duplicate or invalid item alias id 0")
        refusal(with(BackupItemAlias(1, "a", 1), BackupItemAlias(1, "b", 1)), "Duplicate or invalid item alias id 1")
        refusal(with(BackupItemAlias(1, "a", 9)), "Item alias 1 refers to a missing stock item")
        refusal(with(BackupItemAlias(1, "a", 1, isPrivate = true)), "Item alias 1 is in another space than its stock item")
        refusal(with(BackupItemAlias(1, "a", 1), BackupItemAlias(2, "a", 1)), "Item alias 2 repeats another one")
    }

    @Test
    fun `a not-stock name is listed once in a space`() {
        val base = baseFile()
        accepted(base.copy(notStockNames = listOf(BackupNotStockName("parking"), BackupNotStockName("parking", isPrivate = true))))
        refusal(
            base.copy(notStockNames = listOf(BackupNotStockName("parking"), BackupNotStockName("parking"))),
            "A name marked as not a stock item is listed twice",
        )
    }

    @Test
    fun `stock events are checked by kind`() {
        val base = withItems(item(1))
        fun with(vararg events: BackupStockEvent) = base.copy(stockEvents = events.toList())

        // Two events of the same minute, and a count that found nothing.
        accepted(with(event(1), event(2, kind = "WASTED", quantity = 500, unit = "G")))
        accepted(with(event(quantity = 0)))
        accepted(with(event(kind = "RETURNED", quantity = 1)))
        refusal(with(event(0)), "Duplicate or invalid stock event id 0")
        refusal(with(event(1), event(1, uid = "event-b")), "Duplicate or invalid stock event id 1")
        refusal(with(event(uid = "")), "Stock event 1 has a missing or duplicate identity")
        refusal(with(event(1), event(2, uid = "event-1")), "Stock event 2 has a missing or duplicate identity")
        refusal(with(event(itemId = 9)), "Stock event 1 refers to a missing stock item")
        refusal(with(event(isPrivate = true)), "Stock event 1 is in another space than its stock item")
        refusal(with(event(kind = "EATEN")), "Stock event 1 has an unknown kind")
        val quantity = "Stock event 1 has an invalid quantity"
        refusal(with(event(quantity = -1)), quantity)
        refusal(with(event(kind = "WASTED", quantity = 0)), quantity)
        refusal(with(event(kind = "RETURNED", quantity = 0)), quantity)
        refusal(with(event(unit = "BAG")), "Stock event 1 has an unknown unit")
        refusal(with(event(at = "2026-11-01")), "Stock event 1 has an invalid date")
    }

    // ---- shopping list ----

    @Test
    fun `a shopping entry needs an identity, a name and a known priority`() {
        fun with(vararg entries: BackupShoppingItem) = baseFile().copy(shoppingItems = entries.toList())

        // No quantity, and two entries without a stock item.
        accepted(with(entry(1), entry(2)))
        accepted(with(entry(name = "n".repeat(80))))
        accepted(with(entry().copy(categoryId = 10, buyBy = "2026-12-21", quantityMilli = 5_000, unit = "KG")))
        accepted(with(entry().copy(quantityMilli = 5_000)))
        refusal(with(entry(0)), "Duplicate or invalid shopping list item id 0")
        refusal(with(entry(1), entry(1, uid = "list-b")), "Duplicate or invalid shopping list item id 1")
        refusal(with(entry(uid = "")), "Shopping list item 1 has a missing or duplicate identity")
        refusal(with(entry(1), entry(2, uid = "list-1")), "Shopping list item 2 has a missing or duplicate identity")
        refusal(with(entry(name = " ")), "Shopping list item 1 has an invalid name")
        refusal(with(entry(name = "n".repeat(81))), "Shopping list item 1 has an invalid name")
        refusal(with(entry().copy(quantityMilli = 0)), "Shopping list item 1 has an invalid quantity")
        refusal(with(entry().copy(unit = "KG")), "Shopping list item 1 has an invalid unit")
        refusal(with(entry().copy(quantityMilli = 1, unit = "BAG")), "Shopping list item 1 has an invalid unit")
        refusal(with(entry().copy(priority = "SOMEDAY")), "Shopping list item 1 has an unknown priority")
        refusal(with(entry().copy(categoryId = 99)), "Shopping list item 1 refers to a missing category")
        refusal(with(entry().copy(buyBy = "soon")), "Shopping list item 1 has an invalid date")
    }

    @Test
    fun `a shopping entry links a stock item of its space once`() {
        val base = withItems(item(1))
        fun with(vararg entries: BackupShoppingItem) = base.copy(shoppingItems = entries.toList())

        accepted(with(entry().copy(stockItemId = 1)))
        refusal(with(entry().copy(stockItemId = 9)), "Shopping list item 1 refers to a missing stock item")
        refusal(with(entry(isPrivate = true).copy(stockItemId = 1)), "Shopping list item 1 refers to a stock item of another space")
        refusal(
            with(entry(1).copy(stockItemId = 1), entry(2).copy(stockItemId = 1)),
            "Shopping list item 2 lists a stock item that is already listed",
        )
    }

    // ---- item lines ----

    private fun line(itemId: Long? = null, picked: Boolean = false, packMilli: Long? = null, packUnit: String? = null) =
        BackupExpenseLine(
            id = 1, uid = "line-1", position = 0, item = "Item", categoryId = 10, amount = 1_000,
            stockItemId = itemId, stockPicked = picked, packMilli = packMilli, packUnit = packUnit,
        )

    private fun withLine(line: BackupExpenseLine, base: BackupFile = withItems(item(1), item(2, isPrivate = true))) =
        base.copy(transactions = listOf(expense(category = null, lines = listOf(line))))

    private fun withBillItem(line: BackupExpenseLine) = withItems(item(1), item(2, isPrivate = true)).copy(
        bills = listOf(bill()),
        billItems = listOf(
            BackupBillItem(
                1, 1, 0, "Item", 1_000, categoryId = 10, uid = "bill-item-1", stockItemId = line.stockItemId,
                stockPicked = line.stockPicked, packMilli = line.packMilli, packUnit = line.packUnit,
            ),
        ),
    )

    @Test
    fun `an expense line links a stock item of its space, and may be picked without one`() {
        accepted(withLine(line(itemId = 1, packMilli = 500_000, packUnit = "G")))
        accepted(withLine(line(itemId = 1, picked = true)))
        accepted(withLine(line(picked = true)))
        refusal(withLine(line(itemId = 9)), "Item 1 refers to a missing stock item")
        refusal(withLine(line(itemId = 2)), "Item 1 refers to a stock item of another space")
        refusal(withLine(line(packMilli = 500_000)), "Item 1 has an invalid pack size")
        refusal(withLine(line(packMilli = 0, packUnit = "G")), "Item 1 has an invalid pack size")
        refusal(withLine(line(packMilli = 1_000, packUnit = "PACK")), "Item 1 has an invalid pack size")
    }

    @Test
    fun `a bill line links a stock item of its bill's space, and may be picked without one`() {
        accepted(withBillItem(line(itemId = 1, packMilli = 500_000, packUnit = "G")))
        accepted(withBillItem(line(picked = true)))
        refusal(withBillItem(line(itemId = 9)), "Bill item 1 refers to a missing stock item")
        refusal(withBillItem(line(itemId = 2)), "Bill item 1 refers to a stock item of another space")
        refusal(withBillItem(line(packUnit = "G")), "Bill item 1 has an invalid pack size")
    }

    @Test
    fun `a line may link an archived item and a merged item`() {
        val archived = withItems(item(1).copy(active = false))
        accepted(withLine(line(itemId = 1), archived))
        val merged = withItems(item(1).copy(active = false, mergedInto = 2), item(2))
        accepted(withLine(line(itemId = 1), merged))
    }

    @Test
    fun `stock quantities and pack sizes go up to the quantity maximum`() {
        val max = InventoryRules.MAX_QUANTITY_MILLI
        fun files(q: Long) = listOf(
            withItems(item()).copy(stockUse = listOf(use(quantity = q))) to "Stock use 1 has an invalid quantity",
            withItems(item()).copy(stockEvents = listOf(event(quantity = q))) to "Stock event 1 has an invalid quantity",
            baseFile().copy(shoppingItems = listOf(entry().copy(quantityMilli = q))) to
                "Shopping list item 1 has an invalid quantity",
            withItems(item().copy(packMilli = q, packUnit = "G")) to "Stock item 1 has an invalid pack size",
            withLine(line(packMilli = q, packUnit = "G")) to "Item 1 has an invalid pack size",
            withBillItem(line(packMilli = q, packUnit = "G")) to "Bill item 1 has an invalid pack size",
        )

        files(max).forEach { accepted(it.first) }
        files(max + 1).forEach { refusal(it.first, it.second) }
    }

    // ---- card payment type and reminder days ----

    private fun version(
        type: String = "TRANSFER", amountMode: String = "VARIABLE", amount: Long? = null, to: Long? = 2,
        category: Long? = null, paymentType: String? = null, reminderDays: Int? = null, billOffsetDays: Int? = null,
        frequency: String = "MONTHLY",
    ) = BackupRuleVersion(
        id = 1, uid = "ver-1", effectiveFromCycle = 0, type = type, amountMode = amountMode, amount = amount,
        accountId = 1, toAccountId = to, categoryId = category, frequency = frequency, interval = 1,
        startAt = "2026-11-01T09:00", billOffsetDays = billOffsetDays, anchorCycle = 0, createdAt = 1,
        cardPaymentType = paymentType, reminderDays = reminderDays,
    )

    private fun rule(version: BackupRuleVersion = version(), tracked: Int = 0, deletedAt: Long? = null, endCycle: Int? = null) =
        BackupRecurringRule(
            id = 1, createdAt = 1, updatedAt = 1, uid = "rule-1", executionMode = "ASK", trackedFromCycle = tracked,
            deletedAt = deletedAt, endCycle = endCycle, versions = listOf(version),
        )

    private fun withRule(rule: BackupRecurringRule) = baseFile().copy(recurringRules = listOf(rule))

    @Test
    fun `a payment type is accepted only on a card payment that changes each time`() {
        for (value in CardPaymentType.entries) accepted(withRule(rule(version(paymentType = value.name))))
        accepted(withRule(rule(version(paymentType = null))))
        refusal(withRule(rule(version(paymentType = "HALF"))), "Repeating transaction 1 has an unknown payment type")

        val message = "Repeating transaction 1 has a payment type but is not a card payment that changes each time"
        refusal(withRule(rule(version(amountMode = "FIXED", amount = 5, paymentType = "STATEMENT_DUE"))), message)
        refusal(withRule(rule(version(to = 6, paymentType = "STATEMENT_DUE"))), message)
        refusal(withRule(rule(version(type = "EXPENSE", to = null, category = 10, paymentType = "STATEMENT_DUE"))), message)
    }

    @Test
    fun `reminder days are off, 0, 1, 3 or 7`() {
        for (days in listOf(null, 0, 1, 3, 7)) accepted(withRule(rule(version(reminderDays = days))))
        for (days in listOf(-1, 2, 14)) {
            refusal(withRule(rule(version(reminderDays = days))), "Repeating transaction 1 has an invalid reminder")
        }
    }

    // ---- reminder records ----

    private fun reminder(
        id: Long = 1, uid: String = "rem-$id", ruleId: Long = 1, cycle: Int = 0, kind: String = "DUE_DATE",
        state: String = "DELIVERED", fireOn: String = "2026-10-29", deliveredOn: String? = "2026-10-29",
    ) = BackupReminderOccurrence(id, uid, ruleId, cycle, kind, state, fireOn, deliveredOn, 1, 1)

    private fun withReminders(vararg reminders: BackupReminderOccurrence, rule: BackupRecurringRule = rule()) =
        withRule(rule).copy(reminderOccurrences = reminders.toList())

    @Test
    fun `reminder records with every state and both kinds are accepted`() {
        accepted(
            withReminders(
                reminder(1),
                reminder(2, kind = "BILL_DATE"),
                reminder(3, cycle = 1, state = "SNOOZED", deliveredOn = null),
                reminder(4, cycle = 2, state = "CANCELLED", deliveredOn = null),
                reminder(5, cycle = 3, state = "SKIPPED_ON_RESTORE", deliveredOn = null),
            ),
        )
    }

    @Test
    fun `a reminder record is checked for its rule, identity, values and dates`() {
        refusal(withReminders(reminder(ruleId = 9)), "Reminder 1 refers to a missing repeating transaction")
        refusal(withReminders(reminder(0)), "Duplicate or invalid reminder id 0")
        refusal(withReminders(reminder(1), reminder(1, uid = "rem-b", cycle = 1)), "Duplicate or invalid reminder id 1")
        refusal(withReminders(reminder(uid = "")), "Reminder 1 has a missing or duplicate identity")
        refusal(withReminders(reminder(1), reminder(2, uid = "rem-1", cycle = 1)), "Reminder 2 has a missing or duplicate identity")
        refusal(
            withReminders(reminder(cycle = 1), rule = rule(tracked = 2)),
            "Reminder 1 belongs to a cycle its repeating transaction does not have",
        )
        // So far ahead that its date is past the last year a date can hold.
        refusal(
            withReminders(reminder(cycle = Int.MAX_VALUE), rule = rule(version(frequency = "YEARLY"))),
            "Reminder 1 belongs to a cycle without a date",
        )
        refusal(withReminders(reminder(kind = "OVERDUE")), "Reminder 1 has an unknown kind")
        refusal(withReminders(reminder(state = "SENT")), "Reminder 1 has an unknown state")
        refusal(withReminders(reminder(1), reminder(2)), "Reminder 2 repeats another one")
        refusal(withReminders(reminder(fireOn = "soon")), "Reminder 1 has an invalid date")
        refusal(withReminders(reminder(deliveredOn = "yesterday")), "Reminder 1 has an invalid date")
        refusal(withReminders(reminder(deliveredOn = null)), "Reminder 1 was delivered but has no delivery date")
    }

    @Test
    fun `a record past the end of a deleted rule stays valid in every state`() {
        val deleted = rule(version(reminderDays = 3), deletedAt = 5, endCycle = 5)
        for (state in listOf("DELIVERED", "SNOOZED", "CANCELLED", "SKIPPED_ON_RESTORE")) {
            accepted(withReminders(reminder(cycle = 5, state = state), rule = deleted))
        }
    }

    @Test
    fun `a record stays valid when its rule has reminders off and no bill date`() {
        accepted(withReminders(reminder(kind = "BILL_DATE"), rule = rule(version(reminderDays = null, billOffsetDays = null))))
    }

    // ---- payment methods ----

    private fun withMethods(vararg methods: BackupPaymentMethod) = baseFile().copy(paymentMethods = methods.toList())

    private fun withLinks(vararg links: BackupPaymentMethodAccount, methods: List<BackupPaymentMethod> = listOf(method(1), method(2))) =
        baseFile().copy(paymentMethods = methods, paymentMethodAccounts = links.toList())

    @Test
    fun `a payment method needs an identity, a name of up to 60 characters and a known type`() {
        for (type in PaymentMethodType.entries) accepted(withMethods(method(type = type.name)))
        accepted(withMethods(method(name = "n".repeat(60))))
        // Two methods with one name, and a method with no link.
        accepted(withMethods(method(1), method(2)))
        refusal(withMethods(method(0)), "Duplicate or invalid payment method id 0")
        refusal(withMethods(method(1), method(1, uid = "method-b")), "Duplicate or invalid payment method id 1")
        refusal(withMethods(method(uid = "")), "Payment method 1 has a missing or duplicate identity")
        refusal(withMethods(method(1), method(2, uid = "method-1")), "Payment method 2 has a missing or duplicate identity")
        refusal(withMethods(method(name = " ")), "Payment method 1 has an invalid name")
        refusal(withMethods(method(name = "n".repeat(61))), "Payment method 1 has an invalid name")
        refusal(withMethods(method(type = "BARTER")), "Payment method 1 has an unknown type")
    }

    @Test
    fun `a method link joins a known method and account of one space, never an investment account`() {
        accepted(withLinks(link(1, accountId = 1), link(2, accountId = 6, isDefault = true)))
        refusal(withLinks(link(0)), "Duplicate or invalid payment method link id 0")
        refusal(withLinks(link(1), link(1, accountId = 6)), "Duplicate or invalid payment method link id 1")
        refusal(withLinks(link(methodId = 9)), "Payment method link 1 refers to a missing payment method")
        refusal(withLinks(link(accountId = 99)), "Payment method link 1 refers to a missing account")
        refusal(withLinks(link(accountId = 3)), "Payment method link 1 uses an account of another space")
        refusal(withLinks(link(accountId = 4)), "Payment method link 1 uses an investment account")
        refusal(withLinks(link(1), link(2)), "Payment method link 2 repeats another one")
        accepted(withLinks(link(accountId = 3), methods = listOf(method(isPrivate = true))))
    }

    @Test
    fun `one method may be the default of two accounts but an account has one default`() {
        accepted(withLinks(link(1, 1, 1, isDefault = true), link(2, 1, 6, isDefault = true)))
        accepted(withLinks(link(1, 1, 1, isDefault = true), link(2, 2, 1)))
        refusal(
            withLinks(link(1, 1, 1, isDefault = true), link(2, 2, 1, isDefault = true)),
            "Payment method link 2 is a second default for its account",
        )
    }

    @Test
    fun `a default on an inactive method or an archived account is accepted`() {
        accepted(withLinks(link(isDefault = true), methods = listOf(method(active = false))))
        accepted(withLinks(link(accountId = 5, isDefault = true)))
    }

    // ---- method and purpose on entries ----

    private fun withChoices(vararg txs: BackupTransaction) = baseFile().copy(
        paymentMethods = listOf(method(1), method(2, isPrivate = true)),
        purposes = listOf(purpose(1), purpose(2, isPrivate = true)),
        transactions = txs.toList(),
    )

    @Test
    fun `an expense and a refund may have a method and a purpose`() {
        accepted(withChoices(expense(methodId = 1, purposeId = 1), expense(2, refund = true, methodId = 1, purposeId = 1)))
    }

    @Test
    fun `income and transfers have no method or purpose`() {
        val message = "Transaction 1 is not an expense and cannot have a payment method or purpose"
        refusal(withChoices(expense(type = "INCOME", category = 20, methodId = 1)), message)
        refusal(withChoices(expense(type = "INCOME", category = 20, purposeId = 1)), message)
        refusal(withChoices(expense(type = "TRANSFER", category = null, toAccount = 6, methodId = 1)), message)
        refusal(withChoices(expense(type = "TRANSFER", category = null, toAccount = 6, purposeId = 1)), message)
    }

    @Test
    fun `an unknown or private choice is refused on a shared expense`() {
        refusal(withChoices(expense(methodId = 9)), "Transaction 1 refers to a missing payment method")
        refusal(withChoices(expense(purposeId = 9)), "Transaction 1 refers to a missing purpose")
        refusal(withChoices(expense(methodId = 2)), "Transaction 1 is shared but uses a private payment method")
        refusal(withChoices(expense(purposeId = 2)), "Transaction 1 is shared but uses a private purpose")
        // A private entry may hold a shared one because it was moved.
        accepted(withChoices(expense(account = 3, isPrivate = true, methodId = 1, purposeId = 1)))
        accepted(withChoices(expense(account = 3, isPrivate = true, methodId = 2, purposeId = 2)))
    }

    @Test
    fun `the choices of a bill are checked like those of an expense`() {
        val base = withChoices()
        fun with(bill: BackupBill) = base.copy(bills = listOf(bill))

        accepted(with(bill(methodId = 1, purposeId = 1)))
        refusal(with(bill(methodId = 9)), "Bill 1 refers to a missing payment method")
        refusal(with(bill(purposeId = 9)), "Bill 1 refers to a missing purpose")
        refusal(with(bill(methodId = 2)), "Bill 1 is shared but uses a private payment method")
        refusal(with(bill(purposeId = 2)), "Bill 1 is shared but uses a private purpose")
        accepted(with(bill(isPrivate = true, methodId = 2, purposeId = 2, account = 3)))
    }

    @Test
    fun `an old expense may keep an inactive method or purpose, or a method no longer linked`() {
        accepted(
            baseFile().copy(
                paymentMethods = listOf(method(active = false)),
                purposes = listOf(purpose(active = false)),
                transactions = listOf(expense(methodId = 1, purposeId = 1)),
            ),
        )
        // The method is linked to another account than the one the expense was paid from.
        accepted(
            withLinks(link(accountId = 6)).copy(transactions = listOf(expense(account = 1, methodId = 1))),
        )
    }

    @Test
    fun `a bill typed by hand may have an expense with another purpose`() {
        val base = baseFile().copy(
            purposes = listOf(purpose(1), purpose(2, name = "Home")),
            bills = listOf(bill(purposeId = 1, status = "POSTED")),
        )

        accepted(base.copy(transactions = listOf(expense(billId = 1, purposeId = 2))))
    }

    // ---- purposes ----

    @Test
    fun `a purpose needs an identity and a name of up to 60 characters`() {
        fun with(vararg purposes: BackupPurpose) = baseFile().copy(purposes = purposes.toList())

        accepted(with(purpose(name = "n".repeat(60))))
        // Two purposes with the same name.
        accepted(with(purpose(1), purpose(2)))
        refusal(with(purpose(0)), "Duplicate or invalid purpose id 0")
        refusal(with(purpose(1), purpose(1, uid = "purpose-b")), "Duplicate or invalid purpose id 1")
        refusal(with(purpose(uid = "")), "Purpose 1 has a missing or duplicate identity")
        refusal(with(purpose(1), purpose(2, uid = "purpose-1")), "Purpose 2 has a missing or duplicate identity")
        refusal(with(purpose(name = " ")), "Purpose 1 has an invalid name")
        refusal(with(purpose(name = "n".repeat(61))), "Purpose 1 has an invalid name")
    }

    // ---- limits of the new lists ----

    @Test
    fun `ids of every new list have the same upper limit`() {
        val big = BackupLimits.MAX_ID + 1
        val base = baseFile()
        val files = listOf(
            base.copy(stockItems = listOf(item(big))),
            base.copy(stockUse = listOf(use(big))),
            base.copy(itemAliases = listOf(BackupItemAlias(big, "a", 1))),
            base.copy(stockEvents = listOf(event(big))),
            base.copy(shoppingItems = listOf(entry(big))),
            base.copy(paymentMethods = listOf(method(big))),
            base.copy(paymentMethodAccounts = listOf(link(big))),
            base.copy(purposes = listOf(purpose(big))),
            base.copy(reminderOccurrences = listOf(reminder(big))),
        )
        for (f in files) refusal(f, "The backup has an invalid row id")
    }

    @Test
    fun `texts of the new lists have length limits`() {
        val long = "x".repeat(BackupLimits.MAX_SHORT_TEXT + 1)
        val base = baseFile()
        refusal(base.copy(stockItems = listOf(item(nameKey = long))), "A stock item has text that is too long")
        refusal(base.copy(itemAliases = listOf(BackupItemAlias(1, long, 1))), "A stock record has text that is too long")
        refusal(base.copy(notStockNames = listOf(BackupNotStockName(long))), "A stock record has text that is too long")
        refusal(base.copy(shoppingItems = listOf(entry(uid = long))), "A shopping list item has text that is too long")
        refusal(base.copy(paymentMethods = listOf(method(uid = long))), "A payment method has text that is too long")
        refusal(base.copy(purposes = listOf(purpose(uid = long))), "A purpose has text that is too long")
        refusal(base.copy(reminderOccurrences = listOf(reminder(uid = long))), "A reminder has text that is too long")
        refusal(withRule(rule(version(paymentType = long))), "A repeating transaction has text that is too long")
    }
}
