// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Dangerous
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PictureInPicture
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ControlCamera
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.ExploreOff
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Loop
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.imageResource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.round
import kotlin.math.tan
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds


// =========================================================================
// Sky Map Sizing & Typography Tuning Constants
// =========================================================================
object SkyMapTuning {
    // Catalog Icons & Labels
    val BASE_DSO_ICON_SIZE_DP =
        14.dp              // Base icon size at wide FOV (compact relative to text)
    const val BASE_DSO_LABEL_FONT_SIZE_SP = 13.5f  // Base catalog label font size

    // Zoom Scaling Tiers for Catalog Items
    const val DSO_SCALE_WIDE = 1.0f                // Wide FOV (>= 45°)
    const val DSO_SCALE_MID = 1.20f                // Constellation zoom (10° - 45°)
    const val DSO_SCALE_DEEP = 1.40f               // Deep telescopic zoom (< 10°)

    // Non-Catalog Sky Map Typography (Fixed)
    const val CONSTELLATION_FONT_SIZE_SP = 13f
    const val ZENITH_NADIR_FONT_SIZE_SP = 12.5f
    const val CARDINAL_FONT_SIZE_SP = 14.5f
    const val BADGE_FONT_SIZE_SP = 12.5f

    // Visual Controls
    const val MAX_DSO_LABELS = 25
    val MIN_SOLAR_DISC_RADIUS_DP = 9.dp // 18.dp min diameter so Sun/Moon stay readable at wide FOVs
    val HUD_TAP_DEAD_ZONE_MARGIN_DP = 10.dp

    // Star Preload & Bright-Star Alignment Fallback
    const val TIER1_STAR_MAG_LIMIT = 5.0

    fun dsoScaleForFov(fov: Double): Float = when {
        fov < 10.0 -> DSO_SCALE_DEEP
        fov < 45.0 -> DSO_SCALE_MID
        else -> DSO_SCALE_WIDE
    }
}

fun isStarTypeFilterMatched(
    obj: CatalogObject,
    isAllTypes: Boolean,
    typeFilters: Set<String>
): Boolean = isAllTypes || obj.objectType in typeFilters || obj.broadCategory in typeFilters

fun isBrightStarFallback(obj: CatalogObject): Boolean =
    obj.catalogLabel == "Str" &&
            obj.magnitude != null &&
            obj.magnitude <= SkyMapTuning.TIER1_STAR_MAG_LIMIT

fun shouldDrawMultipleStarIcon(
    obj: CatalogObject,
    fov: Double,
    isAllTypes: Boolean,
    typeFilters: Set<String>
): Boolean = (obj.objectType == "Multiple Star" || obj.objectType == "Double Star") &&
        fov <= 7.5 &&
        isStarTypeFilterMatched(obj, isAllTypes, typeFilters)

private data class SkyQueryKey(
    val azGrid: Int,
    val altGrid: Int,
    val fovGrid: Int,
    val lstGrid: Int,
    val precessionYearBucket: Int
)

/**
 * Interactive stereographic sky map canvas and HUD overlays.
 *
 * Rendering & data pipeline:
 * - Two-tier catalog loading: Tier 1 holds bright stars (`<= 5.0` mag) and showcase DSOs in memory
 *   for instant wide-field rendering; Tier 2 runs debounced, quantized SQL cone searches
 *   (`SkyQueryKey`) when `fov < 60°` to stream deeper stars/DSOs during pan/zoom.
 * - Draw passes run in painter's order (0: HiPS sky background, 1–5: horizon/cardinals/zenith/
 *   constellations, 6: warped live camera FOV preview, 7: catalog items & decrowded stars,
 *   8–11: alignment reticle, target marker/guideline, selection ring, user FOV circles).
 * - `layoutKey` caching gates projection, text measurement, and reticle/label/star decrowding so
 *   stationary redraws reuse pre-allocated buffers without per-frame heap churn.
 * - Gestures: pinch-zoom noise (`zoom !in 0.98f..1.02f`) preserves `skyMapCameraLocked`; explicit
 *   pan disengages lock; taps prefer catalog items/labels over bare stars.
 */
