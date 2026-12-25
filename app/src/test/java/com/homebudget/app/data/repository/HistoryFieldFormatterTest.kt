package com.homebudget.app.data.repository

import com.homebudget.app.data.db.FloatingTime
import com.homebudget.app.domain.model.AccountType
import com.homebudget.app.domain.model.PaymentMethodType
import com.homebudget.app.domain.money.MoneyFormatter
import com.homebudget.app.ui.common.DateFormats
import com.homebudget.app.ui.common.label
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.homebudget.app.domain.history.HistoryChange
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

class HistoryFieldFormatterTest {
    private val formatter = HistoryFieldFormatter(MoneyFormatter("INR"), ZoneOffset.UTC)

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun reminderDaysReadAsTheFormChoices() {
        fun text(value: String) = formatter.value("recurring_rule_version", "reminderDays", json("""{"reminderDays":$value}"""))
        assertEquals("Off", text("null"))
        assertEquals("On the day", text("0"))
        assertEquals("1 day before", text("1"))
        assertEquals("3 days before", text("3"))
        assertEquals("7 days before", text("7"))
        assertEquals(
            listOf(HistoryChange("Reminder settings updated", "Off", "3 days before")),
            formatter.diff("recurring_rule_version", json("""{"reminderDays":3}"""), json("""{"reminderDays":null}""")),
        )
        // A version written before v8 has no value: that is Off, not a change.
        assertTrue(formatter.diff("recurring_rule_version", json("""{"reminderDays":null}"""), json("{}")).isEmpty())
    }

    @Test
    fun accountTypeLabelsMatchTheRestOfTheApp() {
        AccountType.entries.forEach { assertEquals(it.label(), HistoryFieldFormatter.accountTypeLabel(it)) }
    }

    @Test
    fun everyMoneyFieldIsFormattedAndNullMoneyIsADash() {
        HistoryFieldFormatter.MONEY_FIELDS.forEach { key ->
            assertEquals(key, "₹1,200.00", formatter.value("transaction", key, json("""{"$key":120000}""")))
        }
        assertEquals("—", formatter.value("bill", "total", json("""{"total":null}""")))
        assertEquals("—", formatter.value("bill", "total", json("""{}""")))
    }

    @Test
    fun floatingAndInstantTimesUseTheAppDateFormats() {
        val stored = 1_795_652_580L
        val local = FloatingTime.fromStored(stored)
        val expected = "${local.format(DateFormats.date)} · ${local.format(DateFormats.time)}"
        listOf("occurredAt", "startAt", "billDate").forEach { key ->
            assertEquals(key, expected, formatter.value("transaction", key, json("""{"$key":$stored}""")))
        }
        // Real instants are epoch millis; the UTC zone above makes the wall clock equal to the floating one.
        listOf("closedAt", "recordedAt", "lastSeenAt").forEach { key ->
            assertEquals(key, expected, formatter.value("month_lock", key, json("""{"$key":${stored * 1000}}""")))
        }
    }

    @Test
    fun booleansAndEnumsReadNaturallyButUserTextIsLeftAlone() {
        assertEquals("Yes", formatter.value("transaction", "isRefund", json("""{"isRefund":true}""")))
        assertEquals("No", formatter.value("category", "active", json("""{"active":false}""")))
        assertEquals("Transfer", formatter.value("transaction", "type", json("""{"type":"TRANSFER"}""")))
        assertEquals("Admin", formatter.value("member", "role", json("""{"role":"ADMIN"}""")))
        assertEquals("Every 2 weeks", formatter.value("recurring_rule", "frequency", json("""{"frequency":"WEEKLY","interval":2}""")))
        // Text the user typed is never re-cased, even when it looks like a constant.
        assertEquals("ATM", formatter.value("transaction", "payee", json("""{"payee":"ATM"}""")))
        assertEquals("true", formatter.value("transaction", "note", json("""{"note":"true"}""")))
        assertEquals("120000", formatter.value("transaction", "note", json("""{"note":"120000"}""")))
    }

