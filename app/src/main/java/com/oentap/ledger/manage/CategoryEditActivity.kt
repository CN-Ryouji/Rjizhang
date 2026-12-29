package com.oentap.ledger.manage

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.R
import com.oentap.ledger.core.base.XxActivity
import com.oentap.ledger.core.widget.WidgetUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.CategoryEntity
import com.oentap.ledger.data.entity.SubCategoryEntity
import com.oentap.ledger.databinding.DetailIconListGroupItemBinding
import com.oentap.ledger.databinding.DetailIconListItemBinding
import com.oentap.ledger.databinding.DetailTypeBgEditItemBinding
import com.oentap.ledger.extra.TypeIconCatalog
import com.oentap.ledger.databinding.DetailTypeEditActivityBinding
import com.oentap.ledger.misc.PhotoPickHelper
import kotlinx.coroutines.launch

/**
 * 分类编辑 / 新增（原版 setting.type.TypeEditActivity，布局 detail_type_edit_activity.xml）：
 * 名称、图标（网格）、背景色（支出/收入）、所属一级分类（二级分类才显示）。
 *
 * 一级分类与二级分类共用本页面，[SubCategoryEditActivity] 只负责二级分类的入口。
 */
open class CategoryEditActivity : XxActivity() {

    private lateinit var binding: DetailTypeEditActivityBinding

    private var bookId = 0L
    private var detailType = 0
    private var categoryId = 0L
    private var subId = 0L
    private var parentId = 0L

    private var iconKey: String? = null
    private var tint = 0

    private val iconEntries = mutableListOf<IconEntry>()
    private var paletteAdapter: PaletteAdapter? = null

