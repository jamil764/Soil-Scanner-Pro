package com.soilscannerpro.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.soilscannerpro.R
import com.soilscannerpro.model.SoilReading

class SoilReadingAdapter(
    private val readings: List<SoilReading>,
    private val onDelete: (SoilReading) -> Unit
) : RecyclerView.Adapter<SoilReadingAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvDate: TextView = view.findViewById(R.id.tvDate)
        val tvLocation: TextView = view.findViewById(R.id.tvLocation)
        val tvTemp: TextView = view.findViewById(R.id.tvTemp)
        val tvMoisture: TextView = view.findViewById(R.id.tvMoisture)
        val tvMoistureRel: TextView = view.findViewById(R.id.tvMoistureRel)
        val tvEC: TextView = view.findViewById(R.id.tvEC)
        val tvPH: TextView = view.findViewById(R.id.tvPH)
        val tvN: TextView = view.findViewById(R.id.tvN)
        val tvP: TextView = view.findViewById(R.id.tvP)
        val tvK: TextView = view.findViewById(R.id.tvK)
        val tvFertility: TextView = view.findViewById(R.id.tvFertility)
        val btnDelete: TextView = view.findViewById(R.id.btnDelete)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_soil_reading, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val r = readings[position]
        holder.tvDate.text = "Sampling Time: ${r.formattedDate()}"
        holder.tvLocation.text = "Sampling Name: ${if (r.location.isNotEmpty()) r.location else "-"}"
        holder.tvTemp.text = "Temp: %.1f°C".format(r.temperature)
        holder.tvMoisture.text = "Moisture(Mass): %.1f%%".format(r.moisture)
        holder.tvMoistureRel.text = "Moisture(Relative): %.1f%%".format(r.moistureRelative)
        holder.tvEC.text = "EC: %.0fµS/cm".format(r.ec)
        holder.tvPH.text = "PH: %.1f".format(r.ph)
        holder.tvN.text = "Nitrogen: %.0fmg/kg".format(r.nitrogen)
        holder.tvP.text = "Phosphorus: %.0fmg/kg".format(r.phosphorus)
        holder.tvK.text = "Potassium: %.0fmg/kg".format(r.potassium)
        holder.tvFertility.text = "Fertility: %.0fmg/kg".format(r.fertilityIndex)
        holder.btnDelete.setOnClickListener { onDelete(r) }
    }

    override fun getItemCount() = readings.size
}
