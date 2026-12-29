package com.oentap.ledger.misc

import com.oentap.ledger.ui.showLedgerMessage
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.CurrencyEntity
import com.oentap.ledger.databinding.CurrencyEditActivityBinding
import kotlinx.coroutines.launch

/**
 * 新增/编辑币种（原版 setting/currency/CurrencyEditActivity，布局 currency_edit_activity.xml）。
 *
 * 行为对齐原版：
 * - 自定义币种（custom）：可编辑名称 / 符号 / 汇率，隐藏「自动设置汇率」；
 *   新建时标题「新增币种」并自动聚焦名称输入框；编辑时显示删除按钮；
 * - 内置币种（非 custom）：标题显示币种名，只能改汇率，且「自动设置汇率」打开时汇率不可编辑；
 * - 保存校验：名称/符号非空且不重复、汇率为 (0, 99999] 的数字。
 *
 * 汇率保存口径：输入的是相对账本本位币的净汇率，入库前按本位币汇率换算（见 CurrencySupport）。
 */
class CurrencyEditActivity : XxSettingActivity() {

    private lateinit var binding: CurrencyEditActivityBinding

    private var currencyId = 0L
    private var bookCurrency = 0
    private var baseRate = 1f
    private var entity = CurrencyEntity()
    private var isNew = false
    private var loading = true

    override fun initContentView() {
        binding = CurrencyEditActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        currencyId = intent.getLongExtra(EXTRA_ID, 0L)
        binding.btnSave.isEnabled = false
        binding.btnSave.setOnClickListener { save() }
        lifecycleScope.launch { load() }
    }

    private suspend fun load() {
        val db = AppDatabase.get(this@CurrencyEditActivity)
        val settings = Settings.get(this@CurrencyEditActivity)
        val bookId = settings.currentBookId.takeIf { it > 0L }
            ?: db.accountBookDao().all().firstOrNull()?.id
            ?: 1L
        if (settings.currentBookId != bookId) settings.currentBookId = bookId
        bookCurrency = db.accountBookDao().find(bookId)?.currency ?: 0
        baseRate = CurrencySupport.baseRateOf(db, bookCurrency)

        val found = if (currencyId > 0L) db.currencyDao().find(currencyId) else null
        if (found == null) {
            entity = CurrencyEntity(custom = true, use = true, auto = false)
            isNew = true
        } else {
            entity = found
        }
        bind()
    }

    private fun bind() {
        loading = false
        binding.btnSave.isEnabled = true
        binding.switchAuto.visibility = View.GONE
        binding.btnDelete.visibility = View.GONE

        if (entity.custom) {
            binding.edtNameLayout.visibility = View.VISIBLE
            binding.edtCodeLayout.visibility = View.VISIBLE
            binding.edtRateLayout.isEnabled = true
            binding.edtName.setText(entity.name)
            binding.edtCode.setText(entity.code)
            if (isNew) {
                toolbar.title = getString(R.string.currency_create_label)
                binding.edtRate.setText("")
                focusInput(binding.edtName)
            } else {
                toolbar.title = getString(R.string.currency_edit_label)
                binding.edtRate.setText(
                    CurrencySupport.formatRate(CurrencySupport.netRate(entity, bookCurrency, baseRate))
                )
                binding.btnDelete.visibility = View.VISIBLE
                binding.btnDelete.setOnClickListener { showDeleteDialog() }
            }
            return
        }

        // 内置币种：只能改汇率
        toolbar.title = entity.name
        binding.edtNameLayout.visibility = View.GONE
        binding.edtCodeLayout.visibility = View.GONE
        binding.switchAuto.visibility = View.VISIBLE
        binding.edtRate.setText(
            CurrencySupport.formatRate(CurrencySupport.netRate(entity, bookCurrency, baseRate))
        )
        binding.switchAuto.setChecked(entity.auto)
        binding.edtRateLayout.isEnabled = !entity.auto
        binding.switchAuto.setOnCheckedChangeListener { _, checked ->
            binding.edtRateLayout.isEnabled = !checked
        }
    }

    private fun save() {
        if (loading) return
        val name = binding.edtName.text?.toString()?.trim().orEmpty()
        val code = binding.edtCode.text?.toString()?.trim()?.uppercase().orEmpty()
        if (entity.custom) {
            if (name.isEmpty()) {
                toast(getString(R.string.currency_name_empty))
                return
            }
            if (code.isEmpty()) {
                toast(getString(R.string.currency_code_empty))
                return
            }
        }
        val rateText = binding.edtRate.text?.toString()?.trim().orEmpty()
        if (rateText.isEmpty()) {
            toast(getString(R.string.currency_rate_empty))
            return
        }
        val netRate = rateText.toFloatOrNull()
        if (netRate == null || netRate <= 0f || netRate > 99999f) {
            toast(getString(R.string.currency_rate_error))
            return
        }

        lifecycleScope.launch {
            val db = AppDatabase.get(this@CurrencyEditActivity)
            val dao = db.currencyDao()
            val all = dao.all()
            if (entity.custom) {
                if (all.any { it.id != entity.id && it.name == name }) {
                    toast(getString(R.string.currency_name_same))
                    return@launch
                }
                if (all.any { it.id != entity.id && it.code == code }) {
                    toast(getString(R.string.currency_code_same))
                    return@launch
                }
            }

            if (entity.custom) {
                entity.name = name
                entity.code = code
            } else {
                entity.auto = binding.switchAuto.getSwitch().isChecked
            }
            entity.rate = CurrencySupport.storedRate(netRate, bookCurrency, baseRate)

            if (isNew || entity.id <= 0L) {
                // 原版 CurrencyEditViewModel.createNewEntity：自定义币种 id 从 10000 起递增
                val maxCustomId = dao.all().filter { it.custom }.maxOfOrNull { it.id } ?: 0L
                val id = maxOf(10000L, maxCustomId) + 1L
                entity.id = id
                entity.order = id
                entity.custom = true
                entity.use = true
                entity.auto = false
                entity.isDelete = false
                dao.insert(entity)
            } else {
                dao.update(entity)
            }
            setResult(RESULT_OK)
            finish()
        }
    }

    private fun showDeleteDialog() {
        showLedgerMessage(getText(R.string.action_delete), getText(R.string.currency_delete)) { delete() }
    }

    private fun delete() {
        lifecycleScope.launch {
            entity.isDelete = true
            AppDatabase.get(this@CurrencyEditActivity).currencyDao().update(entity)
            setResult(RESULT_OK)
            finish()
        }
    }

    private fun focusInput(view: android.widget.EditText) {
        view.requestFocus()
        view.post {
            val manager = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            manager?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun toast(message: CharSequence) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val EXTRA_ID = "init"

        fun createIntent(context: Context, id: Long): Intent =
            Intent(context, CurrencyEditActivity::class.java).putExtra(EXTRA_ID, id)

        fun start(context: Context, id: Long) {
            context.startActivity(createIntent(context, id))
        }
    }
}