    /** 原版 TypeEditActivity.java:203 → c4/a.java case18：整页 BigTypeSelectActivity 选择所属大类。 */
    private val parentPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val id = result.data?.getLongExtra(BigTypeSelectActivity.RESULT_ID, -1L) ?: -1L
        if (id <= 0L) return@registerForActivityResult
        lifecycleScope.launch {
            AppDatabase.get(this@CategoryEditActivity).categoryDao().find(id)?.let { applyParent(it) }
        }
    }
    private lateinit var photoPicker: PhotoPickHelper

    override fun initContentView() {
        binding = DetailTypeEditActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        bookId = intent.getLongExtra(EXTRA_BOOK_ID, 0L).takeIf { it > 0 } ?: manageBookId(this)
        detailType = intent.getIntExtra(EXTRA_DETAIL_TYPE, 0)
        categoryId = intent.getLongExtra(EXTRA_CATEGORY_ID, 0L)
        subId = intent.getLongExtra(EXTRA_SUB_ID, 0L)
        parentId = intent.getLongExtra(EXTRA_PARENT_ID, 0L)

        setupIconGrid()
        setupPalette()
        photoPicker = PhotoPickHelper.create(this, square = true, onPicked = { path ->
            if (!path.isNullOrEmpty()) {
                iconKey = path
                updateIconPreview()
            }
        })
        binding.fab.setOnClickListener { photoPicker.pickFromGallery() }
        binding.tvType.setOnClickListener { chooseParent() }
        lifecycleScope.launch { load() }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.common_action_menu_save, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_save) {
            save()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    // ===== 数据 =====

    private val isCategory: Boolean get() = subId == 0L && parentId == 0L

    /** 正在编辑的二级分类名称（只读判断用，原版 TypeManageViewModel.isOnlyEditIcon(item) 按名称特判）。 */
    private var itemName = ""

    /**
     * 原版 TypeEditViewModel.isOnlyEditIcon：一级分类永不锁定；借贷(3)/系统(4) 维度以及转账维度里的
     * 「账户互转」「信用还款」只能改图标，名称不可改（界面上禁用输入框并显示 tv_icon_only_tip）。
     */
    private val onlyEditIcon: Boolean
        get() = when {
            isCategory -> false
            detailType == 3 || detailType == 4 -> true
            detailType == 2 -> itemName == ACCOUNT_TRANSFER || itemName == CREDIT_REPAY
            else -> false
        }

    private suspend fun load() {
        val db = AppDatabase.get(this)
        var name = ""
        if (categoryId > 0L) {
            val category = db.categoryDao().find(categoryId)
            if (category != null) {
                name = category.name
                iconKey = category.icon
                tint = category.tint
                detailType = category.detailType
            }
        } else if (subId > 0L) {
            val sub = db.subCategoryDao().find(subId)
            if (sub != null) {
                name = sub.name
                iconKey = sub.icon
                tint = sub.tint
                detailType = sub.detailType
                parentId = sub.categoryId
                itemName = sub.name
            }
        } else if (parentId > 0L) {
            val parent = db.categoryDao().find(parentId)
            if (parent != null) {
                detailType = parent.detailType
                tint = parent.tint
            }
        }
        if (tint !in 0..ManageColors.TINT_COUNT) tint = 0
        binding.edtName.setText(name)
        // 原版 TypeEditActivity.initView：isOnlyEditIcon 时禁用名称并显示「仅支持修改图标」提示。
        // 仅对「编辑已有二级分类」生效；新增时保持可输入，避免借贷/系统维度无法新建。
        if (onlyEditIcon && subId > 0L) {
            binding.edtName.isEnabled = false
            binding.tvIconOnlyTip.visibility = View.VISIBLE
        }
        bindTitle()
        bindParentRow(db)
        bindPalette()
        updateIconPreview()
        if (name.isEmpty()) focusInput(binding.edtName)
    }

    private fun bindTitle() {
        val creating = categoryId == 0L && subId == 0L
        toolbar.title = getString(
            if (creating) R.string.detail_create_type else R.string.detail_edit_type
        )
    }

    private suspend fun bindParentRow(db: AppDatabase) {
        // 原版 TypeEditActivity：收入二级分类的「所属大类」行只在「收入大类」开关开启时显示
        val showParent = !isCategory &&
            (detailType == 0 || (detailType == 1 && com.oentap.ledger.core.Settings.get(this).showIncomeBig))
        binding.tvType.visibility = if (showParent) View.VISIBLE else View.GONE
        if (!showParent) return
        val parent = db.categoryDao().find(parentId)
        binding.tvType.setText(parent?.name ?: "")
    }

    private fun bindPalette() {
        val show = detailType == 0 || detailType == 1
        binding.tvBg.visibility = if (show) View.VISIBLE else View.GONE
        binding.rvBg.visibility = if (show) View.VISIBLE else View.GONE
        binding.rvScrollbar.visibility = if (show) View.VISIBLE else View.GONE
        binding.ckbBg.visibility = if (show && isCategory && categoryId > 0L) View.VISIBLE else View.GONE
        paletteAdapter?.notifyDataSetChanged()
        binding.rvBg.scrollToPosition(if (tint > 0) tint - 1 else 0)
    }

    private fun updateIconPreview() {
        val res = if (isCategory) {
            ManageIcons.categoryRes(iconKey)
        } else {
            // 二级分类的 icon 默认存的是分类名，按名字查图标
            ManageIcons.subCategoryRes(
                SubCategoryEntity(
                    name = binding.edtName.text.toString().trim(),
                    icon = iconKey,
                    tint = tint,
                    detailType = detailType
                )
            )
        }
        ManageIcons.applyIcon(binding.imgIcon, iconKey, res, detailType, tint)
    }

    // ===== 图标 / 色板 =====

    private data class IconEntry(val title: Int = 0, val key: String? = null, val res: Int = 0)

    private fun setupIconGrid() {
        iconEntries.clear()
        iconEntries.add(IconEntry(title = R.string.icon))
        // 原版 TypeEditActivity 与 TypeIconActivity 共用 getIconData()：全部 285 个图标一组
        TypeIconCatalog.ICON_DRAWABLES.forEach { key ->
            iconEntries.add(IconEntry(key = key, res = ManageIcons.categoryRes(key)))
        }
        val grid = GridLayoutManager(this, 5)
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int =
                if (iconEntries.getOrNull(position)?.key == null) 5 else 1
        }
        binding.rvList.layoutManager = grid
        binding.rvList.adapter = IconAdapter()
    }

    private fun setupPalette() {
        paletteAdapter = PaletteAdapter()
        binding.rvBg.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        // 原版 o1.a.f(context, 2dp)：条目上下各留 2dp（统一补齐）
        binding.rvBg.addItemDecoration(
            com.oentap.ledger.core.util.ListSpacing(com.oentap.ledger.core.util.UiUtils.dp(this, 2f))
        )
        binding.rvBg.adapter = paletteAdapter
        binding.rvScrollbar.a(binding.rvBg)
    }

    private class IconHeaderHolder(val binding: DetailIconListGroupItemBinding) :
        RecyclerView.ViewHolder(binding.root)

    private class IconHolder(val binding: DetailIconListItemBinding) :
        RecyclerView.ViewHolder(binding.root)

    private inner class IconAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        override fun getItemCount(): Int = iconEntries.size

        override fun getItemViewType(position: Int): Int =
            if (iconEntries[position].key == null) TYPE_HEADER else TYPE_ICON

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == TYPE_HEADER) {
                IconHeaderHolder(DetailIconListGroupItemBinding.inflate(inflater, parent, false))
            } else {
                IconHolder(DetailIconListItemBinding.inflate(inflater, parent, false))
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val entry = iconEntries.getOrNull(position) ?: return
            if (holder is IconHeaderHolder) {
                holder.binding.tvName.setText(entry.title)
            } else if (holder is IconHolder) {
                val context = holder.binding.root.context
                holder.binding.imgIcon.setImageResource(entry.res)
                holder.binding.imgIcon.imageTintList = ColorStateList.valueOf(
                    if (entry.key == iconKey) WidgetUtils.colorPrimary(context)
                    else WidgetUtils.colorOnSurfaceVariant(context)
                )
                holder.binding.root.setOnClickListener {
                    iconKey = entry.key
                    updateIconPreview()
                    notifyDataSetChanged()
                }
            }
        }
    }

    private class PaletteHolder(val binding: DetailTypeBgEditItemBinding) :
        RecyclerView.ViewHolder(binding.root)

    private inner class PaletteAdapter : RecyclerView.Adapter<PaletteHolder>() {

        override fun getItemCount(): Int = ManageColors.TINT_COUNT + 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PaletteHolder =
            PaletteHolder(DetailTypeBgEditItemBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: PaletteHolder, position: Int) {
            val view = holder.binding
            val context = view.root.context
            if (position == 0) {
                view.imgText.visibility = View.VISIBLE
                view.imgIcon.setImageResource(R.drawable.bg_type_icon_default)
                view.imgIcon.imageTintList = null
            } else {
                view.imgText.visibility = View.GONE
                view.imgIcon.setImageResource(R.drawable.bg_circle)
                view.imgIcon.imageTintList = ColorStateList.valueOf(
                    ManageColors.paletteBackground(context, position)
                )
            }
            view.imgSelect.visibility = if (position == tint) View.VISIBLE else View.GONE
            view.root.setOnClickListener {
                tint = position
                updateIconPreview()
                notifyDataSetChanged()
            }
        }
    }

    private fun chooseParent() {
        parentPicker.launch(BigTypeSelectActivity.create(this, detailType, bookId))
    }

    private fun applyParent(parent: CategoryEntity) {
        parentId = parent.id
        detailType = parent.detailType
        tint = parent.tint
        binding.tvType.setText(parent.name)
        bindPalette()
        updateIconPreview()
    }

    // ===== 保存 =====

    private fun save() {
        val name = binding.edtName.text.toString().trim()
        if (name.isEmpty()) {
            toast(this, getString(R.string.detail_select_type_add_hint))
            return
        }
        lifecycleScope.launch {
            if (isCategory) saveCategory(name) else saveSub(name)
        }
    }

    private suspend fun saveCategory(name: String) {
        val db = AppDatabase.get(this)
        val siblings = db.categoryDao().list(detailType).forBook(bookId) { it.bookId }
        if (siblings.any { it.name == name && it.id != categoryId }) {
            toast(this, getString(R.string.detail_select_type_add_error_name))
            return
        }
        val editing = categoryId > 0L
        val entity = if (editing) db.categoryDao().find(categoryId) ?: CategoryEntity() else CategoryEntity()
        entity.bookId = if (entity.bookId > 0L) entity.bookId else bookId
        entity.detailType = detailType
        entity.name = name
        entity.icon = iconKey
        entity.tint = tint
        if (editing) {
            db.categoryDao().update(entity)
            // 原版明细读的是分类实体名称，改名后旧明细立即显示新名字；这里同步冗余字段。
            db.detailDao().updateTypeName(entity.id, name)
        } else {
            entity.order = (siblings.maxOfOrNull { it.order } ?: -1L) + 1L
            db.categoryDao().insert(entity)
        }
        if (editing && binding.ckbBg.isChecked) {
            db.subCategoryDao().listByCategory(entity.id).forEach { sub ->
                sub.tint = tint
                db.subCategoryDao().update(sub)
            }
        }
        deliverResult(entity.id)
    }

    private suspend fun saveSub(name: String) {
        val db = AppDatabase.get(this)
        val existing = if (subId > 0L) db.subCategoryDao().find(subId) else null
        // 注意：entity 与 existing 是同一个实例，下面会改写 categoryId，所以旧值必须先存下来。
        val oldParentId = existing?.categoryId ?: 0L
        val targetParentId = if (parentId > 0L) parentId else oldParentId
        if (targetParentId == 0L) {
            toast(this, getString(R.string.detail_select_type_add_error))
            return
        }
        val parent = db.categoryDao().find(targetParentId)
        val parentDetailType = parent?.detailType ?: detailType
        val siblings = db.subCategoryDao().listByCategory(targetParentId)
        if (siblings.any { it.name == name && it.id != subId }) {
            toast(this, getString(R.string.detail_select_type_add_error_name))
            return
        }
        val entity = existing ?: SubCategoryEntity()
        entity.categoryId = targetParentId
        entity.bookId = if (entity.bookId > 0L) entity.bookId else bookId
        entity.detailType = parentDetailType
        entity.name = name
        entity.icon = iconKey ?: name
        entity.tint = tint
        if (subId > 0L) {
            val movedParent = existing != null && oldParentId != targetParentId
            db.subCategoryDao().update(entity)
            db.detailDao().updateItemTypeName(entity.id, name)
            // 换了所属大类：明细里的 typeId/typeName 也要跟着换（原版 h5/a.java:33-62 一并回写）。
            if (movedParent && parent != null) {
                db.detailDao().updateItemTypeParent(entity.id, parent.id, parent.name)
            }
        } else {
            entity.order = (siblings.maxOfOrNull { it.order } ?: -1L) + 1L
            db.subCategoryDao().insert(entity)
        }
        deliverResult(entity.id)
    }

    private fun deliverResult(id: Long) {
        setResult(RESULT_OK, Intent().putExtra(RESULT_ID, id))
        finish()
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_ICON = 1
        private const val RESULT_ID = "result"

        /** 转账维度中只允许改图标的两个内置二级分类（原版按名称硬编码判断）。 */
        private const val ACCOUNT_TRANSFER = "账户互转"
        private const val CREDIT_REPAY = "信用还款"

        internal const val EXTRA_CATEGORY_ID = "category_id"
        internal const val EXTRA_SUB_ID = "sub_id"
        internal const val EXTRA_PARENT_ID = "parent_id"
        internal const val EXTRA_DETAIL_TYPE = "detail_type"
        internal const val EXTRA_BOOK_ID = "book_id"

        fun createForCategory(context: Context, categoryId: Long): Intent =
            Intent(context, CategoryEditActivity::class.java)
                .putExtra(EXTRA_CATEGORY_ID, categoryId)

        fun createCategory(context: Context, detailType: Int, bookId: Long = 0L): Intent =
            Intent(context, CategoryEditActivity::class.java)
                .putExtra(EXTRA_DETAIL_TYPE, detailType)
                .putExtra(EXTRA_BOOK_ID, bookId)

        fun createForSub(context: Context, subId: Long): Intent =
            Intent(context, CategoryEditActivity::class.java)
                .putExtra(EXTRA_SUB_ID, subId)

        fun createSub(context: Context, categoryId: Long, detailType: Int, bookId: Long = 0L): Intent =
            Intent(context, CategoryEditActivity::class.java)
                .putExtra(EXTRA_PARENT_ID, categoryId)
                .putExtra(EXTRA_DETAIL_TYPE, detailType)
                .putExtra(EXTRA_BOOK_ID, bookId)
    }
}
