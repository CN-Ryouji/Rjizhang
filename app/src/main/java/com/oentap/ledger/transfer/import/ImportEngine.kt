package com.oentap.ledger.transfer.import

import android.content.Context
import com.google.gson.Gson
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.CategoryEntity
import com.oentap.ledger.data.dao.ImportBatchDao
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.data.entity.ImportTypeMapEntity
import com.oentap.ledger.data.entity.MemberEntity
import com.oentap.ledger.data.entity.ShopEntity
import com.oentap.ledger.data.entity.SubCategoryEntity
import com.oentap.ledger.data.entity.TagEntity
import com.oentap.ledger.data.repo.LedgerRepository
import com.oentap.ledger.transfer.TransferPrefs
import java.io.File
import java.util.UUID

/**
 * 把 [ParseResult] 落库：解析分类/账户/标签/角色/商家（缺失则自动创建），
 * 写 [DetailEntity]（`from = FROM_IMPORT(4)`），并按配置去重。
 *
 * 与原版的差异：
 * - 未单独实现原版「关联账户 / 关联类别」两页引导：导入前先套用自动记账账户映射与
 *   `import_type_map` 已记住规则，再按名称匹配；预览页可「记住此规则」。
 * - 缺失账户/分类按原版默认规则创建（账户按借入/普通分型；分类根名 导入/收入），
 *   转账/借贷小类缺失的行由 [filterResolvable] 丢弃。
 * - 导入批次存 Room `import_batch`（备份快照 v7 起一并保存）。
 */
class ImportEngine(private val db: AppDatabase) {

    /**
     * 预览页勾「记住此规则」：把「交易描述 → 分类」写进 import_type_map
     * （原版 ImportTypeDialog.save 的 ckb 分支）。下一批导入同描述的行直接命中。
     */
    suspend fun rememberTypeRule(
        bookId: Long,
        detailType: Int,
        text: String,
        typeId: Long,
        itemTypeId: Long
    ) {
        Resolver(db, bookId).rememberCategory(detailType, text, typeId, itemTypeId)
    }

    /**
     * 预览前过滤「转账/借贷小类不存在」的行（原版 s4.a.e()/n()：这类小类必须应用内已有，
     * 找不到时该行在 s4/a.java l() 就被丢弃，不会出现在预览列表）。
     */
    suspend fun filterResolvable(result: ParseResult): ParseResult {
        val hasSpecial = result.rows.any {
            it.detailType == DetailEntity.TYPE_TRANSFER || it.detailType == DetailEntity.TYPE_BORROW
        }
        if (!hasSpecial) return result
        val categories = db.categoryDao().all().associateBy { it.id }
        val subs = db.subCategoryDao().all()
        val rows = result.rows.filter { row ->
            if (row.detailType != DetailEntity.TYPE_TRANSFER && row.detailType != DetailEntity.TYPE_BORROW) {
                return@filter true
            }
            val wanted = row.itemName.trim()
            if (wanted.isEmpty()) return@filter false
            subs.any { sub ->
                sub.name.trim() == wanted &&
                    categories[sub.categoryId]?.detailType == row.detailType
            }
        }
        val dropped = result.rows.size - rows.size
        return if (dropped == 0) result else result.copy(rows = rows, skipped = result.skipped + dropped)
    }

