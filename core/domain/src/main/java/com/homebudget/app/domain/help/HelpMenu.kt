package com.homebudget.app.domain.help

/**
 * One level of the Help menu: a group ([children], then [topicIds]) with a plain-English [title]. Pure data, no
 * Android types. Topic ids are the stable help IDs (the same strings as `HelpIds`; a test keeps them equal).
 */
data class HelpNode(
    val id: String,
    val title: String,
    val children: List<HelpNode> = emptyList(),
    val topicIds: List<String> = emptyList(),
) {
    /** True when no topic is in this node or below it. */
    val isEmpty: Boolean get() = topicIds.isEmpty() && children.all { it.isEmpty }

    /** Every topic id in this node and below, in menu order. */
    fun allTopicIds(): List<String> = topicIds + children.flatMap { it.allTopicIds() }

    /** Every node id in this node and below, this one first. */
    fun allNodeIds(): List<String> = listOf(id) + children.flatMap { it.allNodeIds() }

    /** This node without the groups that hold no topics (at any depth). */
    fun pruned(): HelpNode = copy(children = children.filter { !it.isEmpty }.map { it.pruned() })

    /** The child group with [childId], or null. */
    fun child(childId: String): HelpNode? = children.firstOrNull { it.id == childId }
}

/**
 * The Help list as a tree that follows the app's main menu: the bottom-bar tabs (Dashboard, Transactions, Reports,
 * Household, Settings), and under Settings the sections of the Settings screen, with Accounts in Financial setup.
 * [full] lists every group, [root] is what the person sees (groups without topics left out, so a group appears as soon
 * as it gets a topic). The Household group holds the shopping list and stock topics. Group ids stay when a group is
 * renamed or moved.
 */
object HelpMenu {
    val full: HelpNode = HelpNode(
        id = "help",
        title = "Help",
        children = listOf(
            HelpNode("home", "Dashboard"),
            HelpNode(
                "transactions", "Transactions",
                topicIds = listOf(
                    "expense.record",
                    "expense.edit",
                    "expense.check",
                    "expense.record_refund",
                    "transactions.record_transfer",
                    "transactions.which_type",
                    "expense.refund",
                    "transactions.move_private_shared",
                    "transactions.edit_approved_bill",
                    "expense.pay_with_upi",
                    "expense.pay_with_amazon_pay",
                    "expense.wrong_default_account",
                    "expense.method_unavailable",
                    "expense.purpose",
                ),
            ),
            HelpNode(
                "reports", "Reports",
                topicIds = listOf(
                    "reports.payment_methods",
                    "reports.payment_method_missing",
                    "reports.purpose_page",
                ),
            ),
            HelpNode(
                "household", "Household",
                topicIds = listOf(
                    "shopping.priority",
                    "shopping.buy_by",
                    "stock.recorded_and_estimated",
                    "stock.check_quantity",
                    "stock.forecast_limits",
                    "stock.not_in_stock",
                ),
            ),
            HelpNode(
                "settings", "Settings",
                children = listOf(
                    HelpNode(
                        "settings.financial_setup", "Financial setup",
                        children = listOf(
                            HelpNode(
                                "accounts", "Accounts",
                                topicIds = listOf(
                                    "accounts.set_up",
                                    "accounts.create",
                                    "accounts.edit",
                                    "accounts.balance",
                                    "accounts.pay_card",
                                    "accounts.credit_card",
                                    "accounts.include_in_total",
                                    "card.balance_date",
                                    "card.statement_day",
                                    "card.due_after",
                                    "accounts.record_payment",
                                    "card.statement_amount",
                                    "card.paid_so_far",
                                    "card.left_to_pay",
                                    "card.cycle_spending",
                                    "payment.payment_type",
                                    "accounts.gift_reloadable",
                                    "accounts.reload",
                                    "accounts.vouchers",
                                    "accounts.reward_points",
                                    "payment_methods.about",
                                    "payment_methods.create",
                                    "payment_methods.link_accounts",
                                    "payment_methods.default_account",
                                    "payment_methods.edit_deactivate",
                                    "payment_methods.no_balance",
                                ),
                            ),
                        ),
                    ),
                    HelpNode("settings.household", "Household management"),
                    HelpNode(
                        "settings.operations", "Financial operations and data",
                        children = listOf(
                            HelpNode("settings.operations.budgets", "Budgets"),
                            HelpNode(
                                "settings.operations.repeating", "Repeating transactions",
                                topicIds = listOf(
                                    "repeating.when_due",
                                    "repeating.ask_or_auto",
                                    "repeating.amount_mode",
                                    "repeating.bill_date",
                                    "repeating.remind_me",
                                    "repeating.snooze",
                                    "repeating.notifications_off",
                                    "repeating.calendar",
                                    "calendar.status",
                                ),
                            ),
                            HelpNode("settings.operations.month_close", "Month close"),
                            HelpNode("settings.operations.history", "History"),
                            HelpNode(
                                "settings.operations.backup", "Backup and data",
                                topicIds = listOf("settings.backup_and_data"),
                            ),
                        ),
                    ),
                    HelpNode(
                        "settings.preferences", "Preferences and security",
                        topicIds = listOf("settings.private_mode"),
                    ),
                    HelpNode(
                        "settings.help", "Help and information",
                        topicIds = listOf("settings.core_help"),
                    ),
                ),
            ),
        ),
    )

    /** What the Help list shows: [full] without the groups that have no topics. */
    val root: HelpNode = full.pruned()

    /**
     * The node reached from [root] by following [path] (child ids, one per level), or null when a step does not
     * exist (a saved path that no longer matches the menu falls back to the top level).
     */
    fun resolve(path: List<String>): HelpNode? =
        path.fold<String, HelpNode?>(root) { node, id -> node?.child(id) }

    /**
     * The titles of the groups above a topic, from the first level down, for example Settings, Financial setup,
     * Accounts. Empty for an unknown id.
     */
    fun placeOf(topicId: String): List<String> = groupsAbove(root, topicId).orEmpty()

    private fun groupsAbove(node: HelpNode, topicId: String): List<String>? =
        if (topicId in node.topicIds) {
            emptyList()
        } else {
            node.children.firstNotNullOfOrNull { child -> groupsAbove(child, topicId)?.let { listOf(child.title) + it } }
        }
}
