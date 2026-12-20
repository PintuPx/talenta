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
 * The Help list as a tree that follows the app's main menu: the bottom-bar tabs (Home, Transactions, Reports,
 * Accounts, Settings), and under Settings the sections of the Settings screen. [full] lists every group, [root]
 * is what the person sees (groups without topics left out, so a group appears as soon as it gets a topic).
 */
object HelpMenu {
    val full: HelpNode = HelpNode(
        id = "help",
        title = "Help",
        children = listOf(
            HelpNode("home", "Home"),
            HelpNode(
                "transactions", "Transactions",
                topicIds = listOf("expense.refund", "transactions.move_private_shared"),
            ),
            HelpNode("reports", "Reports"),
            HelpNode(
                "accounts", "Accounts",
                topicIds = listOf(
                    "accounts.credit_card",
                    "accounts.include_in_total",
                    "card.balance_date",
                    "card.statement_day",
                    "card.due_after",
                    "accounts.record_payment",
                    "payment.full_outstanding",
                ),
            ),
            HelpNode(
                "settings", "Settings",
                children = listOf(
                    HelpNode("settings.financial_setup", "Financial setup"),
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
}
