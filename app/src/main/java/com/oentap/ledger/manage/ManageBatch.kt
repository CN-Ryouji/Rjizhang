package com.oentap.ledger.manage

import android.content.Context
import android.view.View
import android.view.animation.AnimationUtils
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.state.ToggleableState
import com.oentap.ledger.R
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AccountBookEntity
import com.oentap.ledger.data.entity.CategoryEntity
import com.oentap.ledger.data.entity.MemberEntity
import com.oentap.ledger.data.entity.ShopEntity
import com.oentap.ledger.data.entity.ShopGroupEntity
import com.oentap.ledger.data.entity.SubCategoryEntity
import com.oentap.ledger.data.entity.TagEntity
import com.oentap.ledger.data.entity.TagGroupEntity
import com.oentap.ledger.databinding.DetailTypeBatchEditLayoutBinding
import com.oentap.ledger.ui.BatchAction
import com.oentap.ledger.ui.BatchActionBar
import com.oentap.ledger.ui.ledgerContent
import com.oentap.ledger.widget.BookSelectSheet

/** 批量模式的选择集合（按实体 id 记录，列表重载后仍然有效）。 */
internal class ManageSelection {

    private val ids = LinkedHashSet<Long>()

    val size: Int get() = ids.size

    fun contains(id: Long): Boolean = ids.contains(id)

    /** 反选（原版 BaseManageViewModel.selectItem）。 */
    fun toggle(id: Long) {
        if (!ids.remove(id)) ids.add(id)
    }

    /** 只改变当前分组或搜索结果，保留其它分组中已经勾选的项目。 */
    fun selectAll(values: Collection<Long>, checked: Boolean) {
        if (checked) ids.addAll(values) else ids.removeAll(values.toSet())
    }

    fun groupState(values: Collection<Long>): ToggleableState = when (values.count(::contains)) {
        0 -> ToggleableState.Off
        values.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }

    fun retainAll(values: Set<Long>) {
        ids.retainAll(values)
    }

    fun clear() {
        ids.clear()
    }

    fun snapshot(): List<Long> = ids.toList()
}

/**
 * 批量操作底栏：全选 / 已选数量 / 跨账本复制 / 分组 / 删除。
 * [onGroup] 为 null 时隐藏「分组」按钮（原版 initBatchEditLayout 不传监听器时的表现）。
 */
internal class ManageBatchBar(
    private val layout: DetailTypeBatchEditLayoutBinding,
    private val selection: ManageSelection,
    private val visibleIds: () -> List<Long>,
    private val onSelectionChanged: () -> Unit,
    onCancel: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onGroup: (() -> Unit)? = null
) {
    private var count by mutableIntStateOf(0)
    private var total by mutableIntStateOf(0)
    private var selectedInScope by mutableIntStateOf(0)

    init {
        val context = layout.root.context
        val actions = buildList {
            add(BatchAction(context.getString(R.string.action_copy_book), R.drawable.ot_book, run = onCopy))
            if (onGroup != null) {
                add(BatchAction(context.getString(R.string.action_group), R.drawable.ot_layers, run = onGroup))
            }
            add(BatchAction(context.getString(R.string.action_delete), R.drawable.ot_trash,
                destructive = true, run = onDelete))
        }
        layout.root.ledgerContent {
            BatchActionBar(
                count = count,
                total = total,
                selectedInScope = selectedInScope,
                countLabel = "已选 $count 项",
                actions = actions,
                onSelectAll = ::selectAll,
                onCancel = onCancel
            )
        }
    }

    fun show(animate: Boolean = true) {
        layout.root.visibility = View.VISIBLE
        if (animate) {
            layout.root.startAnimation(
                AnimationUtils.loadAnimation(layout.root.context, R.anim.slide_in_from_bottom)
            )
        }
    }

    fun hide(animate: Boolean = true) {
        layout.root.visibility = View.GONE
        if (animate) {
            layout.root.startAnimation(
                AnimationUtils.loadAnimation(layout.root.context, R.anim.slide_out_to_bottom)
            )
        }
    }

    private fun selectAll(checked: Boolean) {
        selection.selectAll(visibleIds(), checked)
        onSelectionChanged()
    }

    /** 再次点当前分组与底部的全选作用于同一批项目。 */
    fun toggleGroup() {
        if (total == 0) {
            toast(layout.root.context, "当前分组暂无可选项")
            return
        }
        selectAll(selectedInScope < total)
    }

    fun update() {
        val visible = visibleIds()
        count = selection.size
        total = visible.size
        selectedInScope = visible.count(selection::contains)
    }
}

