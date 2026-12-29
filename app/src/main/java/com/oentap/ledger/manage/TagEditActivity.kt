package com.oentap.ledger.manage

import com.oentap.ledger.ui.ledgerFormActions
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
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.core.widget.WidgetUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.TagEntity
import com.oentap.ledger.data.entity.TagGroupEntity
import com.oentap.ledger.databinding.BookThemeListItemBinding
import com.oentap.ledger.databinding.TagEditActivityBinding
import kotlinx.coroutines.launch

/**
 * 标签编辑（原版 setting.tag.TagEditActivity，布局 tag_edit_activity.xml）：
 * 名称 + 所属分组 + 颜色（8 个内置色 + 自定义色）。
 */
class TagEditActivity : XxSettingActivity() {

    private lateinit var binding: TagEditActivityBinding

    private var bookId = 0L
    private var tagId = 0L
    private var groupId = 0L
    private var color = 1

    private val groups = mutableListOf<TagGroupEntity>()
    private var colorAdapter: ColorAdapter? = null

    override fun initContentView() {
        binding = TagEditActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        bookId = intent.getLongExtra(EXTRA_BOOK_ID, 0L).takeIf { it > 0 } ?: manageBookId(this)
        tagId = intent.getLongExtra(EXTRA_TAG_ID, 0L)
        groupId = intent.getLongExtra(EXTRA_GROUP_ID, 0L)
        setActionBarTitle(if (tagId > 0L) R.string.detail_tag_edit else R.string.detail_tag_add)
        binding.tvType.setOnClickListener { chooseGroup() }
        ledgerFormActions(if (tagId > 0L) "保存修改" else "添加标签", save = ::save)
        binding.layoutCustom.setOnClickListener { chooseCustomColor() }
        setupColorList()
        lifecycleScope.launch { load() }
    }

    private suspend fun load() {
        val db = AppDatabase.get(this)
        groups.clear()
        groups.addAll(db.tagGroupDao().all().forBook(bookId) { it.bookId })
        if (tagId > 0L) {
            db.tagDao().find(tagId)?.let { tag ->
                binding.edtName.setText(tag.name)
                color = tag.color
                groupId = tag.groupId
            }
        } else {
            focusInput(binding.edtName)
        }
        if (color == 0) color = 1
        if (groupId == 0L) groupId = groups.firstOrNull()?.id ?: 0L
        binding.tvType.setText(groups.firstOrNull { it.id == groupId }?.name ?: "")
        updateCustomColor()
        colorAdapter?.notifyDataSetChanged()
    }

    private fun setupColorList() {
        binding.rvList.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        // 原版 o1.a.f(context, 2dp)：条目上下各留 2dp（统一补齐）
        binding.rvList.addItemDecoration(
            com.oentap.ledger.core.util.ListSpacing(com.oentap.ledger.core.util.UiUtils.dp(this, 2f))
        )
        colorAdapter = ColorAdapter()
        binding.rvList.adapter = colorAdapter
        binding.rvScrollbar.a(binding.rvList)
    }

    private fun updateCustomColor() {
        val custom = color !in 1..8
        binding.imgCustom.root.visibility = if (custom) View.VISIBLE else View.GONE
        if (custom) {
            val context = this
            binding.imgCustom.imgPrimary.setImageDrawable(
                WidgetUtils.tintedDrawable(context, R.drawable.ic_theme_circle, ManageColors.tagColor(context, color))
            )
            binding.imgCustom.imgUse.visibility = View.VISIBLE
        }
    }

    private fun chooseGroup() {
        if (groups.isEmpty()) return
        val names = groups.map { it.name as CharSequence }.toTypedArray()
        choose(this, getString(R.string.detail_tag_belong), names) { which ->
            val group = groups.getOrNull(which) ?: return@choose
            groupId = group.id
            binding.tvType.setText(group.name)
        }
    }

