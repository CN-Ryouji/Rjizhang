package com.oentap.ledger.misc

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.SearchView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.XxActivity
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.CurrencyEntity
import com.oentap.ledger.databinding.CurrencyListItemBinding
import com.oentap.ledger.databinding.CurrencyManageActivityBinding
import com.oentap.ledger.databinding.DetailTypeManageListAddItemBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 币种管理（原版 setting/currency/CurrencyManageActivity，布局 currency_manage_activity.xml）。
 *
 * 与原版对齐：
 * - 列表排除当前账本的本位币（原版 CurrencyManageViewModel.loadData 里 c.i(id) 过滤）；
 * - 每行显示「名称 + 代码/汇率」、是否启用开关、自定义/手动汇率标记（ic_currency_custom）；
 * - 末尾「新增币种」项进入编辑页；点击已有币种进入编辑；
 * - 长按拖动排序（原版 setLongPressDragEnabled）；
 * - 顶部搜索（菜单 activity_menu_base_manage）。
 *
 * 没有批量/分组/删除/转移：原版 CurrencyManageActivity 虽继承 BaseManageActivity，但把
 * getGroupView() 返回 null、hasGroup() 恒 false，且 showChildItemEditActivity /
 * showDeleteChildDialog / showGroupItem* / moveDetail / copyToOtherBook 全是空实现，
 * 币种页本来就只有单行编辑 + 拖动排序（与原版一致）。
 */
class CurrencyManageActivity : XxActivity() {

    private lateinit var binding: CurrencyManageActivityBinding
    private lateinit var adapter: CurrencyAdapter

    private val allCurrencies = mutableListOf<CurrencyEntity>()
    private val visibleCurrencies = mutableListOf<CurrencyEntity>()
    private var keyword = ""
    private var bookCurrency = 0
    private var baseRate = 1f
    private var loadJob: Job? = null

    override fun initContentView() {
        binding = CurrencyManageActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun getAppBarLiftTargetView(view: View?): View? =
        if (::binding.isInitialized) binding.rvList else view

    override fun initView(savedInstanceState: Bundle?) {
        toolbar.title = getString(R.string.currency_label)
        setupSearch()
        setupList()
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) reload()
    }

    private fun setupSearch() {
        toolbar.inflateMenu(R.menu.activity_menu_base_manage)
        val searchItem = toolbar.menu.findItem(R.id.action_search) ?: return
        val searchView = searchItem.actionView as? SearchView ?: return
        searchView.queryHint = getString(R.string.action_search)
        searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                keyword = query.orEmpty()
                applyFilter()
                return true
            }

