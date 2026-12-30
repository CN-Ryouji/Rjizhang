package com.oentap.ledger.account

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.core.util.DateUtils
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.data.repo.DayGroup
import com.oentap.ledger.detail.BatchSelectAdapter
import com.oentap.ledger.databinding.AccountDetailActivityHeaderBinding
import com.oentap.ledger.databinding.DetailListItemBinding
import com.oentap.ledger.databinding.MainHomeDayHeaderBinding
import com.oentap.ledger.detail.DetailFormat

/**
 * 账户详情列表：账户信息头 + 日分组标题 + 明细行。
 * 头部由 Activity 通过 [bindHeader] 绑定（金额/额度/卡号都是账户级数据）。
 */
class AccountDetailAdapter(
    private val bindHeader: (AccountDetailActivityHeaderBinding) -> Unit,
    onClick: (DetailEntity) -> Unit,
    onLongClick: (DetailEntity) -> Unit
) : BatchSelectAdapter(onClick, onLongClick) {

    private sealed class Item {
        object Header : Item()
        class Day(val group: DayGroup) : Item()
        class Row(val detail: DetailEntity) : Item()
    }

    private val items = mutableListOf<Item>()
    private var compact = false
    private var hideAmount = false

    fun submit(groups: List<DayGroup>, compact: Boolean, hideAmount: Boolean) {
        this.compact = compact
        this.hideAmount = hideAmount
        items.clear()
        items.add(Item.Header)
        groups.forEach { group ->
            items.add(Item.Day(group))
            group.items.forEach { items.add(Item.Row(it)) }
        }
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is Item.Header -> TYPE_HEADER
        is Item.Day -> TYPE_DAY
        is Item.Row -> TYPE_ROW
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderHolder(AccountDetailActivityHeaderBinding.inflate(inflater, parent, false))
            TYPE_DAY -> DayHolder(MainHomeDayHeaderBinding.inflate(inflater, parent, false))
            else -> RowHolder(DetailListItemBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is Item.Header -> (holder as HeaderHolder).bind()
            is Item.Day -> (holder as DayHolder).bind(item.group)
            is Item.Row -> (holder as RowHolder).bind(item.detail, position)
        }
    }

    override fun getItemCount(): Int = items.size

    private fun amount(value: Double): String =
        if (hideAmount) DetailFormat.HIDE_TEXT
        else AmountUtils.display(value, compact)

    private inner class HeaderHolder(
        private val binding: AccountDetailActivityHeaderBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind() = bindHeader(binding)
    }

    private inner class DayHolder(
        private val binding: MainHomeDayHeaderBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(group: DayGroup) {
            val context = binding.root.context
            binding.tvDate.text = DateUtils.dayHeader(group.dayStart).replace("星期", "周")
            val expense = group.expense
            val income = group.income
            binding.tvDayExpense.text = amount(expense)
            binding.tvDayIncome.text = amount(income)
            binding.tvDayExpense.setTextColor(DetailFormat.amountColor(context, DetailEntity.TYPE_SPEEDING, 0, false))
            binding.tvDayIncome.setTextColor(DetailFormat.amountColor(context, DetailEntity.TYPE_INCOME, 0, false))
            binding.tvDayExpenseTitle.visibility = if (expense > 0) View.VISIBLE else View.GONE
            binding.tvDayIncomeTitle.visibility = if (income > 0) View.VISIBLE else View.GONE
            binding.tvDayExpense.visibility = if (expense > 0) View.VISIBLE else View.GONE
            binding.tvDayIncome.visibility = if (income > 0) View.VISIBLE else View.GONE
        }
    }

    private inner class RowHolder(
        private val binding: DetailListItemBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(detail: DetailEntity, position: Int) {
            bindDetail(binding, detail, position)
        }
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_DAY = 1
        private const val TYPE_ROW = 2
    }
}
