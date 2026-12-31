// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.time.Duration.Companion.milliseconds

internal enum class MountInputField { HOST, PORT }

private const val MANUAL_SLEW_HEARTBEAT_MS = 250L
private const val MAX_PORT_DIGITS = 5
private const val DIALOG_BUTTON_CORNER_DP = 8
private const val SUBTLE_BORDER_WIDTH_DP = 1
private const val JOYSTICK_DEADZONE_DP = 44f
private const val JOYSTICK_VISUAL_TRAVEL_DP = 96f
private const val JOYSTICK_CHEVRON_OFFSET_DP = 88f
private const val JOYSTICK_PUCK_RADIUS_DP = 32f
private val JOYSTICK_CHEVRON_DIRECTIONS = arrayOf(0 to 1, 0 to -1, -1 to 0, 1 to 0)
private const val DISABLED_BUTTON_TEXT_ALPHA = 0.38f

@Composable
private fun supportedMountName(mount: SupportedMount, supportsUsb: Boolean): String =
    stringResource(
        when (mount) {
            SupportedMount.IOPTRON_WIFI -> if (supportsUsb) Res.string.mount_ioptron else Res.string.mount_ioptron_wifi
            SupportedMount.CELESTRON_NEXSTAR_WIFI -> if (supportsUsb) Res.string.mount_celestron else Res.string.mount_celestron_wifi
            SupportedMount.SKYWATCHER_SYNSCAN_WIFI -> if (supportsUsb) Res.string.mount_skywatcher else Res.string.mount_skywatcher_wifi
            SupportedMount.LX200_WIFI -> if (supportsUsb) Res.string.mount_lx200 else Res.string.mount_lx200_wifi
            SupportedMount.ASCOM_ALPACA -> if (supportsUsb) Res.string.mount_alpaca else Res.string.mount_alpaca_wifi
        }
    )

@Composable
private fun supportedMountDescription(mount: SupportedMount, useUsb: Boolean): String =
    stringResource(
        when (mount) {
            SupportedMount.IOPTRON_WIFI -> if (useUsb) Res.string.mount_ioptron_usb_desc else Res.string.mount_ioptron_wifi_desc
            SupportedMount.CELESTRON_NEXSTAR_WIFI -> if (useUsb) Res.string.mount_celestron_usb_desc else Res.string.mount_celestron_wifi_desc
            SupportedMount.SKYWATCHER_SYNSCAN_WIFI -> if (useUsb) Res.string.mount_skywatcher_usb_desc else Res.string.mount_skywatcher_wifi_desc
            SupportedMount.LX200_WIFI -> if (useUsb) Res.string.mount_lx200_usb_desc else Res.string.mount_lx200_wifi_desc
            SupportedMount.ASCOM_ALPACA -> Res.string.mount_alpaca_wifi_desc
        }
    )

internal fun sanitizePortFieldValue(value: TextFieldValue): TextFieldValue {
    val filtered = value.text.filter { it.isDigit() }.take(MAX_PORT_DIGITS)
    if (filtered == value.text) return value
    val cursor = value.selection.end.coerceIn(0, filtered.length)
    return TextFieldValue(filtered, TextRange(cursor))
}

internal fun textFieldValueAtEnd(text: String): TextFieldValue =
    TextFieldValue(text, TextRange(text.length))

@Composable
internal fun MountKeyboardDialogShell(
    title: String,
    showKeyboard: Boolean,
    landscapeKeyboardOnRight: Boolean,
    onDismiss: () -> Unit,
    onDismissOrHideKeyboard: () -> Unit,
    keyboardPanel: @Composable (Boolean, Modifier) -> Unit,
    bodyContent: @Composable () -> Unit,
    footerContent: @Composable () -> Unit
) {
    val extColors = LocalOliveExtendedColors.current
    val dialogShape = RoundedCornerShape(16.dp)

    Dialog(
        onDismissRequest = onDismissOrHideKeyboard,
        properties = fullScreenDialogProperties(dismissOnClickOutside = false)
    ) {
        ProvideScaledText {
            NightVisionKeyboardDialogLayout(
                showKeyboard = showKeyboard,
                landscapeKeyboardOnRight = landscapeKeyboardOnRight,
                maxCardWidth = 440.dp,
                onScrimClick = onDismissOrHideKeyboard,
                cardContent = { cardModifier ->
                    Surface(
                        shape = dialogShape,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = cardModifier
                            .border(1.dp, extColors.subtleBorder, dialogShape)
                            .pointerInput(Unit) { detectTapGestures { } }
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            OliveDialogHeader(
                                title = title,
                                onDismiss = onDismiss
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                bodyContent()
                            }
                            HorizontalDivider(color = extColors.subtleBorder)
                            footerContent()
                        }
                    }
                },
                keyboardPanel = keyboardPanel
            )
        }
    }
}

