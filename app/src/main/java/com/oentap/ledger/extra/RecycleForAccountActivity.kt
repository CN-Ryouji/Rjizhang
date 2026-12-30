package com.oentap.ledger.extra

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import com.oentap.ledger.R
import com.oentap.ledger.account.AccountTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class RecycleForAccountActivity : RecycleListPage<ExtraRaw.DeletedAccount>(
    R.string.recycle_label_account, "个账户", { it.id }
) {
    override suspend fun load() {
        submit(withContext(Dispatchers.IO) { ExtraRaw.deletedAccounts(this@RecycleForAccountActivity) })
    }

    @Composable
    override fun RowContent(item: ExtraRaw.DeletedAccount) {
        val type = AccountTypes.nameOf(this, item.type)
        ItemName(item.name, listOf(type, item.remark).filter { it.isNotBlank() }.joinToString(" · "))
    }

    override suspend fun applySelection(ids: Set<Long>, restore: Boolean) {
        check(ExtraRaw.deletedAccounts(this).count { it.id in ids } == ids.size)
        ids.forEach { id ->
            if (restore) ExtraRaw.restoreAccount(this, id) else ExtraRaw.deleteAccountForever(this, id)
        }
        check(ExtraRaw.deletedAccounts(this).none { it.id in ids })
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, RecycleForAccountActivity::class.java)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
