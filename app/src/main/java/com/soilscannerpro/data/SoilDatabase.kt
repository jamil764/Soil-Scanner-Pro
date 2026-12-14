package com.soilscannerpro.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.soilscannerpro.model.SoilReading

class SoilDatabase(context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    companion object {
        private const val DATABASE_NAME = "soil_scanner.db"
        private const val DATABASE_VERSION = 2
        private const val TABLE = "readings"
        private const val COL_ID = "id"
        private const val COL_TIMESTAMP = "timestamp"
        private const val COL_LOCATION = "location"
        private const val COL_TEMP = "temperature"
        private const val COL_MOISTURE = "moisture"
        private const val COL_MOISTURE_REL = "moisture_relative"
        private const val COL_EC = "ec"
        private const val COL_PH = "ph"
        private const val COL_N = "nitrogen"
        private const val COL_P = "phosphorus"
        private const val COL_K = "potassium"
        private const val COL_FERTILITY = "fertility_index"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE $TABLE (
                $COL_ID INTEGER PRIMARY KEY,
                $COL_TIMESTAMP INTEGER,
                $COL_LOCATION TEXT,
                $COL_TEMP REAL,
                $COL_MOISTURE REAL,
                $COL_MOISTURE_REL REAL,
                $COL_EC REAL,
                $COL_PH REAL,
                $COL_N REAL,
                $COL_P REAL,
                $COL_K REAL,
                $COL_FERTILITY REAL
            )
        """.trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE")
        onCreate(db)
    }

    fun insertReading(reading: SoilReading): Long {
        val db = writableDatabase
        val values = ContentValues().apply {
            put(COL_ID, reading.id)
            put(COL_TIMESTAMP, reading.timestamp)
            put(COL_LOCATION, reading.location)
            put(COL_TEMP, reading.temperature)
            put(COL_MOISTURE, reading.moisture)
            put(COL_MOISTURE_REL, reading.moistureRelative)
            put(COL_EC, reading.ec)
            put(COL_PH, reading.ph)
            put(COL_N, reading.nitrogen)
            put(COL_P, reading.phosphorus)
            put(COL_K, reading.potassium)
            put(COL_FERTILITY, reading.fertilityIndex)
        }
        return db.insert(TABLE, null, values)
    }

    fun getAllReadings(): List<SoilReading> {
        val readings = mutableListOf<SoilReading>()
        val db = readableDatabase
        val cursor = db.query(TABLE, null, null, null, null, null, "$COL_TIMESTAMP DESC")
        cursor.use {
            while (it.moveToNext()) {
                readings.add(
                    SoilReading(
                        id = it.getLong(it.getColumnIndexOrThrow(COL_ID)),
                        timestamp = it.getLong(it.getColumnIndexOrThrow(COL_TIMESTAMP)),
                        location = it.getString(it.getColumnIndexOrThrow(COL_LOCATION)) ?: "",
                        temperature = it.getFloat(it.getColumnIndexOrThrow(COL_TEMP)),
                        moisture = it.getFloat(it.getColumnIndexOrThrow(COL_MOISTURE)),
                        moistureRelative = it.getFloat(it.getColumnIndexOrThrow(COL_MOISTURE_REL)),
                        ec = it.getFloat(it.getColumnIndexOrThrow(COL_EC)),
                        ph = it.getFloat(it.getColumnIndexOrThrow(COL_PH)),
                        nitrogen = it.getFloat(it.getColumnIndexOrThrow(COL_N)),
                        phosphorus = it.getFloat(it.getColumnIndexOrThrow(COL_P)),
                        potassium = it.getFloat(it.getColumnIndexOrThrow(COL_K)),
                        fertilityIndex = it.getFloat(it.getColumnIndexOrThrow(COL_FERTILITY))
                    )
                )
            }
        }
        return readings
    }

    fun deleteReading(id: Long) {
        writableDatabase.delete(TABLE, "$COL_ID = ?", arrayOf(id.toString()))
    }

    fun deleteAll() {
        writableDatabase.delete(TABLE, null, null)
    }
}
