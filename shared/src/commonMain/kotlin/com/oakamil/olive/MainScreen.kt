// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.ControlCamera
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeJoin.Companion.Round
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

/**
 * Root application screen hosting [SkyMapView], an adaptive bottom/side action bar, the
 * low-power OLED-saving guidance/clock overlay, and modal dialogs (Catalog, Observing Lists,
 * Camera/Align Tuner, Settings, Start Engine, and HiPS downloads).
 *
 * Invariants:
 * - Low-power idle timeout tracks pointer activity in a 1-element [LongArray] (avoiding
 *   recomposition per touch), updated via `PointerEventPass.Initial` and [LocalOnUserInteraction]
 *   across modal dialog windows. Entering low-power mode dismisses open dialogs and caps refresh
 *   rate to 30 Hz.
 * - `ActionButtons` blocks sibling pointer hit-testing to the sky map behind it without consuming
 *   child pointer events, so button taps and landscape rail scrolling tolerate finger movement.
 */
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    settingsManager: SettingsManager,
    isCameraConnected: Boolean,
    activeCameraSelection: String,
    isStopping: Boolean,
    isStarting: Boolean,
    detectedIpAddress: String,
    onCameraSelectionChanged: (String) -> Unit,
    onEnterPipMode: () -> Unit,
    onToggleEngine: () -> Unit,
    onRefreshLocation: () -> Unit = {}
) {
    val windowController = LocalPlatformWindowController.current
    val capabilities = LocalPlatformCapabilities.current

    var showStartEngineDialog by remember { mutableStateOf(false) }
    var showSkyMapSettings by remember { mutableStateOf(false) }
    var showCameraAlign by remember { mutableStateOf(false) }
    var showMountControl by remember { mutableStateOf(false) }
    var showMountDisclaimer by remember { mutableStateOf(false) }
    var acknowledgedMountNoticeSeq by remember { mutableStateOf(0) }
    val currentMountNotice = viewModel.engineStats.mountNotice
    val currentMountNoticeSeq = viewModel.engineStats.mountNoticeSeq

    LaunchedEffect(showMountControl, currentMountNotice, currentMountNoticeSeq) {
        if (currentMountNoticeSeq == 0) {
            acknowledgedMountNoticeSeq = 0
        } else if (showMountControl && currentMountNotice != null) {
            acknowledgedMountNoticeSeq = currentMountNoticeSeq
        }
    }

    LaunchedEffect(viewModel.isEngineRunning, isStopping, viewModel.mountControlEnabled) {
        if (!viewModel.isEngineRunning || isStopping) {
            showCameraAlign = false
            showMountControl = false
        } else if (!viewModel.mountControlEnabled) {
            showMountControl = false
        }
    }

    val isLowPowerMode = viewModel.isLowPowerMode
    val lowPowerTimeoutSeconds = viewModel.lowPowerTimeoutSeconds
    val lastInteractionTimeMs = remember {
        LongArray(1) { Clock.System.now().toEpochMilliseconds() }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var isAppInForeground by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isAppInForeground = true
                lastInteractionTimeMs[0] = Clock.System.now().toEpochMilliseconds()
                viewModel.isLowPowerMode = false
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                isAppInForeground = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(
        isAppInForeground,
        viewModel.isEngineRunning,
        lowPowerTimeoutSeconds,
        viewModel.isCameraStuck,
        viewModel.isLowPowerMode
    ) {
        if (!viewModel.isEngineRunning) {
            viewModel.isLowPowerMode = false
        } else if (isAppInForeground && !viewModel.isCameraStuck && !viewModel.isLowPowerMode && lowPowerTimeoutSeconds > 0) {
            val timeoutMs = lowPowerTimeoutSeconds * 1000L
            val startNow = Clock.System.now().toEpochMilliseconds()
            if (lastInteractionTimeMs[0] < startNow) {
                lastInteractionTimeMs[0] = startNow
            }
            while (isActive) {
                val now = Clock.System.now().toEpochMilliseconds()
                val remaining = timeoutMs - (now - lastInteractionTimeMs[0])
                if (remaining <= 0L) {
                    viewModel.showCatalog = false
                    viewModel.showObservingLists = false
                    showSkyMapSettings = false
                    showCameraAlign = false
                    showMountControl = false
                    showMountDisclaimer = false
                    showStartEngineDialog = false
                    viewModel.isLowPowerMode = true
                    break
                }
                delay(remaining.milliseconds)
            }
        }
    }

    val controlsAlpha by animateFloatAsState(
        targetValue = if (isLowPowerMode) 0f else 1f,
        animationSpec = tween(durationMillis = 500),
        label = "alpha"
    )

    DisposableEffect(isLowPowerMode) {
        windowController.setPreferredRefreshRate(if (isLowPowerMode) 30f else 0f)
        onDispose { }
    }

    DisposableEffect(Unit) {
        viewModel.isLowPowerMode = false
        onDispose {
            viewModel.isLowPowerMode = false
            windowController.setPreferredRefreshRate(0f)
            if (!viewModel.isEngineRunning) {
                windowController.restoreScreenBrightness()
            }
        }
    }

    @Composable
    fun GuidanceContent() {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .padding(8.dp)
        ) {
            GuidanceDisplay(
                viewModel.engineStats,
                viewModel.effectiveGuidanceIsAltAz,
                isLowPowerMode = true,
                isImuEnabled = viewModel.isImuEnabledForGuidance,
                isCompactLayout = false
            )
        }
    }

    @Composable
    fun ActionButtons(isVertical: Boolean = false, modifier: Modifier = Modifier) {
        val extColors = LocalOliveExtendedColors.current

        @Composable
        fun Buttons(itemModifier: Modifier = Modifier) {
            // 1. Catalog
            IconBarItem(
                modifier = itemModifier,
                icon = Icons.Default.AutoAwesome,
                label = stringResource(Res.string.btn_catalog),
                onClick = { viewModel.showCatalog = true }
            )

            // 2. Lists
            IconBarItem(
                modifier = itemModifier,
                icon = Icons.Outlined.Checklist,
                label = stringResource(Res.string.btn_lists),
                onClick = { viewModel.showObservingLists = true }
            )

            // 3. Camera / Align
            IconBarItem(
                modifier = itemModifier,
                icon = Icons.Outlined.PhotoCamera,
                label = stringResource(id = Res.string.btn_camera_align),
                enabled = viewModel.isEngineRunning &&
                        viewModel.engineMode != MainViewModel.EngineMode.EFINDER &&
                        !isStarting && !isStopping,
                onClick = { showCameraAlign = true }
            )

            // 4. Mount Control (shown only when opted-in via Settings)
            if (viewModel.mountControlEnabled) {
                val mountState = viewModel.effectiveMountState
                val mountEnabled = canOpenMountControl(
                    mountControlEnabled = viewModel.mountControlEnabled,
                    isEngineRunning = viewModel.isEngineRunning,
                    isStarting = isStarting,
                    isStopping = isStopping
                )
                val hasUnseenMountNotice = currentMountNotice != null &&
                        currentMountNoticeSeq != acknowledgedMountNoticeSeq &&
                        !mountState.isSlewActive &&
                        !mountState.isConnecting
                val mountAccentColor = when {
                    mountState.isWarning || hasUnseenMountNotice -> extColors.ctaStop
                    mountState.isEnabled -> MaterialTheme.colorScheme.primary
                    else -> null
                }
                IconBarItem(
                    modifier = itemModifier,
                    icon = Icons.Outlined.ControlCamera,
                    label = stringResource(id = Res.string.btn_mount),
                    enabled = mountEnabled,
                    iconTint = mountAccentColor ?: MaterialTheme.colorScheme.onSurface,
                    labelColor = mountAccentColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    onClick = { showMountControl = true }
                )
            }

            // 5. Settings
            IconBarItem(
                modifier = itemModifier,
                icon = Icons.Outlined.Settings,
                label = stringResource(Res.string.title_settings),
                onClick = { showSkyMapSettings = true }
            )

            // 6. Start / Stop Engine
            val isEngineActive = viewModel.isEngineRunning
            val ctaColor =
                if (isEngineActive) extColors.ctaStop else MaterialTheme.colorScheme.primary
            IconBarItem(
                modifier = itemModifier,
                icon = if (isEngineActive) Icons.Outlined.Cancel else Icons.Outlined.PlayCircle,
                label = when {
                    isStopping -> stringResource(id = Res.string.btn_stopping)
                    isStarting -> stringResource(id = Res.string.btn_starting)
                    isEngineActive -> stringResource(id = Res.string.btn_stop_engine)
                    else -> stringResource(id = Res.string.btn_start_engine)
                },
                enabled = !isStopping && !isStarting,
                isLoading = isStarting || isStopping,
                iconTint = ctaColor,
                labelColor = ctaColor,
                onClick = {
                    if (isEngineActive) {
                        onToggleEngine()
                    } else {
                        showStartEngineDialog = true
                    }
                }
            )
        }

        // Intentional empty pointerInput: blocks sibling SkyMapView behind the bar via hit-testing
        // (sharePointerInputWithSiblings = false) without consuming PointerEvents in Main/Final
        // passes, so child clickable/scroll gestures are not canceled by micro-movement between
        // DOWN and UP on high-rate touchscreens.
        val blockBackgroundPointers = Modifier.pointerInput(Unit) {}

        if (isVertical) {
            Row(
                modifier = modifier
                    .fillMaxHeight()
                    .background(extColors.mapOverlaySurface)
                    .then(blockBackgroundPointers)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End))
            ) {
                VerticalDivider(color = extColors.actionBarBorder)
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(76.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.SpaceEvenly,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Buttons()
                }
            }
        } else {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .background(extColors.mapOverlaySurface)
                    .then(blockBackgroundPointers)
            ) {
                HorizontalDivider(color = extColors.actionBarBorder)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 0.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.Top
                ) {
                    Buttons(itemModifier = Modifier.weight(1f))
                }
            }
        }
    }

    val density = LocalDensity.current
    var actionBarWidthDp by remember { mutableStateOf(0.dp) }
    var actionBarHeightDp by remember { mutableStateOf(0.dp) }

    val onUserInteraction = remember {
        { lastInteractionTimeMs[0] = Clock.System.now().toEpochMilliseconds() }
    }
    val activeJoystickPointerId = remember { arrayOfNulls<PointerId>(1) }

    CompositionLocalProvider(
        LocalOnUserInteraction provides onUserInteraction
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            lastInteractionTimeMs[0] = Clock.System.now().toEpochMilliseconds()
                            if (viewModel.isLowPowerMode) {
                                viewModel.isLowPowerMode = false
                                ev.changes.forEach { it.consume() }
                            } else {
                                val joystickId = activeJoystickPointerId[0]
                                if (joystickId != null) {
                                    ev.changes.forEach { change ->
                                        if (change.id != joystickId) {
                                            change.consume()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
        ) {
            val isWideLayout = maxWidth > maxHeight && maxWidth >= 480.dp

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = controlsAlpha }
            ) {
                SkyMapView(
                    viewModel = viewModel,
                    stats = viewModel.engineStats,
                    modifier = Modifier.fillMaxSize(),
                    isStarting = isStarting,
                    isStopping = isStopping,
                    detectedIpAddress = detectedIpAddress,
                    bottomOverlayInset = if (isWideLayout) 0.dp else actionBarHeightDp,
                    endOverlayInset = if (isWideLayout) actionBarWidthDp else 0.dp,
                    onEnterPipMode = if (capabilities.supportsPip) onEnterPipMode else null,
                    onManualSlewPointerChange = { activeJoystickPointerId[0] = it },
                    onRefreshLocation = onRefreshLocation
                )
                ActionButtons(
                    isVertical = isWideLayout,
                    modifier = Modifier
                        .align(if (isWideLayout) Alignment.CenterEnd else Alignment.BottomCenter)
                        .then(if (isWideLayout) Modifier.fillMaxHeight() else Modifier.fillMaxWidth())
                        .onSizeChanged { size ->
                            with(density) {
                                if (isWideLayout) {
                                    actionBarWidthDp = size.width.toDp()
                                } else {
                                    actionBarHeightDp = size.height.toDp()
                                }
                            }
                        }
                )
            }

            if (isLowPowerMode || controlsAlpha < 1f) {
                val lowPowerAlpha = (1f - controlsAlpha).coerceIn(0f, 1f)
                val extColors = LocalOliveExtendedColors.current
                val hintColor = extColors.secondaryText.copy(
                    alpha = extColors.secondaryText.alpha * 0.7f
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = lowPowerAlpha }
                        .background(PureBlack)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (isWideLayout) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.Center
                            ) {
                                GuidanceContent()
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.Center
                            ) {
                                DigitalClock()
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            GuidanceContent()
                        }
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            DigitalClock()
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BatterySaver,
                            contentDescription = null,
                            tint = hintColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(Res.string.label_low_power_wake_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = hintColor,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            if (showCameraAlign && viewModel.isEngineRunning &&
                viewModel.engineMode != MainViewModel.EngineMode.EFINDER && !isStopping
            ) {
                TunerDialog(
                    viewModel = viewModel,
                    settingsManager = settingsManager,
                    activeCameraSelection = activeCameraSelection,
                    isLandscape = isWideLayout,
                    onBack = {
                        showCameraAlign = false
                    }
                )
            }
            if (showMountControl &&
                canOpenMountControl(
                    mountControlEnabled = viewModel.mountControlEnabled,
                    isEngineRunning = viewModel.isEngineRunning,
                    isStarting = isStarting,
                    isStopping = isStopping
                )
            ) {
                MountControlDialog(
                    viewModel = viewModel,
                    onDismiss = {
                        showMountControl = false
                    }
                )
            }
        }

        if (viewModel.showCatalog) {
            SkyCatalogDialog(
                viewModel = viewModel,
                onDismiss = { viewModel.showCatalog = false },
                onGoTo = { ra, dec, epoch, targetKey ->
                    viewModel.setGoToTarget(ra, dec, epoch, targetKey)
                    viewModel.showCatalog = false
                },
                onCenter = { ra, dec ->
                    viewModel.skyMapCenterTarget = Pair(ra, dec)
                    viewModel.showCatalog = false
                }
            )
        }

        if (viewModel.showObservingLists) {
            ObservingListsDialog(
                viewModel = viewModel,
                onDismiss = { viewModel.showObservingLists = false },
                onGoTo = { ra, dec, epoch, targetKey ->
                    viewModel.setGoToTarget(ra, dec, epoch, targetKey)
                    viewModel.showObservingLists = false
                },
                onCenter = { ra, dec ->
                    viewModel.skyMapCenterTarget = Pair(ra, dec)
                    viewModel.showObservingLists = false
                }
            )
        }

        if (showSkyMapSettings && !showMountDisclaimer) {
            SkyMapSettingsDialog(
                viewModel = viewModel,
                onDismiss = {
                    showSkyMapSettings = false
                },
                onRequestEnableMountControl = {
                    showMountDisclaimer = true
                }
            )
        }

        if (showMountDisclaimer) {
            MountDisclaimerDialog(
                viewModel = viewModel,
                onAccept = {
                    viewModel.mountControlEnabled = true
                    showMountDisclaimer = false
                },
                onDismiss = {
                    showMountDisclaimer = false
                }
            )
        }

        HiPSDownloadDialogs(viewModel = viewModel)

        if (showStartEngineDialog) {
            StartEngineDialog(
                viewModel = viewModel,
                settingsManager = settingsManager,
                isCameraConnected = isCameraConnected,
                activeCameraSelection = activeCameraSelection,
                isStopping = isStopping,
                isStarting = isStarting,
                onCameraSelectionChanged = onCameraSelectionChanged,
                onToggleEngine = onToggleEngine,
                onDismiss = {
                    showStartEngineDialog = false
                },
                onRefreshLocation = onRefreshLocation
            )
        }

        val syncFailure = viewModel.activeSyncFailure
        if (syncFailure != null && viewModel.isEngineRunning) {
            val failureMsgRes = when (syncFailure) {
                SyncFailureReason.OUT_OF_BOUNDS -> Res.string.msg_align_failed_out_of_bounds
                SyncFailureReason.SOLVE_FAILED -> Res.string.msg_align_failed_no_solve
            }
            OliveAlertDialog(
                title = stringResource(Res.string.title_alignment_failed),
                text = stringResource(failureMsgRes),
                confirmButtonText = stringResource(Res.string.btn_done),
                onConfirm = { viewModel.activeSyncFailure = null },
                dismissButtonText = null,
                onDismiss = { viewModel.activeSyncFailure = null }
            )
        }

        val goToStopped = viewModel.activeGoToStoppedAlert
        if (goToStopped != null && viewModel.isEngineRunning) {
            val targetLabel = goToStopped.targetName ?: stringResource(
                Res.string.format_ra_dec,
                AstrometryUtils.formatRa(goToStopped.targetRa),
                AstrometryUtils.formatDec(goToStopped.targetDec)
            )
            val dismissAlert = {
                acknowledgedMountNoticeSeq =
                    maxOf(acknowledgedMountNoticeSeq, goToStopped.noticeSeq)
                viewModel.activeGoToStoppedAlert = null
            }
            val canRetryGoTo = viewModel.canTriggerGoToNow
            OliveAlertDialog(
                title = stringResource(Res.string.title_goto_stopped),
                text = "$targetLabel\n\n${mountNoticeLabel(goToStopped.reason)}",
                confirmButtonText = stringResource(
                    if (canRetryGoTo) Res.string.btn_goto else Res.string.btn_dismiss
                ),
                onConfirm = {
                    dismissAlert()
                    if (canRetryGoTo) {
                        viewModel.setGoToTarget(
                            goToStopped.targetRa,
                            goToStopped.targetDec,
                            isLunar = goToStopped.isLunar
                        )
                    }
                },
                dismissButtonText = if (canRetryGoTo) stringResource(Res.string.btn_dismiss) else null,
                onDismiss = dismissAlert
            )
        }

        val efinderDisconnect = viewModel.activeEfinderDisconnectAlert
        if (efinderDisconnect != null && !viewModel.isEngineRunning) {
            OliveAlertDialog(
                title = stringResource(Res.string.title_efinder_disconnected),
                text = stringResource(
                    if (efinderDisconnect.wasConnected) {
                        Res.string.msg_efinder_connection_lost
                    } else {
                        Res.string.msg_efinder_connect_failed
                    },
                    efinderDisconnect.label
                ),
                confirmButtonText = stringResource(Res.string.btn_dismiss),
                onConfirm = { viewModel.activeEfinderDisconnectAlert = null },
                dismissButtonText = null,
                onDismiss = { viewModel.activeEfinderDisconnectAlert = null }
            )
        }
    }
}

@Composable
fun DigitalClock() {
    val is24Hour = is24HourFormat()
    var timeString by remember(is24Hour) {
        val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        mutableStateOf(formatSystemTime(now, is24Hour))
    }
    LaunchedEffect(is24Hour) {
        while (isActive) {
            val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
            timeString = formatSystemTime(now, is24Hour)
            delay(1000.milliseconds)
        }
    }
    Text(
        text = timeString,
        style = MaterialTheme.typography.displayLarge.copy(
            drawStyle = Stroke(
                width = 2f,
                join = Round
            )
        ),
        color = MaterialTheme.colorScheme.primary
    )
}
