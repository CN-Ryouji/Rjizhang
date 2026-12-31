package com.oentap.ledger.account

import com.oentap.ledger.data.dao.BalanceEntry
import com.oentap.ledger.data.entity.DetailEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountBalancesTest {
    @Test fun sumsBothSidesAcrossBooksBeforeRounding() {
        val totals = mutableMapOf<Long, Double>()
        AccountRepository.accumulateBalances(totals, listOf(
            BalanceEntry(DetailEntity.TYPE_INCOME, 1, 0, 80.004, 0.0, 0.0),
            BalanceEntry(DetailEntity.TYPE_SPEEDING, 1, 0, 5.0, 4.0, 0.0),
            BalanceEntry(DetailEntity.TYPE_TRANSFER, 1, 2, 10.0, 12.0, 9.5)
        ))
        AccountRepository.accumulateBalances(totals, listOf(
            BalanceEntry(DetailEntity.TYPE_SYSTEM, 1, 0, 0.004, 0.0, 0.0),
            BalanceEntry(DetailEntity.TYPE_BORROW, 2, 1, 2.0, 0.0, 0.0),
            BalanceEntry(DetailEntity.TYPE_TRANSFER, 2, 2, 3.0, 3.0, 2.5)
        ))
        assertEquals(mapOf(1L to 66.01, 2L to 7.0), totals.mapValues { AccountRepository.round(it.value) })
    }
}
