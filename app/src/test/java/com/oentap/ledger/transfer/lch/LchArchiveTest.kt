package com.oentap.ledger.transfer.lch

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod

class LchArchiveTest {
    @get:Rule val folder = TemporaryFolder()

    // Synthetic two-book LMDB, encrypted with WinZip AES-256 by pyzipper.
    private val encrypted = requireNotNull(javaClass.getResourceAsStream("/ledger.lch")).use { it.readBytes() }
    private fun read(key: CharArray, data: ByteArray = encrypted) =
        LchArchive.read(folder.root, ByteArrayInputStream(data), key)

    @Test fun readsCommittedTreeAndSchemaWithMissingSlots() {
        val key = "ledgerTest".toCharArray()
        val data = read(key)
        assertEquals(5, data.count)
        assertEquals(1, data.deleted)
        assertEquals(2, data.books.size)
        assertEquals("生活账本", data.name(1))
        val food = data.books.getValue(1).first()
        assertEquals(28.5, food.amount("amount"), 0.0)
        assertEquals("番茄牛腩饭", food.text("remark"))
        assertEquals(7L, data.books.getValue(1).last().long("account2Id"))
        assertEquals(64, data.fingerprint.length)
        assertTrue(key.all { it.code == 0 })
        assertEquals(0, folder.root.listFiles()!!.size)
    }

    @Test fun rejectsWrongPasswordCorruptionAndTruncation() {
        assertThrows(ImportProblem::class.java) { read("incorrect".toCharArray()) }
        val damaged = encrypted.copyOf()
        damaged[125] = (damaged[125].toInt() xor 4).toByte()
        assertThrows(ImportProblem::class.java) { read("ledgerTest".toCharArray(), damaged) }
        assertThrows(ImportProblem::class.java) { read(charArrayOf(), encrypted.copyOf(48)) }
        assertEquals(0, folder.root.listFiles()!!.size)
    }

    private fun sampleDatabase(): ByteArray {
        val original = folder.newFile("source.lch").apply { writeBytes(encrypted) }
        return ZipFile(original, "ledgerTest".toCharArray()).use { zip ->
            zip.getInputStream(zip.fileHeaders.single()).use { it.readBytes() }
        }
    }

    @Test fun readsEncryptedLegacyDataEntryWithBackupPassword() {
        val database = sampleDatabase()
        val legacy = folder.newFile("legacy.lch")
        ZipFile(legacy, "ledgerTest".toCharArray()).use { zip ->
            val parameters = ZipParameters().apply {
                fileNameInZip = "v3.6.0_data"
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
            }
            zip.addStream(database.inputStream(), parameters)
        }
        val bytes = legacy.readBytes()
        val problem = assertThrows(ImportProblem::class.java) { read(charArrayOf(), bytes) }
        assertTrue(problem.message.orEmpty().contains("密码"))
        val preview = read("ledgerTest".toCharArray(), bytes)
        assertEquals(5, preview.count)
        assertEquals(read("ledgerTest".toCharArray()).fingerprint, preview.fingerprint)
    }

    private fun archive(database: ByteArray, vararg entries: String) =
        ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip ->
                for (name in entries) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(database)
                    zip.closeEntry()
                }
            }
        }.toByteArray()

    @Test fun rejectsUnrelatedDataAndAmbiguousArchives() {
        val database = sampleDatabase()
        assertThrows(ImportProblem::class.java) { read(charArrayOf(), archive(database, "settings_data")) }
        val multiple = archive(database, "backup/v3.6.0_data", "v4.0.8_db2")
        assertThrows(ImportProblem::class.java) { read(charArrayOf(), multiple) }
    }

    @Test fun acceptsPlainArchiveAndDetectsSameDatabaseAcrossContainers() {
        val plain = archive(sampleDatabase(), "backup/data.mdb")
        val preview = read(charArrayOf(), plain)
        assertEquals(5, preview.count)
        assertEquals(read("ledgerTest".toCharArray()).fingerprint, preview.fingerprint)
        assertEquals(listOf("source.lch"), folder.root.listFiles()!!.map { it.name })
    }
}
