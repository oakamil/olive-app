// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MountControlTest {

    private class MapStorage : KeyValueStorage {
        private val map = HashMap<String, Any>()
        override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue
        override fun putString(key: String, value: String) {
            map[key] = value
        }

        override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue
        override fun putInt(key: String, value: Int) {
            map[key] = value
        }

        override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue
        override fun putFloat(key: String, value: Float) {
            map[key] = value
        }

        override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue
        override fun putBoolean(key: String, value: Boolean) {
            map[key] = value
        }

        override fun getStringSet(key: String, defValue: Set<String>?) =
            @Suppress("UNCHECKED_CAST") (map[key] as? Set<String> ?: defValue)

        override fun putStringSet(key: String, value: Set<String>) {
            map[key] = value
        }

        override fun contains(key: String) = map.containsKey(key)
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    @Test
    fun mountUiStateParsesAllElevenEngineVariantsAndFlags() {
        val expected = listOf(
            "Disabled" to MountUiState.DISABLED,
            "Connecting" to MountUiState.CONNECTING,
            "Connected" to MountUiState.CONNECTED,
            "NeedsCalibration" to MountUiState.NEEDS_CALIBRATION,
            "Calibrating" to MountUiState.CALIBRATING,
            "AtZero" to MountUiState.AT_ZERO,
            "Parked" to MountUiState.PARKED,
            "Slewing" to MountUiState.SLEWING,
            "Tracking" to MountUiState.TRACKING,
            "AutoCentering" to MountUiState.AUTO_CENTERING,
            "Reconnecting" to MountUiState.RECONNECTING
        )
        assertEquals(MountUiState.entries.size, expected.size)
        for ([raw, state] in expected) {
            assertEquals(state, MountUiState.fromRaw(raw))
        }
        for (fallback in listOf(null, "", "UnknownState")) {
            assertEquals(MountUiState.DISABLED, MountUiState.fromRaw(fallback))
        }

        val connecting = setOf(MountUiState.CONNECTING, MountUiState.RECONNECTING)
        val slewing = setOf(MountUiState.SLEWING, MountUiState.CALIBRATING)
        val warnings = setOf(
            MountUiState.RECONNECTING,
            MountUiState.NEEDS_CALIBRATION
        )
        val manualSlewBlocked = setOf(
            MountUiState.DISABLED,
            MountUiState.CONNECTING,
            MountUiState.RECONNECTING,
            MountUiState.CALIBRATING
        )
        for (state in MountUiState.entries) {
            assertEquals(state.name, state != MountUiState.DISABLED, state.isEnabled)
            assertEquals(state.name, state in connecting, state.isConnecting)
            assertEquals(state.name, state in slewing, state.isSlewActive)
            assertEquals(state.name, state in warnings, state.isWarning)
            val canManual = state !in manualSlewBlocked
            assertEquals(state.name, canManual, state.isAvailableForManualSlew)
            assertEquals(
                state.name,
                canManual && state != MountUiState.NEEDS_CALIBRATION,
                state.canAcceptGoTo
            )
        }
    }

    @Test
    fun supportedMountLookupDisclaimerAndEndpointValidation() {
        assertEquals(SupportedMount.IOPTRON_WIFI, SupportedMount.fromId("ioptron"))
        assertEquals(SupportedMount.CELESTRON_NEXSTAR_WIFI, SupportedMount.fromId("celestron"))
        assertEquals(SupportedMount.SKYWATCHER_SYNSCAN_WIFI, SupportedMount.fromId("skywatcher"))
        assertEquals(SupportedMount.LX200_WIFI, SupportedMount.fromId("lx200"))
        assertEquals(SupportedMount.ASCOM_ALPACA, SupportedMount.fromId("alpaca"))
        assertEquals(11111, SupportedMount.ASCOM_ALPACA.defaultPort)
        assertFalse(SupportedMount.ASCOM_ALPACA.supportsUsb)
        assertTrue(SupportedMount.IOPTRON_WIFI.supportsUsb)
        assertTrue(SupportedMount.CELESTRON_NEXSTAR_WIFI.supportsUsb)
        assertTrue(SupportedMount.SKYWATCHER_SYNSCAN_WIFI.supportsUsb)
        assertTrue(SupportedMount.LX200_WIFI.supportsUsb)
        assertEquals(SupportedMount.IOPTRON_WIFI, SupportedMount.fromId("unknown"))
        assertEquals(SupportedMount.IOPTRON_WIFI, SupportedMount.fromId(null))

        assertTrue(isMountDisclaimerAccepted("I ACCEPT"))
        assertTrue(isMountDisclaimerAccepted("  I ACCEPT  "))
        for (rejected in listOf("", "i accept", "ACCEPT", "I ACCEPT THIS")) {
            assertFalse(isMountDisclaimerAccepted(rejected))
        }

        assertEquals("10.10.100.254", validateMountHost("  10.10.100.254 "))
        assertEquals("ioptron.local", validateMountHost("ioptron.local"))
        for (badHost in listOf(
            "",
            "   ",
            "10.10.100.254:8899",
            "http://10.10.100.254",
            "10.10 100.254",
            "10.10.100.254\u0000",
            "10.10.100.254\u001b"
        )) {
            assertNull(badHost, validateMountHost(badHost))
        }

        assertEquals(8899, validateMountPort(" 8899 "))
        assertEquals(1, validateMountPort("1"))
        assertEquals(65535, validateMountPort("65535"))
        for (badPort in listOf("", "0", "-1", "65536", "abc")) {
            assertNull(badPort, validateMountPort(badPort))
        }
    }

    @Test
    fun canOpenMountControlAndCanTriggerGoToGates() {
        assertTrue(
            canOpenMountControl(
                true,
                isEngineRunning = true,
                isStarting = false,
                isStopping = false
            )
        )
        assertFalse(
            canOpenMountControl(
                false,
                isEngineRunning = true,
                isStarting = false,
                isStopping = false
            )
        )
        assertFalse(
            canOpenMountControl(
                true,
                isEngineRunning = false,
                isStarting = false,
                isStopping = false
            )
        )
        assertFalse(
            canOpenMountControl(
                true,
                isEngineRunning = true,
                isStarting = true,
                isStopping = false
            )
        )
        assertFalse(
            canOpenMountControl(
                true,
                isEngineRunning = true,
                isStarting = false,
                isStopping = true
            )
        )

        val pushTo = EngineStats(mountState = MountUiState.DISABLED, mountGotoReady = false)
        assertFalse(canTriggerGoTo(isEngineRunning = false, stats = pushTo))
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

        val trackingReady = EngineStats(mountState = MountUiState.TRACKING, mountGotoReady = true)
        assertTrue(canTriggerGoTo(isEngineRunning = true, stats = trackingReady))
        assertFalse(
            canTriggerGoTo(
                isEngineRunning = true,
                stats = trackingReady,
                mountControlEnabled = false
            )
        )
        assertFalse(
            canTriggerGoTo(
                isEngineRunning = true,
                stats = trackingReady.copy(mountGotoReady = false)
            )
        )
        for (blocked in listOf(
            MountUiState.NEEDS_CALIBRATION,
            MountUiState.CALIBRATING,
            MountUiState.RECONNECTING
        )) {
            assertFalse(
                blocked.name,
                canTriggerGoTo(
                    isEngineRunning = true,
                    stats = trackingReady.copy(mountState = blocked)
                )
            )
        }
    }

    @Test
    fun settingsManagerPersistsPerMountEndpointsAndClampsValues() {
        val sm = SettingsManager(MapStorage())

        assertFalse(sm.mountControlEnabled)
        assertEquals(SupportedMount.IOPTRON_WIFI.id, sm.mountType)
        assertEquals("10.10.100.254", sm.getMountHost(SupportedMount.IOPTRON_WIFI))
        assertEquals(8899, sm.getMountPort(SupportedMount.IOPTRON_WIFI))
        assertEquals("1.2.3.4", sm.getMountHost(SupportedMount.CELESTRON_NEXSTAR_WIFI))
        assertEquals(2000, sm.getMountPort(SupportedMount.CELESTRON_NEXSTAR_WIFI))
        assertEquals("192.168.4.1", sm.getMountHost(SupportedMount.SKYWATCHER_SYNSCAN_WIFI))
        assertEquals(11880, sm.getMountPort(SupportedMount.SKYWATCHER_SYNSCAN_WIFI))
        assertEquals("192.168.4.1", sm.getMountHost(SupportedMount.LX200_WIFI))
        assertEquals(4030, sm.getMountPort(SupportedMount.LX200_WIFI))
        assertEquals(MOUNT_DEFAULT_MANUAL_SPEED, sm.mountManualSpeed)

        sm.mountControlEnabled = true
        sm.mountType = "celestron"
        sm.setMountHost(SupportedMount.CELESTRON_NEXSTAR_WIFI, "192.168.1.88")
        sm.setMountPort(SupportedMount.CELESTRON_NEXSTAR_WIFI, 2001)
        assertTrue(sm.mountControlEnabled)
        assertEquals("celestron", sm.mountType)
        assertEquals("192.168.1.88", sm.getMountHost(SupportedMount.CELESTRON_NEXSTAR_WIFI))
        assertEquals(2001, sm.getMountPort(SupportedMount.CELESTRON_NEXSTAR_WIFI))
        assertEquals("10.10.100.254", sm.getMountHost(SupportedMount.IOPTRON_WIFI))

        sm.setMountHost(SupportedMount.LX200_WIFI, "192.168.0.1")
        sm.setMountPort(SupportedMount.LX200_WIFI, 9998)
        assertEquals("192.168.0.1", sm.getMountHost(SupportedMount.LX200_WIFI))
        assertEquals(9998, sm.getMountPort(SupportedMount.LX200_WIFI))

        sm.setMountPort(SupportedMount.SKYWATCHER_SYNSCAN_WIFI, 0)
        sm.setMountHost(SupportedMount.SKYWATCHER_SYNSCAN_WIFI, "bad:host")
        assertEquals(11880, sm.getMountPort(SupportedMount.SKYWATCHER_SYNSCAN_WIFI))
        assertEquals("192.168.4.1", sm.getMountHost(SupportedMount.SKYWATCHER_SYNSCAN_WIFI))

        sm.mountManualSpeed = 99
        assertEquals(9, sm.mountManualSpeed)
        sm.mountManualSpeed = 0
        assertEquals(1, sm.mountManualSpeed)
    }

    @Test
    fun canModifyConnectedMountAndZeroPositionHelpersEnforceStateAndCapabilities() {
        val allCaps = EngineStats(
            mountState = MountUiState.CONNECTED,
            mountCanGotoZero = true,
            mountCanSearchZero = true,
            mountCanSetZero = true
        )
        assertFalse(canModifyConnectedMount(false, allCaps, hasActiveEndpoint = true))
        assertFalse(canModifyConnectedMount(true, allCaps, hasActiveEndpoint = false))
        assertFalse(
            canModifyConnectedMount(
                true,
                allCaps,
                hasActiveEndpoint = true,
                mountControlEnabled = false
            )
        )

        val modifiableStates = setOf(
            MountUiState.CONNECTED,
            MountUiState.NEEDS_CALIBRATION,
            MountUiState.AT_ZERO,
            MountUiState.PARKED,
            MountUiState.TRACKING,
            MountUiState.AUTO_CENTERING
        )
        for (state in MountUiState.entries) {
            val st = allCaps.copy(mountState = state)
            val modifiable = state in modifiableStates
            assertEquals(state.name, modifiable, canModifyConnectedMount(true, st, true))
            assertEquals(state.name, modifiable, canGotoMountZeroPosition(true, st, true))
            assertEquals(state.name, modifiable, canSearchMountZeroPosition(true, st, true))
            assertEquals(
                state.name,
                modifiable && state != MountUiState.PARKED,
                canSetMountZeroPosition(true, st, true)
            )
        }

        // 3-tier capability matrix: GotoOnly (HAZ31), HomeSensor (HAE43), ManualSet (HAE29), None (Class B).
        val haz31 = EngineStats(mountState = MountUiState.TRACKING, mountCanGotoZero = true)
        assertTrue(canGotoMountZeroPosition(true, haz31, true))
        assertFalse(canSearchMountZeroPosition(true, haz31, true))
        assertFalse(canSetMountZeroPosition(true, haz31, true))

        val hae43 = haz31.copy(mountCanSearchZero = true)
        assertTrue(canGotoMountZeroPosition(true, hae43, true))
        assertTrue(canSearchMountZeroPosition(true, hae43, true))
        assertFalse(canSetMountZeroPosition(true, hae43, true))

        val hae29 = haz31.copy(mountCanSetZero = true)
        assertTrue(canGotoMountZeroPosition(true, hae29, true))
        assertFalse(canSearchMountZeroPosition(true, hae29, true))
        assertTrue(canSetMountZeroPosition(true, hae29, true))

        val classB = EngineStats(mountState = MountUiState.TRACKING)
        assertFalse(canGotoMountZeroPosition(true, classB, true))
        assertFalse(canSearchMountZeroPosition(true, classB, true))
        assertFalse(canSetMountZeroPosition(true, classB, true))
    }

    @Test
    fun engineStatsFromJsonParsesMountTelemetryAndDefaults() {
        val populated = EngineStats.fromJson(
            JSONObject(
                """
                {
                  "status": "Solving",
                  "ra": 83.82,
                  "dec": -5.39,
                  "mount_state": "Tracking",
                  "mount_model": "HAE43",
                  "mount_notice": "COMMAND_REJECTED",
                  "mount_notice_seq": 3,
                  "mount_goto_ready": true,
                  "mount_can_goto_zero": true,
                  "mount_can_search_zero": true,
                  "mount_can_set_zero": false
                }
                """.trimIndent()
            )
        )
        assertEquals(MountUiState.TRACKING, populated.mountState)
        assertEquals("HAE43", populated.mountModel)
        assertEquals(MountNotice.COMMAND_REJECTED, populated.mountNotice)
        assertEquals(3, populated.mountNoticeSeq)
        assertTrue(populated.mountGotoReady)
        assertTrue(populated.mountCanGotoZero)
        assertTrue(populated.mountCanSearchZero)
        assertFalse(populated.mountCanSetZero)

        for (emptyPayload in listOf(
            """{"status":"Idle","mount_state":null,"mount_model":null,"mount_notice":"UNKNOWN","mount_goto_ready":null}""",
            "{}"
        )) {
            val stats = EngineStats.fromJson(JSONObject(emptyPayload))
            assertEquals(MountUiState.DISABLED, stats.mountState)
            assertNull(stats.mountModel)
            assertNull(stats.mountNotice)
            assertEquals(0, stats.mountNoticeSeq)
            assertFalse(stats.mountGotoReady)
            assertFalse(stats.mountCanGotoZero)
            assertFalse(stats.mountCanSearchZero)
            assertFalse(stats.mountCanSetZero)
        }
    }

    @Test
    fun resolveManualSlewDirectionHandlesDeadzoneCardinalsAndHysteresis() {
        val dz = 40f
        assertNull(resolveManualSlewDirection(0f, 0f, dz, null))
        assertNull(resolveManualSlewDirection(39f, 0f, dz, null))
        assertNull(resolveManualSlewDirection(50f, 0f, Float.NaN, null))

        // 4 cardinal engagements (+y is screen down -> axis2 = -1)
        assertEquals(0 to 1, resolveManualSlewDirection(0f, -50f, dz, null))
        assertEquals(0 to -1, resolveManualSlewDirection(0f, 50f, dz, null))
        assertEquals(-1 to 0, resolveManualSlewDirection(-50f, 0f, dz, null))
        assertEquals(1 to 0, resolveManualSlewDirection(50f, 0f, dz, null))

        // Radial release hysteresis: 0.85x holds, 0.70x releases
        assertEquals(1 to 0, resolveManualSlewDirection(34f, 0f, dz, 1 to 0))
        assertNull(resolveManualSlewDirection(28f, 0f, dz, 1 to 0))

        // ±10° angular hysteresis around 45° (both H->V and V->H)
        assertEquals(1 to 0, resolveManualSlewDirection(40f, -48f, dz, 1 to 0))
        assertEquals(0 to 1, resolveManualSlewDirection(35f, -60f, dz, 1 to 0))
        assertEquals(0 to 1, resolveManualSlewDirection(48f, -40f, dz, 0 to 1))
        assertEquals(1 to 0, resolveManualSlewDirection(60f, -35f, dz, 0 to 1))
    }

    @Test
    fun detectGoToStoppedAlertFiresOnceOnErrorDrop() {
        val active = EngineStats(
            mountState = MountUiState.AUTO_CENTERING,
            targetRa = 120.5,
            targetDec = -10.25,
            mountNotice = MountNotice.TARGET_ALTITUDE_LIMIT,
            mountNoticeSeq = 1
        )
        val stopped = EngineStats(
            mountState = MountUiState.TRACKING,
            mountNotice = MountNotice.TARGET_ALTITUDE_LIMIT,
            mountNoticeSeq = 2
        )
        assertEquals(
            GoToStoppedAlert(
                reason = MountNotice.TARGET_ALTITUDE_LIMIT,
                targetRa = 120.5,
                targetDec = -10.25,
                targetName = "Saturn",
                noticeSeq = 2
            ),
            detectGoToStoppedAlert(active, stopped, "Saturn")
        )
        assertNull(detectGoToStoppedAlert(stopped, stopped, null))
    }

    @Test
    fun detectGoToStoppedAlertIgnoresVoluntaryReconnectAndDisabledStops() {
        val active = EngineStats(
            mountState = MountUiState.SLEWING,
            targetRa = 83.82,
            targetDec = -5.39
        )
        assertNull(detectGoToStoppedAlert(active, EngineStats(mountState = MountUiState.TRACKING)))
        assertNull(
            detectGoToStoppedAlert(
                active,
                EngineStats(
                    mountState = MountUiState.RECONNECTING,
                    mountNotice = MountNotice.CONNECTION_ERROR,
                    mountNoticeSeq = 1
                )
            )
        )
        assertNull(
            detectGoToStoppedAlert(
                active,
                EngineStats(
                    mountState = MountUiState.DISABLED,
                    mountNotice = MountNotice.CONNECTION_ERROR,
                    mountNoticeSeq = 1
                )
            )
        )
        assertNull(
            detectGoToStoppedAlert(
                active.copy(mountNotice = MountNotice.COMMAND_REJECTED, mountNoticeSeq = 4),
                EngineStats(
                    mountState = MountUiState.TRACKING,
                    mountNotice = MountNotice.COMMAND_REJECTED,
                    mountNoticeSeq = 4
                )
            )
        )
        assertNull(
            detectGoToStoppedAlert(
                active.copy(mountState = MountUiState.DISABLED),
                EngineStats(
                    mountState = MountUiState.TRACKING,
                    mountNotice = MountNotice.MOVED_OFF_TARGET,
                    mountNoticeSeq = 1
                )
            )
        )
    }
}
