// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.oakamil.olive.cinterop.olive_ios_ble_efinder_connected
import com.oakamil.olive.cinterop.olive_ios_ble_efinder_disconnected
import com.oakamil.olive.cinterop.olive_ios_ble_efinder_pop_tx
import com.oakamil.olive.cinterop.olive_ios_ble_efinder_push_rx
import com.oakamil.olive.cinterop.olive_ios_ble_lx200_close
import com.oakamil.olive.cinterop.olive_ios_ble_lx200_feed
import com.oakamil.olive.cinterop.olive_ios_ble_lx200_open
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.CoreBluetooth.CBATTErrorSuccess
import platform.CoreBluetooth.CBATTRequest
import platform.CoreBluetooth.CBAdvertisementDataLocalNameKey
import platform.CoreBluetooth.CBAdvertisementDataServiceUUIDsKey
import platform.CoreBluetooth.CBAttributePermissionsWriteable
import platform.CoreBluetooth.CBCentral
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCentralManagerDelegateProtocol
import platform.CoreBluetooth.CBCharacteristic
import platform.CoreBluetooth.CBCharacteristicPropertyNotify
import platform.CoreBluetooth.CBCharacteristicPropertyWrite
import platform.CoreBluetooth.CBCharacteristicPropertyWriteWithoutResponse
import platform.CoreBluetooth.CBCharacteristicWriteWithResponse
import platform.CoreBluetooth.CBCharacteristicWriteWithoutResponse
import platform.CoreBluetooth.CBManagerState
import platform.CoreBluetooth.CBManagerStatePoweredOff
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBManagerStateUnauthorized
import platform.CoreBluetooth.CBManagerStateUnsupported
import platform.CoreBluetooth.CBMutableCharacteristic
import platform.CoreBluetooth.CBMutableService
import platform.CoreBluetooth.CBPeripheral
import platform.CoreBluetooth.CBPeripheralDelegateProtocol
import platform.CoreBluetooth.CBPeripheralManager
import platform.CoreBluetooth.CBPeripheralManagerDelegateProtocol
import platform.CoreBluetooth.CBService
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.Foundation.create
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.time.Duration.Companion.milliseconds

private const val NUS_SERVICE_UUID_STR = "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"
private const val NUS_RX_UUID_STR = "6E400002-B5A3-F393-E0A9-E50E24DCCA9E"
private const val NUS_TX_UUID_STR = "6E400003-B5A3-F393-E0A9-E50E24DCCA9E"

