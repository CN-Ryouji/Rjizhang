package com.oentap.ledger.extra

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.oentap.ledger.R
import com.oentap.ledger.account.AccountDetailActivity
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.databinding.AccountManageActivityBinding
import com.oentap.ledger.manage.ManageActivity
import kotlinx.coroutines.launch

/** 全部账户和隐藏账户共用明细入口，显示状态由明细页管理。 */
class AccountListActivity : ManageActivity() {

    private val accountList by lazy { AccountManageActivityBinding.inflate(layoutInflater) }
    private lateinit var adapter: ExtraAccountListAdapter

    private var onlyHidden = true
    private var rows: List<ExtraAccountRow> = emptyList()
    private var typeNames: Map<Int, String> = emptyMap()
    /** 分组顺序（原版 AccountGroupEntity.order，存在 app_config 的 GROUP_ORDER）。 */
    private var groupOrder: List<Int> = emptyList()
    private var hideAmount = false
    private val collapsed = mutableSetOf<Int>()

    private val database: AppDatabase get() = AppDatabase.get(this)
    private val store: ExtraAccountStore get() = ExtraAccountStore(database)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onlyHidden = intent.getBooleanExtra(EXTRA_ONLY_HIDDEN, true)
        pageTitle = getString(if (onlyHidden) R.string.account_hidden else R.string.menu_account)
        if (!onlyHidden) toggleSearch()
        accountList.rvList.layoutManager = LinearLayoutManager(this)
        accountList.rvList.addItemDecoration(
            com.oentap.ledger.core.util.ListSpacing(com.oentap.ledger.core.util.UiUtils.dp(this, 2f))
        )
        // 列表常驻 1 个表头项，所以空态阈值是 1
        accountList.rvList.setEmptyView(accountList.emptyView, 1)
        adapter = ExtraAccountListAdapter(
            onClick = { row -> AccountDetailActivity.start(this, row.account) },
            onGroupClick = if (onlyHidden) null else ::onGroupClick
        )
        accountList.rvList.adapter = adapter
        hideAmount = Settings.get(this).flag(KEY_HIDE_AMOUNT)
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch { load() }
    }

    @Composable
    override fun Content() {
        ManageList(accountList.root)
    }

    override fun applyFilter() = render()

    // ---------------- 数据 ----------------

    private suspend fun load() {
        val db = database
        typeNames = ExtraAccountTypes.names(this, db)
        // 分组顺序与原版一致：取 app_config 的 GROUP_ORDER（原版 AccountGroupEntity.order），首页同样口径
        groupOrder = ExtraAccountTypes.loadGroupOrder(db)
        val bookId = Settings.get(this).currentBookId.takeIf { it > 0L } ?: store.bookId()
        val accounts = store.accountsForBook(bookId)
        val listed = if (onlyHidden) accounts.filter { it.isHide } else accounts
        rows = store.sortRows(store.rows(listed, store.details()), store.sortMode())
        render()
    }

    private fun render() {
        accountList.emptyView.setText(when {
            keyword.isNotEmpty() -> R.string.empty_data
            onlyHidden -> R.string.account_hide_empty_tip
            else -> R.string.account_empty_tip
        })
        val groups = buildGroups()
        val visible = groups.flatMap { it.rows }
        val sum = AccountRepositorySum.of(visible)
        val headerText = getString(
            R.string.account_list_info,
            visible.size,
            if (hideAmount) getString(R.string.account_hide_amount)
            else AmountUtils.grouped(sum)
        )
        adapter.submit(groups, headerText, hideAmount)
    }

    private fun buildGroups(): List<ExtraAccountGroup> {
        val query = keyword
        if (query.isNotEmpty()) {
            val matched = rows.filter { it.account.name.contains(query, ignoreCase = true) }
            if (matched.isEmpty()) return emptyList()
            return listOf(ExtraAccountGroup(-2, "搜索结果", matched))
        }
        val typedRows = if (onlyHidden) rows else rows.filterNot { it.account.isHide }
        val map = typedRows.groupBy { it.account.type }
        val result = ArrayList<ExtraAccountGroup>(map.size + 1)
        ExtraAccountTypes.sortGroups(map.keys.toList(), groupOrder).forEach { type ->
            val list = map[type] ?: return@forEach
            result.add(
                ExtraAccountGroup(
                    type = type,
                    name = typeNames[type] ?: getString(R.string.account_type_custom),
                    rows = list,
                    expanded = !collapsed.contains(type)
                )
            )
        }
        if (onlyHidden) return result
        val hidden = rows.filter { it.account.isHide }
        if (hidden.isNotEmpty()) {
            result.add(
                ExtraAccountGroup(
                    -1,
                    getString(R.string.account_hidden),
                    hidden,
                    !collapsed.contains(-1)
                )
            )
        }
        return result
    }

    // ---------------- 交互 ----------------

    private fun onGroupClick(group: ExtraAccountGroup) {
        if (group.type < 0) return
        if (!collapsed.remove(group.type)) collapsed.add(group.type)
        render()
    }

    companion object {
        private const val EXTRA_ONLY_HIDDEN = "init"

        /** 金额隐身开关（与 AccountFragment 共用同一个 flag）。 */
        private const val KEY_HIDE_AMOUNT = "hide_account_amount"

        /** 隐藏账户列表。 */
        fun start(context: Context, onlyHidden: Boolean) {
            context.startActivity(createIntent(context, onlyHidden))
        }

        fun createIntent(context: Context, onlyHidden: Boolean): Intent =
            Intent(context, AccountListActivity::class.java)
                .putExtra(EXTRA_ONLY_HIDDEN, onlyHidden)
    }
}
