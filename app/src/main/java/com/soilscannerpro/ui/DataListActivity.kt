package com.soilscannerpro.ui

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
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
import java.io.FileOutputStream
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

        binding.btnExport.setOnClickListener {
            showExportOptions()
        }

        binding.btnClearAll.setOnClickListener { confirmClearAll() }
        binding.btnTimeFilter.setOnClickListener {
            Toast.makeText(this, "Filter: All / Today / This Week / This Month", Toast.LENGTH_SHORT).show()
        }

        loadData()
    }

    private fun showExportOptions() {
        if (readings.isEmpty()) {
            Toast.makeText(this, getString(R.string.no_saved_data), Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Export Data")
            .setItems(arrayOf("Export as CSV", "Export as PDF")) { _, which ->
                if (which == 0) exportToCsv() else exportToPdf()
            }
            .show()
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
        try {
            val sdf = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
            val fileName = "soil_data_${sdf.format(Date())}.csv"
            val dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: filesDir
            val file = File(dir, fileName)
            file.bufferedWriter().use { w ->
                w.write(SoilReading.CSV_HEADER); w.newLine()
                readings.forEach { r -> w.write(r.toCsvRow()); w.newLine() }
            }
            Toast.makeText(this, "CSV exported:\n${file.absolutePath}", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun exportToPdf() {
        try {
            val sdf = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
            val dateSdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            val fileName = "soil_report_${sdf.format(Date())}.pdf"
            val dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: filesDir
            val file = File(dir, fileName)

            val pdfDocument = PdfDocument()
            val pageWidth = 595  // A4 width in points
            val pageHeight = 842 // A4 height in points
            val margin = 40f
            val lineHeight = 20f

            var pageNum = 1
            var yPos = margin + 60f
            var pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()
            var page = pdfDocument.startPage(pageInfo)
            var canvas = page.canvas

            fun newPage() {
                pdfDocument.finishPage(page)
                pageNum++
                yPos = margin + 20f
                pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()
                page = pdfDocument.startPage(pageInfo)
                canvas = page.canvas
            }

            fun checkNewPage() {
                if (yPos > pageHeight - margin - 60f) newPage()
            }

            // Header
            val titlePaint = Paint().apply {
                color = Color.rgb(26, 35, 126)
                textSize = 20f
                isFakeBoldText = true
            }
            val headerPaint = Paint().apply {
                color = Color.rgb(26, 35, 126)
                textSize = 13f
                isFakeBoldText = true
            }
            val normalPaint = Paint().apply {
                color = Color.BLACK
                textSize = 11f
            }
            val smallPaint = Paint().apply {
                color = Color.GRAY
                textSize = 10f
            }
            val linePaint = Paint().apply {
                color = Color.LTGRAY
                strokeWidth = 1f
            }

            // Title
            canvas.drawText("Soil Scanner Pro", margin, margin + 25f, titlePaint)
            canvas.drawText("Multi-Parameter Soil Analysis Report", margin, margin + 42f, headerPaint)
            canvas.drawText("Generated: ${dateSdf.format(Date())}    Total Records: ${readings.size}",
                margin, margin + 56f, smallPaint)
            canvas.drawLine(margin, margin + 62f, pageWidth - margin, margin + 62f, linePaint)
            yPos = margin + 80f

            // Records
            readings.forEachIndexed { index, r ->
                checkNewPage()

                // Record header
                val recPaint = Paint().apply {
                    color = Color.rgb(26, 35, 126)
                    textSize = 12f
                    isFakeBoldText = true
                }
                canvas.drawText("Record ${index + 1}: ${r.location.ifEmpty { "—" }}", margin, yPos, recPaint)
                yPos += lineHeight - 4f
                canvas.drawText(r.formattedDate(), margin, yPos, smallPaint)
                yPos += lineHeight

                // Parameters in 2 columns
                val colW = (pageWidth - 2 * margin) / 2f
                val params = listOf(
                    "Temperature" to "%.1f °C".format(r.temperature),
                    "Moisture (Mass)" to "%.1f %%".format(r.moisture),
                    "EC" to "%.0f µS/cm".format(r.ec),
                    "pH" to "%.1f".format(r.ph),
                    "Nitrogen (N)" to "%.0f mg/kg".format(r.nitrogen),
                    "Phosphorus (P)" to "%.0f mg/kg".format(r.phosphorus),
                    "Potassium (K)" to "%.0f mg/kg".format(r.potassium),
                    "Fertility Index" to "%.0f mg/kg".format(r.fertilityIndex)
                )

                params.chunked(2).forEach { pair ->
                    checkNewPage()
                    pair.forEachIndexed { col, (label, value) ->
                        val x = margin + col * colW
                        canvas.drawText("$label: $value", x, yPos, normalPaint)
                    }
                    yPos += lineHeight - 2f
                }

                yPos += 6f
                canvas.drawLine(margin, yPos, pageWidth - margin, yPos, linePaint)
                yPos += 10f
            }

            pdfDocument.finishPage(page)

            FileOutputStream(file).use { pdfDocument.writeTo(it) }
            pdfDocument.close()

            Toast.makeText(this, "PDF exported:\n${file.absolutePath}", Toast.LENGTH_LONG).show()

            // Share the PDF
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this,
                "${packageName}.fileprovider",
                file
            )
            val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(android.content.Intent.createChooser(shareIntent, "Share PDF Report"))

        } catch (e: Exception) {
            Toast.makeText(this, "PDF export failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
