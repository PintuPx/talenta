package com.homebudget.app.domain.purpose

import com.homebudget.app.domain.model.Purpose
import java.util.Locale

/** Rules of purpose names. Two names are the same when they differ only in spaces or case. */
object PurposeRules {
    const val MAX_NAME = 60

    private val whitespace = Regex("\\s+")

    /** Trimmed, with inner spaces collapsed. */
    fun normalize(name: String): String = name.trim().replace(whitespace, " ")

    fun sameName(a: String, b: String): Boolean = key(a) == key(b)

    fun nameProblem(name: String): String? {
        val normalized = normalize(name)
        return when {
            normalized.isEmpty() -> "Enter a name"
            normalized.length > MAX_NAME -> "Name must be at most $MAX_NAME characters"
            else -> null
        }
    }

    /** The purpose that already has [name], not counting [exceptId] (the one being renamed). */
    fun findSame(purposes: List<Purpose>, name: String, exceptId: Long = 0): Purpose? =
        purposes.firstOrNull { it.id != exceptId && sameName(it.name, name) }

    /** Purposes whose name contains [query], in the given order; a blank query keeps all. */
    fun search(purposes: List<Purpose>, query: String): List<Purpose> {
        val wanted = key(query)
        return purposes.filter { wanted in key(it.name) }
    }

    private fun key(name: String): String = normalize(name).lowercase(Locale.ROOT)
}
