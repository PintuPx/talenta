package com.homebudget.app.domain.category

import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind

/**
 * Two-step category choice: main groups first, then the groups of one main group.
 * Works on the list it is given (the caller decides which categories are offered) and uses the
 * Rearrange order (sortOrder, then id), the same as [CategorySearch.defaultOrder].
 */
class CategorySteps(categories: List<Category>) {
    private val order = compareBy<Category>({ it.sortOrder }, { it.id })
    private val byId = categories.associateBy { it.id }
    private val groupsByParent = categories.filter { it.parentId != null }.groupBy { it.parentId!! }

    val mains: List<Category> = categories.filter { it.parentId == null }.sortedWith(order)

    fun groups(mainId: Long): List<Category> = groupsByParent[mainId].orEmpty().sortedWith(order)

    fun hasGroups(mainId: Long): Boolean = groupsByParent[mainId].orEmpty().isNotEmpty()

    /** The main group to open first: the parent of the selected category when it is a group, else null. */
    fun initialOpenMain(selectedId: Long?): Long? {
        val parent = selectedId?.let { byId[it] }?.parentId ?: return null
        return parent.takeIf { p -> mains.any { it.id == p } }
    }

    companion object {
        /** Steps over the active categories of [kind], as the category panel offers them. */
        fun forKind(categories: List<Category>, kind: CategoryKind): CategorySteps =
            CategorySteps(CategorySearch.candidates(categories, kind))
    }
}
