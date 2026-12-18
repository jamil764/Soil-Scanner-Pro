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
 * BizTech 土壤多参数检测仪 (Multi-Parameter Soil Sensor)
 * USB OTG via CH340/CP2102 serial adapter
 * Protocol: Modbus RTU, 9600 baud, 8N1
 *
 * Query: 01 03 00 00 00 07 04 08  (read 7 registers from address 0)
 * Response: 01 03 0E [14 data bytes] [2 CRC] = 19 bytes
 *
 * Register map (each = 2 bytes big-endian, multiply by scale):
 *   Reg 0: Temperature    × 0.1  °C
 *   Reg 1: Moisture(Mass) × 0.1  %
 *   Reg 2: EC             × 1    µS/cm
 *   Reg 3: pH             × 0.1
 *   Reg 4: Nitrogen       × 1    mg/kg
 *   Reg 5: Phosphorus     × 1    mg/kg
 *   Reg 6: Potassium      × 1    mg/kg
 *
 * Fertility Index = N + P + K (calculated)
 */
class UsbSensorManager(private val context: Context) {

    companion object {
        private const val ACTION_USB_PERMISSION = "com.soilscannerpro.USB_PERMISSION"

        // Primary command: read 7 registers (confirmed from original APK)
        private val CMD_7REG = byteArrayOf(0x01, 0x03, 0x00, 0x00, 0x00, 0x07, 0x04, 0x08)

        // Fallback: read 8 registers
        private val CMD_8REG = byteArrayOf(0x01, 0x03, 0x00, 0x00, 0x00, 0x08, 0x44.toByte(), 0x0C)

        private const val READ_TIMEOUT_MS = 3000
        private const val WRITE_TIMEOUT_MS = 1000
        private const val POLL_INTERVAL_MS = 2000L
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
    private var cmdIndex = 0
    private val commands = arrayOf(CMD_7REG, CMD_8REG)

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val device = getDevice(intent)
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

    @Suppress("DEPRECATION")
    private fun getDevice(intent: Intent): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        else intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)

    fun registerReceiver() {
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            context.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else
            context.registerReceiver(usbReceiver, filter)
    }

    fun unregisterReceiver() {
        try { context.unregisterReceiver(usbReceiver) } catch (_: Exception) {}
    }

    fun connectToSensor() {
        val deviceList = usbManager.deviceList
        if (deviceList.isEmpty()) {
            onError?.invoke("No USB device found — connect via OTG cable")
            return
        }
        val device = deviceList.values.first()
        usbDevice = device

        if (usbManager.hasPermission(device)) {
            openDevice(device)
        } else {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getBroadcast(context, 0, Intent(ACTION_USB_PERMISSION), flags)
            usbManager.requestPermission(device, pi)
        }
    }

