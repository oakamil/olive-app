// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.util.Log
import com.hoho.android.usbserial.driver.CdcAcmSerialDriver
import com.hoho.android.usbserial.driver.CommonUsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Android USB-serial bridge for direct mount control via `usb-serial-for-android`.
 *
 * Exposes synchronous `open` / `write` / `read` / `close` operations invoked from Rust's
 * `AndroidUsbTransport` over JNI, matching adapters by `"vid:pid"` so reconnects survive
 * `/dev/bus/usb/...` path increments across cable bumps.
 */
object UsbSerialMountBridge {
    private const val TAG = "UsbSerialMount"
    private const val READ_BUF_BYTES = 1024
    private const val OPEN_FLUSH_TIMEOUT_MS = 10
    private val EMPTY_BYTES = ByteArray(0)

    private class PortEntry(
        val handle: Int,
        val deviceName: String,
        val port: UsbSerialPort,
        val readBuf: ByteArray = ByteArray(READ_BUF_BYTES),
        val closed: AtomicBoolean = AtomicBoolean(false),
        var portClosed: Boolean = false
    )

    // Strict lock hierarchy: `PortEntry` -> `lifecycleLock` (never invert).
    private val lifecycleLock = Any()
    private val nextHandle = AtomicInteger(1)
    private val ports = ConcurrentHashMap<Int, PortEntry>()

    // `CommonUsbSerialPort.close()` cancels `mReadRequest` without calling `UsbRequest.close()`.
    private val readRequestField = runCatching {
        CommonUsbSerialPort::class.java.getDeclaredField("mReadRequest").apply {
            isAccessible = true
        }
    }.getOrNull()

    private inline fun tryIgnore(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
        }
    }

    private fun closePort(port: UsbSerialPort) {
        val readRequest = runCatching { readRequestField?.get(port) as? UsbRequest }.getOrNull()
        tryIgnore { port.close() }
        tryIgnore { readRequest?.close() }
    }

    fun vidPid(device: UsbDevice): String =
        String.format(Locale.US, "%04x:%04x", device.vendorId, device.productId)

    fun deviceLabel(device: UsbDevice): String =
        device.productName?.trim()?.takeIf { it.isNotEmpty() }
            ?: device.manufacturerName?.trim()?.takeIf { it.isNotEmpty() }
            ?: "USB Serial (${vidPid(device)})"

    private fun findDrivers(usbManager: UsbManager): List<UsbSerialDriver> =
        runCatching {
            UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
                .filter { it.ports.isNotEmpty() }
        }.getOrElse {
            Log.w(TAG, "USB serial probe failed: ${it.message}")
            emptyList()
        }

    private fun matchingDrivers(usbManager: UsbManager, vidPid: String): List<UsbSerialDriver> =
        findDrivers(usbManager).filter {
            vidPid(it.device).equals(vidPid, ignoreCase = true)
        }

    /** Returns `("vid:pid" to label)` for the detected serial adapter, preferring [preferredDeviceName]. */
    fun detectAdapter(
        context: Context,
        preferredDeviceName: String? = null
    ): Pair<String, String>? {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
        val drivers = findDrivers(usbManager)
        if (drivers.isEmpty()) return null
        val chosen = drivers.firstOrNull {
            preferredDeviceName != null && it.device.deviceName == preferredDeviceName
        }
            ?: drivers.firstOrNull { usbManager.hasPermission(it.device) }
            ?: drivers.maxByOrNull { it.device.deviceId }
            ?: return null
        return vidPid(chosen.device) to deviceLabel(chosen.device)
    }

    fun findUsbDevice(context: Context, vidPid: String): UsbDevice? {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
        val matches = matchingDrivers(usbManager, vidPid)
        return (matches.firstOrNull { usbManager.hasPermission(it.device) }
            ?: matches.firstOrNull())
            ?.device
    }

    fun open(context: Context, vidPid: String, baud: Int): Int {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return -1
        synchronized(lifecycleLock) {
            val driver = matchingDrivers(usbManager, vidPid)
                .firstOrNull { usbManager.hasPermission(it.device) }
                ?: return -1
            val device = driver.device
            val connection = runCatching { usbManager.openDevice(device) }.getOrNull() ?: return -1
            val port = driver.ports[0]
            return try {
                port.open(connection)
                port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                if (driver is CdcAcmSerialDriver) {
                    tryIgnore {
                        port.dtr = true
                        port.rts = true
                    }
                }
                tryIgnore { port.purgeHwBuffers(true, true) }
                tryIgnore { port.read(ByteArray(READ_BUF_BYTES), OPEN_FLUSH_TIMEOUT_MS) }
                val handle = nextHandle.getAndIncrement()
                ports[handle] = PortEntry(handle, device.deviceName, port)
                Log.i(
                    TAG,
                    "Opened USB serial ${vidPid(device)} (${device.deviceName}) @ $baud baud (handle=$handle)"
                )
                handle
            } catch (t: Throwable) {
                Log.w(TAG, "Failed opening USB serial $vidPid @ $baud: ${t.message}")
                closePort(port)
                tryIgnore { connection.close() }
                -1
            }
        }
    }

    fun write(handle: Int, data: ByteArray, timeoutMs: Int): Boolean {
        val entry = ports[handle] ?: return false
        if (entry.closed.get()) return false
        synchronized(entry) {
            return !entry.closed.get() && runCatching {
                entry.port.write(data, timeoutMs.coerceAtLeast(1))
                !entry.closed.get()
            }.getOrElse { false }
        }
    }

    /**
     * Reads one USB bulk packet up to [timeoutMs] ms.
     * Returns `EMPTY_BYTES` on timeout, `ByteArray(n)` on data, or `null` on detach/error/EOF.
     */
    fun read(handle: Int, timeoutMs: Int): ByteArray? {
        val entry = ports[handle] ?: return null
        if (entry.closed.get()) return null
        synchronized(entry) {
            if (entry.closed.get()) return null
            return runCatching {
                val n = entry.port.read(entry.readBuf, timeoutMs.coerceAtLeast(1))
                if (entry.closed.get() || n < 0) {
                    null
                } else if (n == 0) {
                    EMPTY_BYTES
                } else {
                    entry.readBuf.copyOf(n)
                }
            }.getOrNull()
        }
    }

    private fun closeEntry(entry: PortEntry) {
        entry.closed.set(true)
        synchronized(entry) {
            if (entry.portClosed) return
            entry.portClosed = true
            synchronized(lifecycleLock) {
                closePort(entry.port)
            }
        }
    }

    fun close(handle: Int) {
        val entry = ports.remove(handle) ?: return
        closeEntry(entry)
    }

    fun closeAll() {
        ports.keys.toList().forEach(::close)
    }

    /** Called from the main-thread USB detach receiver; closes port off-thread to avoid ANR. */
    fun onDeviceDetached(deviceName: String) {
        val matching = ports.values.filter { it.deviceName == deviceName }
        if (matching.isEmpty()) return
        for (entry in matching) {
            ports.remove(entry.handle)
            entry.closed.set(true)
        }
        Thread({ matching.forEach(::closeEntry) }, "olive-usb-serial-close").start()
    }
}
