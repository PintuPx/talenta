package com.homebudget.app.domain.family

/** A tag with all its members, inactive ones included, in member order. */
data class TagMembers(val tag: ExpenseTag, val members: List<ExpensePerson>) {
    /** The number shown on the tag: inactive members are listed but not counted. */
    val activeCount: Int get() = members.count { it.active }
}

/**
 * Every tag of [tags], in the given order, with all its members in the order of [people] (which is member order).
 * A link to a person or tag that isn't in the lists is ignored.
 */
fun tagMembers(
    tags: List<ExpenseTag>,
    people: List<ExpensePerson>,
    links: List<ExpensePersonTag>,
): List<TagMembers> {
    val personUidsByTag = links.groupBy({ it.tagUid }, { it.personUid }).mapValues { it.value.toSet() }
    return tags.map { tag ->
        val linked = personUidsByTag[tag.uid].orEmpty()
        TagMembers(tag, people.filter { it.uid in linked })
    }
}