    suspend fun run(
        context: Context,
        result: ParseResult,
        options: ImportOptions
    ): ImportResult {
        val bookId = options.bookId
        val now = System.currentTimeMillis()
        val resolver = Resolver(db, bookId, options.accountMap)

        // 疑似重复索引：目标账本内「同一天 + 同金额 + 同收支类型」。
        // 原版 s4/a.java:339-342 命中也只打 sameImport 标记、照常进列表，绝不丢行。
        val existing = HashSet<String>()
        if (options.checkDuplicate) {
            db.detailDao().listRange(bookId, 0L, Long.MAX_VALUE).forEach { detail ->
                existing.add(importDupKey(detail.time, detail.amount, detail.detailType))
            }
        }

        val insertedIds = ArrayList<Long>(result.rows.size)
        var duplicate = 0
        var failed = 0
        var affectedAccounts = LinkedHashSet<Long>()
        val failedLines = ArrayList<String>()

        // 原版 CurrencyEntity 表 + 账本本位币：模板「币种」列按名称匹配并折算本位币
        val bookCurrency = db.accountBookDao().find(bookId)?.currency ?: 0
        val currencyTable = com.oentap.ledger.extra.ExtraCurrencyTable.of(db, bookCurrency)

        result.rows.forEach { row ->
            if (options.onlySpeedingIncome &&
                row.detailType != DetailEntity.TYPE_SPEEDING &&
                row.detailType != DetailEntity.TYPE_INCOME
            ) {
                return@forEach
            }
            // 命中只是标记（原版 sameImport），该行仍然照常导入
            val duplicateRow = options.checkDuplicate &&
                existing.contains(importDupKey(row.time, row.amount, row.detailType))
            if (duplicateRow) duplicate++
            val detailType = row.detailType
            val categoryName = row.categoryName
            val itemName = row.itemName
            try {
                // 原版 s4.a.l() + d(str, z4)：借贷对象账户（type=7）与资金账户按行方向区分
                val isBorrow = detailType == DetailEntity.TYPE_BORROW
                val borrowIn = isBorrow && (itemName == "借入" || itemName == "收款")
                val accountId = resolver.accountId(row.accountName, borrowTarget = borrowIn)
                val account2Id = if ((detailType == DetailEntity.TYPE_TRANSFER || isBorrow) &&
                    row.account2Name.isNotBlank()
                ) {
                    resolver.accountId(row.account2Name, borrowTarget = isBorrow && !borrowIn)
                } else {
                    0L
                }
                // 原版 s4/a.java:242-252：先按「交易描述」查用户记住的分类规则，
                // 命中直接用；否则才走名称匹配 / 父分类。
                val ruleKey = row.sourceText.ifBlank { itemName.ifBlank { categoryName } }
                val mapped = resolver.mappedCategory(detailType, ruleKey)
                val item = mapped ?: resolver.subCategory(detailType, categoryName, itemName)
                // 原版 e()/l()：转账/借贷小类必须是应用内已有的，缺失时 n() 返回 null，整行不导入
                if (item == null) return@forEach
                val tagIds = row.tagNames.map { resolver.tagId(it) }.filter { it > 0 }
                // 原版 s4.a.a()：多角色且带「：金额」时恢复自定义分摊（memberAmount JSON）
                val splits = row.memberSplits.ifEmpty { row.memberNames.map { MemberSplit(it) } }
                val memberIds = ArrayList<Long>()
                val customAmounts = LinkedHashMap<Long, Double>()
                splits.forEach { split ->
                    val mid = resolver.memberId(split.name)
                    if (mid > 0L) {
                        if (mid !in memberIds) memberIds.add(mid)
                        if (splits.size > 1 && split.amount != null) customAmounts[mid] = split.amount
                    }
                }
                val memberAmountJson = if (splits.size > 1 && customAmounts.isNotEmpty()) {
                    com.oentap.ledger.budget.BudgetCalc.encodeMemberAmount(customAmounts, customAmounts.keys)
                } else {
                    null
                }
                val shopId = if (row.shopName.isBlank()) 0L else resolver.shopId(row.shopName)
                // 原版 r4.a.java s()：模板「币种」列按币种名称匹配币种 id，折算本位币
                val currencyName = row.currencyName.trim()
                val matchedCurrency = if (currencyName.isEmpty()) {
                    null
                } else {
                    currencyTable.all().firstOrNull { it.name == currencyName }
                }
                val detailCurrency = matchedCurrency?.id ?: bookCurrency
                val currencyAmount = row.amount
                val baseAmount = currencyTable.toBase(currencyAmount, detailCurrency)
                val accountCurrency = db.accountDao().find(accountId)?.currency ?: bookCurrency
                val accountAmount = currencyTable.convert(currencyAmount, detailCurrency, accountCurrency)
                val account2Currency = if (account2Id > 0L) {
                    db.accountDao().find(account2Id)?.currency ?: bookCurrency
                } else {
                    bookCurrency
                }
                val accountAmount2 = if (account2Id > 0L) {
                    currencyTable.convert(currencyAmount, detailCurrency, account2Currency)
                } else {
                    accountAmount
                }
                val encodedImages = if (row.images.isEmpty()) {
                    null
                } else {
                    com.oentap.ledger.misc.DetailPhotoStore.encode(row.images)
                }
                val detail = DetailEntity(
                    bookId = bookId,
                    detailType = detailType,
                    typeId = item.first,
                    itemTypeId = item.second,
                    accountId = accountId,
                    account2Id = account2Id,
                    time = row.time,
                    amount = baseAmount,
                    currency = detailCurrency,
                    currencyAmount = currencyAmount,
                    currencyRate = currencyTable.netRate(detailCurrency),
                    baseCurrency = bookCurrency,
                    baseCurrencyAmount = baseAmount,
                    accountAmount = accountAmount,
                    accountAmount2 = accountAmount2,
                    balanceAmount = 0.0,
                    typeName = item.third,
                    itemTypeName = item.fourth,
                    remark = row.remark.ifBlank { null },
                    img = encodedImages,
                    tagIds = tagIds,
                    tagName = row.tagNames.joinToString(",").ifEmpty { null },
                    memberIds = memberIds,
                    memberAmount = memberAmountJson,
                    memberSumAmount = -1.0,
                    shopId = shopId,
                    shopName = row.shopName.ifBlank { null },
                    preferentialAmount = row.preferential,
                    refundAmount = row.refund,
                    bx = row.bx,
                    isPre = row.isPre,
                    from = DetailEntity.FROM_IMPORT,
                    isDelete = false,
                    sameImport = duplicateRow,
                    lastUpdateTime = now
                )
                val id = db.detailDao().insert(detail)
                insertedIds.add(id)
                affectedAccounts.add(accountId)
                if (account2Id > 0) affectedAccounts.add(account2Id)
            } catch (e: Exception) {
                failed++
                failedLines.add(if (row.lineNo > 0) "第 " + row.lineNo + " 行" else "第 " + (failedLines.size + 1) + " 条")
            }
        }

        val repository = LedgerRepository(db)
        affectedAccounts.forEach { accountId ->
            try {
                repository.recomputeAccountBalance(accountId)
            } catch (e: Exception) {
                // 余额重算失败不影响导入本身
            }
        }
        // 导入完成后刷新桌面小组件（原版导入结束同样调 AppWidget.b()）
        com.oentap.ledger.appwidget.AppWidgetRefresher.refresh()

        val batch = ImportBatch(
            id = UUID.randomUUID().toString(),
            title = result.fileName,
            sourceName = result.source.name,
            time = now,
            count = insertedIds.size,
            bookId = bookId,
            detailIds = insertedIds
        )
        if (insertedIds.isNotEmpty()) {
            ImportBatchStore.save(context, batch)
        }
        return ImportResult(
            success = insertedIds.size,
            duplicate = duplicate,
            failed = failed,
            batchId = batch.id,
            failedLines = failedLines
        )
    }

