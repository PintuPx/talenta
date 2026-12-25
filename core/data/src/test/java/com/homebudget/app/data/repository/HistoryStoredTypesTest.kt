package com.homebudget.app.data.repository

import com.homebudget.app.domain.history.HistoryKind
import com.homebudget.app.domain.history.HistoryKinds
import com.homebudget.app.domain.recurring.RepeatingHistoryTypes
import java.io.File
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every type that is saved with versions has a name and a filter in History. The types are read from the code that saves them. */
class HistoryStoredTypesTest {
    private val codec = File("src/main/java/com/homebudget/app/data/repository/SnapshotJsonCodec.kt")

    private fun storedTypes(): List<String> {
        val lookup = codec.readText().substringAfter("suspend fun current(").substringBefore("else -> throw")
        val written = Regex("(?m)^\\s*\"([a-z_]+)\" ->").findAll(lookup).map { it.groupValues[1] }.toList()
        val repeating = Regex("(?m)^\\s*RepeatingHistoryTypes\\.(\\w+) ->").findAll(lookup)
            .map { RepeatingHistoryTypes::class.java.getField(it.groupValues[1]).get(null) as String }.toList()
        return written + repeating
    }

    @Test
    fun everyTypeThatIsSavedHasAHistoryKind() {
        val types = storedTypes()
        // Fails if the code above no longer finds the list.
        assertTrue("found $types", types.containsAll(listOf("account", "transaction", "voucher", "shopping_item", "recurring_rule")))
        types.forEach { assertNotEquals("$it has no kind", HistoryKind.OTHER, HistoryKinds.kindOf(it, "EXPENSE")) }
    }
}
