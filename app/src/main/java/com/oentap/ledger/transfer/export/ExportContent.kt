package com.oentap.ledger.transfer.export

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.oentap.ledger.R
import com.oentap.ledger.transfer.TransferUi
import com.oentap.ledger.ui.DismissibleNotice
import com.oentap.ledger.ui.LedgerNotice
import com.oentap.ledger.ui.LedgerSegments
import com.oentap.ledger.ui.PickerPanel
import com.oentap.ledger.widget.SettingHelp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference

internal enum class ExportRange(val label: Int) {
    MONTH(R.string.setting_export_current_month),
    YEAR(R.string.setting_export_current_year),
    ALL(R.string.setting_export_all),
    CUSTOM(R.string.setting_export_custom)
}

@Composable
internal fun ExportContent(
    bookName: String,
    range: ExportRange,
    startDay: Long,
    endDay: Long,
    enabled: Boolean,
    onBook: () -> Unit,
    onRange: (ExportRange) -> Unit,
    onStart: () -> Unit,
    onEnd: () -> Unit,
    onExport: () -> Unit,
    onSettings: () -> Unit
) {
    val group = Modifier.padding(horizontal = 12.dp).fillMaxWidth()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp)) {
        item {
            Card(group) {
                ArrowPreference(title = stringResource(R.string.setting_export_book), summary = bookName,
                    enabled = enabled, onClick = onBook)
            }
        }
        item {
            SmallTitle(stringResource(R.string.setting_export_date_title), Modifier.padding(top = 8.dp))
            Card(group) {
                LedgerSegments(
                    tabs = ExportRange.entries.map { stringResource(it.label) },
                    selectedMode = range.ordinal,
                    modifier = Modifier.padding(12.dp),
                    onSelect = { onRange(ExportRange.entries[it]) }
                )
                if (range == ExportRange.CUSTOM) {
                    ArrowPreference(title = stringResource(R.string.date_picker_date_start),
                        summary = TransferUi.dateText(startDay), enabled = enabled, onClick = onStart)
                    ArrowPreference(title = stringResource(R.string.date_picker_date_end),
                        summary = TransferUi.dateText(endDay), enabled = enabled, onClick = onEnd)
                }
            }
        }
        item {
            TextButton(text = stringResource(R.string.setting_export_btn), modifier = group.padding(top = 14.dp),
                colors = ButtonDefaults.textButtonColorsPrimary(), enabled = enabled, onClick = onExport)
            Card(group.padding(top = 14.dp)) {
                ArrowPreference(title = stringResource(R.string.setting_export_setting),
                    enabled = enabled, onClick = onSettings)
            }
            LedgerNotice(stringResource(R.string.setting_export_tip), group.padding(top = 14.dp),
                icon = R.drawable.ot_archive)
        }
    }
}

@Composable
internal fun ExportSettings(
    allFields: Boolean,
    imageMode: Int,
    onFields: () -> Unit,
    onFieldsHelp: () -> Unit,
    onImages: () -> Unit,
    close: () -> Unit
) {
    PickerPanel(stringResource(R.string.setting_export_setting), close, closeLabel = "关闭") {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            DismissibleNotice("setting_export_fragment_dialog_tip", stringResource(R.string.setting_export_dialog),
                Modifier.padding(bottom = 12.dp))
            Card {
                val fieldsTitle = stringResource(R.string.setting_export_element)
                ArrowPreference(title = fieldsTitle, summary = if (allFields) "全部" else "部分",
                    endActions = { SettingHelp(fieldsTitle, onFieldsHelp) }, onClick = onFields)
                ArrowPreference(title = stringResource(R.string.setting_export_image),
                    summary = stringArrayResource(R.array.export_image)[imageMode], onClick = onImages)
            }
            if (imageMode != ExportDataBuilder.IMAGE_NONE) {
                val embed = imageMode == ExportDataBuilder.IMAGE_EMBED
                val tip = if (embed) R.string.setting_export_image_tip else R.string.setting_export_image_tip2
                LedgerNotice(stringResource(tip), Modifier.padding(top = 12.dp), error = !embed)
            }
        }
    }
}
