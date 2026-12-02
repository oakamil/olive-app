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
        assertTrue(MountUiState.AT_ZERO.canAcceptGoTo)
        assertFalse(MountUiState.AT_ZERO.isSlewActive)
        assertFalse(MountUiState.AT_ZERO.isWarning)
        assertFalse(MountUiState.PARKED.isSlewActive)
        assertFalse(MountUiState.PARKED.isWarning)

        assertFalse(MountUiState.DISABLED.isAvailableForManualSlew)
        assertFalse(MountUiState.CONNECTING.isAvailableForManualSlew)
        assertFalse(MountUiState.RECONNECTING.isAvailableForManualSlew)
        assertFalse(MountUiState.CALIBRATING.isAvailableForManualSlew)
        assertTrue(MountUiState.NEEDS_CALIBRATION.isAvailableForManualSlew)
        assertTrue(MountUiState.CONNECTED.isAvailableForManualSlew)
        assertTrue(MountUiState.TRACKING.isAvailableForManualSlew)
        assertTrue(MountUiState.AT_ZERO.isAvailableForManualSlew)
        assertTrue(MountUiState.PARKED.isAvailableForManualSlew)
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
        assertTrue(sm.mountKeepTargetCentered)
        sm.mountKeepTargetCentered = false
        assertFalse(sm.mountKeepTargetCentered)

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
    fun canModifyConnectedMountAndZeroPositionHelpersEnforceStateAndCapabilities() {
        // Level/compass Alt-Az (HAZ31): Go to Zero only.
        val haz31 = EngineStats(
            mountState = MountUiState.TRACKING,
            mountCanGotoZero = true,
            mountCanSearchZero = false,
            mountCanSetZero = false
        )
        // Mechanical home-switch EQ/dual (CEM40 / HAE43): Search Zero + Go to Zero.
        val homeSensor = EngineStats(
            mountState = MountUiState.AT_ZERO,
            mountCanGotoZero = true,
            mountCanSearchZero = true,
            mountCanSetZero = false
        )
        // Sensorless iOptron (HAE29): Go to Zero + Set Zero.
        val manualSet = EngineStats(
            mountState = MountUiState.CONNECTED,
            mountCanGotoZero = true,
            mountCanSearchZero = false,
            mountCanSetZero = true
        )
        val parkedManualSet = EngineStats(
            mountState = MountUiState.PARKED,
            mountCanGotoZero = true,
            mountCanSearchZero = false,
            mountCanSetZero = true
        )
        val parkedHomeSensor = EngineStats(
            mountState = MountUiState.PARKED,
            mountCanGotoZero = true,
            mountCanSearchZero = true,
            mountCanSetZero = false
        )
        val trackingNoSolve = EngineStats(
            mountState = MountUiState.TRACKING_NO_SOLVE,
            mountCanGotoZero = true,
            mountCanSearchZero = false,
            mountCanSetZero = true
        )
        val needsCal = EngineStats(
            mountState = MountUiState.NEEDS_CALIBRATION,
            mountCanGotoZero = false,
            mountCanSearchZero = false,
            mountCanSetZero = false
        )
        val classB = EngineStats(
            mountState = MountUiState.TRACKING,
            mountCanGotoZero = false,
            mountCanSearchZero = false,
            mountCanSetZero = false
        )

        for (modifiable in listOf(haz31, manualSet, homeSensor, trackingNoSolve, needsCal)) {
            assertTrue(
                canModifyConnectedMount(
                    isEngineRunning = true,
                    stats = modifiable,
                    hasActiveEndpoint = true
                )
            )
        }
        assertFalse(
            canModifyConnectedMount(
                isEngineRunning = true,
                stats = haz31,
                hasActiveEndpoint = true,
                mountControlEnabled = false
            )
        )
        assertFalse(
            canModifyConnectedMount(
                isEngineRunning = false,
                stats = haz31,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canModifyConnectedMount(
                isEngineRunning = true,
                stats = haz31,
                hasActiveEndpoint = false
            )
        )
        val nonModifiableStates = listOf(
            MountUiState.DISABLED,
            MountUiState.CONNECTING,
            MountUiState.RECONNECTING,
            MountUiState.SLEWING,
            MountUiState.CENTERING,
            MountUiState.CALIBRATING
        )
        for (state in nonModifiableStates) {
            val st = manualSet.copy(mountState = state, mountCanSearchZero = true)
            assertFalse(
                canModifyConnectedMount(
                    isEngineRunning = true,
                    stats = st,
                    hasActiveEndpoint = true
                )
            )
            assertFalse(
                canGotoMountZeroPosition(
                    isEngineRunning = true,
                    stats = st,
                    hasActiveEndpoint = true
                )
            )
            assertFalse(
                canSearchMountZeroPosition(
                    isEngineRunning = true,
                    stats = st,
                    hasActiveEndpoint = true
                )
            )
            assertFalse(
                canSetMountZeroPosition(
                    isEngineRunning = true,
                    stats = st,
                    hasActiveEndpoint = true
                )
            )
        }

        // 1) HAZ31 (GotoOnly): Go to Zero enabled; Search Zero & Set Zero hidden/blocked.
        assertTrue(
            canGotoMountZeroPosition(
                isEngineRunning = true,
                stats = haz31,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canSearchMountZeroPosition(
                isEngineRunning = true,
                stats = haz31,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canSetMountZeroPosition(
                isEngineRunning = true,
                stats = haz31,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canGotoMountZeroPosition(
                isEngineRunning = true,
                stats = haz31,
                hasActiveEndpoint = true,
                mountControlEnabled = false
            )
        )

        // 2) Home-sensor mount (CEM40 / HAE43): Go to Zero & Search Zero enabled; Set Zero hidden/blocked.
        assertTrue(
            canGotoMountZeroPosition(
                isEngineRunning = true,
                stats = homeSensor,
                hasActiveEndpoint = true
            )
        )
        assertTrue(
            canSearchMountZeroPosition(
                isEngineRunning = true,
                stats = homeSensor,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canSetMountZeroPosition(
                isEngineRunning = true,
                stats = homeSensor,
                hasActiveEndpoint = true
            )
        )
        assertTrue(
            canGotoMountZeroPosition(
                isEngineRunning = true,
                stats = parkedHomeSensor,
                hasActiveEndpoint = true
            )
        )
        assertTrue(
            canSearchMountZeroPosition(
                isEngineRunning = true,
                stats = parkedHomeSensor,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canSetMountZeroPosition(
                isEngineRunning = true,
                stats = parkedHomeSensor,
                hasActiveEndpoint = true
            )
        )

        // 3) Sensorless iOptron (HAE29): Go to Zero & Set Zero enabled (except Parked blocks Set Zero); Search Zero blocked.
        assertTrue(
            canGotoMountZeroPosition(
                isEngineRunning = true,
                stats = manualSet,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canSearchMountZeroPosition(
                isEngineRunning = true,
                stats = manualSet,
                hasActiveEndpoint = true
            )
        )
        assertTrue(
            canSetMountZeroPosition(
                isEngineRunning = true,
                stats = manualSet,
                hasActiveEndpoint = true
            )
        )
        assertTrue(
            canSetMountZeroPosition(
                isEngineRunning = true,
                stats = trackingNoSolve,
                hasActiveEndpoint = true
            )
        )
        assertTrue(
            canGotoMountZeroPosition(
                isEngineRunning = true,
                stats = parkedManualSet,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canSetMountZeroPosition(
                isEngineRunning = true,
                stats = parkedManualSet,
                hasActiveEndpoint = true
            )
        )

        // 4) Class B (Sky-Watcher / Celestron AUX): all Zero Position actions blocked.
        assertFalse(
            canGotoMountZeroPosition(
                isEngineRunning = true,
                stats = needsCal,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canGotoMountZeroPosition(
                isEngineRunning = true,
                stats = classB,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canSearchMountZeroPosition(
                isEngineRunning = true,
                stats = classB,
                hasActiveEndpoint = true
            )
        )
        assertFalse(
            canSetMountZeroPosition(
                isEngineRunning = true,
                stats = classB,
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
                  "mount_goto_ready": true,
                  "mount_can_goto_zero": false,
                  "mount_can_search_zero": false,
                  "mount_can_set_zero": false
                }
                """.trimIndent()
            )
        )
        assertEquals(MountUiState.CALIBRATING, ready.mountState)
        assertEquals("AZ-GTi", ready.mountModel)
        assertTrue(ready.mountGotoReady)
        assertFalse(ready.mountCanGotoZero)
        assertFalse(ready.mountCanSearchZero)
        assertFalse(ready.mountCanSetZero)

        val haz31 = EngineStats.fromJson(
            JSONObject(
                """
                {
                  "status": "Solving",
                  "mount_state": "AtZero",
                  "mount_model": "HAZ31",
                  "mount_goto_ready": true,
                  "mount_can_goto_zero": true,
                  "mount_can_search_zero": false,
                  "mount_can_set_zero": false
                }
                """.trimIndent()
            )
        )
        assertEquals(MountUiState.AT_ZERO, haz31.mountState)
        assertEquals("HAZ31", haz31.mountModel)
        assertTrue(haz31.mountGotoReady)
        assertTrue(haz31.mountCanGotoZero)
        assertFalse(haz31.mountCanSearchZero)
        assertFalse(haz31.mountCanSetZero)

        val hae43 = EngineStats.fromJson(
            JSONObject(
                """
                {
                  "status": "Solving",
                  "mount_state": "Tracking",
                  "mount_model": "HAE43",
                  "mount_goto_ready": true,
                  "mount_can_goto_zero": true,
                  "mount_can_search_zero": true,
                  "mount_can_set_zero": false
                }
                """.trimIndent()
            )
        )
        assertTrue(hae43.mountCanGotoZero)
        assertTrue(hae43.mountCanSearchZero)
        assertFalse(hae43.mountCanSetZero)

        val hae29 = EngineStats.fromJson(
            JSONObject(
                """
                {
                  "status": "Solving",
                  "mount_state": "Connected",
                  "mount_model": "HAE29",
                  "mount_goto_ready": true,
                  "mount_can_goto_zero": true,
                  "mount_can_search_zero": false,
                  "mount_can_set_zero": true
                }
                """.trimIndent()
            )
        )
        assertTrue(hae29.mountCanGotoZero)
        assertFalse(hae29.mountCanSearchZero)
        assertTrue(hae29.mountCanSetZero)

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
        assertFalse(nulls.mountCanGotoZero)
        assertFalse(nulls.mountCanSearchZero)
        assertFalse(nulls.mountCanSetZero)

        val omitted = EngineStats.fromJson(JSONObject("{}"))
        assertEquals(MountUiState.DISABLED, omitted.mountState)
        assertNull(omitted.mountModel)
        assertNull(omitted.mountNotice)
        assertFalse(omitted.mountGotoReady)
        assertFalse(omitted.mountCanGotoZero)
        assertFalse(omitted.mountCanSearchZero)
        assertFalse(omitted.mountCanSetZero)
    }
}
