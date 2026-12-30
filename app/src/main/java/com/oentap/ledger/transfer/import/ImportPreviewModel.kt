package com.oentap.ledger.transfer.import

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.oentap.ledger.data.AppDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ImportCategory(val id: Long, val name: String, val itemId: Long, val itemName: String) {
    val label get() = if (name == itemName) name else "$name / $itemName"
}

/** 原始行号会在多张工作表之间重复，用文件中的顺序区分每一笔，编辑分类后也保留勾选。 */
internal class ImportPreviewModel(app: Application) : AndroidViewModel(app) {
    val data = ImportSession.get()
    private val db = AppDatabase.get(app)
    private val engine = ImportEngine(db)
    private val selected = mutableStateSetOf<Int>()
    val count get() = selected.size
    var rows by mutableStateOf<List<ParsedRow>>(emptyList())
        private set
    var loading by mutableStateOf(true)
        private set
    var saving by mutableStateOf(false)
        private set
    var savingRule by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var result by mutableStateOf<ImportResult?>(null)
        private set
    private var accounts = emptyMap<BillAccount, String>()
    private var categories = emptyMap<Int, List<ImportCategory>>()

    init {
        load()
    }

    fun load() {
        val batch = data ?: return
        loading = true
        error = null
        viewModelScope.launch {
            try {
                val names = db.accountDao().all().associate { it.id to it.name }
                accounts = batch.result.accounts.associateWith { key ->
                    val id = batch.options.accountMap[key] ?: if (batch.result.autoCreateAccounts) null
                        else db.autoDao().accountMap(key.name)?.accountId
                    names[id] ?: key.name
                }
                val children = db.subCategoryDao().all().groupBy { it.categoryId }
                categories = db.categoryDao().all().groupBy { it.detailType }.mapValues { (_, parents) ->
                    parents.flatMap { parent ->
                        children[parent.id]?.map { ImportCategory(parent.id, parent.name, it.id, it.name) }
                            ?: listOf(ImportCategory(parent.id, parent.name, 0L, parent.name))
                    }
                }
                rows = withContext(Dispatchers.IO) { engine.preview(batch) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "读取预览失败，请重试。"
            } finally {
                loading = false
            }
        }
    }

    fun accountLabel(row: ParsedRow): String {
        val first = accounts[row.account] ?: row.accountName
        val second = row.secondAccount ?: return first
        return first + " → " + (accounts[second] ?: second.name)
    }

    fun isSelected(index: Int) = index in selected

    fun toggle(index: Int) {
        if (saving) return
        if (!selected.remove(index)) selected.add(index)
    }

    fun selectAll() {
        if (saving) return
        if (count == rows.size) selected.clear() else selected.addAll(rows.indices)
    }

    fun choices(row: ParsedRow) = categories[row.detailType].orEmpty()

    fun matchingRows(index: Int): List<Int> {
        val row = rows[index]
        if (row.ruleText.isEmpty()) return listOf(index)
        return rows.indices.filter { rows[it].detailType == row.detailType && rows[it].ruleText == row.ruleText }
    }

    fun applyCategory(indices: List<Int>, category: ImportCategory, remember: Boolean) {
        val batch = data ?: return
        if (saving || savingRule || indices.isEmpty()) return
        val source = rows[indices.first()]
        val updated = rows.toMutableList()
        indices.forEach { index ->
            updated[index] = rows[index].copy(categoryName = category.name, itemName = category.itemName,
                selectedItemId = category.itemId)
        }
        rows = updated
        error = null
        if (!remember) return
        savingRule = true
        viewModelScope.launch {
            try {
                engine.rememberTypeRule(batch.options.bookId, source.detailType, source.ruleText, category.id, category.itemId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "本批分类已更新，保存下次导入规则失败。"
            } finally {
                savingRule = false
            }
        }
    }

    fun importSelected() {
        val batch = data ?: return
        if (saving || savingRule || count == 0 || result != null) return
        saving = true
        error = null
        val picked = rows.filterIndexed { index, _ -> index in selected }
        viewModelScope.launch {
            try {
                result = withContext(Dispatchers.IO) {
                    engine.run(getApplication(), batch.result.copy(rows = picked), batch.options)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "导入失败，请检查文件后重试。"
            } finally {
                saving = false
            }
        }
    }

    override fun onCleared() {
        if (ImportSession.get() === data) ImportSession.clear()
    }
}
