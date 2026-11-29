package com.homebudget.app.domain.bill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** Supermarket GST bills that print each item on two rows: a name row, then a numbers row. */
class ReceiptParserTwoLineTest {

    private fun plain(vararg rows: String) = rows.map { OcrLine(it) }

    /** Synthetic bill: made-up shop, phone and GST number. Lines have no boxes, so order is kept. */
    private val twoLineBill = plain(
        "SAMPLE MART SUPERMARKET",
        "MAIN ROAD, TOWN.",
        "Phone: 9000000000",
        "GST: 00AAAAA0000A1Z0.",
        "Bill:B-26/-100001 Date:26/11/2026 21:45",
        "Item Description",
        "Gst% HsnCode MRP Rate Qty Total",
        "1 CHOCO STICK PISTA",
        "5 % 18069010 60.00 58.50 1.000 58.50",
        "2 TWO PIN PLUG",
        "18% 85391000 20.00 19.00 3.000 57.00",
        "3 MILK (ORANGE) 520ML",
        "0% 04011000 30.00 30.00 3.000 90.00",
        "4 BIG ONION KG",
        "0% 07011000 81.00 80.00 0.395 31.60",
        "5 COWPEA WHITE (PAYAR)",
        "0% 07011000 55.00 54:00 1.025 55.35",
        "ItemTotal Amt 309.30",
        "You have saved 16.85",
        "Round off: 0.00",
        "Grand Total 292.45",
        "GST% Net Amt GST Amt CGST Amt SGST Amt",
        "5.00 (#) 55.71 2.79 1.40 1.40",
        "Tender Cash 292.45",
        "No. of items: 5",
    )

    @Test
    fun twoLineItemsTakeTheirNameFromTheRowAbove() {
        val r = ReceiptParser.parse(twoLineBill)

        assertEquals(
            listOf(
                ParsedItem("CHOCO STICK PISTA", 5_850),
                ParsedItem("TWO PIN PLUG", 5_700),
                ParsedItem("MILK (ORANGE)", 9_000),
                ParsedItem("BIG ONION", 3_160),
                ParsedItem("COWPEA WHITE (PAYAR)", 5_535),
            ),
            r.items,
        )
        assertEquals(29_245L, r.total)
        assertEquals(r.total, r.itemsTotal)
    }

    @Test
    fun twoLineBillHeaderFieldsAreRead() {
        val r = ReceiptParser.parse(twoLineBill)

        assertEquals("SAMPLE MART SUPERMARKET", r.merchant)
        assertEquals(LocalDate.of(2026, 11, 26), r.date)
        assertEquals(LocalTime.of(21, 45), r.time)
    }

    @Test
    fun itemTotalRowIsNotAnItem() {
        val r = ReceiptParser.parse(twoLineBill)
        assertTrue(r.items.none { it.amount == 30_930L })
        assertTrue(r.items.none { it.description.contains("total", ignoreCase = true) })

        // Also on a plain single-line bill, with and without a space.
        val single = ReceiptParser.parse(plain("Shop", "Tea 20.00", "ItemTotal 20.00", "Item Total 20.00", "Grand Total 20.00"))
        assertEquals(listOf(ParsedItem("Tea", 2_000)), single.items)
        assertEquals(2_000L, single.total)
    }

    @Test
    fun numbersRowAfterASkippedRowIsNotPaired() {
        // The header row (GST / Qty / Total words) sits between "Item Description" and the numbers row.
        val r = ReceiptParser.parse(
            plain(
                "SAMPLE MART",
                "Item Description",
                "Gst% HsnCode MRP Rate Qty Total",
                "5 % 18069010 60.00 58.50 1.000 58.50",
                "Grand Total 58.50",
            )
        )
        assertEquals(emptyList<ParsedItem>(), r.items)
        assertEquals(5_850L, r.total)
    }

    @Test
    fun rowWithItsOwnAmountIsNotUsedAsAName() {
        // The row above already is a complete item, so the numbers-only row below gets no name.
        val r = ReceiptParser.parse(plain("Bread 45.00", "0% 19059020 45.00", "Grand Total 45.00"))
        assertEquals(listOf(ParsedItem("Bread", 4_500)), r.items)
    }

    @Test
    fun columnHeaderWithTotalWordDoesNotEndTheItems() {
        // Two-line bills: the "Gst% HsnCode ... Total" header must not end the item list.
        val r = ReceiptParser.parse(
            plain("Shop", "Gst% HsnCode MRP Rate Qty Total", "1 TEA", "5 % 09024020 20.00 20.00 1.000 20.00", "Grand Total 20.00")
        )
        assertEquals(ReceiptLayout.TWO_LINE, r.layout)
        assertEquals(listOf(ParsedItem("TEA", 2_000)), r.items)
        assertEquals(2_000L, r.total)
    }

    @Test
    fun twoLineBillIsDetected() {
        assertEquals(ReceiptLayout.TWO_LINE, ReceiptParser.parse(twoLineBill).layout)
    }

    @Test
    fun twoLineBillWithoutHsnHeaderIsDetectedFromItsRows() {
        val r = ReceiptParser.parse(
            plain(
                "SAMPLE MART",
                "1 TEA",
                "5 % 09024020 20.00 20.00 1.000 20.00",
                "2 SUGAR 1KG",
                "5 % 17019100 70.00 63.00 1.000 63.00",
                "Grand Total 83.00",
            )
        )
        assertEquals(ReceiptLayout.TWO_LINE, r.layout)
        assertEquals(listOf(ParsedItem("TEA", 2_000), ParsedItem("SUGAR", 6_300)), r.items)
    }

    @Test
    fun earlierSingleLineFormatKeepsTheOriginalRules() {
        // Same layout as the earlier sample bill: quantity, name and price on one row.
        val r = ReceiptParser.parse(
            plain("Fresh", "Market", "2 APPLE 1.00", "3 BANANA 1.50", "1 MILK 1.50", "TOTAL 4.00", "CASH 5.00", "CHANGE 1.00")
        )
        assertEquals(ReceiptLayout.SINGLE_LINE, r.layout)
        assertEquals(
            listOf(ParsedItem("APPLE", 100), ParsedItem("BANANA", 150), ParsedItem("MILK", 150)),
            r.items,
        )
        assertEquals(400L, r.total)
    }

    @Test
    fun singleLineBillNeverPairsRows() {
        // A single-line bill with one GST-style numbers row: no pairing outside the two-line layout.
        val r = ReceiptParser.parse(plain("Shop", "Tea 20.00", "Biscuits", "5 % 19053100 30.00 30.00 1.000 30.00", "Total 50.00"))
        assertEquals(ReceiptLayout.SINGLE_LINE, r.layout)
        assertEquals(listOf(ParsedItem("Tea", 2_000)), r.items)
    }

    @Test
    fun singleLineReceiptStillParsesAsBefore() {
        val r = ReceiptParser.parse(plain("Corner Store", "Tea 20.00", "Biscuits 2pcs 30.00", "Total 50.00"))
        assertEquals("Corner Store", r.merchant)
        assertEquals(listOf(ParsedItem("Tea", 2_000), ParsedItem("Biscuits", 3_000)), r.items)
        assertEquals(5_000L, r.total)
    }
}