/** 按原版 string-array 的下标顺序取出操作项。 */
internal fun Context.actionItems(arrayRes: Int, vararg indices: Int): Array<CharSequence> {
    val values = resources.getStringArray(arrayRes)
    return indices.toList().mapNotNull { index -> values.getOrNull(index)?.let { it as CharSequence } }.toTypedArray()
}

/** 跨账本复制时选择目标账本（原版 BookSelectDialog）。 */
internal fun chooseTargetBook(
    context: Context,
    books: List<AccountBookEntity>,
    currentBookId: Long,
    onSelected: (AccountBookEntity) -> Unit
) {
    val targets = books.filter { it.id != currentBookId }
    BookSelectSheet.show(context, targets, currentBookId) { it?.let(onSelected) }
}

private fun <T> List<T>.nextOrder(orderOf: (T) -> Long): Long = (maxOfOrNull(orderOf) ?: -1L) + 1L

/** 复制选中的二级分类到目标账本（原版 TypeManageViewModel.copyToOtherBook）。 */
internal suspend fun copySubCategoriesToBook(
    db: AppDatabase,
    subs: List<SubCategoryEntity>,
    targetBookId: Long
) {
    val categoryDao = db.categoryDao()
    val subDao = db.subCategoryDao()
    val targetCategories = categoryDao.all().filter { it.bookId == targetBookId }.toMutableList()
    val targetSubs = subDao.all().filter { it.bookId == targetBookId }.toMutableList()
    subs.forEach { sub ->
        val source = categoryDao.find(sub.categoryId)
        val category = source?.let { src ->
            targetCategories.firstOrNull { it.detailType == src.detailType && it.name == src.name }
                ?: CategoryEntity(
                    bookId = targetBookId,
                    detailType = src.detailType,
                    name = src.name,
                    icon = src.icon,
                    tint = src.tint,
                    order = targetCategories.nextOrder { it.order }
                ).also {
                    it.id = categoryDao.insert(it)
                    targetCategories.add(it)
                }
        }
        val copied = targetSubs.firstOrNull { it.detailType == sub.detailType && it.name == sub.name }
        val entity = if (copied != null) {
            copied.copy(
                categoryId = category?.id ?: copied.categoryId,
                icon = sub.icon,
                tint = sub.tint
            )
        } else {
            SubCategoryEntity(
                categoryId = category?.id ?: 0L,
                bookId = targetBookId,
                detailType = sub.detailType,
                name = sub.name,
                icon = sub.icon,
                tint = sub.tint,
                order = targetSubs.nextOrder { it.order }
            )
        }
        if (entity.id == 0L) {
            entity.id = subDao.insert(entity)
            targetSubs.add(entity)
        } else {
            subDao.update(entity)
            val index = targetSubs.indexOfFirst { it.id == entity.id }
            if (index >= 0) targetSubs[index] = entity
        }
    }
}

