package com.oentap.ledger.main.entry

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.oentap.ledger.R
import com.oentap.ledger.ui.LedgerSegments

@Composable
internal fun EntryModeTabs(selectedMode: Int, onSelect: (Int) -> Unit) {
    val tabs = listOf(
        stringResource(R.string.speeding),
        stringResource(R.string.income),
        stringResource(R.string.transfer),
        stringResource(R.string.borrow)
    )
    val icons = listOf(R.drawable.ot_expense, R.drawable.ot_income, R.drawable.ot_swap, R.drawable.ot_loan)
    LedgerSegments(tabs, selectedMode,
        Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp), icons, onSelect)
}
