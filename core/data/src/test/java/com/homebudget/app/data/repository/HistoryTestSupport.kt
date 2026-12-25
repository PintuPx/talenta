package com.homebudget.app.data.repository

import com.homebudget.app.domain.history.AdminHistoryRow
import com.homebudget.app.domain.history.HistoryFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/** Every page of the History list in the current space, for tests. */
internal fun RoomHistoryRepository.observeAll(member: String? = null): Flow<List<AdminHistoryRow>> =
    observeList(HistoryFilter(memberId = member), MutableStateFlow(Int.MAX_VALUE))
        .filter { !it.loading }
        .map { it.rows }
