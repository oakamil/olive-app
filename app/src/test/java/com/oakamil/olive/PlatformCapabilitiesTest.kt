// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import org.junit.Assert.assertEquals
import org.junit.Test

class PlatformCapabilitiesTest {

    @Test
    fun resolveCameraSelectionHandlesFallbacksAndUsbCapabilities() {
        val fullAndroid = AndroidPlatformCapabilities(hasInternalCamera = true)
        val noBackAndroid = AndroidPlatformCapabilities(hasInternalCamera = false)
        val noUsbWithBack =
            AndroidPlatformCapabilities(supportsUsbCamera = false, hasInternalCamera = true)
        val noUsbNoBack =
            AndroidPlatformCapabilities(supportsUsbCamera = false, hasInternalCamera = false)
        val noBackIphone =
            ApplePlatformCapabilities(supportsUsbCamera = false, hasInternalCamera = false)
        val noBackIpad =
            ApplePlatformCapabilities(supportsUsbCamera = true, hasInternalCamera = false)

        // Valid explicit selections are preserved
        assertEquals(
            "internal",
            fullAndroid.resolveCameraSelection("internal", isExternalConnected = true)
        )
        assertEquals(
            "external",
            fullAndroid.resolveCameraSelection("external", isExternalConnected = true)
        )
        assertEquals("demo", fullAndroid.resolveCameraSelection("demo", isExternalConnected = true))

        // Disconnected external falls back to internal if present, otherwise demo
        assertEquals(
            "internal",
            fullAndroid.resolveCameraSelection("external", isExternalConnected = false)
        )
        assertEquals(
            "demo",
            noBackAndroid.resolveCameraSelection("external", isExternalConnected = false)
        )

        // Missing internal camera promotes connected external when USB is supported, otherwise demo
        assertEquals(
            "external",
            noBackAndroid.resolveCameraSelection("internal", isExternalConnected = true)
        )
        assertEquals(
            "external",
            noBackIpad.resolveCameraSelection("internal", isExternalConnected = true)
        )
        assertEquals(
            "demo",
            noBackAndroid.resolveCameraSelection("internal", isExternalConnected = false)
        )
        assertEquals(
            "demo",
            noBackIphone.resolveCameraSelection("internal", isExternalConnected = true)
        )

        // Missing USB host capability never resolves to external
        assertEquals(
            "internal",
            noUsbWithBack.resolveCameraSelection("external", isExternalConnected = true)
        )
        assertEquals(
            "demo",
            noUsbNoBack.resolveCameraSelection("external", isExternalConnected = true)
        )
        assertEquals(
            "demo",
            noUsbNoBack.resolveCameraSelection("internal", isExternalConnected = true)
        )
        assertEquals(
            "efinder",
            noUsbNoBack.resolveCameraSelection("efinder", isExternalConnected = false)
        )
    }

    @Test
    fun externalFinderCanAlignWithinFifteenDegreesOnlyWhenSolved() {
        val solved = EngineStats(
            ra = 100.0,
            dec = 20.0,
            fov = null,
            solvedCrop = "Full",
            isImuEstimate = false
        )
        assertEquals(true, solved.canAlignToCoord(110.0, 20.0))
        assertEquals(false, solved.canAlignToCoord(125.0, 20.0))
        assertEquals(false, solved.copy(solvedCrop = EngineStats.CROP_FAILED).canAlignToCoord(100.5, 20.0))
        assertEquals(false, solved.copy(isImuEstimate = true).canAlignToCoord(100.5, 20.0))
        assertEquals(false, solved.copy(fov = 8.0).canAlignToCoord(110.0, 20.0))
        assertEquals(true, solved.copy(fov = 8.0).canAlignToCoord(103.0, 20.0))
    }
}