    /** 与 BillParser.groupOfType 同口径，中性行转成支出/收入后重建一级分类名。 */
    private fun groupName(detailType: Int): String = when (detailType) {
        DetailEntity.TYPE_INCOME -> "收入"
        DetailEntity.TYPE_TRANSFER -> "转账"
        DetailEntity.TYPE_BORROW -> "借贷"
        else -> "支出"
    }

    /** 名称 -> id 的解析器，缺失即创建（同一批导入内复用缓存）。 */
    private class Resolver(
        private val db: AppDatabase,
        private val bookId: Long,
        /** 「关联账户」步骤选好的映射（账单账户名 -> 账户 id）。 */
        private val accountMapping: Map<String, Long> = emptyMap()
    ) {

        private val accountIds = HashMap<String, Long>()
        /** detailType|名称 -> 分类四元组（一级/二级 id 与名称成对缓存，避免两者错位）。 */
        private val categoryQuads = HashMap<String, Quadruple>()
        private val tagIds = HashMap<String, Long>()
        private val memberIds = HashMap<String, Long>()
        private val shopIds = HashMap<String, Long>()

        /** 分类/账户全表缓存：导入几千条时只查一次库，新建后追加。 */
        private var accountEntities: MutableList<AccountEntity>? = null
        private var categoryEntities: MutableList<CategoryEntity>? = null
        private var subEntities: MutableList<SubCategoryEntity>? = null

        private val tags = NameCache<TagEntity>({ db.tagDao().all() }, { it.name.trim() }, { it.id })
        private val members = NameCache<MemberEntity>({ db.memberDao().all() }, { it.name.trim() }, { it.id })
        private val shops = NameCache<ShopEntity>({ db.shopDao().all() }, { it.name.trim() }, { it.id })

        private suspend fun allAccounts(): MutableList<AccountEntity> {
            accountEntities?.let { return it }
            val loaded = db.accountDao().all().toMutableList()
            accountEntities = loaded
            return loaded
        }

        private suspend fun allCategories(): MutableList<CategoryEntity> {
            categoryEntities?.let { return it }
            val loaded = db.categoryDao().all().toMutableList()
            categoryEntities = loaded
            return loaded
        }

        private suspend fun allSubs(): MutableList<SubCategoryEntity> {
            subEntities?.let { return it }
            val loaded = db.subCategoryDao().all().toMutableList()
            subEntities = loaded
            return loaded
        }

        /**
         * 账户名 -> 账户 id（原版 s4.a.d(str, z4)）：
         * 先查「关联账户」映射/上次保存的映射，再按名称匹配（借入/收款对象只匹配 type=7 借贷账户，
         * 其它账户排除 type=7），缺失按原版语义创建对应类型账户（不建默认「现金」）。
         */
        suspend fun accountId(name: String, borrowTarget: Boolean = false): Long {
            val key = name.trim()
            if (key.isEmpty()) throw IllegalArgumentException("account name empty")
            val cacheKey = key + "|" + (if (borrowTarget) "1" else "0")
            accountIds[cacheKey]?.let { return it }
            accountMapping[key]?.let { mapped ->
                if (mapped > 0L) {
                    accountIds[cacheKey] = mapped
                    return mapped
                }
            }
            // 原版「关联账户」页会把映射写进 AutoAccountMapEntity，下次导入自动套用
            // （a4/e.java:202-221、s4/a.java:116-171）；这里复用自动记账的同一张表。
            val saved = runCatching { db.autoDao().accountMap(key) }.getOrNull()
            if (saved != null && saved.accountId > 0L) {
                accountIds[cacheKey] = saved.accountId
                return saved.accountId
            }
            val list = allAccounts()
            val matched = list.firstOrNull {
                it.name.trim() == key && ((it.type == AccountEntity.TYPE_BORROW) == borrowTarget)
            }
            if (matched != null) {
                accountIds[cacheKey] = matched.id
                return matched.id
            }
            val entity = AccountEntity(
                name = key,
                type = if (borrowTarget) AccountEntity.TYPE_BORROW else AccountEntity.TYPE_CASH,
                balance = 0.0,
                currency = 0,
                order = System.currentTimeMillis(),
                books = listOf(bookId),
                bookId = bookId,
                isInclude = true,
                isRecordNetAssets = true
            )
            val id = db.accountDao().insert(entity)
            list.add(entity.copy(id = id))
            accountIds[cacheKey] = id
            return id
        }

        /** 已记住的「交易描述 → 分类」规则（原版 ImportTypeMapEntity）；未命中返回 null。 */
        private var typeMap: Map<String, ImportTypeMapEntity>? = null

        private suspend fun typeMapOf(detailType: Int): Map<String, ImportTypeMapEntity> {
            typeMap?.let { map ->
                // 不同 detailType 会一起缓存：键前缀带上类型
                return map.filterKeys { it.startsWith(detailType.toString() + "|") }
                    .mapKeys { it.key.substringAfter("|") }
            }
            val all = try {
                db.importTypeMapDao().all()
            } catch (e: Exception) {
                emptyList()
            }
            typeMap = all.associateBy { it.detailType.toString() + "|" + it.text }
            return typeMap!!
                .filterKeys { it.startsWith(detailType.toString() + "|") }
                .mapKeys { it.key.substringAfter("|") }
        }

        /**
         * 查「交易描述 → 分类」规则（原版 s4/a.java:242-252 的 ImportTypeMapEntity 查询）。
         * 命中后返回 (一级 id, 二级 id, 一级名, 二级名)，分类被删则忽略该规则。
         */
        suspend fun mappedCategory(detailType: Int, text: String): Quadruple? {
            val key = text.trim()
            if (key.isEmpty()) return null
            val hit = typeMapOf(detailType)[key] ?: return null
            val sub = db.subCategoryDao().find(hit.itemTypeId) ?: return null
            val parent = db.categoryDao().find(sub.categoryId) ?: return null
            if (sub.isDelete || parent.isDelete || parent.detailType != detailType) return null
            return Quadruple(parent.id, sub.id, parent.name, sub.name)
        }

        /** 用户在预览页确认分类后调用：「记住此规则」（对应原版 ImportTypeDialog 的 ckb）。 */
        suspend fun rememberCategory(detailType: Int, text: String, typeId: Long, itemTypeId: Long) {
            val key = text.trim()
            if (key.isEmpty() || itemTypeId <= 0L) return
            val sub = db.subCategoryDao().find(itemTypeId) ?: return
            val parent = db.categoryDao().find(typeId) ?: return
            db.importTypeMapDao().put(
                ImportTypeMapEntity(
                    text = key,
                    bookId = bookId,
                    detailType = detailType,
                    itemTypeId = itemTypeId,
                    typeId = typeId,
                    typeName = parent.name,
                    itemTypeName = sub.name,
                    updateTime = System.currentTimeMillis()
                )
            )
            // 本批后续行立即生效
            typeMap = null
        }

        /**
         * 解析分类（原版 s4.a.e()）：
         * - 先按「小类名 + 明细类型」复用应用内已有小类；
         * - 支出/收入找不到才在指定大类下创建（大类不存在则创建）；
         * - 转账/借贷原版只允许应用内已有小类，找不到返回 null（调用方丢弃该行）。
         *
         * @return (一级分类 id, 二级分类 id, 一级名, 二级名)
         */
        suspend fun subCategory(detailType: Int, categoryName: String, itemName: String): Quadruple? {
            val wantedRaw = itemName.trim().ifEmpty { categoryName.trim() }
            if (wantedRaw.isEmpty()) return null
            val isTransferOrBorrow = detailType == DetailEntity.TYPE_TRANSFER ||
                detailType == DetailEntity.TYPE_BORROW
            val wanted = if (isTransferOrBorrow) wantedRaw else wantedRaw.replace("其他", "其它")
            val key = detailType.toString() + "|" + wanted
            categoryQuads[key]?.let { return it }
            val categories = allCategories()
            val subs = allSubs()
            val matched = subs.firstOrNull { sub ->
                if (sub.name.trim() != wanted) return@firstOrNull false
                val parent = categories.firstOrNull { it.id == sub.categoryId } ?: return@firstOrNull false
                parent.detailType == detailType
            }
            if (matched != null) {
                val parent = categories.first { it.id == matched.categoryId }
                val quad = Quadruple(matched.categoryId, matched.id, parent.name, matched.name)
                categoryQuads[key] = quad
                return quad
            }
            if (isTransferOrBorrow) return null
            val parentName = when {
                categoryName.isNotBlank() -> categoryName.trim().replace("其他", "其它")
                detailType == DetailEntity.TYPE_INCOME -> "收入"
                else -> "导入"
            }
            val parent = categories.firstOrNull {
                it.detailType == detailType && it.name.trim() == parentName
            } ?: run {
                val entity = CategoryEntity(
                    bookId = bookId,
                    detailType = detailType,
                    name = parentName,
                    icon = defaultIcon(detailType),
                    order = System.currentTimeMillis()
                )
                val id = db.categoryDao().insert(entity)
                val saved = entity.copy(id = id)
                categories.add(saved)
                saved
            }
            val subEntity = SubCategoryEntity(
                categoryId = parent.id,
                bookId = bookId,
                detailType = detailType,
                name = wanted,
                icon = wanted,
                order = System.currentTimeMillis()
            )
            val subId = db.subCategoryDao().insert(subEntity)
            subs.add(subEntity.copy(id = subId))
            val quad = Quadruple(parent.id, subId, parent.name, wanted)
            categoryQuads[key] = quad
            return quad
        }

        suspend fun tagId(name: String): Long {
            val key = name.trim()
            if (key.isEmpty()) return 0L
            tagIds[key]?.let { return it }
            tags.find(key)?.let {
                tagIds[key] = it.id
                return it.id
            }
            val entity = TagEntity(bookId = bookId, name = key, order = System.currentTimeMillis())
            val id = db.tagDao().insert(entity)
            tags.put(entity.copy(id = id))
            tagIds[key] = id
            return id
        }

        suspend fun memberId(name: String): Long {
            val key = name.trim()
            if (key.isEmpty()) return 0L
            memberIds[key]?.let { return it }
            members.find(key)?.let {
                memberIds[key] = it.id
                return it.id
            }
            val entity = MemberEntity(bookId = bookId, name = key, order = System.currentTimeMillis())
            val id = db.memberDao().insert(entity)
            members.put(entity.copy(id = id))
            memberIds[key] = id
            return id
        }

        suspend fun shopId(name: String): Long {
            val key = name.trim()
            if (key.isEmpty()) return 0L
            shopIds[key]?.let { return it }
            shops.find(key)?.let {
                shopIds[key] = it.id
                return it.id
            }
            val entity = ShopEntity(bookId = bookId, name = key, order = System.currentTimeMillis())
            val id = db.shopDao().insert(entity)
            shops.put(entity.copy(id = id))
            shopIds[key] = id
            return id
        }

        private fun defaultIcon(detailType: Int): String = when (detailType) {
            DetailEntity.TYPE_INCOME -> "Income"
            DetailEntity.TYPE_TRANSFER -> "Transfer"
            DetailEntity.TYPE_BORROW -> "Borrow"
            else -> "Speeding"
        }
    }

