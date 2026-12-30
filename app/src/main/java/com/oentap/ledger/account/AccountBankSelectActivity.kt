package com.oentap.ledger.account

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.oentap.ledger.R
import com.oentap.ledger.extra.BankPickerRow
import com.oentap.ledger.extra.ExtraBanks
import com.oentap.ledger.manage.ManageActivity
import top.yukonga.miuix.kmp.basic.Card

/**
 * 新增账户 - 选择银行 / 机构（原版 account/AccountBankSelectActivity）。
 *
 * 原版流程：添加账户 -> 选账户类型 -> 选银行/机构 -> 账户表单。
 * 表单里的「账户图标」也复用本页（iconOnly 模式）挑选银行图标。
 */
class AccountBankSelectActivity : ManageActivity() {

    private var type: Int = 0
    private var typeName: String = ""
    private var iconOnly: Boolean = false
    private var all: List<AccountBankItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        type = intent.getIntExtra(EXTRA_TYPE, 0)
        typeName = intent.getStringExtra(EXTRA_TYPE_NAME).orEmpty()
        if (typeName.isEmpty()) typeName = AccountTypes.nameOf(this, type)
        iconOnly = intent.getBooleanExtra(EXTRA_ICON_ONLY, false)
        pageTitle = if (iconOnly) {
            getString(R.string.account_icon)
        } else {
            getString(R.string.account_create_title, typeName)
        }
        all = if (iconOnly) AccountBanks.iconItems(this) else AccountBanks.items(this, type)
    }

    @Composable
    override fun Content() {
        val searchTitle = when {
            iconOnly -> pageTitle
            type == AccountBanks.TYPE_NET -> typeName
            else -> "银行或机构"
        }
        ManageContent(searchTitle) {
            val query = keyword
            val results = remember(query) {
                all.filter { it.name == "自定义" || ExtraBanks.matches(it.name, query) }
            }
            val state = rememberLazyListState()
            LaunchedEffect(query) { state.scrollToItem(0) }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = state,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(results) { bank ->
                    Card { BankPickerRow(bank.name, bank.iconRes) { onPicked(bank) } }
                }
            }
        }
    }

    private fun onPicked(item: AccountBankItem) {
        if (iconOnly) {
            val data = Intent()
                .putExtra(EXTRA_RESULT_ICON, item.iconRes)
                .putExtra(EXTRA_RESULT_NAME, item.name)
            setResult(Activity.RESULT_OK, data)
            finish()
            return
        }
        val custom = item.name == "自定义"
        val name = if (custom) keyword else item.name
        AccountEditActivity.start(this, type, item.iconRes, name, typeName)
        finish()
    }

    companion object {
        private const val EXTRA_TYPE = "init"
        private const val EXTRA_TYPE_NAME = "init2"
        private const val EXTRA_ICON_ONLY = "icon_only"
        const val EXTRA_RESULT_ICON = "icon"
        const val EXTRA_RESULT_NAME = "name"

        fun start(context: Context, type: Int, typeName: String) {
            val intent = Intent(context, AccountBankSelectActivity::class.java)
                .putExtra(EXTRA_TYPE, type)
                .putExtra(EXTRA_TYPE_NAME, typeName)
            context.startActivity(intent)
        }

        fun iconPicker(context: Context, type: Int): Intent =
            Intent(context, AccountBankSelectActivity::class.java)
                .putExtra(EXTRA_TYPE, type)
                .putExtra(EXTRA_ICON_ONLY, true)
    }
}
