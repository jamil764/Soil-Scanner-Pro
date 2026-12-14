package com.soilscannerpro.model

import java.text.SimpleDateFormat
import java.util.*

data class SoilReading(
    val id: Long = System.currentTimeMillis(),
    val timestamp: Long = System.currentTimeMillis(),
    val location: String = "",           // Sampling name
    val temperature: Float = 0f,         // °C
    val moisture: Float = 0f,            // % (Mass/Gravimetric)
    val moistureRelative: Float = 0f,    // % (Relative/Volumetric)
    val ec: Float = 0f,                  // µS/cm
    val ph: Float = 0f,
    val nitrogen: Float = 0f,            // mg/kg
    val phosphorus: Float = 0f,          // mg/kg
    val potassium: Float = 0f,           // mg/kg
    val fertilityIndex: Float = 0f       // mg/kg
) {
    fun formattedDate(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        return sdf.format(Date(timestamp))
    }

    fun toCsvRow(): String =
        "${formattedDate()},$location,$temperature,$moisture,$moistureRelative,$ec,$ph,$nitrogen,$phosphorus,$potassium,$fertilityIndex"

    companion object {
        const val CSV_HEADER =
            "Date,SamplingName,Temperature(°C),Moisture_Mass(%),Moisture_Relative(%),EC(µS/cm),pH,Nitrogen(mg/kg),Phosphorus(mg/kg),Potassium(mg/kg),FertilityIndex(mg/kg)"
    }
}
