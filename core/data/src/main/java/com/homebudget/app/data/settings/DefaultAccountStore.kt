package com.homebudget.app.data.settings

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** Remembers the chosen default account (by uid) separately for each space. */
interface DefaultAccountStore {
    fun uid(space: Space): Flow<String?>
    suspend fun setUid(space: Space, uid: String?)
}

/** Keeps the choice in memory only; used by tests that don't need persistence. */
class InMemoryDefaultAccountStore : DefaultAccountStore {
    private val values = MutableStateFlow<Map<Space, String>>(emptyMap())
    override fun uid(space: Space): Flow<String?> = values.map { it[space] }
    override suspend fun setUid(space: Space, uid: String?) {
        values.value = if (uid == null) values.value - space else values.value + (space to uid)
    }
}
