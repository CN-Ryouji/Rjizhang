package com.oentap.ledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.oentap.ledger.core.base.XxSettingActivity
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 账户、预算和周期表单共用固定在底部的操作区。 */
internal fun XxSettingActivity.ledgerFormActions(label: String, delete: (() -> Unit)? = null, save: () -> Unit) {
    bottomActions = { FormButtons(label, delete = delete, save = save) }
}

@Composable
internal fun FormButtons(
    label: String,
    modifier: Modifier = Modifier.background(MiuixTheme.colorScheme.surface).navigationBarsPadding().imePadding()
        .padding(horizontal = 16.dp),
    delete: (() -> Unit)? = null,
    secondaryButton: @Composable (RowScope.() -> Unit)? = null,
    save: () -> Unit
) {
    Row(modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (delete != null) TextButton(text = "删除", modifier = Modifier.weight(1f), onClick = delete)
        secondaryButton?.invoke(this)
        TextButton(text = label, modifier = Modifier.weight(2f),
            colors = ButtonDefaults.textButtonColorsPrimary(), onClick = save)
    }
}
