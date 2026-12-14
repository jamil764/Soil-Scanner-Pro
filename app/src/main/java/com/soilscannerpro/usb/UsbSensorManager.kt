package com.soilscannerpro.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.*
import android.os.Build
import com.soilscannerpro.model.SoilReading
import kotlinx.coroutines.*
import java.nio.ByteBuffer

/**
 * USB OTG Soil Sensor Manager
 *
 * Most Chinese 7-in-1 / 8-in-1 soil sensors use a simple RS485/serial protocol
 * over USB with the following Modbus RTU query:
 *   01 03 00 00 00 08 44 0C
 * Response: 01 03 10 [16 bytes of data] [CRC]
 *
 * Each parameter is a 16-bit big-endian integer (2 bytes):
 *   Bytes 0-1:  Moisture     × 0.1  → %
 *   Bytes 2-3:  Temperature  × 0.1  → °C
 *   Bytes 4-5:  EC           × 1    → µS/cm
 *   Bytes 6-7:  pH           × 0.1
 *   Bytes 8-9:  Nitrogen     × 1    → mg/kg
 *   Bytes 10-11: Phosphorus  × 1    → mg/kg
 *   Bytes 12-13: Potassium   × 1    → mg/kg
 *   Bytes 14-15: FertilityIndex × 1 → mg/kg
 *
 * NOTE: If your sensor uses a different protocol, update QUERY_COMMAND and
 * parseResponse() accordingly. Contact your sensor manufacturer for exact protocol.
 */
class UsbSensorManager(private val context: Context) {

    companion object {
        private const val ACTION_USB_PERMISSION = "com.soilscannerpro.USB_PERMISSION"
        private val QUERY_COMMAND = byteArrayOf(
            0x01, 0x03, 0x00, 0x00, 0x00, 0x08, 0x44.toByte(), 0x0C
        )
        private const val BAUD_RATE = 9600
        private const val RESPONSE_LENGTH = 21 // 01 03 10 + 16 data bytes + 2 CRC
        private const val READ_TIMEOUT = 3000
        private const val WRITE_TIMEOUT = 1000
    }

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private var usbDevice: UsbDevice? = null
    private var usbConnection: UsbDeviceConnection? = null
    private var usbInterface: UsbInterface? = null
    private var endpointIn: UsbEndpoint? = null
    private var endpointOut: UsbEndpoint? = null

    var onConnected: (() -> Unit)? = null
    var onDisconnected: (() -> Unit)? = null
    var onDataReceived: ((SoilReading) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    private var isPolling = false
    private var pollingJob: Job? = null

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    else @Suppress("DEPRECATION")
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)

                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        device?.let { openDevice(it) }
                    } else {
                        onError?.invoke("USB permission denied")
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    disconnect()
                    onDisconnected?.invoke()
                }
            }
        }
    }

    fun registerReceiver() {
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(usbReceiver, filter)
        }
    }

    fun unregisterReceiver() {
        try { context.unregisterReceiver(usbReceiver) } catch (_: Exception) {}
    }

    fun connectToSensor() {
        val deviceList = usbManager.deviceList
        if (deviceList.isEmpty()) {
            onError?.invoke("No USB device found. Connect sensor via OTG cable.")
            return
        }
        // Take first available device (soil sensors typically show as single device)
        val device = deviceList.values.first()
        usbDevice = device

        if (usbManager.hasPermission(device)) {
            openDevice(device)
        } else {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                PendingIntent.FLAG_MUTABLE else 0
            val permIntent = PendingIntent.getBroadcast(
                context, 0, Intent(ACTION_USB_PERMISSION), flags
            )
            usbManager.requestPermission(device, permIntent)
        }
    }

    private fun openDevice(device: UsbDevice) {
        // Find the right interface and endpoints
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            var epIn: UsbEndpoint? = null
            var epOut: UsbEndpoint? = null
            for (j in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(j)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) epIn = ep
                    else epOut = ep
                }
            }
            if (epIn != null && epOut != null) {
                usbInterface = intf
                endpointIn = epIn
                endpointOut = epOut
                break
            }
        }

        if (usbInterface == null) {
            onError?.invoke("Could not find USB endpoints. Sensor may not be compatible.")
            return
        }

        val connection = usbManager.openDevice(device)
        if (connection == null) {
            onError?.invoke("Could not open USB device.")
            return
        }

        if (!connection.claimInterface(usbInterface, true)) {
            onError?.invoke("Could not claim USB interface.")
            connection.close()
            return
        }

        usbConnection = connection
        onConnected?.invoke()
        startPolling()
    }

    private fun startPolling() {
        isPolling = true
        pollingJob = CoroutineScope(Dispatchers.IO).launch {
            while (isPolling) {
                try {
                    val reading = queryReading()
                    if (reading != null) {
                        withContext(Dispatchers.Main) {
                            onDataReceived?.invoke(reading)
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        onError?.invoke("Read error: ${e.message}")
                    }
                }
                delay(2000) // Poll every 2 seconds
            }
        }
    }

    private fun queryReading(): SoilReading? {
        val conn = usbConnection ?: return null
        val epOut = endpointOut ?: return null
        val epIn = endpointIn ?: return null

        // Send Modbus query
        val sent = conn.bulkTransfer(epOut, QUERY_COMMAND, QUERY_COMMAND.size, WRITE_TIMEOUT)
        if (sent < 0) return null

        // Read response
        val buffer = ByteArray(64)
        val received = conn.bulkTransfer(epIn, buffer, buffer.size, READ_TIMEOUT)
        if (received < RESPONSE_LENGTH) return null

        return parseResponse(buffer, received)
    }

    /**
     * Parse Modbus RTU response from soil sensor.
     * Response format: 01 03 10 [16 data bytes] CRC_L CRC_H
     * Each parameter: 2 bytes big-endian unsigned short
     */
    private fun parseResponse(data: ByteArray, length: Int): SoilReading? {
        if (length < RESPONSE_LENGTH) return null
        // Validate header: function code 0x01, 0x03, byte count 0x10 (16)
        if (data[0] != 0x01.toByte() || data[1] != 0x03.toByte() || data[2] != 0x10.toByte()) {
            return null
        }

        fun short(offset: Int): Int {
            val base = 3 + offset * 2
            return ((data[base].toInt() and 0xFF) shl 8) or (data[base + 1].toInt() and 0xFF)
        }

        return SoilReading(
            moisture = short(0) * 0.1f,
            temperature = short(1) * 0.1f,
            ec = short(2).toFloat(),
            ph = short(3) * 0.1f,
            nitrogen = short(4).toFloat(),
            phosphorus = short(5).toFloat(),
            potassium = short(6).toFloat(),
            fertilityIndex = short(7).toFloat()
        )
    }

    fun disconnect() {
        isPolling = false
        pollingJob?.cancel()
        usbConnection?.releaseInterface(usbInterface)
        usbConnection?.close()
        usbConnection = null
        usbInterface = null
        usbDevice = null
    }

    fun isConnected() = usbConnection != null
}
