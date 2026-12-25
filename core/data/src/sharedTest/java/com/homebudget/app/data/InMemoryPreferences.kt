package com.homebudget.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A settings store held in memory, for tests that write settings many times in a row. The real file-backed store
 * replaces its file on every write, which the Windows test host can refuse for a moment when another process (a scanner,
 * the indexer) still holds the file; this keeps those tests about their own subject. File persistence itself is
 * covered by `SettingsRepositoryTest`.
 */
class InMemoryPreferences : DataStore<Preferences> {
    private val state = MutableStateFlow(preferencesOf())
    private val lock = Mutex()

    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        lock.withLock { transform(state.value).also { state.value = it } }
}
