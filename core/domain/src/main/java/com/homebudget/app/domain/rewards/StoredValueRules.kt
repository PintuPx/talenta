package com.homebudget.app.domain.rewards

import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.RewardProgram
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.model.Voucher
import com.homebudget.app.domain.model.VoucherState
import com.homebudget.app.domain.recurring.CalendarRanges
import com.homebudget.app.domain.recurring.CycleSchedule
import com.homebudget.app.domain.recurring.CycleStatus
import com.homebudget.app.domain.recurring.CycleStatusRules
import com.homebudget.app.domain.recurring.RuleFacts
import com.homebudget.app.domain.recurring.VersionFacts
import java.time.LocalDate

/** The groups of the vouchers list, in the order they are shown. */
enum class VoucherGroup { ACTIVE, USED, EXPIRED, ARCHIVED }

/** Active records of each kind; entries and history are never counted. */
data class RewardCounts(val gift: Int = 0, val reloadable: Int = 0, val vouchers: Int = 0, val programs: Int = 0) {
    val total: Int get() = gift + reloadable + vouchers + programs
}

/**
 * One scheduled reload that is due. [due] can be after today: a transfer with a bill date is open from that date on.
 * [awaitingApproval]: its entry waits for the Admin, so it is still due but can't be recorded a second time.
 */
data class DueReload(
    val ruleId: Long,
    val cycle: Int,
    val due: LocalDate,
    val status: CycleStatus,
    val version: VersionFacts,
    val awaitingApproval: Boolean = false,
)

/** Rules of gift and reloadable cards, vouchers and reward programs. Pure; nothing here writes. */
object StoredValueRules {
    /** Valid through the expiry date itself, expired from the next day. */
    fun isExpired(expiresOn: LocalDate?, today: LocalDate): Boolean = expiresOn != null && today.isAfter(expiresOn)

    /** Archived wins over used, and used over expired: a used voucher stays under Used after its date. */
    fun voucherGroup(voucher: Voucher, today: LocalDate): VoucherGroup = when {
        voucher.archived -> VoucherGroup.ARCHIVED
        voucher.state == VoucherState.USED -> VoucherGroup.USED
        isExpired(voucher.expiresOn, today) -> VoucherGroup.EXPIRED
        else -> VoucherGroup.ACTIVE
    }

    /** Expired cards count until they are archived, as they do in the total; expired vouchers don't. */
    fun counts(
        accounts: List<Account>,
        vouchers: List<Voucher>,
        programs: List<RewardProgram>,
        today: LocalDate,
    ): RewardCounts {
        val cards = accounts.filter { !it.archived }
        return RewardCounts(
            gift = cards.count { it.type == AccountType.GIFT_CARD },
            reloadable = cards.count { it.type == AccountType.RELOADABLE_CARD },
            vouchers = vouchers.count { voucherGroup(it, today) == VoucherGroup.ACTIVE },
            programs = programs.count { it.active },
        )
    }

    /** The repeating reloads of card [cardId] to list on its page: rules that still run and now put money on it. */
    fun reloadRules(cardId: Long, rules: List<RuleFacts>): List<RuleFacts> =
        rules.filter { !it.deleted && it.versions.last().reloads(cardId) }

    /**
     * Every due reload of card [cardId], oldest first: Open, Overdue, Not received or Late. Each cycle is judged by its
     * own version. Of a deleted rule only the cycles its delete kept are due. An ordinary reload is linked to no cycle,
     * so it never changes this list.
     */
    fun dueReloads(cardId: Long, rules: List<RuleFacts>, today: LocalDate): List<DueReload> =
        rules.filter { rule -> rule.versions.any { it.reloads(cardId) } }
            .flatMap { rule ->
                // A cycle opens on its bill date, so look as far ahead as the largest bill offset.
                val ahead = rule.versions.maxOf { it.billOffsetDays ?: 0 }.toLong()
                CycleSchedule.cyclesUpTo(rule, today.plusDays(ahead)).mapNotNull { n ->
                    val version = CycleSchedule.versionFor(rule, n)
                    val status = CycleStatusRules.cycleStatus(rule, n, today)
                    if (!version.reloads(cardId) || !status.isOutstanding || !CalendarRanges.shows(rule, n)) {
                        null
                    } else {
                        DueReload(rule.ruleId, n, CycleSchedule.due(rule, n), status, version, n in rule.pendingRaises)
                    }
                }
            }
            .sortedWith(compareBy<DueReload> { it.due }.thenBy { it.ruleId }.thenBy { it.cycle })

    /** The due reload the form starts from: the oldest one whose entry isn't already waiting for approval, or null. */
    fun nextToRecord(due: List<DueReload>): DueReload? = due.firstOrNull { !it.awaitingApproval }

    /** Money onto the card: a transfer into it, or income on it. */
    private fun VersionFacts.reloads(cardId: Long): Boolean = when (type) {
        TransactionType.TRANSFER -> toAccountId == cardId
        TransactionType.INCOME -> accountId == cardId
        TransactionType.EXPENSE -> false
    }
}
