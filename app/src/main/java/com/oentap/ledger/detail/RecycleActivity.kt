package com.oentap.ledger.detail

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.View
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.oentap.ledger.R
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.data.repo.LedgerRepository
import com.oentap.ledger.databinding.DetailListItemBinding
import com.oentap.ledger.extra.RecycleListPage
import com.oentap.ledger.extra.recycleBookId

class RecycleActivity : RecycleListPage<DetailEntity>(R.string.recycle_label_detail, "笔明细", { it.id }) {
    private val renderer = DetailRowRenderer(showDate = true)
    private var bookId = 0L

    override suspend fun load() {
        bookId = recycleBookId(this)
        renderer.accountNames = database.accountDao().all().associate { it.id to it.name }
        database.detailDao().observeRecycleBin(bookId).collect { submit(it) }
    }

    @Composable
    override fun RowContent(item: DetailEntity) {
        // 外层统一提供选择和高亮，明细行仍沿用金额、日期、标签、照片和隐藏金额等显示设置。
        AndroidView(
            modifier = Modifier.fillMaxWidth(),
            factory = {
                val binding = DetailListItemBinding.inflate(layoutInflater)
                binding.selectionSlot.visibility = View.GONE
                binding.detailDivider.visibility = View.GONE
                binding.root.apply {
                    tag = binding
                    isClickable = false
                    setCardBackgroundColor(Color.TRANSPARENT)
                }
            },
            onReset = {},
            update = { view -> renderer.bind(view.tag as DetailListItemBinding, item, selectable = true) }
        )
    }

    override suspend fun applySelection(ids: Set<Long>, restore: Boolean) {
        val dao = database.detailDao()
        val accounts = mutableSetOf<Long>()
        ids.forEach { id ->
            val row = dao.findById(id)
            check(row != null && row.bookId == bookId && row.isDelete)
            if (restore) {
                dao.restore(id)
                accounts.add(row.accountId)
                accounts.add(row.account2Id)
            } else {
                dao.deleteForever(id)
            }
        }
        val repository = LedgerRepository(database)
        accounts.filter { it > 0 }.forEach { repository.recomputeAccountBalance(it) }
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, RecycleActivity::class.java)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