private const val BLE_CHUNK_SIZE = 20
private const val BLE_FEED_OUT_CAP = 4096
private const val SERVER_ADVERTISE_MS = 60_000L
private const val CLIENT_SCAN_MS = 10_000L

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ByteArray.toNSData(): NSData {
    if (isEmpty()) return NSData()
    return usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArraySafe(): ByteArray {
    val len = length.toInt()
    val ptr = bytes ?: return ByteArray(0)
    if (len <= 0) return ByteArray(0)
    return ptr.readBytes(len)
}

private fun noticeForState(state: CBManagerState): BtNoticeKind? = when (state) {
    CBManagerStatePoweredOff -> BtNoticeKind.BLUETOOTH_OFF
    CBManagerStateUnauthorized -> BtNoticeKind.PERMISSION_DENIED
    CBManagerStateUnsupported -> BtNoticeKind.UNSUPPORTED
    else -> null
}

/**
 * iOS CoreBluetooth Nordic UART (NUS) transport supporting both the single-client LX200 peripheral
 * server (60 s timed advertising window) and the External E-Finder central scanner/client.
 *
 * Managers are instantiated lazily on demand so cold app launch never triggers iOS's Bluetooth
 * permission prompt. All delegate callbacks run on a dedicated serial GCD queue.
 */
@OptIn(ExperimentalForeignApi::class, ExperimentalAtomicApi::class)
class IosBleTransport : BtTransport {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val bleQueue = dispatch_queue_create("com.oakamil.olive.ble", null)
    private val nusServiceUuid = CBUUID.UUIDWithString(NUS_SERVICE_UUID_STR)
    private val nusRxUuid = CBUUID.UUIDWithString(NUS_RX_UUID_STR)
    private val nusTxUuid = CBUUID.UUIDWithString(NUS_TX_UUID_STR)

    override var serverState by mutableStateOf(BleServerState.IDLE)
        private set
    override var scanResults by mutableStateOf<List<BtDevice>>(emptyList())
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

    // --- BLE LX200 Peripheral Server ---

    private var peripheralManager: CBPeripheralManager? = null
    private var serverTxChar: CBMutableCharacteristic? = null
    private var activeCentral: CBCentral? = null
    private var pendingStartServer = false
    private var serverGen = 0
    private val serverTxQueue = ArrayDeque<ByteArray>()
    private var advTimeoutJob: Job? = null

    private fun tryStartServerOnQueue(peripheral: CBPeripheralManager) {
        when (peripheral.state) {
            CBManagerStatePoweredOn -> addNusServiceOnQueue(peripheral)
            else -> noticeForState(peripheral.state)?.let { notice ->
                stopServerOnQueue()
                scope.launch { serverAlert = notice }
            }
        }
    }

    private val serverDelegate = object : NSObject(), CBPeripheralManagerDelegateProtocol {
        override fun peripheralManagerDidUpdateState(peripheral: CBPeripheralManager) {
            if (pendingStartServer) {
                tryStartServerOnQueue(peripheral)
            } else if (peripheral.state != CBManagerStatePoweredOn &&
                (serverTxChar != null || activeCentral != null)
            ) {
                stopServerOnQueue()
            }
        }

        override fun peripheralManager(
            peripheral: CBPeripheralManager,
            didAddService: CBService,
            error: NSError?
        ) {
            if (error != null || !pendingStartServer) {
                stopServerOnQueue()
                return
            }
            pendingStartServer = false
            val gen = serverGen
            peripheral.startAdvertising(
                mapOf(
                    CBAdvertisementDataServiceUUIDsKey to listOf(nusServiceUuid),
                    CBAdvertisementDataLocalNameKey to "Olive"
                )
            )
            scope.launch {
                serverState = BleServerState.ADVERTISING
                advTimeoutJob?.cancel()
                advTimeoutJob = launch {
                    delay(SERVER_ADVERTISE_MS.milliseconds)
                    dispatch_async(bleQueue) {
                        if (serverGen == gen && activeCentral == null) stopServerOnQueue()
                    }
                }
            }
        }

        @ObjCSignatureOverride
        override fun peripheralManager(
            peripheral: CBPeripheralManager,
            central: CBCentral,
            didSubscribeToCharacteristic: CBCharacteristic
        ) {
            if (didSubscribeToCharacteristic.UUID != nusTxUuid || activeCentral != null) return
            if (!olive_ios_ble_lx200_open()) {
                stopServerOnQueue()
                return
            }
            activeCentral = central
            peripheral.stopAdvertising()
            scope.launch {
                advTimeoutJob?.cancel()
                advTimeoutJob = null
                serverState = BleServerState.CONNECTED
            }
        }

        @ObjCSignatureOverride
        override fun peripheralManager(
            peripheral: CBPeripheralManager,
            central: CBCentral,
            didUnsubscribeFromCharacteristic: CBCharacteristic
        ) {
            if (activeCentral?.identifier == central.identifier) stopServerOnQueue()
        }

        override fun peripheralManager(
            peripheral: CBPeripheralManager,
            didReceiveWriteRequests: List<*>
        ) {
            val firstReq = didReceiveWriteRequests.firstOrNull() as? CBATTRequest ?: return
            peripheral.respondToRequest(firstReq, withResult = CBATTErrorSuccess)
            val current = activeCentral ?: return
            for (raw in didReceiveWriteRequests) {
                val req = raw as? CBATTRequest ?: continue
                if (req.central.identifier != current.identifier || req.characteristic.UUID != nusRxUuid) {
                    continue
                }
                val input = req.value?.toByteArraySafe() ?: continue
                if (input.isEmpty()) continue
                val reply = feedLx200Bytes(input)
                if (reply == null) {
                    stopServerOnQueue()
                    return
                }
                for (i in reply.indices step BLE_CHUNK_SIZE) {
                    serverTxQueue.addLast(
                        reply.copyOfRange(
                            i,
                            (i + BLE_CHUNK_SIZE).coerceAtMost(reply.size)
                        )
                    )
                }
                drainServerTxOnQueue(peripheral)
            }
        }

        override fun peripheralManagerIsReadyToUpdateSubscribers(peripheral: CBPeripheralManager) {
            drainServerTxOnQueue(peripheral)
        }
    }

    private fun feedLx200Bytes(input: ByteArray): ByteArray? = memScoped {
        val outBuf = allocArray<kotlinx.cinterop.UByteVar>(BLE_FEED_OUT_CAP)
        val n = input.usePinned { pinned ->
            olive_ios_ble_lx200_feed(
                pinned.addressOf(0).reinterpret(),
                input.size.toULong(),
                outBuf,
                BLE_FEED_OUT_CAP.toULong()
            )
        }
        when {
            n < 0 -> null
            n == 0 -> ByteArray(0)
            else -> outBuf.readBytes(n)
        }
    }

    private fun drainServerTxOnQueue(peripheral: CBPeripheralManager) {
        val central = activeCentral ?: return
        val tx = serverTxChar ?: return
        while (serverTxQueue.isNotEmpty()) {
            val chunk = serverTxQueue.first()
            if (peripheral.updateValue(
                    chunk.toNSData(),
                    forCharacteristic = tx,
                    onSubscribedCentrals = listOf(central)
                )
            ) {
                serverTxQueue.removeFirst()
            } else {
                break
            }
        }
    }

    private fun addNusServiceOnQueue(peripheral: CBPeripheralManager) {
        serverGen++
        peripheral.stopAdvertising()
        peripheral.removeAllServices()
        val rx = CBMutableCharacteristic(
            type = nusRxUuid,
            properties = CBCharacteristicPropertyWrite or CBCharacteristicPropertyWriteWithoutResponse,
            value = null,
            permissions = CBAttributePermissionsWriteable
        )
        val tx = CBMutableCharacteristic(
            type = nusTxUuid,
            properties = CBCharacteristicPropertyNotify,
            value = null,
            permissions = 0uL
        )
        val svc = CBMutableService(type = nusServiceUuid, primary = true)
        svc.setCharacteristics(listOf(rx, tx))
        serverTxChar = tx
        peripheral.addService(svc)
    }

    private fun stopServerOnQueue() {
        serverGen++
        pendingStartServer = false
        activeCentral = null
        serverTxQueue.clear()
        serverTxChar = null
        peripheralManager?.takeIf { it.state == CBManagerStatePoweredOn }?.let { pm ->
            pm.stopAdvertising()
            pm.removeAllServices()
        }
        olive_ios_ble_lx200_close()
        scope.launch {
            advTimeoutJob?.cancel()
            advTimeoutJob = null
            serverState = BleServerState.IDLE
        }
    }

    override fun startServer() {
        dispatch_async(bleQueue) {
            if (pendingStartServer || serverTxChar != null || activeCentral != null) return@dispatch_async
            pendingStartServer = true
            val pm = peripheralManager ?: CBPeripheralManager(
                delegate = serverDelegate,
                queue = bleQueue
            ).also {
                peripheralManager = it
            }
            tryStartServerOnQueue(pm)
        }
    }

    override fun stopServer() {
        dispatch_async(bleQueue) { stopServerOnQueue() }
    }

    // --- BLE External E-Finder Scanner & Client ---

    private var centralManager: CBCentralManager? = null
    private var pendingScan = false
    private var scanningOnQueue = false
    private var scanTimeoutJob: Job? = null
    private val discoveredPeripherals = LinkedHashMap<String, CBPeripheral>()
    private val discoveredNames = LinkedHashMap<String, String>()

    @Volatile
    private var clientJob: Job? = null
    private val clientSessionGen = AtomicInt(0)
    private var activePeripheral: CBPeripheral? = null
    private var clientReadyDeferred: CompletableDeferred<CBCharacteristic?>? = null
    private var clientWriteDeferred: CompletableDeferred<Boolean>? = null
    private var clientPendingNoRespWrite: (() -> Unit)? = null

    private fun failClientOnQueue(notifyNative: Boolean = true) {
        activePeripheral = null
        clientReadyDeferred?.complete(null)
        clientReadyDeferred = null
        clientWriteDeferred?.complete(false)
        clientWriteDeferred = null
        clientPendingNoRespWrite = null
        if (notifyNative) olive_ios_ble_efinder_disconnected()
    }

    private fun tryStartScanOnQueue(central: CBCentralManager) {
        when (central.state) {
            CBManagerStatePoweredOn -> beginScanOnQueue(central)
            else -> noticeForState(central.state)?.let { notice ->
                pendingScan = false
                scope.launch { scanNotice = notice }
            }
        }
    }

    private val clientDelegate =
        object : NSObject(), CBCentralManagerDelegateProtocol, CBPeripheralDelegateProtocol {

            override fun centralManagerDidUpdateState(central: CBCentralManager) {
                if (pendingScan) {
                    tryStartScanOnQueue(central)
                } else if (central.state != CBManagerStatePoweredOn) {
                    discoveredPeripherals.clear()
                    discoveredNames.clear()
                    if (activePeripheral != null) {
                        activePeripheral?.delegate = null
                        failClientOnQueue(notifyNative = true)
                    }
                    val wasScanning = scanningOnQueue
                    if (wasScanning) {
                        scanningOnQueue = false
                        central.stopScan()
                    }
                    val notice = noticeForState(central.state)
                    scope.launch {
                        scanResults = emptyList()
                        if (wasScanning) {
                            scanTimeoutJob?.cancel()
                            scanTimeoutJob = null
                            isScanning = false
                            if (notice != null) scanNotice = notice
                        }
                    }
                }
            }

            @Suppress("LocalVariableName")
            override fun centralManager(
                central: CBCentralManager,
                didDiscoverPeripheral: CBPeripheral,
                advertisementData: Map<Any?, *>,
                RSSI: NSNumber
            ) {
                if (!scanningOnQueue) return
                val id = didDiscoverPeripheral.identifier.UUIDString
                val advName = (advertisementData[CBAdvertisementDataLocalNameKey] as? String)
                    ?.trim()?.takeIf { it.isNotEmpty() }
                val devName = didDiscoverPeripheral.name?.trim()?.takeIf { it.isNotEmpty() }
                val display = advName ?: devName ?: "Olive"
                discoveredPeripherals[id] = didDiscoverPeripheral
                if (discoveredNames[id] != display) {
                    discoveredNames[id] = display
                    val snapshot =
                        discoveredNames.entries.map { BtDevice(it.key, it.value) }
                    scope.launch { scanResults = snapshot }
                }
            }

            override fun centralManager(
                central: CBCentralManager,
                didConnectPeripheral: CBPeripheral
            ) {
                if (didConnectPeripheral.identifier != activePeripheral?.identifier) return
                didConnectPeripheral.delegate = this
                didConnectPeripheral.discoverServices(listOf(nusServiceUuid))
            }

            @ObjCSignatureOverride
            override fun centralManager(
                central: CBCentralManager,
                didFailToConnectPeripheral: CBPeripheral,
                error: NSError?
            ) {
                if (didFailToConnectPeripheral.identifier == activePeripheral?.identifier) {
                    failClientOnQueue()
                }
            }

            @ObjCSignatureOverride
            override fun centralManager(
                central: CBCentralManager,
                didDisconnectPeripheral: CBPeripheral,
                error: NSError?
            ) {
                if (didDisconnectPeripheral.identifier == activePeripheral?.identifier) {
                    failClientOnQueue()
                }
            }

            override fun peripheral(peripheral: CBPeripheral, didDiscoverServices: NSError?) {
                val nus = if (didDiscoverServices == null) {
                    peripheral.services?.filterIsInstance<CBService>()
                        ?.firstOrNull { it.UUID == nusServiceUuid }
                } else null
                if (nus == null) {
                    failClientOnQueue()
                    return
                }
                peripheral.discoverCharacteristics(listOf(nusRxUuid, nusTxUuid), forService = nus)
            }

            override fun peripheral(
                peripheral: CBPeripheral,
                didDiscoverCharacteristicsForService: CBService,
                error: NSError?
            ) {
                val chars = if (error == null) {
                    didDiscoverCharacteristicsForService.characteristics
                        ?.filterIsInstance<CBCharacteristic>().orEmpty()
                } else emptyList()
                val rx = chars.firstOrNull { it.UUID == nusRxUuid }
                val tx = chars.firstOrNull { it.UUID == nusTxUuid }
                if (rx == null || tx == null) {
                    failClientOnQueue()
                    return
                }
                peripheral.setNotifyValue(true, forCharacteristic = tx)
            }

            @ObjCSignatureOverride
            override fun peripheral(
                peripheral: CBPeripheral,
                didUpdateNotificationStateForCharacteristic: CBCharacteristic,
                error: NSError?
            ) {
                if (didUpdateNotificationStateForCharacteristic.UUID != nusTxUuid) return
                val rx =
                    if (error == null && didUpdateNotificationStateForCharacteristic.isNotifying) {
                        peripheral.services?.filterIsInstance<CBService>()
                            ?.firstOrNull { it.UUID == nusServiceUuid }
                            ?.characteristics?.filterIsInstance<CBCharacteristic>()
                            ?.firstOrNull { it.UUID == nusRxUuid }
                    } else null
                clientReadyDeferred?.complete(rx)
                clientReadyDeferred = null
            }

            @ObjCSignatureOverride
            override fun peripheral(
                peripheral: CBPeripheral,
                didUpdateValueForCharacteristic: CBCharacteristic,
                error: NSError?
            ) {
                if (error != null || didUpdateValueForCharacteristic.UUID != nusTxUuid) return
                val bytes = didUpdateValueForCharacteristic.value?.toByteArraySafe() ?: return
                if (bytes.isEmpty()) return
                bytes.usePinned { pinned ->
                    olive_ios_ble_efinder_push_rx(
                        pinned.addressOf(0).reinterpret(),
                        bytes.size.toULong()
                    )
                }
            }

            @ObjCSignatureOverride
            override fun peripheral(
                peripheral: CBPeripheral,
                didWriteValueForCharacteristic: CBCharacteristic,
                error: NSError?
            ) {
                clientWriteDeferred?.complete(error == null)
                clientWriteDeferred = null
            }

            override fun peripheralIsReadyToSendWriteWithoutResponse(peripheral: CBPeripheral) {
                val action = clientPendingNoRespWrite ?: return
                clientPendingNoRespWrite = null
                action()
                clientWriteDeferred?.complete(true)
                clientWriteDeferred = null
            }

            override fun peripheral(peripheral: CBPeripheral, didModifyServices: List<*>) {
                val invalidatedNus = didModifyServices.filterIsInstance<CBService>()
                    .any { it.UUID == nusServiceUuid }
                if (invalidatedNus) failClientOnQueue()
            }
        }

    private fun beginScanOnQueue(central: CBCentralManager) {
        pendingScan = false
        scanningOnQueue = true
        discoveredPeripherals.clear()
        discoveredNames.clear()
        scope.launch {
            scanNotice = null
            scanResults = emptyList()
            isScanning = true
            scanTimeoutJob?.cancel()
            scanTimeoutJob = launch {
                delay(CLIENT_SCAN_MS.milliseconds)
                stopScan()
            }
        }
        central.scanForPeripheralsWithServices(listOf(nusServiceUuid), options = null)
    }

    override fun startScan() {
        scanNotice = null
        scanResults = emptyList()
        dispatch_async(bleQueue) {
            pendingScan = true
            val cm = centralManager ?: CBCentralManager(
                delegate = clientDelegate,
                queue = bleQueue
            ).also {
                centralManager = it
            }
            tryStartScanOnQueue(cm)
        }
    }

    override fun stopScan() {
        dispatch_async(bleQueue) {
            pendingScan = false
            scanningOnQueue = false
            centralManager?.stopScan()
            scope.launch {
                scanTimeoutJob?.cancel()
                scanTimeoutJob = null
                isScanning = false
            }
        }
    }

    private fun stopClientInternal(notifyNative: Boolean): Int {
        val nextGen = clientSessionGen.incrementAndFetch()
        if (notifyNative) olive_ios_ble_efinder_disconnected()
        clientJob?.cancel()
        clientJob = null
        dispatch_async(bleQueue) {
            if (clientSessionGen.load() != nextGen) return@dispatch_async
            val p = activePeripheral
            p?.delegate = null
            failClientOnQueue(notifyNative = notifyNative)
            if (p != null) centralManager?.cancelPeripheralConnection(p)
        }
        return nextGen
    }

    override fun connectClient(deviceId: String) {
        stopScan()
        val myGen = stopClientInternal(notifyNative = false)
        clientJob = scope.launch(Dispatchers.IO) {
            if (clientSessionGen.load() != myGen) return@launch
            val ready = CompletableDeferred<CBCharacteristic?>()
            val peripheralDeferred = CompletableDeferred<CBPeripheral?>()
            dispatch_async(bleQueue) {
                if (clientSessionGen.load() != myGen) {
                    peripheralDeferred.complete(null)
                    ready.complete(null)
                    return@dispatch_async
                }
                val cm = centralManager
                val p = discoveredPeripherals[deviceId]
                if (cm == null || cm.state != CBManagerStatePoweredOn || p == null) {
                    peripheralDeferred.complete(null)
                    ready.complete(null)
                    olive_ios_ble_efinder_disconnected()
                } else {
                    activePeripheral = p
                    clientReadyDeferred = ready
                    peripheralDeferred.complete(p)
                    cm.connectPeripheral(p, options = null)
                }
            }
            val peripheral = peripheralDeferred.await() ?: return@launch
            try {
                val rxChar = ready.await() ?: return@launch
                olive_ios_ble_efinder_connected()
                val useNoResp =
                    (rxChar.properties and CBCharacteristicPropertyWriteWithoutResponse) != 0uL

                while (true) {
                    val chunk = popTxChunk() ?: break
                    val written = CompletableDeferred<Boolean>()
                    dispatch_async(bleQueue) {
                        if (activePeripheral?.identifier != peripheral.identifier) {
                            written.complete(false)
                        } else if (useNoResp) {
                            val doWrite = {
                                peripheral.writeValue(
                                    chunk.toNSData(),
                                    forCharacteristic = rxChar,
                                    type = CBCharacteristicWriteWithoutResponse
                                )
                            }
                            if (peripheral.canSendWriteWithoutResponse) {
                                doWrite()
                                written.complete(true)
                            } else {
                                clientWriteDeferred = written
                                clientPendingNoRespWrite = doWrite
                            }
                        } else {
                            clientWriteDeferred = written
                            peripheral.writeValue(
                                chunk.toNSData(),
                                forCharacteristic = rxChar,
                                type = CBCharacteristicWriteWithResponse
                            )
                        }
                    }
                    if (!written.await()) break
                }
            } finally {
                dispatch_async(bleQueue) {
                    val isCurrent = clientSessionGen.load() == myGen
                    val isSameActive = activePeripheral?.identifier == peripheral.identifier
                    if (isCurrent) failClientOnQueue(notifyNative = true)
                    if (isCurrent || !isSameActive) {
                        peripheral.delegate = null
                        centralManager?.cancelPeripheralConnection(peripheral)
                    }
                }
            }
        }
    }

    private fun popTxChunk(): ByteArray? = memScoped {
        val buf = allocArray<kotlinx.cinterop.UByteVar>(BLE_CHUNK_SIZE)
        val n = olive_ios_ble_efinder_pop_tx(buf, BLE_CHUNK_SIZE.toULong())
        if (n <= 0) null else buf.readBytes(n)
    }

    override fun stopClient() {
        stopClientInternal(notifyNative = true)
    }
}
