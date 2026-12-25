package com.homebudget.app.domain.payment

import com.homebudget.app.domain.model.Account
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.PaymentMethod
import com.homebudget.app.domain.model.isStoredValueCard

/** Rules of payment methods: which the Account list offers, what a new expense starts with and what may be saved. */
object PaymentMethodRules {
    const val MAX_NAME = 60

    enum class PairProblem { NOT_LINKED, INACTIVE }

    /** Every account type except investments can have payment methods. */
    fun isEligible(type: AccountType): Boolean = type != AccountType.INVESTMENT

    /** Cards that are always a choice themselves: a payment method linked to one is possible, never needed. */
    private fun isOwnChoice(type: AccountType): Boolean = type == AccountType.CREDIT_CARD || type.isStoredValueCard

    fun nameProblem(name: String): String? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() -> "Enter a name"
            trimmed.length > MAX_NAME -> "Name must be at most $MAX_NAME characters"
            else -> null
        }
    }

    /** The Account list of an expense: one group per usable account, in today's account order. */
    fun choices(accounts: List<Account>, methods: List<PaymentMethod>): List<AccountChoiceGroup> =
        accounts.filter { !it.archived && isEligible(it.type) }.map { account ->
            val linked = activeLinked(account.id, methods)
            val default = linked.firstOrNull { account.id in it.defaultAccountIds }
            AccountChoiceGroup(
                account = account,
                selectable = isOwnChoice(account.type) || linked.isEmpty(),
                methods = if (default == null) linked else listOf(default) + linked.filter { it.id != default.id },
                defaultMethodId = default?.id,
            )
        }

    /**
     * [choices], and last the account an entry is [stored] with when [choices] leaves it out (archived, for example),
     * so it can be picked again. A stored method that is inactive or no longer linked has its own row in the list; the
     * account is then a choice itself where any account would be. Its other methods are not offered: it is archived.
     */
    fun choicesWithStored(
        accounts: List<Account>,
        allAccounts: List<Account>,
        methods: List<PaymentMethod>,
        stored: StoredPair?,
    ): List<AccountChoiceGroup> {
        val groups = choices(accounts, methods)
        val account = allAccounts.firstOrNull { it.id == stored?.accountId } ?: return groups
        if (groups.any { it.account.id == account.id }) return groups
        val kept = methods.firstOrNull { it.id == stored?.methodId }
        val group = when {
            kept == null -> AccountChoiceGroup(account, selectable = true, methods = emptyList(), defaultMethodId = null)
            kept.active && account.id in kept.accountIds ->
                AccountChoiceGroup(account, isOwnChoice(account.type), listOf(kept), defaultMethodId = null)
            else -> AccountChoiceGroup(
                account,
                selectable = isOwnChoice(account.type) || activeLinked(account.id, methods).isEmpty(),
                methods = emptyList(),
                defaultMethodId = null,
            )
        }
        return groups + group
    }

    /**
     * What a new expense or bill starts with for [account]. Never for a refund, old expense, copy or raised entry:
     * the caller does not ask then.
     */
    fun prefill(account: Account, methods: List<PaymentMethod>): Prefill {
        val linked = activeLinked(account.id, methods)
        val default = linked.firstOrNull { account.id in it.defaultAccountIds }
        return when {
            default != null -> Prefill.Method(default.id)
            isOwnChoice(account.type) || linked.isEmpty() -> Prefill.AccountOnly
            linked.size == 1 -> Prefill.Method(linked.single().id)
            else -> Prefill.Choose
        }
    }

    /**
     * Why [method] can't be saved with [accountId], or null when it can. [stored] is null for a new entry.
     * A stored pair is always accepted; a stored method on another account only needs the link; a new or changed
     * method must be active and linked. Without an account (a draft bill) there is no link to check.
     * The space of the method is checked by the repository.
     */
    fun pairProblem(method: PaymentMethod?, accountId: Long?, stored: StoredPair?): PairProblem? {
        if (method == null) return null
        val keptMethod = stored != null && stored.methodId == method.id
        if (keptMethod && stored?.accountId == accountId) return null
        return when {
            !keptMethod && !method.active -> PairProblem.INACTIVE
            accountId != null && accountId !in method.accountIds -> PairProblem.NOT_LINKED
            else -> null
        }
    }

    /** Duplicate copies the method only when it is active and linked to the account. */
    fun keptByDuplicate(method: PaymentMethod?, accountId: Long?): Boolean =
        method != null && method.active && accountId != null && accountId in method.accountIds

    private fun activeLinked(accountId: Long, methods: List<PaymentMethod>): List<PaymentMethod> =
        methods.filter { it.active && accountId in it.accountIds }
}

/** The method and account an entry is stored with. */
data class StoredPair(val methodId: Long?, val accountId: Long?)

/** [selectable]: a credit, gift or reloadable card, or an account without an active method. [methods] are the active linked ones, the default first. */
data class AccountChoiceGroup(
    val account: Account,
    val selectable: Boolean,
    val methods: List<PaymentMethod>,
    val defaultMethodId: Long?,
)

sealed interface Prefill {
    /** The default, else the only active method. */
    data class Method(val methodId: Long) : Prefill

    /** A credit, gift or reloadable card without a default, or an account without an active method. */
    data object AccountOnly : Prefill

    /** Several methods and no default: the field stays empty. */
    data object Choose : Prefill
}
