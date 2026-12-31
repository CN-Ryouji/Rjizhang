package com.oentap.ledger.account

import com.oentap.ledger.data.entity.AccountEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountBookScopeTest {

    @Test fun scopesAccountsByTheirBookList() {
        val account = AccountEntity(books = listOf(2L, 5L))

        assertTrue(account.belongsToBook(2L))
        assertTrue(account.belongsToBook(5L))
        assertFalse(account.belongsToBook(3L))
    }

    @Test fun emptyBookListRemainsAvailableToEveryBook() {
        val account = AccountEntity()

        assertTrue(account.belongsToBook(1L))
        assertTrue(account.belongsToBook(42L))
    }
}