    private val linesJson = """{"lines":[
        {"id":1,"uid":"l1","position":0,"item":"Tomato","categoryUid":"cat-veg","amount":4050},
        {"id":2,"uid":"l2","position":1,"item":"","categoryUid":"cat-gone","amount":120000,"systemAdded":true}
    ]}"""

    @Test
    fun itemsAreOneReadableLineEachWithGroupAndFlag() {
        val f = formatter.withCategoryLabels(mapOf("cat-veg" to "Vegetables"))
        assertEquals("Items", f.label("lines"))
        assertFalse(f.isHidden("lines"))
        assertEquals(
            "Tomato · ₹40.50 · Vegetables\nItem 2 · ₹1,200.00 · Linked entry cat-gone (added by the app)",
            f.value("transaction", "lines", json(linesJson)),
        )
    }

    @Test
    fun aLinesQuantityAndUnitAreShown() {
        val f = formatter.withCategoryLabels(mapOf("cat-veg" to "Vegetables"))
        val lines = """{"lines":[
            {"uid":"l1","item":"Tomato","categoryUid":"cat-veg","amount":4050,"quantityMilli":1500,"unit":"KG"},
            {"uid":"l2","item":"Lemon","categoryUid":"cat-veg","amount":1000,"quantityMilli":4000}
        ]}"""
        assertEquals(
            "Tomato · 1.5 kg · ₹40.50 · Vegetables\nLemon · 4 · ₹10.00 · Vegetables",
            f.value("transaction", "lines", json(lines)),
        )
    }

    @Test
    fun noItemsIsADash() {
        assertEquals("—", formatter.value("transaction", "lines", json("""{"lines":[]}""")))
        assertEquals("—", formatter.value("transaction", "lines", json("""{}""")))
    }

    @Test
    fun internalFieldsAreHiddenAndLabelsAreSentenceCase() {
        listOf(
            "id", "uid", "isPrivate", "colorArgb", "iconKey", "sortOrder", "createdAt", "updatedAt", "accountUid",
            "memberId", "interval", "postedCount", "syncFormat", "tombstone", "imageFile", "ocrText",
        ).forEach { assertTrue(it, formatter.isHidden(it)) }
        listOf("amount", "payee", "note", "occurredAt", "name", "closedAt", "month").forEach { assertFalse(it, formatter.isHidden(it)) }
        assertEquals("Occurred at", formatter.label("occurredAt"))
        assertEquals("Opening balance", formatter.label("openingBalance"))
        assertEquals("Limit", formatter.label("limitAmount"))
        assertEquals("Repeats", formatter.label("frequency"))
    }

    @Test
    fun cardFieldsHaveTheirOwnLabelsAndTheDefaultPaymentAccountShowsItsName() {
        assertEquals("Credit limit", formatter.label("creditLimit"))
        assertEquals("Balance date", formatter.label("balanceDate"))
        assertEquals("Statement day", formatter.label("statementDay"))
        assertEquals("Payment due after", formatter.label("paymentDueDays"))
        assertEquals("Default payment account", formatter.label("defaultPaymentAccountUid"))
        listOf("creditLimit", "balanceDate", "statementDay", "paymentDueDays", "defaultPaymentAccountUid")
            .forEach { assertFalse(it, formatter.isHidden(it)) }
        assertEquals("₹50,000.00", formatter.value("account", "creditLimit", json("""{"creditLimit":5000000}""")))
        val stored = FloatingTime.toStored(LocalDateTime.of(2026, 11, 1, 0, 0))
        assertEquals(
            LocalDate.of(2026, 11, 1).format(DateFormats.date),
            formatter.value("account", "balanceDate", json("""{"balanceDate":$stored}""")),
        )
        assertEquals("5", formatter.value("account", "statementDay", json("""{"statementDay":5}""")))
        assertEquals("—", formatter.value("account", "creditLimit", json("""{"creditLimit":null}""")))
        val named = formatter.withUidLabels(mapOf("acc-1" to "Fake Salary Account"))
        assertEquals(
            "Fake Salary Account",
            named.value("account", "defaultPaymentAccountUid", json("""{"defaultPaymentAccountUid":"acc-1"}""")),
        )
        assertEquals(
            "Linked entry acc-gone",
            named.value("account", "defaultPaymentAccountUid", json("""{"defaultPaymentAccountUid":"acc-gone"}""")),
        )
    }

