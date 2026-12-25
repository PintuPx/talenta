package com.homebudget.app.data.repository

import com.homebudget.app.domain.history.HistoryChange
import com.homebudget.app.domain.money.MoneyFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryStockLabelsTest {
    private val formatter = HistoryFieldFormatter(MoneyFormatter("INR"))
        .withCategoryLabels(mapOf("c1" to "Groceries"))
        .withUidLabels(mapOf("i2" to "Basmati rice"))

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    private val item = json(
        """{"id":1,"uid":"i1","name":"Rice","nameKey":"rice","unit":"KG","packMilli":500000,"packUnit":"G",
           "categoryUid":"c1","lowStockMilli":1500,"keepDays":30,"isPrivate":false,"createdAt":1,"updatedAt":1}""",
    )

    @Test
    fun aNewStockItemShowsReadableFieldsAndNoInternalOnes() {
        assertEquals(
            listOf(
                HistoryChange("Category", "—", "Groceries"),
                HistoryChange("Keeps for (days)", "—", "30"),
                HistoryChange("Low stock level", "—", "1.5 kg"),
                HistoryChange("Name", "—", "Rice"),
                HistoryChange("Pack size", "—", "500 g"),
                HistoryChange("Pack unit", "—", "g"),
                HistoryChange("Unit", "—", "kg"),
            ),
            formatter.diff("stock_item", item, JsonObject(emptyMap())),
        )
    }

    @Test
    fun aMergeNamesTheItem() {
        val merged = JsonObject(item + json("""{"mergedIntoUid":"i2"}"""))

        assertEquals(
            listOf(HistoryChange("Merged into", "—", "Basmati rice")),
            formatter.diff("stock_item", merged, item),
        )
    }

    @Test
    fun aBillLineShowsQuantityPackAndStockItem() {
        val before = json(
            """{"uid":"b1","description":"Rice","categoryUid":"c1","quantityMilli":1500,"unit":"KG"}""",
        )
        val after = json(
            """{"uid":"b1","description":"Rice","categoryUid":"c1","quantityMilli":500000,"unit":"G",
               "packMilli":500000,"packUnit":"G","stockItemUid":"i2","stockPicked":true}""",
        )

        assertEquals(
            listOf(
                HistoryChange("Pack size", "—", "500 g"),
                HistoryChange("Pack unit", "—", "g"),
                HistoryChange("Quantity", "1.5 kg", "500 g"),
                HistoryChange("Stock item", "—", "Basmati rice"),
                HistoryChange("Unit", "kg", "g"),
            ),
            formatter.diff("bill_item", after, before),
        )
    }

    @Test
    fun aBillLineWithOnlyANewLinkShowsIt() {
        val before = json("""{"uid":"b1","description":"Rice","stockItemUid":null}""")
        val after = json("""{"uid":"b1","description":"Rice","stockItemUid":"i2"}""")

        assertEquals(
            listOf(HistoryChange("Stock item", "—", "Basmati rice")),
            formatter.diff("bill_item", after, before),
        )
    }

    @Test
    fun aBillLineWithAFreeTextUnitShowsThePlainQuantity() {
        val before = json("""{"uid":"b1","quantityMilli":1000,"unit":"bunch"}""")
        val after = json("""{"uid":"b1","quantityMilli":2000,"unit":"bunch"}""")

        assertEquals(
            listOf(HistoryChange("Quantity", "1", "2")),
            formatter.diff("bill_item", after, before),
        )
    }

    @Test
    fun aListItemShowsQuantityPriorityAndStockItem() {
        val before = json("""{"uid":"s1","name":"Rice","quantityMilli":5000,"unit":"KG","priority":"NEEDED"}""")
        val after = json(
            """{"uid":"s1","name":"Rice","quantityMilli":3000,"unit":"KG","priority":"MUST_BUY","stockItemUid":"i2"}""",
        )

        assertEquals(
            listOf(
                HistoryChange("Priority", "Needed", "Must buy"),
                HistoryChange("Quantity", "5 kg", "3 kg"),
                HistoryChange("Stock item", "—", "Basmati rice"),
            ),
            formatter.diff("shopping_item", after, before),
        )
    }
}
