package com.oentap.ledger.manage

import android.content.Context
import android.content.Intent
import com.oentap.ledger.R
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.ShopGroupEntity

/** 商家分组编辑（原版 setting.shop.ShopGroupEditActivity，复用 tag_group_edit_activity.xml）。 */
class ShopGroupEditActivity : GroupNameEditActivity() {

    override val createTitleRes: Int = R.string.detail_tag_group_add
    override val editTitleRes: Int = R.string.detail_tag_group_edit

    override suspend fun loadName(groupId: Long): String? =
        AppDatabase.get(this).shopGroupDao().all().firstOrNull { it.id == groupId }?.name

    override suspend fun isNameDuplicated(groupId: Long, name: String): Boolean =
        AppDatabase.get(this).shopGroupDao().all().any {
            it.name == name && it.id != groupId && (it.bookId == bookId || it.bookId == 0L)
        }

    override suspend fun persist(groupId: Long, name: String) {
        val dao = AppDatabase.get(this).shopGroupDao()
        if (groupId > 0L) {
            dao.all().firstOrNull { it.id == groupId }?.let { dao.update(it.copy(name = name)) }
        } else {
            dao.insert(ShopGroupEntity(bookId = bookId, name = name, order = System.currentTimeMillis()))
        }
    }

    companion object {

        fun createNew(context: Context, bookId: Long): Intent =
            Intent(context, ShopGroupEditActivity::class.java)
                .putExtra(GroupNameEditActivity.EXTRA_BOOK_ID, bookId)

        fun createForEdit(context: Context, groupId: Long, bookId: Long): Intent =
            Intent(context, ShopGroupEditActivity::class.java)
                .putExtra(GroupNameEditActivity.EXTRA_BOOK_ID, bookId)
                .putExtra(GroupNameEditActivity.EXTRA_GROUP_ID, groupId)
    }
}
