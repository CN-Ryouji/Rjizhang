package com.oentap.ledger.transfer.export

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.core.base.BaseActivity
import com.oentap.ledger.core.base.XxFragment
import com.oentap.ledger.core.util.DateUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AccountBookEntity
import com.oentap.ledger.databinding.SettingExportFragmentBinding
import com.oentap.ledger.setting.SettingNav
import com.oentap.ledger.transfer.TransferPrefs
import com.oentap.ledger.transfer.TransferUi
import com.oentap.ledger.ui.chooseOne
import com.oentap.ledger.ui.ledgerContent
import com.oentap.ledger.ui.showLedgerMessage
import com.oentap.ledger.ui.showLedgerPicker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Calendar

class ExportFragment : XxFragment<SettingExportFragmentBinding>() {
    private var books by mutableStateOf<List<AccountBookEntity>?>(null)
    private var bookId by mutableLongStateOf(0L)
    private val bookName: String
        get() = books?.firstOrNull { it.id == bookId }?.name ?: getString(R.string.chart_all_book)

    private var range by mutableStateOf(ExportRange.ALL)
    private var startDay by mutableLongStateOf(firstDayOfYear())
    private var endDay by mutableLongStateOf(System.currentTimeMillis())
    private var exporting by mutableStateOf(false)
    private var dismissSettings: (() -> Unit)? = null

    /** Android 9 及以下导出到公共 Documents 目录前请求写权限；拒绝时回落到应用目录。 */
    private var storagePermissionAsked: Boolean = false
    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { doExport() }

    override fun inflateBinding(inflater: LayoutInflater, container: ViewGroup?): SettingExportFragmentBinding =
        SettingExportFragmentBinding.inflate(inflater, container, false)

    override fun initView(savedInstanceState: Bundle?) {
        if (savedInstanceState != null) {
            bookId = savedInstanceState.getLong("bookId")
            range = ExportRange.entries.firstOrNull { it.name == savedInstanceState.getString("range") }
                ?: ExportRange.ALL
            startDay = savedInstanceState.getLong("startDay", startDay)
            endDay = savedInstanceState.getLong("endDay", endDay)
            storagePermissionAsked = savedInstanceState.getBoolean("permissionAsked")
        }
        binding.exportContent.ledgerContent {
            ExportContent(
                bookName = bookName,
                range = range,
                startDay = startDay,
                endDay = endDay,
                enabled = books != null && !exporting,
                onBook = ::pickBook,
                onRange = ::selectRange,
                onStart = ::pickStartDay,
                onEnd = ::pickEndDay,
                onExport = ::doExport,
                onSettings = ::showSettingDialog
            )
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val items = AppDatabase.get(requireContext()).accountBookDao().all()
            if (items.none { it.id == bookId }) bookId = 0L
            books = items
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong("bookId", bookId)
        outState.putString("range", range.name)
        outState.putLong("startDay", startDay)
        outState.putLong("endDay", endDay)
        outState.putBoolean("permissionAsked", storagePermissionAsked)
        super.onSaveInstanceState(outState)
    }

    private fun pickBook() {
        val items = books ?: return
        val labels = listOf(getString(R.string.chart_all_book)) + items.map { it.name }
        val selected = items.indexOfFirst { it.id == bookId } + 1
        requireContext().chooseOne(getString(R.string.setting_export_book), labels, selected) { index ->
            bookId = items.getOrNull(index - 1)?.id ?: 0L
        }
    }

    private fun selectRange(selected: ExportRange) {
        if (exporting) return
        range = selected
        if (selected == ExportRange.MONTH || selected == ExportRange.YEAR) {
            startDay = if (selected == ExportRange.MONTH) firstDayOfMonth() else firstDayOfYear()
            endDay = System.currentTimeMillis()
        }
    }

    private fun pickStartDay() {
        TransferUi.pickDay(requireContext(), getString(R.string.date_picker_date_start), startDay) { picked ->
            startDay = picked
            if (endDay < startDay) endDay = TransferUi.dayEnd(startDay) - 1
        }
    }

    private fun pickEndDay() {
        TransferUi.pickDay(requireContext(), getString(R.string.date_picker_date_end), endDay) { picked ->
            endDay = TransferUi.dayEnd(picked) - 1
            if (endDay < startDay) startDay = picked
        }
    }

    private fun firstDayOfMonth(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.DAY_OF_MONTH, 1)
        return DateUtils.dayStart(cal.timeInMillis)
    }

