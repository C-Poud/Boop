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

/** Boop: the weight tracker and Wim Hof history ride in a `.noopbak` beside the database and are staged
 *  for restore; an archive without them stages exactly as before. */
class TrackerBackupTest {
    @get:Rule val tmp = TemporaryFolder()

    private val fakeDb = "SQLite format 3\u0000".toByteArray(Charsets.ISO_8859_1) + ByteArray(64) { 1 }

    private fun zip(vararg entries: Pair<String, ByteArray>): File {
        val f = tmp.newFile("b.noopbak")
        ZipOutputStream(FileOutputStream(f)).use { z ->
            for ((name, bytes) in entries) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
        }
        return f
    }

    @Test fun stagesWeightAndWimHofEntries() {
        val weight = """{"version":1,"entries":[{"day":"2026-12-12","kg":82.4}]}"""
        val wimhof = """{"version":1,"sessions":[{"t":1,"r":[60],"b":30,"p":"NORMAL"}]}"""
        val archive = zip(
            "noop-backup.sqlite" to fakeDb,
            WeightStore.BACKUP_ENTRY_NAME to weight.toByteArray(),
            WimHofStore.BACKUP_ENTRY_NAME to wimhof.toByteArray(),
            "manifest.json" to "{}".toByteArray(),
        )
        val db = File(tmp.root, "db"); val w = File(tmp.root, "w.json"); val h = File(tmp.root, "h.json")
        val result = DataBackup.stageBackupSqlite(archive.inputStream(), DataBackup.peekHeader(archive), db,
            weightDest = w, wimHofDest = h)
        assertEquals(DataBackup.StageResult.OK, result)
        assertTrue(db.readBytes().contentEquals(fakeDb))
        assertEquals(weight, w.readText())
        assertEquals(wimhof, h.readText())
    }

    @Test fun anOlderArchiveWithoutThemWritesNoFiles() {
        val archive = zip("noop-backup.sqlite" to fakeDb, "manifest.json" to "{}".toByteArray())
        val db = File(tmp.root, "db"); val w = File(tmp.root, "w.json"); val h = File(tmp.root, "h.json")
        assertEquals(DataBackup.StageResult.OK,
            DataBackup.stageBackupSqlite(archive.inputStream(), DataBackup.peekHeader(archive), db,
                weightDest = w, wimHofDest = h))
        assertFalse(w.exists())
        assertFalse(h.exists())
    }
}
