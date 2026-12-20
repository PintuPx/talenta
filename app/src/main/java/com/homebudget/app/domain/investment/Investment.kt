package com.homebudget.app.domain.investment

import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

data class InvestmentValue(
    val accountId: Long,
    val valueMinor: Long,
    val recordedAt: Long,
    /** Local date of [recordedAt]; transfers dated after it are added to the value (D2.3). */
    val valueDate: LocalDate,
)

interface InvestmentRepository {
    fun observeLatestValues(): Flow<List<InvestmentValue>>
    suspend fun recordValue(accountId: Long, valueMinor: Long)
}