/** 复制选中的标签到目标账本（原版 TagManageViewModel.copyToOtherBook）。 */
internal suspend fun copyTagsToBook(
    db: AppDatabase,
    tags: List<TagEntity>,
    targetBookId: Long
) {
    val groupDao = db.tagGroupDao()
    val tagDao = db.tagDao()
    val sourceGroups = groupDao.all()
    val targetGroups = sourceGroups.filter { it.bookId == targetBookId }.toMutableList()
    val targetTags = tagDao.all().filter { it.bookId == targetBookId }.toMutableList()
    tags.forEach { tag ->
        val groupName = sourceGroups.firstOrNull { it.id == tag.groupId }?.name.orEmpty()
        val targetGroupId = if (groupName.isEmpty()) {
            0L
        } else {
            val group = targetGroups.firstOrNull { it.name == groupName } ?: TagGroupEntity(
                bookId = targetBookId,
                name = groupName,
                order = targetGroups.nextOrder { it.order }
            ).also {
                it.id = groupDao.insert(it)
                targetGroups.add(it)
            }
            group.id
        }
        val copied = targetTags.firstOrNull { it.name == tag.name }
        val entity = if (copied != null) {
            copied.copy(groupId = targetGroupId, color = tag.color)
        } else {
            TagEntity(
                bookId = targetBookId,
                groupId = targetGroupId,
                name = tag.name,
                color = tag.color,
                order = targetTags.nextOrder { it.order }
            )
        }
        if (entity.id == 0L) {
            entity.id = tagDao.insert(entity)
            targetTags.add(entity)
        } else {
            tagDao.update(entity)
            val index = targetTags.indexOfFirst { it.id == entity.id }
            if (index >= 0) targetTags[index] = entity
        }
    }
}

/** 复制选中的商家到目标账本（原版 ShopManageViewModel.copyToOtherBook）。 */
internal suspend fun copyShopsToBook(
    db: AppDatabase,
    shops: List<ShopEntity>,
    targetBookId: Long
) {
    val groupDao = db.shopGroupDao()
    val shopDao = db.shopDao()
    val sourceGroups = groupDao.all()
    val targetGroups = sourceGroups.filter { it.bookId == targetBookId }.toMutableList()
    val targetShops = shopDao.all().filter { it.bookId == targetBookId }.toMutableList()
    shops.forEach { shop ->
        val groupName = sourceGroups.firstOrNull { it.id == shop.groupId }?.name.orEmpty()
        val targetGroupId = if (groupName.isEmpty()) {
            0L
        } else {
            val group = targetGroups.firstOrNull { it.name == groupName } ?: ShopGroupEntity(
                bookId = targetBookId,
                name = groupName,
                order = targetGroups.nextOrder { it.order }
            ).also {
                it.id = groupDao.insert(it)
                targetGroups.add(it)
            }
            group.id
        }
        val copied = targetShops.firstOrNull { it.name == shop.name }
        val entity = if (copied != null) {
            copied.copy(groupId = targetGroupId, icon = shop.icon)
        } else {
            ShopEntity(
                bookId = targetBookId,
                groupId = targetGroupId,
                name = shop.name,
                icon = shop.icon,
                order = targetShops.nextOrder { it.order }
            )
        }
        if (entity.id == 0L) {
            entity.id = shopDao.insert(entity)
            targetShops.add(entity)
        } else {
            shopDao.update(entity)
            val index = targetShops.indexOfFirst { it.id == entity.id }
            if (index >= 0) targetShops[index] = entity
        }
    }
}

/** 复制选中的角色到目标账本（原版 MemberManageViewModel.copyToOtherBook）。 */
internal suspend fun copyMembersToBook(
    db: AppDatabase,
    members: List<MemberEntity>,
    targetBookId: Long
) {
    val dao = db.memberDao()
    val targetMembers = dao.all().filter { it.bookId == targetBookId }.toMutableList()
    members.forEach { member ->
        val copied = targetMembers.firstOrNull { it.name == member.name }
        val entity = if (copied != null) {
            copied.copy(icon = member.icon, amount = member.amount, isCustomAmount = member.isCustomAmount)
        } else {
            MemberEntity(
                bookId = targetBookId,
                name = member.name,
                icon = member.icon,
                amount = member.amount,
                isCustomAmount = member.isCustomAmount,
                order = targetMembers.nextOrder { it.order }
            )
        }
        if (entity.id == 0L) {
            entity.id = dao.insert(entity)
            targetMembers.add(entity)
        } else {
            dao.update(entity)
            val index = targetMembers.indexOfFirst { it.id == entity.id }
            if (index >= 0) targetMembers[index] = entity
        }
    }
}