    private fun openDevice(device: UsbDevice) {
        // Find bulk endpoints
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
                usbInterface = intf; endpointIn = epIn; endpointOut = epOut
                break
            }
        }

        if (usbInterface == null) {
            onError?.invoke("No compatible USB interface found")
            return
        }

        val conn = usbManager.openDevice(device) ?: run {
            onError?.invoke("Cannot open USB device")
            return
        }

        if (!conn.claimInterface(usbInterface, true)) {
            conn.close()
            onError?.invoke("Cannot claim USB interface")
            return
        }

        // Initialize serial port (CH340 / CP210x common settings)
        initSerial(conn)

        usbConnection = conn
        cmdIndex = 0
        onConnected?.invoke("✓ Sensor Connected")
        startPolling()
    }

    private fun initSerial(conn: UsbDeviceConnection) {
        // CP210x: set baud 9600, 8N1
        conn.controlTransfer(0x41, 0x00, 0x0000, 0x0000, null, 0, 300)  // IFC RESET
        conn.controlTransfer(0x41, 0x07, 0x0001, 0x0000, null, 0, 300)  // SET_DTR
        conn.controlTransfer(0x41, 0x01, 0x0000, 0x0000, null, 0, 300)  // UART_ENABLE
        // Baud 9600
        conn.controlTransfer(0x40, 0x1E, 0x0000, 0x0000,
            byteArrayOf(0x80.toByte(), 0x25, 0x00, 0x00), 4, 300)

        // CH340: init
        conn.controlTransfer(0x40, 0xA1.toByte().toInt(), 0xC29C.toShort().toInt(),
            0xB2B9.toShort().toInt(), null, 0, 300)
        conn.controlTransfer(0x40, 0x9A.toByte().toInt(), 0x0002, 0x0028, null, 0, 300)
    }

    private fun startPolling() {
        isPolling = true
        pollingJob = CoroutineScope(Dispatchers.IO).launch {
            var nullCount = 0
            while (isPolling) {
                try {
                    val reading = sendQuery(commands[cmdIndex])
                    if (reading != null) {
                        nullCount = 0
                        withContext(Dispatchers.Main) { onDataReceived?.invoke(reading) }
                    } else {
                        nullCount++
                        // After 3 failures, try next command
                        if (nullCount >= 3) {
                            nullCount = 0
                            cmdIndex = (cmdIndex + 1) % commands.size
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) { onError?.invoke("Sensor error: ${e.message}") }
                }
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private fun sendQuery(cmd: ByteArray): SoilReading? {
        val conn = usbConnection ?: return null
        val epOut = endpointOut ?: return null
        val epIn = endpointIn ?: return null

        // Send command
        if (conn.bulkTransfer(epOut, cmd, cmd.size, WRITE_TIMEOUT_MS) < 0) return null

        // Read response — collect all bytes
        val buffer = ByteArray(64)
        val received = conn.bulkTransfer(epIn, buffer, buffer.size, READ_TIMEOUT_MS)
        if (received < 7) return null

        return parseModbus(buffer, received)
    }

    /**
     * Parse Modbus RTU response
     * Valid format: [01] [03] [0E or 10] [data bytes] [CRC×2]
     */
    private fun parseModbus(buf: ByteArray, len: Int): SoilReading? {
        // Find valid header (may have offset bytes)
        var start = -1
        for (i in 0 until len - 4) {
            if (buf[i] == 0x01.toByte() && buf[i + 1] == 0x03.toByte()) {
                val byteCount = buf[i + 2].toInt() and 0xFF
                if (byteCount == 14 || byteCount == 16 || byteCount == 10) {
                    start = i
                    break
                }
            }
        }
        if (start < 0) return null

        val byteCount = buf[start + 2].toInt() and 0xFF
        val numRegs = byteCount / 2
        if (len < start + 3 + byteCount) return null

        fun reg(i: Int): Int {
            if (i >= numRegs) return 0
            val base = start + 3 + i * 2
            return ((buf[base].toInt() and 0xFF) shl 8) or (buf[base + 1].toInt() and 0xFF)
        }

        // BizTech register map (confirmed from APK analysis):
        // Reg0=Temp×0.1, Reg1=Moisture×0.1, Reg2=EC×1, Reg3=pH×0.1
        // Reg4=N×1, Reg5=P×1, Reg6=K×1
        val temp = reg(0) * 0.1f
        val moisture = reg(1) * 0.1f
        val ec = reg(2).toFloat()
        val ph = reg(3) * 0.1f
        val n = reg(4).toFloat()
        val p = reg(5).toFloat()
        val k = reg(6).toFloat()
        val fertility = if (numRegs >= 8) reg(7).toFloat() else (n + p + k)

        // Basic sanity check
        if (temp < -20 || temp > 80) return null
        if (ph < 0 || ph > 14) return null

        return SoilReading(
            temperature = temp,
            moisture = moisture,
            moistureRelative = if (numRegs > 7) reg(7) * 0.1f else moisture,
            ec = ec,
            ph = ph,
            nitrogen = n,
            phosphorus = p,
            potassium = k,
            fertilityIndex = fertility
        )
    }

    fun disconnect() {
        isPolling = false
        pollingJob?.cancel()
        try {
            usbConnection?.releaseInterface(usbInterface)
            usbConnection?.close()
        } catch (_: Exception) {}
        usbConnection = null
        usbInterface = null
        usbDevice = null
    }

    fun isConnected() = usbConnection != null
}
