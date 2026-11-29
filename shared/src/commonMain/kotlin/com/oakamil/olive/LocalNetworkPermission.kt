// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.runtime.Composable

/**
 * Returns a requester that ensures local-network access permission is granted before opening
 * LAN mount sockets (e.g. `ACCESS_LOCAL_NETWORK` on Android 17+), invoking `onResult(true)`
 * when ready to connect or `onResult(false)` if denied.
 */
@Composable
expect fun rememberLocalNetworkPermissionRequester(): ((Boolean) -> Unit) -> Unit
