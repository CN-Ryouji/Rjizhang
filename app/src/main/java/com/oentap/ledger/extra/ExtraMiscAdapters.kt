package com.oentap.ledger.extra

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.R
import com.oentap.ledger.core.widget.WidgetUtils
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.databinding.DetailListItemBinding
import com.oentap.ledger.detail.DetailRowRenderer
import com.oentap.ledger.detail.styleDetailRow
import com.oentap.ledger.ui.LedgerTheme
import top.yukonga.miuix.kmp.basic.Checkbox

/**
 * 对账明细列表：布局 detail_list_item（复用 [DetailRowRenderer]，打开勾选框）。
 *
 * 勾选状态存在 DetailEntity.refundAccountId（-100 = 已核对），见 [ExtraReconciliation]。
 */
class ExtraReconcileAdapter(
    private val renderer: DetailRowRenderer,
    private val onCheck: (DetailEntity, Boolean) -> Unit,
    private val onClick: (DetailEntity) -> Unit,
    private val onLongClick: (DetailEntity) -> Unit
) : RecyclerView.Adapter<ExtraReconcileAdapter.Holder>() {

    class Holder(val binding: DetailListItemBinding) : RecyclerView.ViewHolder(binding.root) {
        val check = ComposeView(binding.root.context)

        init {
            binding.root.updateLayoutParams<ViewGroup.MarginLayoutParams> { setMargins(0, 0, 0, 0) }
            binding.root.setCardBackgroundColor(binding.root.context.getColor(R.color.settings_card))
            binding.selectionSlot.updateLayoutParams { height = WidgetUtils.dp(binding.root, 48f) }
            binding.selectionSlot.addView(check, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
    }

    private var items: List<DetailEntity> = emptyList()

    fun submit(list: List<DetailEntity>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(DetailListItemBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val detail = items[position]
        styleDetailRow(holder.binding, position)
        val checked = ExtraReconciliation.isChecked(detail)
        renderer.bind(holder.binding, detail, selectable = true, checked = checked)
        holder.binding.ckb.visibility = View.GONE
        val name = holder.binding.tvName.text.toString()
        holder.check.setContent {
            LedgerTheme {
                key(detail.id) {
                    Box(Modifier.fillMaxSize().semantics { contentDescription = name + "对账状态" }
                        .toggleable(checked, role = Role.Checkbox, onValueChange = { onCheck(detail, it) }),
                        contentAlignment = Alignment.Center) {
                        Checkbox(state = ToggleableState(checked), onClick = null)
                    }
                }
            }
        }
        holder.binding.root.setOnClickListener { onClick(detail) }
        holder.binding.root.setOnLongClickListener {
            onLongClick(detail)
            true
        }
    }

    override fun getItemCount(): Int = items.size
}
