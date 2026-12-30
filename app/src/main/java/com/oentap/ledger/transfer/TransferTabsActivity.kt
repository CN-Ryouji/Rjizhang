package com.oentap.ledger.transfer

import android.os.Bundle
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentPagerAdapter
import androidx.viewpager.widget.ViewPager
import com.oentap.ledger.R
import com.oentap.ledger.core.base.GlassViewActivity
import com.oentap.ledger.databinding.SettingBackupActivityBinding
import com.oentap.ledger.extra.HelpActivity
import com.oentap.ledger.ui.LedgerSegments
import com.oentap.ledger.ui.ledgerContent

/** 分段栏跟随 ViewPager，手动切换和外部文件跳转共用同一个选中状态。 */
abstract class TransferTabsActivity : GlassViewActivity() {

    protected lateinit var binding: SettingBackupActivityBinding
    private var selectedTab by mutableIntStateOf(0)

    /** 每个 Tab：Fragment 工厂 + 标题。 */
    protected abstract fun buildTabs(): List<TabItem>

    /** 默认选中第几个 Tab（原版 getIntExtra("init", 0)）。 */
    protected open val initialTabIndex: Int get() = 0

    /** 标题栏文案。 */
    protected abstract val pageTitleRes: Int

    data class TabItem(val factory: () -> Fragment, val title: String)

    override fun initContentView() {
        binding = SettingBackupActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(pageTitleRes)
        helpAction = { HelpActivity.start(this, HELP_URL) }
        val items = buildTabs()
        val labels = items.map { it.title }
        binding.viewpager.adapter = TabPagerAdapter(items)
        binding.viewpager.offscreenPageLimit = items.size
        val initial = savedInstanceState?.getInt(STATE_TAB, initialTabIndex) ?: initialTabIndex
        binding.viewpager.setCurrentItem(initial.coerceIn(items.indices), false)
        selectedTab = binding.viewpager.currentItem
        binding.viewpager.addOnPageChangeListener(object : ViewPager.SimpleOnPageChangeListener() {
            override fun onPageSelected(position: Int) { selectedTab = position }
        })
        binding.tabs.ledgerContent {
            LedgerSegments(
                tabs = labels,
                selectedMode = selectedTab,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                icons = listOf(R.drawable.ot_income, R.drawable.ot_expense),
                onSelect = { binding.viewpager.setCurrentItem(it, true) }
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_TAB, binding.viewpager.currentItem)
        super.onSaveInstanceState(outState)
    }

    private inner class TabPagerAdapter(private val items: List<TabItem>) :
        FragmentPagerAdapter(supportFragmentManager, BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT) {

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): Fragment = items[position].factory()

        override fun getPageTitle(position: Int): CharSequence = items[position].title
    }

    companion object {
        private const val STATE_TAB = "transfer.tab"

        /** 原版：file:///android_asset/support/common/import.html */
        const val HELP_URL = "file:///android_asset/support/common/import.html"
    }
}
