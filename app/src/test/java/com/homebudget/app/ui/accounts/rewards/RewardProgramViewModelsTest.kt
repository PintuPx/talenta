package com.homebudget.app.ui.accounts.rewards

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.homebudget.app.domain.model.RewardProgram
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The reward program form and page, and the reading of typed points (made-up data). */
@RunWith(AndroidJUnit4::class)
class RewardProgramViewModelsTest {
    private lateinit var h: RewardTestHarness

    @Before
    fun setUp() {
        h = RewardTestHarness()
    }

    @After
    fun tearDown() = h.close()

    private fun add(points: Long? = null): Long = runBlocking {
        h.programs.save(RewardProgram(name = "Fake Points", points = points, pointsAsOf = points?.let { h.now }))
    }

    private fun stored(id: Long): RewardProgram? = runBlocking { h.programs.get(id) }

    private fun all(): List<RewardProgram> = runBlocking { h.programs.observePrograms().first() }

    private fun form(id: Long = 0): RewardProgramEditViewModel {
        val vm = h.viewModels.track(
            RewardProgramEditViewModel(h.programs, h.messages, SavedStateHandle(mapOf("id" to id)), h.today, h.space),
        )
        h.waitFor { vm.state.value.form != null }
        return vm
    }

    private fun page(id: Long): RewardProgramViewModel {
        val vm = h.viewModels.track(
            RewardProgramViewModel(h.programs, h.messages, SavedStateHandle(mapOf("id" to id)), h.today),
        )
        h.waitFor { vm.state.value.program != null }
        return vm
    }

    private fun RewardProgramEditViewModel.current() = state.value.form!!

    private fun awaitMessage(text: String) = h.waitFor { h.shown.toList() == listOf(text) }

    // ---- Form ----

    @Test
    fun pointsNeedADate() {
        val vm = form()
        vm.setName("Fake Points")
        vm.setPoints("500")

        vm.save()

        h.waitFor { vm.current().pointsAsOfError == "Enter the date of the points." }
        assertEquals(emptyList<RewardProgram>(), all())
    }

    @Test
    fun aPointsDateAfterTodayIsRefused() {
        val vm = form()
        vm.setName("Fake Points")
        vm.setPoints("500")
        vm.setPointsAsOf(h.now.plusDays(1))

        vm.save()

        h.waitFor { vm.current().pointsAsOfError == "The date can't be later than today." }
        assertEquals(emptyList<RewardProgram>(), all())
    }

    @Test
    fun pointsWithTodaysDateAreSaved() {
        val vm = form()
        vm.setName("Fake Points")
        vm.setPoints("500")
        vm.setPointsAsOf(h.now)

        vm.save()

        awaitMessage("Reward program saved")
        assertEquals(500L, all().single().points)
        assertEquals(h.now, all().single().pointsAsOf)
    }

    @Test
    fun clearingThePointsClearsTheDate() {
        val id = add(points = 500)
        val vm = form(id)

        vm.setPoints("")
        h.waitFor { vm.current().pointsAsOf == null }
        vm.save()

        awaitMessage("Reward program updated")
        assertNull(stored(id)!!.points)
        assertNull(stored(id)!!.pointsAsOf)
    }

    @Test
    fun aMembersEditOfFieldsAndActiveIsOneRequest() {
        val id = add()
        h.asMember()
        val vm = form(id)
        vm.setName("Fake Points Renamed")
        vm.setActive(false)

        vm.save()

        awaitMessage(APPROVAL_TEXT)
        val request = h.pending().single()
        runBlocking { h.review.approve(request.entryId, emptyMap()) }
        assertEquals("Fake Points Renamed", stored(id)!!.name)
        assertEquals(false, stored(id)!!.active)
    }

    @Test
    fun aMembersSaveWithoutAChangeSendsNothing() {
        val id = add(points = 500)
        h.asMember()
        val vm = form(id)

        vm.save()

        awaitMessage("Reward program updated")
        assertEquals(0, h.pending().size)
    }

    // ---- Page ----

    @Test
    fun updatePointsReplacesTheBalance() {
        val id = add(points = 500)
        val vm = page(id)
        vm.openPointsDialog()
        vm.setNewPoints("2,000")

        vm.savePoints()

        awaitMessage("Points updated")
        assertEquals(2_000L, stored(id)!!.points)
        assertEquals(h.now, stored(id)!!.pointsAsOf)
    }

    @Test
    fun aLaterDateInUpdatePointsIsRefused() {
        val id = add(points = 500)
        val vm = page(id)
        vm.openPointsDialog()
        vm.setNewPoints("900")
        vm.setNewPointsDate(h.now.plusDays(1))

        vm.savePoints()

        h.waitFor { vm.state.value.pointsDialog?.dateError == "The date can't be later than today." }
        assertEquals(500L, stored(id)!!.points)
    }

    @Test
    fun aMembersSaveOfTheSamePointsAndDateSendsNothing() {
        val id = add(points = 500)
        h.asMember()
        val vm = page(id)
        vm.openPointsDialog()
        vm.setNewPoints("500")

        vm.savePoints()

        awaitMessage("Points updated")
        assertEquals(0, h.pending().size)
    }

    @Test
    fun deleteRemovesTheProgramAndClosesThePage() {
        val id = add()
        val vm = page(id)

        vm.delete()

        h.waitFor { vm.finished.value }
        awaitMessage("Reward program deleted")
        assertNull(stored(id))
    }

    // ---- Typed points ----

    @Test
    fun groupingMarksAreAccepted() {
        assertEquals(1_250L to null, parsePoints("1,250"))
    }

    @Test
    fun emptyPointsAreNeitherAValueNorAProblem() {
        assertEquals(null to null, parsePoints("  "))
    }

    @Test
    fun lettersAreRefused() {
        assertEquals(null to "Enter whole points, for example 1250.", parsePoints("12a"))
    }

    @Test
    fun theLargestPointsBalanceIsAccepted() {
        assertEquals(1_000_000_000L to null, parsePoints("1,000,000,000"))
    }

    @Test
    fun tooManyPointsAreRefused() {
        assertEquals(null to "Enter points from 0 to 1,000,000,000.", parsePoints("1000000001"))
        assertEquals(null to "Enter points from 0 to 1,000,000,000.", parsePoints("99999999999999999999"))
    }
}
