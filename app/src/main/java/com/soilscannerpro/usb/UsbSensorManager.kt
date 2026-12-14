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

/**
 * USB OTG Soil Sensor Manager for BizTech 土壤多参数检测仪
 *
 * This sensor uses Modbus RTU over USB serial (CH340/CP2102 chipset)
 * Baud rate: 9600, 8N1
 *
 * Query command (read 8 registers from address 0x0000):
 *   01 03 00 00 00 08 44 0C
 *
 * Response: 01 03 10 [16 bytes] [2 CRC bytes] = 21 bytes total
 * Each parameter: 2 bytes big-endian unsigned short
 *
 * Register map:
 *   Reg 0: Moisture (Mass/Gravimetric) × 0.1 → %
 *   Reg 1: Temperature × 0.1 → °C
 *   Reg 2: EC × 1 → µS/cm
 *   Reg 3: pH × 0.1
 *   Reg 4: Nitrogen × 1 → mg/kg
 *   Reg 5: Phosphorus × 1 → mg/kg
 *   Reg 6: Potassium × 1 → mg/kg
 *   Reg 7: Fertility Index × 1 → mg/kg
 */
class UsbSensorManager(private val context: Context) {

    companion object {
        private const val ACTION_USB_PERMISSION = "com.soilscannerpro.USB_PERMISSION"

        // Standard Modbus RTU command: Read 8 holding registers from slave 01
        private val QUERY_COMMAND = byteArrayOf(
            0x01, 0x03, 0x00, 0x00, 0x00, 0x08, 0x44.toByte(), 0x0C
        )

        // Alternative command tried by some BizTech sensors
        private val QUERY_COMMAND_ALT = byteArrayOf(
            0x01, 0x03, 0x00, 0x00, 0x00, 0x07, 0x04, 0x08
        )

        private const val BAUD_RATE = 9600
        private const val RESPONSE_MIN_LENGTH = 19 // at minimum
        private const val READ_TIMEOUT_MS = 3000
        private const val WRITE_TIMEOUT_MS = 1000
    }

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private var usbDevice: UsbDevice? = null
    private var usbConnection: UsbDeviceConnection? = null
    private var usbInterface: UsbInterface? = null
    private var endpointIn: UsbEndpoint? = null
    private var endpointOut: UsbEndpoint? = null

