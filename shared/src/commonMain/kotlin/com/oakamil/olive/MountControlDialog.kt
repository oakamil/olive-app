// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

private enum class MountInputField { HOST, PORT }

@Composable
private fun supportedMountName(mount: SupportedMount): String = when (mount) {
    SupportedMount.IOPTRON_WIFI -> stringResource(Res.string.mount_ioptron_wifi)
}

@Composable
private fun supportedMountDescription(mount: SupportedMount): String = when (mount) {
    SupportedMount.IOPTRON_WIFI -> stringResource(Res.string.mount_ioptron_wifi_desc)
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

    var selectedMount by remember {
        mutableStateOf(SupportedMount.fromId(settingsManager.mountType))
    }
    var hostValue by remember {
        mutableStateOf(textFieldValueAtEnd(settingsManager.mountHost))
    }
    var portValue by remember {
        mutableStateOf(textFieldValueAtEnd(settingsManager.mountPort.toString()))
    }
    var closedLoopDraft by remember {
        mutableStateOf(viewModel.activeMountClosedLoopGoto)
    }
    var activeField by remember { mutableStateOf<MountInputField?>(null) }

    val applyMountDefaults: (SupportedMount) -> Unit = { mount ->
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
    LaunchedEffect(isMountActive, viewModel.activeMountClosedLoopGoto) {
        if (isMountActive) {
            closedLoopDraft = viewModel.activeMountClosedLoopGoto
        }
    }

    val validHost = validateMountHost(hostValue.text)
    val validPort = validateMountPort(portValue.text)
    val endpointValid = validHost != null && validPort != null

    Dialog(
        onDismissRequest = handleDismissOrHideKeyboard,
        properties = fullScreenDialogProperties(dismissOnClickOutside = false)
    ) {
        val dialogShape = RoundedCornerShape(16.dp)

        val cardContent: @Composable (Modifier) -> Unit = { cardModifier ->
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
                        title = stringResource(Res.string.title_mount_control),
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
                                                    applyMountDefaults(mount)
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
                                        onClick = { applyMountDefaults(selectedMount) }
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

                            ClosedLoopGotoRow(
                                checked = closedLoopDraft,
                                enabled = true,
                                onCheckedChange = { closedLoopDraft = it }
                            )

                            stats.mountNotice?.let { notice ->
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

                            ClosedLoopGotoRow(
                                checked = viewModel.activeMountClosedLoopGoto,
                                enabled = !mountState.isConnecting && !mountState.isSlewActive,
                                onCheckedChange = { viewModel.updateMountClosedLoopGoto(it) }
                            )

                            Text(
                                text = stringResource(Res.string.label_mount_goto_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = extColors.secondaryText
                            )
                        }
                    }

                    HorizontalDivider(color = extColors.subtleBorder)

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
                                    hideKeyboard()
                                    viewModel.connectMount(
                                        mount = selectedMount,
                                        host = host,
                                        port = port,
                                        closedLoopGoto = closedLoopDraft
                                    )
                                },
                                enabled = endpointValid && viewModel.isEngineRunning,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp)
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
                                    shape = RoundedCornerShape(8.dp)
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
                            OutlinedButton(
                                onClick = { viewModel.disconnectMount() },
                                border = BorderStroke(1.dp, extColors.subtleBorder),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = stringResource(Res.string.btn_disconnect),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        val keyboardPanel: @Composable (Boolean, Modifier) -> Unit = { isLandscape, kbModifier ->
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
        }

        ProvideScaledText {
            NightVisionKeyboardDialogLayout(
                showKeyboard = !isMountActive && activeField != null,
                landscapeKeyboardOnRight = viewModel.landscapeKeyboardOnRight,
                maxCardWidth = 440.dp,
                onScrimClick = handleDismissOrHideKeyboard,
                cardContent = cardContent,
                keyboardPanel = keyboardPanel
            )
        }
    }
}

@Composable
private fun ClosedLoopGotoRow(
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
                text = stringResource(Res.string.label_closed_loop_goto),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                }
            )
            Text(
                text = stringResource(Res.string.label_closed_loop_goto_desc),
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