    /**
     * 名称 -> id 的内存缓存：首次使用时全表加载，新建实体后同步追加，
     * 这样导入 N 条明细只需要 O(1) 次全表查询（原先每条明细都会查一遍）。
     */
    private class NameCache<T>(
        private val loader: suspend () -> List<T>,
        private val nameOf: (T) -> String,
        private val idOf: (T) -> Long
    ) {
        private var items: MutableList<T>? = null
        private var ids: HashMap<String, Long>? = null

        suspend fun find(name: String): T? {
            ensure()
            val id = ids?.get(name) ?: return null
            return items?.firstOrNull { idOf(it) == id }
        }

        suspend fun put(entity: T) {
            ensure()
            ids?.put(nameOf(entity), idOf(entity))
            items?.add(entity)
        }

        private suspend fun ensure() {
            if (ids != null) return
            val loaded = loader()
            val map = HashMap<String, Long>(loaded.size * 2)
            loaded.forEach { map[nameOf(it)] = idOf(it) }
            ids = map
            items = ArrayList(loaded)
        }
    }

    /** 四元组：一/二级分类 id 与名称。 */
    data class Quadruple(
        val first: Long,
        val second: Long,
        val third: String,
        val fourth: String
    )
}

/**
 * 导入批次记录（原版 ImportBillEntity）。
 *
 * 0.0.63 起落到 Room 的 `import_batch` 表：清缓存/换机后批次列表与已导入明细保持一致
 * （transfer.md #20）。首次访问时把旧的 SharedPreferences JSON 迁进库并清空旧键。
 */
