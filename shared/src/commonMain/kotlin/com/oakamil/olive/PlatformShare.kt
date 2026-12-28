// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.runtime.Composable

const val MAX_IMPORT_FILE_BYTES = 5 * 1024 * 1024

enum class FilePickError {
    READ_FAILED,
    TOO_LARGE
}

private val WIN1252_80_9F = charArrayOf(
    '\u20AC', '\u0081', '\u201A', '\u0192', '\u201E', '\u2026', '\u2020', '\u2021',
    '\u02C6', '\u2030', '\u0160', '\u2039', '\u0152', '\u008D', '\u017D', '\u008F',
    '\u0090', '\u2018', '\u2019', '\u201C', '\u201D', '\u2022', '\u2013', '\u2014',
    '\u02DC', '\u2122', '\u0161', '\u203A', '\u0153', '\u009D', '\u017E', '\u0178'
)

fun decodeUtf8OrWindows1252(bytes: ByteArray): String =
    try {
        bytes.decodeToString(throwOnInvalidSequence = true)
    } catch (_: CharacterCodingException) {
        CharArray(bytes.size) { i ->
            val b = bytes[i].toInt() and 0xFF
            if (b in 0x80..0x9F) WIN1252_80_9F[b - 0x80] else b.toChar()
        }.concatToString()
    }

@Composable
expect fun rememberFileSharer(): suspend (fileName: String, mimeType: String, content: String) -> Unit

@Composable
expect fun rememberListFilePicker(
    onFilePicked: (fileName: String?, content: String) -> Unit,
    onError: (FilePickError) -> Unit
): () -> Unit
