package com.oentap.ledger.extra

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.R
import com.oentap.ledger.core.base.XxActivity
import com.oentap.ledger.core.util.CategoryIcon
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.CategoryEntity
import com.oentap.ledger.data.entity.SubCategoryEntity
import com.oentap.ledger.databinding.DetailTypeCommonlyActivityBinding
import com.oentap.ledger.databinding.DetailTypeManageListItemBinding
import kotlinx.coroutines.launch

/**
 * 常用类别管理（原版 setting/type/CommonlyTypeActivity，布局 detail_type_commonly_activity.xml）。
 *
 * 数据：SubCategoryEntity（原版 ItemTypeEntity），筛选条件与原版 CommonlyTypeViewModel 一致：
 *   detailType 相同、isDelete=false、commonlyOrder > 0，按 commonlyOrder 升序。
 * 交互：
 * - 长按拖动排序 → 重排 commonlyOrder 并落库；
 * - 点右侧星标 → 取消常用（commonlyOrder = 0）；
 * - 返回时若改动过，setResult(RESULT_OK) 通知调用方（类别管理页）刷新。
 */
class CommonlyTypeActivity : XxActivity() {

    private lateinit var binding: DetailTypeCommonlyActivityBinding
    private lateinit var adapter: CommonlyAdapter

    private var detailType: Int = 0
    private var bookId: Long = 0L
    private var changed: Boolean = false

    override fun getAppBarLiftTargetView(view: View?): View? = binding.rvItem

    override fun initContentView() {
        binding = DetailTypeCommonlyActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        detailType = intent.getIntExtra(EXTRA_DETAIL_TYPE, 0)
        bookId = intent.getLongExtra(EXTRA_BOOK_ID, 0L)
        if (bookId <= 0L) bookId = extraBookId(this)

        toolbar.title = getString(R.string.detail_type_title)

        adapter = CommonlyAdapter(
            onRemove = { sub -> removeCommonly(sub) }
        )
        binding.rvItem.layoutManager = LinearLayoutManager(this)
        // 原版 o1.a.f(context, 2dp)：条目上下各留 2dp（统一补齐）
        binding.rvItem.addItemDecoration(
            com.oentap.ledger.core.util.ListSpacing(com.oentap.ledger.core.util.UiUtils.dp(this, 2f))
        )
        binding.rvItem.setHasFixedSize(true)
        binding.rvItem.itemAnimator = null
        binding.rvItem.setEmptyView(binding.emptyView)
        binding.rvItem.adapter = adapter
        binding.emptyView.setText(R.string.setting_commonly_type_empty)

        ExtraDrag.attach(binding.rvItem) { from, to ->
            adapter.move(from, to)
            persistOrder()
        }

        reload()
    }

    private fun reload() {
        lifecycleScope.launch {
            val dao = AppDatabase.get(this@CommonlyTypeActivity).subCategoryDao()
            val all = dao.all().filter { it.detailType == detailType && !it.isDelete }
            val scoped = all.filter { it.bookId == bookId }.ifEmpty { all.filter { it.bookId == 0L } }
            val commonly = scoped.filter { it.commonlyOrder > 0 }.sortedBy { it.commonlyOrder }
            adapter.submit(commonly)
            updateSubtitle(commonly.size)
        }
    }

    /** 标题右侧「N个」（原版 updateTitle 里直接拼「个」）。 */
    private fun updateSubtitle(count: Int) {
        toolbar.subtitle = if (count <= 0) "" else count.toString() + "个"
    }

    /** 取消常用：commonlyOrder 归零并落库。 */
    private fun removeCommonly(sub: SubCategoryEntity) {
        if (sub.commonlyOrder <= 0L) return
        lifecycleScope.launch {
            val dao = AppDatabase.get(this@CommonlyTypeActivity).subCategoryDao()
            sub.commonlyOrder = 0L
            dao.update(sub)
            changed = true
            reload()
        }
    }

    /** 拖动后按当前顺序重写 commonlyOrder（1..N）。 */
    private fun persistOrder() {
        val items = adapter.currentItems()
        if (items.isEmpty()) return
        changed = true
        lifecycleScope.launch {
            val dao = AppDatabase.get(this@CommonlyTypeActivity).subCategoryDao()
            items.forEachIndexed { index, sub ->
                sub.commonlyOrder = (index + 1).toLong()
                dao.update(sub)
            }
        }
    }

    override fun onBackPressedCompat(): Boolean {
        if (changed) setResult(Activity.RESULT_OK)
        return false
    }

    /** 列表适配器：detail_type_manage_list_item.xml（左侧图标 + 名称 + 右侧星标）。 */
    private class CommonlyAdapter(
        private val onRemove: (SubCategoryEntity) -> Unit
    ) : RecyclerView.Adapter<CommonlyAdapter.Holder>() {

        private val items = mutableListOf<SubCategoryEntity>()

        fun submit(list: List<SubCategoryEntity>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        fun currentItems(): List<SubCategoryEntity> = items.toList()

        fun move(from: Int, to: Int) {
            if (from !in items.indices || to !in items.indices) return
            val item = items.removeAt(from)
            items.add(to, item)
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(DetailTypeManageListItemBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            val binding = holder.binding
            binding.tvName.text = item.name
            binding.ckb.visibility = View.GONE
            binding.imgMove.visibility = View.VISIBLE
            binding.imgIcon.setImageResource(iconOf(item))
            binding.imgCommonly.visibility = View.VISIBLE
            binding.imgCommonly.setImageResource(R.drawable.ic_star)
            binding.imgCommonly.setOnClickListener { onRemove(item) }
        }

        private fun iconOf(sub: SubCategoryEntity): Int {
            val icon = sub.icon
            if (!icon.isNullOrEmpty() && CategoryEntity.ICONS.contains(icon)) {
                return CategoryIcon.of(icon)
            }
            return CategoryIcon.ofSubItem(sub.name)
        }

        class Holder(val binding: DetailTypeManageListItemBinding) :
            RecyclerView.ViewHolder(binding.root)
    }

    companion object {
        private const val EXTRA_DETAIL_TYPE = "init"
        private const val EXTRA_BOOK_ID = "init2"

        /** 常用类别入口（原版 CommonlyTypeActivity.create(ctx, mode, bookId)）。 */
        fun create(context: Context, detailType: Int, bookId: Long): Intent =
            Intent(context, CommonlyTypeActivity::class.java)
                .putExtra(EXTRA_DETAIL_TYPE, detailType)
                .putExtra(EXTRA_BOOK_ID, bookId)

        @Suppress("DEPRECATION")
        fun startForResult(activity: Activity, detailType: Int, bookId: Long, requestCode: Int) {
            activity.startActivityForResult(create(activity, detailType, bookId), requestCode)
        }

        fun start(context: Context, detailType: Int = 0, bookId: Long = 0L) {
            val intent = create(context, detailType, bookId)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
