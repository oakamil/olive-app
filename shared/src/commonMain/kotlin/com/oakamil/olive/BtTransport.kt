// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

enum class BleServerState { IDLE, ADVERTISING, CONNECTED }

enum class BtNoticeKind { BLUETOOTH_OFF, PERMISSION_DENIED, LOCATION_OFF, UNSUPPORTED }

data class BtDevice(
    val id: String,
    val name: String
)

/**
 * Platform Bluetooth transport managing the optional BLE Nordic UART (NUS) LX200 server,
 * BLE External E-Finder scanner/client, and Android paired Classic SPP External E-Finder client.
 */
interface BtTransport {
    val serverState: BleServerState
    val scanResults: List<BtDevice>
    val pairedDevices: List<BtDevice> get() = emptyList()
    val isScanning: Boolean
    val scanNotice: BtNoticeKind?
    val serverAlert: BtNoticeKind?

    fun dismissServerAlert() {}
    fun startServer() {}
    fun stopServer() {}
    fun startScan() {}
    fun stopScan() {}
    fun refreshPairedDevices() {}
    fun connectClient(deviceId: String) {}
    fun connectSppClient(deviceId: String) {}
    fun stopClient() {}
    fun stopAll() {
        dismissServerAlert()
        stopServer()
        stopScan()
        stopClient()
    }
}

object NoOpBtTransport : BtTransport {
    override val serverState: BleServerState = BleServerState.IDLE
    override val scanResults: List<BtDevice> = emptyList()
    override val isScanning: Boolean = false
    override val scanNotice: BtNoticeKind? = null
    override val serverAlert: BtNoticeKind? = null
}
