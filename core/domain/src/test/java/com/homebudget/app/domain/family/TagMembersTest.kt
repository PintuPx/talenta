package com.homebudget.app.domain.family

import org.junit.Assert.assertEquals
import org.junit.Test

/** Made-up members, given in member order (not name order): Riya, Asha, Kabir. */
class TagMembersTest {
    private val riya = ExpensePerson("p-riya", "Riya", active = false)
    private val asha = ExpensePerson("p-asha", "Asha", active = true)
    private val kabir = ExpensePerson("p-kabir", "Kabir", active = true)
    private val people = listOf(riya, asha, kabir)
    private val fam = ExpenseTag("t-fam", "Fam", active = true)
    private val trip = ExpenseTag("t-trip", "Trip", active = true)

    private fun link(tag: ExpenseTag, person: ExpensePerson) = ExpensePersonTag(tag.uid, person.uid)

    @Test
    fun membersFollowThePeopleOrderNotTheLinkOrder() {
        val cards = tagMembers(listOf(fam), people, listOf(link(fam, kabir), link(fam, riya), link(fam, asha)))
        assertEquals(listOf(TagMembers(fam, listOf(riya, asha, kabir))), cards)
    }

    @Test
    fun inactiveMembersAreListedButNotCounted() {
        val card = tagMembers(listOf(fam), people, listOf(link(fam, riya), link(fam, asha))).single()
        assertEquals(listOf(riya, asha), card.members)
        assertEquals(1, card.activeCount)
    }

    @Test
    fun aTagWithOnlyInactiveMembersOrNoneCountsZero() {
        val cards = tagMembers(listOf(fam, trip), people, listOf(link(fam, riya)))
        assertEquals(listOf(listOf(riya), emptyList<ExpensePerson>()), cards.map { it.members })
        assertEquals(listOf(0, 0), cards.map { it.activeCount })
    }

    @Test
    fun tagsKeepTheirGivenOrderAndAPersonCanBeOnSeveral() {
        val cards = tagMembers(listOf(trip, fam), people, listOf(link(fam, asha), link(trip, asha), link(trip, kabir)))
        assertEquals(listOf(trip, fam), cards.map { it.tag })
        assertEquals(listOf(listOf(asha, kabir), listOf(asha)), cards.map { it.members })
        assertEquals(listOf(2, 1), cards.map { it.activeCount })
    }

    @Test
    fun aLinkToAnUnknownPersonOrTagIsIgnored() {
        val links = listOf(link(fam, asha), ExpensePersonTag(fam.uid, "p-gone"), ExpensePersonTag("t-gone", kabir.uid))
        assertEquals(listOf(TagMembers(fam, listOf(asha))), tagMembers(listOf(fam), people, links))
    }
}