    private val dueDates = formatter.withCycleDueDates { _, cycle -> LocalDate.of(2027, 1, 1).plusMonths(cycle.toLong()) }

    private fun day(date: LocalDate) = date.format(DateFormats.date)

    @Test
    fun repeatingCyclesPausesAndPeopleUseTheirOwnWording() {
        val skipped = dueDates.diff("recurring_cycle", json("""{"ruleUid":"r","cycle":2,"state":"SKIPPED"}"""), json("{}"))
        assertEquals(listOf(HistoryChange("Skipped ${day(LocalDate.of(2027, 3, 1))}", "—", "Yes")), skipped)

        val recorded = dueDates.diff("recurring_cycle", json("""{"ruleUid":"r","cycle":0,"state":"RECORDED"}"""), json("{}"))
        assertEquals(listOf(HistoryChange("Added ${day(LocalDate.of(2027, 1, 1))}", "—", "Yes")), recorded)

        val kept = dueDates.diff("recurring_cycle", json("""{"ruleUid":"r","cycle":1,"state":"KEPT"}"""), json("{}"))
        assertEquals(listOf(HistoryChange("Deleted, outstanding kept", "—", day(LocalDate.of(2027, 2, 1)))), kept)

        // Nothing changed: no line at all.
        assertEquals(
            emptyList<HistoryChange>(),
            dueDates.diff("recurring_cycle", json("""{"cycle":1,"state":"KEPT"}"""), json("""{"cycle":1,"state":"KEPT"}""")),
        )

        val pausedAt = Instant.parse("2027-02-10T10:00:00Z").toEpochMilli()
        val resumedAt = Instant.parse("2027-03-12T10:00:00Z").toEpochMilli()
        val open = json("""{"fromCycle":1,"toCycle":null,"pausedAt":$pausedAt,"resumedAt":null}""")
        val closed = json("""{"fromCycle":1,"toCycle":3,"pausedAt":$pausedAt,"resumedAt":$resumedAt}""")
        assertEquals(
            listOf(HistoryChange("Paused", "—", day(LocalDate.of(2027, 2, 10)))),
            formatter.diff("recurring_pause", open, json("{}")),
        )
        assertEquals(
            listOf(HistoryChange("Resumed", "—", day(LocalDate.of(2027, 3, 12)))),
            formatter.diff("recurring_pause", closed, open),
        )

        val people = formatter.withUidLabels(mapOf("person-1" to "Fake Person"))
        assertEquals(
            listOf(HistoryChange("For person", "—", "Fake Person")),
            people.diff("recurring_rule_member", json("""{"ruleUid":"r","personUid":"person-1"}"""), json("{}")),
        )
    }

    @Test
    fun aMembersMoveShowsAsPositionCountedFromOne() {
        val older = json("""{"name":"Riya","active":true,"sortOrder":2}""")
        val newer = json("""{"name":"Riya","active":true,"sortOrder":0}""")
        assertEquals(listOf(HistoryChange("Position", "3", "1")), formatter.diff("family_person", newer, older))
        assertEquals(emptyList<HistoryChange>(), formatter.diff("family_person", newer, newer))
    }

    @Test
    fun noPositionIsShownWhenOneVersionHasNoNumber() {
        val without = json("""{"name":"Riya","active":true}""")
        val with = json("""{"name":"Riya","active":true,"sortOrder":2}""")
        assertEquals(emptyList<HistoryChange>(), formatter.diff("family_person", with, without))
        assertEquals(emptyList<HistoryChange>(), formatter.diff("family_person", without, with))
        // Another change of the same version is still listed, on its own.
        val inactive = json("""{"name":"Riya","active":false,"sortOrder":2}""")
        assertEquals(listOf(HistoryChange("Active", "Yes", "No")), formatter.diff("family_person", inactive, without))
    }

