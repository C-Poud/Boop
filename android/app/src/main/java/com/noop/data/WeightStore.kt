package com.noop.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** One day's weigh-in. [day] is the local date "YYYY-MM-DD"; [kg] is always stored in kilograms. */
data class WeightEntry(
    val day: String,
    val kg: Double,
    val note: String? = null,
)

/** The wearer's weight goal. [startKg]/[startDay] anchor the progress bar; null until a goal is set. */
data class WeightGoal(
    val targetKg: Double,
    val startKg: Double,
    val startDay: String,
)

/**
 * On-device store for the daily weight tracker: at most ONE weigh-in per local day (logging again the
 * same day replaces it), plus the wearer's goal.
 *
 * A SEPARATE small SQLite file (`noop_weight.db`), like [BloodPressureStore]: the strap database's
 * schema is a cross-platform contract whose migrations are load-bearing, so an Android-only feature
 * must not move its version. Nothing here leaves the device.
 */
class WeightStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE weight_entry (day TEXT PRIMARY KEY NOT NULL, kg REAL NOT NULL, note TEXT, " +
                "updatedAt INTEGER NOT NULL)",
        )
        db.execSQL(
            "CREATE TABLE weight_goal (id INTEGER PRIMARY KEY CHECK (id = 1), targetKg REAL NOT NULL, " +
                "startKg REAL NOT NULL, startDay TEXT NOT NULL)",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 is the only version. Future versions add additive steps here; never drop data.
    }

    /** Every weigh-in, oldest first. */
    @Synchronized
    fun entries(): List<WeightEntry> {
        val out = ArrayList<WeightEntry>()
        readableDatabase.rawQuery("SELECT day, kg, note FROM weight_entry ORDER BY day", null).use { c ->
            while (c.moveToNext()) {
                out += WeightEntry(c.getString(0), c.getDouble(1), if (c.isNull(2)) null else c.getString(2))
            }
        }
        return out
    }

    @Synchronized
    fun latest(): WeightEntry? = readableDatabase.rawQuery(
        "SELECT day, kg, note FROM weight_entry ORDER BY day DESC LIMIT 1", null,
    ).use { c -> if (c.moveToFirst()) WeightEntry(c.getString(0), c.getDouble(1), if (c.isNull(2)) null else c.getString(2)) else null }

    /** Log (or replace) the weigh-in for [entry.day]. The value is validated by [WeightValidation] first. */
    @Synchronized
    fun log(entry: WeightEntry) {
        writableDatabase.insertWithOnConflict("weight_entry", null, ContentValues().apply {
            put("day", entry.day)
            put("kg", entry.kg)
            if (entry.note.isNullOrBlank()) putNull("note") else put("note", entry.note.take(MAX_NOTE))
            put("updatedAt", System.currentTimeMillis() / 1000)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun delete(day: String) {
        writableDatabase.delete("weight_entry", "day = ?", arrayOf(day))
    }

    @Synchronized
    fun goal(): WeightGoal? = readableDatabase.rawQuery(
        "SELECT targetKg, startKg, startDay FROM weight_goal WHERE id = 1", null,
    ).use { c -> if (c.moveToFirst()) WeightGoal(c.getDouble(0), c.getDouble(1), c.getString(2)) else null }

    @Synchronized
    fun setGoal(goal: WeightGoal?) {
        val db = writableDatabase
        if (goal == null) {
            db.delete("weight_goal", null, null)
            return
        }
        db.insertWithOnConflict("weight_goal", null, ContentValues().apply {
            put("id", 1); put("targetKg", goal.targetKg); put("startKg", goal.startKg); put("startDay", goal.startDay)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // MARK: backup (.noopbak entry)

    /** Every weigh-in plus the goal as JSON, the `weight.json` entry of a `.noopbak`. Null when unused. */
    @Synchronized
    fun exportJson(): String? {
        val entries = entries()
        val goal = goal()
        if (entries.isEmpty() && goal == null) return null
        val root = org.json.JSONObject().put("version", BACKUP_FORMAT)
        root.put("entries", org.json.JSONArray().apply {
            for (e in entries) put(org.json.JSONObject().apply {
                put("day", e.day); put("kg", e.kg); e.note?.let { put("note", it) }
            })
        })
        if (goal != null) {
            root.put("goal", org.json.JSONObject().put("targetKg", goal.targetKg)
                .put("startKg", goal.startKg).put("startDay", goal.startDay))
        }
        return root.toString()
    }

    /**
     * Replace every weigh-in and the goal with a backup's `weight.json`, in ONE transaction: a malformed
     * or newer-format entry changes nothing; individual bad rows are skipped. Returns the number of
     * weigh-ins restored, or null when the entry was rejected.
     */
    @Synchronized
    fun replaceAllFromJson(json: String): Int? {
        val root = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return null
        if (root.optInt("version", -1) !in 1..BACKUP_FORMAT) return null
        val arr = root.optJSONArray("entries") ?: return null
        val rows = ArrayList<WeightEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val day = o.optString("day")
            val kg = o.optDouble("kg", Double.NaN)
            if (!WeightValidation.isDay(day) || WeightValidation.problemKg(kg) != null) continue
            rows += WeightEntry(day, kg, if (o.has("note") && !o.isNull("note")) o.optString("note") else null)
        }
        val goal = root.optJSONObject("goal")?.let { g ->
            val t = g.optDouble("targetKg", Double.NaN)
            val s = g.optDouble("startKg", Double.NaN)
            val d = g.optString("startDay")
            if (WeightValidation.problemKg(t) == null && WeightValidation.problemKg(s) == null && WeightValidation.isDay(d)) {
                WeightGoal(t, s, d)
            } else null
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("weight_entry", null, null)
            db.delete("weight_goal", null, null)
            for (r in rows) log(r)
            if (goal != null) setGoal(goal)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return rows.size
    }

    companion object {
        const val DB_NAME = "noop_weight.db"
        private const val DB_VERSION = 1
        /** Name of the tracker's entry inside a `.noopbak` archive. Android-only; other importers skip it. */
        const val BACKUP_ENTRY_NAME = "weight.json"
        private const val BACKUP_FORMAT = 1
        private const val MAX_NOTE = 200

        @Volatile private var instance: WeightStore? = null

        fun get(context: Context): WeightStore =
            instance ?: synchronized(this) {
                instance ?: WeightStore(context).also { instance = it }
            }
    }
}

/** Plausibility limits for a weigh-in, shared by entry and restore. Kilograms. */
object WeightValidation {
    const val MIN_KG = 25.0
    const val MAX_KG = 350.0

    /** Null when [kg] is a plausible body weight, else a short reason for the user. */
    fun problemKg(kg: Double?): String? = when {
        kg == null || kg.isNaN() -> "Enter your weight."
        kg < MIN_KG || kg > MAX_KG -> "That weight looks off. Check the number and the unit."
        else -> null
    }

    private val DAY = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    fun isDay(s: String?): Boolean = s != null && DAY.matches(s)
}
