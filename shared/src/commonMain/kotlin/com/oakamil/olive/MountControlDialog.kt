// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay

private enum class MountInputField { HOST, PORT }

private const val MANUAL_SLEW_HEARTBEAT_MS = 250L
private const val DIALOG_BUTTON_CORNER_DP = 8
private const val SUBTLE_BORDER_WIDTH_DP = 1
private const val DISABLED_ROW_TEXT_ALPHA = 0.5f
private const val DISABLED_BUTTON_TEXT_ALPHA = 0.38f

@Composable
private fun supportedMountName(mount: SupportedMount): String = when (mount) {
    SupportedMount.IOPTRON_WIFI -> stringResource(Res.string.mount_ioptron_wifi)
    SupportedMount.CELESTRON_NEXSTAR_WIFI -> stringResource(Res.string.mount_celestron_wifi)
    SupportedMount.SKYWATCHER_SYNSCAN_WIFI -> stringResource(Res.string.mount_skywatcher_wifi)
}

@Composable
private fun supportedMountDescription(mount: SupportedMount): String = when (mount) {
    SupportedMount.IOPTRON_WIFI -> stringResource(Res.string.mount_ioptron_wifi_desc)
    SupportedMount.CELESTRON_NEXSTAR_WIFI -> stringResource(Res.string.mount_celestron_wifi_desc)
    SupportedMount.SKYWATCHER_SYNSCAN_WIFI -> stringResource(Res.string.mount_skywatcher_wifi_desc)
}

private fun sanitizePortFieldValue(value: TextFieldValue): TextFieldValue {
    val filtered = value.text.filter { it.isDigit() }.take(5)
    if (filtered == value.text) return value
    val cursor = value.selection.end.coerceIn(0, filtered.length)
    return TextFieldValue(filtered, TextRange(cursor))
}

private fun textFieldValueAtEnd(text: String): TextFieldValue =
    TextFieldValue(text, TextRange(text.length))

