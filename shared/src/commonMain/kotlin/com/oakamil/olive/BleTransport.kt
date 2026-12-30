// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

enum class BleServerState { IDLE, ADVERTISING, CONNECTED }

enum class BleNoticeKind { BLUETOOTH_OFF, PERMISSION_DENIED, LOCATION_OFF, UNSUPPORTED }

data class BleDiscoveredDevice(
    val id: String,
    val name: String
)

/**
 * Platform BLE Nordic UART (NUS) transport managing both the optional LX200 peripheral server
 * and the External E-Finder central scanner/client directly off [EngineBridge].
 */
interface BleTransport {
    val serverState: BleServerState
    val scanResults: List<BleDiscoveredDevice>
    val isScanning: Boolean
    val scanNotice: BleNoticeKind?
    val serverAlert: BleNoticeKind?

    fun dismissServerAlert() {}
    fun startServer() {}
    fun stopServer() {}
    fun startScan() {}
    fun stopScan() {}
    fun connectClient(deviceId: String) {}
    fun stopClient() {}
    fun stopAll() {
        dismissServerAlert()
        stopServer()
        stopScan()
        stopClient()
    }
}

object NoOpBleTransport : BleTransport {
    override val serverState: BleServerState = BleServerState.IDLE
    override val scanResults: List<BleDiscoveredDevice> = emptyList()
    override val isScanning: Boolean = false
    override val scanNotice: BleNoticeKind? = null
    override val serverAlert: BleNoticeKind? = null
}
