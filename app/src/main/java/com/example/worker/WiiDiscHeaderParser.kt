package com.example.worker

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.model.DiscRegion
import com.example.model.WiiDiscItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.roundToLong

object WiiDiscHeaderParser {

    private const val HEADER_READ_BYTES = 512
    private val RVZ_MAGIC = byteArrayOf('R'.code.toByte(), 'V'.code.toByte(), 'Z'.code.toByte(), 0x01)
    private val WIA_MAGIC = byteArrayOf('W'.code.toByte(), 'I'.code.toByte(), 'A'.code.toByte(), 0x01)
    private val WBFS_MAGIC = byteArrayOf('W'.code.toByte(), 'B'.code.toByte(), 'F'.code.toByte(), 'S'.code.toByte())

    suspend fun parseUri(context: Context, uri: Uri): WiiDiscItem? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val (displayName, reportedSize) = queryDisplayNameAndSize(resolver, uri)
        val safeName = displayName.ifBlank { uri.lastPathSegment ?: "disc_image.rvz" }

        val headerBytes = ByteArray(HEADER_READ_BYTES)
        var bytesRead = 0
        runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                while (bytesRead < HEADER_READ_BYTES) {
                    val count = stream.read(headerBytes, bytesRead, HEADER_READ_BYTES - bytesRead)
                    if (count <= 0) break
                    bytesRead += count
                }
            }
        }

        val parsed = inspectHeaderBytes(
            bytes = headerBytes,
            bytesRead = bytesRead,
            fileName = safeName,
            fileSize = reportedSize.coerceAtLeast(bytesRead.toLong()),
        )

        parsed.copy(
            id = UUID.randomUUID().toString(),
            sourceUri = uri,
            isPreviewSample = false,
        )
    }

    suspend fun scanFolderTree(context: Context, treeUri: Uri): List<WiiDiscItem> =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                ?: return@withContext emptyList()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)

            val discoveredUris = mutableListOf<Uri>()
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )

            runCatching {
                resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    while (cursor.moveToNext()) {
                        val docId = cursor.getString(idCol)
                        val name = cursor.getString(nameCol) ?: ""
                        val mime = cursor.getString(mimeCol) ?: ""
                        if (mime != DocumentsContract.Document.MIME_TYPE_DIR && isSupportedDiscFile(name)) {
                            discoveredUris.add(
                                DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            )
                        }
                    }
                }
            }

            discoveredUris.mapNotNull { parseUri(context, it) }
        }

    fun resolveFolderDisplayName(context: Context, treeUri: Uri): String {
        val resolver = context.contentResolver
        val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (treeDocId != null) {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
            runCatching {
                resolver.query(
                    docUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(0)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return treeUri.lastPathSegment?.substringAfterLast(':') ?: "Ausgewählter Ordner"
    }

    fun isSupportedDiscFile(fileName: String): Boolean {
        val lower = fileName.lowercase()
        return lower.endsWith(".rvz") || lower.endsWith(".wia") || lower.endsWith(".iso") || lower.endsWith(".wbfs")
    }

    internal fun inspectHeaderBytes(
        bytes: ByteArray,
        bytesRead: Int,
        fileName: String,
        fileSize: Long,
    ): WiiDiscItem {
        val isRvz = bytesRead >= 4 && bytes.copyOfRange(0, 4).contentEquals(RVZ_MAGIC)
        val isWia = bytesRead >= 4 && bytes.copyOfRange(0, 4).contentEquals(WIA_MAGIC)
        val isWbfs = bytesRead >= 4 && bytes.copyOfRange(0, 4).contentEquals(WBFS_MAGIC)
        val hasRawWiiMagic = bytesRead >= 0x1C &&
            bytes[0x18] == 0x5D.toByte() &&
            bytes[0x19] == 0x1C.toByte() &&
            bytes[0x1A] == 0x9E.toByte() &&
            bytes[0x1B] == 0xA3.toByte()

        var extractedGameId: String? = null
        var extractedTitle: String? = null
        var compressionInfo = when {
            isRvz -> "RVZ · Zstandard · 128 KiB Block"
            isWia -> "WIA · Komprimiertes Wii-Archiv"
            isWbfs -> "WBFS · Sparse Wii Backup"
            hasRawWiiMagic -> "ISO · Unkomprimiert (1:1)"
            else -> inferFormatLabel(fileName)
        }
        var estimatedIso = WiiDiscItem.WII_SINGLE_LAYER_ISO_BYTES

        if (isRvz || isWia) {
            // Exact Dolphin WIA/RVZ layout:
            // wia_file_head_t (0x48 bytes): iso_file_size at 0x24 (u64 BE)
            // wia_disc_t (starts at 0x48): compression at 0x4C (u32), chunk_size at 0x54 (u32),
            // dhead (first 0x80 bytes of Wii disc) starts at 0x58 -> Game ID at 0x58, Title at 0x78
            if (bytesRead >= 0x30) {
                val isoFileSize = ByteBuffer.wrap(bytes, 0x24, 8).order(ByteOrder.BIG_ENDIAN).long
                if (isoFileSize in 1_000_000_000L..10_000_000_000L) {
                    estimatedIso = isoFileSize
                }
            }
            if (bytesRead >= 0xB8) {
                val candidateId = readAscii(bytes, 0x58, 6)
                if (isValidGameId(candidateId)) {
                    extractedGameId = candidateId
                }
                val candidateTitle = readNullTerminatedAscii(bytes, 0x78, 64)
                if (candidateTitle.length >= 2) {
                    extractedTitle = candidateTitle
                }
            }
            if (isRvz && bytesRead >= 0x58) {
                val compType = ByteBuffer.wrap(bytes, 0x4C, 4).order(ByteOrder.BIG_ENDIAN).int
                val compName = when (compType) {
                    0 -> "Keine"
                    1 -> "Purge"
                    2 -> "Bzip2"
                    3 -> "LZMA"
                    4 -> "LZMA2"
                    5 -> "Zstandard"
                    else -> "RVZ-Codec #$compType"
                }
                compressionInfo = "RVZ · $compName · Verifiziert"
            }
        } else if (hasRawWiiMagic && bytesRead >= 0x60) {
            val candidateId = readAscii(bytes, 0x00, 6)
            if (isValidGameId(candidateId)) extractedGameId = candidateId
            val candidateTitle = readNullTerminatedAscii(bytes, 0x20, 64)
            if (candidateTitle.length >= 2) extractedTitle = candidateTitle
        } else if (isWbfs && bytesRead >= 0x260) {
            // Standard WBFS disc header starts at sector offset 0x200
            val candidateId = readAscii(bytes, 0x200, 6)
            if (isValidGameId(candidateId)) extractedGameId = candidateId
        }

        val fallbackId = extractGameIdFromFilename(fileName)
        val finalGameId = extractedGameId ?: fallbackId ?: generateStableIdFromName(fileName)
        val finalTitle = extractedTitle ?: cleanTitleFromFilename(fileName)
        val region = inferRegionFromGameId(finalGameId)
        val isDualLayer = estimatedIso > 5_000_000_000L || fileSize > 4_800_000_000L
        if (isDualLayer && estimatedIso == WiiDiscItem.WII_SINGLE_LAYER_ISO_BYTES) {
            estimatedIso = WiiDiscItem.WII_DUAL_LAYER_ISO_BYTES
        }
        val estimatedWbfs = (fileSize * 1.08).roundToLong()
            .coerceAtLeast(1_000_000L)
            .coerceAtMost(estimatedIso)

        return WiiDiscItem(
            id = UUID.randomUUID().toString(),
            fileName = fileName,
            gameTitle = finalTitle,
            gameId = finalGameId,
            region = region,
            sourceSizeBytes = fileSize,
            estimatedIsoBytes = estimatedIso,
            estimatedWbfsBytes = estimatedWbfs,
            isDualLayer = isDualLayer,
            hasUpdatePartition = true,
            compressionInfo = compressionInfo,
        )
    }

    private fun queryDisplayNameAndSize(resolver: ContentResolver, uri: Uri): Pair<String, Long> {
        var name = ""
        var size = 0L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: ""
                        if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
                    }
                }
        }
        return name to size
    }

    private fun inferFormatLabel(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".rvz") -> "RVZ · Zstandard · 128 KiB"
            lower.endsWith(".wia") -> "WIA · Komprimiertes Archiv"
            lower.endsWith(".wbfs") -> "WBFS · Sparse Backup"
            lower.endsWith(".iso") -> "ISO · 1:1 Abbild"
            else -> "Wii Disc-Image"
        }
    }

    private fun readAscii(bytes: ByteArray, offset: Int, length: Int): String {
        if (offset + length > bytes.size) return ""
        return bytes.copyOfRange(offset, offset + length)
            .map { b ->
                val c = b.toInt() and 0xFF
                if (c in 32..126) c.toChar() else '?'
            }
            .joinToString("")
    }

    private fun readNullTerminatedAscii(bytes: ByteArray, offset: Int, maxLen: Int): String {
        val sb = StringBuilder()
        val end = (offset + maxLen).coerceAtMost(bytes.size)
        for (i in offset until end) {
            val c = bytes[i].toInt() and 0xFF
            if (c == 0) break
            if (c in 32..126) sb.append(c.toChar())
        }
        return sb.toString().trim()
    }

    private fun isValidGameId(id: String): Boolean {
        if (id.length != 6) return false
        return id.all { it.isUpperCase() || it.isDigit() }
    }

    private fun extractGameIdFromFilename(fileName: String): String? {
        val match = Regex("""\[([A-Z0-9]{6})]""").find(fileName.uppercase())
        return match?.groupValues?.getOrNull(1)
    }

    private fun generateStableIdFromName(fileName: String): String {
        val letters = fileName.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
        return if (letters.length >= 6) {
            "R${letters.substring(0, 2)}P${letters.substring(2, 4)}"
        } else {
            "RMCP01"
        }
    }

    private fun cleanTitleFromFilename(fileName: String): String {
        return fileName
            .substringBeforeLast('.')
            .replace(Regex("""\s*\[[A-Za-z0-9]{6}]"""), "")
            .replace(Regex("""\s*\([^)]*\)"""), "")
            .replace('_', ' ')
            .trim()
            .ifBlank { fileName }
    }

    fun inferRegionFromGameId(gameId: String): DiscRegion {
        if (gameId.length < 4) return DiscRegion.REGION_FREE
        return when (gameId[3].uppercaseChar()) {
            'P', 'D', 'F', 'I', 'S', 'X', 'Y', 'Z' -> DiscRegion.PAL
            'E' -> DiscRegion.NTSC_U
            'J' -> DiscRegion.NTSC_J
            'K' -> DiscRegion.NTSC_K
            else -> DiscRegion.REGION_FREE
        }
    }
}

