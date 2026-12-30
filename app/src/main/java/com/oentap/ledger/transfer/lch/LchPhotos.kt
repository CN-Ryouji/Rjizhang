package com.oentap.ledger.transfer.lch

import com.oentap.ledger.misc.DetailPhotoStore

/** 小星记账账单图片引用的解析规则。 */
internal object LchPhotos {
    fun isRemote(entry: String): Boolean {
        val value = entry.trim()
        return value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)
    }

    fun parse(img: String?): List<String> = DetailPhotoStore.read(img)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    fun localName(entry: String): String? {
        if (isRemote(entry)) return null
        val path = entry.trim().substringBefore('?').substringBefore('#')
        val name = path.substringAfterLast('/').substringAfterLast('\\').trim()
        return name.takeIf { it.isNotEmpty() && it != "." && it != ".." }
    }

    fun encode(entries: List<String>): String? = DetailPhotoStore.encode(entries)
}
