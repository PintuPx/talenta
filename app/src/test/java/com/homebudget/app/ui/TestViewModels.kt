package com.homebudget.app.ui

import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import org.robolectric.Shadows.shadowOf

/**
 * Clears the view models a test creates, the way leaving a screen does.
 *
 * View models share Room flows with `SharingStarted.Eagerly` or `WhileSubscribed(5_000)`, so their
 * coroutines keep running after a test unless the view model is cleared. Left running, they touch
 * `Dispatchers.Main` while the next test sets or resets it, or read a database the test has closed;
 * both fail a later, unrelated test. Call [clear] first in `@After`, before the database is closed
 * and before `Dispatchers.resetMain()`.
 */
class TestViewModels {
    private val store = ViewModelStore()
    private val jobs = mutableListOf<Job>()
    private var count = 0

    /** Registers [vm] so [clear] clears it; returns it unchanged. */
    fun <T : ViewModel> track(vm: T): T {
        jobs += vm.viewModelScope.coroutineContext.job
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <V : ViewModel> create(modelClass: Class<V>): V = vm as V
        }
        ViewModelProvider(store, factory)["test-view-model-${count++}", vm.javaClass]
        return vm
    }

    /** Clears every tracked view model (onCleared, scope cancelled) and waits until its work has stopped. */
    fun clear() {
        store.clear()
        val onMainLooper = Looper.myLooper() == Looper.getMainLooper()
        val deadline = System.currentTimeMillis() + 10_000
        // Cancelled coroutines may resume on the main looper, so it keeps running while this waits.
        while (jobs.any { !it.isCompleted }) {
            check(System.currentTimeMillis() < deadline) { "View model work did not stop within 10 seconds of clear()" }
            if (onMainLooper) shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        jobs.clear()
    }
}
