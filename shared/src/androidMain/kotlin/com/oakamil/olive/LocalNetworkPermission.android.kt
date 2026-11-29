// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

private const val ANDROID_17_API_LEVEL = 37
private const val PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

@Composable
actual fun rememberLocalNetworkPermissionRequester(): ((Boolean) -> Unit) -> Unit {
    val context = LocalContext.current
    var pendingOnResult by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val callback = pendingOnResult
        pendingOnResult = null
        callback?.invoke(granted)
    }

    return remember(context, launcher) {
        { onResult ->
            if (Build.VERSION.SDK_INT < ANDROID_17_API_LEVEL ||
                ContextCompat.checkSelfPermission(context, PERMISSION_ACCESS_LOCAL_NETWORK) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                pendingOnResult = null
                onResult(true)
            } else if (pendingOnResult == null) {
                pendingOnResult = onResult
                try {
                    launcher.launch(PERMISSION_ACCESS_LOCAL_NETWORK)
                } catch (e: Exception) {
                    pendingOnResult = null
                    Log.w(
                        "LocalNetworkPermission",
                        "Failed to launch local network permission prompt: ${e.message}"
                    )
                    onResult(false)
                }
            }
        }
    }
}
