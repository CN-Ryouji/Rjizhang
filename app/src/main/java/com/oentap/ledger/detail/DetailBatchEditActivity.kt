package com.oentap.ledger.detail

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.oentap.ledger.R
import com.oentap.ledger.bx.BxUi
import com.oentap.ledger.core.Settings
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.data.repo.LedgerRepository
import com.oentap.ledger.detail.extra.ExtraUi
import com.oentap.ledger.extra.ExtraCurrencyTable
import com.oentap.ledger.scheme.SchemePickers
import com.oentap.ledger.scheme.TypePick
import com.oentap.ledger.ui.Choice
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.chooseMany
import com.oentap.ledger.ui.chooseOne
import com.oentap.ledger.ui.inputLedgerText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Calendar

/** 编辑值同时驱动选中样式、重置和保存。空字段表示对应的明细属性保持不变。 */
class DetailBatchEditActivity : GlassPage() {
    private val db by lazy { AppDatabase.get(this) }
    private val ids by lazy { intent.getLongArrayExtra(EXTRA_IDS) ?: longArrayOf() }
    private val detailType by lazy { intent.getIntExtra(EXTRA_TYPE, DetailEntity.TYPE_SPEEDING) }
    private val noChange get() = getString(R.string.batch_no_change)
    private val emptyDraft = Draft()
    private var draft by mutableStateOf(emptyDraft)
    private var saving by mutableStateOf(false)

    private data class Draft(
        val newDate: Long? = null,
        val newClock: Long? = null,
        val category: TypePick? = null,
        val account: Choice? = null,
        val account2: Choice? = null,
        val currency: Choice? = null,
        val shop: Choice? = null,
        val tags: ListEdit? = null,
        val members: ListEdit? = null,
        val remark: RemarkEdit? = null,
        val includeMode: Int = 0,
        val budgetMode: Int = 0,
        val bxMode: Int = 0,
        val refundMode: Int = 0
    )

    private enum class Mode { ADD, SET, REPLACE }
    private data class RemarkEdit(val mode: Mode, val value: String, val from: String = "")

