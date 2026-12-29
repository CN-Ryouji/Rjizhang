package com.oentap.ledger.ui

import android.content.Context
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import com.oentap.ledger.core.util.FontScaleHelper
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

abstract class GlassPage : AppCompatActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(FontScaleHelper.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { LedgerTheme { Content() } }
    }

    @Composable
    protected abstract fun Content()

    @Composable
    protected fun Page(
        title: String,
        actions: @Composable RowScope.() -> Unit = {},
        bottomBar: @Composable () -> Unit = {},
        content: LazyListScope.(Backdrop?) -> Unit
    ) {
        val behavior = MiuixScrollBehavior()
        val onOffsetChanged: (Float) -> Unit = remember(behavior) {
            { behavior.state.overscrollOffset = it }
        }
        val backdrop = if (isRuntimeShaderSupported()) {
            rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
        } else null
        Scaffold(bottomBar = bottomBar, topBar = {
            GlassTopAppBar(
                title = title,
                backdrop = backdrop,
                progressiveBlur = backdrop != null,
                scrollBehavior = behavior,
                actions = actions,
                navigationIcon = {
                    GlassIconButton(onClick = { onBackPressedDispatcher.onBackPressed() }) {
                        Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward),
                            contentDescription = "返回", modifier = Modifier.size(28.dp),
                            tint = MiuixTheme.colorScheme.onSurface)
                    }
                }
            )
        }) { padding ->
            Box(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().imePadding()
                        .overScrollVertical(onOffsetChanged = onOffsetChanged)
                        .nestedScroll(behavior.nestedScrollConnection),
                    contentPadding = padding, overscrollEffect = null
                ) { content(backdrop) }
            }
        }
    }
}