    @Test
    fun otherTypesShowNoPosition() {
        val older = json("""{"name":"Fake","sortOrder":2}""")
        val newer = json("""{"name":"Fake","sortOrder":0}""")
        assertEquals(emptyList<HistoryChange>(), formatter.diff("category", newer, older))
        assertEquals(emptyList<HistoryChange>(), formatter.diff("account", newer, older))
    }

    @Test
    fun aVersionsAmountIsLabelledFromItsFirstDueDate() {
        val start = LocalDateTime.of(2027, 1, 5, 9, 0)
        val version = json(
            """{"effectiveFromCycle":3,"anchorCycle":1,"amount":7500,"frequency":"WEEKLY","interval":2,"startAt":${FloatingTime.toStored(start)}}""",
        )
        // Cycle 3 with anchor 1 is two steps of two weeks after the start.
        val expected = "Amount from ${day(start.plusWeeks(4).toLocalDate())}"
        assertEquals(expected, formatter.label("recurring_rule_version", "amount", version))
        val changes = formatter.diff("recurring_rule_version", version, json("{}"))
        assertEquals(HistoryChange(expected, "—", "₹75.00"), changes.single { it.field == expected })
        // A snapshot without a schedule keeps the plain label; other entities keep theirs.
        assertEquals("Amount", formatter.label("recurring_rule_version", "amount", json("""{"amount":1}""")))
        assertEquals("Amount", formatter.label("transaction", "amount", version))
    }

    @Test
    fun ruleHeaderModesReadAsTheOptionsTheUserPicks() {
        assertEquals("Ask me first", formatter.value("recurring_rule", "executionMode", json("""{"executionMode":"ASK"}""")))
        assertEquals("Automatically add", formatter.value("recurring_rule", "executionMode", json("""{"executionMode":"AUTO"}""")))
        assertEquals("When due", formatter.label("executionMode"))
        listOf("trackedFromCycle", "endCycle", "effectiveFromCycle", "anchorCycle").forEach { assertTrue(it, formatter.isHidden(it)) }
    }

    @Test
    fun aFormat1RuleIsReadThroughTheLegacyMapping() {
        val start = FloatingTime.toStored(LocalDateTime.of(2026, 11, 26, 9, 0))
        val legacy = json(
            """{"uid":"r1","type":"EXPENSE","amount":99900,"accountUid":"a","toAccountUid":null,"categoryUid":null,""" +
                """"isRefund":false,"note":"n","payee":"Fake Rent","frequency":"MONTHLY","interval":3,"startAt":$start,""" +
                """"postedCount":4,"active":false,"createdAt":1,"updatedAt":2000,"isPrivate":false,"amountChanges":true}""",
        )
        val view = formatter.legacyRuleView(legacy)
        assertEquals("ASK", view["executionMode"].toString().trim('"'))
        assertEquals("4", view["trackedFromCycle"].toString())
        assertEquals("VARIABLE", view["amountMode"].toString().trim('"'))
        assertEquals("true", view["paused"].toString())
        assertEquals("99900", view["amount"].toString())
        assertEquals("Every 3 months", formatter.value("recurring_rule", "frequency", view))
        assertEquals("Yes", formatter.value("recurring_rule", "paused", view))
        assertEquals("Changes each time", formatter.value("recurring_rule", "amountMode", view))
        // The raw v6 counters are not part of the view; an unreadable snapshot is returned as it is.
        assertFalse(view.containsKey("postedCount") || view.containsKey("active") || view.containsKey("amountChanges"))
        val unreadable = json("""{"uid":"x","amount":5}""")
        assertEquals(unreadable, formatter.legacyRuleView(unreadable))
        val active = formatter.legacyRuleView(json(legacy.toString().replace("\"active\":false", "\"active\":true")))
        assertEquals("false", active["paused"].toString())
    }

