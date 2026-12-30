package com.oentap.ledger.extra

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import com.oentap.ledger.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class RecycleForBookActivity : RecycleListPage<ExtraRaw.DeletedBook>(
    R.string.recycle_label_book, "个账本", { it.id }
) {
    override suspend fun load() {
        submit(withContext(Dispatchers.IO) { ExtraRaw.deletedBooks(this@RecycleForBookActivity) })
    }

    @Composable
    override fun RowContent(item: ExtraRaw.DeletedBook) {
        ItemName(item.name)
    }

    override suspend fun applySelection(ids: Set<Long>, restore: Boolean) {
        // ExtraRaw 在 SQL 失败时会保留原记录，事务结束前核对结果，避免报成功或部分提交。
        check(ExtraRaw.deletedBooks(this).count { it.id in ids } == ids.size)
        ids.forEach { id ->
            if (restore) ExtraRaw.restoreBook(this, id) else ExtraRaw.deleteBookForever(this, id)
        }
        check(ExtraRaw.deletedBooks(this).none { it.id in ids })
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, RecycleForBookActivity::class.java)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
