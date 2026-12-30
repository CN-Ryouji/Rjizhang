package com.oentap.ledger.core.base

import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.oentap.ledger.R
import com.oentap.ledger.ui.GlassPageLayout
import com.oentap.ledger.ui.ledgerContent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** XML 列表和表单共用 GlassPage 的标题栏、返回手势及安全区。 */
abstract class GlassViewActivity : BaseActivity() {
    protected var pageTitle by mutableStateOf("")
    protected var pageSubtitle by mutableStateOf<String?>(null)
    protected open val expandableTitle = true
    protected var pageTopBarVisible by mutableStateOf(true)
    protected var topActions by mutableStateOf<@Composable RowScope.() -> Unit>({})
    protected var helpAction by mutableStateOf<(() -> Unit)?>(null)
    protected open val scrollContent = false
    internal var bottomActions by mutableStateOf<@Composable () -> Unit>({})

    override fun setActionBarTitle(title: CharSequence?) {
        pageTitle = title?.toString().orEmpty()
    }

    override fun setActionBarSubtitle(subtitle: CharSequence?) {
        pageSubtitle = subtitle?.toString()?.takeIf { it.isNotBlank() }
    }

    // FragmentManager 在首帧 Compose 挂载 AndroidView 前就可能恢复 ViewPager 的子页面。
    private var xmlContent: View? = null

    override fun <T : View> findViewById(id: Int): T? =
        super.findViewById<T>(id) ?: xmlContent?.findViewById<T>(id)

    @Composable
    protected fun PageAction(icon: Int, label: String, onClick: () -> Unit) {
        GlassIconButton(onClick = onClick) {
            Icon(painterResource(icon), label, Modifier.size(24.dp), tint = MiuixTheme.colorScheme.onSurface)
        }
    }

    override fun setContentView(layoutResID: Int) = setContentView(layoutInflater.inflate(layoutResID, null))

    override fun setContentView(view: View?) {
        if (view == null) return
        xmlContent = view
        enableEdgeToEdge()
        val host = ComposeView(this)
        host.id = R.id.base_content_layout
        host.ledgerContent {
            GlassPageLayout(pageTitle, actions = {
                topActions()
                helpAction?.let { PageAction(R.drawable.ot_help, "帮助", it) }
            }, bottomBar = bottomActions, subtitle = pageSubtitle, expandable = expandableTitle, topBarVisible = pageTopBarVisible) { padding, behavior, _ ->
                val frame = Modifier.fillMaxSize().imePadding().nestedScroll(behavior.nestedScrollConnection)
                // 列表和分页器保留自己的滚动范围，普通表单随大标题一起滚动。
                val content = if (scrollContent) frame.verticalScroll(rememberScrollState()).padding(top = 10.dp) else frame
                AndroidView(factory = { view }, modifier = content.padding(padding))
            }
        }
        super.setContentView(host)
    }
}

abstract class XxSettingActivity : GlassViewActivity() {
    override val scrollContent = true
}
