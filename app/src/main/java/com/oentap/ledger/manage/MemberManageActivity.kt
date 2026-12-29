package com.oentap.ledger.manage

import com.oentap.ledger.ui.showLedgerMessage
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.R
import com.oentap.ledger.core.base.XxActivity
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.MemberEntity
import com.oentap.ledger.databinding.DetailMemberActivityBinding
import com.oentap.ledger.databinding.DetailMemberListItemEditBinding
import com.oentap.ledger.databinding.DetailTypeManageListAddItemBinding
import kotlinx.coroutines.launch

/**
 * 角色（成员）管理（原版 setting.member.MemberManageActivity，布局 detail_member_activity.xml）：
 * 新增 / 编辑 / 设为默认 / 拖动排序 / 删除（默认角色不可删）。
 *
 * 与原版对齐的部分：
 * * 右上角搜索菜单 activity_menu_base_manage（原版走 BaseManageActivity 的菜单）；
 * * 角色操作弹窗 detail_member_action（批量操作 / 设为默认角色 / 编辑 / 删除）；
 * * 批量模式（detail_type_batch_edit_layout）：全选、计数、跨账本复制、删除，返回键退出。
 */
class MemberManageActivity : XxActivity() {

    private lateinit var binding: DetailMemberActivityBinding
    private lateinit var adapter: MemberAdapter
    private lateinit var batchBar: ManageBatchBar

    private var bookId = 0L
    private var keyword = ""
    private var batchMode = false

    /** 转移模式（原版 BaseManageActivity.mMoveMode）。 */
    private var transferMode = ManageTransfer.MODE_NONE
    private var transferSource: MemberEntity? = null

    private val selection = ManageSelection()
    private val members = mutableListOf<MemberEntity>()

    /** 当前账本下所有角色（搜索用）。 */
    private val allMembers = mutableListOf<MemberEntity>()