@OptIn(FlowPreview::class)
@Composable
fun SkyMapView(
    viewModel: MainViewModel,
    stats: EngineStats,
    modifier: Modifier = Modifier,
    isStarting: Boolean = false,
    isStopping: Boolean = false,
    detectedIpAddress: String = "",
    bottomOverlayInset: Dp = 0.dp,
    endOverlayInset: Dp = 0.dp,
    onEnterPipMode: (() -> Unit)? = null,
    onManualSlewPointerChange: (PointerId?) -> Unit = {},
    onRefreshLocation: () -> Unit = {}
) {
    val coroutineScope = rememberCoroutineScope()
    var isEnteringPip by remember { mutableStateOf(false) }
    val rawLat = viewModel.currentLat
    val rawLon = viewModel.currentLon
    val hasValidLocation = viewModel.hasValidLocation
    val lat = if (hasValidLocation && rawLat != null) rawLat else 0.0
    val lon = if (hasValidLocation && rawLon != null) rawLon else 0.0

    val is24Hour = is24HourFormat()
    var liveTimeMs by remember { mutableLongStateOf(Clock.System.now().toEpochMilliseconds()) }
    var timeString by remember(is24Hour) {
        val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        mutableStateOf(formatSystemTime(now, is24Hour))
    }
    LaunchedEffect(is24Hour) {
        while (isActive) {
            val nowInstant = Clock.System.now()
            val nowMs = nowInstant.toEpochMilliseconds()
            if (abs(nowMs - liveTimeMs) >= 10_000L) {
                liveTimeMs = nowMs
            }
            val now = nowInstant.toLocalDateTime(TimeZone.currentSystemDefault())
            timeString = formatSystemTime(now, is24Hour)
            delay(1000.milliseconds)
        }
    }
    val effectiveTimeMs = viewModel.effectiveSkyTimeMs(liveTimeMs)
    val horizontalFrame = remember(lat, lon, effectiveTimeMs, hasValidLocation) {
        resolveSkyHorizontalFrame(hasValidLocation, lat, lon, effectiveTimeMs)
    }

    fun getAlignmentPointRaDec(): Pair<Double, Double>? {
        val cameraFrame = viewModel.latestFrame
        val rawFov = stats.fov
        val camCenterRa = stats.centerRa ?: stats.ra
        val camCenterDec = stats.centerDec ?: stats.dec
        if (rawFov != null && cameraFrame != null && stats.targetPixelX != null && stats.targetPixelY != null &&
            camCenterRa != null && camCenterDec != null
        ) {
            val baseFovRad = Math.toRadians(rawFov)
            val aspect = cameraFrame.width.toDouble() / cameraFrame.height.toDouble()
            val effectiveFovRad =
                if (aspect > 1.0) 2.0 * atan(tan(baseFovRad / 2.0) / aspect) else baseFovRad
            val camFov = Math.toDegrees(effectiveFovRad)
            val camRoll = stats.roll ?: 0.0
            val pxX =
                if (stats.isMirrored == true) cameraFrame.width.toDouble() - stats.targetPixelX else stats.targetPixelX

            return SkyMapProjection.unprojectCameraPixel(
                pixelX = pxX,
                pixelY = stats.targetPixelY,
                imageWidth = cameraFrame.width.toDouble(),
                imageHeight = cameraFrame.height.toDouble(),
                centerRa = camCenterRa,
                centerDec = camCenterDec,
                fovDeg = camFov,
                rollDeg = camRoll,
                imageAspect = aspect
            )
        }
        return if (stats.ra != null && stats.dec != null) Pair(stats.ra, stats.dec) else null
    }

    val initialAltAz = remember {
        val alignCoord = getAlignmentPointRaDec()
        if (alignCoord != null) {
            horizontalFrame.raDecToAltAz(alignCoord.first, alignCoord.second)
        } else {
            Pair(viewModel.skyMapCenterAz ?: 180.0, viewModel.skyMapCenterAlt ?: 45.0)
        }
    }

    val isCameraLocked = viewModel.skyMapCameraLocked
    val isReversed = viewModel.reverseLayout
    val isMotionAvailable = rememberSkyMapMotionAvailable()
    val windowController = LocalPlatformWindowController.current

    val exploreSensorEnabled =
        viewModel.isExploreActive && !isStarting && !viewModel.isEngineRunning &&
                !viewModel.showCatalog && !viewModel.showObservingLists &&
                viewModel.skyMapCenterTarget == null && hasValidLocation

    DisposableEffect(exploreSensorEnabled) {
        if (exploreSensorEnabled) windowController.setKeepScreenOn(true)
        onDispose {
            if (exploreSensorEnabled && !viewModel.isEngineRunning) windowController.setKeepScreenOn(
                false
            )
        }
    }

    LaunchedEffect(isStarting, viewModel.isEngineRunning, hasValidLocation) {
        if (isStarting || viewModel.isEngineRunning || !hasValidLocation) viewModel.disableExplore()
    }

    LaunchedEffect(viewModel.isExploreActive, effectiveTimeMs, lat, lon, hasValidLocation) {
        if (viewModel.isExploreActive && hasValidLocation) viewModel.refreshExplorePointing()
    }

    SkyMapMotionSensorEffect(
        enabled = exploreSensorEnabled,
        latDeg = lat,
        lonDeg = lon,
        onPose = viewModel::updateExplorePose,
        onUnavailable = viewModel::disableExplore
    )

    LaunchedEffect(Unit) {
        if (viewModel.skyMapCenterAz == null) viewModel.skyMapCenterAz = initialAltAz.first
        if (viewModel.skyMapCenterAlt == null) viewModel.skyMapCenterAlt = initialAltAz.second
    }

    // Auto-center on alignment point when camera lock is active and solves are available
    LaunchedEffect(
        viewModel.isEngineRunning,
        stats.ra,
        stats.dec,
        stats.centerRa,
        stats.centerDec,
        stats.fov,
        stats.roll,
        stats.targetPixelX,
        stats.targetPixelY,
        stats.isMirrored,
        stats.isImuEstimate,
        viewModel.skyMapCameraLocked,
        horizontalFrame
    ) {
        if (viewModel.isEngineRunning && viewModel.skyMapCameraLocked) {
            val alignCoord = getAlignmentPointRaDec()
            if (alignCoord != null) {
                val [az, alt] = horizontalFrame.raDecToAltAz(
                    alignCoord.first,
                    alignCoord.second
                )
                val curAz = viewModel.skyMapCenterAz
                val curAlt = viewModel.skyMapCenterAlt
                val dAz =
                    if (curAz != null) abs(((az - curAz) % 360.0 + 540.0) % 360.0 - 180.0) else 999.0
                val dAlt = if (curAlt != null) abs(alt - curAlt) else 999.0
                if (dAz >= 0.005 || dAlt >= 0.005) {
                    viewModel.skyMapCenterAz = az
                    viewModel.skyMapCenterAlt = alt
                }
            }
        }
    }

    LaunchedEffect(viewModel.skyMapCenterTarget, horizontalFrame) {
        val target = viewModel.skyMapCenterTarget ?: return@LaunchedEffect
        viewModel.disableExplore()
        val [az, alt] = horizontalFrame.raDecToAltAz(target.first, target.second)
        viewModel.skyMapCenterAz = az
        viewModel.skyMapCenterAlt = alt
        viewModel.skyMapCameraLocked = false
        viewModel.skyMapCenterTarget = null
    }

    val extColors = LocalOliveExtendedColors.current
    val cutout = WindowInsets.displayCutout.asPaddingValues()
    val safeTop = maxOf(8.dp, cutout.calculateTopPadding())
    val safeStart = maxOf(8.dp, cutout.calculateStartPadding(LocalLayoutDirection.current))
    val safeEnd = maxOf(8.dp, cutout.calculateEndPadding(LocalLayoutDirection.current))
    val hudEnd = if (endOverlayInset > 0.dp) maxOf(safeEnd, endOverlayInset + 8.dp) else safeEnd
    val hudBottom = bottomOverlayInset + 8.dp

    val textMeasurer = rememberTextMeasurer(cacheSize = 256)
    val catalogPainters = rememberCatalogPainters()
    val moonBitmap = imageResource(Res.drawable.moon_full)
    val moonMesh = remember(moonBitmap) { MoonMeshState(moonBitmap) }
    val planetMeshes = rememberPlanetMeshCache()

    // Solar system ephemeris: load asynchronously off the main thread and refresh on time/location/comet updates
    var solPlanets by remember { mutableStateOf<List<CatalogObject>>(emptyList()) }
    var solEpochMs by remember { mutableLongStateOf(effectiveTimeMs) }
    var solComets by remember { mutableStateOf<List<CatalogObject>>(emptyList()) }
    var solAsteroids by remember { mutableStateOf<List<CatalogObject>>(emptyList()) }
    LaunchedEffect(lat, lon, hasValidLocation, viewModel.cometsRefreshVersion) {
        if (!hasValidLocation) return@LaunchedEffect
        var isInitialEmission = true
        snapshotFlow {
            val liveBucket = (liveTimeMs / 300_000L) * 300_000L
            if (viewModel.isEngineRunning) liveBucket else (viewModel.simulatedTimeMs ?: liveBucket)
        }
            .distinctUntilChanged()
            .debounce {
                if (isInitialEmission) {
                    isInitialEmission = false
                    0L
                } else {
                    250L
                }
            }
            .collectLatest { epochMs ->
                val planets = withContext(Dispatchers.IO) {
                    viewModel.getPlanets(lat, lon, epochMs)
                }
                currentCoroutineContext().ensureActive()
                solPlanets = planets
                solEpochMs = epochMs

                val comets = withContext(Dispatchers.IO) {
                    viewModel.getComets(lat, lon, epochMs)
                }
                currentCoroutineContext().ensureActive()
                solComets = comets

                val asteroids = withContext(Dispatchers.IO) {
                    viewModel.getAsteroids(lat, lon, epochMs)
                }
                currentCoroutineContext().ensureActive()
                solAsteroids = asteroids
            }
    }

    // Overlay & popup state
    var selectedObject by remember { mutableStateOf<CatalogObject?>(null) }
    var selectedPoleIsNorth by remember { mutableStateOf<Boolean?>(null) }
    var showFullStats by remember { mutableStateOf(false) }
    var showTelescopeControlInfo by remember { mutableStateOf(false) }
    var bleConfirmState by remember { mutableStateOf<BleServerState?>(null) }
    var targetPopup by remember {
        mutableStateOf<Triple<Pair<Double, Double>, CatalogObject?, String?>?>(null)
    }
    var showTimeBar by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var selectedTimeStep by remember { mutableStateOf(SkyTimeStep.ONE_HOUR) }

    val targetRa = stats.targetRa
    val targetDec = stats.targetDec
    val hasActiveTarget = viewModel.isPointingActive && targetRa != null && targetDec != null

    val activeSolEpochMs = if (solPlanets.isNotEmpty()) {
        solEpochMs
    } else {
        (effectiveTimeMs / 60_000L) * 60_000L
    }
    val playback = viewModel.activeListPlayback
    val hasPlayback = playback != null
    val playbackDynamicByKey = remember(
        hasPlayback,
        solPlanets,
        solComets,
        solAsteroids,
        hasValidLocation,
        activeSolEpochMs
    ) {
        if (!hasPlayback) {
            emptyMap()
        } else {
            buildMap {
                if (hasValidLocation) {
                    val sun = AstrometryUtils.getSun(activeSolEpochMs)
                    put(UserDatabase.objectKey(sun.catalogLabel, sun.catalogEntry), sun)
                }
                for (obj in solPlanets) put(
                    UserDatabase.objectKey(
                        obj.catalogLabel,
                        obj.catalogEntry
                    ), obj
                )
                for (obj in solComets) put(
                    UserDatabase.objectKey(
                        obj.catalogLabel,
                        obj.catalogEntry
                    ), obj
                )
                for (obj in solAsteroids) put(
                    UserDatabase.objectKey(
                        obj.catalogLabel,
                        obj.catalogEntry
                    ), obj
                )
            }
        }
    }

    fun resolvePlaybackObject(obj: CatalogObject): CatalogObject =
        playbackDynamicByKey[UserDatabase.objectKey(obj.catalogLabel, obj.catalogEntry)] ?: obj

    val playbackCurrentLive = playback?.currentObject?.let(::resolvePlaybackObject)

    var targetObject by remember(
        targetRa,
        targetDec
    ) { mutableStateOf<CatalogObject?>(null) }

    LaunchedEffect(viewModel.simulatedTimeMs) {
        selectedObject = null
        selectedPoleIsNorth = null
        targetPopup = null
    }

    LaunchedEffect(viewModel.isEngineRunning, viewModel.isLowPowerMode) {
        if (viewModel.isEngineRunning || viewModel.isLowPowerMode) {
            showTimeBar = false
            showTimePicker = false
        }
    }

    LaunchedEffect(viewModel.isLowPowerMode) {
        if (viewModel.isLowPowerMode) {
            selectedObject = null
            selectedPoleIsNorth = null
            targetPopup = null
            showFullStats = false
            showTelescopeControlInfo = false
            bleConfirmState = null
            viewModel.btTransport.dismissServerAlert()
        }
    }

    LaunchedEffect(viewModel.btTransport.serverState) {
        if (bleConfirmState != null && bleConfirmState != viewModel.btTransport.serverState) {
            bleConfirmState = null
        }
    }

    LaunchedEffect(
        viewModel.isEngineRunning,
        viewModel.isExploreActive,
        targetRa,
        targetDec,
        viewModel.pushOnlyTargetLabel,
        playback?.currentObject,
        playbackCurrentLive,
        solPlanets,
        solComets,
        solAsteroids
    ) {
        if (!viewModel.isEngineRunning) {
            showFullStats = false
            showTelescopeControlInfo = false
            bleConfirmState = null
        }
        if (hasActiveTarget && viewModel.pushOnlyTargetLabel == null) {
            val playbackSnapshot = playback?.currentObject
            val playbackMatch = playbackCurrentLive?.takeIf { live ->
                stats.isTargetMatch(live.ra, live.dec) ||
                        (playbackSnapshot != null && stats.isTargetMatch(
                            playbackSnapshot.ra,
                            playbackSnapshot.dec
                        ))
            }
            if (playbackMatch != null) {
                targetObject = playbackMatch
            } else {
                val solarSystemMatch = (solPlanets + solComets + solAsteroids).firstOrNull {
                    AstrometryUtils.angularDistance(it.ra, it.dec, targetRa, targetDec) < 0.5
                }

                if (solarSystemMatch != null) {
                    targetObject = solarSystemMatch
                } else {
                    targetObject = withContext(Dispatchers.IO) {
                        val obj = viewModel.catalogDb.searchObjects(
                            targetRa = targetRa,
                            targetDec = targetDec,
                            limit = 1,
                            sortBy = "distance"
                        ).firstOrNull()
                        if (obj != null && AstrometryUtils.angularDistance(
                                obj.ra,
                                obj.dec,
                                targetRa,
                                targetDec
                            ) < 0.5
                        ) {
                            obj
                        } else {
                            null
                        }
                    }
                }
            }
            if (viewModel.engineStats.targetRa == targetRa && viewModel.engineStats.targetDec == targetDec) {
                viewModel.activeTargetName = targetObject?.skyMapLabel
            }
            val resolved =
                targetObject?.takeUnless { it.catalogLabel == UserDatabase.CUSTOM_CATALOG_LABEL }
            val currentPopup = targetPopup
            if (resolved != null && currentPopup != null && currentPopup.second == null &&
                currentPopup.third == null && currentPopup.first == (targetRa to targetDec)
            ) {
                targetPopup = Triple(currentPopup.first, resolved, null)
            }
        } else {
            targetObject = null
        }
    }

    BackHandler(enabled = selectedObject != null || selectedPoleIsNorth != null || targetPopup != null || showFullStats || showTelescopeControlInfo || showTimeBar) {
        when {
            showTelescopeControlInfo -> showTelescopeControlInfo = false
            showFullStats -> showFullStats = false
            targetPopup != null -> targetPopup = null
            selectedPoleIsNorth != null -> selectedPoleIsNorth = null
            selectedObject != null -> selectedObject = null
            showTimeBar -> showTimeBar = false
        }
    }

    // Pre-measured static text layouts to avoid allocations during drawing
    val textScale = LocalOliveTextScale.current
    val zenithText = stringResource(Res.string.label_zenith)
    val nadirText = stringResource(Res.string.label_nadir)
    val ncpText = stringResource(Res.string.label_ncp)
    val scpText = stringResource(Res.string.label_scp)
    val ncpFullTitle = stringResource(Res.string.title_north_celestial_pole)
    val scpFullTitle = stringResource(Res.string.title_south_celestial_pole)
    val refTextStyle = remember(extColors, textScale) {
        TextStyle(
            color = extColors.zenithNadir,
            fontSize = (SkyMapTuning.ZENITH_NADIR_FONT_SIZE_SP * textScale).sp,
            fontWeight = FontWeight.SemiBold,
            shadow = Shadow.None,
            textDecoration = TextDecoration.None
        )
    }
    val zenithTextLayout = remember(textMeasurer, zenithText, refTextStyle) {
        textMeasurer.measure(zenithText, refTextStyle)
    }
    val nadirTextLayout = remember(textMeasurer, nadirText, refTextStyle) {
        textMeasurer.measure(nadirText, refTextStyle)
    }
    val ncpTextLayout = remember(textMeasurer, ncpText, refTextStyle) {
        textMeasurer.measure(ncpText, refTextStyle)
    }
    val scpTextLayout = remember(textMeasurer, scpText, refTextStyle) {
        textMeasurer.measure(scpText, refTextStyle)
    }
    val cardinalLabels = mapOf(
        "N" to stringResource(Res.string.dir_north),
        "NE" to stringResource(Res.string.dir_northeast),
        "E" to stringResource(Res.string.dir_east),
        "SE" to stringResource(Res.string.dir_southeast),
        "S" to stringResource(Res.string.dir_south),
        "SW" to stringResource(Res.string.dir_southwest),
        "W" to stringResource(Res.string.dir_west),
        "NW" to stringResource(Res.string.dir_northwest)
    )
    val cardinalLayouts = remember(textMeasurer, extColors, cardinalLabels, textScale) {
        cardinalLabels.mapValues { [_, label] ->
            textMeasurer.measure(
                label,
                style = TextStyle(
                    color = extColors.cardinalLabel,
                    fontSize = (SkyMapTuning.CARDINAL_FONT_SIZE_SP * textScale).sp,
                    fontWeight = FontWeight.Bold,
                    shadow = Shadow.None,
                    textDecoration = TextDecoration.None
                )
            )
        }
    }
    val constellationLayouts = remember(textMeasurer, extColors, textScale) {
        ConstellationData.CONSTELLATIONS.associate { c ->
            c.name to textMeasurer.measure(
                text = c.name,
                style = TextStyle(
                    color = extColors.constellationLabel,
                    fontSize = (SkyMapTuning.CONSTELLATION_FONT_SIZE_SP * textScale).sp,
                    fontWeight = FontWeight.Medium,
                    shadow = Shadow.None,
                    textDecoration = TextDecoration.None
                )
            )
        }
    }

    // Tier 1 in-memory objects (Bright stars <= 5.0 mag & all Messier + bright showcase DSOs)
    var tier1Stars by remember { mutableStateOf<List<CatalogObject>>(emptyList()) }
    var tier1Dso by remember { mutableStateOf<List<CatalogObject>>(emptyList()) }
    LaunchedEffect(Unit) {
        val [stars, dso] = withContext(Dispatchers.IO) {
            val loadedStars = viewModel.catalogDb.searchObjects(
                starFilter = true,
                magLimit = SkyMapTuning.TIER1_STAR_MAG_LIMIT,
                visibilityFilter = "Any",
                sortBy = "brightness",
                limit = 2000
            )
            val messier = viewModel.catalogDb.searchObjects(
                catalogFilter = "M",
                visibilityFilter = "Any",
                limit = 110
            )
            val brightDso = viewModel.catalogDb.searchObjects(
                starFilter = false,
                magLimit = 5.0,
                visibilityFilter = "Any",
                sortBy = "brightness",
                limit = 50
            )
            Pair(loadedStars, (messier + brightDso).distinctBy { it.id })
        }
        tier1Stars = stars
        tier1Dso = dso
    }

    // Tier 2 dynamic background query for dense deep sky objects and stars when zoomed in
    var dynamicCatalogObjects by remember { mutableStateOf<List<CatalogObject>>(emptyList()) }
    var dynamicStars by remember { mutableStateOf<List<CatalogObject>>(emptyList()) }
    val currentTypeFilters = viewModel.catalogTypeFilters
    val currentMagLimit = viewModel.catalogMagLimit
    val isAllTypes =
        currentTypeFilters.isEmpty() || currentTypeFilters == DEFAULT_CATALOG_TYPE_FILTERS

    val currentFrame by rememberUpdatedState(horizontalFrame)

    val effectiveMagLimit by remember(currentMagLimit) {
        derivedStateOf {
            val currentFov = viewModel.skyMapFov
            when {
                currentFov > 60.0 -> minOf(
                    SkyMapTuning.TIER1_STAR_MAG_LIMIT,
                    currentMagLimit ?: SkyMapTuning.TIER1_STAR_MAG_LIMIT
                )

                currentFov > 30.0 -> minOf(6.5, currentMagLimit ?: 6.5)
                currentFov > 15.0 -> minOf(8.0, currentMagLimit ?: 8.0)
                currentFov > 10.0 -> minOf(11.0, currentMagLimit ?: 11.0)
                currentFov > 5.0 -> minOf(13.0, currentMagLimit ?: 13.0)
                else -> currentMagLimit ?: 99.9
            }
        }
    }
    val isDeepFov by remember {
        derivedStateOf { viewModel.skyMapFov <= 15.0 }
    }

    val moonAppearance = remember(solPlanets) {
        solPlanets.firstOrNull { it.isMoonObject() }?.moonAppearance
    }
    val planetAppearances = remember(solPlanets, activeSolEpochMs) {
        buildMap {
            for (planet in solPlanets) {
                val body = PlanetBody.fromCatalogObject(planet) ?: continue
                val distAu = planet.distanceAu ?: continue
                put(
                    planet.id,
                    PlanetEphemeris.compute(body, activeSolEpochMs, planet.ra, planet.dec, distAu)
                )
            }
        }
    }

    // Pre-filter, sort, and partition candidates outside the Canvas draw loop to avoid allocations at 60fps
    val [visibleNonStarCandidates, visibleStarCandidates] = remember(
        solPlanets, solComets, solAsteroids,
        tier1Dso, tier1Stars, dynamicCatalogObjects, dynamicStars,
        currentTypeFilters, currentMagLimit, isAllTypes, effectiveMagLimit, isDeepFov,
        targetRa, targetDec, hasValidLocation, activeSolEpochMs
    ) {
        val nonStars = mutableListOf<CatalogObject>()
        val stars = mutableListOf<CatalogObject>()

        fun isCurrentTarget(obj: CatalogObject): Boolean {
            return targetRa != null && targetDec != null &&
                    AstrometryUtils.angularDistance(obj.ra, obj.dec, targetRa, targetDec) < 0.05
        }

        // 1. Solar System
        if (hasValidLocation) {
            val sunObj = AstrometryUtils.getSun(activeSolEpochMs)
            if (isAllTypes || "Planet" in currentTypeFilters) {
                nonStars.add(sunObj)
            }
        }
        nonStars.addAll(solPlanets.filter { p ->
            isCurrentTarget(p) || (
                    (isAllTypes || "Planet" in currentTypeFilters || p.objectType in currentTypeFilters) &&
                            (p.magnitude == null || p.magnitude <= effectiveMagLimit)
                    )
        })
        nonStars.addAll(solComets.filter { c ->
            isCurrentTarget(c) || (
                    (isAllTypes || "Comet" in currentTypeFilters || c.objectType in currentTypeFilters) &&
                            (c.magnitude != null && c.magnitude <= effectiveMagLimit)
                    )
        })
        nonStars.addAll(solAsteroids.filter { a ->
            isCurrentTarget(a) || (
                    (isAllTypes || "Asteroid" in currentTypeFilters || a.objectType in currentTypeFilters) &&
                            (a.magnitude != null && a.magnitude <= effectiveMagLimit)
                    )
        })

        // 2. DSOs: strictly non-star objects
        nonStars.addAll(
            (tier1Dso + dynamicCatalogObjects)
                .filter { obj ->
                    if (obj.objectType.contains("Star") || obj.objectType == "Unknown" || obj.objectType == "Not Found") return@filter false
                    if (isCurrentTarget(obj)) return@filter true
                    val typeMatches =
                        isAllTypes || obj.objectType in currentTypeFilters || obj.broadCategory in currentTypeFilters
                    val magMatches = when {
                        obj.magnitude != null -> obj.magnitude <= effectiveMagLimit
                        else -> isDeepFov
                    }
                    typeMatches && magMatches
                }
                .distinctBy { it.id }
        )

        // 3. Stars & Multiple Stars: all star-types, including Messier multiple stars (M40),
        // plus bright Str fallback dots when star filters are deselected
        stars.addAll(
            (tier1Stars + dynamicStars + tier1Dso.filter { it.objectType.contains("Star") })
                .filter { obj ->
                    if (isCurrentTarget(obj)) return@filter true
                    if (!isStarTypeFilterMatched(obj, isAllTypes, currentTypeFilters)) {
                        return@filter isBrightStarFallback(obj)
                    }
                    when {
                        obj.magnitude != null -> obj.magnitude <= effectiveMagLimit
                        else -> isDeepFov
                    }
                }
                .distinctBy { it.id }
        )

        val candidateComparator = compareBy<CatalogObject> { getCatalogPriority(it) }
            .thenBy { it.magnitude ?: 99.0 }
        nonStars.sortWith(candidateComparator)
        stars.sortWith(candidateComparator)

        Pair(nonStars, stars)
    }

    val nonStarAltAz = remember(visibleNonStarCandidates, horizontalFrame) {
        val arr = DoubleArray(visibleNonStarCandidates.size * 2)
        for (i in visibleNonStarCandidates.indices) {
            val obj = visibleNonStarCandidates[i]
            val [az, alt] = horizontalFrame.raDecToAltAz(obj.ra, obj.dec)
            arr[i * 2] = az
            arr[i * 2 + 1] = alt
        }
        arr
    }

    val starAltAz = remember(visibleStarCandidates, horizontalFrame) {
        val arr = DoubleArray(visibleStarCandidates.size * 2)
        for (i in visibleStarCandidates.indices) {
            val obj = visibleStarCandidates[i]
            val [az, alt] = horizontalFrame.raDecToAltAz(obj.ra, obj.dec)
            arr[i * 2] = az
            arr[i * 2 + 1] = alt
        }
        arr
    }

    val constellationLineAltAz = remember(horizontalFrame) {
        val lines = ConstellationData.LINES
        val arr = DoubleArray(lines.size * 4)
        for (i in lines.indices) {
            val line = lines[i]
            val [az1, alt1] = horizontalFrame.raDecToAltAz(line.ra1, line.dec1)
            val [az2, alt2] = horizontalFrame.raDecToAltAz(line.ra2, line.dec2)
            val base = i * 4
            arr[base] = az1
            arr[base + 1] = alt1
            arr[base + 2] = az2
            arr[base + 3] = alt2
        }
        arr
    }

    val constellationCenterAltAz = remember(horizontalFrame) {
        val constells = ConstellationData.CONSTELLATIONS
        val arr = DoubleArray(constells.size * 2)
        for (i in constells.indices) {
            val c = constells[i]
            val [az, alt] = horizontalFrame.raDecToAltAz(c.centerRa, c.centerDec)
            arr[i * 2] = az
            arr[i * 2 + 1] = alt
        }
        arr
    }

    val placedCatalogItems = remember { mutableListOf<PlacedCatalogItem>() }
    val placedCatalogIsAbove = remember { mutableListOf<Boolean>() }
    val placedPlanetNorthAngles = remember { HashMap<Int, Float>() }
    val placedPlanetaryMoons = remember { mutableListOf<PlacedMoonItem>() }
    val moonLabelStyle = remember(textScale) {
        TextStyle(fontSize = (10.5f * textScale).sp, fontWeight = FontWeight.Medium)
    }
    val drawnStars = remember { mutableListOf<CatalogObject>() }
    val drawnStarIsAbove = remember { mutableListOf<Boolean>() }
    val placedLabelRects = remember { mutableListOf<Rect>() }
    val placedReticleRects = remember { mutableListOf<Rect>() }
    val placedStarXs = remember { mutableListOf<Float>() }
    val placedStarYs = remember { mutableListOf<Float>() }
    val placedCatalogObjIds = remember { hashSetOf<Int>() }
    val catalogCandidates = remember { mutableListOf<CatalogCandidate>() }
    val drawnPlaybackMarkers = remember { mutableListOf<PlacedCatalogItem>() }
    val drawnTourAnchors = remember { HashMap<String, Pair<Offset, Float>>() }
    val drawnTourStaticAnchors = remember { HashMap<StaticCoLocatedKey, Pair<Offset, Float>>() }
    val lastCatalogLayoutKey = remember { arrayOfNulls<Any>(1) }
    val solarLayoutIndices = remember { IntArray(2) { -1 } }
    val moonLayoutAngles = remember { FloatArray(2) }
    val drawnPoleCoords = remember { FloatArray(4) { Float.NaN } }

    // Reusable Path and Array buffers to eliminate per-frame 60 FPS draw allocations
    val horizonPath = remember { Path() }
    val constellationPath = remember { Path() }
    val camBoxPath = remember { Path() }
    val horizonScreenXs = remember { FloatArray(SkyMapProjection.HORIZON_POINTS.size) }
    val horizonScreenYs = remember { FloatArray(SkyMapProjection.HORIZON_POINTS.size) }
    val horizonScreenValid = remember { BooleanArray(SkyMapProjection.HORIZON_POINTS.size) }
    val hipsRenderState = remember { HiPSRenderState() }
    val hipsTileManager = viewModel.hipsTileManager
    DisposableEffect(hipsTileManager) {
        onDispose {
            hipsRenderState.clear()
        }
    }

    // PathEffects pre-allocated
    val horizonDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f) }
    val fovDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f) }

    val density = LocalDensity.current
    val targetDashEffect = remember(density) {
        with(density) {
            PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 8.dp.toPx()), 0f)
        }
    }
    val strokeHorizon = remember(density, horizonDashEffect) {
        Stroke(
            width = with(density) { 1.5.dp.toPx() },
            pathEffect = horizonDashEffect
        )
    }
    val strokeFovBox = remember(density, fovDashEffect) {
        Stroke(
            width = with(density) { 2.dp.toPx() },
            pathEffect = fovDashEffect
        )
    }
    val strokeObservingListHaloUpcoming = remember(density) {
        with(density) {
            Stroke(
                width = 2.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.5.dp.toPx()), 0f)
            )
        }
    }
    val strokeObservingListHaloPrevious = remember(density) {
        with(density) {
            Stroke(
                width = 1.4.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.5.dp.toPx(), 4.dp.toPx()), 0f)
            )
        }
    }
    val strokeConstellation = remember(density) { Stroke(width = with(density) { 1.5.dp.toPx() }) }
    val strokeZenithCircle = remember(density) { Stroke(width = with(density) { 1.5.dp.toPx() }) }
    val strokeSelectionCircle = remember(density) { Stroke(width = with(density) { 2.dp.toPx() }) }
    val strokeFovCircle = remember(density) {
        Stroke(width = with(density) { 1.5.dp.toPx() }, cap = StrokeCap.Round)
    }
    val fovCirclesMode = viewModel.fovCirclesMode
    val activeFovCircles = remember(fovCirclesMode, viewModel.fovCircleSlots) {
        if (fovCirclesMode == SettingsManager.FOV_MODE_OFF) {
            emptyList()
        } else {
            SettingsManager.normalizeFovCircles(viewModel.fovCircleSlots)
                .map { round(it * 10.0) / 10.0 }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(extColors.skyBackground)
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val currentWidthPx by rememberUpdatedState(widthPx)
        val currentHeightPx by rememberUpdatedState(heightPx)
        val currentBottomInsetPx by rememberUpdatedState(with(density) { bottomOverlayInset.toPx() })
        val currentEndInsetPx by rememberUpdatedState(with(density) { endOverlayInset.toPx() })
        val currentIsRtl by rememberUpdatedState(LocalLayoutDirection.current == LayoutDirection.Rtl)
        val hudDeadZones = remember { mutableMapOf<String, Rect>() }
        val mapRootOrigin = remember { arrayOf(Offset.Zero) }

        LaunchedEffect(
            currentTypeFilters,
            currentMagLimit,
            isAllTypes,
            lat,
            lon,
            hasValidLocation
        ) {
            fun currentHorizontalFrame(): SkyHorizontalFrame = resolveSkyHorizontalFrame(
                hasValidLocation,
                lat,
                lon,
                viewModel.effectiveSkyTimeMs(liveTimeMs)
            )

            snapshotFlow {
                val az = viewModel.skyMapCenterAz ?: initialAltAz.first
                val alt = viewModel.skyMapCenterAlt ?: initialAltAz.second
                val currentFov = viewModel.skyMapFov
                val stepSize = maxOf(0.1, currentFov * 0.15)
                val azStep =
                    (stepSize / cos(alt * (PI / 180.0)).coerceAtLeast(1e-4)).coerceAtMost(360.0)
                val azGrid = floor(az / azStep).toInt()
                val altGrid = floor(alt / stepSize).toInt()
                val fovGrid = floor(
                    ln(currentFov.coerceAtLeast(0.5)) / ln(1.15)
                ).toInt()
                val epochMs = viewModel.effectiveSkyTimeMs(liveTimeMs)
                val lstDeg = if (hasValidLocation) {
                    AstrometryUtils.calculateLST(lon, epochMs)
                } else {
                    0.0
                }
                val lstGrid = floor(lstDeg / stepSize).toInt()
                val precessionYearBucket = if (hasValidLocation) {
                    floor(epochMs / (365.0 * 86_400_000.0)).toInt()
                } else {
                    0
                }
                SkyQueryKey(azGrid, altGrid, fovGrid, lstGrid, precessionYearBucket)
            }
                .debounce(30.milliseconds)
                .collectLatest {
                    val az = viewModel.skyMapCenterAz ?: initialAltAz.first
                    val alt = viewModel.skyMapCenterAlt ?: initialAltAz.second
                    val currentFov = viewModel.skyMapFov
                    if (currentFov < 60.0) {
                        val [ra, dec] = currentHorizontalFrame().altAzToRaDec(az, alt)
                        val stepSize = maxOf(0.1, currentFov * 0.15)
                        val cornerRadius = SkyMapProjection.cornerRadiusDeg(
                            currentFov,
                            currentWidthPx,
                            currentHeightPx
                        )
                        val searchRadius = (cornerRadius + stepSize).coerceIn(0.5, 45.0)
                        val queryMagLimit = when {
                            currentFov > 30.0 -> minOf(6.5, currentMagLimit ?: 6.5)
                            currentFov > 15.0 -> minOf(8.0, currentMagLimit ?: 8.0)
                            currentFov > 10.0 -> minOf(11.0, currentMagLimit ?: 11.0)
                            currentFov > 5.0 -> minOf(13.0, currentMagLimit ?: 13.0)
                            else -> currentMagLimit ?: 99.9
                        }
                        val [dsoObjects, stars] = withContext(Dispatchers.IO) {
                            val dso = viewModel.catalogDb.searchObjects(
                                targetRa = ra,
                                targetDec = dec,
                                maxDistanceDegrees = searchRadius,
                                magLimit = if (currentFov <= 5.0) currentMagLimit else queryMagLimit,
                                includeNullMagnitude = currentFov <= 15.0 && currentMagLimit == null,
                                typeFilters = if (isAllTypes) null else currentTypeFilters,
                                starFilter = false,
                                visibilityFilter = "Any",
                                sortBy = if (currentFov <= 15.0) "priority" else "brightness",
                                limit = 500
                            )
                            val st = viewModel.catalogDb.searchObjects(
                                targetRa = ra,
                                targetDec = dec,
                                maxDistanceDegrees = searchRadius,
                                magLimit = queryMagLimit,
                                includeNullMagnitude = currentFov <= 15.0 && currentMagLimit == null,
                                starFilter = true,
                                visibilityFilter = "Any",
                                sortBy = "brightness",
                                limit = 500
                            )
                            Pair(dso, st)
                        }
                        dynamicCatalogObjects = dsoObjects
                        dynamicStars = stars
                    } else {
                        dynamicCatalogObjects = emptyList()
                        dynamicStars = emptyList()
                    }
                }
        }

        val gestureHadMultiTouch = remember { booleanArrayOf(false) }
        val singleFingerDragPx = remember { floatArrayOf(0f) }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) mapRootOrigin[0] = coords.positionInRoot()
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val pressed =
                                awaitPointerEvent(PointerEventPass.Initial).changes.count { it.pressed }
                            if (pressed >= 2) gestureHadMultiTouch[0] = true
                            else if (pressed == 0) {
                                gestureHadMultiTouch[0] = false
                                singleFingerDragPx[0] = 0f
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        if (zoom != 1f) {
                            viewModel.skyMapFov =
                                (viewModel.skyMapFov / zoom.toDouble()).coerceIn(0.5, 180.0)
                        }
                        if (pan != Offset.Zero) {
                            if (viewModel.isExploreActive) {
                                if (gestureHadMultiTouch[0]) return@detectTransformGestures
                                singleFingerDragPx[0] += hypot(pan.x, pan.y)
                                if (singleFingerDragPx[0] < 10.dp.toPx()) return@detectTransformGestures
                                viewModel.disableExplore()
                            }
                            if (viewModel.skyMapCameraLocked && zoom !in 0.98f..1.02f) {
                                // Pinch-zoom touch noise shouldn't disengage camera lock
                            } else {
                                viewModel.skyMapCameraLocked = false
                                val curAz = viewModel.skyMapCenterAz ?: initialAltAz.first
                                val curAlt = viewModel.skyMapCenterAlt ?: initialAltAz.second
                                val proj = SkyMapProjection(
                                    centerAz = curAz,
                                    centerAlt = curAlt,
                                    fov = viewModel.skyMapFov,
                                    viewportWidth = currentWidthPx,
                                    viewportHeight = currentHeightPx
                                )
                                proj.panBy(pan.x, pan.y)
                                viewModel.skyMapCenterAz = proj.centerAz
                                viewModel.skyMapCenterAlt = proj.centerAlt
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { tapOffset ->
                        val marginPx = SkyMapTuning.HUD_TAP_DEAD_ZONE_MARGIN_DP.toPx()
                        val inBottomBand = currentBottomInsetPx > 0f &&
                                tapOffset.y >= currentHeightPx - currentBottomInsetPx - marginPx
                        val inEndBand = currentEndInsetPx > 0f && if (currentIsRtl) {
                            tapOffset.x <= currentEndInsetPx + marginPx
                        } else {
                            tapOffset.x >= currentWidthPx - currentEndInsetPx - marginPx
                        }
                        val tapInRoot = tapOffset + mapRootOrigin[0]
                        if (inBottomBand || inEndBand ||
                            hudDeadZones.values.any { it.inflate(marginPx).contains(tapInRoot) }
                        ) {
                            return@detectTapGestures
                        }
                        val maxHitPx = 36.dp.toPx()
                        val tapDsoScale =
                            SkyMapTuning.dsoScaleForFov(viewModel.skyMapFov) * viewModel.textSize.scale
                        val hit = findTappedSkyObjectHit(
                            items = if (drawnPlaybackMarkers.isEmpty()) {
                                placedCatalogItems
                            } else {
                                placedCatalogItems + drawnPlaybackMarkers
                            },
                            stars = drawnStars,
                            starXs = placedStarXs,
                            starYs = placedStarYs,
                            tapOffset = tapOffset,
                            maxHitRadiusPx = maxHitPx,
                            iconBiasPx = (SkyMapTuning.BASE_DSO_ICON_SIZE_DP * tapDsoScale * 0.75f).toPx()
                        )
                        val tapped = hit?.first
                        val moonLabelHitPad = 6.dp.toPx()
                        val moonBiasPx = 6.dp.toPx()
                        var bestMoon: PlacedMoonItem? = null
                        var bestMoonDist = minOf(20.dp.toPx(), hit?.second ?: Float.MAX_VALUE)
                        for (m in placedPlanetaryMoons) {
                            val onLabel =
                                m.labelRect?.inflate(moonLabelHitPad)?.contains(tapOffset) == true
                            val d = if (onLabel) {
                                0f
                            } else {
                                (hypot(
                                    m.screenX - tapOffset.x,
                                    m.screenY - tapOffset.y
                                ) - moonBiasPx)
                                    .coerceAtLeast(0.1f)
                            }
                            if (d < bestMoonDist) {
                                bestMoonDist = d
                                bestMoon = m
                            }
                        }
                        val armPx = 10.dp.toPx()
                        val labelLeadPx = 11.dp.toPx()
                        var pickedPoleIsNorth: Boolean? = null
                        var bestPoleDist = minOf(maxHitPx, hit?.second ?: maxHitPx)
                        for (poleIdx in 0..1) {
                            val px = drawnPoleCoords[poleIdx * 2]
                            if (!px.isNaN()) {
                                val py = drawnPoleCoords[poleIdx * 2 + 1]
                                val layout = if (poleIdx == 0) ncpTextLayout else scpTextLayout
                                val onPole = abs(tapOffset.y - py) <= armPx &&
                                        tapOffset.x in (px - armPx)..(px + labelLeadPx + layout.size.width)
                                val d =
                                    if (onPole) -1f else hypot(px - tapOffset.x, py - tapOffset.y)
                                if (d < bestPoleDist) {
                                    bestPoleDist = d
                                    pickedPoleIsNorth = poleIdx == 0
                                }
                            }
                        }
                        if (pickedPoleIsNorth != null) {
                            selectedPoleIsNorth = pickedPoleIsNorth
                            selectedObject = null
                        } else if (bestMoon != null) {
                            selectedObject = bestMoon.parentPlanet
                            selectedPoleIsNorth = null
                        } else if (tapped != null) {
                            selectedObject = tapped
                            selectedPoleIsNorth = null
                        }
                        // Tapping empty space does nothing (preserves selection until dismissed)
                    }
                }
        ) {
            val centerAz = viewModel.skyMapCenterAz ?: initialAltAz.first
            val centerAlt = viewModel.skyMapCenterAlt ?: initialAltAz.second
            val fov = viewModel.skyMapFov
            val projection = SkyMapProjection(
                centerAz = centerAz,
                centerAlt = centerAlt,
                fov = fov,
                viewportWidth = size.width,
                viewportHeight = size.height,
                rotationRad = viewModel.skyMapRollRad
            )

            placedLabelRects.clear()
            placedReticleRects.clear()
            drawnPoleCoords.fill(Float.NaN)

            // 0. Sky Background
            val isNightVision = viewModel.currentTheme != "blue"
            if (viewModel.showSkyBackground && hipsTileManager != null) {
                hipsRenderState.render(
                    drawScope = this,
                    tileManager = hipsTileManager,
                    projection = projection,
                    frame = currentFrame,
                    hasValidLocation = hasValidLocation,
                    isNightVision = isNightVision
                )
            }

            // 1. Local Horizon Line (only when observer location is known)
            if (hasValidLocation) {
                val horizonPoints = SkyMapProjection.HORIZON_POINTS
                val n = horizonPoints.size
                var firstNullIndex = -1
                for (i in 0 until n) {
                    val hp = horizonPoints[i]
                    val pt = projection.toScreenOffset(hp.first, hp.second)
                    if (pt.isSpecified) {
                        horizonScreenXs[i] = pt.x
                        horizonScreenYs[i] = pt.y
                        horizonScreenValid[i] = true
                    } else {
                        horizonScreenValid[i] = false
                        if (firstNullIndex == -1) {
                            firstNullIndex = i
                        }
                    }
                }
                horizonPath.reset()

                if (firstNullIndex == -1) {
                    // Full horizon circle on forward hemisphere -> single closed loop
                    if (horizonScreenValid[0]) {
                        horizonPath.moveTo(horizonScreenXs[0], horizonScreenYs[0])
                        for (i in 1 until n) {
                            if (!horizonScreenValid[i]) continue
                            horizonPath.lineTo(horizonScreenXs[i], horizonScreenYs[i])
                        }
                        horizonPath.close()
                    }
                } else {
                    // Horizon crosses antipode region -> open arc(s) extending to infinity.
                    // Traverse circularly starting after the null gap to trace contiguous visible arcs.
                    // Never call close() on an open arc to prevent chords across screen.
                    var inSegment = false
                    for (i in 0 until n) {
                        val idx = (firstNullIndex + 1 + i) % n
                        if (horizonScreenValid[idx]) {
                            if (!inSegment) {
                                horizonPath.moveTo(horizonScreenXs[idx], horizonScreenYs[idx])
                                inSegment = true
                            } else {
                                horizonPath.lineTo(horizonScreenXs[idx], horizonScreenYs[idx])
                            }
                        } else {
                            inSegment = false
                        }
                    }
                }

                drawPath(
                    path = horizonPath,
                    color = extColors.horizonLine,
                    style = strokeHorizon
                )

                // 2. Cardinal & Intercardinal Points
                val cardinals = SkyMapProjection.CARDINAL_POINTS
                for ([cardinal, coords] in cardinals) {
                    val pt = projection.toScreenOffset(coords.first, coords.second)
                    if (pt.isSpecified && pt.x in 0f..size.width && pt.y in 0f..size.height) {
                        val textLayout = cardinalLayouts[cardinal]
                        if (textLayout != null) {
                            val cLeft = pt.x - textLayout.size.width / 2f
                            val cTop = pt.y - textLayout.size.height / 2f
                            placedLabelRects.add(
                                Rect(
                                    cLeft - 4f,
                                    cTop - 4f,
                                    cLeft + textLayout.size.width + 4f,
                                    cTop + textLayout.size.height + 4f
                                )
                            )
                            drawText(
                                textLayoutResult = textLayout,
                                color = extColors.cardinalLabel,
                                topLeft = Offset(cLeft, cTop)
                            )
                        }
                    }
                }

                // 3. Zenith & Nadir
                val [zenithAz, zenithAlt] = SkyMapProjection.getZenith()
                val zenithPt = projection.toScreenOffset(zenithAz, zenithAlt)
                if (zenithPt.isSpecified && zenithPt.x in -50f..size.width + 50f && zenithPt.y in -50f..size.height + 50f) {
                    val zArm = 10.dp.toPx()
                    val zX = zenithPt.x
                    val zY = zenithPt.y
                    val stroke = 1.5.dp.toPx()
                    drawCircle(
                        extColors.zenithNadir,
                        radius = 3.dp.toPx(),
                        center = Offset(zX, zY),
                        style = strokeZenithCircle
                    )
                    drawLine(
                        extColors.zenithNadir,
                        Offset(zX - zArm, zY),
                        Offset(zX + zArm, zY),
                        strokeWidth = stroke
                    )
                    drawLine(
                        extColors.zenithNadir,
                        Offset(zX, zY - zArm),
                        Offset(zX, zY + zArm),
                        strokeWidth = stroke
                    )
                    val zTop = zY - zenithTextLayout.size.height / 2f
                    val zLeft = zX + 8.dp.toPx()
                    drawText(
                        zenithTextLayout,
                        color = extColors.zenithNadir,
                        topLeft = Offset(zLeft, zTop)
                    )
                }

                val [nadirAz, nadirAlt] = SkyMapProjection.getNadir()
                val nadirPt = projection.toScreenOffset(nadirAz, nadirAlt)
                if (nadirPt.isSpecified && nadirPt.x in -50f..size.width + 50f && nadirPt.y in -50f..size.height + 50f) {
                    val nArm = 8.dp.toPx()
                    val nX = nadirPt.x
                    val nY = nadirPt.y
                    val stroke = 1.5.dp.toPx()
                    drawLine(
                        extColors.zenithNadir,
                        Offset(nX - nArm, nY),
                        Offset(nX + nArm, nY),
                        strokeWidth = stroke
                    )
                    drawLine(
                        extColors.zenithNadir,
                        Offset(nX, nY - nArm),
                        Offset(nX, nY + nArm),
                        strokeWidth = stroke
                    )
                    val nTop = nY - nadirTextLayout.size.height / 2f
                    val nLeft = nX + 6.dp.toPx()
                    drawText(
                        nadirTextLayout,
                        color = extColors.zenithNadir,
                        topLeft = Offset(nLeft, nTop)
                    )
                }

                // North & South Celestial Poles (NCP / SCP)
                for (poleIdx in 0..1) {
                    val isNorth = poleIdx == 0
                    val poleAz = if (isNorth) 0.0 else 180.0
                    val poleAlt = if (isNorth) lat else -lat
                    val polePt = projection.toScreenOffset(poleAz, poleAlt)
                    if (polePt.isSpecified &&
                        polePt.x in -50f..size.width + 50f &&
                        polePt.y in -50f..size.height + 50f
                    ) {
                        val pX = polePt.x
                        val pY = polePt.y
                        drawnPoleCoords[poleIdx * 2] = pX
                        drawnPoleCoords[poleIdx * 2 + 1] = pY
                        val poleColor =
                            if (poleAlt >= 0.0) extColors.zenithNadir else extColors.skyBelowHorizon
                        val pGap = 2.5.dp.toPx()
                        val pArm = 9.dp.toPx()
                        val stroke = 1.5.dp.toPx()
                        drawCircle(
                            poleColor,
                            4.dp.toPx(),
                            Offset(pX, pY),
                            style = strokeZenithCircle
                        )
                        drawLine(poleColor, Offset(pX - pArm, pY), Offset(pX - pGap, pY), stroke)
                        drawLine(poleColor, Offset(pX + pGap, pY), Offset(pX + pArm, pY), stroke)
                        drawLine(poleColor, Offset(pX, pY - pArm), Offset(pX, pY - pGap), stroke)
                        drawLine(poleColor, Offset(pX, pY + pGap), Offset(pX, pY + pArm), stroke)
                        val poleLayout = if (isNorth) ncpTextLayout else scpTextLayout
                        drawText(
                            poleLayout,
                            poleColor,
                            Offset(pX + 11.dp.toPx(), pY - poleLayout.size.height / 2f)
                        )
                    }
                }
            }

            // 4. Batched Constellation Stick Figures
            constellationPath.reset()
            val maxLineLen = widthPx * 0.8f
            val maxLineLenSq = maxLineLen * maxLineLen
            val lineCount = ConstellationData.LINES.size
            for (i in 0 until lineCount) {
                val base = i * 4
                val p1 = projection.toScreenOffset(
                    constellationLineAltAz[base],
                    constellationLineAltAz[base + 1]
                )
                if (p1.isUnspecified) continue
                val p2 = projection.toScreenOffset(
                    constellationLineAltAz[base + 2],
                    constellationLineAltAz[base + 3]
                )
                if (p2.isUnspecified) continue

                // Check distance to avoid cross-screen lines if wrap occurs
                val dx = p1.x - p2.x
                val dy = p1.y - p2.y
                if (dx * dx + dy * dy < maxLineLenSq) {
                    constellationPath.moveTo(p1.x, p1.y)
                    constellationPath.lineTo(p2.x, p2.y)
                }
            }
            drawPath(
                path = constellationPath,
                color = extColors.constellationLine,
                style = strokeConstellation
            )

            // 5. Constellation Names
            if (fov in 20.0..130.0) {
                val constells = ConstellationData.CONSTELLATIONS
                for (i in constells.indices) {
                    val constell = constells[i]
                    val pt = projection.toScreenOffset(
                        constellationCenterAltAz[i * 2],
                        constellationCenterAltAz[i * 2 + 1]
                    )
                    if (pt.isSpecified && pt.x in 0f..size.width && pt.y in 0f..size.height) {
                        val textLayout = constellationLayouts[constell.name]
                        if (textLayout != null) {
                            val cLeft = pt.x - textLayout.size.width / 2f
                            val cTop = pt.y - textLayout.size.height / 2f
                            placedLabelRects.add(
                                Rect(
                                    cLeft - 2f,
                                    cTop - 2f,
                                    cLeft + textLayout.size.width + 2f,
                                    cTop + textLayout.size.height + 2f
                                )
                            )
                            drawText(
                                textLayoutResult = textLayout,
                                color = extColors.constellationLabel,
                                topLeft = Offset(cLeft, cTop)
                            )
                        }
                    }
                }
            }

            // 6. Camera FOV Box & Live Video Preview (rendered before stars/labels so overlays remain visible)
            val camRa = stats.ra
            val camDec = stats.dec
            val cameraFrame = if (viewModel.showLiveCamera) viewModel.latestFrame else null

            val isMirrored = stats.isMirrored == true
            val mirrorScaleX = if (isMirrored) -1f else 1f

            val camCenterRa = stats.centerRa ?: camRa
            val camCenterDec = stats.centerDec ?: camDec

            val fovScale = SkyMapTuning.dsoScaleForFov(fov)
            val dsoScale = fovScale * textScale
            val iconSize = (SkyMapTuning.BASE_DSO_ICON_SIZE_DP * dsoScale).toPx()

            var boxPath: Path? = null
            var matrix: Matrix? = null
            var camBoxRect: Rect? = null
            var camFov = 0.0
            var camRoll = 0.0

            if (viewModel.isEngineRunning && stats.fov != null && camCenterRa != null && camCenterDec != null) {
                val baseFovRad = Math.toRadians(stats.fov)
                val aspect =
                    cameraFrame?.let { it.width.toDouble() / it.height.toDouble() }
                        ?: viewModel.latestFrameAspect
                val effectiveFovRad = if (aspect > 1.0) {
                    2.0 * atan(tan(baseFovRad / 2.0) / aspect)
                } else {
                    baseFovRad
                }
                camFov = Math.toDegrees(effectiveFovRad)
                camRoll = stats.roll ?: 0.0
                val corners = SkyMapProjection.computeCameraFovCorners(
                    camCenterRa,
                    camCenterDec,
                    camFov,
                    camRoll,
                    imageAspect = aspect
                )
                val cornerPoints =
                    corners.mapNotNull {
                        projection.toScreenRaDec(
                            it.first,
                            it.second,
                            currentFrame
                        )
                    }
                if (cornerPoints.size == 4) {
                    val p0 = cornerPoints[0]
                    val p1 = cornerPoints[1]
                    val p2 = cornerPoints[2]
                    val p3 = cornerPoints[3]

                    val minX = minOf(p0.first, p1.first, p2.first, p3.first)
                    val maxX = maxOf(p0.first, p1.first, p2.first, p3.first)
                    val minY = minOf(p0.second, p1.second, p2.second, p3.second)
                    val maxY = maxOf(p0.second, p1.second, p2.second, p3.second)
                    camBoxRect = Rect(minX - 20f, minY - 20f, maxX + 20f, maxY + 20f)

                    camBoxPath.reset()
                    camBoxPath.moveTo(p0.first, p0.second)
                    camBoxPath.lineTo(p1.first, p1.second)
                    camBoxPath.lineTo(p2.first, p2.second)
                    camBoxPath.lineTo(p3.first, p3.second)
                    camBoxPath.close()
                    boxPath = camBoxPath

                    val mat = if (cameraFrame != null) {
                        SkyMapProjection.computeQuadHomography(
                            srcW = cameraFrame.width.toFloat(),
                            srcH = cameraFrame.height.toFloat(),
                            p0 = p0,
                            p1 = p1,
                            p2 = p2,
                            p3 = p3,
                            mirrorScaleX = mirrorScaleX
                        )
                    } else null
                    matrix = mat

                    // Live Camera Video stretched to fit the camera bounding box exactly
                    if (mat != null && cameraFrame != null) {
                        clipPath(camBoxPath) {
                            withTransform({
                                transform(mat)
                            }) {
                                drawImage(
                                    image = cameraFrame,
                                    srcOffset = IntOffset.Zero,
                                    srcSize = IntSize(cameraFrame.width, cameraFrame.height),
                                    dstOffset = IntOffset.Zero,
                                    dstSize = IntSize(cameraFrame.width, cameraFrame.height)
                                )
                            }
                        }
                    }

                    // Dashed FOV border framing the camera view
                    val isEstimate = stats.isEstimateOrFailedSolve
                    val boxColor =
                        if (isEstimate) extColors.fovBoxEstimate else extColors.fovBoxSolved
                    drawPath(
                        path = camBoxPath,
                        color = boxColor,
                        style = strokeFovBox
                    )
                }
            }

            // 7. Stars & Catalog Objects Rendering (gated so stationary redraws reuse screen layout)
            val maxMag = (effectiveMagLimit + 0.5).coerceAtLeast(6.0)
            val camBoxActive =
                camBoxRect != null && matrix != null && cameraFrame != null && camCenterRa != null && camCenterDec != null
            val layoutKey = listOf(
                extColors,
                textScale,
                centerAz,
                centerAlt,
                viewModel.skyMapRollRad,
                fov,
                size.width,
                size.height,
                hasValidLocation,
                currentFrame,
                visibleNonStarCandidates,
                visibleStarCandidates,
                moonAppearance,
                planetAppearances,
                effectiveMagLimit,
                currentTypeFilters,
                targetRa,
                targetDec,
                camBoxActive,
                if (camBoxActive) camCenterRa else null,
                if (camBoxActive) camCenterDec else null,
                if (camBoxActive) camFov else null,
                if (camBoxActive) camRoll else null,
                if (camBoxActive) stats.distortion else null,
                if (camBoxActive) mirrorScaleX else null,
                if (camBoxActive) cameraFrame.width else null,
                if (camBoxActive) cameraFrame.height else null
            )

            if (layoutKey != lastCatalogLayoutKey[0]) {
                lastCatalogLayoutKey[0] = layoutKey
                placedCatalogItems.clear()
                placedCatalogIsAbove.clear()
                placedPlanetNorthAngles.clear()
                placedPlanetaryMoons.clear()
                drawnStars.clear()
                drawnStarIsAbove.clear()
                placedStarXs.clear()
                placedStarYs.clear()
                placedCatalogObjIds.clear()
                catalogCandidates.clear()

                // Coordinate mapper for catalog objects (applying optical distortion correction inside camera box)
                fun projectCandidate(
                    az: Double,
                    alt: Double,
                    objRa: Double,
                    objDec: Double
                ): Offset {
                    val stdOffset = projection.toScreenOffset(az, alt)
                    if (stdOffset.isUnspecified) return Offset.Unspecified
                    if (camBoxRect != null && camBoxRect.contains(stdOffset) &&
                        matrix != null && cameraFrame != null && camCenterRa != null && camCenterDec != null
                    ) {
                        val camPix = AstrometryUtils.projectToScreen(
                            ra = objRa,
                            dec = objDec,
                            centerRa = camCenterRa,
                            centerDec = camCenterDec,
                            roll = camRoll,
                            fov = camFov,
                            screenWidth = cameraFrame.width.toFloat(),
                            screenHeight = cameraFrame.height.toFloat(),
                            imageWidth = cameraFrame.width,
                            imageHeight = cameraFrame.height,
                            centerPixelX = cameraFrame.width / 2f,
                            centerPixelY = cameraFrame.height / 2f,
                            distortion = stats.distortion
                        )
                        if (camPix != null && camPix.first in 0f..cameraFrame.width.toFloat() && camPix.second in 0f..cameraFrame.height.toFloat()) {
                            val px =
                                if (mirrorScaleX < 0f) cameraFrame.width.toFloat() - camPix.first else camPix.first
                            return matrix.map(Offset(px, camPix.second))
                        }
                    }
                    return stdOffset
                }

                val starLabelMagLimit = when {
                    fov <= 15.0 -> effectiveMagLimit
                    fov <= 25.0 -> 5.0
                    fov <= 50.0 -> 4.0
                    else -> 3.0
                }

                // Pass 1: Catalog Objects with labels (DSOs, Planets, Comets, Asteroids + Eligible Stars)
                val minSolarDiscRadiusPx =
                    (SkyMapTuning.MIN_SOLAR_DISC_RADIUS_DP * textScale).toPx()
                val minTruePlanetGlobeRadiusPx = 1.6.dp.toPx()

                fun planetDiscRadiusPx(pt: Offset, app: PlanetAppearance): Float {
                    val globeR = projection.projectAngularCircle(
                        pt,
                        app.angularDiameterArcsec / 3600.0
                    )?.radiusPx ?: 0f
                    if (globeR < minTruePlanetGlobeRadiusPx) return 0f
                    return if (app.body == PlanetBody.SATURN) globeR * SATURN_RING_OUTER else globeR
                }

                for (i in visibleNonStarCandidates.indices) {
                    val obj = visibleNonStarCandidates[i]
                    val pt = projectCandidate(
                        nonStarAltAz[i * 2],
                        nonStarAltAz[i * 2 + 1],
                        obj.ra,
                        obj.dec
                    )
                    if (pt.isUnspecified) continue

                    val planetApp = planetAppearances[obj.id]
                    val discRadius = when {
                        obj.isSunObject() || obj.isMoonObject() -> {
                            val deg = if (obj.isSunObject()) AstrometryUtils.SUN_MEAN_DIAMETER_DEG
                            else AstrometryUtils.MOON_MEAN_DIAMETER_DEG
                            (projection.projectAngularCircle(pt, deg)?.radiusPx ?: 0f)
                                .coerceAtLeast(minSolarDiscRadiusPx)
                        }

                        planetApp != null -> planetDiscRadiusPx(pt, planetApp)
                        else -> 0f
                    }
                    val cullMargin = discRadius + 20f
                    if (pt.x in -cullMargin..(size.width + cullMargin) &&
                        pt.y in -cullMargin..(size.height + cullMargin)
                    ) {
                        catalogCandidates.add(CatalogCandidate(obj, pt, discRadius))
                    }
                }
                for (i in visibleStarCandidates.indices) {
                    val star = visibleStarCandidates[i]
                    val isStarTarget = stats.isTargetMatch(star.ra, star.dec)
                    if (!isStarTarget && !isStarTypeFilterMatched(
                            star,
                            isAllTypes,
                            currentTypeFilters
                        )
                    ) {
                        continue
                    }
                    val isEligible = isStarTarget ||
                            star.catalogLabel == "M" ||
                            (!star.commonName.isNullOrBlank() && !star.isFakeCommonName) ||
                            (star.magnitude != null && star.magnitude <= starLabelMagLimit) ||
                            (star.magnitude == null && fov <= 15.0)
                    if (isEligible) {
                        val pt = projectCandidate(
                            starAltAz[i * 2],
                            starAltAz[i * 2 + 1],
                            star.ra,
                            star.dec
                        )
                        if (pt.isSpecified && pt.x in -20f..(size.width + 20f) && pt.y in -20f..(size.height + 20f)) {
                            catalogCandidates.add(CatalogCandidate(star, pt))
                        }
                    }
                }

                val computedCatalogItems = layoutCatalogItems(
                    candidates = catalogCandidates,
                    textMeasurer = textMeasurer,
                    viewportWidth = size.width,
                    viewportHeight = size.height,
                    targetRa = targetRa,
                    targetDec = targetDec,
                    maxLabels = if (fov < 80.0) SkyMapTuning.MAX_DSO_LABELS else 0,
                    uiScale = dsoScale,
                    minDecrowdScale = fovScale,
                    fontSizeSp = SkyMapTuning.BASE_DSO_LABEL_FONT_SIZE_SP,
                    placedReticles = placedReticleRects,
                    placedLabels = placedLabelRects,
                    extendedColors = extColors
                )
                placedCatalogItems.addAll(computedCatalogItems)
                var sunIdx = -1
                var moonIdx = -1
                for (i in placedCatalogItems.indices) {
                    val item = placedCatalogItems[i]
                    placedCatalogObjIds.add(item.obj.id)
                    if (item.obj.isSunObject()) {
                        sunIdx = i
                    } else if (item.obj.isMoonObject()) {
                        moonIdx = i
                    }
                    val isAbove = !hasValidLocation || currentFrame.isAboveHorizon(
                        item.obj.ra,
                        item.obj.dec
                    )
                    placedCatalogIsAbove.add(isAbove)
                }
                solarLayoutIndices[0] = sunIdx
                solarLayoutIndices[1] = moonIdx

                fun skyStepAngleDeg(
                    baseRa: Double,
                    baseDec: Double,
                    step: Pair<Double, Double>?
                ): Float {
                    if (step == null) return 0f
                    val basePt = projection.toScreenRaDecOffset(baseRa, baseDec, currentFrame)
                    if (basePt.isUnspecified) return 0f
                    val stepPt =
                        projection.toScreenRaDecOffset(step.first, step.second, currentFrame)
                    if (stepPt.isUnspecified) return 0f
                    val dx = stepPt.x - basePt.x
                    val dy = stepPt.y - basePt.y
                    if (dx * dx + dy * dy < 1e-8f) return 0f
                    return (atan2(dy.toDouble(), dx.toDouble()) * (180.0 / PI)).toFloat()
                }

                if (moonIdx >= 0 && moonAppearance != null) {
                    val moonObj = placedCatalogItems[moonIdx].obj
                    moonLayoutAngles[0] =
                        skyStepAngleDeg(moonObj.ra, moonObj.dec, moonAppearance.northStepRaDec)
                    moonLayoutAngles[1] =
                        skyStepAngleDeg(moonObj.ra, moonObj.dec, moonAppearance.sunStepRaDec)
                }
                for (i in placedCatalogItems.indices) {
                    val item = placedCatalogItems[i]
                    if (item.discRadiusPx <= 0f) continue
                    val planetApp = planetAppearances[item.obj.id] ?: continue
                    placedPlanetNorthAngles[item.obj.id] =
                        skyStepAngleDeg(
                            item.obj.ra,
                            item.obj.dec,
                            planetApp.northPoleStepRaDec
                        ) + 90f
                }

                // Pass 1b: Planetary moons at deep zoom (<= 3° FOV), culled when inside parent planet disc/icon
                if (fov <= 3.0 && (isAllTypes || "Planet" in currentTypeFilters)) {
                    val planetCullMargin = maxOf(250f, (0.004 * projection.scale).toFloat() + 24f)
                    val discClearancePadPx = 3.dp.toPx()
                    val dotClearancePx = 5.dp.toPx()
                    val dotClearanceSq = dotClearancePx * dotClearancePx
                    val moonLabelGap = 4.dp.toPx()
                    val moonLabelPad = 2.dp.toPx()
                    for (planet in solPlanets) {
                        val planetApp = planetAppearances[planet.id] ?: continue
                        val moons = planetApp.moons
                        if (moons.isEmpty()) continue
                        val [pAz, pAlt] = currentFrame.raDecToAltAz(planet.ra, planet.dec)
                        val pPt = projectCandidate(pAz, pAlt, planet.ra, planet.dec)
                        if (pPt.isUnspecified ||
                            pPt.x < -planetCullMargin || pPt.x > size.width + planetCullMargin ||
                            pPt.y < -planetCullMargin || pPt.y > size.height + planetCullMargin
                        ) continue
                        val discR = planetDiscRadiusPx(pPt, planetApp)
                        val minParentClearancePx =
                            if (discR > 0f) discR + discClearancePadPx else iconSize * 0.72f
                        for (moon in moons) {
                            if (moon.isOcculted || moon.isEclipsed || moon.magnitude > effectiveMagLimit) continue
                            val [mAz, mAlt] = currentFrame.raDecToAltAz(moon.raDeg, moon.decDeg)
                            val mPt = projectCandidate(mAz, mAlt, moon.raDeg, moon.decDeg)
                            if (mPt.isUnspecified ||
                                mPt.x < -12f || mPt.x > size.width + 12f ||
                                mPt.y < -12f || mPt.y > size.height + 12f
                            ) continue
                            if (hypot(mPt.x - pPt.x, mPt.y - pPt.y) < minParentClearancePx) continue
                            val overlapsMoon = placedPlanetaryMoons.any { existing ->
                                val dx = mPt.x - existing.screenX
                                val dy = mPt.y - existing.screenY
                                dx * dx + dy * dy < dotClearanceSq
                            }
                            if (overlapsMoon) continue

                            val measured = textMeasurer.measure(moon.name, moonLabelStyle)
                            val lw = measured.size.width.toFloat()
                            val lh = measured.size.height.toFloat()
                            var chosenLayout: TextLayoutResult? = null
                            var chosenRect: Rect? = null
                            for (slot in 0..3) {
                                val candL = when (slot) {
                                    0 -> mPt.x + moonLabelGap
                                    1 -> mPt.x - moonLabelGap - lw
                                    else -> mPt.x - lw * 0.5f
                                }
                                val candT = when (slot) {
                                    2 -> mPt.y + moonLabelGap
                                    3 -> mPt.y - moonLabelGap - lh
                                    else -> mPt.y - lh * 0.5f
                                }
                                if (candL < 4f || candL + lw > size.width - 4f ||
                                    candT < 4f || candT + lh > size.height - 4f
                                ) continue
                                val rect = Rect(candL, candT, candL + lw, candT + lh)
                                val inflated = rect.inflate(moonLabelPad)
                                if (placedLabelRects.none { it.overlaps(inflated) } &&
                                    placedReticleRects.none { it.overlaps(inflated) }
                                ) {
                                    placedLabelRects.add(inflated)
                                    chosenLayout = measured
                                    chosenRect = rect
                                    break
                                }
                            }
                            val magT = ((moon.magnitude - 4.6) / 10.2).toFloat().coerceIn(0f, 1f)
                            placedPlanetaryMoons.add(
                                PlacedMoonItem(
                                    parentPlanet = planet,
                                    screenX = mPt.x,
                                    screenY = mPt.y,
                                    dotRadiusPx = (1.7f - 0.6f * magT).dp.toPx(),
                                    isAbove = !hasValidLocation || mAlt >= 0.0,
                                    textLayout = chosenLayout,
                                    labelRect = chosenRect
                                )
                            )
                        }
                    }
                }

                // Pass 2: Starfield Dots decrowding
                val minStarDistPx = if (fov < 5.0) 1.2f else 3.0f
                val minStarDistSq = minStarDistPx * minStarDistPx

                for (i in visibleStarCandidates.indices) {
                    val obj = visibleStarCandidates[i]
                    val az = starAltAz[i * 2]
                    val alt = starAltAz[i * 2 + 1]
                    val screenPt = projectCandidate(az, alt, obj.ra, obj.dec)
                    if (screenPt.isUnspecified ||
                        screenPt.x < -20f || screenPt.x > size.width + 20f ||
                        screenPt.y < -20f || screenPt.y > size.height + 20f
                    ) continue

                    val isPlacedCatalogStar = obj.id in placedCatalogObjIds
                    val isMultipleStarIcon =
                        shouldDrawMultipleStarIcon(obj, fov, isAllTypes, currentTypeFilters)
                    if (isPlacedCatalogStar && isMultipleStarIcon) continue

                    // Cull stars physically occulted behind the Sun or Moon disc.
                    if (!isPlacedCatalogStar) {
                        var occulted = false
                        if (sunIdx >= 0) {
                            val sItem = placedCatalogItems[sunIdx]
                            val dx = screenPt.x - sItem.screenX
                            val dy = screenPt.y - sItem.screenY
                            if (dx * dx + dy * dy < sItem.discRadiusPx * sItem.discRadiusPx) {
                                occulted = true
                            }
                        }
                        if (!occulted && moonIdx >= 0) {
                            val mItem = placedCatalogItems[moonIdx]
                            val dx = screenPt.x - mItem.screenX
                            val dy = screenPt.y - mItem.screenY
                            if (dx * dx + dy * dy < mItem.discRadiusPx * mItem.discRadiusPx) {
                                occulted = true
                            }
                        }
                        if (occulted) continue
                    }

                    // Decrowding: skip faint star dots under placed catalog reticles, while always
                    // preserving bright Str alignment stars (e.g. Polaris next to SaA 8 "Diamond Ring").
                    if (!isPlacedCatalogStar) {
                        if (!isBrightStarFallback(obj)) {
                            var inReticle = false
                            for (rIdx in placedReticleRects.indices) {
                                if (placedReticleRects[rIdx].contains(screenPt)) {
                                    inReticle = true
                                    break
                                }
                            }
                            if (inReticle) continue
                        }

                        var tooClose = false
                        val numPoints = placedStarXs.size
                        for (pIdx in 0 until numPoints) {
                            val px = placedStarXs[pIdx]
                            val dx = abs(px - screenPt.x)
                            if (dx >= minStarDistPx) continue
                            val py = placedStarYs[pIdx]
                            val dy = abs(py - screenPt.y)
                            if (dy >= minStarDistPx) continue
                            if (dx * dx + dy * dy < minStarDistSq) {
                                tooClose = true
                                break
                            }
                        }
                        if (tooClose) continue
                    }

                    placedStarXs.add(screenPt.x)
                    placedStarYs.add(screenPt.y)
                    drawnStars.add(obj)
                    drawnStarIsAbove.add(!hasValidLocation || alt >= 0.0)
                }
            }

            drawnPlaybackMarkers.clear()
            if (playback != null) {
                drawnTourAnchors.clear()
                drawnTourStaticAnchors.clear()
            }

            fun recordTourAnchor(
                obj: CatalogObject,
                screenX: Float,
                screenY: Float,
                discRadiusPx: Float
            ) {
                if (playback == null) return
                val anchorVal = Offset(screenX, screenY) to discRadiusPx
                val key = UserDatabase.objectKey(obj.catalogLabel, obj.catalogEntry)
                if (key in playback.itemKeys) {
                    drawnTourAnchors[key] = anchorVal
                }
                if (!CatalogDatabase.isDynamicObject(obj)) {
                    val staticKey = StaticCoLocatedKey(obj.ra, obj.dec, obj.objectType)
                    if (staticKey in playback.staticCoLocatedKeys) {
                        drawnTourStaticAnchors[staticKey] = anchorVal
                    }
                }
            }

            // Draw Pass 1: Decrowded Starfield Dots & Multiple Star Icons
            for (i in drawnStars.indices) {
                val obj = drawnStars[i]
                val sx = placedStarXs[i]
                val sy = placedStarYs[i]
                val isAbove = drawnStarIsAbove[i]
                val baseColor =
                    if (isAbove) extColors.starAboveHorizon else extColors.skyBelowHorizon
                val isMultipleStarIcon =
                    shouldDrawMultipleStarIcon(obj, fov, isAllTypes, currentTypeFilters)

                if (isMultipleStarIcon) {
                    recordTourAnchor(obj, sx, sy, 0f)
                    val [iconVector, _] = obj.getIconAndColor(extColors)
                    val painter = catalogPainters[iconVector]
                    if (painter != null) {
                        translate(
                            left = sx - iconSize / 2f,
                            top = sy - iconSize / 2f
                        ) {
                            with(painter) {
                                draw(
                                    size = Size(iconSize, iconSize),
                                    colorFilter = ColorFilter.tint(baseColor)
                                )
                            }
                        }
                    }
                } else {
                    val mag = obj.magnitude ?: 5.0
                    val radius = (maxMag - mag).coerceIn(0.8, 5.0).toFloat()
                    drawCircle(
                        color = baseColor,
                        radius = radius,
                        center = Offset(sx, sy)
                    )
                }
            }

            // Draw Pass 2: True-Size Sun & Moon Discs (Sun first, then Moon on top for eclipses/occultations)
            val sunItemIndex = solarLayoutIndices[0]
            val moonItemIndex = solarLayoutIndices[1]
            if (sunItemIndex in placedCatalogItems.indices) {
                val sunItem = placedCatalogItems[sunItemIndex]
                drawSunDisc(
                    center = Offset(sunItem.screenX, sunItem.screenY),
                    radiusPx = sunItem.discRadiusPx,
                    isNightVision = isNightVision,
                    isAboveHorizon = placedCatalogIsAbove[sunItemIndex]
                )
            }
            if (moonItemIndex in placedCatalogItems.indices && moonAppearance != null) {
                val moonItem = placedCatalogItems[moonItemIndex]
                drawMoonDisc(
                    moonMesh = moonMesh,
                    center = Offset(moonItem.screenX, moonItem.screenY),
                    radiusPx = moonItem.discRadiusPx,
                    phaseAngleRad = moonAppearance.phaseAngleRad,
                    lunarNorthAngleDeg = moonLayoutAngles[0],
                    brightLimbAngleDeg = moonLayoutAngles[1],
                    isNightVision = isNightVision,
                    isAboveHorizon = placedCatalogIsAbove[moonItemIndex],
                    skyBackground = extColors.skyBackground
                )
            }
            for (i in placedCatalogItems.indices) {
                val item = placedCatalogItems[i]
                if (item.discRadiusPx <= 0f) continue
                val planetApp = planetAppearances[item.obj.id] ?: continue
                val eqRadiusPx = if (planetApp.body == PlanetBody.SATURN) {
                    item.discRadiusPx / SATURN_RING_OUTER
                } else {
                    item.discRadiusPx
                }
                drawPlanetDisc(
                    appearance = planetApp,
                    sphereMesh = planetMeshes.sphere(planetApp.body),
                    ringMesh = planetMeshes.ring(planetApp.body),
                    center = Offset(item.screenX, item.screenY),
                    equatorialRadiusPx = eqRadiusPx,
                    northPoleAngleDeg = placedPlanetNorthAngles[item.obj.id] ?: 0f,
                    isNightVision = isNightVision,
                    isAboveHorizon = placedCatalogIsAbove[i]
                )
            }

            // Draw Pass 3: Placed Catalog Icons & Labels
            for (i in placedCatalogItems.indices) {
                val item = placedCatalogItems[i]
                val isAbove = placedCatalogIsAbove[i]
                val [iconVector, themedColor] = item.obj.getIconAndColor(extColors)
                val baseColor =
                    if (isAbove) themedColor else extColors.skyBelowHorizon

                val isMultipleStar =
                    item.obj.objectType == "Multiple Star" || item.obj.objectType == "Double Star"
                val isStarDot = item.obj.objectType == "Star" ||
                        (isMultipleStar && !shouldDrawMultipleStarIcon(
                            item.obj,
                            fov,
                            isAllTypes,
                            currentTypeFilters
                        ))
                val isExtendedDisc =
                    item.discRadiusPx > 0f || item.obj.isSunObject() || item.obj.isMoonObject()
                recordTourAnchor(item.obj, item.screenX, item.screenY, item.discRadiusPx)
                val painter =
                    if (!isStarDot && !isExtendedDisc) catalogPainters[iconVector] else null

                if (painter != null) {
                    translate(
                        left = item.screenX - iconSize / 2f,
                        top = item.screenY - iconSize / 2f
                    ) {
                        with(painter) {
                            draw(
                                size = Size(iconSize, iconSize),
                                colorFilter = ColorFilter.tint(baseColor)
                            )
                        }
                    }
                }

                val labelRect = item.labelRect
                val textLayout = item.textLayout
                if (labelRect != null && textLayout != null) {
                    drawText(
                        textLayout,
                        color = baseColor,
                        topLeft = Offset(labelRect.left, labelRect.top)
                    )
                }
            }

            if (placedPlanetaryMoons.isNotEmpty()) {
                for (m in placedPlanetaryMoons) {
                    val moonColor =
                        if (m.isAbove) extColors.catSolarSystem else extColors.skyBelowHorizon
                    drawCircle(
                        color = moonColor,
                        radius = m.dotRadiusPx,
                        center = Offset(m.screenX, m.screenY)
                    )
                    val mLabelRect = m.labelRect
                    if (m.textLayout != null && mLabelRect != null) {
                        drawText(
                            m.textLayout,
                            color = moonColor,
                            topLeft = Offset(mLabelRect.left, mLabelRect.top)
                        )
                    }
                }
            }

            // Draw Pass 3b: Observing List Playback Markers (always draw dashed circle over map without collision culling)
            if (playback != null) {
                val activeTargetObj = if (hasActiveTarget) targetObject else playbackCurrentLive
                val selObjForTour = selectedObject
                val haloPadPx = 4.dp.toPx()

                for (i in playback.items.indices) {
                    val itemObj = playback.items[i]
                    val liveObj = resolvePlaybackObject(itemObj)
                    val key = UserDatabase.objectKey(liveObj.catalogLabel, liveObj.catalogEntry)
                    val anchor = drawnTourAnchors[key]
                        ?: if (!CatalogDatabase.isDynamicObject(liveObj)) {
                            drawnTourStaticAnchors[
                                StaticCoLocatedKey(liveObj.ra, liveObj.dec, liveObj.objectType)
                            ]
                        } else {
                            null
                        }

                    val center = anchor?.first
                        ?: projection.toScreenRaDecOffset(liveObj.ra, liveObj.dec, currentFrame)
                    if (center.isUnspecified) continue

                    val haloRadius = maxOf(iconSize * 0.68f, (anchor?.second ?: 0f) + haloPadPx)
                    if (center.x < -haloRadius || center.x > size.width + haloRadius ||
                        center.y < -haloRadius || center.y > size.height + haloRadius
                    ) {
                        continue
                    }

                    val isSelected =
                        selObjForTour != null && isSameOrCoLocatedCatalogObject(
                            liveObj,
                            selObjForTour
                        )
                    val isActiveTourTarget =
                        (activeTargetObj != null && isSameOrCoLocatedCatalogObject(
                            liveObj,
                            activeTargetObj
                        )) ||
                                (hasActiveTarget &&
                                        (stats.isTargetMatch(liveObj.ra, liveObj.dec) ||
                                                stats.isTargetMatch(itemObj.ra, itemObj.dec)))

                    if (anchor == null && !isSelected) {
                        drawnPlaybackMarkers.add(PlacedCatalogItem(liveObj, center.x, center.y))
                    }
                    if (isSelected || isActiveTourTarget) continue

                    val isPrevious = i < playback.currentIndex
                    val isAbove =
                        !hasValidLocation || horizontalFrame.isAboveHorizon(liveObj.ra, liveObj.dec)
                    val isSubdued = isPrevious || !isAbove
                    val markerColor = when {
                        !isAbove -> extColors.skyBelowHorizon
                        isPrevious -> extColors.observingListMarkerPrevious
                        else -> extColors.observingListMarker
                    }
                    drawCircle(
                        color = markerColor,
                        radius = haloRadius,
                        center = center,
                        style = if (isSubdued) {
                            strokeObservingListHaloPrevious
                        } else {
                            strokeObservingListHaloUpcoming
                        }
                    )
                }
            }

            // 8. Telescope Alignment Point Reticle (4-corner bracket, scaled to catalog icons)
            fun projectCameraBoresight(): Offset? =
                if (camRa != null && camDec != null) {
                    projection.toScreenRaDecOffset(camRa, camDec, currentFrame)
                        .takeIf { it.isSpecified }
                } else null

            val alignPt: Offset? = if (boxPath != null) {
                if (matrix != null && cameraFrame != null) {
                    val rawTargetPxX = (stats.targetPixelX ?: (cameraFrame.width / 2.0)).toFloat()
                    val rawTargetPxY = (stats.targetPixelY ?: (cameraFrame.height / 2.0)).toFloat()
                    matrix.map(Offset(rawTargetPxX, rawTargetPxY))
                } else {
                    projectCameraBoresight()
                }
            } else if (viewModel.isEngineRunning) {
                projectCameraBoresight()
            } else if (viewModel.isExploreActive) {
                Offset(size.width / 2f, size.height / 2f)
            } else null
            val fovAnchorPt = when {
                activeFovCircles.isEmpty() -> null
                viewModel.isEngineRunning -> alignPt
                fovCirclesMode == SettingsManager.FOV_MODE_ALWAYS -> Offset(
                    size.width / 2f,
                    size.height / 2f
                )

                else -> null
            }
            val reticleColor = if (viewModel.isEngineRunning && stats.fov == null) {
                if (stats.isEstimateOrFailedSolve) extColors.fovBoxEstimate else extColors.fovBoxSolved
            } else {
                extColors.alignReticle
            }
            val minFovRadiusPx = 6.dp.toPx()
            val visibleFovCircles = if (fovAnchorPt != null && activeFovCircles.isNotEmpty()) {
                activeFovCircles.mapNotNull { deg ->
                    val projected =
                        projection.projectAngularCircle(fovAnchorPt, deg) ?: return@mapNotNull null
                    val r = projected.radiusPx
                    val cx = projected.center.x
                    val cy = projected.center.y
                    val farX = maxOf(cx, size.width - cx)
                    val farY = maxOf(cy, size.height - cy)
                    projected.takeIf {
                        r >= minFovRadiusPx &&
                                cx + r >= 0f && cx - r <= size.width &&
                                cy + r >= 0f && cy - r <= size.height &&
                                hypot(farX.toDouble(), farY.toDouble()) >= r.toDouble()
                    }
                }
            } else {
                emptyList()
            }
            if (alignPt != null && visibleFovCircles.isEmpty()) {
                val s = iconSize / 2f
                val arm = s * 0.6f
                val stroke = 1.5.dp.toPx()

                // Top-Left corner
                drawLine(
                    reticleColor,
                    Offset(alignPt.x - s, alignPt.y - s),
                    Offset(alignPt.x - s + arm, alignPt.y - s),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
                drawLine(
                    reticleColor,
                    Offset(alignPt.x - s, alignPt.y - s),
                    Offset(alignPt.x - s, alignPt.y - s + arm),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )

                // Top-Right corner
                drawLine(
                    reticleColor,
                    Offset(alignPt.x + s, alignPt.y - s),
                    Offset(alignPt.x + s - arm, alignPt.y - s),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
                drawLine(
                    reticleColor,
                    Offset(alignPt.x + s, alignPt.y - s),
                    Offset(alignPt.x + s, alignPt.y - s + arm),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )

                // Bottom-Left corner
                drawLine(
                    reticleColor,
                    Offset(alignPt.x - s, alignPt.y + s),
                    Offset(alignPt.x - s + arm, alignPt.y + s),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
                drawLine(
                    reticleColor,
                    Offset(alignPt.x - s, alignPt.y + s),
                    Offset(alignPt.x - s, alignPt.y + s - arm),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )

                // Bottom-Right corner
                drawLine(
                    reticleColor,
                    Offset(alignPt.x + s, alignPt.y + s),
                    Offset(alignPt.x + s - arm, alignPt.y + s),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
                drawLine(
                    reticleColor,
                    Offset(alignPt.x + s, alignPt.y + s),
                    Offset(alignPt.x + s, alignPt.y + s - arm),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
            }

            // 9. Target Marker & Bearing Line
            val bracketRa = if (hasActiveTarget) targetRa else playbackCurrentLive?.ra
            val bracketDec = if (hasActiveTarget) targetDec else playbackCurrentLive?.dec
            if (bracketRa != null && bracketDec != null) {
                val tPt = projection.toScreenRaDecOffset(bracketRa, bracketDec, currentFrame)
                if (tPt.isSpecified) {
                    var targetDiscRadiusPx = 0f
                    for (i in placedCatalogItems.indices) {
                        val item = placedCatalogItems[i]
                        val matches = if (hasActiveTarget) {
                            item.isTarget
                        } else {
                            playbackCurrentLive != null &&
                                    isSameOrCoLocatedCatalogObject(item.obj, playbackCurrentLive)
                        }
                        if (matches) {
                            targetDiscRadiusPx = item.discRadiusPx
                            break
                        }
                    }
                    val s = maxOf(iconSize * 0.65f, targetDiscRadiusPx + 4.dp.toPx())
                    val arm = (s * 0.5f).coerceAtMost(iconSize * 0.65f)
                    val stroke = 2.dp.toPx()
                    val markerColor = extColors.targetMarker
                    // Corner brackets
                    drawLine(
                        markerColor,
                        Offset(tPt.x - s, tPt.y - s),
                        Offset(tPt.x - s + arm, tPt.y - s),
                        strokeWidth = stroke
                    )
                    drawLine(
                        markerColor,
                        Offset(tPt.x - s, tPt.y - s),
                        Offset(tPt.x - s, tPt.y - s + arm),
                        strokeWidth = stroke
                    )
                    drawLine(
                        markerColor,
                        Offset(tPt.x + s, tPt.y - s),
                        Offset(tPt.x + s - arm, tPt.y - s),
                        strokeWidth = stroke
                    )
                    drawLine(
                        markerColor,
                        Offset(tPt.x + s, tPt.y - s),
                        Offset(tPt.x + s, tPt.y - s + arm),
                        strokeWidth = stroke
                    )
                    drawLine(
                        markerColor,
                        Offset(tPt.x - s, tPt.y + s),
                        Offset(tPt.x - s + arm, tPt.y + s),
                        strokeWidth = stroke
                    )
                    drawLine(
                        markerColor,
                        Offset(tPt.x - s, tPt.y + s),
                        Offset(tPt.x - s, tPt.y + s - arm),
                        strokeWidth = stroke
                    )
                    drawLine(
                        markerColor,
                        Offset(tPt.x + s, tPt.y + s),
                        Offset(tPt.x + s - arm, tPt.y + s),
                        strokeWidth = stroke
                    )
                    drawLine(
                        markerColor,
                        Offset(tPt.x + s, tPt.y + s),
                        Offset(tPt.x + s, tPt.y + s - arm),
                        strokeWidth = stroke
                    )

                    // Guideline from camera boresight/alignment reticle to target (only during active GoTo/Push-To)
                    if (hasActiveTarget) {
                        val guideStart = alignPt ?: projectCameraBoresight()

                        if (guideStart != null) {
                            drawLine(
                                color = extColors.targetGuideLine,
                                start = guideStart,
                                end = tPt,
                                strokeWidth = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                                pathEffect = targetDashEffect
                            )
                        }
                    }
                }
            }

            // 10. Selected Object Highlight Ring
            val selObj = selectedObject
            val selPoleNorth = selectedPoleIsNorth
            if (selPoleNorth != null) {
                val idx = if (selPoleNorth) 0 else 2
                val px = drawnPoleCoords[idx]
                if (!px.isNaN()) {
                    drawCircle(
                        color = extColors.selectedRing,
                        radius = maxOf(iconSize * 0.75f, 11.dp.toPx()),
                        center = Offset(px, drawnPoleCoords[idx + 1]),
                        style = strokeSelectionCircle
                    )
                }
            } else if (selObj != null) {
                var selItem: PlacedCatalogItem? = null
                for (i in placedCatalogItems.indices) {
                    val item = placedCatalogItems[i]
                    if (item.obj.id == selObj.id &&
                        item.obj.catalogLabel == selObj.catalogLabel &&
                        item.obj.catalogEntry == selObj.catalogEntry
                    ) {
                        selItem = item
                        break
                    }
                }
                val sPt = if (selItem != null) {
                    Offset(selItem.screenX, selItem.screenY)
                } else {
                    projection.toScreenRaDecOffset(selObj.ra, selObj.dec, currentFrame)
                }
                if (sPt.isSpecified) {
                    val ringRadius =
                        maxOf(iconSize * 0.75f, (selItem?.discRadiusPx ?: 0f) + 4.dp.toPx())
                    drawCircle(
                        color = extColors.selectedRing,
                        radius = ringRadius,
                        center = sPt,
                        style = strokeSelectionCircle
                    )
                }
            }

            // 11. User FOV Circles (4-segment quadrant arcs drawn on top with zero collision logic)
            if (visibleFovCircles.isNotEmpty()) {
                val gapPx = 8.dp.toPx()
                for (projected in visibleFovCircles) {
                    val r = projected.radiusPx
                    val cx = projected.center.x
                    val cy = projected.center.y

                    val gapDeg = Math.toDegrees((gapPx / r).toDouble()).toFloat().coerceIn(6f, 22f)
                    val sweepDeg = 90f - gapDeg
                    val halfGap = gapDeg * 0.5f
                    val arcTopLeft = Offset(cx - r, cy - r)
                    val arcSize = Size(r * 2f, r * 2f)
                    for (q in 0 until 4) {
                        drawArc(
                            color = reticleColor,
                            startAngle = q * 90f + halfGap,
                            sweepAngle = sweepDeg,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = strokeFovCircle
                        )
                    }
                }
            }
        }

        val canShowManualSlew = viewModel.mountControlEnabled &&
                viewModel.isEngineRunning &&
                !viewModel.isLowPowerMode &&
                stats.mountState.isAvailableForManualSlew
        val showMountSafetyStop = viewModel.mountControlEnabled &&
                viewModel.isEngineRunning &&
                !viewModel.isLowPowerMode &&
                stats.mountState.isEnabled &&
                !stats.mountState.isConnecting
        var showManualSlewOverlay by remember { mutableStateOf(false) }
        LaunchedEffect(
            viewModel.mountControlEnabled,
            viewModel.isEngineRunning,
            viewModel.isLowPowerMode
        ) {
            if (!viewModel.mountControlEnabled || !viewModel.isEngineRunning || viewModel.isLowPowerMode) {
                showManualSlewOverlay = false
            }
        }
        val showManualOverlay = canShowManualSlew && showManualSlewOverlay

        if (showManualOverlay) {
            val hasBottomTargetStack = hasActiveTarget || playback != null
            val liftHintAboveTarget =
                hasBottomTargetStack && (maxWidth - safeStart - hudEnd) < 460.dp
            val edgeClearance = 56.dp
            val oppositeClearance =
                if (hasBottomTargetStack && !liftHintAboveTarget) 168.dp else 12.dp
            MountManualSlewOverlay(
                viewModel = viewModel,
                hintPadding = PaddingValues(
                    start = safeStart + if (isReversed) edgeClearance else oppositeClearance,
                    end = hudEnd + if (isReversed) oppositeClearance else edgeClearance,
                    bottom = if (liftHintAboveTarget) {
                        hudBottom + if (playback != null) 182.dp else 136.dp
                    } else {
                        hudBottom + 8.dp
                    }
                ),
                onActivePointerChange = onManualSlewPointerChange
            )
        }

        val topControlsY = maxOf(safeTop, 36.dp)

        // Overlay Top: Digital Clock (aligned inside display cutout top inset)
        if (timeString.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(if (isReversed) Alignment.TopEnd else Alignment.TopStart)
                    .padding(
                        start = if (isReversed) 0.dp else safeStart + 2.dp,
                        end = if (isReversed) hudEnd + 2.dp else 0.dp
                    )
                    .height(topControlsY),
                contentAlignment = if (isReversed) Alignment.BottomEnd else Alignment.BottomStart
            ) {
                Text(
                    text = timeString,
                    style = TextStyle(
                        fontSize = SkyMapTuning.CARDINAL_FONT_SIZE_SP.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(bottom = 3.dp)
                        .tapDeadZone("clock", hudDeadZones)
                )
            }
        }

        // Overlay Top: Map Position, Live Stats & Manual Mount Speed Bar
        if (viewModel.showMapPosition || (viewModel.showStats && viewModel.isEngineRunning) || showManualOverlay) {
            Column(
                modifier = Modifier
                    .align(if (isReversed) Alignment.TopEnd else Alignment.TopStart)
                    .padding(
                        start = if (isReversed) 0.dp else safeStart,
                        end = if (isReversed) hudEnd else 0.dp,
                        top = topControlsY
                    )
                    .width(IntrinsicSize.Max)
                    .tapDeadZone("top_info", hudDeadZones),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Map Position Bubble (Untappable, outline border)
                if (viewModel.showMapPosition) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = extColors.mapOverlaySurface,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        border = BorderStroke(1.dp, extColors.hudCardBorder),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        val badgeAz = viewModel.skyMapCenterAz ?: initialAltAz.first
                        val badgeAlt = viewModel.skyMapCenterAlt ?: initialAltAz.second
                        val badgeFov = viewModel.skyMapFov
                        val [centerRa, centerDec] = remember(badgeAz, badgeAlt, horizontalFrame) {
                            horizontalFrame.altAzToRaDec(badgeAz, badgeAlt)
                        }
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Map,
                                contentDescription = null,
                                tint = extColors.telemetryAccent,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                val raStr = String.format("%.2f°", centerRa)
                                val decStr = String.format("%+.2f°", centerDec)
                                Text(
                                    text = stringResource(Res.string.format_ra_dec, raStr, decStr),
                                    style = TextStyle(
                                        fontSize = SkyMapTuning.BADGE_FONT_SIZE_SP.sp,
                                        fontWeight = FontWeight.Normal
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                                Text(
                                    text = stringResource(
                                        Res.string.format_az_alt_fov,
                                        String.format("%.0f", badgeAz),
                                        String.format("%.0f", badgeAlt),
                                        String.format("%.1f", badgeFov)
                                    ),
                                    style = TextStyle(
                                        fontSize = SkyMapTuning.BADGE_FONT_SIZE_SP.sp,
                                        fontWeight = FontWeight.Normal
                                    ),
                                    color = extColors.hudSecondaryStat,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Stats Bubble (Tappable, shown when engine is running and showStats enabled)
                if (viewModel.showStats && viewModel.isEngineRunning) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showFullStats = true },
                        colors = CardDefaults.cardColors(
                            containerColor = extColors.mapOverlaySurface,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        border = BorderStroke(1.dp, extColors.hudStatsBorder),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val currentStats = viewModel.engineStats
                            val isGoodSolve = currentStats.hasValidSolve
                            val statusIcon = when {
                                currentStats.isCalibrating || currentStats.status == "Connecting" -> Icons.Outlined.Loop
                                isGoodSolve -> Icons.Outlined.Check
                                currentStats.isImuEstimate -> currentStats.estimateIcon
                                else -> Icons.Outlined.ErrorOutline
                            }
                            Icon(
                                imageVector = statusIcon,
                                contentDescription = stringResource(Res.string.cd_solve_status),
                                tint = extColors.telemetryAccent,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                val raStr =
                                    currentStats.ra?.let { String.format("%.2f°", it) } ?: "-"
                                val decStr =
                                    currentStats.dec?.let { String.format("%+.2f°", it) } ?: "-"
                                Text(
                                    text = stringResource(Res.string.format_ra_dec, raStr, decStr),
                                    style = TextStyle(
                                        fontSize = SkyMapTuning.BADGE_FONT_SIZE_SP.sp,
                                        fontWeight = FontWeight.Normal
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                                val efinderLabel = currentStats.externalFinderLabel
                                if (efinderLabel != null) {
                                    Text(
                                        text = efinderLabel,
                                        style = TextStyle(fontSize = SkyMapTuning.BADGE_FONT_SIZE_SP.sp),
                                        color = extColors.hudSecondaryStat,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 180.dp)
                                    )
                                } else {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Outlined.StarOutline,
                                                contentDescription = stringResource(Res.string.cd_stars),
                                                tint = extColors.hudSecondaryStat,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Spacer(Modifier.width(2.dp))
                                            Text(
                                                text = "${currentStats.centroidCount}",
                                                style = TextStyle(fontSize = SkyMapTuning.BADGE_FONT_SIZE_SP.sp),
                                                color = extColors.hudSecondaryStat
                                            )
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Outlined.PhotoCamera,
                                                contentDescription = stringResource(Res.string.stat_exposure),
                                                tint = extColors.hudSecondaryStat,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Spacer(Modifier.width(2.dp))
                                            Text(
                                                text = "${round(currentStats.exposureMs).toInt()}",
                                                style = TextStyle(fontSize = SkyMapTuning.BADGE_FONT_SIZE_SP.sp),
                                                color = extColors.hudSecondaryStat
                                            )
                                        }
                                        val pipelineTotalMs =
                                            currentStats.postProcessMs + currentStats.extractMs + currentStats.solveMs
                                        val pipelineStr = if (pipelineTotalMs < 100.0) {
                                            stringResource(
                                                Res.string.format_pipeline_ms,
                                                round(pipelineTotalMs).toInt()
                                            )
                                        } else {
                                            stringResource(
                                                Res.string.format_pipeline_s,
                                                pipelineTotalMs / 1000f
                                            )
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Outlined.HourglassEmpty,
                                                contentDescription = stringResource(Res.string.cd_pipeline_time),
                                                tint = extColors.hudSecondaryStat,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Spacer(Modifier.width(2.dp))
                                            Text(
                                                text = pipelineStr,
                                                style = TextStyle(fontSize = SkyMapTuning.BADGE_FONT_SIZE_SP.sp),
                                                color = extColors.hudSecondaryStat
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (showManualOverlay) {
                    MountManualSlewSpeedBar(viewModel = viewModel)
                }
            }
        }

        // Overlay Top Action buttons ("Center Target", "Center Scope", and Android PiP when running)
        Column(
            modifier = Modifier
                .align(if (isReversed) Alignment.TopStart else Alignment.TopEnd)
                .padding(
                    top = topControlsY,
                    start = if (isReversed) safeStart else 0.dp,
                    end = if (isReversed) 0.dp else hudEnd
                ),
            horizontalAlignment = if (isReversed) Alignment.Start else Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.tapDeadZone("top_actions_row", hudDeadZones),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (viewModel.isEngineRunning && stats.targetRa != null && stats.targetDec != null) {
                    val canCenterTarget = !isStarting && !isStopping
                    OutlinedIconButton(
                        onClick = {
                            viewModel.skyMapCameraLocked = false
                            val [tAz, tAlt] = horizontalFrame.raDecToAltAz(
                                stats.targetRa,
                                stats.targetDec
                            )
                            viewModel.skyMapCenterAz = tAz
                            viewModel.skyMapCenterAlt = tAlt
                        },
                        enabled = canCenterTarget,
                        border = BorderStroke(
                            1.dp,
                            if (canCenterTarget) MaterialTheme.colorScheme.primary else extColors.mapButtonDisabledBorder
                        ),
                        colors = IconButtonDefaults.outlinedIconButtonColors(
                            containerColor = if (canCenterTarget) extColors.mapOverlaySurface else extColors.mapButtonDisabledSurface,
                            disabledContainerColor = extColors.mapButtonDisabledSurface
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.GpsFixed,
                            contentDescription = stringResource(Res.string.btn_center_target),
                            tint = if (canCenterTarget) MaterialTheme.colorScheme.primary else extColors.mapButtonDisabledIcon,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                val hasSolve =
                    viewModel.isEngineRunning && !isStarting && !isStopping && stats.ra != null && stats.dec != null
                val scopeActiveColor =
                    if (isCameraLocked) MaterialTheme.colorScheme.primary else extColors.telemetryAccent
                OutlinedIconButton(
                    onClick = {
                        viewModel.skyMapCameraLocked = true
                        val alignCoord = getAlignmentPointRaDec()
                        if (alignCoord != null) {
                            val [cAz, cAlt] = horizontalFrame.raDecToAltAz(
                                alignCoord.first,
                                alignCoord.second
                            )
                            viewModel.skyMapCenterAz = cAz
                            viewModel.skyMapCenterAlt = cAlt
                        }
                    },
                    enabled = hasSolve,
                    border = BorderStroke(
                        1.dp,
                        if (hasSolve) scopeActiveColor else extColors.mapButtonDisabledBorder
                    ),
                    colors = IconButtonDefaults.outlinedIconButtonColors(
                        containerColor = if (hasSolve && isCameraLocked) extColors.mapButtonActiveSurface
                        else if (hasSolve) extColors.mapOverlaySurface
                        else extColors.mapButtonDisabledSurface,
                        disabledContainerColor = extColors.mapButtonDisabledSurface
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CenterFocusStrong,
                        contentDescription = stringResource(Res.string.btn_center_telescope),
                        tint = if (hasSolve) scopeActiveColor else extColors.mapButtonDisabledIcon,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (onEnterPipMode != null && viewModel.isEngineRunning) {
                val canEnterPip = !isStarting && !isStopping && !isEnteringPip
                OutlinedIconButton(
                    onClick = {
                        isEnteringPip = true
                        onEnterPipMode()
                        coroutineScope.launch {
                            delay(1000.milliseconds)
                            isEnteringPip = false
                        }
                    },
                    enabled = canEnterPip,
                    border = BorderStroke(
                        1.dp,
                        if (canEnterPip) extColors.telemetryAccent else extColors.mapButtonDisabledBorder
                    ),
                    colors = IconButtonDefaults.outlinedIconButtonColors(
                        containerColor = if (canEnterPip) extColors.mapOverlaySurface else extColors.mapButtonDisabledSurface,
                        disabledContainerColor = extColors.mapButtonDisabledSurface
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .size(36.dp)
                        .tapDeadZone("btn_pip", hudDeadZones)
                ) {
                    Icon(
                        imageVector = Icons.Default.PictureInPicture,
                        contentDescription = stringResource(Res.string.btn_pip),
                        tint = if (canEnterPip) extColors.telemetryAccent else extColors.mapButtonDisabledIcon,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            val capabilities = LocalPlatformCapabilities.current
            if (capabilities.supportsBluetoothLe &&
                viewModel.isEngineRunning &&
                viewModel.engineMode != MainViewModel.EngineMode.EFINDER
            ) {
                val bleState = viewModel.btTransport.serverState
                val canToggleBle = !isStarting && !isStopping
                val isBleActive = bleState != BleServerState.IDLE
                val pulseAlpha = if (bleState == BleServerState.ADVERTISING) {
                    val transition = rememberInfiniteTransition(label = "ble_adv_pulse")
                    transition.animateFloat(
                        initialValue = 1f,
                        targetValue = 0.35f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 700),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "ble_adv_alpha"
                    ).value
                } else {
                    1f
                }
                val bleIcon = when (bleState) {
                    BleServerState.IDLE -> Icons.Default.Bluetooth
                    BleServerState.ADVERTISING -> Icons.AutoMirrored.Filled.BluetoothSearching
                    BleServerState.CONNECTED -> Icons.Default.BluetoothConnected
                }
                val activeBleColor =
                    if (isBleActive) MaterialTheme.colorScheme.primary else extColors.telemetryAccent
                OutlinedIconButton(
                    onClick = {
                        when (bleState) {
                            BleServerState.IDLE -> bleConfirmState = BleServerState.IDLE
                            BleServerState.ADVERTISING -> viewModel.btTransport.stopServer()
                            BleServerState.CONNECTED -> bleConfirmState = BleServerState.CONNECTED
                        }
                    },
                    enabled = canToggleBle,
                    border = BorderStroke(
                        1.dp,
                        if (canToggleBle) activeBleColor else extColors.mapButtonDisabledBorder
                    ),
                    colors = IconButtonDefaults.outlinedIconButtonColors(
                        containerColor = when {
                            !canToggleBle -> extColors.mapButtonDisabledSurface
                            isBleActive -> extColors.mapButtonActiveSurface
                            else -> extColors.mapOverlaySurface
                        },
                        disabledContainerColor = extColors.mapButtonDisabledSurface
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .size(36.dp)
                        .tapDeadZone("btn_ble", hudDeadZones)
                ) {
                    Icon(
                        imageVector = bleIcon,
                        contentDescription = stringResource(Res.string.cd_bluetooth_share),
                        tint = if (canToggleBle) activeBleColor else extColors.mapButtonDisabledIcon,
                        modifier = Modifier
                            .size(20.dp)
                            .alpha(pulseAlpha)
                    )
                }
            }
        }

        // Overlay Bottom Zoom +/- Controls (+ Safety Stop when connected & Manual Mount Slew toggle)
        val haptic = LocalHapticFeedback.current
        Column(
            modifier = Modifier
                .align(if (isReversed) Alignment.BottomStart else Alignment.BottomEnd)
                .padding(
                    start = if (isReversed) safeStart else 0.dp,
                    end = if (isReversed) 0.dp else hudEnd,
                    bottom = hudBottom
                )
                .tapDeadZone("zoom_controls", hudDeadZones),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (showMountSafetyStop) {
                OutlinedIconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Reject)
                        viewModel.stopManualMountSlew()
                        viewModel.abortMountSlew()
                    },
                    border = BorderStroke(1.5.dp, extColors.ctaStop),
                    colors = IconButtonDefaults.outlinedIconButtonColors(
                        containerColor = extColors.ctaStop.copy(alpha = 0.14f)
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Dangerous,
                        contentDescription = stringResource(Res.string.cd_slew_stop),
                        tint = extColors.ctaStop,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            if (canShowManualSlew) {
                OutlinedIconButton(
                    onClick = { showManualSlewOverlay = !showManualSlewOverlay },
                    border = BorderStroke(
                        1.dp,
                        if (showManualOverlay) MaterialTheme.colorScheme.primary else extColors.mapButtonBorder
                    ),
                    colors = IconButtonDefaults.outlinedIconButtonColors(
                        containerColor = extColors.mapOverlaySurface
                    ),
                    shape = CircleShape,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        Icons.Outlined.ControlCamera,
                        contentDescription = stringResource(Res.string.cd_mount_manual_slew),
                        tint = if (showManualOverlay) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            OutlinedIconButton(
                onClick = {
                    viewModel.skyMapFov = (viewModel.skyMapFov / 1.4).coerceIn(0.5, 180.0)
                },
                border = BorderStroke(1.dp, extColors.mapButtonBorder),
                colors = IconButtonDefaults.outlinedIconButtonColors(
                    containerColor = extColors.mapOverlaySurface
                ),
                shape = CircleShape,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = stringResource(Res.string.cd_zoom_in),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            OutlinedIconButton(
                onClick = {
                    viewModel.skyMapFov = (viewModel.skyMapFov * 1.4).coerceIn(0.5, 180.0)
                },
                border = BorderStroke(1.dp, extColors.mapButtonBorder),
                colors = IconButtonDefaults.outlinedIconButtonColors(
                    containerColor = extColors.mapOverlaySurface
                ),
                shape = CircleShape,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    Icons.Default.Remove,
                    contentDescription = stringResource(Res.string.cd_zoom_out),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        // Overlay Bottom: Observing List Playback Controls, Target Bubble, Mini Guidance & Sky Time Machine
        if (hasActiveTarget || playback != null || !viewModel.isEngineRunning) {
            Column(
                modifier = Modifier
                    .align(if (isReversed) Alignment.BottomEnd else Alignment.BottomStart)
                    .padding(
                        start = if (isReversed) safeStart + 52.dp else safeStart,
                        end = if (isReversed) hudEnd else hudEnd + 52.dp,
                        bottom = hudBottom
                    ),
                horizontalAlignment = if (isReversed) Alignment.End else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (hasActiveTarget || playback != null) {
                    val guidanceWidth = 88.dp * 16f / 9f
                    val targetDisplayName = if (hasActiveTarget) {
                        viewModel.pushOnlyTargetLabel
                            ?: targetObject?.skyMapLabel
                            ?: stringResource(
                                Res.string.format_ra_dec,
                                String.format("%.2f", targetRa),
                                String.format("%.2f", targetDec)
                            )
                    } else {
                        playbackCurrentLive?.skyMapLabel.orEmpty()
                    }
                    val isPreviewBelowHorizon = !hasActiveTarget &&
                            playbackCurrentLive != null &&
                            hasValidLocation &&
                            !horizontalFrame.isAboveHorizon(
                                playbackCurrentLive.ra,
                                playbackCurrentLive.dec
                            )
                    val targetBubbleTextColor = when {
                        hasActiveTarget -> extColors.targetMarker
                        isPreviewBelowHorizon -> extColors.skyBelowHorizon
                        else -> MaterialTheme.colorScheme.onSurface
                    }

                    Column(
                        modifier = Modifier
                            .width(guidanceWidth)
                            .tapDeadZone("target_stack", hudDeadZones),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (playback != null) {
                            val isPlaybackObjEligible: (CatalogObject) -> Boolean = { obj ->
                                !hasValidLocation || horizontalFrame.isAboveHorizon(obj.ra, obj.dec)
                            }
                            val canStepPrev = findNextPlayableIndex(
                                items = playback.items,
                                fromExclusive = playback.currentIndex,
                                step = -1
                            ) { isPlaybackObjEligible(resolvePlaybackObject(it)) } != null
                            val canStepNext = findNextPlayableIndex(
                                items = playback.items,
                                fromExclusive = playback.currentIndex,
                                step = 1
                            ) { isPlaybackObjEligible(resolvePlaybackObject(it)) } != null

                            @Composable
                            fun stepButton(
                                delta: Int,
                                enabled: Boolean,
                                icon: ImageVector,
                                contentDescription: String
                            ) {
                                OutlinedIconButton(
                                    onClick = {
                                        viewModel.stepObservingListPlayback(
                                            delta = delta,
                                            isEligible = isPlaybackObjEligible,
                                            resolveObject = ::resolvePlaybackObject
                                        )
                                    },
                                    enabled = enabled,
                                    border = BorderStroke(
                                        1.dp,
                                        if (enabled) extColors.mapButtonBorder else extColors.mapButtonDisabledBorder
                                    ),
                                    colors = IconButtonDefaults.outlinedIconButtonColors(
                                        containerColor = extColors.mapOverlaySurface,
                                        disabledContainerColor = extColors.mapButtonDisabledSurface
                                    ),
                                    shape = CircleShape,
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = contentDescription,
                                        tint = if (enabled) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            extColors.mapButtonDisabledIcon
                                        }
                                    )
                                }
                            }

                            val stopButton: @Composable () -> Unit = {
                                OutlinedIconButton(
                                    onClick = { viewModel.stopObservingListPlayback() },
                                    border = BorderStroke(1.dp, extColors.mapButtonBorder),
                                    colors = IconButtonDefaults.outlinedIconButtonColors(
                                        containerColor = extColors.mapOverlaySurface
                                    ),
                                    shape = CircleShape,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Stop,
                                        contentDescription = stringResource(Res.string.cd_stop_observing_list),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            val prevCd = stringResource(Res.string.cd_prev_list_object)
                            val nextCd = stringResource(Res.string.cd_next_list_object)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isReversed) {
                                    stopButton()
                                    Spacer(modifier = Modifier.weight(1f))
                                    stepButton(-1, canStepPrev, Icons.Default.SkipPrevious, prevCd)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    stepButton(1, canStepNext, Icons.Default.SkipNext, nextCd)
                                } else {
                                    stepButton(-1, canStepPrev, Icons.Default.SkipPrevious, prevCd)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    stepButton(1, canStepNext, Icons.Default.SkipNext, nextCd)
                                    Spacer(modifier = Modifier.weight(1f))
                                    stopButton()
                                }
                            }
                        }

                        // Target Object Bubble (Tappable)
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val coords = when {
                                        hasActiveTarget -> targetRa to targetDec
                                        playbackCurrentLive != null ->
                                            playbackCurrentLive.ra to playbackCurrentLive.dec

                                        else -> null
                                    }
                                    if (coords != null) {
                                        val pushLabel =
                                            if (hasActiveTarget) viewModel.pushOnlyTargetLabel else null
                                        val obj =
                                            (if (hasActiveTarget) targetObject else playbackCurrentLive)
                                                ?.takeUnless { pushLabel != null || it.catalogLabel == UserDatabase.CUSTOM_CATALOG_LABEL }
                                        targetPopup = Triple(coords, obj, pushLabel)
                                    }
                                },
                            colors = CardDefaults.cardColors(
                                containerColor = extColors.mapOverlaySurface,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            ),
                            border = BorderStroke(
                                1.dp,
                                if (hasActiveTarget) extColors.targetMarker else extColors.hudCardBorder
                            ),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (playback != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = targetDisplayName,
                                            style = TextStyle(
                                                fontSize = SkyMapTuning.BADGE_FONT_SIZE_SP.sp,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = targetBubbleTextColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = stringResource(
                                                Res.string.format_list_progress,
                                                playback.currentIndex + 1,
                                                playback.items.size
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = extColors.secondaryText,
                                            softWrap = false
                                        )
                                    }
                                } else {
                                    Text(
                                        text = targetDisplayName,
                                        style = TextStyle(
                                            fontSize = SkyMapTuning.BADGE_FONT_SIZE_SP.sp,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = targetBubbleTextColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        // Mini Guidance Bubble (Untappable, outline border; only during active GoTo/Push-To)
                        if (hasActiveTarget) {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(16f / 9f),
                                colors = CardDefaults.cardColors(
                                    containerColor = extColors.mapOverlaySurface,
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                ),
                                border = BorderStroke(1.dp, extColors.hudCardBorder),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(4.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    GuidanceDisplay(
                                        stats = stats,
                                        isAltAz = viewModel.effectiveGuidanceIsAltAz,
                                        isLowPowerMode = false,
                                        isImuEnabled = viewModel.isImuEnabledForGuidance,
                                        isCompactLayout = false
                                    )
                                }
                            }
                        }
                    }
                }

                // Sky Explore & Time Machine (shown only when engine is stopped)
                if (!viewModel.isEngineRunning) {
                    if (isMotionAvailable) {
                        val exploreActive = viewModel.isExploreActive
                        OutlinedIconButton(
                            onClick = {
                                if (exploreActive) {
                                    viewModel.disableExplore()
                                } else if (needsLocationPermissionForExplore()) {
                                    onRefreshLocation()
                                } else if (!hasValidLocation) {
                                    if (viewModel.settingsManager.locationMode == "Auto") onRefreshLocation()
                                    else viewModel.showLocationDialog = true
                                } else {
                                    viewModel.enableExplore(::resolvePlaybackObject)
                                }
                            },
                            border = BorderStroke(
                                1.dp,
                                if (exploreActive) MaterialTheme.colorScheme.primary else extColors.mapButtonBorder
                            ),
                            colors = IconButtonDefaults.outlinedIconButtonColors(
                                containerColor = if (exploreActive) extColors.mapButtonActiveSurface else extColors.mapOverlaySurface
                            ),
                            shape = CircleShape,
                            modifier = Modifier
                                .size(40.dp)
                                .tapDeadZone("btn_explore", hudDeadZones)
                        ) {
                            Icon(
                                imageVector = if (exploreActive) Icons.Outlined.ExploreOff else Icons.Outlined.Explore,
                                contentDescription = stringResource(
                                    if (exploreActive) Res.string.cd_sky_map_explore_off else Res.string.cd_sky_map_explore
                                ),
                                tint = if (exploreActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    SkyTimeControlOverlay(
                        modifier = Modifier.tapDeadZone("time_control", hudDeadZones),
                        isExpanded = showTimeBar,
                        isSimulatedActive = viewModel.isSimulatedTimeActive,
                        effectiveTimeMs = effectiveTimeMs,
                        selectedStep = selectedTimeStep,
                        isReversed = isReversed,
                        is24Hour = is24Hour,
                        onToggleExpanded = {
                            if (!hasValidLocation) {
                                viewModel.showLocationDialog = true
                            } else {
                                showTimeBar = !showTimeBar
                            }
                        },
                        onSelectStep = {
                            selectedTimeStep = it
                        },
                        onStep = { direction ->
                            val base = viewModel.effectiveSkyTimeMs()
                            viewModel.setSimulatedTime(
                                stepSkyTimeMillis(
                                    baseEpochMs = base,
                                    step = selectedTimeStep,
                                    direction = direction
                                )
                            )
                        },
                        onOpenPicker = { showTimePicker = true },
                        onResetNow = { viewModel.resetSimulatedTime() }
                    )
                }
            }
        }

        if (showTimePicker && !viewModel.isEngineRunning) {
            val pickerInitialEpochMs = remember(showTimePicker) { viewModel.effectiveSkyTimeMs() }
            SkyDateTimePickerDialog(
                initialEpochMs = pickerInitialEpochMs,
                is24Hour = is24Hour,
                onDismiss = {
                    showTimePicker = false
                },
                onApply = { epochMs ->
                    viewModel.setSimulatedTime(epochMs)
                    showTimePicker = false
                }
            )
        }

        // Selected Object / Celestial Pole Info Popup
        val activePoleNorth = selectedPoleIsNorth?.takeIf { hasValidLocation }
        val obj = if (activePoleNorth == null) {
            selectedObject?.let { sel ->
                if (sel.isMoonObject()) solPlanets.firstOrNull { it.isMoonObject() } ?: sel else sel
            }
        } else null
        if (activePoleNorth != null || obj != null) {
            val coords = if (activePoleNorth != null) {
                AstrometryUtils.celestialPoleRaDecJ2000(effectiveTimeMs, activePoleNorth)
            } else obj!!.ra to obj.dec
            ObjectInfoPopup(
                coords = coords,
                catalogObject = obj?.takeUnless { it.catalogLabel == UserDatabase.CUSTOM_CATALOG_LABEL },
                viewModel = viewModel,
                timeMs = effectiveTimeMs,
                onDismiss = {
                    selectedPoleIsNorth = null
                    selectedObject = null
                },
                altAz = if (activePoleNorth != null) {
                    AltAz(if (activePoleNorth) lat else -lat, if (activePoleNorth) 0.0 else 180.0)
                } else {
                    calculateOptionalAltAz(
                        hasValidLocation,
                        coords.first,
                        coords.second,
                        horizontalFrame
                    )
                },
                pushOnlyTitle = activePoleNorth?.let { if (it) ncpFullTitle else scpFullTitle },
            )
        }

        // Target Object Info Popup (opened by tapping Target Object Bubble; pinned to the tapped object)
        val activeTargetPopup = targetPopup
        if (activeTargetPopup != null) {
            val [popupCoords, popupCatalogObj, pushOnlyLabel] = activeTargetPopup
            ObjectInfoPopup(
                coords = popupCoords,
                catalogObject = popupCatalogObj,
                viewModel = viewModel,
                timeMs = effectiveTimeMs,
                onDismiss = { targetPopup = null },
                altAz = calculateOptionalAltAz(
                    hasValidLocation,
                    popupCoords.first,
                    popupCoords.second,
                    horizontalFrame
                ),
                pushOnlyTitle = pushOnlyLabel,
            )
        }

        // Engine Stats Full Popup
        if (showFullStats && viewModel.isEngineRunning) {
            InfoPopup(
                title = stringResource(Res.string.title_engine_info),
                onDismiss = { showFullStats = false }
            ) {
                StatsDisplay(
                    stats = viewModel.engineStats,
                    detectedIpAddress = detectedIpAddress,
                    bleServerState = viewModel.btTransport.serverState,
                    onInfoClick = {
                        showFullStats = false
                        showTelescopeControlInfo = true
                    }
                )
            }
        }

        // BLE Server Share / Disconnect Confirmation Dialog
        val confirmBle = bleConfirmState
        if (confirmBle != null && viewModel.isEngineRunning && confirmBle == viewModel.btTransport.serverState) {
            val isDisconnect = confirmBle == BleServerState.CONNECTED
            OliveAlertDialog(
                title = stringResource(if (isDisconnect) Res.string.title_ble_disconnect else Res.string.title_ble_share),
                text = stringResource(if (isDisconnect) Res.string.msg_ble_disconnect_confirm else Res.string.msg_ble_share_confirm),
                confirmButtonText = stringResource(if (isDisconnect) Res.string.btn_disconnect else Res.string.btn_ble_share),
                onConfirm = {
                    bleConfirmState = null
                    if (isDisconnect) {
                        viewModel.btTransport.stopServer()
                    } else {
                        viewModel.btTransport.startServer()
                    }
                },
                dismissButtonText = stringResource(Res.string.btn_cancel),
                onDismiss = { bleConfirmState = null }
            )
        }

        val bleServerAlert = viewModel.btTransport.serverAlert
        if (bleServerAlert != null) {
            OliveAlertDialog(
                title = stringResource(Res.string.title_ble_share),
                text = btNoticeMessage(bleServerAlert),
                confirmButtonText = stringResource(Res.string.btn_dismiss),
                onConfirm = { viewModel.btTransport.dismissServerAlert() },
                dismissButtonText = null,
                onDismiss = { viewModel.btTransport.dismissServerAlert() }
            )
        }

        // Telescope Control Info Popup
        if (showTelescopeControlInfo) {
            val capabilities = LocalPlatformCapabilities.current
            InfoPopup(
                title = stringResource(id = Res.string.heading_telescope_control),
                onDismiss = { showTelescopeControlInfo = false }
            ) {
                val infoRes = if (capabilities.isApple) {
                    Res.string.info_telescope_control_ios
                } else {
                    Res.string.info_telescope_control
                }
                Text(AnnotatedString.fromHtml(stringResource(id = infoRes)))
            }
        }
    }
}

private class PlacedMoonItem(
    val parentPlanet: CatalogObject,
    val screenX: Float,
    val screenY: Float,
    val dotRadiusPx: Float,
    val isAbove: Boolean,
    val textLayout: TextLayoutResult?,
    val labelRect: Rect?
)

private fun isSameOrCoLocatedCatalogObject(a: CatalogObject, b: CatalogObject): Boolean {
    if (a.catalogLabel == b.catalogLabel && a.catalogEntry == b.catalogEntry) return true
    if (CatalogDatabase.isDynamicObject(a) || CatalogDatabase.isDynamicObject(b)) return false
    return a.ra == b.ra && a.dec == b.dec && a.objectType == b.objectType
}

private fun resolveSkyHorizontalFrame(
    hasValidLocation: Boolean,
    lat: Double,
    lon: Double,
    epochMs: Long
): SkyHorizontalFrame = if (hasValidLocation) {
    AstrometryUtils.horizontalFrame(lat, lon, epochMs)
} else {
    SkyHorizontalFrame.unprecessed(0.0, 0.0)
}

private fun calculateOptionalAltAz(
    hasValidLocation: Boolean,
    raDeg: Double,
    decDeg: Double,
    frame: SkyHorizontalFrame,
): AltAz? = if (hasValidLocation) {
    frame.calculateAltAz(raDeg, decDeg)
} else {
    null
}

@Composable
private fun Modifier.tapDeadZone(
    key: String,
    zones: MutableMap<String, Rect>
): Modifier {
    DisposableEffect(key, zones) {
        onDispose { zones.remove(key) }
    }
    return onGloballyPositioned { coords ->
        if (coords.isAttached) {
            zones[key] = coords.boundsInRoot()
        }
    }
}

