package com.homebudget.app.domain.category

import com.homebudget.app.domain.model.Category

/**
 * How a category is labelled where space is short: the [name] is the main label and the [main] group name a
 * caption under it. A main group on its own has no caption.
 */
data class CategoryNames(val name: String, val main: String?) {
    /** What a screen reader says. */
    val spoken: String get() = if (main == null) name else "$name, in $main"
}

fun categoryNames(category: Category, byId: Map<Long, Category>): CategoryNames =
    CategoryNames(category.name, category.parentId?.let { byId[it] }?.name)

fun categoryNames(category: Category, all: List<Category>): CategoryNames =
    CategoryNames(category.name, category.parentId?.let { id -> all.firstOrNull { it.id == id } }?.name)
