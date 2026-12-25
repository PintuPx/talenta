package com.homebudget.app.domain.category

import com.homebudget.app.domain.model.Category
import com.homebudget.app.domain.model.CategoryKind
import java.text.Normalizer
import java.util.Locale

/** When a category was last used on a transaction and how many transactions use it. */
data class CategoryUsage(val lastUsed: Long, val uses: Int)

/** A search result. [label] is "Main › Group" for a group and just the name for a main group. */
data class CategoryHit(val category: Category, val label: String)

/** Pure rules for finding, ordering and de-duplicating categories in the category panel. */
object CategorySearch {
    private const val SEPARATOR = " › "
    private val whitespace = Regex("\\s+")

    fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(whitespace, " ")
            .trim()

    /** Active categories of [kind]; a group also needs an active main group. */
    fun candidates(categories: List<Category>, kind: CategoryKind): List<Category> {
        val byId = categories.associateBy { it.id }
        return categories.filter { c ->
            c.active && c.kind == kind &&
                (c.parentId == null || byId[c.parentId]?.active == true)
        }
    }

    fun defaultOrder(categories: List<Category>, kind: CategoryKind): List<Category> {
        val all = candidates(categories, kind)
        val order = compareBy<Category>({ it.sortOrder }, { it.id })
        val groupsByParent = all.filter { it.parentId != null }.groupBy { it.parentId }
        return all.filter { it.parentId == null }.sortedWith(order).flatMap { main ->
            listOf(main) + (groupsByParent[main.id].orEmpty().sortedWith(order))
        }
    }

    fun search(
        query: String,
        categories: List<Category>,
        kind: CategoryKind,
        usage: Map<Long, CategoryUsage>,
    ): List<CategoryHit> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        val byId = categories.associateBy { it.id }
        val position = defaultOrder(categories, kind).withIndex().associate { it.value.id to it.index }
        return defaultOrder(categories, kind).mapNotNull { c ->
            val own = normalize(c.name)
            val main = c.parentId?.let { byId[it] }
            val tier = when {
                own.startsWith(q) -> 0
                own.split(' ').any { it.startsWith(q) } -> 1
                own.contains(q) -> 2
                main != null && normalize(main.name).contains(q) -> 3
                else -> return@mapNotNull null
            }
            Triple(tier, c, if (main != null) main.name + SEPARATOR + c.name else c.name)
        }.sortedWith(
            compareBy<Triple<Int, Category, String>> { it.first }
                .thenByDescending { usage[it.second.id]?.lastUsed ?: Long.MIN_VALUE }
                .thenBy { position[it.second.id] ?: Int.MAX_VALUE },
        ).map { CategoryHit(it.second, it.third) }
    }

    fun hasExactMatch(query: String, categories: List<Category>, kind: CategoryKind): Boolean {
        val q = normalize(query)
        return candidates(categories, kind).any { normalize(it.name) == q }
    }

    fun similarExisting(name: String, categories: List<Category>, kind: CategoryKind): Category? {
        val n = normalize(name)
        if (n.isEmpty()) return null
        val ordered = defaultOrder(categories, kind)
        ordered.firstOrNull { normalize(it.name) == n }?.let { return it }
        return ordered.firstOrNull { isSimilar(n, normalize(it.name)) }
    }

    private fun isSimilar(a: String, b: String): Boolean {
        if (a == b) return true
        if (a.length >= 4 && b.length >= 4 && a.count { it.isLetter() } >= 4 && b.count { it.isLetter() } >= 4 &&
            withinOneEdit(a, b)
        ) return true
        return pluralPair(a, b) || pluralPair(b, a)
    }

    /** True when [plural] is [single] plus "s" or "es". */
    private fun pluralPair(single: String, plural: String): Boolean =
        plural == single + "s" || plural == single + "es"

    private fun withinOneEdit(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        return when {
            a.length == b.length -> a.substring(i + 1) == b.substring(i + 1)
            a.length < b.length -> a.substring(i) == b.substring(i + 1)
            else -> a.substring(i + 1) == b.substring(i)
        }
    }

    fun recentOrder(
        categories: List<Category>,
        kind: CategoryKind,
        usage: Map<Long, CategoryUsage>,
    ): List<Category> {
        val ordered = defaultOrder(categories, kind)
        val position = ordered.withIndex().associate { it.value.id to it.index }
        return ordered.filter { usage.containsKey(it.id) }.sortedWith(
            compareByDescending<Category> { usage.getValue(it.id).lastUsed }
                .thenByDescending { usage.getValue(it.id).uses }
                .thenBy { position.getValue(it.id) },
        )
    }
}
