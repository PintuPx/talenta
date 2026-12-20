package com.homebudget.app.domain.backup

import com.homebudget.app.domain.money.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Format 10 (0.5.0 Batch A, A4.2): one test per refusal of the validator for card fields, repeating rules (versions,
 * cycles, pauses), rule people and the transaction cycle. Each refusal asserts its exact message, so the check that
 * fired is the one meant. Made-up data only.
 */
class BackupValidationV10Test {

    private fun baseFile() = BackupFile(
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
        ),
    )

    private fun refusal(f: BackupFile, expected: String) = assertEquals(expected, BackupValidator.validate(f))

    private fun accepted(f: BackupFile) = assertNull(BackupValidator.validate(f))

    // ---- builders ----

    private fun ruleVersion(
        id: Long = 1, uid: String = "ver-$id", effectiveFrom: Int = 0, anchor: Int = 0, type: String = "EXPENSE",
        amountMode: String = "FIXED", amount: Long? = 5, accountId: Long = 1, toAccountId: Long? = null,
        categoryId: Long? = 10, isRefund: Boolean = false, note: String = "", frequency: String = "MONTHLY",
        interval: Int = 1, startAt: String = "2026-11-01T09:00", billOffsetDays: Int? = null,
    ) = BackupRuleVersion(
        id = id, uid = uid, effectiveFromCycle = effectiveFrom, type = type, amountMode = amountMode, amount = amount,
        accountId = accountId, toAccountId = toAccountId, categoryId = categoryId, isRefund = isRefund, note = note,
        frequency = frequency, interval = interval, startAt = startAt, billOffsetDays = billOffsetDays,
        anchorCycle = anchor, createdAt = 1,
    )

    private fun cycleOf(id: Long = 1, cycle: Int = 0, state: String = "RECORDED", uid: String = "cyc-$id") =
        BackupRuleCycle(id = id, uid = uid, cycle = cycle, state = state, createdAt = 1, updatedAt = 1)

    private fun pauseOf(id: Long = 1, from: Int = 0, to: Int? = null, uid: String = "pau-$id") =
        BackupRulePause(id = id, uid = uid, fromCycle = from, toCycle = to, pausedAt = 1, resumedAt = null)

    private fun ruleOf(
        id: Long = 1, uid: String = "rule-$id", isPrivate: Boolean = false, mode: String? = "ASK", tracked: Int = 0,
        deletedAt: Long? = null, endCycle: Int? = null, versions: List<BackupRuleVersion> = listOf(ruleVersion(id = id)),
        cycles: List<BackupRuleCycle> = emptyList(), pauses: List<BackupRulePause> = emptyList(),
    ) = BackupRecurringRule(
        id = id, createdAt = 1, updatedAt = 1, uid = uid, isPrivate = isPrivate, executionMode = mode,
        trackedFromCycle = tracked, deletedAt = deletedAt, endCycle = endCycle,
        versions = versions, cycles = cycles, pauses = pauses,
    )

    private fun withRules(vararg rules: BackupRecurringRule) = baseFile().copy(recurringRules = rules.toList())

    private fun withPrivateAccount(f: BackupFile) =
        f.copy(accounts = f.accounts + BackupAccount(3, "Hidden", "CASH", 0, true, false, 2, 1, 1, uid = "acc-3", isPrivate = true))

    private fun withCard(base: BackupFile = baseFile(), change: (BackupAccount) -> BackupAccount) =
        base.copy(accounts = base.accounts.map { if (it.id == 2L) change(it) else it })

    private val fullCard: (BackupAccount) -> BackupAccount = {
        it.copy(
            creditLimit = 500_000, balanceDate = "2026-10-01", statementDay = 5, paymentDueDays = 20,
            defaultPaymentAccountUid = "acc-1",
        )
    }

    private fun raisedTx(cycle: Int?, recurringId: Long? = 1, isPrivate: Boolean = false, id: Long = 9) = BackupTransaction(
        id, "EXPENSE", 5, 1, categoryId = 10, occurredAtIso = "2026-11-01T09:00:00", createdAt = 1, updatedAt = 1,
        uid = "tx-$id", recurringId = recurringId, recurringCycle = cycle, isPrivate = isPrivate,
    )

    private fun withRaised(rule: BackupRecurringRule, vararg txs: BackupTransaction): BackupFile {
        val base = baseFile().copy(recurringRules = listOf(rule))
        return base.copy(transactions = base.transactions + txs)
    }

    // ---- round trip ----

    @Test
    fun `a v10 file with a card, a rule with every part and a raised cycle round trips through the codec`() {
        val rule = ruleOf(
            versions = listOf(
                ruleVersion(id = 1, anchor = 0),
                ruleVersion(id = 2, effectiveFrom = 3, anchor = 3, startAt = "2027-06-01T09:00", amount = 9),
            ),
            cycles = listOf(cycleOf(1, cycle = 0, state = "RECORDED"), cycleOf(2, cycle = 1, state = "SKIPPED")),
            pauses = listOf(pauseOf(1, from = 4, to = 6), pauseOf(2, from = 8, to = null)),
        )
        val base = withCard(baseFile(), fullCard).copy(
            familyPeople = listOf(BackupFamilyPerson(1, "Person A", true, 1, 1, "per-1")),
            recurringRules = listOf(rule),
            recurringRuleMembers = listOf(BackupRecurringRuleMember(1, "mem-1", "rule-1", "per-1", false)),
        )
        val f = base.copy(transactions = base.transactions + raisedTx(0))
        assertEquals(BackupFile.CURRENT_FORMAT_VERSION, f.formatVersion)
        accepted(f)
        assertEquals(BackupDecodeResult.Valid(f), BackupCodec.decode(BackupCodec.encode(f), BackupValidator::validate))
    }

    // ---- accounts and cards ----

    @Test
    fun `a full card and a card with only a limit are accepted`() {
        accepted(withCard(change = fullCard))
        accepted(withCard { it.copy(creditLimit = 1) })
    }

    @Test
    fun `card fields on an account that is not a credit card are refused`() {
        val base = baseFile()
        refusal(
            base.copy(accounts = base.accounts.map { if (it.id == 1L) it.copy(creditLimit = 100) else it }),
            "Account 'Cash' has card details but is not a credit card",
        )
    }

    @Test
    fun `credit limit outside 1 to the maximum is refused`() {
        val message = "Card 'Card' has an invalid credit limit"
        refusal(withCard { it.copy(creditLimit = 0) }, message)
        refusal(withCard { it.copy(creditLimit = -5) }, message)
        refusal(withCard { it.copy(creditLimit = Money.MAX_AMOUNT + 1) }, message)
        accepted(withCard { it.copy(creditLimit = Money.MAX_AMOUNT) })
    }

    @Test
    fun `a balance date that is not a date is refused`() {
        refusal(withCard { it.copy(balanceDate = "01/10/2026") }, "Card 'Card' has an invalid balance date")
    }

    @Test
    fun `only one of statement day and payment due days is refused`() {
        val message = "Card 'Card' must have both a statement day and payment due days, or neither"
        refusal(withCard { it.copy(statementDay = 5) }, message)
        refusal(withCard { it.copy(paymentDueDays = 20) }, message)
    }

    @Test
    fun `statement day outside 1 to 31 and due days outside 0 to 60 are refused`() {
        refusal(withCard { it.copy(statementDay = 0, paymentDueDays = 5) }, "Card 'Card' has an invalid statement day")
        refusal(withCard { it.copy(statementDay = 32, paymentDueDays = 5) }, "Card 'Card' has an invalid statement day")
        refusal(withCard { it.copy(statementDay = 5, paymentDueDays = -1) }, "Card 'Card' has invalid payment due days")
        refusal(withCard { it.copy(statementDay = 5, paymentDueDays = 61) }, "Card 'Card' has invalid payment due days")
        accepted(withCard { it.copy(statementDay = 31, paymentDueDays = 0) })
        accepted(withCard { it.copy(statementDay = 1, paymentDueDays = 60) })
    }

    @Test
    fun `a default payment account that is missing, archived, investment, card or in another space is refused`() {
        val base = baseFile()
        val withExtra = base.copy(
            accounts = base.accounts + listOf(
                BackupAccount(5, "Old", "CASH", 0, true, true, 3, 1, 1, uid = "acc-5"),
                BackupAccount(6, "Fund", "INVESTMENT", 0, true, false, 4, 1, 1, uid = "acc-6"),
                BackupAccount(7, "Other card", "CREDIT_CARD", 0, true, false, 5, 1, 1, uid = "acc-7"),
                BackupAccount(8, "Hidden", "CASH", 0, true, false, 6, 1, 1, uid = "acc-8", isPrivate = true),
            ),
        )
        refusal(
            withCard(withExtra) { it.copy(defaultPaymentAccountUid = "acc-99") },
            "Card 'Card' has a default payment account that does not exist",
        )
        for (uid in listOf("acc-5", "acc-6", "acc-7", "acc-8")) {
            refusal(
                withCard(withExtra) { it.copy(defaultPaymentAccountUid = uid) },
                "Card 'Card' has a default payment account that cannot be used",
            )
        }
    }

    // ---- rule header ----

    @Test
    fun `a rule header with a wrong mode, position or delete record is refused`() {
        refusal(withRules(ruleOf(mode = "MANUAL")), "Repeating transaction 1 has an unknown mode")
        refusal(withRules(ruleOf(mode = null)), "Repeating transaction 1 has an unknown mode")
        refusal(withRules(ruleOf(tracked = -1)), "Repeating transaction 1 has an invalid start position")
        refusal(withRules(ruleOf(deletedAt = 5)), "Repeating transaction 1 has an incomplete delete record")
        refusal(withRules(ruleOf(endCycle = 3)), "Repeating transaction 1 has an incomplete delete record")
        refusal(withRules(ruleOf(tracked = 3, deletedAt = 5, endCycle = 2)), "Repeating transaction 1 ends before it starts")
        refusal(withRules(ruleOf(versions = emptyList())), "Repeating transaction 1 has no versions")
        accepted(withRules(ruleOf(mode = "AUTO", tracked = 2, deletedAt = 5, endCycle = 2)))
    }

    // ---- versions ----

    @Test
    fun `version identities, first cycle and order are checked`() {
        val v1 = ruleVersion(id = 1)
        val later = ruleVersion(id = 2, effectiveFrom = 3, anchor = 3, startAt = "2027-06-01T09:00")
        refusal(
            withRules(ruleOf(versions = listOf(v1.copy(effectiveFromCycle = 1, anchorCycle = 1)))),
            "Repeating transaction 1 does not start with its first version",
        )
        refusal(
            withRules(ruleOf(versions = listOf(v1, ruleVersion(id = 2, effectiveFrom = 0)))),
            "Repeating transaction 1 has versions that are not in order",
        )
        refusal(
            withRules(ruleOf(versions = listOf(v1, later, ruleVersion(id = 3, effectiveFrom = 2, anchor = 2)))),
            "Repeating transaction 1 has versions that are not in order",
        )
        refusal(
            withRules(ruleOf(versions = listOf(v1, later.copy(id = 1)))),
            "Repeating transaction 1 has a version with a missing or duplicate identity",
        )
        refusal(
            withRules(ruleOf(versions = listOf(v1, later.copy(uid = "ver-1")))),
            "Repeating transaction 1 has a version with a missing or duplicate identity",
        )
        refusal(
            withRules(ruleOf(versions = listOf(v1, later.copy(uid = "")))),
            "Repeating transaction 1 has a version with a missing or duplicate identity",
        )
        refusal(
            withRules(ruleOf(1), ruleOf(2, versions = listOf(ruleVersion(id = 1, uid = "ver-2")))),
            "Repeating transaction 2 has a version with a missing or duplicate identity",
        )
    }

    @Test
    fun `version amounts follow the amount mode`() {
        val max = Money.MAX_AMOUNT
        refusal(withRules(ruleOf(versions = listOf(ruleVersion(amountMode = "SOMETIMES")))), "Repeating transaction 1 has an unknown amount mode")
        for (bad in listOf<Long?>(null, 0L, -1L, max + 1)) {
            refusal(withRules(ruleOf(versions = listOf(ruleVersion(amount = bad)))), "Repeating transaction 1 has an invalid amount")
        }
        for (bad in listOf(0L, -1L, max + 1)) {
            refusal(
                withRules(ruleOf(versions = listOf(ruleVersion(amountMode = "VARIABLE", amount = bad)))),
                "Repeating transaction 1 has an invalid estimate",
            )
        }
        refusal(
            withRules(ruleOf(versions = listOf(ruleVersion(amountMode = "VARIABLE", amount = null, isRefund = true)))),
            "Repeating transaction 1 is a refund and cannot change amounts",
        )
        accepted(withRules(ruleOf(versions = listOf(ruleVersion(amountMode = "VARIABLE", amount = null)))))
        accepted(withRules(ruleOf(versions = listOf(ruleVersion(amount = max)))))
    }

    @Test
    fun `version schedule is checked`() {
        refusal(withRules(ruleOf(versions = listOf(ruleVersion(frequency = "HOURLY")))), "Repeating transaction 1 has an unknown frequency")
        refusal(withRules(ruleOf(versions = listOf(ruleVersion(interval = 0)))), "Repeating transaction 1 has an invalid schedule")
        refusal(withRules(ruleOf(versions = listOf(ruleVersion(interval = 367)))), "Repeating transaction 1 has an invalid schedule")
        refusal(withRules(ruleOf(versions = listOf(ruleVersion(startAt = "tomorrow")))), "Repeating transaction 1 has an invalid start date")
        accepted(withRules(ruleOf(versions = listOf(ruleVersion(interval = 366)))))
    }

    @Test
    fun `a bill date is refused on income (V1)`() {
        refusal(
            withRules(ruleOf(versions = listOf(ruleVersion(type = "INCOME", categoryId = 20, billOffsetDays = 3)))),
            "Repeating transaction 1 is income and cannot have a bill date",
        )
        accepted(withRules(ruleOf(versions = listOf(ruleVersion(type = "INCOME", categoryId = 20)))))
    }

    @Test
    fun `a bill date must stay below one period (V2)`() {
        val message = "Repeating transaction 1 has a bill date that is not within one period"
        fun check(frequency: String, interval: Int, offset: Int, ok: Boolean) {
            val f = withRules(ruleOf(versions = listOf(ruleVersion(frequency = frequency, interval = interval, billOffsetDays = offset))))
            if (ok) assertNull("$frequency x$interval offset $offset", BackupValidator.validate(f)) else refusal(f, message)
        }
        check("DAILY", 1, 0, ok = true)
        check("DAILY", 1, 1, ok = false)
        check("WEEKLY", 1, 6, ok = true)
        check("WEEKLY", 1, 7, ok = false)
        check("WEEKLY", 2, 13, ok = true)
        check("WEEKLY", 2, 14, ok = false)
        check("MONTHLY", 1, 27, ok = true)
        check("MONTHLY", 1, 28, ok = false)
        check("MONTHLY", 3, 83, ok = true)
        check("MONTHLY", 3, 84, ok = false)
        check("YEARLY", 1, 364, ok = true)
        check("YEARLY", 1, 365, ok = false)
        check("MONTHLY", 1, -1, ok = false)
    }

    @Test
    fun `the anchor cycle is between 0 and the first cycle of its version (G1)`() {
        val message = "Repeating transaction 1 has an invalid anchor cycle"
        refusal(withRules(ruleOf(versions = listOf(ruleVersion(anchor = 1)))), message)
        refusal(withRules(ruleOf(versions = listOf(ruleVersion(id = 1), ruleVersion(id = 2, effectiveFrom = 3, anchor = -1)))), message)
        refusal(withRules(ruleOf(versions = listOf(ruleVersion(id = 1), ruleVersion(id = 2, effectiveFrom = 3, anchor = 4)))), message)
    }

    @Test
    fun `a version below its anchor may only keep the previous schedule (G1)`() {
        val changed = "Repeating transaction 1 has a changed schedule that keeps an earlier anchor cycle"
        val first = ruleVersion(id = 1)
        fun later(anchor: Int = 0, interval: Int = 1, frequency: String = "MONTHLY", startAt: String = "2026-11-01T09:00") =
            withRules(ruleOf(versions = listOf(first, ruleVersion(id = 2, effectiveFrom = 3, anchor = anchor, interval = interval, frequency = frequency, startAt = startAt, amount = 9))))
        // Same schedule and anchor as the previous version: an edit of the amount only.
        accepted(later())
        refusal(later(anchor = 1), changed)
        refusal(later(interval = 2), changed)
        refusal(later(frequency = "WEEKLY"), changed)
        refusal(later(startAt = "2026-11-02T09:00"), changed)
        // A new schedule starts its own anchor at its first cycle.
        accepted(later(anchor = 3, interval = 2, startAt = "2027-06-01T09:00"))
    }

    @Test
    fun `due dates must increase across a version boundary (V7)`() {
        // Monthly from 2026-11-01: cycle 2 is 2027-01-01. A new schedule whose first due is that day or earlier overlaps.
        val message = "Repeating transaction 1 has versions whose due dates overlap"
        fun next(startAt: String) = withRules(
            ruleOf(versions = listOf(ruleVersion(id = 1), ruleVersion(id = 2, effectiveFrom = 3, anchor = 3, startAt = startAt))),
        )
        refusal(next("2026-12-01T09:00"), message)
        refusal(next("2027-01-01T09:00"), message)
        accepted(next("2027-01-02T09:00"))
    }

    @Test
    fun `a version needs its account, category and type rules (D3-10)`() {
        val base = baseFile().copy(accounts = baseFile().accounts + BackupAccount(5, "Fund", "INVESTMENT", 0, true, false, 2, 1, 1, uid = "acc-5"))
        fun one(version: BackupRuleVersion) = base.copy(recurringRules = listOf(ruleOf(versions = listOf(version))))
        refusal(one(ruleVersion(accountId = 99)), "Repeating transaction 1 refers to a missing account")
        refusal(one(ruleVersion(type = "BOGUS")), "Repeating transaction 1 has an unknown type")
        refusal(one(ruleVersion(accountId = 5)), "Repeating income or expense 1 cannot use an investment account")
        refusal(one(ruleVersion(categoryId = null)), "Repeating transaction 1 refers to a missing category")
        refusal(one(ruleVersion(categoryId = 20)), "Repeating transaction 1 has a category of the wrong kind")
        refusal(one(ruleVersion(toAccountId = 2)), "Repeating transaction 1 must not have a destination account")
        refusal(one(ruleVersion(type = "TRANSFER", categoryId = null, toAccountId = null)), "Repeating transfer 1 has no destination account")
        refusal(one(ruleVersion(type = "TRANSFER", categoryId = null, toAccountId = 1)), "Repeating transfer 1 has an invalid destination account")
        refusal(one(ruleVersion(type = "TRANSFER", categoryId = 10, toAccountId = 2)), "Repeating transfer 1 must not have a category or refund flag")
        refusal(one(ruleVersion(type = "TRANSFER", categoryId = null, toAccountId = 2, isRefund = true)), "Repeating transfer 1 must not have a category or refund flag")
        accepted(one(ruleVersion(type = "TRANSFER", categoryId = null, toAccountId = 2, billOffsetDays = 5)))
        accepted(one(ruleVersion(type = "TRANSFER", categoryId = null, toAccountId = 5)))
    }

    @Test
    fun `a shared rule cannot use a private account in any version`() {
        val base = withPrivateAccount(baseFile())
        val message = "Shared repeating transaction 1 uses a private account"
        refusal(
            base.copy(recurringRules = listOf(ruleOf(versions = listOf(ruleVersion(id = 1), ruleVersion(id = 2, effectiveFrom = 3, anchor = 0, accountId = 3))))),
            message,
        )
        refusal(
            base.copy(recurringRules = listOf(ruleOf(versions = listOf(ruleVersion(type = "TRANSFER", categoryId = null, toAccountId = 3))))),
            message,
        )
        accepted(base.copy(recurringRules = listOf(ruleOf(isPrivate = true, versions = listOf(ruleVersion(accountId = 3))))))
    }

    // ---- cycles and pauses ----

    @Test
    fun `cycle records must be unique, inside the rule and in a known state`() {
        val identity = "Repeating transaction 1 has a cycle record with a missing or duplicate identity"
        refusal(withRules(ruleOf(cycles = listOf(cycleOf(1, cycle = 0), cycleOf(1, cycle = 1, uid = "cyc-b")))), identity)
        refusal(withRules(ruleOf(cycles = listOf(cycleOf(1, cycle = 0), cycleOf(2, cycle = 1, uid = "cyc-1")))), identity)
        refusal(withRules(ruleOf(cycles = listOf(cycleOf(1, cycle = 0, uid = "")))), identity)
        refusal(
            withRules(ruleOf(cycles = listOf(cycleOf(1, cycle = 2), cycleOf(2, cycle = 2)))),
            "Repeating transaction 1 has two records for the same cycle",
        )
        refusal(withRules(ruleOf(tracked = 2, cycles = listOf(cycleOf(1, cycle = 1)))), "Repeating transaction 1 has a cycle record outside its cycles")
        refusal(
            withRules(ruleOf(deletedAt = 5, endCycle = 4, cycles = listOf(cycleOf(1, cycle = 4)))),
            "Repeating transaction 1 has a cycle record outside its cycles",
        )
        refusal(withRules(ruleOf(cycles = listOf(cycleOf(1, state = "DONE")))), "Repeating transaction 1 has an unknown cycle state")
        refusal(withRules(ruleOf(cycles = listOf(cycleOf(1, state = "KEPT")))), "Repeating transaction 1 keeps a cycle but was not deleted")
        accepted(withRules(ruleOf(deletedAt = 5, endCycle = 4, cycles = listOf(cycleOf(1, cycle = 2, state = "KEPT")))))
    }

    @Test
    fun `pauses must be ordered, not overlap and end after they start`() {
        refusal(withRules(ruleOf(pauses = listOf(pauseOf(1, from = -1, to = 2)))), "Repeating transaction 1 has an invalid pause")
        refusal(withRules(ruleOf(pauses = listOf(pauseOf(1, from = 3, to = 3)))), "Repeating transaction 1 has a pause that ends before it starts")
        refusal(withRules(ruleOf(pauses = listOf(pauseOf(1, from = 3, to = 2)))), "Repeating transaction 1 has a pause that ends before it starts")
        refusal(
            withRules(ruleOf(pauses = listOf(pauseOf(1, from = 0, to = 5), pauseOf(2, from = 3, to = null)))),
            "Repeating transaction 1 has pauses that overlap",
        )
        refusal(
            withRules(ruleOf(pauses = listOf(pauseOf(1, from = 0, to = null), pauseOf(2, from = 3, to = 5)))),
            "Repeating transaction 1 has an open pause that is not the last",
        )
        refusal(
            withRules(ruleOf(deletedAt = 5, endCycle = 4, pauses = listOf(pauseOf(1, from = 0, to = null)))),
            "Repeating transaction 1 is deleted but still paused",
        )
        refusal(
            withRules(ruleOf(pauses = listOf(pauseOf(1, from = 0, to = 2), pauseOf(1, from = 3, to = null, uid = "pau-b")))),
            "Repeating transaction 1 has a pause with a missing or duplicate identity",
        )
        // Listed out of order, touching but not overlapping.
        accepted(withRules(ruleOf(pauses = listOf(pauseOf(1, from = 3, to = null), pauseOf(2, from = 0, to = 3)))))
    }

    // ---- people ----

    private fun withMembers(vararg members: BackupRecurringRuleMember) = baseFile().copy(
        familyPeople = listOf(
            BackupFamilyPerson(1, "Person A", true, 1, 1, "per-1"),
            BackupFamilyPerson(2, "Person B", true, 1, 1, "per-2"),
        ),
        recurringRules = listOf(ruleOf()),
        recurringRuleMembers = members.toList(),
    )

    private fun member(id: Long = 1, uid: String = "mem-$id", rule: String = "rule-1", person: String = "per-1", isPrivate: Boolean = false) =
        BackupRecurringRuleMember(id, uid, rule, person, isPrivate)

    @Test
    fun `rule people must refer to a rule and a person of the same space, once`() {
        val identity = "Repeating transaction people have missing or duplicate identities"
        accepted(withMembers(member(1), member(2, person = "per-2")))
        refusal(withMembers(member(rule = "rule-9")), "A repeating transaction person refers to a missing repeating transaction")
        refusal(withMembers(member(person = "per-9")), "A repeating transaction person refers to a missing member")
        refusal(withMembers(member(isPrivate = true)), "A repeating transaction person is in another space than its repeating transaction")
        refusal(withMembers(member(1), member(2, person = "per-1")), "A repeating transaction lists the same person twice")
        refusal(withMembers(member(1), member(2, uid = "mem-1", person = "per-2")), identity)
        refusal(withMembers(member(1), member(1, uid = "mem-2", person = "per-2")), identity)
        refusal(withMembers(member(uid = "")), identity)
    }

    // ---- transaction cycle ----

    private val recorded = ruleOf(cycles = listOf(cycleOf(1, cycle = 0), cycleOf(2, cycle = 1)))

    @Test
    fun `a transaction cycle needs a rule and a unique cycle`() {
        accepted(withRaised(recorded, raisedTx(0), raisedTx(1, id = 10)))
        refusal(
            withRaised(recorded, raisedTx(0, recurringId = null)),
            "Transaction 9 has a repeating cycle but no repeating transaction",
        )
        refusal(withRaised(recorded, raisedTx(-1)), "Transaction 9 has an invalid repeating cycle")
        refusal(
            withRaised(recorded, raisedTx(0), raisedTx(0, id = 10)),
            "Two transactions belong to the same repeating cycle",
        )
    }

    @Test
    fun `a transaction cycle must exist and be recorded (V3, V4)`() {
        val notRecorded = "Transaction 9 belongs to a cycle that is not recorded"
        // V4: no record at all.
        refusal(withRaised(ruleOf(), raisedTx(0)), notRecorded)
        // V3: skipped, or kept after a delete.
        refusal(withRaised(ruleOf(cycles = listOf(cycleOf(1, cycle = 0, state = "SKIPPED"))), raisedTx(0)), notRecorded)
        refusal(
            withRaised(ruleOf(deletedAt = 5, endCycle = 4, cycles = listOf(cycleOf(1, cycle = 0, state = "KEPT"))), raisedTx(0)),
            notRecorded,
        )
        // V3: below the tracked start, or at/after the end.
        val outside = "Transaction 9 belongs to a cycle its repeating transaction does not have"
        refusal(withRaised(ruleOf(tracked = 2), raisedTx(1)), outside)
        refusal(withRaised(ruleOf(deletedAt = 5, endCycle = 3), raisedTx(3)), outside)
        accepted(withRaised(ruleOf(deletedAt = 5, endCycle = 3, cycles = listOf(cycleOf(1, cycle = 2))), raisedTx(2)))
    }

    @Test
    fun `a transaction cycle must be in the same space as its rule`() {
        refusal(
            withRaised(ruleOf(cycles = listOf(cycleOf(1, cycle = 0))), raisedTx(0, isPrivate = true)),
            "Transaction 9 is in another space than its repeating transaction",
        )
        accepted(withRaised(ruleOf(isPrivate = true, cycles = listOf(cycleOf(1, cycle = 0))), raisedTx(0, isPrivate = true)))
    }

    // ---- limits ----

    @Test
    fun `nested rule rows count toward the id and text limits`() {
        val tooBig = BackupLimits.MAX_ID + 1
        val idMessage = "The backup has an invalid row id"
        refusal(withRules(ruleOf(versions = listOf(ruleVersion(id = tooBig)))), idMessage)
        refusal(withRules(ruleOf(cycles = listOf(cycleOf(tooBig)))), idMessage)
        refusal(withRules(ruleOf(pauses = listOf(pauseOf(tooBig)))), idMessage)
        val textMessage = "A repeating transaction has a note or payee that is too long"
        refusal(withRules(ruleOf(versions = listOf(ruleVersion(note = "n".repeat(BackupLimits.MAX_NOTE + 1))))), textMessage)
        refusal(withRules(ruleOf(versions = listOf(ruleVersion(uid = "u".repeat(BackupLimits.MAX_SHORT_TEXT + 1))))), textMessage)
        accepted(withRules(ruleOf(versions = listOf(ruleVersion(note = "n".repeat(BackupLimits.MAX_NOTE))))))
    }

    // ---- formats 9 and older keep their flat rules ----

    private fun legacyRule(type: String? = "EXPENSE", amount: Long? = 5, interval: Int? = 1) = BackupRecurringRule(
        id = 1, type = type, amount = amount, accountId = 1, categoryId = 10, frequency = "MONTHLY", interval = interval,
        startAt = "2026-11-01T09:00", postedCount = 2, active = true, createdAt = 1, updatedAt = 1, uid = "rule-1",
    )

    @Test
    fun `a format 9 file with a flat rule is valid and one with a missing flat field is not`() {
        val v9 = baseFile().copy(formatVersion = 9)
        accepted(v9.copy(recurringRules = listOf(legacyRule())))
        for (broken in listOf(legacyRule(type = null), legacyRule(amount = null), legacyRule(interval = null), legacyRule(interval = 0))) {
            assertTrue(BackupValidator.validate(v9.copy(recurringRules = listOf(broken))) != null)
        }
    }

    @Test
    fun `a format 9 file cannot carry a transaction cycle`() {
        val v9 = baseFile().copy(formatVersion = 9, recurringRules = listOf(legacyRule()))
        refusal(
            v9.copy(transactions = v9.transactions + raisedTx(0)),
            "Transaction 9 has a repeating cycle but this backup format has none",
        )
    }
}
