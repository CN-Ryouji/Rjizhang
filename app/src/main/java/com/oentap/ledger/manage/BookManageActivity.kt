package com.oentap.ledger.manage

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.room.withTransaction
import com.oentap.ledger.R
import com.oentap.ledger.appwidget.AppWidgetRefresher
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.util.ListSpacing
import com.oentap.ledger.core.util.UiUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AccountBookEntity
import com.oentap.ledger.databinding.BookListActivityBinding
import com.oentap.ledger.databinding.BookListItemBinding
import com.oentap.ledger.extra.BookTemplateActivity
import com.oentap.ledger.extra.ExtraBookCover
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text

/** 选择账本、管理账本和查看隐藏账本共用列表，管理模式下点击卡片直接编辑。 */
class BookManageActivity : ManageActivity() {
    private val bookList by lazy { BookListActivityBinding.inflate(layoutInflater) }
    private val adapter = BookAdapter()
    private val db by lazy { AppDatabase.get(this) }
    private val settings by lazy { Settings.get(this) }
    private val hideMode by lazy { intent.getBooleanExtra(EXTRA_HIDE, false) }
    private val editMode by lazy { intent.getBooleanExtra(EXTRA_EDIT, false) }
    private var switching by mutableStateOf(false)
    private val allBooks = mutableListOf<AccountBookEntity>()
    private val books = mutableListOf<AccountBookEntity>()
    private var counts = emptyMap<Long, Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (settings.hideBookBar) {
            toast(this, getString(R.string.home_book_no_open_tip))
            finish()
            return
        }
        pageTitle = getString(when {
            hideMode -> R.string.book_hide_title
            editMode -> R.string.book_edit
            else -> R.string.book_title
        })
        val list = bookList.rvList
        list.layoutManager = LinearLayoutManager(this)
        list.addItemDecoration(ListSpacing(UiUtils.dp(this, 12f)))
        list.adapter = adapter
        ManageDrag.attach(list, canDrag = { keyword.isBlank() && it in books.indices }) { from, to ->
            books.add(to, books.removeAt(from))
            allBooks.add(to, allBooks.removeAt(from))
            persistOrder()
        }
    }

    @Composable
    override fun Content() {
        ManageList(bookList.root, getString(if (hideMode) R.string.book_hide_title else R.string.book)) {
            if (!hideMode) {
                ManageButton(R.drawable.ot_add, getString(R.string.book_add)) {
                    startActivity(BookTemplateActivity.createIntent(this, keyword))
                }
            }
        }
        if (switching) {
            Dialog(onDismissRequest = {}) {
                Card { Text(getString(R.string.doing), Modifier.padding(24.dp)) }
            }
        }
    }

    override val pageActions: List<Pair<String, () -> Unit>>
        get() = if (hideMode) emptyList() else listOf(
            getString(R.string.book_show_hide) to {
                startActivity(create(this, hideMode = true, editMode = editMode))
            }
        )

    private fun persistOrder() {
        val ids = books.map { it.id }
        lifecycleScope.launch {
            db.withTransaction {
                val dao = db.accountBookDao()
                val byId = dao.all().associateBy { it.id }
                ids.forEachIndexed { index, id ->
                    val book = byId[id] ?: return@forEachIndexed
                    if (book.order != index.toLong()) dao.update(book.copy(order = index.toLong()))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isFinishing) lifecycleScope.launch { reload() }
    }

    private suspend fun reload() {
        val items = db.accountBookDao().all().filter { it.isHide == hideMode }
        counts = items.associate { it.id to db.detailDao().count(it.id) }
        allBooks.clear()
        allBooks.addAll(items)
        applyFilter()
    }

    override fun applyFilter() {
        books.clear()
        allBooks.filterTo(books) { it.name.contains(keyword, ignoreCase = true) }
        bookList.emptyView.setText(when {
            keyword.isNotEmpty() -> R.string.book_search_empty
            hideMode -> R.string.book_hide_empty
            else -> R.string.book_empty
        })
        bookList.rvList.setEmptyView(bookList.emptyView)
        adapter.notifyDataSetChanged()
    }

    private fun switchBook(book: AccountBookEntity) {
        if (switching) return
        val previousCurrency = allBooks.firstOrNull { it.id == settings.currentBookId }?.currency
        lifecycleScope.launch {
            if (previousCurrency != book.currency) {
                switching = true
                try {
                    val oldCurrency = previousCurrency ?: db.accountBookDao().find(settings.currentBookId)?.currency ?: 0
                    if (BaseCurrencyRecalc.needed(oldCurrency, book.currency)) {
                        BaseCurrencyRecalc.recalc(db, book.id, book.currency)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(this@BookManageActivity, "账本切换失败，请重试")
                    return@launch
                } finally {
                    switching = false
                }
            }
            settings.currentBookId = book.id
            runCatching { AppWidgetRefresher.refresh(this@BookManageActivity) }
            setResult(RESULT_OK, Intent().putExtra(RESULT_BOOK_ID, book.id))
            finish()
        }
    }

    private class BookHolder(val binding: BookListItemBinding) : RecyclerView.ViewHolder(binding.root)

    private inner class BookAdapter : RecyclerView.Adapter<BookHolder>() {

        override fun getItemCount(): Int = books.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BookHolder =
            BookHolder(BookListItemBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: BookHolder, position: Int) {
            val book = books.getOrNull(position) ?: return
            val view = holder.binding
            view.tvName.text = book.name
            view.tvSubName.text = getString(R.string.book_item_sub, counts[book.id] ?: 0L)
            val selected = settings.currentBookId == book.id
            val image = view.imgBg
            val art = ExtraBookCover.artwork(book.icon)
            // Each glass cover has its subject on the right of the panoramic image.
            image.updateLayoutParams {
                width = if (art == null) ViewGroup.LayoutParams.MATCH_PARENT else UiUtils.dp(image.context, 160f)
            }
            if (art != null) {
                com.bumptech.glide.Glide.with(image).load(art).centerCrop().into(image)
            } else {
                ExtraBookCover.load(image.context, book.icon, image)
            }
            view.tvUse.visibility = if (selected) View.VISIBLE else View.GONE
            view.root.strokeWidth = if (selected) UiUtils.dp(this@BookManageActivity, 2f) else 0
            view.root.alpha = if (book.isHide) 0.6f else 1f
            view.btnEdit.visibility = if (editMode) View.GONE else View.VISIBLE
            view.btnEdit.setOnClickListener {
                startActivity(BookEditActivity.getIntentForEdit(this@BookManageActivity, book))
            }
            // 原版 book/k.java：编辑态点卡片进编辑页，否则切换账本。
            view.root.setOnClickListener {
                if (editMode) {
                    startActivity(BookEditActivity.getIntentForEdit(this@BookManageActivity, book))
                } else {
                    switchBook(book)
                }
            }
        }
    }

    companion object {
        internal const val RESULT_BOOK_ID = "book_id"
        private const val EXTRA_HIDE = "hide"
        private const val EXTRA_EDIT = "edit"

        fun create(context: Context, hideMode: Boolean = false, editMode: Boolean = false): Intent =
            Intent(context, BookManageActivity::class.java)
                .putExtra(EXTRA_HIDE, hideMode)
                .putExtra(EXTRA_EDIT, editMode)
    }
}