    private data class ListEdit(
        val mode: Mode,
        val values: List<Choice> = emptyList(),
        val from: List<Choice> = emptyList()
    ) {
        val missingSource get() = mode == Mode.REPLACE && from.isEmpty()

        fun applyTo(existing: List<Long>?): List<Long>? {
            val old = existing.orEmpty()
            val picked = values.map { it.id }
            return when (mode) {
                Mode.SET -> picked
                Mode.ADD -> (old + picked).distinct()
                Mode.REPLACE -> {
                    val source = from.map { it.id }.toSet()
                    if (old.none { it in source }) null
                    else (old.filterNot { it in source } + picked).distinct()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ids.isEmpty()) finish()
    }

    private fun typeLabel(): String = getString(when (detailType) {
        DetailEntity.TYPE_INCOME -> R.string.income
        DetailEntity.TYPE_TRANSFER -> R.string.transfer
        DetailEntity.TYPE_BORROW -> R.string.borrow
        else -> R.string.speeding
    })

    @Composable
    override fun Content() {
        val settings = Settings.get(this)
        val expense = detailType == DetailEntity.TYPE_SPEEDING
        val incomeOrExpense = expense || detailType == DetailEntity.TYPE_INCOME
        val showContacts = incomeOrExpense || detailType == DetailEntity.TYPE_SYSTEM
        val borrow = detailType == DetailEntity.TYPE_BORROW
        val group = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)
        BackHandler(enabled = saving) { }
        Page(getString(R.string.batch_edit), bottomBar = { Actions() }) {
            item {
                val suffix = if (borrow) getString(R.string.batch_info_borrow) else ""
                Text(getString(R.string.batch_info, ids.size, typeLabel()) + suffix,
                    Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    fontSize = 15.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                Card(group) {
                    Field(R.string.auto_widget_time, draft.newDate?.let(ExtraUi::dateText)) {
                        BxUi.pickDate(this@DetailBatchEditActivity, draft.newDate ?: System.currentTimeMillis()) {
                            draft = draft.copy(newDate = it)
                        }
                    }
                    Field(R.string.batch_time, draft.newClock?.let(DetailFormat::clockText)) {
                        BxUi.pickTime(this@DetailBatchEditActivity, draft.newClock ?: System.currentTimeMillis()) {
                            draft = draft.copy(newClock = it)
                        }
                    }
                    if (!borrow) {
                        Field(R.string.auto_widget_type, draft.category?.title, ::pickCategory)
                        val transfer = detailType == DetailEntity.TYPE_TRANSFER
                        Field(if (transfer) R.string.batch_account else R.string.auto_widget_account, draft.account?.name) {
                            pickAccount(incoming = false)
                        }
                        if (transfer) Field(R.string.batch_account2, draft.account2?.name) { pickAccount(incoming = true) }
                    }
                    if (!settings.hideCurrency) Field(R.string.detail_filter_currency, draft.currency?.name, ::pickCurrency)
                }
            }
            item {
                SmallTitle("记账信息")
                Card(group) {
                    if (!settings.hideTag) {
                        ListField(R.string.detail_tag, R.array.batch_tag, draft.tags) { draft = draft.copy(tags = it) }
                    }
                    if (showContacts && !settings.hideMember) {
                        ListField(R.string.auto_widget_member, R.array.batch_member, draft.members) { draft = draft.copy(members = it) }
                    }
                    if (showContacts && !settings.hideShop) Field(R.string.detail_shop_title, draft.shop?.name, ::pickShop)
                    RemarkField()
                }
            }
            if (incomeOrExpense) item {
                SmallTitle(getString(R.string.detail_include_setting2))
                Card(group) {
                    if (settings.showBudget) {
                        ModeField(R.string.budget_include, R.array.batch_budget_items, draft.budgetMode) {
                            draft = draft.copy(budgetMode = it)
                        }
                    }
                    ModeField(R.string.detail_include_setting, R.array.batch_include_items, draft.includeMode) {
                        draft = draft.copy(includeMode = it)
                    }
                    if (expense) {
                        ModeField(R.string.bx, R.array.batch_bx_items, draft.bxMode) { draft = draft.copy(bxMode = it) }
                        ModeField(R.string.detail_refund, R.array.batch_refund_items, draft.refundMode) {
                            draft = draft.copy(refundMode = it)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Actions() {
        val changed = draft != emptyDraft && !saving
        val ready = changed && draft.tags?.missingSource != true && draft.members?.missingSource != true
        Row(Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surface).navigationBarsPadding().imePadding()
            .padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(getString(R.string.batch_rollback), onClick = { draft = emptyDraft },
                modifier = Modifier.weight(1f), enabled = changed)
            TextButton(if (saving) "正在修改…" else "修改 " + ids.size + " 笔", onClick = ::save,
                modifier = Modifier.weight(2f), enabled = ready, colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }

    @Composable
    private fun Field(title: Int, value: String?, onClick: () -> Unit) {
        val colors = MiuixTheme.colorScheme
        val changed = value != null
        ArrowPreference(title = getString(title), enabled = !saving, onClick = onClick, endActions = {
            val highlight = if (changed) Modifier.background(colors.primary.copy(alpha = .11f), RoundedCornerShape(10.dp))
                .padding(horizontal = 9.dp, vertical = 4.dp) else Modifier
            Text(value ?: noChange, Modifier.widthIn(max = 164.dp).padding(end = 6.dp).then(highlight)
                .semantics { selected = changed }, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontWeight = if (changed) FontWeight.SemiBold else FontWeight.Normal,
                color = if (changed) colors.primary else colors.onSurfaceVariantSummary)
        })
    }

    @Composable
    private fun ModeField(title: Int, choices: Int, current: Int, update: (Int) -> Unit) {
        val items = resources.getStringArray(choices).toList()
        Field(title, items[current].takeIf { current != 0 }) { chooseOne(getString(title), items, current, update) }
    }

    private fun pickCategory() {
        lifecycleScope.launch {
            val items = SchemePickers.types(this@DetailBatchEditActivity, detailType)
            val selected = items.indexOfFirst { it == draft.category } + 1
            chooseOne("选择分类", listOf(noChange) + items.map { it.title }, selected) { index ->
                draft = draft.copy(category = items.getOrNull(index - 1))
            }
        }
    }

    private fun pickChoice(title: String, choices: List<Choice>, current: Choice?, update: (Choice?) -> Unit) {
        val selected = choices.indexOfFirst { it.id == current?.id } + 1
        chooseOne(title, listOf(noChange) + choices.map { it.name }, selected) { index ->
            update(choices.getOrNull(index - 1))
        }
    }

    private fun pickAccount(incoming: Boolean) {
        lifecycleScope.launch {
            val items = SchemePickers.accounts(this@DetailBatchEditActivity, detailType).map { Choice(it.id, it.name) }
            if (incoming) {
                pickChoice("选择转入账户", items, draft.account2) { draft = draft.copy(account2 = it) }
            } else {
                pickChoice("选择账户", items, draft.account) { draft = draft.copy(account = it) }
            }
        }
    }

    private fun pickCurrency() {
        lifecycleScope.launch {
            val items = SchemePickers.currencies(this@DetailBatchEditActivity).map { Choice(it.id, it.name) }
            pickChoice("选择币种", items, draft.currency) { draft = draft.copy(currency = it) }
        }
    }

    private fun pickShop() {
        lifecycleScope.launch {
            val none = Choice(0L, getString(R.string.detail_shop_none))
            val shops = SchemePickers.shops(this@DetailBatchEditActivity).map { Choice(it.id, it.name) }
            pickChoice("选择商家", listOf(none) + shops, draft.shop) { draft = draft.copy(shop = it) }
        }
    }

    @Composable
    private fun ListField(title: Int, modes: Int, edit: ListEdit?, update: (ListEdit?) -> Unit) {
        val tags = title == R.string.detail_tag
        fun names(values: List<Choice>) = if (tags) values.joinToString(" ") { "#" + it.name }
            else values.joinToString("，") { it.name }
        val value = when (edit?.mode) {
            null -> null
            Mode.REPLACE -> getString(R.string.batch_replace)
            Mode.ADD -> "新增：" + names(edit.values)
            Mode.SET -> names(edit.values)
        }
        Field(title, value) {
            val options = listOf(noChange) + resources.getStringArray(modes).toList()
            // batch_tag 和 batch_member 都按新增、修改、替换的顺序排列。
            val selected = edit?.let { it.mode.ordinal + 1 } ?: 0
            chooseOne(getString(title), options, selected) { index ->
                when (val mode = Mode.entries.getOrNull(index - 1)) {
                    null -> update(null)
                    Mode.REPLACE -> update(edit?.takeIf { it.mode == mode } ?: ListEdit(mode))
                    else -> {
                        val initial = edit?.takeUnless { it.mode == Mode.REPLACE }?.values.orEmpty()
                        pickList(tags, getString(title), initial) { picked ->
                            update(if (picked.isEmpty()) null else ListEdit(mode, picked))
                        }
                    }
                }
            }
        }
        if (edit?.mode == Mode.REPLACE) {
            val from = getString(R.string.batch_replace_1)
            val to = getString(R.string.batch_replace_2)
            Field(R.string.batch_replace_1, names(edit.from).ifEmpty { getString(R.string.no_select) }) {
                pickList(tags, from, edit.from) { update(edit.copy(from = it)) }
            }
            Field(R.string.batch_replace_2, names(edit.values).ifEmpty { getString(R.string.action_clear) }) {
                pickList(tags, to, edit.values) { update(edit.copy(values = it)) }
            }
        }
    }

    private fun pickList(tags: Boolean, title: String, initial: List<Choice>, update: (List<Choice>) -> Unit) {
        lifecycleScope.launch {
            val items = if (tags) {
                SchemePickers.tags(this@DetailBatchEditActivity).map { Choice(it.id, it.name) }
            } else {
                SchemePickers.members(this@DetailBatchEditActivity).map { Choice(it.id, it.name) }
            }
            val selected = initial.map { it.id }.toSet()
            val checked = BooleanArray(items.size) { items[it].id in selected }
            chooseMany(title, items.map { it.name }, checked) { chosen ->
                update(items.filterIndexed { index, _ -> chosen[index] })
            }
        }
    }

    @Composable
    private fun RemarkField() {
        val edit = draft.remark
        val value = when (edit?.mode) {
            null -> null
            Mode.ADD -> getString(R.string.batch_remark_add, edit.value)
            Mode.SET -> edit.value.ifEmpty { getString(R.string.action_clear) }
            Mode.REPLACE -> getString(R.string.batch_replace)
        }
        Field(R.string.auto_widget_remark, value) {
            val options = listOf(noChange) + resources.getStringArray(R.array.batch_remark).toList()
            val selected = edit?.let { it.mode.ordinal + 1 } ?: 0
            chooseOne(getString(R.string.auto_widget_remark), options, selected) { index ->
                val mode = Mode.entries.getOrNull(index - 1)
                val previous = edit?.takeIf { it.mode == mode }
                when (mode) {
                    null -> draft = draft.copy(remark = null)
                    Mode.REPLACE -> pickRemarkSource(previous) { source ->
                        inputLedgerText("替换为", previous?.value, "留空以删除匹配文本") {
                            draft = draft.copy(remark = RemarkEdit(mode, it, source))
                        }
                    }
                    else -> inputLedgerText(options[index], previous?.value, "填写备注") {
                        val change = if (mode == Mode.ADD && it.isEmpty()) null else RemarkEdit(mode, it)
                        draft = draft.copy(remark = change)
                    }
                }
            }
        }
        if (edit?.mode == Mode.REPLACE) {
            Field(R.string.batch_replace_1, edit.from) {
                pickRemarkSource(edit) { draft = draft.copy(remark = edit.copy(from = it)) }
            }
            Field(R.string.batch_replace_2, edit.value.ifEmpty { getString(R.string.action_clear) }) {
                inputLedgerText("替换为", edit.value, "留空以删除匹配文本") {
                    draft = draft.copy(remark = edit.copy(value = it))
                }
            }
        }
    }

    private fun pickRemarkSource(previous: RemarkEdit?, update: (String) -> Unit) {
        val hint = getString(R.string.batch_replace_hint)
        inputLedgerText("要替换的文本", previous?.from, hint) {
            if (it.isEmpty()) Toast.makeText(this, hint, Toast.LENGTH_SHORT).show() else update(it)
        }
    }

    private fun save() {
        if (saving) return
        saving = true
        val changes = draft
        lifecycleScope.launch {
            val count = try {
                db.withTransaction { changes.writeChanges() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saving = false
                Toast.makeText(this@DetailBatchEditActivity, R.string.auto_confirm_save_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            runCatching { com.oentap.ledger.appwidget.AppWidgetRefresher.refresh(this@DetailBatchEditActivity) }
            Toast.makeText(this@DetailBatchEditActivity, getString(R.string.batch_info, count, typeLabel()), Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private suspend fun Draft.writeChanges(): Int {
        val repository = LedgerRepository(db)
        val table = if (currency == null) null else ExtraCurrencyTable.load(db, Settings.get(this@DetailBatchEditActivity))
        val tagNames = if (tags == null) emptyMap() else db.tagDao().all().associate { it.id to it.name }
        val affected = HashSet<Long>()
        var changed = 0
        ids.forEach { id ->
            val detail = db.detailDao().findById(id) ?: return@forEach
            val oldAccount = detail.accountId
            val oldAccount2 = detail.account2Id
            if (applyTo(detail, table, tagNames)) {
                detail.lastUpdateTime = System.currentTimeMillis()
                db.detailDao().update(detail)
                affected.add(oldAccount)
                affected.add(oldAccount2)
                affected.add(detail.accountId)
                affected.add(detail.account2Id)
                changed++
            }
        }
        affected.filter { it > 0L }.forEach { repository.recomputeAccountBalance(it) }
        return changed
    }

    /** 把「改过的字段」写到这一笔上；返回是否有变化。 */
    private fun Draft.applyTo(
        detail: DetailEntity,
        table: ExtraCurrencyTable?,
        tagNames: Map<Long, String>
    ): Boolean {
        var changed = false

        newDate?.let { picked ->
            val calendar = Calendar.getInstance().apply { timeInMillis = detail.time }
            val target = Calendar.getInstance().apply { timeInMillis = picked }
            calendar.set(Calendar.YEAR, target.get(Calendar.YEAR))
            calendar.set(Calendar.MONTH, target.get(Calendar.MONTH))
            calendar.set(Calendar.DAY_OF_MONTH, target.get(Calendar.DAY_OF_MONTH))
            detail.time = calendar.timeInMillis
            changed = true
        }
        newClock?.let { picked ->
            val calendar = Calendar.getInstance().apply { timeInMillis = detail.time }
            val target = Calendar.getInstance().apply { timeInMillis = picked }
            calendar.set(Calendar.HOUR_OF_DAY, target.get(Calendar.HOUR_OF_DAY))
            calendar.set(Calendar.MINUTE, target.get(Calendar.MINUTE))
            calendar.set(Calendar.SECOND, 0)
            detail.time = calendar.timeInMillis
            changed = true
        }
        category?.let { pick ->
            detail.typeId = pick.typeId
            detail.itemTypeId = pick.itemTypeId
            detail.typeName = pick.typeName
            detail.itemTypeName = pick.itemTypeName
            changed = true
        }
        account?.let {
            detail.accountId = it.id
            changed = true
        }
        account2?.let {
            detail.account2Id = it.id
            changed = true
        }
        currency?.let {
            detail.currency = it.id.toInt()
            detail.currencyAmount = table?.fromBase(detail.amount, detail.currency) ?: detail.currencyAmount
            changed = true
        }
        shop?.let { choice ->
            detail.shopId = choice.id
            detail.shopName = if (choice.id == 0L) null else choice.name
            changed = true
        }
        tags?.applyTo(detail.tagIds)?.let { picked ->
            detail.tagIds = picked
            detail.tagName = picked.mapNotNull { tagNames[it] }.joinToString(",").ifEmpty { null }
            changed = true
        }
        members?.applyTo(detail.memberIds)?.let { picked ->
            detail.memberIds = picked
            detail.memberAmount = null
            detail.memberSumAmount = -1.0
            changed = true
        }
        remark?.let { edit ->
            val old = detail.remark.orEmpty()
            detail.remark = when (edit.mode) {
                Mode.SET -> edit.value.ifEmpty { null }
                Mode.ADD -> if (old.isEmpty()) edit.value else old + " " + edit.value
                Mode.REPLACE -> old.replace(edit.from, edit.value)
            }
            changed = true
        }
        when (includeMode) {
            1 -> {
                detail.isNotInclude = false
                changed = true
            }
            2 -> {
                detail.isNotInclude = true
                changed = true
            }
        }
        when (budgetMode) {
            1 -> {
                detail.isReimbursement = false
                changed = true
            }
            2 -> {
                detail.isReimbursement = true
                changed = true
            }
        }
        when (bxMode) {
            1 -> {
                detail.bx = DetailEntity.BX_NONE
                changed = true
            }
            2 -> {
                detail.bx = DetailEntity.BX_WAIT
                changed = true
            }
            3 -> {
                detail.bx = DetailEntity.BX_FINISH
                detail.bxAmount = DetailFormat.round(detail.amount - detail.refundAmount)
                changed = true
            }
        }
        when (refundMode) {
            1 -> {
                detail.refundAmount = 0.0
                detail.refundCurrencyAmount = 0.0
                detail.refundAccountId = 0L
                detail.refundList = null
                changed = true
            }
            2 -> {
                if (detail.amount - detail.refundAmount > 0.0) {
                    detail.refundAmount = DetailFormat.round(detail.amount)
                    detail.refundCurrencyAmount = DetailFormat.round(detail.currencyAmount)
                    detail.refundAccountId = detail.accountId
                    changed = true
                }
            }
        }
        return changed
    }

    companion object {
        private const val EXTRA_IDS = "ids"
        private const val EXTRA_TYPE = "type"

        fun start(context: Context, ids: LongArray, detailType: Int) {
            val intent = Intent(context, DetailBatchEditActivity::class.java)
                .putExtra(EXTRA_IDS, ids)
                .putExtra(EXTRA_TYPE, detailType)
            context.startActivity(intent)
        }
    }
}