    private fun firstDayOfYear(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.DAY_OF_YEAR, 1)
        return DateUtils.dayStart(cal.timeInMillis)
    }

    private fun showSettingDialog() {
        val context = requireContext()
        val prefs = TransferPrefs.get(context)
        val imageChoices = resources.getStringArray(R.array.export_image2)
        context.showLedgerPicker { close ->
            DisposableEffect(Unit) {
                dismissSettings = close
                onDispose { dismissSettings = null }
            }
            var allFields by remember { mutableStateOf(ExportConfig.load(context).values().all { it }) }
            var imageMode by remember { mutableIntStateOf(prefs.exportImageMode.coerceIn(imageChoices.indices)) }
            ExportSettings(
                allFields = allFields,
                imageMode = imageMode,
                onFields = { showElementDialog { allFields = it } },
                onFieldsHelp = {
                    context.showLedgerMessage(getText(R.string.setting_export_element),
                        getText(R.string.setting_export_element_tip))
                },
                onImages = {
                    context.chooseOne(getString(R.string.setting_export_image), imageChoices.toList(), imageMode) {
                        prefs.exportImageMode = it
                        imageMode = it
                    }
                },
                close = close
            )
        }
    }

    private fun showElementDialog(onChanged: (Boolean) -> Unit) {
        val context = requireContext()
        val config = ExportConfig.load(context)
        val labels = resources.getStringArray(R.array.export_config)
        val checked = config.values().copyOf(labels.size)
        SettingNav.multiChoice(context, getString(R.string.setting_export_element_dialog), labels, checked) { which, selected ->
            config.set(which, selected)
            ExportConfig.save(context, config)
            onChanged(config.values().all { it })
        }
    }

    // ---------------- 导出 ----------------

    private fun doExport() {
        if (exporting) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && !storagePermissionAsked &&
            ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            storagePermissionAsked = true
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        val activity = activity as? BaseActivity
        val allTime = range == ExportRange.ALL
        if (!allTime && endDay < startDay) {
            TransferUi.toast(context, "结束日期不能早于开始日期")
            return
        }
        val config = ExportConfig.load(requireContext())
        if (!config.isValid()) {
            TransferUi.toast(context, "请至少选择一个导出字段")
            return
        }
        val ids = if (bookId <= 0L) emptyList() else listOf(bookId)
        exporting = true
        activity?.showLoadingDialog(R.string.setting_exporting)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = try {
                Exporter.export(
                    context = requireContext(),
                    bookIds = ids,
                    bookName = bookName,
                    start = if (allTime) 0L else startDay,
                    end = if (allTime) Long.MAX_VALUE else TransferUi.dayEnd(endDay),
                    all = allTime
                )
            } catch (e: NoExportableDetailException) {
                if (isAdded) TransferUi.toast(context, getString(R.string.setting_export_failure_count))
                return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } finally {
                exporting = false
                activity?.dismissLoadingDialog()
            }
            if (!isAdded) return@launch
            if (result == null) {
                TransferUi.toast(context, getString(R.string.setting_export_failure))
            } else {
                showSuccess(result)
            }
        }
    }

    /** 原版 ExportFragment.showExportSuccessDialog：标题 + 保存路径 + 「分享文件 / 取消」。 */
    private fun showSuccess(result: ExportResult) {
        requireContext().showLedgerMessage(requireContext().getText(R.string.setting_export_success_title),
            getString(R.string.setting_export_success, result.file.displayPath),
            requireContext().getText(R.string.setting_export_success_btn)) {
            Exporter.share(requireContext(), result)
        }
    }

    override fun onDestroyView() {
        dismissSettings?.invoke()
        super.onDestroyView()
    }
}