    var onConnected: ((String) -> Unit)? = null
    var onDisconnected: (() -> Unit)? = null
    var onDataReceived: ((SoilReading) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    private var isPolling = false
    private var pollingJob: Job? = null
    private var useAltCommand = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val device = getDeviceFromIntent(intent)
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        device?.let { openDevice(it) }
                    } else {
                        onError?.invoke("USB permission denied. Please allow access.")
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    disconnect()
                    onDisconnected?.invoke()
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun getDeviceFromIntent(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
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
        // Find bulk transfer endpoints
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

        // Configure serial port for CH340/CP2102 (common in BizTech sensors)
        setupSerialPort(connection)

        usbConnection = connection
        onConnected?.invoke("✓ Sensor Connected — ${device.deviceName}")
        startPolling()
    }

    /**
     * Configure CH340/CP2102 USB-to-serial adapter for 9600 8N1
     */
    private fun setupSerialPort(connection: UsbDeviceConnection) {
        // Try CP210x setup (9600 baud, 8N1)
        connection.controlTransfer(0x40, 0x00, 0x0000, 0x0000, null, 0, 500) // IFC RESET
        connection.controlTransfer(0x40, 0x07, 0x0001, 0x0000, null, 0, 500) // set DTR
        connection.controlTransfer(0x40, 0x01, 0x0000, 0x0000, null, 0, 500) // UART ENABLE

        // Set baud 9600
        val baudData = byteArrayOf(0x80.toByte(), 0x25, 0x00, 0x00) // 9600 in little-endian
        connection.controlTransfer(0x40, 0x1E, 0x0000, 0x0000, baudData, baudData.size, 500)

        // Try CH340 setup as fallback
        connection.controlTransfer(0x40, 0xA1.toByte().toInt(), 0xC29C.toShort().toInt(), 0xB2B9.toShort().toInt(), null, 0, 500)
    }

    private fun startPolling() {
        isPolling = true
        pollingJob = CoroutineScope(Dispatchers.IO).launch {
            var failCount = 0
            while (isPolling) {
                try {
                    val reading = queryReading()
                    if (reading != null) {
                        failCount = 0
                        withContext(Dispatchers.Main) {
                            onDataReceived?.invoke(reading)
                        }
                    } else {
                        failCount++
                        if (failCount >= 3 && !useAltCommand) {
                            // Try alternate command
                            useAltCommand = true
                            failCount = 0
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        onError?.invoke("Read error: ${e.message}")
                    }
                }
                delay(2000)
            }
        }
    }

    private fun queryReading(): SoilReading? {
        val conn = usbConnection ?: return null
        val epOut = endpointOut ?: return null
        val epIn = endpointIn ?: return null

        val cmd = if (useAltCommand) QUERY_COMMAND_ALT else QUERY_COMMAND

        // Send query
        val sent = conn.bulkTransfer(epOut, cmd, cmd.size, WRITE_TIMEOUT_MS)
        if (sent < 0) return null

        // Read response — may come in chunks
        val buffer = ByteArray(64)
        val received = conn.bulkTransfer(epIn, buffer, buffer.size, READ_TIMEOUT_MS)
        if (received < RESPONSE_MIN_LENGTH) return null

        return parseResponse(buffer, received)
    }

    /**
     * Parse Modbus RTU response:
     * [01] [03] [10] [data×16 bytes] [CRC×2]
     */
    private fun parseResponse(data: ByteArray, length: Int): SoilReading? {
        // Find valid Modbus header in buffer (may have extra bytes)
        var start = -1
        for (i in 0 until length - 2) {
            if (data[i] == 0x01.toByte() && data[i + 1] == 0x03.toByte()
                && (data[i + 2] == 0x10.toByte() || data[i + 2] == 0x0E.toByte())) {
                start = i
                break
            }
        }
        if (start < 0) return null

        val byteCount = data[start + 2].toInt() and 0xFF
        val numRegs = byteCount / 2
        if (length < start + 3 + byteCount) return null

        fun reg(index: Int): Int {
            if (index >= numRegs) return 0
            val base = start + 3 + index * 2
            return ((data[base].toInt() and 0xFF) shl 8) or (data[base + 1].toInt() and 0xFF)
        }

        return if (numRegs >= 8) {
            // 8-register format: Moisture, Temp, EC, pH, N, P, K, Fertility
            SoilReading(
                moisture = reg(0) * 0.1f,
                temperature = reg(1) * 0.1f,
                ec = reg(2).toFloat(),
                ph = reg(3) * 0.1f,
                nitrogen = reg(4).toFloat(),
                phosphorus = reg(5).toFloat(),
                potassium = reg(6).toFloat(),
                fertilityIndex = reg(7).toFloat()
            )
        } else if (numRegs >= 7) {
            // 7-register format: Temp, Moisture, EC, pH, N, P, K
            SoilReading(
                temperature = reg(0) * 0.1f,
                moisture = reg(1) * 0.1f,
                moistureRelative = reg(2).toFloat(),
                ec = reg(3).toFloat(),
                ph = reg(4) * 0.1f,
                nitrogen = reg(5).toFloat(),
                phosphorus = reg(6).toFloat(),
                potassium = 0f,
                fertilityIndex = 0f
            )
        } else null
    }

    fun disconnect() {
        isPolling = false
        pollingJob?.cancel()
        usbConnection?.releaseInterface(usbInterface)
        usbConnection?.close()
        usbConnection = null
        usbInterface = null
        usbDevice = null
        useAltCommand = false
    }

    fun isConnected() = usbConnection != null
}
