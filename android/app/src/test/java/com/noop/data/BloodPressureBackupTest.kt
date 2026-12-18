package com.noop.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The Blood Pressure entry rides in a `.noopbak` beside the strap database without changing how the
 *  database itself is staged, and archives without it stage exactly as before. */
class BloodPressureBackupTest {
    @get:Rule val tmp = TemporaryFolder()

    private val fakeDb = "SQLite format 3\u0000".toByteArray(Charsets.ISO_8859_1) + ByteArray(64) { 1 }

    private fun zip(vararg entries: Pair<String, ByteArray>): File {
        val f = tmp.newFile("b.noopbak")
        ZipOutputStream(FileOutputStream(f)).use { z ->
            for ((name, bytes) in entries) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
        }
        return f
    }

    @Test fun stagesTheBloodPressureEntryAlongsideDbAndSettings() {
        val bp = """{"version":1,"people":[],"readings":[]}"""
        val archive = zip(
            "noop-backup.sqlite" to fakeDb,
            "settings.json" to """{"profile.age":30}""".toByteArray(),
            BloodPressureStore.BACKUP_ENTRY_NAME to bp.toByteArray(),
            "manifest.json" to "{}".toByteArray(),
        )
        val db = File(tmp.root, "db"); val settings = File(tmp.root, "s.json"); val bpOut = File(tmp.root, "bp.json")
        val result = DataBackup.stageBackupSqlite(archive.inputStream(), DataBackup.peekHeader(archive), db, settings,
            bloodPressureDest = bpOut)
        assertEquals(DataBackup.StageResult.OK, result)
        assertTrue(db.readBytes().contentEquals(fakeDb))
        assertTrue(settings.exists())
        assertEquals(bp, bpOut.readText())
    }

    @Test fun anArchiveWithoutTheEntryStagesAsBeforeAndWritesNoFile() {
        val archive = zip("noop-backup.sqlite" to fakeDb, "manifest.json" to "{}".toByteArray())
        val db = File(tmp.root, "db"); val bpOut = File(tmp.root, "bp.json")
        val result = DataBackup.stageBackupSqlite(archive.inputStream(), DataBackup.peekHeader(archive), db,
            bloodPressureDest = bpOut)
        assertEquals(DataBackup.StageResult.OK, result)
        assertFalse(bpOut.exists())
    }

    @Test fun theEntryIsIgnoredWhenNoDestinationIsGiven() {
        val archive = zip("noop-backup.sqlite" to fakeDb, BloodPressureStore.BACKUP_ENTRY_NAME to "{}".toByteArray())
        val db = File(tmp.root, "db")
        assertEquals(DataBackup.StageResult.OK,
            DataBackup.stageBackupSqlite(archive.inputStream(), DataBackup.peekHeader(archive), db))
    }
}