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

/**
 * 关联账户（原版 `setting/export/ImportAccountActivity`，布局 import_bill_account_fragment.xml）。
 *
 * 导入向导第二步：列出账单里出现的账户名（「账单中的账户」），逐个关联到小星记账的账户
 * （「小星记账的账户」）；未关联的项显示「首次导入需关联账户」。
 * 全部关联后点「下一步」进入明细预览（[ImportPreviewActivity]）。
 */
class ImportAccountActivity : XxActivity() {

    private lateinit var binding: ImportBillAccountFragmentBinding
    private lateinit var adapter: MapAdapter

    private var pending: ImportSession.PendingImport? = null
    private val names = ArrayList<String>()
    private val accounts = ArrayList<AccountEntity>()
    private val mapping = HashMap<String, Long>()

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
        binding.btnSave.setOnClickListener { save() }

        lifecycleScope.launch { load() }
    }

    private suspend fun load() {
        val data = pending ?: return
        accounts.clear()
        accounts.addAll(AppDatabase.get(this@ImportAccountActivity).accountDao().all())
        names.clear()
        val seen = LinkedHashSet<String>()
        data.result.rows.forEach { row ->
            listOf(row.accountName, row.account2Name).forEach { raw ->
                val name = raw.trim()
                if (name.isNotEmpty() && seen.add(name)) names.add(name)
            }
        }
        // 与已有账户同名时直接预关联（原版也是按名称自动匹配，未匹配的才要求手动选择）；
        // 上次导入保存过的关联（AutoAccountMapEntity）排在后面兜底，避免每次导入都重选。
        val autoDao = AppDatabase.get(this@ImportAccountActivity).autoDao()
        names.forEach { name ->
            accounts.firstOrNull { it.name.trim() == name }?.let {
                mapping[name] = it.id
                return@forEach
            }
            if (mapping[name] == null) {
                val saved = try {
                    autoDao.accountMap(name)
                } catch (e: Exception) {
                    null
                }
                if (saved != null && saved.accountId > 0L) mapping[name] = saved.accountId
            }
        }
        binding.tvTitle.text = getString(R.string.import_account_title, names.size)
        adapter.submit(names)
    }

    private fun pickAccount(name: String) {
        if (accounts.isEmpty()) {
            TransferUi.toast(this, getString(R.string.account_empty_tip))
            return
        }
        val labels = accounts.map { it.name }.toTypedArray<CharSequence>()
        chooseOne(getString(R.string.import_account), labels.toList(), accounts.indexOfFirst { it.id == mapping[name] }) { which ->
            mapping[name] = accounts[which].id
            adapter.notifyDataSetChanged()
        }
    }

    private fun save() {
        if (names.any { mapping[it] == null || mapping[it] == 0L }) {
            TransferUi.toast(this, getString(R.string.import_tip_account_null))
            return
        }
        val data = pending ?: return
        ImportSession.put(data.copy(options = data.options.copy(accountMap = HashMap(mapping))))
        // 原版 a4/e.java:202-221：关联结果写进 AutoAccountMapEntity，下次导入同名账户自动套用
        val snapshot = HashMap(mapping)
        lifecycleScope.launch {
            try {
                val dao = AppDatabase.get(this@ImportAccountActivity).autoDao()
                val now = System.currentTimeMillis()
                snapshot.forEach { (name, accountId) ->
                    if (accountId > 0L) {
                        dao.saveAccountMap(
                            AutoAccountMapEntity(text = name, accountId = accountId, useTime = now)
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

        private val items = ArrayList<String>()

        fun submit(list: List<String>) {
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
            holder.binding.tvLeft.text = name
            if (account == null) {
                holder.binding.tvRight.setText(R.string.import_tip_account)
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
