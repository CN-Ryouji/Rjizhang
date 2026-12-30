package com.oentap.ledger.bx

import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AppConfigEntity
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.extra.SearchFilterActivity
import com.oentap.ledger.main.entry.DetailCreateActivity
import com.oentap.ledger.ui.showLedgerMessage
import kotlinx.coroutines.launch

/** 常规入口可切换应收、应付，改记时只显示来源明细对应的方向。 */
class PreActivity : BxTabsActivity(R.string.pre_title, SearchFilterActivity.FROM_PRE_INCOME, detailTypeMode = 3) {
    override val initialTab: Int get() = if (intent.getIntExtra(EXTRA_TAB, 1) == 0) 1 else 0

    override fun buildTabs(): List<Tab> {
        val income = Tab(R.string.pre_income, R.drawable.ot_income,
            add = { DetailCreateActivity.startForPreIncome(this, it) }) {
            PreListFragment.newInstance(it, DetailEntity.TYPE_INCOME, relink)
        }
        val payable = Tab(R.string.pre_speeding, R.drawable.ot_expense,
            add = { DetailCreateActivity.startForPreSpeeding(this) }) {
            PreListFragment.newInstance(it, DetailEntity.TYPE_SPEEDING, relink)
        }
        return when (relink?.detailType) {
            null -> listOf(income, payable)
            DetailEntity.TYPE_SPEEDING -> listOf(payable)
            else -> listOf(income)
        }
    }

    override fun initView(savedInstanceState: Bundle?) {
        super.initView(savedInstanceState)
        lifecycleScope.launch { showFirstTipIfNeeded() }
    }

    private suspend fun showFirstTipIfNeeded() {
        val dao = AppDatabase.get(this@PreActivity).appConfigDao()
        // 原版 entity/AppConfigEntity.java:14-16 是布尔语义（Boolean.parseBoolean），
        // 不能再用「存在即已读」——否则任何写 "false" 的路径都会把提示永久吞掉。
        if (dao.get(KEY_PRE_TIP)?.toBoolean() == true) return
        // 原版 dialog.d.v(activity, pre_title, pre_income_tip, false)：第四参 false = 不可取消
        showLedgerMessage(getText(R.string.pre_title), getText(R.string.pre_income_tip),
            getText(R.string.tip_confirm), cancelable = false)
        dao.put(AppConfigEntity(key = KEY_PRE_TIP, value = "true"))
    }

    companion object {
        const val EXTRA_TAB = "init"
        private const val KEY_PRE_TIP = "show_pre_income_tip"

        /** 原版 PreActivity.start(context, tab)：tab=0 应付、1 应收。 */
        fun start(context: android.content.Context, tab: Int = 1) {
            val intent = android.content.Intent(context, PreActivity::class.java)
                .putExtra(EXTRA_TAB, tab)
            if (context !is android.app.Activity) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        /**
         * 原版 detail/widget/q.java case 1/5：带 BxParams 启动 PreActivity。
         * 按源明细类型只显示应收（收入）或应付（支出）单 Tab，确认页预填源明细金额/账户/日期。
         */
        fun startRelink(context: android.content.Context, detail: DetailEntity, ownAmount: Double) {
            val params = BxRelinkParams.of(detail, ownAmount)
            val intent = android.content.Intent(context, PreActivity::class.java)
            BxRelinkParams.put(intent, params)
            if (context !is android.app.Activity) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
