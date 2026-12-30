package com.oentap.ledger.transfer.lch

import androidx.room.withTransaction
import com.oentap.ledger.account.AccountRepository
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.DefaultData
import com.oentap.ledger.data.entity.*
import com.oentap.ledger.extra.ExtraAccountIcons
import com.oentap.ledger.transfer.import.BillAccount
import com.oentap.ledger.transfer.import.suggestAccount

internal fun LchRow?.importedAccount(oldId: Long): AccountEntity {
    val name = this?.text("name") ?: "导入账户 $oldId"
    val type = this?.intOrNull("type")
    val account = BillAccount(name, type == AccountEntity.TYPE_BORROW).suggestAccount(type)
    val icon = this?.text("icon")?.takeIf { ExtraAccountIcons.drawableOfKey(it) != 0 }
        ?: this?.let { ExtraAccountIcons.bankKey(it.int("iconRes")) }
    return if (icon == null) account else account.copy(icon = icon)
}

/** 选择用来复用默认现金账户的备份账户：优先同名“现金”，其次任意现金类型账户。 */
internal fun LchPreview.defaultCashSourceId(): Long? {
    val byId = rows["AccountEntity"].orEmpty().associateBy { it.id }
    val candidates = books.values.asSequence().flatten()
        .flatMap { row -> sequenceOf(row.long("accountId"), row.long("account2Id"), row.long("refundAccountId")) }
        .filter { it > 0 }.distinct().mapNotNull { id ->
            val account = byId[id]?.importedAccount(id) ?: return@mapNotNull null
            if (account.type == AccountEntity.TYPE_CASH) id to account.name else null
        }.toList()
    return candidates.firstOrNull { it.second == "现金" }?.first ?: candidates.firstOrNull()?.first
}

internal data class LchImportResult(
    val bookId: Long,
    val details: Int,
    val photos: Int,
    val missingPhotos: Int
)

