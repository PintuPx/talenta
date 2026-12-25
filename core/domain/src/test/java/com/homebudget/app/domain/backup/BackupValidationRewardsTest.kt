package com.homebudget.app.domain.backup

import com.homebudget.app.domain.money.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Format 11: expiry dates, vouchers and reward programs. Made-up data only. */
class BackupValidationRewardsTest {

    private fun account(id: Long, type: String, expiresOn: String? = null) =
        BackupAccount(id, "Fake $id", type, 0, true, false, id.toInt(), 1, 1, uid = "acc-$id", expiresOn = expiresOn)

    private fun baseFile() = BackupFile(
        exportedAtEpochMillis = 1L, currencyCode = "INR", accounts = listOf(account(1, "CASH")),
        categories = emptyList(), transactions = emptyList(),
    )

    private fun voucher(id: Long = 1) =
        BackupVoucher(id = id, uid = "voucher-$id", name = "Fake Voucher", state = "ACTIVE", createdAt = 1, updatedAt = 1)

    private fun program(id: Long = 1) =
        BackupRewardProgram(id = id, uid = "program-$id", name = "Fake Points", createdAt = 1, updatedAt = 1)

    private fun problem(v: BackupVoucher) = BackupValidator.validate(baseFile().copy(vouchers = listOf(v)))
    private fun problem(p: BackupRewardProgram) = BackupValidator.validate(baseFile().copy(rewardPrograms = listOf(p)))

    @Test
    fun anExpiryDateIsAcceptedOnlyOnGiftAndReloadableCards() {
        for (type in listOf("GIFT_CARD", "RELOADABLE_CARD")) {
            assertNull(BackupValidator.validate(baseFile().copy(accounts = listOf(account(1, type, "2027-01-31")))))
            assertNull(BackupValidator.validate(baseFile().copy(accounts = listOf(account(1, type)))))
            assertEquals(
                "Account 1 has an invalid expiry date",
                BackupValidator.validate(baseFile().copy(accounts = listOf(account(1, type, "31-01-2027")))),
            )
        }
        for (type in listOf("CASH", "SAVINGS", "CURRENT", "CREDIT_CARD", "INVESTMENT", "OTHER")) {
            assertEquals(
                "Account 1 has an expiry date but is not a gift or reloadable card",
                BackupValidator.validate(baseFile().copy(accounts = listOf(account(1, type, "2027-01-31")))),
            )
        }
    }

    @Test
    fun aCardCannotBePaidFromAGiftOrReloadableCard() {
        for (type in listOf("GIFT_CARD", "RELOADABLE_CARD")) {
            val card = account(2, "CREDIT_CARD").copy(defaultPaymentAccountUid = "acc-1")
            assertEquals(
                "Card 2 has a default payment account that cannot be used",
                BackupValidator.validate(baseFile().copy(accounts = listOf(account(1, type), card))),
            )
        }
    }

    @Test
    fun voucherLimitsAreAcceptedAtTheMaximumAndRefusedOver() {
        assertNull(
            problem(
                voucher().copy(
                    name = "n".repeat(100), merchant = "m".repeat(100), note = "o".repeat(500),
                    valueMinor = Money.MAX_AMOUNT,
                ),
            ),
        )
        assertNull(problem(voucher().copy(valueMinor = 1)))
        assertEquals("Voucher 1: Voucher name is too long", problem(voucher().copy(name = "n".repeat(101))))
        assertEquals("Voucher 1: Voucher name is required", problem(voucher().copy(name = "  ")))
        assertEquals("Voucher 1: Shop name is too long", problem(voucher().copy(merchant = "m".repeat(101))))
        assertEquals("Voucher 1: Note is too long", problem(voucher().copy(note = "o".repeat(501))))
        assertEquals("Voucher 1: The value is too large", problem(voucher().copy(valueMinor = Money.MAX_AMOUNT + 1)))
        assertEquals("Voucher 1: The value must be more than zero, or left empty.", problem(voucher().copy(valueMinor = 0)))
    }

    @Test
    fun voucherDatesAndStateMustAgree() {
        assertNull(problem(voucher().copy(validFrom = "2027-01-01", expiresOn = "2027-01-01")))
        // No comparison with today: a restore doesn't depend on the clock.
        assertNull(problem(voucher().copy(state = "USED", usedOn = "2099-01-01", archived = true)))
        assertEquals(
            "Voucher 1: The expiry date can't be before the valid-from date.",
            problem(voucher().copy(validFrom = "2027-01-02", expiresOn = "2027-01-01")),
        )
        assertEquals("Voucher 1: Enter the date the voucher was used.", problem(voucher().copy(state = "USED")))
        assertEquals("Voucher 1: Only a used voucher has a used date.", problem(voucher().copy(usedOn = "2026-11-01")))
        assertEquals("Voucher 1 has an unknown state", problem(voucher().copy(state = "EXPIRED")))
        assertEquals("Voucher 1 has an invalid date", problem(voucher().copy(expiresOn = "soon")))
    }

    @Test
    fun rewardProgramLimitsAndDates() {
        assertNull(problem(program().copy(name = "n".repeat(100), note = "o".repeat(500), points = 1_000_000_000, pointsAsOf = "2026-11-01")))
        assertNull(problem(program().copy(points = 0, pointsAsOf = "2026-11-01")))
        assertEquals("Reward program 1: Program name is too long", problem(program().copy(name = "n".repeat(101))))
        assertEquals("Reward program 1: Note is too long", problem(program().copy(note = "o".repeat(501))))
        assertEquals("Reward program 1: Enter points from 0 to 1,000,000,000.", problem(program().copy(points = 1_000_000_001)))
        assertEquals("Reward program 1: Enter points from 0 to 1,000,000,000.", problem(program().copy(points = -1)))
        assertEquals("Reward program 1: A points date needs the points.", problem(program().copy(pointsAsOf = "2026-11-01")))
        assertEquals("Reward program 1: Enter the date of the points.", problem(program().copy(points = 5)))
        // No comparison with today: a restore doesn't depend on the clock.
        assertNull(problem(program().copy(points = 5, pointsAsOf = "2099-01-01")))
    }

    @Test
    fun idsAndIdentitiesAreUnique() {
        assertEquals(
            "Duplicate or invalid voucher id 1",
            BackupValidator.validate(baseFile().copy(vouchers = listOf(voucher(), voucher().copy(uid = "other")))),
        )
        assertEquals(
            "Voucher 2 has a missing or duplicate identity",
            BackupValidator.validate(baseFile().copy(vouchers = listOf(voucher(), voucher(2).copy(uid = "voucher-1")))),
        )
        assertEquals("Reward program 1 has a missing or duplicate identity", problem(program().copy(uid = "")))
    }
}
