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
    fun mountUiStateParsesAllEngineVariantsAndFallsBackToDisabled() {
        val expected = listOf(
            "Disabled" to MountUiState.DISABLED,
            "Connecting" to MountUiState.CONNECTING,
            "Connected" to MountUiState.CONNECTED,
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
    fun mountUiStateFlagsReflectActiveSlewConnectingAndWarningStates() {
        assertFalse(MountUiState.DISABLED.isEnabled)
        assertTrue(MountUiState.CONNECTING.isEnabled)
        assertTrue(MountUiState.CONNECTING.isConnecting)
        assertTrue(MountUiState.RECONNECTING.isConnecting)
        assertTrue(MountUiState.RECONNECTING.isWarning)
        assertTrue(MountUiState.TRACKING_NO_SOLVE.isWarning)
        assertFalse(MountUiState.TRACKING.isWarning)
        assertTrue(MountUiState.SLEWING.isSlewActive)
        assertTrue(MountUiState.CENTERING.isSlewActive)
        assertFalse(MountUiState.TRACKING.isSlewActive)
    }

    @Test
    fun validateMountEndpointAcceptsValidHostsAndPortsAndRejectsInvalidInputs() {
        assertEquals("10.10.100.254" to 8899, validateMountEndpoint("  10.10.100.254 ", " 8899 "))
        assertEquals("ioptron.local" to 1, validateMountEndpoint("ioptron.local", "1"))
        assertEquals("192.168.1.42" to 65535, validateMountEndpoint("192.168.1.42", "65535"))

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
    fun canOpenMountControlEnforcesSolveGateAndSafetyUnlock() {
        val noSolve = EngineStats()
        val solved = EngineStats(ra = 83.82, dec = -5.39)
        val solvedWithImu = EngineStats(ra = 83.82, dec = -5.39, isImuEstimate = true)
        val connectedWithoutSolve = EngineStats(mountState = MountUiState.SLEWING)

        assertFalse(
            canOpenMountControl(
                isEngineRunning = false,
                isStarting = false,
                isStopping = false,
                stats = solved
            )
        )
        assertFalse(
            canOpenMountControl(
                isEngineRunning = true,
                isStarting = true,
                isStopping = false,
                stats = solved
            )
        )
        assertFalse(
            canOpenMountControl(
                isEngineRunning = true,
                isStarting = false,
                isStopping = true,
                stats = solved
            )
        )
        assertFalse(
            canOpenMountControl(
                isEngineRunning = true,
                isStarting = false,
                isStopping = false,
                stats = noSolve
            )
        )
        assertTrue(
            canOpenMountControl(
                isEngineRunning = true,
                isStarting = false,
                isStopping = false,
                stats = solved
            )
        )
        assertTrue(
            canOpenMountControl(
                isEngineRunning = true,
                isStarting = false,
                isStopping = false,
                stats = solvedWithImu
            )
        )
        assertTrue(
            canOpenMountControl(
                isEngineRunning = true,
                isStarting = false,
                isStopping = false,
                stats = connectedWithoutSolve
            )
        )
    }

    @Test
    fun settingsManagerPersistsMountDefaultsAndCustomValues() {
        val storage = InMemoryStorage()
        val sm = SettingsManager(storage)

        assertEquals(SupportedMount.IOPTRON_WIFI.id, sm.mountType)
        assertEquals("10.10.100.254", sm.mountHost)
        assertEquals(8899, sm.mountPort)
        assertTrue(sm.mountClosedLoopGoto)

        sm.mountHost = "192.168.1.50"
        sm.mountPort = 9000
        sm.mountClosedLoopGoto = false

        assertEquals("192.168.1.50", sm.mountHost)
        assertEquals(9000, sm.mountPort)
        assertFalse(sm.mountClosedLoopGoto)

        storage.putInt("mount_port", 0)
        assertEquals(8899, sm.mountPort)

        sm.mountPort = 0
        assertEquals(8899, sm.mountPort)
        sm.mountPort = 70000
        assertEquals(8899, sm.mountPort)

        sm.mountHost = "bad:host"
        assertEquals("10.10.100.254", sm.mountHost)
        storage.putString("mount_host", "   ")
        assertEquals("10.10.100.254", sm.mountHost)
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
    }

    @Test
    fun engineStatsFromJsonParsesMountTelemetryAndNullFields() {
        val active = EngineStats.fromJson(
            JSONObject(
                """
                {
                  "status": "Solving",
                  "ra": 83.82,
                  "dec": -5.39,
                  "mount_state": "Centering",
                  "mount_model": "HAZ31",
                  "mount_notice": "Refining target (1/3)"
                }
                """.trimIndent()
            )
        )
        assertEquals(MountUiState.CENTERING, active.mountState)
        assertEquals("HAZ31", active.mountModel)
        assertEquals("Refining target (1/3)", active.mountNotice)

        val nulls = EngineStats.fromJson(
            JSONObject(
                """
                {
                  "status": "Idle",
                  "mount_state": null,
                  "mount_model": null,
                  "mount_notice": "   "
                }
                """.trimIndent()
            )
        )
        assertEquals(MountUiState.DISABLED, nulls.mountState)
        assertNull(nulls.mountModel)
        assertNull(nulls.mountNotice)

        val omitted = EngineStats.fromJson(JSONObject("{}"))
        assertEquals(MountUiState.DISABLED, omitted.mountState)
        assertNull(omitted.mountModel)
        assertNull(omitted.mountNotice)
    }
}
