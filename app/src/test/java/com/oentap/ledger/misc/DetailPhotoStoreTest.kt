package com.oentap.ledger.misc

import com.oentap.ledger.data.entity.DetailEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailPhotoStoreTest {
    @Test fun detailUsesCurrentImagesBeforeFallingBackToLegacyPhoto() {
        val detail = DetailEntity(photo = "old.jpg")
        assertEquals(listOf("old.jpg"), DetailPhotoStore.readDetail(detail))
        detail.img = "{bad"
        assertEquals(listOf("old.jpg"), DetailPhotoStore.readDetail(detail))
        detail.img = DetailPhotoStore.encode(listOf("lch_1_new.jpg", "content://images/2"))
        assertEquals(listOf("lch_1_new.jpg", "content://images/2"), DetailPhotoStore.readDetail(detail))
    }

    @Test fun readsOriginalLegacyAndObfuscatedPhotoJson() {
        assertEquals(
            listOf("20240101_100000.jpg", "20240102_120000.jpg"),
            DetailPhotoStore.read("""{"s":["20240101_100000.jpg","20240102_120000.jpg"]}""")
        )
        assertEquals(
            listOf("20240101_100000.jpg"),
            DetailPhotoStore.read("""{"f1845s":["20240101_100000.jpg"]}""")
        )
        assertEquals(
            listOf("20240101_100000.jpg", "20240102_120000.jpg"),
            DetailPhotoStore.read("""["20240101_100000.jpg","20240102_120000.jpg"]""")
        )
        assertEquals(listOf("20240101_100000.jpg"), DetailPhotoStore.read("20240101_100000.jpg"))
    }

    @Test fun encodesOriginalObjectShape() {
        assertEquals(
            """{"s":["20240101_100000.jpg","20240102_120000.jpg"]}""",
            DetailPhotoStore.encode(listOf("20240101_100000.jpg", "20240102_120000.jpg"))
        )
        assertNull(DetailPhotoStore.encode(listOf(" ", "")))
    }

    @Test fun toleratesMalformedOrEmptyInput() {
        assertTrue(DetailPhotoStore.read(null).isEmpty())
        assertTrue(DetailPhotoStore.read("null").isEmpty())
        assertTrue(DetailPhotoStore.read("{\"s\":[]}").isEmpty())
        assertTrue(DetailPhotoStore.read("{bad").isEmpty())
    }
}