    /** 原版 TagEditActivity.d.java：打开取色器，确定后把 ARGB 直接存进 TagEntity.color（> 8 即自定义色）。 */
    private fun chooseCustomColor() {
        TagColorDialog.show(this, ManageColors.tagColor(this, color)) { argb ->
            color = argb
            updateCustomColor()
            colorAdapter?.notifyDataSetChanged()
        }
    }

    private fun save() {
        val name = binding.edtName.text.toString().trim()
        if (name.isEmpty()) {
            toast(this, getString(R.string.detail_tag_add_msg))
            return
        }
        lifecycleScope.launch {
            val db = AppDatabase.get(this@TagEditActivity)
            val all = db.tagDao().all()
            if (all.any { it.name == name && it.id != tagId && (it.bookId == bookId || it.bookId == 0L) }) {
                toast(this@TagEditActivity, getString(R.string.detail_tag_add_error_name))
                return@launch
            }
            val entity = if (tagId > 0L) db.tagDao().find(tagId) ?: TagEntity() else TagEntity()
            entity.bookId = if (entity.bookId > 0L) entity.bookId else bookId
            entity.groupId = groupId
            entity.name = name
            entity.color = color
            if (tagId > 0L) {
                db.tagDao().update(entity)
                refreshDetailTagNames(db, tagId, entity.name)
            } else {
                val siblings = all.filter { it.groupId == groupId }
                entity.order = (siblings.maxOfOrNull { it.order } ?: -1L) + 1L
                db.tagDao().insert(entity)
            }
            setResult(android.app.Activity.RESULT_OK)
            finish()
        }
    }

    /** 标签改名后刷新明细里冗余的 tagName（原版明细通过 ToMany 关联实时取名字）。 */
    private suspend fun refreshDetailTagNames(
        db: com.oentap.ledger.data.AppDatabase,
        tagId: Long,
        newName: String
    ) {
        val tagNames = runCatching { db.tagDao().all().associate { it.id to it.name } }.getOrDefault(emptyMap())
            .toMutableMap()
        tagNames[tagId] = newName
        val rows = runCatching { db.detailDao().listByTagLike("%" + tagId + "%") }.getOrDefault(emptyList())
        rows.forEach { detail ->
            if (!detail.tagIds.contains(tagId)) return@forEach
            val names = detail.tagIds.mapNotNull { tagNames[it] }
            if (names.isEmpty()) return@forEach
            db.detailDao().update(detail.copy(tagName = names.joinToString(",")))
        }
    }

    private class ColorHolder(val binding: BookThemeListItemBinding) :
        RecyclerView.ViewHolder(binding.root)

    private inner class ColorAdapter : RecyclerView.Adapter<ColorHolder>() {

        override fun getItemCount(): Int = 8

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ColorHolder =
            ColorHolder(BookThemeListItemBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: ColorHolder, position: Int) {
            val index = position + 1
            val context = holder.binding.root.context
            holder.binding.imgPrimary.setImageDrawable(
                WidgetUtils.tintedDrawable(context, R.drawable.ic_theme_circle, ManageColors.tagColor(context, index))
            )
            holder.binding.imgUse.visibility = if (index == color) View.VISIBLE else View.GONE
            holder.binding.root.setOnClickListener {
                color = index
                updateCustomColor()
                notifyDataSetChanged()
            }
        }
    }

    companion object {
        internal const val EXTRA_TAG_ID = "tag_id"
        internal const val EXTRA_GROUP_ID = "group_id"
        internal const val EXTRA_BOOK_ID = "book_id"

        fun getIntentForCreate(context: Context, bookId: Long, groupId: Long): Intent =
            Intent(context, TagEditActivity::class.java)
                .putExtra(EXTRA_BOOK_ID, bookId)
                .putExtra(EXTRA_GROUP_ID, groupId)

        fun getIntentForEdit(context: Context, tagId: Long, bookId: Long): Intent =
            Intent(context, TagEditActivity::class.java)
                .putExtra(EXTRA_BOOK_ID, bookId)
                .putExtra(EXTRA_TAG_ID, tagId)
    }
}
