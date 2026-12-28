// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import android.content.ClipData
import android.content.Intent
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

private const val EXPORT_RETENTION_MS = 60L * 60L * 1000L

private data class PickedImportFile(val name: String?, val content: String)

@Composable
actual fun rememberFileSharer(): suspend (fileName: String, mimeType: String, content: String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { fileName, mimeType, content ->
            val safeName = File(fileName).name
                .takeUnless { it.isBlank() || it == "." || it == ".." }
                ?: "export.csv"
            var runDir: File? = null
            try {
                val uri = withContext(Dispatchers.IO) {
                    val exportRoot = File(context.cacheDir, "exports").apply { mkdirs() }
                    val cutoff = System.currentTimeMillis() - EXPORT_RETENTION_MS
                    exportRoot.listFiles()?.forEach { child ->
                        if (child.lastModified() < cutoff) {
                            child.deleteRecursively()
                        }
                    }
                    val dir = File(exportRoot, UUID.randomUUID().toString()).apply { mkdirs() }
                    runDir = dir
                    val outFile = File(dir, safeName)
                    outFile.writeText(content, Charsets.UTF_8)
                    FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        outFile
                    )
                }
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, safeName)
                    clipData = ClipData.newRawUri(safeName, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(shareIntent, safeName).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(chooser)
            } catch (e: CancellationException) {
                runDir?.deleteRecursively()
                throw e
            } catch (e: Exception) {
                runDir?.deleteRecursively()
                Log.e("AndroidPlatformShare", "Failed to share $safeName: ${e.message}")
            }
        }
    }
}

@Composable
actual fun rememberListFilePicker(
    onFilePicked: (fileName: String?, content: String) -> Unit,
    onError: (FilePickError) -> Unit
): () -> Unit {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val currentOnFilePicked by rememberUpdatedState(onFilePicked)
    val currentOnError by rememberUpdatedState(onError)

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val fileName = runCatching {
                        context.contentResolver.query(
                            uri,
                            arrayOf(OpenableColumns.DISPLAY_NAME),
                            null,
                            null,
                            null
                        )?.use { c ->
                            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                        }
                    }.getOrNull()?.takeIf { it.isNotBlank() }
                        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { seg ->
                            seg.isNotBlank() && (
                                    uri.scheme == "file" ||
                                            seg.endsWith(".skylist", ignoreCase = true) ||
                                            seg.endsWith(".csv", ignoreCase = true) ||
                                            seg.endsWith(".txt", ignoreCase = true)
                                    )
                        }

                    val stream = context.contentResolver.openInputStream(uri)
                        ?: return@withContext null
                    stream.use { input ->
                        val buffer = ByteArray(8192)
                        val out = ByteArrayOutputStream()
                        var total = 0
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > MAX_IMPORT_FILE_BYTES) {
                                return@withContext FilePickError.TOO_LARGE
                            }
                            out.write(buffer, 0, read)
                        }
                        PickedImportFile(fileName, decodeUtf8OrWindows1252(out.toByteArray()))
                    }
                }
                when (result) {
                    is PickedImportFile -> currentOnFilePicked(result.name, result.content)
                    is FilePickError -> currentOnError(result)
                    else -> currentOnError(FilePickError.READ_FAILED)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("AndroidPlatformShare", "Failed to read imported file: ${e.message}")
                currentOnError(FilePickError.READ_FAILED)
            }
        }
    }

    return remember(launcher) {
        {
            try {
                launcher.launch(arrayOf("*/*"))
            } catch (e: Exception) {
                Log.e("AndroidPlatformShare", "Failed to launch file picker: ${e.message}")
                currentOnError(FilePickError.READ_FAILED)
            }
        }
    }
}
