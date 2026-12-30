package com.oentap.ledger.bx

import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentStatePagerAdapter
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.lifecycleScope
import androidx.viewpager.widget.ViewPager
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.GlassViewActivity
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.databinding.BxActivityBinding
import com.oentap.ledger.extra.DetailFilter
import com.oentap.ledger.extra.SearchFilterActivity
import com.oentap.ledger.ui.LedgerSegments
import com.oentap.ledger.ui.ledgerContent
import com.oentap.ledger.widget.BookSelectSheet
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 报销和应收应付共用的账本切换、筛选和分页。切换账本只影响本页。 */
abstract class BxTabsActivity(
    private val titleRes: Int,
    private val filterSource: Int,
    private val detailTypeMode: Int
) : GlassViewActivity() {
    protected class Tab(
        val title: Int,
        val icon: Int,
        val add: (Long) -> Unit,
        val create: (Long) -> Fragment
    )

    protected val relink by lazy { BxRelinkParams.from(intent) }
    protected open val initialTab: Int get() = 0
    protected abstract fun buildTabs(): List<Tab>

    private lateinit var binding: BxActivityBinding
    private val tabs by lazy { buildTabs() }
    private var selectedTab by mutableIntStateOf(0)
    private var bookId = 0L
    private var bookName by mutableStateOf("")
    private var filtered by mutableStateOf(false)
    val filterLive = MutableLiveData<DetailFilter?>()

    private val filterLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            filterLive.value = DetailFilter.fromJson(result.data?.getStringExtra(SearchFilterActivity.RESULT_FILTER))
        }
    }

    override fun initContentView() {
        binding = BxActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(tabs.singleOrNull()?.title ?: titleRes)
        selectedTab = (savedInstanceState?.getInt(STATE_TAB, initialTab) ?: initialTab).coerceIn(tabs.indices)
        filterLive.observe(this) { filtered = it?.isEmpty == false }
        if (savedInstanceState != null) {
            filterLive.value = DetailFilter.fromJson(savedInstanceState.getString(STATE_FILTER))
        }
        binding.viewpager.addOnPageChangeListener(object : ViewPager.SimpleOnPageChangeListener() {
            override fun onPageSelected(position: Int) { selectedTab = position }
        })

        lifecycleScope.launch {
            val repository = BxRepository(this@BxTabsActivity)
            val id = savedInstanceState?.getLong(STATE_BOOK)?.takeIf { it > 0L }
                ?: relink?.bookId?.takeIf { it > 0L }
                ?: repository.resolveBookId()
            showBook(id, repository.bookName(id))
            topActions = {
                PageAction(R.drawable.ot_add, getString(R.string.action_add)) { tabs[selectedTab].add(bookId) }
                PageAction(if (filtered) R.drawable.ot_filter_active else R.drawable.ot_filter,
                    getString(R.string.action_filter), ::openFilter)
            }
            setupControls()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_TAB, selectedTab)
        outState.putLong(STATE_BOOK, bookId)
        outState.putString(STATE_FILTER, DetailFilter.toJson(filterLive.value))
        super.onSaveInstanceState(outState)
    }

    private fun openFilter() {
        val filter = (filterLive.value ?: DetailFilter()).copy(bookIds = longArrayOf(bookId))
        filterLauncher.launch(SearchFilterActivity.create(this, filter, filterSource, detailTypeMode))
    }

    private fun setupControls() {
        val showBook = !Settings.get(this).hideBookBar
        if (!showBook && tabs.size == 1) return
        val labels = tabs.map { getString(it.title) }
        val icons = tabs.map { it.icon }
        binding.tabs.ledgerContent {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showBook) BookSelector()
                if (tabs.size > 1) {
                    LedgerSegments(labels, selectedTab, icons = icons) {
                        binding.viewpager.setCurrentItem(it, true)
                    }
                }
            }
        }
    }

    @Composable
    private fun BookSelector() {
        val colors = MiuixTheme.colorScheme
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainer)
            .clickable(onClickLabel = "选择账本", onClick = ::showBookPicker)
            .heightIn(min = 48.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(painterResource(R.drawable.ot_book), null, Modifier.size(20.dp), tint = colors.primary)
            Text(bookName.ifBlank { "选择账本" }, Modifier.weight(1f), fontSize = 16.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = colors.onSurface)
            Icon(painterResource(R.drawable.ot_down), null, Modifier.size(18.dp), tint = colors.onSurfaceVariantSummary)
        }
    }

    private fun showBookPicker() {
        lifecycleScope.launch {
            val books = AppDatabase.get(this@BxTabsActivity).accountBookDao().all()
            if (books.isEmpty()) return@launch
            BookSelectSheet.show(this@BxTabsActivity, books, bookId) { book ->
                if (book != null && book.id != bookId) showBook(book.id, book.name)
            }
        }
    }

    private fun showBook(id: Long, name: String) {
        bookId = id
        bookName = name
        // 更换 adapter 会先回到第一页，保留用户当前正在查看的方向。
        val position = selectedTab
        binding.viewpager.offscreenPageLimit = tabs.size
        binding.viewpager.adapter = object : FragmentStatePagerAdapter(
            supportFragmentManager, FragmentStatePagerAdapter.BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT
        ) {
            override fun getCount(): Int = tabs.size
            override fun getItem(position: Int): Fragment = tabs[position].create(id)
            override fun getPageTitle(position: Int): CharSequence = getString(tabs[position].title)
        }
        binding.viewpager.setCurrentItem(position, false)
        selectedTab = binding.viewpager.currentItem
    }

    private companion object {
        const val STATE_TAB = "bx.tab"
        const val STATE_BOOK = "bx.book"
        const val STATE_FILTER = "bx.filter"
    }
}
