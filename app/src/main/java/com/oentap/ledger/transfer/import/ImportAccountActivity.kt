package com.oentap.ledger.transfer.import

import com.oentap.ledger.ui.chooseOne
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import com.oentap.ledger.R
import com.oentap.ledger.core.base.XxActivity
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.AutoAccountMapEntity
import com.oentap.ledger.databinding.ImportBillAccountFragmentBinding
import com.oentap.ledger.databinding.ImportBillMapListItemBinding
import com.oentap.ledger.transfer.TransferUi
import kotlinx.coroutines.launch

/** XLS 可以保留未关联项，确认导入时才会创建所选明细用到的账户。 */
class ImportAccountActivity : XxActivity() {

    private lateinit var binding: ImportBillAccountFragmentBinding
    private lateinit var adapter: MapAdapter

    private var pending: ImportSession.PendingImport? = null
    private val names = ArrayList<BillAccount>()
    private val accounts = ArrayList<AccountEntity>()
    private val mapping = HashMap<BillAccount, Long>()
    private val autoCreate get() = pending?.result?.autoCreateAccounts == true

    override fun initContentView() {
        binding = ImportBillAccountFragmentBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun getAppBarLiftTargetView(view: android.view.View?): android.view.View? = binding.rvList

    override fun initView(savedInstanceState: Bundle?) {
        toolbar.title = getString(R.string.import_account)
        pending = ImportSession.get()
        if (pending == null) {
            finish()
            return
        }
        adapter = MapAdapter()
        binding.rvList.layoutManager = LinearLayoutManager(this)
        // 原版 o1.a.f(context, 2dp)：条目上下各留 2dp（统一补齐）
        binding.rvList.addItemDecoration(
            com.oentap.ledger.core.util.ListSpacing(com.oentap.ledger.core.util.UiUtils.dp(this, 2f))
        )
        binding.rvList.setHasFixedSize(true)
        binding.rvList.adapter = adapter
        binding.rvList.addHeaderView(
            LayoutInflater.from(this)
                .inflate(R.layout.import_bill_account_header, binding.rvList, false)
        )
        binding.btnSave.isEnabled = false
        binding.btnSave.setOnClickListener { save() }

        lifecycleScope.launch { load() }
    }

    private suspend fun load() {
        val data = pending ?: return
        accounts.clear()
        accounts.addAll(AppDatabase.get(this@ImportAccountActivity).accountDao().all())
        names.clear()
        names.addAll(data.result.accounts)
        val autoDao = AppDatabase.get(this@ImportAccountActivity).autoDao()
        names.forEach { name ->
            candidates(name).firstOrNull { it.name.trim() == name.name }?.let {
                mapping[name] = it.id
                return@forEach
            }
            if (!autoCreate) {
                val saved = try {
                    autoDao.accountMap(name.name)
                } catch (e: Exception) {
                    null
                }
                if (saved != null && accounts.any { it.id == saved.accountId }) mapping[name] = saved.accountId
            }
        }
        updateTitle()
        adapter.submit(names)
        binding.btnSave.isEnabled = true
    }

    private fun updateTitle() {
        binding.tvTitle.text = if (autoCreate) {
            getString(R.string.import_account_create_count, names.size, names.size - mapping.size)
        } else getString(R.string.import_account_title, names.size)
    }

    private fun candidates(key: BillAccount): List<AccountEntity> {
        if (!autoCreate) return accounts
        val bookId = requireNotNull(pending).options.bookId
        return accounts.filter { key.accepts(it, bookId) }
    }

    private fun pickAccount(name: BillAccount) {
        val choices = candidates(name)
        val labels = choices.map { it.name }.toMutableList()
        if (autoCreate && choices.none { it.name.trim() == name.name }) {
            labels.add(getString(R.string.import_account_create))
        }
        if (labels.isEmpty()) {
            TransferUi.toast(this, getString(R.string.account_empty_tip))
            return
        }
        val selected = mapping[name]?.let { id -> choices.indexOfFirst { it.id == id } }
            ?: if (autoCreate) labels.lastIndex else -1
        chooseOne(getString(R.string.import_account), labels, selected) { which ->
            val account = choices.getOrNull(which)
            if (account == null) mapping.remove(name) else mapping[name] = account.id
            updateTitle()
            adapter.notifyDataSetChanged()
        }
    }

    private fun save() {
        if (!autoCreate && names.any { it !in mapping }) {
            TransferUi.toast(this, getString(R.string.import_tip_account_null))
            return
        }
        val data = pending ?: return
        val snapshot = HashMap(mapping)
        ImportSession.put(data.copy(options = data.options.copy(accountMap = snapshot)))
        if (autoCreate) {
            ImportPreviewActivity.start(this)
            finish()
            return
        }
        lifecycleScope.launch {
            try {
                val dao = AppDatabase.get(this@ImportAccountActivity).autoDao()
                val now = System.currentTimeMillis()
                snapshot.forEach { (name, accountId) ->
                    if (accountId > 0L) {
                        dao.saveAccountMap(
                            AutoAccountMapEntity(text = name.name, accountId = accountId, useTime = now)
                        )
                    }
                }
            } catch (ignored: Exception) {
                // 映射持久化失败不影响本次导入
            }
            ImportPreviewActivity.start(this@ImportAccountActivity)
            finish()
        }
    }

    private inner class MapAdapter : RecyclerView.Adapter<Holder>() {

        private val items = ArrayList<BillAccount>()

        fun submit(list: List<BillAccount>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(ImportBillMapListItemBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val name = items[position]
            val account = accounts.firstOrNull { it.id == mapping[name] }
            holder.binding.tvLeft.text = if (name.borrowTarget) {
                getString(R.string.import_borrow_target, name.name)
            } else name.name
            if (account == null) {
                holder.binding.tvRight.setText(if (autoCreate) R.string.import_account_create else R.string.import_tip_account)
                holder.binding.tvRight.setTextColor(
                    MaterialColors.getColor(
                        holder.binding.tvRight,
                        com.google.android.material.R.attr.colorOnSurfaceVariant,
                        0xFF49454F.toInt()
                    )
                )
            } else {
                holder.binding.tvRight.text = account.name
                holder.binding.tvRight.setTextColor(
                    MaterialColors.getColor(
                        holder.binding.tvRight,
                        R.attr.colorPrimary,
                        0xFF000000.toInt()
                    )
                )
            }
            holder.binding.root.setOnClickListener { pickAccount(name) }
        }

    }

    private class Holder(val binding: ImportBillMapListItemBinding) :
        RecyclerView.ViewHolder(binding.root)

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, ImportAccountActivity::class.java)
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
