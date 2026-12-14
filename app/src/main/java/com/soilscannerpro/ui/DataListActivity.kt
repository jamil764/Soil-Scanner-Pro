package com.soilscannerpro.ui

import android.os.Bundle
import android.os.Environment
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.soilscannerpro.R
import com.soilscannerpro.data.SoilDatabase
import com.soilscannerpro.databinding.ActivityDataListBinding
import com.soilscannerpro.model.SoilReading
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class DataListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDataListBinding
    private lateinit var db: SoilDatabase
    private lateinit var adapter: SoilReadingAdapter
    private val readings = mutableListOf<SoilReading>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDataListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = SoilDatabase(this)
        adapter = SoilReadingAdapter(readings) { reading -> confirmDelete(reading) }

        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter

        binding.btnBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.btnExport.setOnClickListener { exportToCsv() }
        binding.btnClearAll.setOnClickListener { confirmClearAll() }
        binding.btnTimeFilter.setOnClickListener {
            Toast.makeText(this, "Filter by: All / Today / This Week / This Month", Toast.LENGTH_SHORT).show()
        }

        loadData()
    }

    private fun loadData() {
        readings.clear()
        readings.addAll(db.getAllReadings())
        adapter.notifyDataSetChanged()
        val count = readings.size
        binding.tvRecordCount.text = "$count Sampling Records"
        binding.layoutEmpty.visibility = if (count == 0) View.VISIBLE else View.GONE
        binding.recyclerView.visibility = if (count == 0) View.GONE else View.VISIBLE
    }

    private fun confirmDelete(reading: SoilReading) {
        AlertDialog.Builder(this)
            .setTitle("Delete")
            .setMessage("Delete this sampling record?")
            .setPositiveButton("Delete") { _, _ ->
                db.deleteReading(reading.id)
                loadData()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmClearAll() {
        if (readings.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Clear All")
            .setMessage("Delete all ${readings.size} sampling records?")
            .setPositiveButton("Clear All") { _, _ ->
                db.deleteAll()
                loadData()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun exportToCsv() {
        if (readings.isEmpty()) {
            Toast.makeText(this, getString(R.string.no_saved_data), Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val sdf = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
            val fileName = "soil_data_${sdf.format(Date())}.csv"
            val dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: filesDir
            val file = File(dir, fileName)
            file.bufferedWriter().use { w ->
                w.write(SoilReading.CSV_HEADER); w.newLine()
                readings.forEach { r -> w.write(r.toCsvRow()); w.newLine() }
            }
            Toast.makeText(this, "Exported: ${file.absolutePath}", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