@Composable
fun MountDisclaimerDialog(
    viewModel: MainViewModel,
    onAccept: () -> Unit,
    onDismiss: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    var inputValue by remember { mutableStateOf(TextFieldValue("")) }
    var showKeyboard by remember { mutableStateOf(true) }
    val accepted = isMountDisclaimerAccepted(inputValue.text)
    val updateInput: (TextFieldValue) -> Unit = { updated ->
        val upper = updated.text.uppercase()
        inputValue = TextFieldValue(
            text = upper,
            selection = TextRange(
                updated.selection.start.coerceIn(0, upper.length),
                updated.selection.end.coerceIn(0, upper.length)
            )
        )
    }

    val hideKeyboard = {
        showKeyboard = false
        focusManager.clearFocus()
    }
    val handleDismissOrHideKeyboard = {
        if (showKeyboard) {
            hideKeyboard()
        } else {
            onDismiss()
        }
    }

    MountKeyboardDialogShell(
        title = stringResource(Res.string.title_mount_disclaimer),
        showKeyboard = showKeyboard,
        landscapeKeyboardOnRight = viewModel.landscapeKeyboardOnRight,
        onDismiss = onDismiss,
        onDismissOrHideKeyboard = handleDismissOrHideKeyboard,
        keyboardPanel = { isLandscape, kbModifier ->
            NightVisionKeyboardDock(
                isLandscape = isLandscape,
                viewModel = viewModel,
                onEdit = { transform -> updateInput(transform(inputValue)) },
                onClose = hideKeyboard,
                showShiftAndPunctuation = false,
                modifier = kbModifier
            )
        },
        bodyContent = {
            Text(
                text = stringResource(Res.string.msg_mount_disclaimer),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            DisableSystemKeyboard(disable = true) {
                OutlinedTextField(
                    value = inputValue,
                    onValueChange = updateInput,
                    label = { Text(stringResource(Res.string.label_mount_disclaimer_input)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { state ->
                            if (state.isFocused) {
                                showKeyboard = true
                            }
                        }
                )
            }
        },
        footerContent = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MountDialogOutlinedButton(
                    text = stringResource(Res.string.btn_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        hideKeyboard()
                        onAccept()
                    },
                    enabled = accepted,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(DIALOG_BUTTON_CORNER_DP.dp)
                ) {
                    Text(text = stringResource(Res.string.btn_enable))
                }
            }
        }
    )
}

@Composable
fun MountControlDialog(
    viewModel: MainViewModel,
    onDismiss: () -> Unit
) {
    val settingsManager = viewModel.settingsManager
    val stats = viewModel.engineStats
    val mountState = viewModel.effectiveMountState
    val isMountActive = mountState.isEnabled
    val extColors = LocalOliveExtendedColors.current
    val focusManager = LocalFocusManager.current
    val capabilities = LocalPlatformCapabilities.current
    val supportsUsb = capabilities.supportsUsbSerial
    val requestLocalNetworkPermission = rememberLocalNetworkPermissionRequester()

    var selectedMount by remember {
        mutableStateOf(SupportedMount.fromId(settingsManager.mountType))
    }
    var useUsb by remember(supportsUsb) {
        mutableStateOf(supportsUsb && settingsManager.mountUsbMode && selectedMount.supportsUsb)
    }
    var hostValue by remember {
        mutableStateOf(textFieldValueAtEnd(settingsManager.getMountHost(selectedMount)))
    }
    var portValue by remember {
        mutableStateOf(textFieldValueAtEnd(settingsManager.getMountPort(selectedMount).toString()))
    }
    val usbAdapter = viewModel.usbSerialAdapter
    var activeField by remember { mutableStateOf<MountInputField?>(null) }
    var localNetworkPermissionDenied by remember { mutableStateOf(false) }
    var usbPermissionDenied by remember(usbAdapter?.first) { mutableStateOf(false) }
    var showSetZeroConfirm by remember { mutableStateOf(false) }

    val loadSavedMountEndpoint: (SupportedMount) -> Unit = { mount ->
        localNetworkPermissionDenied = false
        hostValue = textFieldValueAtEnd(settingsManager.getMountHost(mount))
        portValue = textFieldValueAtEnd(settingsManager.getMountPort(mount).toString())
    }
    val resetMountDefaults: (SupportedMount) -> Unit = { mount ->
        localNetworkPermissionDenied = false
        hostValue = textFieldValueAtEnd(mount.defaultHost)
        portValue = textFieldValueAtEnd(mount.defaultPort.toString())
    }

    val hideKeyboard = {
        activeField = null
        focusManager.clearFocus()
    }
    val handleDismissOrHideKeyboard = {
        if (activeField != null) {
            hideKeyboard()
        } else {
            onDismiss()
        }
    }

    LaunchedEffect(isMountActive) {
        if (isMountActive) {
            hideKeyboard()
        }
    }

    val canSetZero = viewModel.canSetZeroNow
    LaunchedEffect(canSetZero) {
        if (!canSetZero) {
            showSetZeroConfirm = false
        }
    }

    val validHost = validateMountHost(hostValue.text)
    val validPort = validateMountPort(portValue.text)
    val canConnect = if (useUsb) usbAdapter != null else (validHost != null && validPort != null)

    MountKeyboardDialogShell(
        title = stringResource(Res.string.title_mount_control),
        showKeyboard = !isMountActive && !useUsb && activeField != null,
        landscapeKeyboardOnRight = viewModel.landscapeKeyboardOnRight,
        onDismiss = onDismiss,
        onDismissOrHideKeyboard = handleDismissOrHideKeyboard,
        keyboardPanel = { isLandscape, kbModifier ->
            NightVisionKeyboardDock(
                isLandscape = isLandscape,
                viewModel = viewModel,
                onEdit = { transform ->
                    when (activeField) {
                        MountInputField.HOST -> hostValue = transform(hostValue)
                        MountInputField.PORT -> portValue =
                            sanitizePortFieldValue(transform(portValue))

                        null -> {}
                    }
                },
                onClose = hideKeyboard,
                showShiftAndPunctuation = true,
                modifier = kbModifier
            )
        },
        bodyContent = {
            if (!isMountActive) {
                if (supportsUsb) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val modeShape = RoundedCornerShape(DIALOG_BUTTON_CORNER_DP.dp)
                        listOf(
                            false to stringResource(Res.string.mount_connection_wifi),
                            true to stringResource(Res.string.mount_connection_usb)
                        ).forEach { [isUsbOption, label] ->
                            val selected = useUsb == isUsbOption
                            OutlinedButton(
                                onClick = {
                                    if (useUsb != isUsbOption) {
                                        useUsb = isUsbOption
                                        usbPermissionDenied = false
                                        localNetworkPermissionDenied = false
                                        if (isUsbOption) {
                                            hideKeyboard()
                                            if (!selectedMount.supportsUsb) {
                                                selectedMount = SupportedMount.IOPTRON_WIFI
                                                loadSavedMountEndpoint(SupportedMount.IOPTRON_WIFI)
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = modeShape,
                                colors = if (selected) {
                                    ButtonDefaults.buttonColors()
                                } else {
                                    ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.onSurface
                                    )
                                },
                                border = if (selected) {
                                    null
                                } else {
                                    BorderStroke(SUBTLE_BORDER_WIDTH_DP.dp, extColors.subtleBorder)
                                },
                                contentPadding = PaddingValues(vertical = 8.dp)
                            ) {
                                Text(label, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(Res.string.label_select_mount),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                SupportedMount.entries.filter { !useUsb || it.supportsUsb }.forEach { mount ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = selectedMount == mount,
                                role = Role.RadioButton,
                                onClick = {
                                    if (selectedMount != mount) {
                                        selectedMount = mount
                                        loadSavedMountEndpoint(mount)
                                    }
                                }
                            )
                            .padding(vertical = 4.dp)
                    ) {
                        RadioButton(
                            selected = selectedMount == mount,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(
                                selectedColor = MaterialTheme.colorScheme.primary,
                                unselectedColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                        Column(modifier = Modifier.padding(start = 8.dp)) {
                            Text(
                                text = supportedMountName(mount, supportsUsb),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = supportedMountDescription(mount, useUsb),
                                style = MaterialTheme.typography.bodySmall,
                                color = extColors.secondaryText
                            )
                        }
                    }
                }

                if (useUsb) {
                    val statusText = usbAdapter?.let { [_, label] ->
                        stringResource(Res.string.label_mount_usb_detected, label)
                    } ?: stringResource(Res.string.label_mount_usb_none)
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (usbAdapter != null) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            extColors.secondaryText
                        }
                    )
                    if (usbPermissionDenied && usbAdapter != null) {
                        MountNoticeBanner(
                            notice = stringResource(Res.string.msg_mount_usb_permission_required)
                        )
                    }
                    Text(
                        text = stringResource(Res.string.label_mount_usb_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = extColors.secondaryText
                    )
                } else {
                    WifiEndpointFields(
                        hostValue = hostValue,
                        onHostChange = { hostValue = it },
                        portValue = portValue,
                        onPortChange = { portValue = sanitizePortFieldValue(it) },
                        validHost = validHost != null,
                        validPort = validPort != null,
                        onActiveFieldChange = { activeField = it },
                        onResetDefaults = { resetMountDefaults(selectedMount) },
                        localNetworkPermissionDenied = localNetworkPermissionDenied,
                        hintText = stringResource(Res.string.label_mount_wifi_hint)
                    )
                }
            } else {
                val statusCardShape = RoundedCornerShape(10.dp)
                val modelDisplay = stats.mountModel
                    ?: supportedMountName(viewModel.activeMountType, supportsUsb)
                val endpoint = viewModel.activeMountEndpoint
                val isGoToReady = viewModel.canTriggerGoToNow
                val readinessText = when {
                    isGoToReady -> stringResource(Res.string.mount_goto_ready)
                    mountState == MountUiState.CONNECTING ->
                        stringResource(Res.string.mount_state_connecting)

                    mountState == MountUiState.RECONNECTING ->
                        stringResource(Res.string.mount_state_reconnecting)

                    mountState == MountUiState.CALIBRATING ->
                        stringResource(Res.string.mount_state_calibrating)

                    else -> stringResource(Res.string.mount_goto_waiting_solve)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            MaterialTheme.colorScheme.surfaceContainerHigh,
                            statusCardShape
                        )
                        .border(1.dp, extColors.subtleBorder, statusCardShape)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LabeledValueRow(
                        label = infoLabel(Res.string.stat_mount),
                        value = modelDisplay
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LabeledValueRow(
                            label = infoLabel(Res.string.stat_status),
                            value = mountStateLabel(mountState)
                        )
                        if (mountState.isConnecting || mountState.isSlewActive) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = if (mountState.isWarning) {
                                    extColors.ctaStop
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            )
                        }
                    }
                    LabeledValueRow(
                        label = infoLabel(Res.string.label_mount_goto_readiness),
                        value = readinessText
                    )
                    if (endpoint != null) {
                        LabeledValueRow(
                            label = infoLabel(Res.string.label_mount_address),
                            value = endpoint
                        )
                    }
                }

                stats.mountNotice?.let { notice ->
                    MountNoticeBanner(notice = mountNoticeLabel(notice))
                }

                if (stats.mountCanGotoZero || stats.mountCanSearchZero || stats.mountCanSetZero) {
                    ZeroPositionSection(
                        showSearchZero = stats.mountCanSearchZero,
                        showGotoZero = stats.mountCanGotoZero,
                        showSetZero = stats.mountCanSetZero,
                        canSearchZero = viewModel.canSearchZeroNow,
                        canGotoZero = viewModel.canGotoZeroNow,
                        canSetZero = canSetZero,
                        onSearchZero = { viewModel.searchMountZeroPosition() },
                        onGotoZero = { viewModel.gotoMountZeroPosition() },
                        onSetZero = { showSetZeroConfirm = true }
                    )
                }

                Text(
                    text = stringResource(
                        if (isGoToReady) Res.string.label_mount_goto_hint
                        else Res.string.label_mount_solve_hint
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = extColors.secondaryText
                )
            }
        },
        footerContent = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!isMountActive) {
                    Button(
                        onClick = {
                            val mount = selectedMount
                            hideKeyboard()
                            if (useUsb) {
                                val [vidPid, label] = usbAdapter ?: return@Button
                                val requester = viewModel.usbSerialPermissionRequester
                                if (requester != null) {
                                    requester(vidPid) { granted ->
                                        if (granted) {
                                            usbPermissionDenied = false
                                            viewModel.connectMountSerial(mount, vidPid, label)
                                        } else {
                                            usbPermissionDenied = true
                                        }
                                    }
                                } else {
                                    viewModel.connectMountSerial(mount, vidPid, label)
                                }
                            } else {
                                val host = validHost ?: return@Button
                                val port = validPort ?: return@Button
                                requestLocalNetworkPermission { granted ->
                                    if (granted) {
                                        localNetworkPermissionDenied = false
                                        viewModel.connectMount(
                                            mount = mount,
                                            host = host,
                                            port = port
                                        )
                                    } else {
                                        localNetworkPermissionDenied = true
                                    }
                                }
                            }
                        },
                        enabled = canConnect && viewModel.isEngineRunning,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(DIALOG_BUTTON_CORNER_DP.dp)
                    ) {
                        Text(
                            text = stringResource(Res.string.btn_connect),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                } else {
                    if (mountState.isSlewActive) {
                        Button(
                            onClick = {
                                viewModel.clearGoToTarget()
                                viewModel.abortMountSlew()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = extColors.ctaStop,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(DIALOG_BUTTON_CORNER_DP.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(Res.string.btn_abort_slew),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }
                    MountDialogOutlinedButton(
                        text = stringResource(Res.string.btn_disconnect),
                        onClick = { viewModel.disconnectMount() }
                    )
                }
            }
        }
    )

    if (showSetZeroConfirm && canSetZero) {
        OliveAlertDialog(
            title = stringResource(Res.string.title_confirm_set_zero),
            text = stringResource(Res.string.msg_confirm_set_zero),
            confirmButtonText = stringResource(Res.string.btn_confirm_set_zero),
            onConfirm = {
                showSetZeroConfirm = false
                viewModel.setMountZeroPosition()
            },
            onDismiss = { showSetZeroConfirm = false }
        )
    }
}

@Composable
fun MountManualSlewSpeedBar(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val extColors = LocalOliveExtendedColors.current
    val haptic = LocalHapticFeedback.current
    val capabilities = LocalPlatformCapabilities.current
    val currentSpeed = viewModel.mountManualSpeed

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {},
            colors = CardDefaults.cardColors(
                containerColor = extColors.mapOverlaySurface,
                contentColor = MaterialTheme.colorScheme.onSurface
            ),
            border = BorderStroke(1.dp, extColors.hudCardBorder),
            shape = RoundedCornerShape(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
            ) {
                OutlinedIconButton(
                    onClick = {
                        viewModel.mountManualSpeed =
                            (viewModel.mountManualSpeed - 1).coerceIn(MOUNT_MANUAL_SPEED_RANGE)
                        haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                    },
                    enabled = currentSpeed > MOUNT_MANUAL_SPEED_RANGE.first,
                    border = BorderStroke(1.dp, extColors.mapButtonBorder),
                    shape = CircleShape,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = stringResource(Res.string.cd_speed_decrease),
                        modifier = Modifier.size(18.dp)
                    )
                }

                Text(
                    text = stringResource(Res.string.format_slew_speed, currentSpeed),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )

                OutlinedIconButton(
                    onClick = {
                        viewModel.mountManualSpeed =
                            (viewModel.mountManualSpeed + 1).coerceIn(MOUNT_MANUAL_SPEED_RANGE)
                        haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                    },
                    enabled = currentSpeed < MOUNT_MANUAL_SPEED_RANGE.last,
                    border = BorderStroke(1.dp, extColors.mapButtonBorder),
                    shape = CircleShape,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(Res.string.cd_speed_increase),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        if (capabilities.supportsVolumeSlewSpeed) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = extColors.mapOverlaySurface,
                border = BorderStroke(1.dp, extColors.subtleBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {}
            ) {
                Text(
                    text = stringResource(Res.string.hint_manual_slew_volume),
                    style = MaterialTheme.typography.labelSmall,
                    color = extColors.secondaryText,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
    }
}

@Composable
fun MountManualSlewOverlay(
    viewModel: MainViewModel,
    hintPadding: PaddingValues,
    onActivePointerChange: (PointerId?) -> Unit,
    modifier: Modifier = Modifier
) {
    val extColors = LocalOliveExtendedColors.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val windowInfo = LocalWindowInfo.current
    val windowController = LocalPlatformWindowController.current
    val latestOnUserInteraction by rememberUpdatedState(LocalOnUserInteraction.current)
    val latestOnActivePointerChange by rememberUpdatedState(onActivePointerChange)
    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val contentDesc = stringResource(Res.string.cd_mount_manual_slew)

    var activeDirection by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var origin by remember { mutableStateOf<Offset?>(null) }
    var thumbOffset by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()
    val heartbeatJob = remember { arrayOfNulls<Job>(1) }
    val deadzonePx = with(density) { JOYSTICK_DEADZONE_DP.dp.toPx() }
    val maxTravelPx = with(density) { JOYSTICK_VISUAL_TRAVEL_DP.dp.toPx() }
    val chevronOffsetPx = with(density) { JOYSTICK_CHEVRON_OFFSET_DP.dp.toPx() }
    val puckRadiusPx = with(density) { JOYSTICK_PUCK_RADIUS_DP.dp.toPx() }

    val startHeartbeat = { dir: Pair<Int, Int> ->
        heartbeatJob[0]?.cancel()
        heartbeatJob[0] = scope.launch {
            while (isActive) {
                latestOnUserInteraction()
                viewModel.manualMountSlew(dir.first, dir.second, viewModel.mountManualSpeed)
                delay(MANUAL_SLEW_HEARTBEAT_MS.milliseconds)
            }
        }
    }

    val cancelHold = {
        heartbeatJob[0]?.cancel()
        heartbeatJob[0] = null
        latestOnActivePointerChange(null)
        origin = null
        thumbOffset = Offset.Zero
        if (activeDirection != null) {
            activeDirection = null
            viewModel.stopManualMountSlew()
        }
    }

    LaunchedEffect(windowInfo.isWindowFocused, viewModel) {
        if (!windowInfo.isWindowFocused) {
            cancelHold()
        }
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                cancelHold()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            cancelHold()
        }
    }

    DisposableEffect(windowController, viewModel) {
        windowController.setManualSpeedVolumeHandler { delta ->
            latestOnUserInteraction()
            val current = viewModel.mountManualSpeed
            val next = (current + delta).coerceIn(MOUNT_MANUAL_SPEED_RANGE)
            if (next == current) {
                null
            } else {
                viewModel.mountManualSpeed = next
                activeDirection?.let { dir ->
                    viewModel.manualMountSlew(dir.first, dir.second, next)
                }
                next
            }
        }
        onDispose {
            windowController.setManualSpeedVolumeHandler(null)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .semantics { this.contentDescription = contentDesc }
            .pointerInput(deadzonePx, maxTravelPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    down.consume()
                    val pointerId = down.id
                    latestOnActivePointerChange(pointerId)
                    origin = down.position
                    thumbOffset = Offset.Zero
                    latestOnUserInteraction()
                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed || change.isConsumed) {
                                if (!change.pressed) {
                                    change.consume()
                                }
                                break
                            }
                            change.consume()
                            val currentOrigin = origin ?: break
                            val dx = change.position.x - currentOrigin.x
                            val dy = change.position.y - currentOrigin.y
                            val dist = hypot(dx, dy)
                            thumbOffset = if (dist > maxTravelPx && dist > 0f) {
                                Offset(dx * (maxTravelPx / dist), dy * (maxTravelPx / dist))
                            } else {
                                Offset(dx, dy)
                            }
                            val nextDir = resolveManualSlewDirection(
                                dx = dx,
                                dy = dy,
                                deadzonePx = deadzonePx,
                                currentDirection = activeDirection
                            )
                            if (nextDir != activeDirection) {
                                val prevDir = activeDirection
                                activeDirection = nextDir
                                when {
                                    prevDir == null && nextDir != null -> {
                                        haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                        startHeartbeat(nextDir)
                                    }

                                    prevDir != null && nextDir != null -> {
                                        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                        startHeartbeat(nextDir)
                                    }

                                    prevDir != null && nextDir == null -> {
                                        heartbeatJob[0]?.cancel()
                                        heartbeatJob[0] = null
                                        haptic.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                        viewModel.stopManualMountSlew()
                                    }
                                }
                            }
                        }
                    } finally {
                        cancelHold()
                    }
                }
            }
    ) {
        val activeOrigin = origin
        if (activeOrigin != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val engaged = activeDirection != null
                drawCircle(
                    color = if (engaged) primaryColor.copy(alpha = 0.55f) else onSurfaceColor.copy(
                        alpha = 0.35f
                    ),
                    radius = deadzonePx,
                    center = activeOrigin,
                    style = Stroke(width = 2.dp.toPx())
                )

                val arm = 10.dp.toPx()
                for (dir in JOYSTICK_CHEVRON_DIRECTIONS) {
                    val isActiveDir = activeDirection == dir
                    val color = if (isActiveDir) primaryColor else onSurfaceColor.copy(alpha = 0.3f)
                    val strokeW = (if (isActiveDir) 3.5.dp else 2.5.dp).toPx()
                    val sx = dir.first.toFloat()
                    val sy = -dir.second.toFloat()
                    val tip = Offset(
                        activeOrigin.x + sx * chevronOffsetPx,
                        activeOrigin.y + sy * chevronOffsetPx
                    )
                    val leg1 = Offset(tip.x - sx * arm - sy * arm, tip.y - sy * arm + sx * arm)
                    val leg2 = Offset(tip.x - sx * arm + sy * arm, tip.y - sy * arm - sx * arm)
                    drawLine(color, leg1, tip, strokeWidth = strokeW, cap = StrokeCap.Round)
                    drawLine(color, leg2, tip, strokeWidth = strokeW, cap = StrokeCap.Round)
                }

                val puckCenter = activeOrigin + thumbOffset
                drawCircle(
                    color = if (engaged) primaryColor.copy(alpha = 0.22f) else onSurfaceColor.copy(
                        alpha = 0.12f
                    ),
                    radius = puckRadiusPx,
                    center = puckCenter
                )
                drawCircle(
                    color = if (engaged) primaryColor.copy(alpha = 0.85f) else onSurfaceColor.copy(
                        alpha = 0.45f
                    ),
                    radius = puckRadiusPx,
                    center = puckCenter,
                    style = Stroke(width = 2.5.dp.toPx())
                )
            }
        } else {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = extColors.mapOverlaySurface,
                border = BorderStroke(1.dp, extColors.subtleBorder),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(hintPadding)
            ) {
                Text(
                    text = stringResource(Res.string.hint_manual_slew_joystick),
                    style = MaterialTheme.typography.labelMedium,
                    color = extColors.secondaryText,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun MountDialogOutlinedButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val extColors = LocalOliveExtendedColors.current
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        border = BorderStroke(SUBTLE_BORDER_WIDTH_DP.dp, extColors.subtleBorder),
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(DIALOG_BUTTON_CORNER_DP.dp)
    ) {
        Text(
            text = text,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_BUTTON_TEXT_ALPHA)
            }
        )
    }
}

@Composable
private fun ZeroPositionSection(
    showSearchZero: Boolean,
    showGotoZero: Boolean,
    showSetZero: Boolean,
    canSearchZero: Boolean,
    canGotoZero: Boolean,
    canSetZero: Boolean,
    onSearchZero: () -> Unit,
    onGotoZero: () -> Unit,
    onSetZero: () -> Unit
) {
    val extColors = LocalOliveExtendedColors.current
    val subtitleRes = when {
        showSearchZero -> Res.string.label_zero_position_desc_search
        showSetZero -> Res.string.label_zero_position_desc_set
        else -> Res.string.label_zero_position_desc_goto_only
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        HorizontalDivider(color = extColors.subtleBorder)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(Res.string.label_zero_position),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(subtitleRes),
                style = MaterialTheme.typography.bodySmall,
                color = extColors.secondaryText
            )
        }
        if (showSearchZero) {
            MountDialogOutlinedButton(
                text = stringResource(Res.string.btn_search_zero_position),
                enabled = canSearchZero,
                onClick = onSearchZero
            )
        }
        if (showGotoZero) {
            MountDialogOutlinedButton(
                text = stringResource(Res.string.btn_goto_zero_position),
                enabled = canGotoZero,
                onClick = onGotoZero
            )
        }
        if (showSetZero) {
            MountDialogOutlinedButton(
                text = stringResource(Res.string.btn_set_zero_position),
                enabled = canSetZero,
                onClick = onSetZero,
                modifier = if (showGotoZero || showSearchZero) Modifier.padding(top = 4.dp) else Modifier
            )
        }
    }
}

@Composable
internal fun WifiEndpointFields(
    hostValue: TextFieldValue,
    onHostChange: (TextFieldValue) -> Unit,
    portValue: TextFieldValue,
    onPortChange: (TextFieldValue) -> Unit,
    validHost: Boolean,
    validPort: Boolean,
    onActiveFieldChange: (MountInputField) -> Unit,
    onResetDefaults: () -> Unit,
    localNetworkPermissionDenied: Boolean = false,
    hintText: String
) {
    val extColors = LocalOliveExtendedColors.current
    DisableSystemKeyboard(disable = true) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = hostValue,
                onValueChange = onHostChange,
                label = { Text(stringResource(Res.string.label_mount_host)) },
                singleLine = true,
                isError = !validHost,
                modifier = Modifier
                    .weight(1.7f)
                    .onFocusChanged { state ->
                        if (state.isFocused) onActiveFieldChange(MountInputField.HOST)
                    }
            )
            OutlinedTextField(
                value = portValue,
                onValueChange = onPortChange,
                label = { Text(stringResource(Res.string.label_mount_port)) },
                singleLine = true,
                isError = !validPort,
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { state ->
                        if (state.isFocused) onActiveFieldChange(MountInputField.PORT)
                    }
            )
            IconButton(onClick = onResetDefaults) {
                Icon(
                    imageVector = Icons.Default.SettingsBackupRestore,
                    contentDescription = stringResource(Res.string.btn_reset_defaults),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }

    if (!validHost) {
        Text(
            text = stringResource(Res.string.error_invalid_mount_host),
            style = MaterialTheme.typography.bodySmall,
            color = extColors.ctaStop
        )
    } else if (!validPort) {
        Text(
            text = stringResource(Res.string.error_invalid_mount_port),
            style = MaterialTheme.typography.bodySmall,
            color = extColors.ctaStop
        )
    }

    if (localNetworkPermissionDenied) {
        MountNoticeBanner(
            notice = stringResource(Res.string.msg_mount_local_network_permission_required)
        )
    }

    Text(
        text = hintText,
        style = MaterialTheme.typography.bodySmall,
        color = extColors.secondaryText
    )
}

@Composable
internal fun MountNoticeBanner(notice: String) {
    val extColors = LocalOliveExtendedColors.current
    val shape = RoundedCornerShape(DIALOG_BUTTON_CORNER_DP.dp)
    Text(
        text = notice,
        style = MaterialTheme.typography.bodySmall,
        color = extColors.ctaStop,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape)
            .border(1.dp, extColors.ctaStop.copy(alpha = 0.6f), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    )
}
