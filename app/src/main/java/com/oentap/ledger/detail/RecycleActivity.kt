package com.oentap.ledger.detail

import com.oentap.ledger.ui.showLedgerMessage
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.XxActivity
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.databinding.RecycleListActivityBinding
import com.oentap.ledger.widget.CommonLinearLayoutManager
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * 回收站「已删除明细」页（原版 setting/recycle/RecycleForDetailActivity）。
 *
 * 布局：res/layout/recycle_list_activity.xml（空态 EmptyView + 底部「全选/彻底删除/还原数据」）
 * - 列表数据：DetailDao.observeRecycleBin(bookId)（isDelete = 1）
 * - 还原：DetailDao.restore(id)；彻底删除：DetailDao.deleteForever(id)
 */
class RecycleActivity : XxActivity() {

    private lateinit var binding: RecycleListActivityBinding
    private lateinit var adapter: RecycleDetailAdapter

    private var bookId: Long = 0L

    override fun initContentView() {
        binding = RecycleListActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun getAppBarLiftTargetView(view: View?): View? = binding.rvList

    override fun initView(savedInstanceState: Bundle?) {
        bookId = Settings.get(this).currentBookId
        toolbar.title = getString(R.string.recycle_label_detail)

        adapter = RecycleDetailAdapter { selection -> updateButtons(selection) }
        binding.rvList.layoutManager = CommonLinearLayoutManager(this)
        binding.rvList.adapter = adapter
        binding.rvList.setHasFixedSize(true)
        binding.rvList.itemAnimator = null
        // 原版 initFitsSystemView：u2.b.b(0, layoutButton) → 底栏让出导航栏
        com.oentap.ledger.core.util.InsetsUtils.setNavigationBarPadding(binding.layoutButton)
        binding.emptyView.setText(R.string.recycle_empty_tip)
        binding.emptyView.visibility = View.GONE
        updateButtons(emptySet())

        binding.ckbAll.setOnCheckedChangeListener { _, checked -> adapter.selectAll(checked) }
        binding.btnRollback.setOnClickListener { confirmRestore() }
        binding.btnDelete.setOnClickListener { confirmDelete() }

        lifecycleScope.launch {
            val db = AppDatabase.get(this@RecycleActivity)
            if (bookId <= 0L) {
                bookId = db.accountBookDao().all().firstOrNull()?.id ?: 1L
            }
            adapter.accountNames = db.accountDao().all().associate { it.id to it.name }
            adapter.subCategoryIcons = db.subCategoryDao().all().associate { it.id to it.icon }
            db.detailDao().observeRecycleBin(bookId).collect { list ->
                adapter.submit(list)
                val empty = list.isEmpty()
                binding.rvList.visibility = if (empty) View.GONE else View.VISIBLE
                binding.emptyView.visibility = if (empty) View.VISIBLE else View.GONE
                if (empty) binding.ckbAll.isChecked = false
            }
        }
    }

    private fun updateButtons(selection: Set<Long>) {
        val enabled = selection.isNotEmpty()
        binding.btnDelete.isEnabled = enabled
        binding.btnRollback.isEnabled = enabled
    }

    /** 还原选中明细（原版 recycle_rollback_msg → recycle_rollback_success）。 */
    private fun confirmRestore() {
        val details = adapter.selectedDetails()
        if (details.isEmpty()) return
        showLedgerMessage(getText(R.string.recycle_rollback), getText(R.string.recycle_rollback_msg)) {
            lifecycleScope.launch {
                val dao = AppDatabase.get(this@RecycleActivity).detailDao()
                details.forEach { dao.restore(it.id) }
                adapter.clearSelection()
                binding.ckbAll.isChecked = false
                toast(getString(R.string.recycle_rollback_success))
            }
        }
    }

    /** 彻底删除选中明细（不可恢复）。 */
    private fun confirmDelete() {
        val details = adapter.selectedDetails()
        if (details.isEmpty()) return
        showLedgerMessage(getText(R.string.recycle_delete), getText(R.string.recycle_delete_msg)) {
            lifecycleScope.launch {
                val dao = AppDatabase.get(this@RecycleActivity).detailDao()
                details.forEach { dao.deleteForever(it.id) }
                adapter.clearSelection()
                binding.ckbAll.isChecked = false
                toast(getString(R.string.recycle_delete_success))
            }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        /** 回收站（已删除明细）入口。 */
        fun start(context: Context) {
            val intent = Intent(context, RecycleActivity::class.java)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
