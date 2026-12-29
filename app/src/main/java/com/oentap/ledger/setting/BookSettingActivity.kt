package com.oentap.ledger.setting

import com.oentap.ledger.ui.Choice
import com.oentap.ledger.ui.ChoicePanel
import com.oentap.ledger.ui.showLedgerPicker
import com.oentap.ledger.misc.CurrencyManageActivity
import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.extra.ExtraCurrencyTable
import com.oentap.ledger.extra.ExtraCurrency
import com.oentap.ledger.misc.CurrencySupport
import com.oentap.ledger.databinding.SettingBookActivityBinding
import kotlinx.coroutines.launch

/**
 * 账本管理（原版 com.cxincx.xxjz.setting.SettingBookActivity，布局 setting_book_activity.xml）。
 *
 * 原版行为：
 * - 5 个类别维度各显示该类别的条数（onStart 刷新），点击进入类别管理；
 * - 标签 / 角色 / 商家显示条数，点击进入对应管理页；功能关闭时整行隐藏；
 * - 本位币显示当前账本币种，点击在选择器里切换（多币种关闭时提示开通路径）。
 */
class BookSettingActivity : XxSettingActivity() {

    private lateinit var binding: SettingBookActivityBinding
    private val settings by lazy { Settings.get(this) }
    private val database by lazy { AppDatabase.get(this) }

    override fun initContentView() {
        binding = SettingBookActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        toolbar.title = getString(R.string.setting_book)

        // 类别管理（原版 TypeManageActivity，按 detailType 区分支出/收入/转账/借贷/系统）
        binding.tvSpeedingType.setOnClickListener { openTypeManage(0) }
        binding.tvIncomeType.setOnClickListener { openTypeManage(1) }
        binding.tvTransferType.setOnClickListener { openTypeManage(2) }
        binding.tvBorrowType.setOnClickListener { openTypeManage(3) }
        binding.tvSystemType.setOnClickListener { openTypeManage(4) }

        binding.tvTag.setOnClickListener {
            SettingNav.open(this, "com.oentap.ledger.manage.TagManageActivity")
        }
        binding.tvMember.setOnClickListener {
            SettingNav.open(this, "com.oentap.ledger.manage.MemberManageActivity")
        }
        binding.tvShop.setOnClickListener {
            SettingNav.open(this, "com.oentap.ledger.manage.ShopManageActivity")
        }
        binding.tvBaseCurrency.setOnClickListener { pickBaseCurrency() }

        // 原版 initView：多账本/标签/角色/商家功能关闭时整行隐藏
        binding.tvShop.visibility = if (settings.showShop) View.VISIBLE else View.GONE
        binding.tvMember.visibility = if (settings.showMember) View.VISIBLE else View.GONE
        binding.tvTag.visibility = if (settings.showTag) View.VISIBLE else View.GONE
    }

    override fun onStart() {
        super.onStart()
        // 原版 onStart -> updateDataCountChanged()
        lifecycleScope.launch { loadCounts() }
    }

    private fun openTypeManage(detailType: Int) {
        SettingNav.openWith(
            this,
            Bundle().apply {
                putInt("detail_type", detailType)
                putLong("book_id", settings.currentBookId)
            },
            "com.oentap.ledger.manage.CategoryManageActivity"
        )
    }

    // ---------------- 数据 ----------------

    private suspend fun loadCounts() {
        val bookId = settings.currentBookId
        // 类别条数（原版 c3.q.M(detailType)）
        binding.tvSpeedingType.setText(database.categoryDao().list(0).size.toString())
        binding.tvIncomeType.setText(database.categoryDao().list(1).size.toString())
        binding.tvTransferType.setText(database.categoryDao().list(2).size.toString())
        binding.tvBorrowType.setText(database.categoryDao().list(3).size.toString())
        binding.tvSystemType.setText(database.categoryDao().list(4).size.toString())

        // 标签 / 商家 / 角色（原版按 bookId + isDelete 过滤）
        val tagCount = database.tagDao().all().count { it.bookId == bookId }
        val shopCount = database.shopDao().all().count { it.bookId == bookId }
        val memberCount = database.memberDao().all().count { it.bookId == bookId }
        binding.tvTag.setText(tagCount.toString())
        binding.tvShop.setText(shopCount.toString())
        binding.tvMember.setText(memberCount.toString())

        updateBaseCurrencyText()
    }

    private suspend fun updateBaseCurrencyText() {
        val book = database.accountBookDao().find(settings.currentBookId)
        val table = ExtraCurrencyTable.load(database, settings)
        val currencyId = book?.currency ?: 0
        binding.tvBaseCurrency.setText(table.nameOf(currencyId))
    }

    // ---------------- 本位币 ----------------

    private fun pickBaseCurrency() {
        // 原版 t0 case 0：多币种功能关闭时提示开通路径
        if (!settings.showCurrency) {
            SettingNav.toast(this, getString(R.string.home_currency_no_open_tip))
            return
        }
        val bookId = settings.currentBookId
        lifecycleScope.launch {
            CurrencySupport.ensureSeed(database, settings)
            val book = database.accountBookDao().find(bookId) ?: return@launch
            val table = ExtraCurrencyTable.load(database, settings)
            val enabled = database.currencyDao().all()
                .filter { it.use && !it.isDelete }
                .sortedBy { it.order }
            // 原版 setting.currency.c.l()：本位币置顶，本位币不是人民币时人民币插在其后，再跟启用币种
            val rows = LinkedHashMap<Int, ExtraCurrency>()
            val base = table.entity(book.currency)
            rows[base.id] = base
            if (base.id != ExtraCurrencyTable.RMB.id) rows[ExtraCurrencyTable.RMB.id] = ExtraCurrencyTable.RMB
            enabled.forEach { entity ->
                val currency = ExtraCurrency(entity.id.toInt(), entity.name, entity.code, entity.rate)
                if (!rows.containsKey(currency.id)) rows[currency.id] = currency
            }
            val choices = rows.values.map { Choice(it.id.toLong(), it.name + " " + it.code) }
            showLedgerPicker { close ->
                ChoicePanel("本位币", choices, listOf(book.currency.toLong()), close,
                    onManage = { CurrencyManageActivity.start(this@BookSettingActivity) }) { ids, _ ->
                    val chosen = ids.single().toInt()
                    if (chosen != book.currency) {
                        lifecycleScope.launch {
                            showLoadingDialog(R.string.doing)
                            val entity = database.accountBookDao().find(bookId)
                            if (entity != null) {
                                entity.currency = chosen
                                database.accountBookDao().update(entity)
                            }
                            dismissLoadingDialog()
                            updateBaseCurrencyText()
                        }
                    }
                }
            }
        }
    }
}
