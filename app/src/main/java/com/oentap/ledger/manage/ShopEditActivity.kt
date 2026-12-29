package com.oentap.ledger.manage

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.core.base.XxActivity
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.ShopEntity
import com.oentap.ledger.data.entity.ShopGroupEntity
import com.oentap.ledger.core.util.CategoryIcon
import com.oentap.ledger.core.util.CategoryIconBinder
import com.oentap.ledger.databinding.ShopEditActivityBinding
import com.oentap.ledger.misc.PhotoPickHelper
import kotlinx.coroutines.launch

/**
 * 商家编辑（原版 setting.shop.ShopEditActivity，布局 shop_edit_activity.xml）：
 * 名称 + 所属分组 + 图标（内置首字图标 / 内置图标 / 相册自定义图片，见 [CategoryIcon]）。
 */
class ShopEditActivity : XxActivity() {

    private lateinit var binding: ShopEditActivityBinding

    private var bookId = 0L
    private var shopId = 0L
    private var groupId = 0L
    private var icon: String? = null

    /** 新建时若从管理页搜索态进入，预填当前搜索词（原版 ShopManageActivity.java:271-280）。 */
    private var initialName = ""
    private lateinit var photoPicker: PhotoPickHelper

    private val groups = mutableListOf<ShopGroupEntity>()

    override fun initContentView() {
        binding = ShopEditActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        bookId = intent.getLongExtra(EXTRA_BOOK_ID, 0L).takeIf { it > 0 } ?: manageBookId(this)
        shopId = intent.getLongExtra(EXTRA_SHOP_ID, 0L)
        groupId = intent.getLongExtra(EXTRA_GROUP_ID, 0L)
        initialName = intent.getStringExtra(EXTRA_NAME).orEmpty()
        toolbar.title = getString(
            if (shopId > 0L) R.string.detail_shop_edit_item else R.string.detail_shop_add_item
        )
        binding.tvType.setOnClickListener { chooseGroup() }
        photoPicker = PhotoPickHelper.create(this, square = true, onPicked = { path ->
            if (!path.isNullOrEmpty()) {
                icon = path
                bindIcon(ShopEntity(icon = icon))
            }
        })
        binding.iconLayout.setOnClickListener { photoPicker.pickFromGallery() }
        binding.btnSave.setOnClickListener { save() }
        lifecycleScope.launch { load() }
    }

    /** 原版 BaseEditActivity.onCreateOptionsMenu：右上角保存菜单 common_action_menu_save。 */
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

    private suspend fun load() {
        val db = AppDatabase.get(this)
        groups.clear()
        groups.addAll(db.shopGroupDao().all().forBook(bookId) { it.bookId })
        if (shopId > 0L) {
            db.shopDao().find(shopId)?.let { shop ->
                binding.edtName.setText(shop.name)
                groupId = shop.groupId
                icon = shop.icon
                bindIcon(shop)
            }
        } else {
            if (initialName.isNotEmpty()) binding.edtName.setText(initialName)
            focusInput(binding.edtName)
            bindIcon(ShopEntity())
        }
        if (groupId == 0L) groupId = groups.firstOrNull()?.id ?: 0L
        binding.tvType.setText(groups.firstOrNull { it.id == groupId }?.name ?: "")
    }

    private fun bindIcon(shop: ShopEntity) {
        val hasIcon = !shop.icon.isNullOrEmpty()
        binding.tvIcon.visibility = if (hasIcon) View.GONE else View.VISIBLE
        binding.imgIcon.visibility = if (hasIcon) View.VISIBLE else View.GONE
        if (hasIcon) {
            CategoryIconBinder.bind(binding.imgIcon, shop.icon, CategoryIcon.of(shop.icon))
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

    private fun save() {
        val name = binding.edtName.text.toString().trim()
        if (name.isEmpty()) {
            toast(this, getString(R.string.detail_shop_add_hint))
            return
        }
        if (name == getString(R.string.detail_shop_none)) {
            toast(this, getString(R.string.detail_shop_add_error_name2))
            return
        }
        lifecycleScope.launch {
            val db = AppDatabase.get(this@ShopEditActivity)
            val all = db.shopDao().all()
            if (all.any { it.name == name && it.id != shopId && (it.bookId == bookId || it.bookId == 0L) }) {
                toast(this@ShopEditActivity, getString(R.string.detail_shop_add_error_name))
                return@launch
            }
            val entity = if (shopId > 0L) db.shopDao().find(shopId) ?: ShopEntity() else ShopEntity()
            entity.bookId = if (entity.bookId > 0L) entity.bookId else bookId
            entity.groupId = groupId
            entity.name = name
            entity.icon = icon
            if (shopId > 0L) {
                db.shopDao().update(entity)
                // 原版明细通过 shop 关联实时取名字（c3.h.g 迁移也靠关联），这里同步冗余字段。
                db.detailDao().updateShopName(entity.id, name)
            } else {
                val siblings = all.filter { it.groupId == groupId }
                entity.order = (siblings.maxOfOrNull { it.order } ?: -1L) + 1L
                db.shopDao().insert(entity)
            }
            finish()
        }
    }

    companion object {
        internal const val EXTRA_SHOP_ID = "shop_id"
        internal const val EXTRA_GROUP_ID = "group_id"
        internal const val EXTRA_BOOK_ID = "book_id"
        internal const val EXTRA_NAME = "shop_name"

        fun getIntentForCreate(context: Context, bookId: Long, groupId: Long, name: String = ""): Intent =
            Intent(context, ShopEditActivity::class.java)
                .putExtra(EXTRA_BOOK_ID, bookId)
                .putExtra(EXTRA_GROUP_ID, groupId)
                .putExtra(EXTRA_NAME, name)

        fun getIntentForEdit(context: Context, shopId: Long, bookId: Long): Intent =
            Intent(context, ShopEditActivity::class.java)
                .putExtra(EXTRA_BOOK_ID, bookId)
                .putExtra(EXTRA_SHOP_ID, shopId)
    }
}
