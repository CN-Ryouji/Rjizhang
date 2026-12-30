package com.oentap.ledger.manage

import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.oentap.ledger.R
import com.oentap.ledger.databinding.DetailTypeManageActivityBinding
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.LedgerNotice
import com.oentap.ledger.ui.PickerSearch
import com.oentap.ledger.ui.chooseOne
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 列表复用设置页的导航与搜索框，保留 RecyclerView 的长按排序及分组选择。 */
abstract class ManageActivity : GlassPage() {
    protected val binding by lazy { DetailTypeManageActivityBinding.inflate(layoutInflater) }
    protected var pageTitle by mutableStateOf("")
    protected var transferTip by mutableStateOf<String?>(null)
    protected var batchMode by mutableStateOf(false)
    protected open val pageActions: List<Pair<String, () -> Unit>> get() = emptyList()
    protected open val searchable: Boolean get() = true
    protected var searching by mutableStateOf(false)
    protected var query by mutableStateOf("")
    protected val keyword: String get() = query.trim()

    protected open fun applyFilter() = Unit
    protected open fun exitMode() = Unit

    protected fun toggleSearch() {
        searching = !searching
        if (!searching) {
            query = ""
            applyFilter()
        }
    }

    @Composable
    override fun Content() {
        ManageList(binding.root)
    }

    @Composable
    protected fun ManageList(
        view: View,
        searchTitle: String = pageTitle.removeSuffix("管理"),
        actions: @Composable () -> Unit = {}
    ) {
        ManageContent(searchTitle, actions) {
            AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().weight(1f))
        }
    }

    @Composable
    protected fun ManageContent(
        searchTitle: String,
        actions: @Composable () -> Unit = {},
        content: @Composable ColumnScope.() -> Unit
    ) {
        val choosing = batchMode || transferTip != null
        BackHandler(enabled = choosing || searching) {
            if (choosing) exitMode() else toggleSearch()
        }
        ListPage(pageTitle, actions = {
            if (searchable) {
                ManageButton(R.drawable.ot_search, if (searching) "关闭搜索" else "搜索", ::toggleSearch)
            }
            actions()
            val options = pageActions
            if (options.isNotEmpty()) {
                ManageButton(R.drawable.ot_more, "更多操作") {
                    chooseOne("更多操作", options.map { it.first }, -1) { options[it].second() }
                }
            }
        }) {
            if (searching) {
                val focus = remember { FocusRequester() }
                PickerSearch(searchTitle, query, Modifier.focusRequester(focus)) {
                    query = it
                    applyFilter()
                }
                LaunchedEffect(focus) { focus.requestFocus() }
            }
            transferTip?.let { LedgerNotice(it, Modifier.padding(bottom = 10.dp)) }
            content()
        }
    }

    @Composable
    protected fun ManageButton(icon: Int, label: String, onClick: () -> Unit) {
        GlassIconButton(onClick = onClick) {
            Icon(painterResource(icon), label, Modifier.size(23.dp), tint = MiuixTheme.colorScheme.onSurface)
        }
    }
}
