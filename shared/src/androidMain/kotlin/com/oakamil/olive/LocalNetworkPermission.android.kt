// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.PermissionChecker

@Composable
actual fun rememberLocalNetworkPermissionRequester(): ((Boolean) -> Unit) -> Unit {
    val context = LocalContext.current
    val pendingOnResult = remember { arrayOfNulls<(Boolean) -> Unit>(1) }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val callback = pendingOnResult[0]
        pendingOnResult[0] = null
        callback?.invoke(granted)
    }

    return remember(context, launcher) {
        { onResult ->
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) {
                pendingOnResult[0] = null
                onResult(true)
            } else {
                when (PermissionChecker.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_LOCAL_NETWORK
                )) {
                    PermissionChecker.PERMISSION_GRANTED -> {
                        pendingOnResult[0] = null
                        onResult(true)
                    }

                    PermissionChecker.PERMISSION_DENIED_APP_OP -> {
                        pendingOnResult[0] = null
                        onResult(false)
                    }

                    else -> if (pendingOnResult[0] == null) {
                        pendingOnResult[0] = onResult
                        try {
                            launcher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                        } catch (e: Exception) {
                            pendingOnResult[0] = null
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
    }
}
