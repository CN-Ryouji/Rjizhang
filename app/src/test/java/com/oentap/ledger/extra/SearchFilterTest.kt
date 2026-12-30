package com.oentap.ledger.extra

import com.oentap.ledger.data.entity.DetailEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchFilterTest {
    @Test
    fun savedSubcategoryDoesNotMatchAnUnrelatedParentWithTheSameId() {
        val lunch = DetailEntity(typeId = 1, itemTypeId = 2)
        val subway = DetailEntity(typeId = 2, itemTypeId = 17)
        val rows = listOf(lunch, subway)
        val saved = SavedFilter("午餐", DetailFilter(typeIds = longArrayOf(2)))
        val restored = SavedFilter.listFromJson(SavedFilter.listToJson(listOf(saved))).single()

        assertEquals(listOf(lunch), restored.filter.filter(rows))
        assertEquals(listOf(subway), DetailFilter(categoryIds = longArrayOf(2)).filter(rows))
    }

    @Test
    fun selectionIncludesCategoriesWithoutChildrenAndSelectedGroupItems() {
        val standalone = DetailEntity(typeId = 42, itemTypeId = 0)
        val breakfast = DetailEntity(typeId = 1, itemTypeId = 1)
        val lunch = DetailEntity(typeId = 1, itemTypeId = 2)
        val other = DetailEntity(typeId = 2, itemTypeId = 17)
        val filter = DetailFilter(typeIds = longArrayOf(42, 1, 2))

        assertEquals(listOf(standalone, breakfast, lunch), filter.filter(listOf(standalone, breakfast, lunch, other)))
    }
}