/** All source ids are local to the backup. Only newly created Room ids may be referenced. */
internal class LchImporter(
    private val db: AppDatabase,
    private val source: LchPreview,
    private val photos: LchPhotoSink? = null
) {
    private val imported = "lch:" + source.fingerprint
    private val now = System.currentTimeMillis()
    private val accounts = mutableMapOf<Long, Long>()
    private val accountBooks = mutableMapOf<Long, MutableSet<Long>>()
    private val sourceIndex by lazy { source.rows.mapValues { (_, rows) -> rows.associateBy { it.id } } }
    private var defaultAccountId: Long? = null
    private var defaultAccountSourceId: Long? = null

    private fun lookup(table: String, id: Long) = sourceIndex[table]?.get(id)
    suspend fun ensureNew() {
        if (db.appConfigDao().get(imported) != null) throw ImportProblem("这份备份已经导入过了。")
    }

    suspend fun save(): LchImportResult {
        try {
            ensureNew()
            val images = prepareImages()
            return db.withTransaction {
                ensureNew()
                val books = mutableListOf<Long>()
                val byAccount = mutableMapOf<Long, MutableList<DetailEntity>>()
                val currentBooks = db.accountBookDao().all()
                val names = currentBooks.mapTo(mutableListOf()) { it.name }
                var reusableBook = reusableDefaultBook(currentBooks)
                defaultAccountSourceId = source.defaultCashSourceId()
                defaultAccountId = defaultAccountSourceId?.let { unusedDefaultAccount()?.id }
                for ((oldBook, rows) in source.books) {
                    val old = lookup("AccountBookEntity", oldBook)
                    val original = source.name(oldBook)
                    val reuse = reusableBook
                    if (reuse != null) {
                        reusableBook = null
                        names.remove(reuse.name)
                    }
                    var name = original
                    var number = 1
                    while (name in names) name = "$original · 导入 "+ number++
                    names.add(name)
                    val bookId = if (reuse == null) {
                        db.accountBookDao().insert(AccountBookEntity(name = name, icon = "home0", useCount = 1,
                            order = now + books.size, currency = old?.int("currency") ?: 0,
                            monthStart = (old?.int("monthStart") ?: 1).coerceIn(1, 28),
                            detailCount = rows.size.toLong()))
                    } else {
                        db.accountBookDao().update(reuse.copy(name = name, icon = "home0", useCount = 1,
                            order = now + books.size, currency = old?.int("currency") ?: 0,
                            monthStart = (old?.int("monthStart") ?: 1).coerceIn(1, 28),
                            detailCount = rows.size.toLong(), isHide = false, disable = false))
                        reuse.id
                    }
                    books.add(bookId)
                    val target = TargetBook(bookId)
                    target.prepare()
                    val ids = rows.map { row ->
                        val detail = target.convert(row, images[row.id])
                        if (detail.accountId != 0L) byAccount.getOrPut(detail.accountId) { mutableListOf() }.add(detail)
                        if (detail.account2Id != 0L && detail.account2Id != detail.accountId) {
                            byAccount.getOrPut(detail.account2Id) { mutableListOf() }.add(detail)
                        }
                        db.detailDao().insert(detail)
                    }
                    target.seedCategories()
                    db.importBatchDao().put(ImportBatchEntity(id = "$imported:$oldBook", title = "$name · .lch",
                        time = now, sourceName = com.oentap.ledger.transfer.import.ImportSource.LCH.name,
                        count = ids.size, bookId = bookId, detailIds = ids.joinToString(",")))
                }
                for (id in accounts.values) {
                    val entity = requireNotNull(db.accountDao().find(id))
                    entity.books = accountBooks.getValue(id).toList()
                    entity.balance = AccountRepository.balanceOf(id, byAccount[id].orEmpty())
                    db.accountDao().update(entity)
                }
                db.appConfigDao().put(AppConfigEntity(imported, books.joinToString(",")))
                LchImportResult(
                    bookId = books.first(),
                    details = source.count,
                    photos = photos?.imported ?: 0,
                    missingPhotos = photos?.missing ?: 0
                )
            }
        } catch (t: Throwable) {
            photos?.rollback()
            throw t
        }
    }

    private fun prepareImages(): Map<Long, String?> {
        val prepared = HashMap<Long, String?>()
        for (rows in source.books.values) {
            for (row in rows) {
                val refs = LchPhotos.parse(row.text("img"))
                if (refs.isEmpty()) continue
                val mapped = if (photos != null) {
                    photos.map(refs)
                } else {
                    refs.filter { LchPhotos.isRemote(it) }
                }
                prepared[row.id] = LchPhotos.encode(mapped)
            }
        }
        return prepared
    }

    private suspend fun reusableDefaultBook(books: List<AccountBookEntity>): AccountBookEntity? {
        val default = books.firstOrNull { it.id == 1L } ?: books.firstOrNull { it.name == "日常账本" }
        return default?.takeIf { db.detailDao().count(it.id) == 0L }
    }

    private suspend fun unusedDefaultAccount(): AccountEntity? {
        for (account in db.accountDao().all()) {
            if (account.name == "现金" && account.type == AccountEntity.TYPE_CASH &&
                account.icon == "Money" && account.books.isEmpty() &&
                account.balance == 0.0 && db.detailDao().countByAccount(account.id) == 0L) return account
        }
        return null
    }

    private suspend fun account(oldId: Long, book: Long): Long {
        if (oldId <= 0) return 0
        val id = accounts.getOrPut(oldId) {
            val old = lookup("AccountEntity", oldId)
            val record = old.importedAccount(oldId).copy(
                cardNum = old?.text("cardNum"), remark = old?.text("remark"),
                currency = old?.int("currency") ?: 0, order = now + accounts.size,
                limit = old?.amount("limit") ?: 0.0, maxLimit = old?.amount("maxLimit") ?: 0.0,
                billingDate = (old?.int("billingDate") ?: 1).coerceIn(1, 31),
                repayDate = (old?.int("repayDate") ?: 10).coerceIn(1, 31),
                isHide = old?.flag("isHide") == true, notifyType = AccountEntity.NOTIFY_NONE
            )
            if (oldId == defaultAccountSourceId && defaultAccountId != null) {
                val existing = requireNotNull(db.accountDao().find(defaultAccountId!!))
                db.accountDao().update(record.copy(id = existing.id, books = existing.books,
                    balance = existing.balance, isInclude = existing.isInclude,
                    isRecordNetAssets = existing.isRecordNetAssets, canDelete = existing.canDelete))
                existing.id
            } else {
                db.accountDao().insert(record)
            }
        }
        accountBooks.getOrPut(id) { mutableSetOf() }.add(book)
        return id
    }

    private inner class TargetBook(private val book: Long) {
        private val categories = mutableMapOf<Pair<Int, String>, Long>()
        private val subCategories = mutableMapOf<Pair<Long, String>, Long>()
        private val shops = mutableMapOf<Long, Long>()
        private val tags = mutableMapOf<Long, Long>()
        private val members = mutableMapOf<Long, Long>()
        private val existingMembers = mutableMapOf<String, Long>()

        suspend fun prepare() {
            db.categoryDao().all().filter { it.bookId == book }.forEach {
                categories.putIfAbsent(it.detailType to it.name, it.id)
            }
            db.subCategoryDao().all().filter { it.bookId == book }.forEach {
                subCategories.putIfAbsent(it.categoryId to it.name, it.id)
            }
            db.memberDao().all().filter { it.bookId == book }.forEach {
                existingMembers.putIfAbsent(it.name, it.id)
            }
        }

        private suspend fun category(type: Int, name: String, icon: String?): Long = categories.getOrPut(type to name) {
            db.categoryDao().insert(CategoryEntity(bookId = book, detailType = type, name = name,
                icon = icon ?: DefaultData.categoryDefs(listOf(name)).firstOrNull()?.icon, order = categories.size.toLong()))
        }

        private suspend fun subCategory(type: Int, parent: Long, name: String): Long = subCategories.getOrPut(parent to name) {
            db.subCategoryDao().insert(SubCategoryEntity(bookId = book, categoryId = parent, detailType = type,
                name = name, icon = name, order = subCategories.size.toLong()))
        }

        suspend fun seedCategories() {
            val defaults = DefaultData.defsOf(0) + DefaultData.defsOf(1) + DefaultData.categoryDefs(listOf("转账", "借贷", "系统"))
            for (def in defaults) {
                val parent = category(def.detailType, def.name, def.icon)
                for ((name, _) in def.subs) subCategory(def.detailType, parent, name)
            }
        }

        suspend fun convert(row: LchRow, img: String?): DetailEntity {
            val type = row.int("detailType")
            val parent = lookup("TypeEntity", row.long("typeId"))
            val typeName = row.text("typeName") ?: parent?.text("name") ?: listOf("其他支出", "收入", "转账", "借贷", "系统")[type]
            val child = lookup("ItemTypeEntity", row.long("itemTypeId"))
            val subName = row.text("itemTypeName") ?: child?.text("name") ?: typeName
            val parentId = category(type, typeName, parent?.text("icon"))
            val shop = row.long("shopId")
            val shopName = row.text("shopName") ?: lookup("ShopEntity", shop)?.text("name")
            val shopId = if (shopName == null || shop <= 0) 0L else shops.getOrPut(shop) {
                db.shopDao().insert(ShopEntity(bookId = book, name = shopName))
            }
            val tagIds = row.ids("tagIds").mapNotNull { key ->
                val tag = lookup("TagEntity", key) ?: return@mapNotNull null
                val name = tag.text("name") ?: return@mapNotNull null
                tags.getOrPut(key) { db.tagDao().insert(TagEntity(bookId = book, name = name, color = tag.int("color"))) }
            }
            val memberIds = row.ids("memberIds").mapNotNull { key ->
                val name = lookup("MemberEntity", key)?.text("name") ?: return@mapNotNull null
                members.getOrPut(key) {
                    existingMembers[name] ?: db.memberDao().insert(MemberEntity(bookId = book, name = name))
                        .also { existingMembers[name] = it }
                }
            }
            val amount = row.amount("amount")
            return DetailEntity(bookId = book, time = row.long("time"), detailType = type, amount = amount,
                typeId = parentId, typeName = typeName, itemTypeId = subCategory(type, parentId, subName),
                itemTypeName = subName, accountId = account(row.long("accountId"), book),
                account2Id = account(row.long("account2Id"), book),
                accountAmount = row.amount("accountAmount").takeUnless { it == 0.0 } ?: amount,
                accountAmount2 = row.amount("accountAmount2").takeUnless { it == 0.0 } ?: amount,
                currency = row.int("currency"), currencyAmount = row.amount("currencyAmount"),
                currencyRate = row.amount("currencyRate").toFloat(), baseCurrency = row.int("baseCurrency"),
                baseCurrencyAmount = row.amount("baseCurrencyAmount"), balanceAmount = row.amount("balanceAmount"),
                remark = row.text("remark"), img = img, tagName = row.text("tagName"),
                tagIds = tagIds, memberIds = memberIds,
                shopName = shopName, shopId = shopId, from = DetailEntity.FROM_IMPORT,
                isReimbursement = row.flag("isReimbursement"), bx = row.int("bx"), bxAmount = row.amount("bxAmount"),
                bxCurrencyAmount = row.amount("bxCurrencyAmount"), refundAmount = row.amount("refundAmount"),
                refundCurrencyAmount = row.amount("refundCurrencyAmount"), refundAccountId = account(row.long("refundAccountId"), book),
                preferentialAmount = row.amount("preferentialAmount"), installment = row.int("installment"),
                borrowDate = row.long("borrowDate"), isPre = row.flag("isPre"), isNotInclude = row.flag("isNotInclude"),
                lastUpdateTime = now)
        }
    }
}
