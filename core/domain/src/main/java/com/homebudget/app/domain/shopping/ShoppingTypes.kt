package com.homebudget.app.domain.shopping

import com.homebudget.app.domain.inventory.PackSize
import com.homebudget.app.domain.inventory.StockUnit
import java.time.LocalDate

/** Declared in priority order: the list sorts by it. */
enum class ShoppingPriority { MUST_BUY, NEEDED, NICE_TO_HAVE }

/** An intention to buy. It holds no money. */
data class ShoppingEntry(
    val uid: String,
    val name: String,
    val quantityMilli: Long?,
    val unit: StockUnit?,
    val priority: ShoppingPriority,
    val buyBy: LocalDate?,
    val stockItemUid: String?,
    val groupId: Long? = null,
)

/** A saved expense or bill line, as the list update sees it. */
data class BoughtLine(
    val name: String,
    val quantityMilli: Long?,
    val unit: StockUnit?,
    val pack: PackSize?,
    val listUid: String?,
    val stockItemUid: String?,
)
