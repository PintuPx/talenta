package com.homebudget.app.ui.bills

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The app is closed by the system while "Take N bought items off the list?" is open. Made-up data only. */
@RunWith(AndroidJUnit4::class)
class BillTakeOffRestoreTest : OldBillTestBase() {

    @Test
    fun theApprovedBillComesBackAsStoredAndASecondSaveKeepsItsStock() {
        listed("Rice")
        val h = SavedStateHandle(mapOf("id" to billId))
        val vm = open(h)
        vm.addLine("Rice", 1_000)
        vm.setCategory(vm.state.value.lines.single().key, pantry)
        vm.approve()
        await { vm.state.value.takeOffOffer != null }
        val stored = runBlocking { bills.items(billId) }.single()
        assertNotNull("Approve linked the line", stored.link.itemUid)

        val back = open(SavedStateHandle(h.keys().associateWith { h.get<Any?>(it) }))

        assertTrue(back.state.value.isPosted)
        assertNull(back.state.value.takeOffOffer)
        assertFalse("It is saved, so nothing is left to discard", back.state.value.dirty)
        assertEquals(stored.id, back.state.value.lines.single().id)

        back.approve()
        await { "Bill updated: 1 expense" in shown || back.state.value.stockQuestion != null }
        assertNull("It is in stock already", back.state.value.stockQuestion)
        assertEquals(stored, runBlocking { bills.items(billId) }.single())
        assertEquals(1, runBlocking { bills.transactionCount(billId) })
        assertEquals("Nothing leaves the list without a yes", listOf("Rice"), listNames())
    }
}
