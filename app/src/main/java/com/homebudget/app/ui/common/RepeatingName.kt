package com.homebudget.app.ui.common

import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.recurring.VersionFacts

/**
 * The one name of a repeating entry, used by the calendar rows and sheet heading and by the editor's delete dialog
 * and raise caption: payee, else note, else category name, else "Repeating transaction". Pure, JVM-tested.
 */
object RepeatingName {
    const val FALLBACK = "Repeating transaction"

    fun of(payee: String?, note: String?, categoryName: String?): String =
        payee?.trim().orEmpty().ifEmpty { note?.trim().orEmpty() }
            .ifEmpty { categoryName?.trim().orEmpty() }
            .ifEmpty { FALLBACK }

    fun of(version: VersionFacts, categoriesById: Map<Long, Category>): String =
        of(version.payee, version.note, version.categoryId?.let { categoriesById[it]?.name })

    fun of(version: VersionFacts, categories: List<Category>): String =
        of(version.payee, version.note, categories.firstOrNull { it.id == version.categoryId }?.name)
}