object ImportBatchStore {

    private val gson = Gson()
    private const val KEY = "import_batches"

    suspend fun list(context: Context): List<ImportBatch> {
        val dao = AppDatabase.get(context).importBatchDao()
        migrateLegacyIfNeeded(context, dao)
        return dao.all().map { it.toModel() }
    }

    suspend fun save(context: Context, batch: ImportBatch) {
        AppDatabase.get(context).importBatchDao().put(batch.toEntity())
    }

    suspend fun remove(context: Context, batchId: String) {
        AppDatabase.get(context).importBatchDao().deleteById(batchId)
    }

    suspend fun rename(context: Context, batchId: String, title: String) {
        val dao = AppDatabase.get(context).importBatchDao()
        val entity = dao.find(batchId) ?: return
        dao.put(entity.copy(title = title))
    }

    /** 旧版存在 SharedPreferences 的批次一次性搬进 Room（搬完清掉旧键，避免重复）。 */
    private suspend fun migrateLegacyIfNeeded(context: Context, dao: ImportBatchDao) {
        val prefs = TransferPrefs.get(context)
        val json = prefs.importBatchesJson ?: return
        if (json.isBlank()) return
        val parsed: List<ImportBatch>? = try {
            val type = object : com.google.gson.reflect.TypeToken<List<ImportBatch>>() {}.type
            gson.fromJson(json, type)
        } catch (e: Exception) {
            null
        }
        parsed?.forEach { batch ->
            if (dao.find(batch.id) == null) dao.put(batch.toEntity())
        }
        prefs.importBatchesJson = null
    }

    private fun ImportBatch.toEntity() = com.oentap.ledger.data.entity.ImportBatchEntity(
        id = id,
        title = title,
        sourceName = sourceName,
        time = time,
        count = count,
        bookId = bookId,
        detailIds = detailIds.joinToString(",")
    )

    private fun com.oentap.ledger.data.entity.ImportBatchEntity.toModel() = ImportBatch(
        id = id,
        title = title,
        sourceName = sourceName,
        time = time,
        count = count,
        bookId = bookId,
        detailIds = detailIds.split(",").mapNotNull { it.trim().toLongOrNull() }
    )

    /** 模板文件目录（导出「通用模板」用）。 */
    fun templateDir(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        val dir = File(base, "模板文件")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }
}