@Composable
private fun MountKeyboardDialogShell(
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
    val extColors = LocalOliveExtendedColors.current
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
                OutlinedButton(
                    onClick = onDismiss,
                    border = BorderStroke(1.dp, extColors.subtleBorder),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = stringResource(Res.string.btn_cancel),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Button(
                    onClick = {
                        hideKeyboard()
                        onAccept()
                    },
                    enabled = accepted,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp)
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
    val mountState = if (!stats.mountState.isEnabled && viewModel.activeMountEndpoint != null) {
        MountUiState.CONNECTING
    } else {
        stats.mountState
    }
    val isMountActive = mountState.isEnabled
    val extColors = LocalOliveExtendedColors.current
    val focusManager = LocalFocusManager.current
    val requestLocalNetworkPermission = rememberLocalNetworkPermissionRequester()

    var selectedMount by remember {
        mutableStateOf(SupportedMount.fromId(settingsManager.mountType))
    }
    var hostValue by remember {
        mutableStateOf(textFieldValueAtEnd(settingsManager.getMountHost(selectedMount)))
    }
    var portValue by remember {
        mutableStateOf(textFieldValueAtEnd(settingsManager.getMountPort(selectedMount).toString()))
    }
    var keepCenteredDraft by remember {
        mutableStateOf(viewModel.activeMountKeepTargetCentered)
    }
    var activeField by remember { mutableStateOf<MountInputField?>(null) }
    var localNetworkPermissionDenied by remember { mutableStateOf(false) }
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
    LaunchedEffect(isMountActive, viewModel.activeMountKeepTargetCentered) {
        if (isMountActive) {
            keepCenteredDraft = viewModel.activeMountKeepTargetCentered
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
    val endpointValid = validHost != null && validPort != null

    MountKeyboardDialogShell(
        title = stringResource(Res.string.title_mount_control),
        showKeyboard = !isMountActive && activeField != null,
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
                Text(
                    text = stringResource(Res.string.label_select_mount),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                SupportedMount.entries.forEach { mount ->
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
                                text = supportedMountName(mount),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = supportedMountDescription(mount),
                                style = MaterialTheme.typography.bodySmall,
                                color = extColors.secondaryText
                            )
                        }
                    }
                }

                DisableSystemKeyboard(disable = true) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = hostValue,
                            onValueChange = { hostValue = it },
                            label = { Text(stringResource(Res.string.label_mount_host)) },
                            singleLine = true,
                            isError = validHost == null,
                            modifier = Modifier
                                .weight(1.7f)
                                .onFocusChanged { state ->
                                    if (state.isFocused) {
                                        activeField = MountInputField.HOST
                                    }
                                }
                        )
                        OutlinedTextField(
                            value = portValue,
                            onValueChange = { portValue = sanitizePortFieldValue(it) },
                            label = { Text(stringResource(Res.string.label_mount_port)) },
                            singleLine = true,
                            isError = validPort == null,
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { state ->
                                    if (state.isFocused) {
                                        activeField = MountInputField.PORT
                                    }
                                }
                        )
                        IconButton(
                            onClick = { resetMountDefaults(selectedMount) }
                        ) {
                            Icon(
                                imageVector = Icons.Default.SettingsBackupRestore,
                                contentDescription = stringResource(Res.string.btn_reset_defaults),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                if (validHost == null) {
                    Text(
                        text = stringResource(Res.string.error_invalid_mount_host),
                        style = MaterialTheme.typography.bodySmall,
                        color = extColors.ctaStop
                    )
                } else if (validPort == null) {
                    Text(
                        text = stringResource(Res.string.error_invalid_mount_port),
                        style = MaterialTheme.typography.bodySmall,
                        color = extColors.ctaStop
                    )
                }

                KeepTargetCenteredRow(
                    checked = keepCenteredDraft,
                    enabled = true,
                    onCheckedChange = { keepCenteredDraft = it }
                )

                val setupNotice = if (localNetworkPermissionDenied) {
                    stringResource(Res.string.msg_mount_local_network_permission_required)
                } else {
                    stats.mountNotice
                }
                setupNotice?.let { notice ->
                    MountNoticeBanner(notice = notice)
                }

                Text(
                    text = stringResource(Res.string.label_mount_wifi_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = extColors.secondaryText
                )
            } else {
                val statusCardShape = RoundedCornerShape(10.dp)
                val modelDisplay = stats.mountModel
                    ?: supportedMountName(viewModel.activeMountType)
                val endpoint = viewModel.activeMountEndpoint
                val isGoToReady = canTriggerGoTo(
                    isEngineRunning = viewModel.isEngineRunning,
                    stats = stats,
                    hasPendingConnect = endpoint != null,
                    mountControlEnabled = viewModel.mountControlEnabled
                )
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
                            value = "${endpoint.first}:${endpoint.second}"
                        )
                    }
                }

                stats.mountNotice?.let { notice ->
                    MountNoticeBanner(notice = notice)
                }

                KeepTargetCenteredRow(
                    checked = viewModel.activeMountKeepTargetCentered,
                    enabled = viewModel.canModifyMountNow,
                    onCheckedChange = { viewModel.updateMountKeepTargetCentered(it) }
                )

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
                            val host = validHost ?: return@Button
                            val port = validPort ?: return@Button
                            val mount = selectedMount
                            val keepCentered = keepCenteredDraft
                            hideKeyboard()
                            requestLocalNetworkPermission { granted ->
                                if (granted) {
                                    localNetworkPermissionDenied = false
                                    viewModel.connectMount(
                                        mount = mount,
                                        host = host,
                                        port = port,
                                        keepTargetCentered = keepCentered
                                    )
                                } else {
                                    localNetworkPermissionDenied = true
                                }
                            }
                        },
                        enabled = endpointValid && viewModel.isEngineRunning,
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
                            onClick = { viewModel.abortMountSlew() },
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
fun MountManualSlewOverlay(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val extColors = LocalOliveExtendedColors.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val windowInfo = LocalWindowInfo.current
    var activeDirection by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val currentSpeed = viewModel.mountManualSpeed

    val cancelHold = {
        if (activeDirection != null) {
            activeDirection = null
            viewModel.stopManualMountSlew()
        }
    }
    val onDirectionPress: (Pair<Int, Int>) -> Unit = { dir ->
        if (activeDirection == null) {
            activeDirection = dir
        }
    }
    val onDirectionRelease: (Pair<Int, Int>) -> Unit = { dir ->
        if (activeDirection == dir) {
            cancelHold()
        }
    }

    LaunchedEffect(activeDirection, currentSpeed) {
        val dir = activeDirection ?: return@LaunchedEffect
        while (true) {
            viewModel.manualMountSlew(dir.first, dir.second, currentSpeed)
            delay(MANUAL_SLEW_HEARTBEAT_MS)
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

    val shape = RoundedCornerShape(14.dp)
    Surface(
        shape = shape,
        color = extColors.mapOverlaySurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, extColors.mapButtonBorder),
        modifier = modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                down.consume()
                do {
                    val event = awaitPointerEvent()
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ManualSlewDirectionButton(
                icon = Icons.Default.KeyboardArrowUp,
                contentDescription = stringResource(Res.string.cd_slew_up),
                direction = 0 to 1,
                activeDirection = activeDirection,
                onPress = onDirectionPress,
                onRelease = onDirectionRelease
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ManualSlewDirectionButton(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = stringResource(Res.string.cd_slew_left),
                    direction = -1 to 0,
                    activeDirection = activeDirection,
                    onPress = onDirectionPress,
                    onRelease = onDirectionRelease
                )

                OutlinedIconButton(
                    onClick = {
                        activeDirection = null
                        viewModel.stopManualMountSlew()
                        viewModel.abortMountSlew()
                    },
                    border = BorderStroke(1.dp, extColors.ctaStop.copy(alpha = 0.7f)),
                    colors = IconButtonDefaults.outlinedIconButtonColors(
                        containerColor = extColors.ctaStop.copy(alpha = 0.2f)
                    ),
                    shape = CircleShape,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = stringResource(Res.string.cd_slew_stop),
                        tint = extColors.ctaStop
                    )
                }

                ManualSlewDirectionButton(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = stringResource(Res.string.cd_slew_right),
                    direction = 1 to 0,
                    activeDirection = activeDirection,
                    onPress = onDirectionPress,
                    onRelease = onDirectionRelease
                )
            }

            ManualSlewDirectionButton(
                icon = Icons.Default.KeyboardArrowDown,
                contentDescription = stringResource(Res.string.cd_slew_down),
                direction = 0 to -1,
                activeDirection = activeDirection,
                onPress = onDirectionPress,
                onRelease = onDirectionRelease
            )

            HorizontalDivider(
                modifier = Modifier.width(136.dp),
                color = extColors.subtleBorder
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedIconButton(
                    onClick = {
                        viewModel.mountManualSpeed =
                            (viewModel.mountManualSpeed - 1).coerceIn(MOUNT_MANUAL_SPEED_RANGE)
                    },
                    enabled = currentSpeed > MOUNT_MANUAL_SPEED_RANGE.first,
                    border = BorderStroke(1.dp, extColors.mapButtonBorder),
                    shape = CircleShape,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = stringResource(Res.string.cd_speed_decrease),
                        modifier = Modifier.size(16.dp)
                    )
                }

                Text(
                    text = stringResource(Res.string.format_slew_speed, currentSpeed),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                OutlinedIconButton(
                    onClick = {
                        viewModel.mountManualSpeed =
                            (viewModel.mountManualSpeed + 1).coerceIn(MOUNT_MANUAL_SPEED_RANGE)
                    },
                    enabled = currentSpeed < MOUNT_MANUAL_SPEED_RANGE.last,
                    border = BorderStroke(1.dp, extColors.mapButtonBorder),
                    shape = CircleShape,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(Res.string.cd_speed_increase),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ManualSlewDirectionButton(
    icon: ImageVector,
    contentDescription: String,
    direction: Pair<Int, Int>,
    activeDirection: Pair<Int, Int>?,
    onPress: (Pair<Int, Int>) -> Unit,
    onRelease: (Pair<Int, Int>) -> Unit
) {
    val extColors = LocalOliveExtendedColors.current
    val isPressed = activeDirection == direction
    val latestOnPress by rememberUpdatedState(onPress)
    val latestOnRelease by rememberUpdatedState(onRelease)

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(44.dp)
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
            }
            .background(
                color = if (isPressed) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                shape = CircleShape
            )
            .border(
                width = 1.dp,
                color = if (isPressed) MaterialTheme.colorScheme.primary else extColors.mapButtonBorder,
                shape = CircleShape
            )
            .pointerInput(direction) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val pointerId = down.id
                    latestOnPress(direction)
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            val pos = change.position
                            val inBounds = pos.x in 0f..size.width.toFloat() &&
                                    pos.y in 0f..size.height.toFloat()
                            if (!change.pressed || change.isConsumed || !inBounds) {
                                if (!change.pressed) {
                                    change.consume()
                                }
                                break
                            }
                            change.consume()
                        }
                    } finally {
                        latestOnRelease(direction)
                    }
                }
            }
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isPressed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun KeepTargetCenteredRow(
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val extColors = LocalOliveExtendedColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = stringResource(Res.string.label_keep_target_centered),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_ROW_TEXT_ALPHA)
                }
            )
            Text(
                text = stringResource(Res.string.label_keep_target_centered_desc),
                style = MaterialTheme.typography.bodySmall,
                color = extColors.secondaryText
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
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
private fun MountNoticeBanner(notice: String) {
    val extColors = LocalOliveExtendedColors.current
    val shape = RoundedCornerShape(8.dp)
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
