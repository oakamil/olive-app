// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

private val NUS_SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
private val NUS_RX_UUID: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
private val NUS_TX_UUID: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

private const val BLE_CHUNK_SIZE = 20
private const val SPP_CHUNK_SIZE = 256
private const val SERVER_ADVERTISE_MS = 60_000L
private const val CLIENT_SCAN_MS = 10_000L
private const val TAG = "AndroidBtTransport"

private inline fun ignoreBleErrors(block: () -> Unit) {
    try {
        block()
    } catch (_: Exception) {
    }
}

/**
 * Android Bluetooth transport supporting the single-client BLE Nordic UART (NUS) LX200 server
 * (60 s timed advertising window), BLE NUS External E-Finder scanner/client (<= 20 B chunked),
 * and paired Classic RFCOMM SPP External E-Finder client.
 */
@SuppressLint("MissingPermission")
class AndroidBtTransport(
    private val context: Context
) : BtTransport {

    var permissionRequester: ((Array<String>, (Boolean) -> Unit) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val btManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = btManager?.adapter

    override var serverState by mutableStateOf(BleServerState.IDLE)
        private set
    override var scanResults by mutableStateOf<List<BtDevice>>(emptyList())
        private set
    override var pairedDevices by mutableStateOf<List<BtDevice>>(emptyList())
        private set
    override var isScanning by mutableStateOf(false)
        private set
    override var scanNotice by mutableStateOf<BtNoticeKind?>(null)
        private set
    override var serverAlert by mutableStateOf<BtNoticeKind?>(null)
        private set

    override fun dismissServerAlert() {
        scope.launch { serverAlert = null }
    }

    private fun runWithPermissions(
        perms: Array<String>,
        onDenied: () -> Unit,
        onGranted: () -> Unit
    ) {
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            onGranted()
        } else {
            val requester = permissionRequester
            if (requester == null) {
                onDenied()
            } else {
                requester(missing.toTypedArray()) { granted ->
                    if (granted) onGranted() else onDenied()
                }
            }
        }
    }

    private fun serverPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyArray()
        }

    private fun scanPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun sppConnectPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyArray()
        }

    // --- BLE LX200 Peripheral Server ---

    private val serverLock = Any()
    private var serverGen = 0
    private var gattServer: BluetoothGattServer? = null
    private var txChar: BluetoothGattCharacteristic? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var activeClient: BluetoothDevice? = null
    private var isAdvertising = false
    private val serverTxQueue = ArrayDeque<ByteArray>()
    private var serverTxInFlight = false
    private var advTimeoutJob: Job? = null

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartFailure(errorCode: Int) {
            Log.w(TAG, "BLE advertise failed: code=$errorCode")
            stopServer()
        }
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            if (status != BluetoothGatt.GATT_SUCCESS || service.uuid != NUS_SERVICE_UUID) {
                Log.w(TAG, "NUS service add failed: status=$status")
                stopServer()
                return
            }
            startAdvertisingUnderLock()
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            var shouldStop = false
            synchronized(serverLock) {
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        if (activeClient != null && activeClient?.address != device.address) {
                            ignoreBleErrors { gattServer?.cancelConnection(device) }
                        }
                    }

                    BluetoothProfile.STATE_DISCONNECTED -> {
                        if (activeClient?.address == device.address) {
                            shouldStop = true
                        }
                    }
                }
            }
            if (shouldStop) stopServer()
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            descriptor: BluetoothGattDescriptor
        ) {
            val server = synchronized(serverLock) { gattServer } ?: return
            val valid = descriptor.uuid == CCCD_UUID && offset == 0
            val status =
                if (valid) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
            val value =
                if (!valid) null else if (synchronized(serverLock) { activeClient?.address == device.address }) {
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                } else {
                    BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                }
            ignoreBleErrors { server.sendResponse(device, requestId, status, 0, value) }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            val server = synchronized(serverLock) { gattServer } ?: return
            if (preparedWrite || offset > 0 || descriptor.uuid != CCCD_UUID) {
                if (responseNeeded) {
                    ignoreBleErrors {
                        server.sendResponse(
                            device,
                            requestId,
                            BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED,
                            0,
                            null
                        )
                    }
                }
                return
            }
            val enabling =
                value != null && value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            if (enabling) {
                var reject = false
                val gen = synchronized(serverLock) {
                    val existing = activeClient
                    if (existing != null && existing.address != device.address) {
                        reject = true
                    } else if (existing == null) {
                        if (!OliveEngine.openBleLx200Session()) {
                            reject = true
                        } else {
                            activeClient = device
                            stopAdvertisingOnlyLocked()
                        }
                    }
                    serverGen
                }
                if (reject) {
                    if (responseNeeded) {
                        ignoreBleErrors {
                            server.sendResponse(
                                device,
                                requestId,
                                BluetoothGatt.GATT_FAILURE,
                                0,
                                null
                            )
                        }
                    }
                    ignoreBleErrors { server.cancelConnection(device) }
                    return
                }
                if (responseNeeded) {
                    ignoreBleErrors {
                        server.sendResponse(
                            device,
                            requestId,
                            BluetoothGatt.GATT_SUCCESS,
                            0,
                            null
                        )
                    }
                }
                scope.launch {
                    if (synchronized(serverLock) { serverGen != gen }) return@launch
                    advTimeoutJob?.cancel()
                    advTimeoutJob = null
                    serverState = BleServerState.CONNECTED
                }
            } else {
                val isActive = synchronized(serverLock) { activeClient?.address == device.address }
                if (responseNeeded) {
                    ignoreBleErrors {
                        server.sendResponse(
                            device,
                            requestId,
                            BluetoothGatt.GATT_SUCCESS,
                            0,
                            null
                        )
                    }
                }
                if (isActive) stopServer()
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            val server = synchronized(serverLock) { gattServer } ?: return
            if (preparedWrite || offset > 0 || characteristic.uuid != NUS_RX_UUID) {
                if (responseNeeded) {
                    ignoreBleErrors {
                        server.sendResponse(
                            device,
                            requestId,
                            BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED,
                            0,
                            null
                        )
                    }
                }
                return
            }
            val accepted = synchronized(serverLock) { activeClient?.address == device.address }
            if (!accepted) {
                if (responseNeeded) {
                    ignoreBleErrors {
                        server.sendResponse(
                            device,
                            requestId,
                            BluetoothGatt.GATT_FAILURE,
                            0,
                            null
                        )
                    }
                }
                return
            }
            if (responseNeeded) {
                ignoreBleErrors {
                    server.sendResponse(
                        device,
                        requestId,
                        BluetoothGatt.GATT_SUCCESS,
                        0,
                        null
                    )
                }
            }
            val payload = value ?: return
            if (payload.isEmpty()) return

            val reply = OliveEngine.feedBleLx200Session(payload)
            if (reply == null) {
                stopServer()
                return
            }
            if (reply.isNotEmpty()) {
                synchronized(serverLock) {
                    for (i in reply.indices step BLE_CHUNK_SIZE) {
                        serverTxQueue.addLast(
                            reply.copyOfRange(
                                i,
                                (i + BLE_CHUNK_SIZE).coerceAtMost(reply.size)
                            )
                        )
                    }
                }
                drainServerTx()
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                stopServer()
                return
            }
            synchronized(serverLock) { serverTxInFlight = false }
            drainServerTx()
        }
    }

    private fun drainServerTx() {
        val server: BluetoothGattServer
        val device: BluetoothDevice
        val characteristic: BluetoothGattCharacteristic
        val chunk: ByteArray
        synchronized(serverLock) {
            if (serverTxInFlight) return
            server = gattServer ?: return
            device = activeClient ?: return
            characteristic = txChar ?: return
            chunk = serverTxQueue.pollFirst() ?: return
            serverTxInFlight = true
        }
        val sentOk = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                server.notifyCharacteristicChanged(device, characteristic, false, chunk) ==
                        BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                characteristic.value = chunk
                @Suppress("DEPRECATION")
                server.notifyCharacteristicChanged(device, characteristic, false)
            }
        }.getOrDefault(false)
        if (!sentOk) stopServer()
    }

    private fun startAdvertisingUnderLock() {
        val bt = adapter ?: return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(NUS_SERVICE_UUID))
            .build()
        val includeName = (bt.name?.encodeToByteArray()?.size ?: 99) in 1..27
        val scanResp = AdvertiseData.Builder()
            .setIncludeDeviceName(includeName)
            .build()

        val gen: Int
        val started = synchronized(serverLock) {
            val adv = advertiser ?: return
            if (gattServer == null) return
            gen = serverGen
            val ok = runCatching {
                adv.startAdvertising(settings, data, scanResp, advertiseCallback)
                true
            }.getOrDefault(false)
            if (ok) isAdvertising = true
            ok
        }
        if (!started) {
            stopServer()
            return
        }
        scope.launch {
            if (synchronized(serverLock) { serverGen != gen }) return@launch
            serverState = BleServerState.ADVERTISING
            advTimeoutJob?.cancel()
            advTimeoutJob = launch {
                delay(SERVER_ADVERTISE_MS.milliseconds)
                if (synchronized(serverLock) { serverGen == gen && activeClient == null }) {
                    stopServer()
                }
            }
        }
    }

    private fun stopAdvertisingOnlyLocked() {
        if (isAdvertising) {
            isAdvertising = false
            ignoreBleErrors { advertiser?.stopAdvertising(advertiseCallback) }
        }
    }

    override fun startServer() {
        if (serverState != BleServerState.IDLE) return
        runWithPermissions(
            perms = serverPermissions(),
            onDenied = { serverAlert = BtNoticeKind.PERMISSION_DENIED },
            onGranted = { startServerWindow() }
        )
    }

    private fun startServerWindow() {
        val bt = adapter
        if (bt == null || !bt.isEnabled) {
            serverAlert = BtNoticeKind.BLUETOOTH_OFF
            return
        }
        val adv = bt.bluetoothLeAdvertiser
        if (adv == null) {
            serverAlert = BtNoticeKind.UNSUPPORTED
            return
        }
        if (synchronized(serverLock) { gattServer != null }) return
        val server =
            runCatching { btManager?.openGattServer(context, gattServerCallback) }.getOrNull()
        if (server == null) {
            serverAlert = BtNoticeKind.UNSUPPORTED
            return
        }
        val service =
            BluetoothGattService(NUS_SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val rx = BluetoothGattCharacteristic(
            NUS_RX_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        val tx = BluetoothGattCharacteristic(
            NUS_TX_UUID,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            0
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
            )
        }
        service.addCharacteristic(rx)
        service.addCharacteristic(tx)
        synchronized(serverLock) {
            serverGen++
            gattServer = server
            txChar = tx
            advertiser = adv
        }
        val added = runCatching { server.addService(service) }.getOrDefault(false)
        if (!added) {
            stopServer()
            serverAlert = BtNoticeKind.UNSUPPORTED
        }
    }

    override fun stopServer() {
        val server: BluetoothGattServer?
        val client: BluetoothDevice?
        val gen: Int
        synchronized(serverLock) {
            gen = ++serverGen
            stopAdvertisingOnlyLocked()
            server = gattServer
            client = activeClient
            gattServer = null
            txChar = null
            advertiser = null
            activeClient = null
            serverTxQueue.clear()
            serverTxInFlight = false
        }
        OliveEngine.closeBleLx200Session()
        if (server != null) {
            if (client != null) ignoreBleErrors { server.cancelConnection(client) }
            ignoreBleErrors { server.clearServices() }
            ignoreBleErrors { server.close() }
        }
        scope.launch {
            if (synchronized(serverLock) { serverGen != gen }) return@launch
            advTimeoutJob?.cancel()
            advTimeoutJob = null
            serverState = BleServerState.IDLE
        }
    }

    // --- BLE External E-Finder Scanner & Client ---

    private var scanner: BluetoothLeScanner? = null
    private var scanTimeoutJob: Job? = null
    private val discoveredMap = LinkedHashMap<String, BtDevice>()

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val addr = result.device.address ?: return
            val advName = result.scanRecord?.deviceName?.trim()?.takeIf { it.isNotEmpty() }
            val devName =
                runCatching { result.device.name?.trim()?.takeIf { it.isNotEmpty() } }.getOrNull()
            val display = advName ?: devName ?: "Olive (${addr.takeLast(5)})"
            scope.launch {
                if (!isScanning) return@launch
                val prev = discoveredMap[addr]
                if (prev == null || prev.name != display) {
                    discoveredMap[addr] = BtDevice(id = addr, name = display)
                    scanResults = discoveredMap.values.toList()
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "BLE scan failed: code=$errorCode")
            scope.launch { stopScan() }
        }
    }

    override fun startScan() {
        stopScan()
        scanNotice = null
        discoveredMap.clear()
        scanResults = emptyList()
        runWithPermissions(
            perms = scanPermissions(),
            onDenied = { scanNotice = BtNoticeKind.PERMISSION_DENIED },
            onGranted = { beginScanInternal() }
        )
    }

    private fun beginScanInternal() {
        val bt = adapter
        if (bt == null || !bt.isEnabled) {
            scanNotice = BtNoticeKind.BLUETOOTH_OFF
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (lm == null || !LocationManagerCompat.isLocationEnabled(lm)) {
                scanNotice = BtNoticeKind.LOCATION_OFF
                return
            }
        }
        val leScanner = bt.bluetoothLeScanner
        if (leScanner == null) {
            scanNotice = BtNoticeKind.UNSUPPORTED
            return
        }
        scanner = leScanner
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(NUS_SERVICE_UUID)).build()
        val settings =
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        val started = runCatching {
            leScanner.startScan(listOf(filter), settings, scanCallback)
            true
        }.getOrDefault(false)
        if (!started) {
            scanner = null
            scanNotice = BtNoticeKind.UNSUPPORTED
            return
        }
        isScanning = true
        scanTimeoutJob = scope.launch {
            delay(CLIENT_SCAN_MS.milliseconds)
            stopScan()
        }
    }

    override fun stopScan() {
        scope.launch {
            scanTimeoutJob?.cancel()
            scanTimeoutJob = null
            scanner?.let { ignoreBleErrors { it.stopScan(scanCallback) } }
            scanner = null
            isScanning = false
        }
    }

    override fun refreshPairedDevices() {
        stopScan()
        scanNotice = null
        pairedDevices = emptyList()
        runWithPermissions(
            perms = sppConnectPermissions(),
            onDenied = { scanNotice = BtNoticeKind.PERMISSION_DENIED },
            onGranted = { loadPairedDevicesInternal() }
        )
    }

    private fun loadPairedDevicesInternal() {
        val bt = adapter
        if (bt == null || !bt.isEnabled) {
            scanNotice = BtNoticeKind.BLUETOOTH_OFF
            return
        }
        val bonded = runCatching { bt.bondedDevices }.getOrNull().orEmpty()
        pairedDevices = bonded
            .filter { dev ->
                runCatching { dev.type != BluetoothDevice.DEVICE_TYPE_LE }.getOrDefault(true)
            }
            .map { dev ->
                val name =
                    runCatching { dev.name?.takeIf { it.isNotBlank() } }.getOrNull() ?: dev.address
                val hasSpp = runCatching { dev.uuids?.any { it.uuid == SPP_UUID } == true }
                    .getOrDefault(false)
                hasSpp to BtDevice(id = dev.address, name = name)
            }
            .sortedWith(compareByDescending<Pair<Boolean, BtDevice>> { it.first }
                .thenBy { it.second.name.lowercase() })
            .map { it.second }
    }

    private val clientLock = Any()
    private var activeSppSocket: BluetoothSocket? = null
    private var clientJob: Job? = null
    private val clientSessionGen = AtomicInteger(0)

    private fun stopClientInternal(notifyNative: Boolean): Int {
        val nextGen: Int
        val sock: BluetoothSocket?
        val job: Job?
        synchronized(clientLock) {
            nextGen = clientSessionGen.incrementAndGet()
            sock = activeSppSocket
            activeSppSocket = null
            job = clientJob
            clientJob = null
        }
        sock?.let { ignoreBleErrors { it.close() } }
        if (notifyNative) OliveEngine.notifyBleEfinderDisconnected()
        job?.cancel()
        return nextGen
    }

    private fun startClientSession(
        deviceId: String,
        run: suspend CoroutineScope.(Int, BluetoothAdapter, BluetoothDevice) -> Unit
    ) {
        stopScan()
        val myGen = stopClientInternal(notifyNative = false)
        val bt = adapter
        val hasConnectPerm = sppConnectPermissions().all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        val device = if (bt != null && bt.isEnabled && hasConnectPerm) {
            runCatching { bt.getRemoteDevice(deviceId) }.getOrNull()
        } else null
        if (bt == null || device == null) {
            OliveEngine.notifyBleEfinderDisconnected()
            return
        }
        val job = scope.launch(Dispatchers.IO) {
            if (clientSessionGen.get() != myGen) return@launch
            run(myGen, bt, device)
        }
        val stale = synchronized(clientLock) {
            if (clientSessionGen.get() == myGen) {
                clientJob = job
                false
            } else true
        }
        if (stale) job.cancel()
    }

    override fun connectClient(deviceId: String) =
        startClientSession(deviceId) { myGen, _, device ->
            val ready = CompletableDeferred<BluetoothGattCharacteristic?>()
            var pendingWrite: CompletableDeferred<Boolean>? = null
            var writeClosed = false
            val writeLock = Any()
            var gattRef: BluetoothGatt? = null

            fun failPending() {
                ready.complete(null)
                synchronized(writeLock) {
                    writeClosed = true
                    pendingWrite?.complete(false)
                    pendingWrite = null
                }
                if (clientSessionGen.get() == myGen) OliveEngine.notifyBleEfinderDisconnected()
            }

            val callback = object : BluetoothGattCallback() {
                override fun onConnectionStateChange(
                    gatt: BluetoothGatt,
                    status: Int,
                    newState: Int
                ) {
                    if (status != BluetoothGatt.GATT_SUCCESS || newState != BluetoothProfile.STATE_CONNECTED) {
                        failPending()
                        return
                    }
                    if (!gatt.discoverServices()) failPending()
                }

                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        failPending()
                        return
                    }
                    val svc = gatt.getService(NUS_SERVICE_UUID)
                    val rx = svc?.getCharacteristic(NUS_RX_UUID)
                    val tx = svc?.getCharacteristic(NUS_TX_UUID)
                    val cccd = tx?.getDescriptor(CCCD_UUID)
                    if (rx == null || tx == null || cccd == null) {
                        failPending()
                        return
                    }
                    gatt.setCharacteristicNotification(tx, true)
                    val wroteCccd = runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            gatt.writeDescriptor(
                                cccd,
                                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            ) ==
                                    BluetoothStatusCodes.SUCCESS
                        } else {
                            @Suppress("DEPRECATION")
                            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            @Suppress("DEPRECATION")
                            gatt.writeDescriptor(cccd)
                        }
                    }.getOrDefault(false)
                    if (!wroteCccd) failPending()
                }

                override fun onDescriptorWrite(
                    gatt: BluetoothGatt,
                    descriptor: BluetoothGattDescriptor,
                    status: Int
                ) {
                    if (descriptor.uuid != CCCD_UUID) return
                    val rx = if (status == BluetoothGatt.GATT_SUCCESS) {
                        gatt.getService(NUS_SERVICE_UUID)?.getCharacteristic(NUS_RX_UUID)
                    } else null
                    ready.complete(rx)
                }

                override fun onCharacteristicWrite(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    status: Int
                ) {
                    synchronized(writeLock) {
                        pendingWrite?.complete(status == BluetoothGatt.GATT_SUCCESS)
                        pendingWrite = null
                    }
                }

                override fun onCharacteristicChanged(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray
                ) {
                    if (characteristic.uuid == NUS_TX_UUID && value.isNotEmpty() &&
                        clientSessionGen.get() == myGen
                    ) {
                        OliveEngine.pushBleEfinderRx(value)
                    }
                }

                @Suppress("DEPRECATION")
                @Deprecated("Required for Android API 29-32 BLE notifications")
                override fun onCharacteristicChanged(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic
                ) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                        characteristic.uuid == NUS_TX_UUID &&
                        clientSessionGen.get() == myGen
                    ) {
                        val bytes = characteristic.value
                        if (bytes != null && bytes.isNotEmpty()) {
                            OliveEngine.pushBleEfinderRx(bytes)
                        }
                    }
                }
            }

            try {
                @Suppress("DEPRECATION")
                val gatt = withContext(Dispatchers.Main) {
                    device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                        .also { gattRef = it }
                } ?: return@startClientSession
                val rxChar = ready.await() ?: return@startClientSession
                if (clientSessionGen.get() != myGen) return@startClientSession
                OliveEngine.notifyBleEfinderConnected()

                val writeType =
                    if ((rxChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
                        BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    } else {
                        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    }

                while (clientSessionGen.get() == myGen) {
                    val chunk = OliveEngine.popBleEfinderTx(BLE_CHUNK_SIZE) ?: break
                    if (clientSessionGen.get() != myGen) break
                    val done = CompletableDeferred<Boolean>()
                    val aborted = synchronized(writeLock) {
                        if (writeClosed) true else {
                            pendingWrite = done
                            false
                        }
                    }
                    if (aborted) break
                    val started = runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            gatt.writeCharacteristic(rxChar, chunk, writeType) ==
                                    BluetoothStatusCodes.SUCCESS
                        } else {
                            @Suppress("DEPRECATION")
                            rxChar.writeType = writeType
                            @Suppress("DEPRECATION")
                            rxChar.value = chunk
                            @Suppress("DEPRECATION")
                            gatt.writeCharacteristic(rxChar)
                        }
                    }.getOrDefault(false)
                    if (!started || !done.await()) break
                }
            } finally {
                gattRef?.let { g ->
                    ignoreBleErrors { g.disconnect() }
                    ignoreBleErrors { g.close() }
                }
                if (clientSessionGen.get() == myGen) OliveEngine.notifyBleEfinderDisconnected()
            }
        }

    override fun connectSppClient(deviceId: String) =
        startClientSession(deviceId) { myGen, bt, device ->
            var socket: BluetoothSocket? = null
            var rxJob: Job? = null
            try {
                ignoreBleErrors { bt.cancelDiscovery() }
                val s = device.createRfcommSocketToServiceRecord(SPP_UUID)
                val cancelled = synchronized(clientLock) {
                    if (clientSessionGen.get() != myGen) true else {
                        activeSppSocket = s
                        false
                    }
                }
                if (cancelled) {
                    ignoreBleErrors { s.close() }
                    return@startClientSession
                }
                socket = s
                s.connect()
                if (clientSessionGen.get() != myGen) return@startClientSession
                OliveEngine.notifyBleEfinderConnected()

                rxJob = launch(Dispatchers.IO) {
                    val buf = ByteArray(SPP_CHUNK_SIZE)
                    val input = s.inputStream
                    while (clientSessionGen.get() == myGen) {
                        val n = runCatching { input.read(buf) }.getOrDefault(-1)
                        if (n <= 0) break
                        if (clientSessionGen.get() == myGen) {
                            OliveEngine.pushBleEfinderRx(buf.copyOf(n))
                        }
                    }
                    if (clientSessionGen.get() == myGen) {
                        OliveEngine.notifyBleEfinderDisconnected()
                    }
                }

                val output = s.outputStream
                while (clientSessionGen.get() == myGen) {
                    val chunk = OliveEngine.popBleEfinderTx(SPP_CHUNK_SIZE) ?: break
                    if (clientSessionGen.get() != myGen) break
                    output.write(chunk)
                    output.flush()
                }
            } catch (e: Exception) {
                if (clientSessionGen.get() == myGen) Log.w(TAG, "SPP connect/IO failed", e)
            } finally {
                socket?.let { s ->
                    ignoreBleErrors { s.close() }
                    synchronized(clientLock) {
                        if (activeSppSocket === s) activeSppSocket = null
                    }
                }
                rxJob?.cancel()
                if (clientSessionGen.get() == myGen) OliveEngine.notifyBleEfinderDisconnected()
            }
        }

    override fun stopClient() {
        stopClientInternal(notifyNative = true)
    }
}