    @Test
    fun aFormat1AndAFormat2RuleCanBeComparedOnTheirCommonFields() {
        val older = json("""{"executionMode":"ASK","trackedFromCycle":2,"amount":5}""")
        val newer = json("""{"executionMode":"AUTO","trackedFromCycle":2,"deletedAt":${Instant.parse("2027-03-12T10:00:00Z").toEpochMilli()}}""")
        assertEquals(
            listOf(HistoryChange("When due", "Ask me first", "Automatically add")),
            formatter.diff("recurring_rule", newer, older, commonKeysOnly = true),
        )
        val all = formatter.diff("recurring_rule", newer, older).map { it.field }
        assertEquals(listOf("Amount", "Deleted", "When due"), all)
    }

    @Test
    fun aCategoryVersionWrittenBeforeTrackStockShowsNoTrackStockChange() {
        val newer = json("""{"name":"Fake New","trackStock":true}""")

        assertEquals(
            listOf(HistoryChange("Name", "Fake Old", "Fake New")),
            formatter.diff("category", newer, json("""{"name":"Fake Old"}""")),
        )
        // A key that is there with null is a value of its own.
        assertEquals(
            listOf(HistoryChange("Track stock", "—", "Yes")),
            formatter.diff("category", newer, json("""{"name":"Fake New","trackStock":null}""")),
        )
    }

    @Test
    fun paymentMethodTypeLabelsMatchTheRestOfTheApp() {
        PaymentMethodType.entries.forEach {
            assertEquals(it.label(), HistoryFieldFormatter.paymentMethodTypeLabel(it))
        }
        assertEquals("UPI", formatter.value("payment_method", "type", json("""{"type":"UPI"}""")))
        assertEquals("Wallet app", formatter.value("payment_method", "type", json("""{"type":"WALLET_APP"}""")))
    }

    @Test
    fun methodAndPurposeFieldsShowNamesAndTheirOwnLabels() {
        val named = formatter.withUidLabels(
            mapOf("m-1" to "Fake Pay", "p-1" to "Fake Trip", "a-1" to "Fake Bank", "a-2" to "Fake Wallet"),
        )
        listOf("paymentMethodUid", "purposeUid", "accountUids", "defaultAccountUids")
            .forEach { assertFalse(it, named.isHidden(it)) }
        assertEquals("Payment method", named.label("paymentMethodUid"))
        assertEquals("Purpose", named.label("purposeUid"))
        assertEquals("Accounts", named.label("accountUids"))
        assertEquals("Default for", named.label("defaultAccountUids"))
        assertEquals("Active", named.label("active"))
        assertEquals("Fake Pay", named.value("transaction", "paymentMethodUid", json("""{"paymentMethodUid":"m-1"}""")))
        assertEquals("Fake Trip", named.value("bill", "purposeUid", json("""{"purposeUid":"p-1"}""")))
        assertEquals(
            "Fake Bank, Fake Wallet",
            named.value("payment_method", "accountUids", json("""{"accountUids":["a-1","a-2"]}""")),
        )
        assertEquals("—", named.value("payment_method", "defaultAccountUids", json("""{"defaultAccountUids":[]}""")))
        assertEquals("—", named.value("transaction", "purposeUid", json("""{"purposeUid":null}""")))
    }

    @Test
    fun aMissingMethodPurposeOrAccountReadsAsALinkedEntry() {
        assertEquals(
            "Linked entry m-gone",
            formatter.value("transaction", "paymentMethodUid", json("""{"paymentMethodUid":"m-gone"}""")),
        )
        assertEquals(
            "Linked entry p-gone",
            formatter.value("transaction", "purposeUid", json("""{"purposeUid":"p-gone"}""")),
        )
        assertEquals(
            "Linked entry a-gone",
            formatter.value("payment_method", "accountUids", json("""{"accountUids":["a-gone"]}""")),
        )
    }
}
