package com.oentap.ledger.transfer.import

import com.oentap.ledger.data.entity.AccountEntity
import org.junit.Assert.*
import org.junit.Test

class ImportAccountTest {
    @Test fun xlsUsesBothTransferSidesAndKeepsBorrowersSeparate() {
        val transfer = RawTable("转账", listOf(
            listOf("转账日期", "转账类别", "金额", "转出账户", "转入账户"),
            listOf("2025-04-30", "账户互转", "15", " 钱包 ", "银行卡")
        ))
        val loans = RawTable("借贷", listOf(
            listOf("借贷日期", "借贷类别", "金额", "借贷对象", "账户"),
            listOf("2025-05-01", "借入", "30", "钱包", "银行卡"),
            listOf("2025-05-02", "还款", "20", "钱包", "银行卡")
        ))
        val result = BillParser.parse(ImportSource.XXJZ, "books.XLS", listOf(transfer, loans))
        val wallet = BillAccount("钱包", false)
        val bank = BillAccount("银行卡", false)
        val borrower = BillAccount("钱包", true)
        assertTrue(result.autoCreateAccounts)
        assertEquals(setOf(wallet, bank, borrower), result.accounts)
        assertEquals(borrower, result.rows[1].account)
        assertEquals(borrower, result.rows[2].secondAccount)
        assertEquals(setOf(wallet, bank), result.copy(rows = result.rows.take(1)).accounts)
        assertFalse(result.copy(fileName = "books.csv").autoCreateAccounts)
    }

    @Test fun accountSelectionChecksBookAndRole() {
        val key = BillAccount("钱包", false)
        val account = AccountEntity(name = "钱包", books = listOf(2L))
        assertTrue(key.accepts(account, 2L))
        assertTrue(key.accepts(account.copy(books = emptyList()), 1L))
        assertFalse(key.accepts(account, 1L))
        assertFalse(key.accepts(account.copy(isDelete = true), 2L))
        assertFalse(key.accepts(account.copy(type = AccountEntity.TYPE_BORROW), 2L))
    }
}
