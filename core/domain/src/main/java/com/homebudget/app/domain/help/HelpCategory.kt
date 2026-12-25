package com.homebudget.app.domain.help

/**
 * The five groups a user can switch contextual help on or off by. The order here is the order shown in
 * Settings and used in the summary line. Pure Kotlin: stored by `SettingsRepository`, shown by the UI.
 */
enum class HelpCategory(val displayName: String, val description: String) {
    FINANCIAL_CONCEPTS(
        "Financial concepts",
        "Balances, refunds, transfers, credit cards and financial calculations.",
    ),
    STATUSES(
        "Statuses and indicators",
        "Forecast, Open, Overdue, Paused and other status labels.",
    ),
    PROCESSES(
        "Processes and workflows",
        "Month close, recurring entries, approvals and backup/restore steps.",
    ),
    FIELDS(
        "Fields and options",
        "What a field or setting means, such as Include in total or Balance date.",
    ),
    PRIVACY(
        "Privacy and permissions",
        "Private mode, sharing, roles, access and data visibility.",
    ),
}