            override fun onQueryTextChange(newText: String?): Boolean {
                keyword = newText.orEmpty()
                applyFilter()
                return true
            }
        })
    }

    private fun setupList() {
        adapter = CurrencyAdapter()
        binding.rvList.layoutManager = LinearLayoutManager(this)
        // 原版 o1.a.f(context, 2dp)：条目上下各留 2dp（统一补齐）
        binding.rvList.addItemDecoration(
            com.oentap.ledger.core.util.ListSpacing(com.oentap.ledger.core.util.UiUtils.dp(this, 2f))
        )
        binding.rvList.adapter = adapter
        binding.rvList.setHasFixedSize(true)
        attachDrag()
    }

    // ===== 数据 =====

    private fun reload() {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            val db = AppDatabase.get(this@CurrencyManageActivity)
            val settings = Settings.get(this@CurrencyManageActivity)
            val bookId = settings.currentBookId.takeIf { it > 0L }
                ?: db.accountBookDao().all().firstOrNull()?.id
                ?: 1L
            if (settings.currentBookId != bookId) settings.currentBookId = bookId
            val book = db.accountBookDao().find(bookId)
            bookCurrency = book?.currency ?: 0
            baseRate = CurrencySupport.baseRateOf(db, bookCurrency)
            CurrencySupport.ensureSeed(db, settings)
            allCurrencies.clear()
            // 本位币不参与管理列表（原版 c.i(id) 过滤）
            allCurrencies.addAll(db.currencyDao().all().filter { it.id != bookCurrency.toLong() })
            applyFilter()
        }
    }

    private fun applyFilter() {
        visibleCurrencies.clear()
        if (keyword.isBlank()) {
            visibleCurrencies.addAll(allCurrencies)
        } else {
            val key = keyword.trim()
            visibleCurrencies.addAll(
                allCurrencies.filter {
                    it.name.contains(key, ignoreCase = true) || it.code.contains(key, ignoreCase = true)
                }
            )
        }
        if (::adapter.isInitialized) adapter.submit(visibleCurrencies)
    }

    private fun persistOrder() {
        val snapshot = visibleCurrencies.toList()
        if (keyword.isNotBlank()) return
        lifecycleScope.launch {
            val dao = AppDatabase.get(this@CurrencyManageActivity).currencyDao()
            snapshot.forEachIndexed { index, entity ->
                if (entity.order != index.toLong()) {
                    entity.order = index.toLong()
                    dao.update(entity)
                }
            }
        }
    }

    // ===== 交互 =====

    private fun openEdit(id: Long) {
        startActivity(CurrencyEditActivity.createIntent(this, id))
    }

    private fun toggleUse(position: Int, checked: Boolean) {
        val entity = visibleCurrencies.getOrNull(position) ?: return
        if (entity.id == 0L || entity.use == checked) return
        entity.use = checked
        lifecycleScope.launch {
            AppDatabase.get(this@CurrencyManageActivity).currencyDao().update(entity)
        }
    }

    private fun attachDrag() {
        val callback = object : ItemTouchHelper.Callback() {

            override fun getMovementFlags(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ): Int {
                val position = viewHolder.bindingAdapterPosition
                if (keyword.isNotBlank()) return 0
                if (position == RecyclerView.NO_POSITION || position >= visibleCurrencies.size) return 0
                return makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                if (from >= visibleCurrencies.size || to >= visibleCurrencies.size) return false
                if (!adapter.move(from, to)) return false
                recyclerView.adapter?.notifyItemMoved(from, to)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun isLongPressDragEnabled(): Boolean = keyword.isBlank()

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                persistOrder()
            }
        }
        ItemTouchHelper(callback).attachToRecyclerView(binding.rvList)
    }

    // ===== 适配器 =====

    private inner class CurrencyAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private var items: MutableList<CurrencyEntity> = mutableListOf()

        fun submit(list: MutableList<CurrencyEntity>) {
            items = list
            notifyDataSetChanged()
        }

        fun move(from: Int, to: Int): Boolean {
            if (from !in items.indices || to !in items.indices) return false
            items.add(to, items.removeAt(from))
            return true
        }

        override fun getItemCount(): Int = items.size + 1

        override fun getItemViewType(position: Int): Int =
            if (position >= items.size) TYPE_ADD else TYPE_ITEM

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == TYPE_ADD) {
                val add = DetailTypeManageListAddItemBinding.inflate(inflater, parent, false)
                add.tvName.setText(R.string.currency_add)
                AddHolder(add)
            } else {
                ItemHolder(CurrencyListItemBinding.inflate(inflater, parent, false))
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (holder is AddHolder) {
                holder.binding.root.setOnClickListener { openEdit(0L) }
                return
            }
            val itemHolder = holder as ItemHolder
            val entity = items.getOrNull(position) ?: return
            val row = itemHolder.binding
            val context = row.root.context
            row.tvName.text = entity.name
            row.tvSubName.text = context.getString(
                R.string.currency_sub_name,
                entity.code,
                CurrencySupport.formatRate(CurrencySupport.netRate(entity, bookCurrency, baseRate))
            )
            // 原版：自定义币种、或手动设置汇率（auto=false）时展示标记
            row.tvCustom.visibility = if (entity.custom || !entity.auto) View.VISIBLE else View.GONE
            row.ckb.setOnCheckedChangeListener(null)
            row.ckb.isChecked = entity.use
            row.ckb.setOnCheckedChangeListener { _, checked ->
                val index = itemHolder.bindingAdapterPosition
                if (index != RecyclerView.NO_POSITION) toggleUse(index, checked)
            }
            row.root.setOnClickListener {
                val index = itemHolder.bindingAdapterPosition
                if (index != RecyclerView.NO_POSITION) {
                    items.getOrNull(index)?.let { openEdit(it.id) }
                }
            }
        }
    }

    private class ItemHolder(val binding: CurrencyListItemBinding) :
        RecyclerView.ViewHolder(binding.root)

    private class AddHolder(val binding: DetailTypeManageListAddItemBinding) :
        RecyclerView.ViewHolder(binding.root)

    companion object {
        private const val TYPE_ITEM = 0
        private const val TYPE_ADD = 1

        fun start(context: Context) {
            context.startActivity(Intent(context, CurrencyManageActivity::class.java))
        }
    }
}