    override fun initContentView() {
        binding = DetailMemberActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        bookId = intent.getLongExtra(EXTRA_BOOK_ID, 0L).takeIf { it > 0 } ?: manageBookId(this)
        setActionBarTitle(R.string.setting_member)
        adapter = MemberAdapter()
        binding.rvList.layoutManager = LinearLayoutManager(this)
        // 原版 o1.a.f(context, 2dp)：条目上下各留 2dp（统一补齐）
        binding.rvList.addItemDecoration(
            com.oentap.ledger.core.util.ListSpacing(com.oentap.ledger.core.util.UiUtils.dp(this, 2f))
        )
        binding.rvList.adapter = adapter
        ManageDrag.attach(binding.rvList, canDrag = { canDrag() && it < members.size }) { from, to ->
            members.add(to, members.removeAt(from))
            persistOrder()
        }
        batchBar = ManageBatchBar(
            layout = binding.layoutEdit,
            onSelectAll = { checked -> selectAll(checked) },
            onCopy = { copySelectedToBook() },
            onDelete = { confirmBatchDelete() }
        )
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.activity_menu_base_manage, menu)
        menu.setupManageSearch { text ->
            keyword = text
            applyFilter()
        }
        return true
    }

    override fun onBackPressedCompat(): Boolean {
        if (transferMode != ManageTransfer.MODE_NONE) {
            exitTransfer()
            return true
        }
        if (batchMode) {
            exitBatch()
            return true
        }
        return false
    }

    override fun getAppBarLiftTargetView(view: View?): View = binding.rvList

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) lifecycleScope.launch { reload() }
    }

    /** 批量模式或搜索态下禁用拖动排序。 */
    private fun canDrag(): Boolean = !batchMode && keyword.isBlank()

    private suspend fun reload() {
        allMembers.clear()
        allMembers.addAll(AppDatabase.get(this).memberDao().all().forBook(bookId) { it.bookId })
        applyFilter()
        // 成员名字会显示在明细行第二行（item_show_member），改动后刷新进程内缓存
        com.oentap.ledger.core.util.MemberNamesCache.refresh(this)
    }

    private fun applyFilter() {
        members.clear()
        if (keyword.isBlank()) {
            members.addAll(allMembers)
        } else {
            members.addAll(allMembers.filter { it.name.contains(keyword, ignoreCase = true) })
        }
        adapter.notifyDataSetChanged()
        if (::batchBar.isInitialized) batchBar.update(selection.size)
    }

    private fun persistOrder() {
        lifecycleScope.launch {
            val dao = AppDatabase.get(this@MemberManageActivity).memberDao()
            members.forEachIndexed { index, entity ->
                if (entity.order != index.toLong()) {
                    entity.order = index.toLong()
                    dao.update(entity)
                }
            }
        }
    }

    // ===== 交互 =====

    private fun onMemberClick(position: Int) {
        val member = members.getOrNull(position) ?: return
        if (batchMode) {
            selection.toggle(member.id)
            refreshSelection()
            return
        }
        if (transferMode != ManageTransfer.MODE_NONE) {
            performTransfer(member)
            return
        }
        choose(this, member.name, actionItems(R.array.detail_member_action, 0, 1, 2, 3, 4, 5)) { which ->
            when (which) {
                0 -> enterBatch(member.id)
                1 -> if (!member.isDefault) setDefault(member)
                2 -> showMemberDetail(member)
                3 -> startTransfer(member)
                4 -> startActivity(MemberEditActivity.getIntentForEdit(this, member.id, bookId))
                5 -> deleteMember(member)
            }
        }
    }

    private fun setDefault(member: MemberEntity) {
        lifecycleScope.launch {
            val db = AppDatabase.get(this@MemberManageActivity)
            db.memberDao().all().filter { it.bookId == member.bookId }.forEach { other ->
                if (other.isDefault != (other.id == member.id)) {
                    db.memberDao().update(other.copy(isDefault = other.id == member.id))
                }
            }
            reload()
        }
    }

    private fun deleteMember(member: MemberEntity) {
        if (member.isDefault) {
            toast(this, getString(R.string.detail_member_delete_not_allow))
            return
        }
        showLedgerMessage(getText(R.string.action_delete),
            getString(
                R.string.detail_select_type_delete_child_msg,
                member.name,
                getString(R.string.detail_member_title)
            ),
            getText(R.string.action_delete),
            other = getText(R.string.detail_type_manage_move_detail), onOther = { startTransfer(member, deleteSource = true) }) {
            lifecycleScope.launch {
                AppDatabase.get(this@MemberManageActivity).memberDao().softDelete(member.id)
                reload()
            }
        }
    }

    // ===== 查看明细 / 转移明细 =====

    private fun showMemberDetail(member: MemberEntity) {
        com.oentap.ledger.detail.DetailListActivity.startFiltered(
            this,
            from = -1,
            title = member.name,
            emptyTipRes = R.string.chart_detail_empty_tip_member,
            allTime = true,
            filter = com.oentap.ledger.extra.DetailFilter(memberIds = longArrayOf(member.id))
        )
    }

    private fun startTransfer(member: MemberEntity, deleteSource: Boolean = false) {
        transferSource = member
        transferMode = if (deleteSource) ManageTransfer.MODE_MOVE_DELETE else ManageTransfer.MODE_MOVE
        toolbar.subtitle = ManageTransfer.moveTip(this, member.name)
    }

    private fun performTransfer(target: MemberEntity) {
        val source = transferSource
        if (source == null || source.id == target.id) {
            toast(this, getString(R.string.detail_type_manage_move_detail_error))
            return
        }
        ManageTransfer.showDialog(
            this,
            source.name,
            target.name,
            initialDeleteSource = transferMode == ManageTransfer.MODE_MOVE_DELETE
        ) { deleteSource ->
            lifecycleScope.launch {
                val db = AppDatabase.get(this@MemberManageActivity)
                ManageTransfer.moveMember(db, bookId, source, target, deleteSource)
                toast(this@MemberManageActivity, getString(R.string.detail_type_manage_move_detail_success))
                exitTransfer()
                reload()
            }
        }
    }

    private fun exitTransfer() {
        transferSource = null
        transferMode = ManageTransfer.MODE_NONE
        toolbar.subtitle = null
    }

    private fun addMember() {
        if (batchMode) {
            toast(this, getString(R.string.detail_type_manage_batch_group))
            return
        }
        startActivity(MemberEditActivity.getIntentForCreate(this, bookId))
    }

    // ===== 批量模式 =====

    private fun enterBatch(firstSelectedId: Long?) {
        batchMode = true
        selection.clear()
        firstSelectedId?.let { selection.toggle(it) }
        batchBar.show()
        refreshSelection()
    }

    private fun exitBatch() {
        batchMode = false
        selection.clear()
        batchBar.hide()
        refreshSelection()
    }

    private fun refreshSelection() {
        adapter.notifyDataSetChanged()
        if (::batchBar.isInitialized) batchBar.update(selection.size)
    }

    private fun selectAll(checked: Boolean) {
        selection.clear()
        if (checked) selection.addAll(members.map { it.id })
        refreshSelection()
    }

    private fun confirmBatchDelete() {
        val ids = selection.snapshot()
        if (ids.isEmpty()) return
        val deletable = allMembers.filter { ids.contains(it.id) && !it.isDefault }
        if (deletable.isEmpty()) {
            // 原版：默认角色不允许删除
            toast(this, getString(R.string.detail_member_delete_not_allow))
            return
        }
        confirm(
            this,
            getString(R.string.action_delete),
            getString(R.string.detail_select_delete_all, deletable.size),
            getString(R.string.action_delete)
        ) {
            lifecycleScope.launch {
                val db = AppDatabase.get(this@MemberManageActivity)
                deletable.forEach { db.memberDao().softDelete(it.id) }
                toast(this@MemberManageActivity, getString(R.string.delete_success))
                selection.clear()
                reload()
                batchBar.update(0)
            }
        }
    }

    private fun copySelectedToBook() {
        val ids = selection.snapshot()
        if (ids.isEmpty()) return
        val selected = allMembers.filter { ids.contains(it.id) }
        if (selected.isEmpty()) return
        lifecycleScope.launch {
            val db = AppDatabase.get(this@MemberManageActivity)
            val books = db.accountBookDao().all()
            chooseTargetBook(this@MemberManageActivity, books, bookId) { book ->
                lifecycleScope.launch {
                    copyMembersToBook(db, selected, book.id)
                    toast(this@MemberManageActivity, getString(R.string.copy_success))
                    selection.clear()
                    reload()
                    batchBar.update(0)
                }
            }
        }
    }

    // ===== 适配器 =====

    private class MemberHolder(val binding: DetailMemberListItemEditBinding) :
        RecyclerView.ViewHolder(binding.root)

    private class AddHolder(val binding: DetailTypeManageListAddItemBinding) :
        RecyclerView.ViewHolder(binding.root)

    private inner class MemberAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        override fun getItemCount(): Int = members.size + 1

        override fun getItemViewType(position: Int): Int =
            if (position == members.size) TYPE_ADD else TYPE_ITEM

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == TYPE_ADD) {
                val add = DetailTypeManageListAddItemBinding.inflate(inflater, parent, false)
                add.tvName.setText(R.string.detail_member_add_item)
                AddHolder(add)
            } else {
                MemberHolder(DetailMemberListItemEditBinding.inflate(inflater, parent, false))
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (holder is MemberHolder) {
                val member = members.getOrNull(position) ?: return
                holder.binding.tvName.text = member.name
                holder.binding.tvDefault.visibility = if (member.isDefault) View.VISIBLE else View.GONE
                ManageIcons.applyMember(holder.binding.img, member.icon)
                if (batchMode) {
                    holder.binding.ckb.visibility = View.VISIBLE
                    holder.binding.ckb.isChecked = selection.contains(member.id)
                } else {
                    holder.binding.ckb.visibility = View.GONE
                }
                holder.binding.imgMove.visibility = View.GONE
                holder.binding.root.setOnClickListener {
                    val index = holder.bindingAdapterPosition
                    if (index != RecyclerView.NO_POSITION) onMemberClick(index)
                }
            } else if (holder is AddHolder) {
                holder.binding.root.setOnClickListener { addMember() }
            }
        }
    }

    companion object {
        private const val TYPE_ITEM = 0
        private const val TYPE_ADD = 1

        internal const val EXTRA_BOOK_ID = "book_id"

        fun create(context: Context, bookId: Long = 0L): Intent =
            Intent(context, MemberManageActivity::class.java).putExtra(EXTRA_BOOK_ID, bookId)
    }
}
