package com.oentap.ledger.bx

import com.oentap.ledger.R
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.extra.SearchFilterActivity
import com.oentap.ledger.main.entry.DetailCreateActivity

/** 待报销和已报销始终可切换，来源明细只交给待报销页。 */
class BxActivity : BxTabsActivity(R.string.bx_action_name, SearchFilterActivity.FROM_BX, detailTypeMode = 1) {
    override fun buildTabs(): List<Tab> = listOf(
        Tab(R.string.bx_wait, R.drawable.ot_receipt, ::add) { BxWaitFragment.newInstance(it, relink) },
        Tab(R.string.bx_finish, R.drawable.ot_check, ::add) { BxFinishFragment.newInstance(it) }
    )

    private fun add(bookId: Long) = DetailCreateActivity.startForBx(this, bookId)

    companion object {
        /** 原版 detail/widget/q.java case 0：带 BxParams 启动报销页（账本取源明细账本）。 */
        fun startRelink(context: android.content.Context, detail: DetailEntity, ownAmount: Double) {
            val params = BxRelinkParams.of(detail, ownAmount).copy(detailType = DetailEntity.TYPE_SPEEDING)
            val intent = android.content.Intent(context, BxActivity::class.java)
            BxRelinkParams.put(intent, params)
            if (context !is android.app.Activity) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
