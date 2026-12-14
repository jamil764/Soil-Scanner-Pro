package com.soilscannerpro.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.textfield.TextInputEditText
import com.soilscannerpro.R
import com.soilscannerpro.data.SoilDatabase
import com.soilscannerpro.databinding.ActivityMainBinding
import com.soilscannerpro.model.SoilReading
import com.soilscannerpro.usb.UsbSensorManager

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var usbManager: UsbSensorManager
    private lateinit var db: SoilDatabase
    private var currentReading: SoilReading? = null
    private var isConnected = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = SoilDatabase(this)
        usbManager = UsbSensorManager(this)
        usbManager.registerReceiver()

        setupUsbCallbacks()

        binding.btnConnect.setOnClickListener {
            if (isConnected) {
                usbManager.disconnect()
                isConnected = false
                setDisconnected("Disconnected")
                clearReadings()
            } else {
                binding.tvStatus.text = "Searching for USB sensor…"
                usbManager.connectToSensor()
            }
        }

        binding.btnSave.setOnClickListener {
            val r = currentReading
            if (r == null) {
                Toast.makeText(this, "Connect sensor first to get readings", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            showSaveDialog(r)
        }

        binding.btnViewData.setOnClickListener {
            startActivity(Intent(this, DataListActivity::class.java))
        }

        // Try auto-connect on launch
        usbManager.connectToSensor()
    }

    private fun setupUsbCallbacks() {
        usbManager.onConnected = {
            runOnUiThread {
                isConnected = true
                binding.statusBar.setBackgroundColor(Color.parseColor("#388E3C"))
                binding.tvStatus.text = getString(R.string.device_connected)
                binding.btnConnect.text = "DISCONNECT"
            }
        }
        usbManager.onDisconnected = {
            runOnUiThread {
                isConnected = false
                setDisconnected(getString(R.string.device_disconnected))
                clearReadings()
            }
        }
        usbManager.onDataReceived = { reading ->
            currentReading = reading
            updateUI(reading)
        }
        usbManager.onError = { msg ->
            runOnUiThread { setDisconnected(msg) }
        }
    }

    private fun setDisconnected(msg: String) {
        binding.statusBar.setBackgroundColor(Color.parseColor("#D32F2F"))
        binding.tvStatus.text = msg
        binding.btnConnect.text = "CONNECT"
    }

    private fun showSaveDialog(reading: SoilReading) {
        val input = TextInputEditText(this).apply {
            hint = getString(R.string.enter_sampling_name)
            setPadding(48, 32, 48, 32)
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.sampling_name))
            .setView(input)
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                val name = input.text?.toString()?.trim() ?: ""
                val toSave = reading.copy(
                    location = name,
                    timestamp = System.currentTimeMillis(),
                    id = System.currentTimeMillis()
                )
                db.insertReading(toSave)
                Toast.makeText(this, getString(R.string.data_saved), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun updateUI(r: SoilReading) {
        runOnUiThread {
            binding.tvTemp.text = "%.1f".format(r.temperature)
            binding.tvMoisture.text = "%.1f".format(r.moisture)
            binding.tvEC.text = "%.0f".format(r.ec)
            binding.tvPH.text = "%.1f".format(r.ph)
            binding.tvNitrogen.text = "%.0f".format(r.nitrogen)
            binding.tvPhosphorus.text = "%.0f".format(r.phosphorus)
            binding.tvPotassium.text = "%.0f".format(r.potassium)
            binding.tvFertility.text = "%.0f".format(r.fertilityIndex)
        }
    }

    private fun clearReadings() {
        currentReading = null
        listOf(binding.tvTemp, binding.tvMoisture, binding.tvEC, binding.tvPH,
            binding.tvNitrogen, binding.tvPhosphorus, binding.tvPotassium, binding.tvFertility)
            .forEach { it.text = "--" }
    }

    override fun onDestroy() {
        super.onDestroy()
        usbManager.unregisterReceiver()
        usbManager.disconnect()
    }
}