object PreviewDiscCatalog {
    fun loadSampleBatch(): List<WiiDiscItem> = listOf(
        WiiDiscItem(
            id = "sample_rmcp01",
            fileName = "Mario Kart Wii (Europe) [RMCP01].rvz",
            gameTitle = "Mario Kart Wii",
            gameId = "RMCP01",
            region = DiscRegion.PAL,
            sourceSizeBytes = 2_893_124_608L, // ~2.69 GB
            estimatedIsoBytes = WiiDiscItem.WII_SINGLE_LAYER_ISO_BYTES,
            estimatedWbfsBytes = 2_984_427_520L, // ~2.78 GB
            isPreviewSample = true,
            isDualLayer = false,
            hasUpdatePartition = true,
            compressionInfo = "RVZ · Zstandard (Lv. 5) · 128 KiB",
        ),
        WiiDiscItem(
            id = "sample_rmgp01",
            fileName = "Super Mario Galaxy (Europe) [RMGP01].rvz",
            gameTitle = "Super Mario Galaxy",
            gameId = "RMGP01",
            region = DiscRegion.PAL,
            sourceSizeBytes = 3_468_697_600L, // ~3.23 GB
            estimatedIsoBytes = WiiDiscItem.WII_SINGLE_LAYER_ISO_BYTES,
            estimatedWbfsBytes = 3_571_974_144L, // ~3.33 GB
            isPreviewSample = true,
            isDualLayer = false,
            hasUpdatePartition = true,
            compressionInfo = "RVZ · Zstandard (Lv. 5) · 128 KiB",
        ),
        WiiDiscItem(
            id = "sample_rzdp01",
            fileName = "The Legend of Zelda - Twilight Princess [RZDP01].rvz",
            gameTitle = "The Legend of Zelda: Twilight Princess",
            gameId = "RZDP01",
            region = DiscRegion.PAL,
            sourceSizeBytes = 1_194_328_064L, // ~1.11 GB
            estimatedIsoBytes = WiiDiscItem.WII_SINGLE_LAYER_ISO_BYTES,
            estimatedWbfsBytes = 1_235_222_528L, // ~1.15 GB
            isPreviewSample = true,
            isDualLayer = false,
            hasUpdatePartition = true,
            compressionInfo = "RVZ · Zstandard (Lv. 5) · 128 KiB",
        ),
        WiiDiscItem(
            id = "sample_rsbp01",
            fileName = "Super Smash Bros. Brawl (Europe) [RSBP01].rvz",
            gameTitle = "Super Smash Bros. Brawl",
            gameId = "RSBP01",
            region = DiscRegion.PAL,
            sourceSizeBytes = 6_982_459_392L, // ~6.50 GB Dual-Layer
            estimatedIsoBytes = WiiDiscItem.WII_DUAL_LAYER_ISO_BYTES,
            estimatedWbfsBytes = 7_310_131_200L, // ~6.81 GB (>4 GB FAT32 split!)
            isPreviewSample = true,
            isDualLayer = true,
            hasUpdatePartition = true,
            compressionInfo = "RVZ · Dual-Layer · Zstandard (Lv. 5)",
        ),
        WiiDiscItem(
            id = "sample_r3me01",
            fileName = "Metroid Prime Trilogy (USA) [R3ME01].rvz",
            gameTitle = "Metroid Prime: Trilogy",
            gameId = "R3ME01",
            region = DiscRegion.NTSC_U,
            sourceSizeBytes = 7_451_828_224L, // ~6.94 GB Dual-Layer
            estimatedIsoBytes = WiiDiscItem.WII_DUAL_LAYER_ISO_BYTES,
            estimatedWbfsBytes = 7_795_113_984L, // ~7.26 GB (>4 GB FAT32 split!)
            isPreviewSample = true,
            isDualLayer = true,
            hasUpdatePartition = true,
            compressionInfo = "RVZ · Dual-Layer · Zstandard (Lv. 5)",
        ),
    )
}
