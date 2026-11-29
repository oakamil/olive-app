// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

@Composable
actual fun rememberLocalNetworkPermissionRequester(): ((Boolean) -> Unit) -> Unit = remember {
    { onResult -> onResult(true) }
}
