package com.oentap.ledger.budget

import com.oentap.ledger.ui.inputLedgerText
import com.oentap.ledger.ui.AmountPanel
import com.oentap.ledger.ui.showLedgerMessage
import com.oentap.ledger.ui.PositiveIntPanel
import com.oentap.ledger.ui.showLedgerPicker
import com.oentap.ledger.ui.pickLedgerDate
import com.oentap.ledger.ui.chooseOne
import com.oentap.ledger.ui.chooseMany
import android.content.Context

/** 预算、周期任务和记账模板的通用选择与输入。 */
object SimpleDialogs {

    /** 单行文本输入。 */
    fun inputText(
        context: Context,
        title: Int,
        initial: String?,
        hint: Int = 0,
        onResult: (String) -> Unit
    ) {
        context.inputLedgerText(context.getString(title), initial, if (hint == 0) null else context.getString(hint), save = onResult)
    }

    /**
     * 金额输入。
     * @param allowNegative 允许负数（结余目标）
     * @param onResult 返回解析后的金额；输入非法时不回调
     */
    fun inputAmount(
        context: Context,
        title: Int,
        initial: Double,
        allowNegative: Boolean,
        onResult: (Double) -> Unit
    ) {
        context.showLedgerPicker { close ->
            AmountPanel(context.getString(title), initial, close, signed = allowNegative, save = onResult)
        }
    }

    /** 周期任务的重复天数和执行次数。 */
    fun inputInt(context: Context, title: Int, initial: Int, error: Int, onResult: (Int) -> Unit) {
        context.showLedgerPicker { close ->
            PositiveIntPanel(context.getString(title), initial, context.getString(error), close, onResult)
        }
    }

    /** 单选。 */
    fun singleChoice(
        context: Context,
        title: CharSequence,
        items: List<CharSequence>,
        checkedIndex: Int,
        onPick: (Int) -> Unit
    ) {
        if (items.isNotEmpty()) context.chooseOne(title, items, checkedIndex, onPick)
    }

    /** 多选。 */
    fun multiChoice(
        context: Context,
        title: CharSequence,
        items: List<CharSequence>,
        checked: BooleanArray,
        onPick: (BooleanArray) -> Unit
    ) {
        context.chooseMany(title, items, checked, onPick)
    }

    /** 日期选择（返回当天 0 点的时间戳）。 */
    fun pickDate(context: Context, initial: Long, onPick: (Long) -> Unit) {
        context.pickLedgerDate(initial) { onPick(com.oentap.ledger.core.util.DateUtils.dayStart(it)) }
    }

    /** 简易确认框。 */
    fun confirm(context: Context, title: Int, message: CharSequence, onConfirm: () -> Unit) {
        context.showLedgerMessage(context.getText(title), message, onConfirm = onConfirm)
    }

}
