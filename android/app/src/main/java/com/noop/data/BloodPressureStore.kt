package com.noop.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

/** One person whose blood pressure is tracked. [isSelf] marks the wearer ("Me"), which always exists. */
data class BpPerson(
    val id: String,
    val name: String,
    val isSelf: Boolean,
    val sortOrder: Int,
)

/** Where a reading came from. Stored as [raw]. */
enum class BpSource(val raw: String) {
    MANUAL("manual"), PHOTO("photo"), LAB_BOOK("labbook"), CSV("csv");

    companion object {
        fun fromRaw(raw: String?): BpSource = entries.firstOrNull { it.raw == raw } ?: MANUAL
    }
}

/** One cuff reading. [takenAt] is epoch seconds. Arm/position are optional free labels. */
data class BpReading(
    val id: String = UUID.randomUUID().toString(),
    val personId: String,
    val takenAt: Long,
    val systolic: Int,
    val diastolic: Int,
    val pulse: Int? = null,
    val arm: String? = null,
    val position: String? = null,
    val note: String? = null,
    val source: BpSource = BpSource.MANUAL,
)

/**
 * On-device store for the Blood Pressure tracker: people (the wearer plus family members) and their
 * cuff readings.
 *
 * Deliberately a SEPARATE small SQLite file (`noop_bp.db`) rather than new tables in the strap database:
 * the strap database's schema is a cross-platform contract with the Swift app and its migrations are
 * load-bearing, so a feature that only this app has must not move its version. Nothing here leaves the
 * device; family members' readings never feed any score.
 */
class BloodPressureStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE person (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, " +
                "isSelf INTEGER NOT NULL DEFAULT 0, sortOrder INTEGER NOT NULL DEFAULT 0, " +
                "createdAt INTEGER NOT NULL)",
        )
        db.execSQL(
            "CREATE TABLE bp_reading (id TEXT PRIMARY KEY NOT NULL, personId TEXT NOT NULL, " +
                "takenAt INTEGER NOT NULL, systolic INTEGER NOT NULL, diastolic INTEGER NOT NULL, " +
                "pulse INTEGER, arm TEXT, position TEXT, note TEXT, source TEXT NOT NULL, " +
                "createdAt INTEGER NOT NULL)",
        )
        db.execSQL("CREATE INDEX idx_bp_reading_person_time ON bp_reading(personId, takenAt)")
        insertSelf(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 is the only version. Future versions add additive steps here; never drop data.
    }

    private fun insertSelf(db: SQLiteDatabase) {
        val cv = ContentValues().apply {
            put("id", SELF_ID); put("name", "Me"); put("isSelf", 1); put("sortOrder", 0)
            put("createdAt", System.currentTimeMillis() / 1000)
        }
        db.insertWithOnConflict("person", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    // MARK: people

    @Synchronized
    fun people(): List<BpPerson> {
        val db = readableDatabase
        val out = ArrayList<BpPerson>()
        db.rawQuery("SELECT id, name, isSelf, sortOrder FROM person ORDER BY isSelf DESC, sortOrder, name", null).use { c ->
            while (c.moveToNext()) {
                out += BpPerson(c.getString(0), c.getString(1), c.getInt(2) == 1, c.getInt(3))
            }
        }
        if (out.none { it.isSelf }) {
            insertSelf(writableDatabase)
            return people()
        }
        return out
    }

    @Synchronized
    fun addPerson(name: String): BpPerson {
        val clean = name.trim().take(MAX_NAME).ifEmpty { "Family member" }
        val order = (people().maxOfOrNull { it.sortOrder } ?: 0) + 1
        val person = BpPerson(UUID.randomUUID().toString(), clean, false, order)
        writableDatabase.insert("person", null, ContentValues().apply {
            put("id", person.id); put("name", person.name); put("isSelf", 0); put("sortOrder", order)
            put("createdAt", System.currentTimeMillis() / 1000)
        })
        return person
    }

    @Synchronized
    fun renamePerson(id: String, name: String) {
        val clean = name.trim().take(MAX_NAME)
        if (clean.isEmpty()) return
        writableDatabase.update("person", ContentValues().apply { put("name", clean) }, "id = ?", arrayOf(id))
    }

    /** Delete a family member AND their readings in one transaction. The wearer cannot be deleted. */
    @Synchronized
    fun deletePerson(id: String) {
        if (id == SELF_ID) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("bp_reading", "personId = ?", arrayOf(id))
            db.delete("person", "id = ? AND isSelf = 0", arrayOf(id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // MARK: readings

    /** A person's readings, oldest first, optionally bounded to [fromTs, toTs] (epoch seconds, inclusive). */
    @Synchronized
    fun readings(personId: String, fromTs: Long = Long.MIN_VALUE, toTs: Long = Long.MAX_VALUE): List<BpReading> {
        val out = ArrayList<BpReading>()
        readableDatabase.rawQuery(
            "SELECT id, personId, takenAt, systolic, diastolic, pulse, arm, position, note, source " +
                "FROM bp_reading WHERE personId = ? AND takenAt >= ? AND takenAt <= ? ORDER BY takenAt, id",
            arrayOf(personId, fromTs.toString(), toTs.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out += BpReading(
                    id = c.getString(0),
                    personId = c.getString(1),
                    takenAt = c.getLong(2),
                    systolic = c.getInt(3),
                    diastolic = c.getInt(4),
                    pulse = if (c.isNull(5)) null else c.getInt(5),
                    arm = if (c.isNull(6)) null else c.getString(6),
                    position = if (c.isNull(7)) null else c.getString(7),
                    note = if (c.isNull(8)) null else c.getString(8),
                    source = BpSource.fromRaw(c.getString(9)),
                )
            }
        }
        return out
    }

    @Synchronized
    fun latest(personId: String): BpReading? = readings(personId).lastOrNull()

    /** Insert or replace by id. Values are validated by [BpValidation] before reaching here. */
    @Synchronized
    fun upsert(r: BpReading) {
        writableDatabase.insertWithOnConflict("bp_reading", null, ContentValues().apply {
            put("id", r.id); put("personId", r.personId); put("takenAt", r.takenAt)
            put("systolic", r.systolic); put("diastolic", r.diastolic)
            if (r.pulse != null) put("pulse", r.pulse) else putNull("pulse")
            if (r.arm != null) put("arm", r.arm) else putNull("arm")
            if (r.position != null) put("position", r.position) else putNull("position")
            if (r.note != null) put("note", r.note) else putNull("note")
            put("source", r.source.raw)
            put("createdAt", System.currentTimeMillis() / 1000)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Insert many readings, skipping any that duplicate an existing (person, time, sys, dia). */
    @Synchronized
    fun insertAllSkippingDuplicates(rows: List<BpReading>): Int {
        if (rows.isEmpty()) return 0
        val db = writableDatabase
        var added = 0
        db.beginTransaction()
        try {
            for (r in rows) {
                val dup = db.rawQuery(
                    "SELECT 1 FROM bp_reading WHERE personId = ? AND takenAt = ? AND systolic = ? AND diastolic = ? LIMIT 1",
                    arrayOf(r.personId, r.takenAt.toString(), r.systolic.toString(), r.diastolic.toString()),
                ).use { it.moveToFirst() }
                if (dup) continue
                upsert(r)
                added++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return added
    }

    @Synchronized
    fun delete(id: String) {
        writableDatabase.delete("bp_reading", "id = ?", arrayOf(id))
    }

    // MARK: backup (.noopbak entry)

    /** Every person and reading as JSON, the `blood-pressure.json` entry of a `.noopbak`. Null when the
     *  tracker has never been used (only the implicit "Me" and no readings), so such backups stay as before. */
    @Synchronized
    fun exportJson(): String? {
        val people = people()
        val readings = people.flatMap { readings(it.id) }
        if (readings.isEmpty() && people.size <= 1) return null
        val root = org.json.JSONObject().put("version", BACKUP_FORMAT)
        root.put("people", org.json.JSONArray().apply {
            for (p in people) put(org.json.JSONObject().put("id", p.id).put("name", p.name)
                .put("isSelf", p.isSelf).put("sortOrder", p.sortOrder))
        })
        root.put("readings", org.json.JSONArray().apply {
            for (r in readings) put(org.json.JSONObject().apply {
                put("id", r.id); put("personId", r.personId); put("takenAt", r.takenAt)
                put("systolic", r.systolic); put("diastolic", r.diastolic)
                r.pulse?.let { put("pulse", it) }
                r.arm?.let { put("arm", it) }
                r.position?.let { put("position", it) }
                r.note?.let { put("note", it) }
                put("source", r.source.raw)
            })
        })
        return root.toString()
    }

    /**
     * Replace every person and reading with the contents of a backup's `blood-pressure.json`, in ONE
     * transaction: a malformed or newer-format entry changes nothing. Rows that fail validation are
     * skipped rather than failing the restore. Returns the number of readings restored, or null when
     * the entry was rejected.
     */
    @Synchronized
    fun replaceAllFromJson(json: String): Int? {
        val root = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return null
        if (root.optInt("version", -1) !in 1..BACKUP_FORMAT) return null
        val peopleJson = root.optJSONArray("people") ?: return null
        val readingsJson = root.optJSONArray("readings") ?: return null
        val people = ArrayList<BpPerson>()
        for (i in 0 until peopleJson.length()) {
            val o = peopleJson.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
            val self = o.optBoolean("isSelf") || id == SELF_ID
            people += BpPerson(if (self) SELF_ID else id, o.optString("name").take(MAX_NAME).ifBlank { if (self) "Me" else "Family member" },
                self, o.optInt("sortOrder"))
        }
        val ids = people.map { it.id }.toSet() + SELF_ID
        val rows = ArrayList<BpReading>()
        for (i in 0 until readingsJson.length()) {
            val o = readingsJson.optJSONObject(i) ?: continue
            val personId = o.optString("personId")
            if (personId !in ids) continue
            val sys = if (o.has("systolic")) o.optInt("systolic") else null
            val dia = if (o.has("diastolic")) o.optInt("diastolic") else null
            val pul = if (o.has("pulse") && !o.isNull("pulse")) o.optInt("pulse") else null
            if (BpValidation.problem(sys, dia, pul) != null) continue
            fun str(k: String) = if (o.has(k) && !o.isNull(k)) o.optString(k).take(200) else null
            rows += BpReading(
                id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                personId = personId, takenAt = o.optLong("takenAt"), systolic = sys!!, diastolic = dia!!,
                pulse = pul, arm = str("arm"), position = str("position"), note = str("note"),
                source = BpSource.fromRaw(str("source")),
            )
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("bp_reading", null, null)
            db.delete("person", null, null)
            insertSelf(db)
            for (p in people) {
                db.insertWithOnConflict("person", null, ContentValues().apply {
                    put("id", p.id); put("name", p.name); put("isSelf", if (p.isSelf) 1 else 0)
                    put("sortOrder", p.sortOrder); put("createdAt", System.currentTimeMillis() / 1000)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            for (r in rows) upsert(r)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return rows.size
    }

    companion object {
        const val DB_NAME = "noop_bp.db"
        private const val DB_VERSION = 1
        const val SELF_ID = "self"
        /** Name of the tracker's entry inside a `.noopbak` archive. Android-only; other importers skip it. */
        const val BACKUP_ENTRY_NAME = "blood-pressure.json"
        private const val BACKUP_FORMAT = 1
        private const val MAX_NAME = 40

        @Volatile private var instance: BloodPressureStore? = null

        fun get(context: Context): BloodPressureStore =
            instance ?: synchronized(this) {
                instance ?: BloodPressureStore(context).also { instance = it }
            }
    }
}

/** Plausibility limits shared by manual entry, photo reading and CSV import. */
object BpValidation {
    val SYSTOLIC = 60..260
    val DIASTOLIC = 30..160
    val PULSE = 30..220

    /** Null when the pair is valid, else a short reason for the user. */
    fun problem(systolic: Int?, diastolic: Int?, pulse: Int?): String? = when {
        systolic == null -> "Enter the top (systolic) number."
        diastolic == null -> "Enter the bottom (diastolic) number."
        systolic !in SYSTOLIC -> "Systolic should be between ${SYSTOLIC.first} and ${SYSTOLIC.last}."
        diastolic !in DIASTOLIC -> "Diastolic should be between ${DIASTOLIC.first} and ${DIASTOLIC.last}."
        systolic <= diastolic -> "Systolic (top) should be higher than diastolic (bottom)."
        pulse != null && pulse !in PULSE -> "Pulse should be between ${PULSE.first} and ${PULSE.last}."
        else -> null
    }
}