// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MountControlTest {

    private class InMemoryStorage : KeyValueStorage {
        private val strings = mutableMapOf<String, String>()
        private val ints = mutableMapOf<String, Int>()
        private val floats = mutableMapOf<String, Float>()
        private val booleans = mutableMapOf<String, Boolean>()
        private val stringSets = mutableMapOf<String, Set<String>>()

        override fun getString(key: String, defValue: String?): String? = strings[key] ?: defValue
        override fun putString(key: String, value: String) {
            strings[key] = value
        }

        override fun getInt(key: String, defValue: Int): Int = ints[key] ?: defValue
        override fun putInt(key: String, value: Int) {
            ints[key] = value
        }

        override fun getFloat(key: String, defValue: Float): Float = floats[key] ?: defValue
        override fun putFloat(key: String, value: Float) {
            floats[key] = value
        }

        override fun getBoolean(key: String, defValue: Boolean): Boolean = booleans[key] ?: defValue
        override fun putBoolean(key: String, value: Boolean) {
            booleans[key] = value
        }

        override fun getStringSet(key: String, defValue: Set<String>?): Set<String>? =
            stringSets[key] ?: defValue

        override fun putStringSet(key: String, value: Set<String>) {
            stringSets[key] = value
        }

        override fun contains(key: String): Boolean =
            key in strings || key in ints || key in floats || key in booleans || key in stringSets

        override fun remove(key: String) {
            strings.remove(key)
            ints.remove(key)
            floats.remove(key)
            booleans.remove(key)
            stringSets.remove(key)
        }
    }

    @Test
    fun mountUiStateParsesAllTwelveEngineVariantsAndFallsBackToDisabled() {
        val expected = listOf(
            "Disabled" to MountUiState.DISABLED,
            "Connecting" to MountUiState.CONNECTING,
            "Connected" to MountUiState.CONNECTED,
            "NeedsCalibration" to MountUiState.NEEDS_CALIBRATION,
            "Calibrating" to MountUiState.CALIBRATING,
            "AtZero" to MountUiState.AT_ZERO,
            "Parked" to MountUiState.PARKED,
            "Slewing" to MountUiState.SLEWING,
            "Centering" to MountUiState.CENTERING,
            "Tracking" to MountUiState.TRACKING,
            "TrackingNoSolve" to MountUiState.TRACKING_NO_SOLVE,
            "Reconnecting" to MountUiState.RECONNECTING
        )
        assertEquals(MountUiState.entries.size, expected.size)
        for ((raw, state) in expected) {
            assertEquals(state, MountUiState.fromRaw(raw))
        }
        assertEquals(MountUiState.DISABLED, MountUiState.fromRaw(null))
        assertEquals(MountUiState.DISABLED, MountUiState.fromRaw(""))
        assertEquals(MountUiState.DISABLED, MountUiState.fromRaw("UnknownState"))
    }

    @Test
    fun mountUiStateFlagsReflectActiveSlewGoToAndManualSlewEligibility() {
        assertFalse(MountUiState.DISABLED.isEnabled)
        assertTrue(MountUiState.CONNECTING.isEnabled)
        assertTrue(MountUiState.CONNECTING.isConnecting)
        assertTrue(MountUiState.RECONNECTING.isConnecting)
        assertTrue(MountUiState.RECONNECTING.isWarning)
        assertTrue(MountUiState.TRACKING_NO_SOLVE.isWarning)
        assertTrue(MountUiState.NEEDS_CALIBRATION.isWarning)
        assertFalse(MountUiState.TRACKING.isWarning)
        assertTrue(MountUiState.SLEWING.isSlewActive)
        assertTrue(MountUiState.CENTERING.isSlewActive)
        assertTrue(MountUiState.CALIBRATING.isSlewActive)
        assertFalse(MountUiState.TRACKING.isSlewActive)

        assertFalse(MountUiState.DISABLED.canAcceptGoTo)
        assertFalse(MountUiState.CONNECTING.canAcceptGoTo)
        assertFalse(MountUiState.RECONNECTING.canAcceptGoTo)
        assertFalse(MountUiState.CALIBRATING.canAcceptGoTo)
        assertFalse(MountUiState.NEEDS_CALIBRATION.canAcceptGoTo)
        assertTrue(MountUiState.CONNECTED.canAcceptGoTo)
        assertTrue(MountUiState.TRACKING.canAcceptGoTo)
        assertTrue(MountUiState.PARKED.canAcceptGoTo)

        assertFalse(MountUiState.DISABLED.isAvailableForManualSlew)
        assertFalse(MountUiState.CONNECTING.isAvailableForManualSlew)
        assertFalse(MountUiState.RECONNECTING.isAvailableForManualSlew)
        assertFalse(MountUiState.CALIBRATING.isAvailableForManualSlew)
        assertTrue(MountUiState.NEEDS_CALIBRATION.isAvailableForManualSlew)
        assertTrue(MountUiState.CONNECTED.isAvailableForManualSlew)
        assertTrue(MountUiState.TRACKING.isAvailableForManualSlew)
    }

    @Test
    fun supportedMountPresetsAndLegacyIdLookupWork() {
        assertEquals(3, SupportedMount.entries.size)
        assertEquals("10.10.100.254", SupportedMount.IOPTRON_WIFI.defaultHost)
        assertEquals(8899, SupportedMount.IOPTRON_WIFI.defaultPort)
        assertEquals("1.2.3.4", SupportedMount.CELESTRON_NEXSTAR_WIFI.defaultHost)
        assertEquals(2000, SupportedMount.CELESTRON_NEXSTAR_WIFI.defaultPort)
        assertEquals("192.168.4.1", SupportedMount.SKYWATCHER_SYNSCAN_WIFI.defaultHost)
        assertEquals(11880, SupportedMount.SKYWATCHER_SYNSCAN_WIFI.defaultPort)

        assertEquals(SupportedMount.IOPTRON_WIFI, SupportedMount.fromId("ioptron"))
        assertEquals(SupportedMount.IOPTRON_WIFI, SupportedMount.fromId("ioptron_wifi"))
        assertEquals(SupportedMount.CELESTRON_NEXSTAR_WIFI, SupportedMount.fromId("celestron"))
        assertEquals(SupportedMount.SKYWATCHER_SYNSCAN_WIFI, SupportedMount.fromId("skywatcher"))
        assertEquals(SupportedMount.IOPTRON_WIFI, SupportedMount.fromId("unknown"))
    }

    @Test
    fun disclaimerAcceptanceRequiresExactPhrase() {
        assertTrue(isMountDisclaimerAccepted("I ACCEPT"))
        assertTrue(isMountDisclaimerAccepted("  I ACCEPT  "))
        assertFalse(isMountDisclaimerAccepted("i accept"))
        assertFalse(isMountDisclaimerAccepted("ACCEPT"))
        assertFalse(isMountDisclaimerAccepted("I ACCEPT THIS"))
        assertFalse(isMountDisclaimerAccepted(""))
    }

    @Test
    fun validateMountEndpointAcceptsValidHostsAndPortsAndRejectsInvalidInputs() {
        assertEquals("10.10.100.254" to 8899, validateMountEndpoint("  10.10.100.254 ", " 8899 "))
        assertEquals("ioptron.local" to 1, validateMountEndpoint("ioptron.local", "1"))
        assertEquals("1.2.3.4" to 2000, validateMountEndpoint("1.2.3.4", "2000"))
        assertEquals("192.168.4.1" to 11880, validateMountEndpoint("192.168.4.1", "11880"))

        assertNull(validateMountEndpoint("", "8899"))
        assertNull(validateMountEndpoint("   ", "8899"))
        assertNull(validateMountEndpoint("10.10.100.254:8899", "8899"))
        assertNull(validateMountEndpoint("http://10.10.100.254", "8899"))
        assertNull(validateMountEndpoint("10.10 100.254", "8899"))
        assertNull(validateMountEndpoint("10.10.100.254\u0000", "8899"))
        assertNull(validateMountEndpoint("10.10.100.254\u0007", "8899"))
        assertNull(validateMountEndpoint("10.10.100.254\u001b", "8899"))
        assertNull(validateMountEndpoint("10.10.100.254", "0"))
        assertNull(validateMountEndpoint("10.10.100.254", "65536"))
        assertNull(validateMountEndpoint("10.10.100.254", "-1"))
        assertNull(validateMountEndpoint("10.10.100.254", "abc"))
        assertNull(validateMountEndpoint("10.10.100.254", ""))
    }

    @Test
    fun canOpenMountControlRequiresOptInAndRunningEngineWithoutSolveGate() {
        assertFalse(
            canOpenMountControl(
                mountControlEnabled = false,
                isEngineRunning = true,
                isStarting = false,
                isStopping = false
            )
        )
        assertFalse(
            canOpenMountControl(
                mountControlEnabled = true,
                isEngineRunning = false,
                isStarting = false,
                isStopping = false
            )
        )
        assertFalse(
            canOpenMountControl(
                mountControlEnabled = true,
                isEngineRunning = true,
                isStarting = true,
                isStopping = false
            )
        )
        assertFalse(
            canOpenMountControl(
                mountControlEnabled = true,
                isEngineRunning = true,
                isStarting = false,
                isStopping = true
            )
        )
        assertTrue(
            canOpenMountControl(
                mountControlEnabled = true,
                isEngineRunning = true,
                isStarting = false,
                isStopping = false
            )
        )
    }

    @Test
    fun canTriggerGoToEnforcesMountGotoReadyAndPushToPassthrough() {
        val pushTo = EngineStats(mountState = MountUiState.DISABLED, mountGotoReady = false)
        val classBNotReady =
            EngineStats(mountState = MountUiState.NEEDS_CALIBRATION, mountGotoReady = false)
        val connectedNotReady =
            EngineStats(mountState = MountUiState.CONNECTED, mountGotoReady = false)
        val classBReadyConnected =
            EngineStats(mountState = MountUiState.CONNECTED, mountGotoReady = true)
        val classBCalibrating =
            EngineStats(mountState = MountUiState.CALIBRATING, mountGotoReady = true)
        val reconnecting =
            EngineStats(mountState = MountUiState.RECONNECTING, mountGotoReady = true)
        val trackingReady = EngineStats(mountState = MountUiState.TRACKING, mountGotoReady = true)

        assertFalse(canTriggerGoTo(isEngineRunning = false, stats = pushTo))
        assertTrue(canTriggerGoTo(isEngineRunning = true, stats = pushTo))
        assertTrue(
            canTriggerGoTo(
                isEngineRunning = true,
                stats = pushTo,
                mountControlEnabled = false
            )
        )
        assertFalse(
            canTriggerGoTo(
                isEngineRunning = true,
                stats = pushTo,
                hasPendingConnect = true
            )
        )
        assertFalse(canTriggerGoTo(isEngineRunning = true, stats = classBNotReady))
        assertFalse(canTriggerGoTo(isEngineRunning = true, stats = connectedNotReady))
        assertFalse(canTriggerGoTo(isEngineRunning = true, stats = classBCalibrating))
        assertFalse(canTriggerGoTo(isEngineRunning = true, stats = reconnecting))
        assertFalse(
            canTriggerGoTo(
                isEngineRunning = true,
                stats = trackingReady,
                mountControlEnabled = false
            )
        )
        assertTrue(canTriggerGoTo(isEngineRunning = true, stats = classBReadyConnected))
        assertTrue(canTriggerGoTo(isEngineRunning = true, stats = trackingReady))
    }

    @Test
    fun settingsManagerPersistsPerMountEndpointsLegacyFallbackAndFlags() {
        val storage = InMemoryStorage()
        storage.putString("mount_type", "ioptron_wifi")
        storage.putString("mount_host", "192.168.1.77")
        storage.putInt("mount_port", 9900)
        val sm = SettingsManager(storage)

        assertFalse(sm.mountControlEnabled)
        assertEquals(SupportedMount.IOPTRON_WIFI.id, sm.mountType)
        sm.mountType = "ioptron_wifi"
        assertEquals("ioptron", storage.getString("mount_type", null))
        assertEquals("192.168.1.77", sm.getMountHost(SupportedMount.IOPTRON_WIFI))
        assertEquals(9900, sm.getMountPort(SupportedMount.IOPTRON_WIFI))
        assertEquals("1.2.3.4", sm.getMountHost(SupportedMount.CELESTRON_NEXSTAR_WIFI))
        assertEquals(2000, sm.getMountPort(SupportedMount.CELESTRON_NEXSTAR_WIFI))
        assertEquals("192.168.4.1", sm.getMountHost(SupportedMount.SKYWATCHER_SYNSCAN_WIFI))
        assertEquals(11880, sm.getMountPort(SupportedMount.SKYWATCHER_SYNSCAN_WIFI))
        assertEquals(5, sm.mountManualSpeed)
        assertTrue(sm.mountClosedLoopGoto)

        sm.mountControlEnabled = true
        assertTrue(sm.mountControlEnabled)

        sm.setMountHost(SupportedMount.CELESTRON_NEXSTAR_WIFI, "192.168.1.88")
        sm.setMountPort(SupportedMount.CELESTRON_NEXSTAR_WIFI, 2001)
        assertEquals("192.168.1.88", sm.getMountHost(SupportedMount.CELESTRON_NEXSTAR_WIFI))
        assertEquals(2001, sm.getMountPort(SupportedMount.CELESTRON_NEXSTAR_WIFI))
        assertEquals("192.168.1.77", sm.getMountHost(SupportedMount.IOPTRON_WIFI))

        sm.setMountPort(SupportedMount.SKYWATCHER_SYNSCAN_WIFI, 0)
        assertEquals(11880, sm.getMountPort(SupportedMount.SKYWATCHER_SYNSCAN_WIFI))
        sm.setMountHost(SupportedMount.SKYWATCHER_SYNSCAN_WIFI, "bad:host")
        assertEquals("192.168.4.1", sm.getMountHost(SupportedMount.SKYWATCHER_SYNSCAN_WIFI))

        sm.mountManualSpeed = 99
        assertEquals(9, sm.mountManualSpeed)
        sm.mountManualSpeed = 0
        assertEquals(1, sm.mountManualSpeed)
    }

    @Test
    fun canUpdateMountClosedLoopGotoBlocksDisconnectedConnectingAndSlewingStates() {
        val tracking = EngineStats(mountState = MountUiState.TRACKING)
        val connected = EngineStats(mountState = MountUiState.CONNECTED)
        val disabled = EngineStats(mountState = MountUiState.DISABLED)
        val connecting = EngineStats(mountState = MountUiState.CONNECTING)
        val reconnecting = EngineStats(mountState = MountUiState.RECONNECTING)
        val slewing = EngineStats(mountState = MountUiState.SLEWING)
        val centering = EngineStats(mountState = MountUiState.CENTERING)
        val calibrating = EngineStats(mountState = MountUiState.CALIBRATING)

        assertTrue(
            canUpdateMountClosedLoopGoto(
                isEngineRunning = true,
                stats = tracking,
                hasActiveEndpoint = true
            )
        )
        assertTrue(
            canUpdateMountClosedLoopGoto(
                isEngineRunning = true,
                stats = connected,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canUpdateMountClosedLoopGoto(
                isEngineRunning = false,
                stats = tracking,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canUpdateMountClosedLoopGoto(
                isEngineRunning = true,
                stats = tracking,
                hasActiveEndpoint = false
            )
        )
        assertFalse(
            canUpdateMountClosedLoopGoto(
                isEngineRunning = true,
                stats = disabled,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canUpdateMountClosedLoopGoto(
                isEngineRunning = true,
                stats = connecting,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canUpdateMountClosedLoopGoto(
                isEngineRunning = true,
                stats = reconnecting,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canUpdateMountClosedLoopGoto(
                isEngineRunning = true,
                stats = slewing,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canUpdateMountClosedLoopGoto(
                isEngineRunning = true,
                stats = centering,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canUpdateMountClosedLoopGoto(
                isEngineRunning = true,
                stats = calibrating,
                hasActiveEndpoint = true
            )
        )
    }

    @Test
    fun engineStatsFromJsonParsesMountTelemetryAndGotoReady() {
        val active = EngineStats.fromJson(
            JSONObject(
                """
                {
                  "status": "Solving",
                  "ra": 83.82,
                  "dec": -5.39,
                  "mount_state": "NeedsCalibration",
                  "mount_model": "Celestron AUX (MC v7.19)",
                  "mount_notice": "Initial plate solve required before GoTo",
                  "mount_goto_ready": false
                }
                """.trimIndent()
            )
        )
        assertEquals(MountUiState.NEEDS_CALIBRATION, active.mountState)
        assertEquals("Celestron AUX (MC v7.19)", active.mountModel)
        assertEquals("Initial plate solve required before GoTo", active.mountNotice)
        assertFalse(active.mountGotoReady)

        val ready = EngineStats.fromJson(
            JSONObject(
                """
                {
                  "status": "Solving",
                  "mount_state": "Calibrating",
                  "mount_model": "AZ-GTi",
                  "mount_goto_ready": true
                }
                """.trimIndent()
            )
        )
        assertEquals(MountUiState.CALIBRATING, ready.mountState)
        assertEquals("AZ-GTi", ready.mountModel)
        assertTrue(ready.mountGotoReady)

        val nulls = EngineStats.fromJson(
            JSONObject(
                """
                {
                  "status": "Idle",
                  "mount_state": null,
                  "mount_model": null,
                  "mount_notice": "   ",
                  "mount_goto_ready": null
                }
                """.trimIndent()
            )
        )
        assertEquals(MountUiState.DISABLED, nulls.mountState)
        assertNull(nulls.mountModel)
        assertNull(nulls.mountNotice)
        assertFalse(nulls.mountGotoReady)

        val omitted = EngineStats.fromJson(JSONObject("{}"))
        assertEquals(MountUiState.DISABLED, omitted.mountState)
        assertNull(omitted.mountModel)
        assertNull(omitted.mountNotice)
        assertFalse(omitted.mountGotoReady)
    }
}
