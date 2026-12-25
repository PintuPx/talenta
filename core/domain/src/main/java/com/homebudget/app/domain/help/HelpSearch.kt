package com.homebudget.app.domain.help

import com.homebudget.app.domain.category.CategorySearch

/** A topic as the search sees it. [order] is its position in `HelpMenu.root.allTopicIds()`. */
data class HelpEntry(val id: String, val title: String, val text: String, val order: Int)

/** Finds Help topics by words in their title or text. Pure rule: the caller passes the texts in. */
object HelpSearch {
    /**
     * Ids of the topics that contain every word of [query], in any order and also as part of a longer word. Topics
     * with every word in the title come first, then the others, each part in menu order. A blank query gives an
     * empty list: the caller shows the normal list.
     */
    fun search(query: String, entries: List<HelpEntry>): List<String> {
        val words = CategorySearch.normalize(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val (inTitle, others) = entries.sortedBy { it.order }.partition { hasAll(it.title, words) }
        // A word may be in the title and another one in the text.
        val inText = others.filter { hasAll(it.title + " " + it.text, words) }
        return (inTitle + inText).map { it.id }.distinct()
    }

    private fun hasAll(text: String, words: List<String>): Boolean {
        val normalized = CategorySearch.normalize(text)
        return words.all { it in normalized }
    }
}
