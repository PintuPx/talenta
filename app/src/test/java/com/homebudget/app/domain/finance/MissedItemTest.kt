package com.homebudget.app.domain.finance

import org.junit.Assert.assertEquals
import org.junit.Test

class MissedItemTest {

    private val a = 1L
    private val b = 2L
    private val c = 3L

    private fun lines(vararg groups: Long?, amount: Long = 1_000) = groups.map { MissedItemLine(it, amount) }

    @Test
    fun `lines equal to the total give None`() {
        assertEquals(MissedItemResult.None, MissedItem.check(3_000, lines(a, b, c)))
    }

    @Test
    fun `no lines give None`() {
        assertEquals(MissedItemResult.None, MissedItem.check(5_000, emptyList()))
    }

    @Test
    fun `lines short of the total give Short with the group with the most lines`() {
        val result = MissedItem.check(5_000, lines(a, b, b))
        assertEquals(MissedItemResult.Short(2_000, b, MissedItemGroupReason.MOST_LINES), result)
    }

    @Test
    fun `lines above the total give Over`() {
        assertEquals(MissedItemResult.Over(2_000), MissedItem.check(1_000, lines(a, b, c)))
    }

    @Test
    fun `one paisa short and one paisa over are reported exactly`() {
        assertEquals(
            MissedItemResult.Short(1, a, MissedItemGroupReason.MOST_LINES),
            MissedItem.check(3_001, lines(a, a, a)),
        )
        assertEquals(MissedItemResult.Over(1), MissedItem.check(2_999, lines(a, a, a)))
    }

    @Test
    fun `groups tied on line count choose the one whose first line comes first`() {
        val result = MissedItem.check(10_000, lines(b, a, a, b, c))
        assertEquals(MissedItemResult.Short(5_000, b, MissedItemGroupReason.TIED_FIRST_LINE_FIRST), result)
    }

    @Test
    fun `every line in a different group chooses the first line's group`() {
        val result = MissedItem.check(4_000, lines(c, a, b))
        assertEquals(MissedItemResult.Short(1_000, c, MissedItemGroupReason.FIRST_LINE), result)
    }

    @Test
    fun `a single line chooses its group`() {
        val result = MissedItem.check(1_500, lines(a))
        assertEquals(MissedItemResult.Short(500, a, MissedItemGroupReason.MOST_LINES), result)
    }

    @Test
    fun `lines without a group take no part in the choice`() {
        val result = MissedItem.check(10_000, lines(null, a, b, b))
        assertEquals(MissedItemResult.Short(6_000, b, MissedItemGroupReason.MOST_LINES), result)
    }

    @Test
    fun `when no line has a group the result has no group`() {
        val result = MissedItem.check(5_000, lines(null, null))
        assertEquals(MissedItemResult.Short(3_000, null, MissedItemGroupReason.NO_GROUP), result)
    }
}
