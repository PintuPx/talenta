package com.homebudget.app.domain.help

/** State of the master checkbox of "Show contextual help". */
enum class HelpMasterState { NONE, SOME, ALL }

/** Pure rules for the help category choices. The five stored values are the only source of truth. */
object HelpSelection {
    val ALL: Set<HelpCategory> = HelpCategory.entries.toSet()

    const val ALL_ENABLED_SUMMARY = "All categories enabled"
    const val NONE_SELECTED_SUMMARY = "No categories selected"

    /** Number of selected categories, 0 to 5. */
    fun count(enabled: Set<HelpCategory>): Int = enabled.count { it in ALL }

    fun masterState(enabled: Set<HelpCategory>): HelpMasterState = when (count(enabled)) {
        0 -> HelpMasterState.NONE
        HelpCategory.entries.size -> HelpMasterState.ALL
        else -> HelpMasterState.SOME
    }

    /** Selected names in enum order, joined with ", "; fixed texts at 5 and at 0. */
    fun summary(enabled: Set<HelpCategory>): String = when (masterState(enabled)) {
        HelpMasterState.ALL -> ALL_ENABLED_SUMMARY
        HelpMasterState.NONE -> NONE_SELECTED_SUMMARY
        HelpMasterState.SOME -> HelpCategory.entries.filter { it in enabled }.joinToString(", ") { it.displayName }
    }

    /** The set with [category] flipped. */
    fun toggle(enabled: Set<HelpCategory>, category: HelpCategory): Set<HelpCategory> =
        if (category in enabled) enabled - category else enabled + category

    /** Master tap: clears all when all five are selected, otherwise selects all five. */
    fun toggleAll(enabled: Set<HelpCategory>): Set<HelpCategory> =
        if (masterState(enabled) == HelpMasterState.ALL) emptySet() else ALL
}
