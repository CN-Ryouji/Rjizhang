package com.oentap.ledger.setting

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.oentap.ledger.R
import com.oentap.ledger.ui.Choice
import com.oentap.ledger.ui.ChoicePanel
import com.oentap.ledger.ui.PickerChip
import com.oentap.ledger.ui.PickerPanel
import com.oentap.ledger.ui.chooseOne
import com.oentap.ledger.ui.showLedgerMessage
import com.oentap.ledger.ui.showLedgerPicker
import com.oentap.ledger.widget.CommonSettingTextView

/** 单选项按索引关联行内短文案和弹窗选项，取消选择时保留原值。 */
internal fun CommonSettingTextView.bindChoice(
    items: List<String>,
    initial: Int,
    labels: List<String> = items,
    onPick: (Int) -> Unit
) {
    var selected = initial.coerceIn(items.indices)
    setText(labels[selected])
    setOnClickListener {
        context.chooseOne(title, items, selected) { index ->
            selected = index
            setText(labels[index])
            onPick(index)
        }
    }
}

/** 设置模块的跳转与弹窗。 */
object SettingNav {

    /** 依次尝试候选类名，成功打开返回 true。 */
    fun open(context: Context, vararg candidates: String): Boolean {
        for (name in candidates) {
            if (name.isEmpty()) continue
            try {
                val intent = Intent().setClassName(context.packageName, name)
                if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return true
            } catch (e: ActivityNotFoundException) {
                // 目标页面还没实现，继续尝试下一个候选
            } catch (e: Exception) {
                // 启动失败（导出/权限等），继续尝试下一个候选
            }
        }
        android.util.Log.w("SettingNav", "无法打开页面: ${candidates.joinToString()}")
        return false
    }

    /** 带 Intent 参数的跳转（候选类名同上）。 */
    fun openWith(context: Context, extras: android.os.Bundle?, vararg candidates: String): Boolean {
        for (name in candidates) {
            if (name.isEmpty()) continue
            try {
                val intent = Intent().setClassName(context.packageName, name)
                if (extras != null) intent.putExtras(extras)
                if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return true
            } catch (e: ActivityNotFoundException) {
                // 目标页面还没实现，继续尝试下一个候选
            } catch (e: Exception) {
                // 启动失败，继续尝试下一个候选
            }
        }
        android.util.Log.w("SettingNav", "无法打开页面: ${candidates.joinToString()}")
        return false
    }

    fun toast(context: Context?, message: CharSequence?) {
        if (context == null || message.isNullOrEmpty()) return
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun toast(context: Context?, resId: Int) {
        if (context == null) return
        Toast.makeText(context, resId, Toast.LENGTH_SHORT).show()
    }

    /** 每月起始日和整点提醒共用数字网格，点选后立即保存。 */
    fun numberGrid(
        context: Context,
        title: String,
        labels: List<String>,
        selectedIndex: Int,
        onPick: (Int) -> Unit
    ) {
        context.showLedgerPicker { close ->
            PickerPanel(title, close) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(72.dp),
                    state = rememberLazyGridState(initialFirstVisibleItemIndex = selectedIndex),
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false).selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(labels.size) { index ->
                        val checked = index == selectedIndex
                        PickerChip(labels[index], checked, Modifier.semantics { selected = checked }) {
                            close()
                            onPick(index)
                        }
                    }
                }
            }
        }
    }

    fun multiChoice(
        context: Context,
        title: CharSequence?,
        items: Array<String>,
        checked: BooleanArray,
        onChanged: (Int, Boolean) -> Unit
    ) {
        val choices = items.mapIndexed { index, name -> Choice(index.toLong(), name) }
        val initial = checked.indices.filter { checked[it] }.map { it.toLong() }
        context.showLedgerPicker { close ->
            ChoicePanel(title?.toString() ?: "请选择", choices, initial, close, multi = true, onDraft = { ids ->
                for (index in checked.indices) {
                    val selected = index.toLong() in ids
                    if (selected != checked[index]) {
                        checked[index] = selected
                        onChanged(index, selected)
                    }
                }
            }) { _, _ -> }
        }
    }

    fun message(context: Context, title: CharSequence?, message: CharSequence?) {
        context.showLedgerMessage(title, message)
    }

    fun confirm(
        context: Context,
        title: CharSequence?,
        message: CharSequence?,
        positiveRes: Int = R.string.action_confirm,
        onConfirm: () -> Unit
    ) {
        context.showLedgerMessage(title, message, context.getText(positiveRes), onConfirm = onConfirm)
    }
}
