package com.example.worker

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.system.ErrnoException
import android.system.OsConstants
import com.example.data.OutputFolderPreferences
import com.example.model.ConversionOptions
import com.example.model.DiscConversionStatus
import com.example.model.LogLevel
import com.example.model.WiiDiscItem
import com.example.model.formatByteSize
import com.example.worker.codec.FileChannelSeekableSource
import com.example.worker.codec.RvzWiaDecoder
import com.example.worker.codec.SeekableByteSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToLong

sealed interface WorkerEvent {
    data class ItemStatusUpdated(
        val itemId: String,
        val status: DiscConversionStatus,
        val progress: Float,
        val outputSummary: String? = null,
    ) : WorkerEvent

    data class ProgressTick(
        val itemIndex: Int,
        val totalItems: Int,
        val fileName: String,
        val phaseLabel: String,
        val fileProgress: Float,
        val overallProgress: Float,
        val speedMbPerSec: Double,
        val etaSeconds: Long,
    ) : WorkerEvent

    data class LogEmitted(
        val level: LogLevel,
        val timestamp: String,
        val message: String,
    ) : WorkerEvent

    data class BatchFinished(
        val completedCount: Int,
        val failedCount: Int,
    ) : WorkerEvent
}

interface DiscConverterEngine {
    fun convertBatch(
        context: Context,
        items: List<WiiDiscItem>,
        options: ConversionOptions,
    ): Flow<WorkerEvent>
}

class DiscConversionWorker : DiscConverterEngine {

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.GERMANY)
    private var lastProgressEmitNs = 0L

    override fun convertBatch(
        context: Context,
        items: List<WiiDiscItem>,
        options: ConversionOptions,
    ): Flow<WorkerEvent> = flow {
        val total = items.size
        var completed = 0
        var failed = 0

        val pathInfo = options.targetFolderPath.ifBlank { options.targetFolderLabel }
        emitLog(
            level = LogLevel.INFO,
            message = "ISO-Konverter gestartet: $total Datei(en) -> $pathInfo",
            emit = ::emit,
        )

        items.forEachIndexed { index, item ->
            coroutineContext.ensureActive()
            lastProgressEmitNs = 0L
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.QUEUED, 0f))

            val cliPreview = CliCommandBuilder.buildCommandPreview(item, options)
            emitLog(LogLevel.INFO, "[${index + 1}/${total}] Pipeline: $cliPreview", ::emit)

            val success = if (item.sourceUri != null && !item.isPreviewSample) {
                processRealDiscFile(context, item, index, total, options, ::emit)
            } else {
                processPreviewSimulation(item, index, total, options, ::emit)
            }

            if (success) {
                completed++
            } else {
                failed++
            }
        }

        emitLog(
            level = if (failed == 0) LogLevel.SUCCESS else LogLevel.WARNING,
            message = "Stapelverarbeitung beendet: $completed erfolgreich, $failed fehlgeschlagen.",
            emit = ::emit,
        )
        emit(WorkerEvent.BatchFinished(completedCount = completed, failedCount = failed))
    }.flowOn(Dispatchers.IO)

    private enum class SourceContainerFormat {
        RVZ_OR_WIA,
        WII_ISO,
        GAMECUBE_ISO,
        UNKNOWN,
    }

    private fun detectSourceFormat(source: SeekableByteSource): SourceContainerFormat {
        val head = source.readExactAt(0L, 0x20)
        if (head.size >= 4) {
            val isRvz = head[0] == 'R'.code.toByte() && head[1] == 'V'.code.toByte() && head[2] == 'Z'.code.toByte() && head[3] == 0x01.toByte()
            val isWia = head[0] == 'W'.code.toByte() && head[1] == 'I'.code.toByte() && head[2] == 'A'.code.toByte() && head[3] == 0x01.toByte()
            if (isRvz || isWia) return SourceContainerFormat.RVZ_OR_WIA
        }
        if (head.size >= 0x1C &&
            head[0x18] == 0x5D.toByte() &&
            head[0x19] == 0x1C.toByte() &&
            head[0x1A] == 0x9E.toByte() &&
            head[0x1B] == 0xA3.toByte()
        ) {
            return SourceContainerFormat.WII_ISO
        }
        if (head.size >= 0x20 &&
            head[0x1C] == 0xC2.toByte() &&
            head[0x1D] == 0x33.toByte() &&
            head[0x1E] == 0x9F.toByte() &&
            head[0x1F] == 0x3D.toByte()
        ) {
            return SourceContainerFormat.GAMECUBE_ISO
        }
        return SourceContainerFormat.UNKNOWN
    }

    private suspend fun processRealDiscFile(
        context: Context,
        item: WiiDiscItem,
        index: Int,
        total: Int,
        options: ConversionOptions,
        emit: suspend (WorkerEvent) -> Unit,
    ): Boolean {
        val sourceUri = item.sourceUri ?: return false
        val primaryName = CliCommandBuilder.buildOutputFileNames(item, options).first()

        return try {
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.VERIFYING, 0.02f))
            emitLog(LogLevel.INFO, "${item.gameId}: Öffne Eingabe-Container via FileChannel…", emit)

            FileChannelSeekableSource.openUri(context, sourceUri).use { source ->
                val format = detectSourceFormat(source)
                emitLog(LogLevel.INFO, "${item.gameId}: Erkanntes Quellformat: ${format.name} (${formatByteSize(source.size)})", emit)

                when (format) {
                    SourceContainerFormat.RVZ_OR_WIA -> {
                        convertRvzOrWiaToIso(
                            context = context,
                            source = source,
                            item = item,
                            primaryName = primaryName,
                            index = index,
                            total = total,
                            options = options,
                            emit = emit,
                        )
                    }

                    SourceContainerFormat.WII_ISO,
                    SourceContainerFormat.GAMECUBE_ISO -> {
                        convertRawIso(
                            context = context,
                            source = source,
                            item = item,
                            primaryName = primaryName,
                            index = index,
                            total = total,
                            options = options,
                            emit = emit,
                        )
                    }

                    SourceContainerFormat.UNKNOWN -> {
                        error("Unbekanntes Disc-Image-Format (erwartet RVZ, WIA, Wii-ISO oder GameCube-ISO).")
                    }
                }
            }
            true
        } catch (e: CancellationException) {
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.CANCELLED, 0f))
            emitLog(LogLevel.WARNING, "${item.fileName}: Vorgang durch Benutzer abgebrochen (halbfertige Ausgabedatei bereinigt).", emit)
            throw e
        } catch (e: Exception) {
            val detail = formatFriendlyErrorMessage(e)
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.FAILED, 0f, detail))
            emitLog(LogLevel.ERROR, "${item.fileName}: Konvertierungsfehler ($detail)", emit)
            false
        }
    }

    private fun formatFriendlyErrorMessage(error: Throwable): String {
        var current: Throwable? = error
        while (current != null) {
            if (current is ErrnoException && current.errno == OsConstants.EFBIG) {
                return "FAT32 4-GB-Limit erreicht (EFBIG): Die ISO-Datei ist größer als 4 GB. Bitte internen Gerätespeicher oder ein exFAT-Laufwerk als Zielordner verwenden."
            }
            val msgLower = current.message?.lowercase(Locale.US).orEmpty()
            if (current is IOException && (
                    msgLower.contains("efbig") ||
                        msgLower.contains("file too large") ||
                        msgLower.contains("exceeds maximum file size")
                    )
            ) {
                return "FAT32 4-GB-Limit erreicht: Die Zielpartition unterstützt keine Dateien über 4 GB. Bitte internen Speicher oder exFAT nutzen."
            }
            current = current.cause
        }
        return error.message?.takeIf { it.isNotBlank() } ?: error::class.java.simpleName
    }

    private suspend fun convertRvzOrWiaToIso(
        context: Context,
        source: SeekableByteSource,
        item: WiiDiscItem,
        primaryName: String,
        index: Int,
        total: Int,
        options: ConversionOptions,
        emit: suspend (WorkerEvent) -> Unit,
    ) {
        val decoder = RvzWiaDecoder(source)
        val meta = decoder.readAndVerifyArchive(verifyHashes = options.verifyIntegrity)
        if (options.verifyIntegrity) {
            if (!meta.headerIntegrityVerified) {
                error("SHA-1 Header-Verifizierung fehlgeschlagen! Datei ist möglicherweise beschädigt.")
            }
            emitLog(
                LogLevel.INFO,
                "${item.gameId}: SHA-1 Integrität OK (${meta.discHeader.compression.label}, Chunk=${meta.discHeader.chunkSize / 1024} KiB, Partitionen=${meta.partitions.size})",
                emit,
            )
        }

        val isoSize = meta.fileHeader.isoFileSize
        val startNs = System.nanoTime()
        val crc32 = CRC32()
        var writtenBytes = 0L
        val outName = "${primaryName.substringBeforeLast('.')}.iso"

        openOutputTarget(context, options, outName).use { target ->
            val out = target.stream
            decoder.streamDiscAsIso(meta) { _, bytes, len ->
                coroutineContext.ensureActive()
                out.write(bytes, 0, len)
                if (options.verifyIntegrity) crc32.update(bytes, 0, len)
                writtenBytes += len
                emitProgress(
                    item = item,
                    index = index,
                    total = total,
                    bytesDone = writtenBytes,
                    bytesTotal = isoSize,
                    startNs = startNs,
                    phaseLabel = "Dekomprimiere ${meta.discHeader.compression.label} -> ISO",
                    emit = emit,
                )
            }
            out.flush()
            target.committed = true
        }

        val crcSuffix = if (options.verifyIntegrity) " · CRC32 ${crc32.value.toString(16).uppercase(Locale.US)}" else ""
        val summary = "$outName (${formatByteSize(writtenBytes)})$crcSuffix"
        emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.COMPLETED, 1f, summary))
        emitLog(LogLevel.SUCCESS, "${item.gameTitle} -> $summary", emit)
    }

    private suspend fun convertRawIso(
        context: Context,
        source: SeekableByteSource,
        item: WiiDiscItem,
        primaryName: String,
        index: Int,
        total: Int,
        options: ConversionOptions,
        emit: suspend (WorkerEvent) -> Unit,
    ) {
        val isoSize = source.size
        val startNs = System.nanoTime()
        val outName = "${primaryName.substringBeforeLast('.')}.iso"
        val crc32 = CRC32()
        val buf = ByteArray(256 * 1024)
        var pos = 0L

        openOutputTarget(context, options, outName).use { target ->
            val out = target.stream
            while (pos < isoSize) {
                coroutineContext.ensureActive()
                val read = source.readAt(pos, buf, 0, buf.size)
                if (read <= 0) break
                out.write(buf, 0, read)
                if (options.verifyIntegrity) crc32.update(buf, 0, read)
                pos += read
                emitProgress(
                    item = item,
                    index = index,
                    total = total,
                    bytesDone = pos,
                    bytesTotal = isoSize,
                    startNs = startNs,
                    phaseLabel = "Kopiere & verifiziere ISO",
                    emit = emit,
                )
            }
            out.flush()
            target.committed = true
        }

        val crcSuffix = if (options.verifyIntegrity) " · CRC32 ${crc32.value.toString(16).uppercase(Locale.US)}" else ""
        val summary = "$outName (${formatByteSize(pos)})$crcSuffix"
        emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.COMPLETED, 1f, summary))
        emitLog(LogLevel.SUCCESS, "${item.gameTitle} -> $summary", emit)
    }

    private suspend fun emitProgress(
        item: WiiDiscItem,
        index: Int,
        total: Int,
        bytesDone: Long,
        bytesTotal: Long,
        startNs: Long,
        phaseLabel: String,
        emit: suspend (WorkerEvent) -> Unit,
    ) {
        val nowNs = System.nanoTime()
        val isTerminal = bytesDone >= bytesTotal
        if (!isTerminal && nowNs - lastProgressEmitNs < 120_000_000L) {
            return
        }
        lastProgressEmitNs = nowNs

        val progress = (bytesDone.toFloat() / bytesTotal.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
        val elapsedSec = ((nowNs - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
        val speedMbSec = (bytesDone / (1024.0 * 1024.0)) / elapsedSec
        val remainingUnits = (bytesTotal - bytesDone).coerceAtLeast(0L)
        val etaSec = if (progress > 0.01f && remainingUnits > 0L) {
            ((elapsedSec / progress) * (1.0 - progress)).roundToLong()
        } else 0L

        val overall = ((index + progress) / total.toFloat()).coerceIn(0f, 1f)
        emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.CONVERTING, progress))
        emit(
            WorkerEvent.ProgressTick(
                itemIndex = index,
                totalItems = total,
                fileName = item.fileName,
                phaseLabel = phaseLabel,
                fileProgress = progress,
                overallProgress = overall,
                speedMbPerSec = speedMbSec,
                etaSeconds = etaSec,
            )
        )
    }

    private class OpenedOutputTarget(
        val stream: OutputStream,
        private val cleanupPartial: () -> Unit,
    ) : Closeable {
        var committed: Boolean = false

        override fun close() {
            var closeError: Throwable? = null
            try {
                stream.close()
            } catch (t: Throwable) {
                closeError = t
                throw t
            } finally {
                if (!committed || closeError != null) {
                    runCatching { cleanupPartial() }
                }
            }
        }
    }

    private fun openOutputTarget(
        context: Context,
        options: ConversionOptions,
        fileName: String,
    ): OpenedOutputTarget {
        val targetFolderUri = options.targetFolderUri
        if (targetFolderUri != null) {
            val resolver = context.contentResolver
            val parentDocUri = if (options.useAppSubfolder) {
                OutputFolderPreferences.ensureAppSubfolderDocumentUri(
                    context = context,
                    treeUri = targetFolderUri,
                    subfolderName = options.appSubfolderName,
                )
            } else {
                val docId = DocumentsContract.getTreeDocumentId(targetFolderUri)
                DocumentsContract.buildDocumentUriUsingTree(targetFolderUri, docId)
            }

            deleteExistingDocumentIfPresent(
                context = context,
                treeUri = targetFolderUri,
                parentDocUri = parentDocUri,
                fileName = fileName,
            )

            val createdUri = DocumentsContract.createDocument(
                resolver,
                parentDocUri,
                "application/octet-stream",
                fileName,
            ) ?: error("Zieldatei '$fileName' konnte im Zielordner nicht erstellt werden.")

            val rawOut = try {
                resolver.openOutputStream(createdUri, "wt")
                    ?: resolver.openOutputStream(createdUri)
                    ?: error("OutputStream für '$fileName' nicht verfügbar.")
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(resolver, createdUri) }
                throw e
            }

            return OpenedOutputTarget(
                stream = BufferedOutputStream(rawOut, 256 * 1024),
                cleanupPartial = {
                    runCatching { DocumentsContract.deleteDocument(resolver, createdUri) }
                },
            )
        }

        val dirName = if (options.useAppSubfolder) options.appSubfolderName else "exports"
        val exportDir = File(context.getExternalFilesDir(null) ?: context.filesDir, dirName)
        if (!exportDir.exists()) exportDir.mkdirs()
        val outFile = File(exportDir, fileName)
        if (outFile.exists()) {
            outFile.delete()
        }
        return OpenedOutputTarget(
            stream = BufferedOutputStream(outFile.outputStream(), 256 * 1024),
            cleanupPartial = {
                if (outFile.exists()) {
                    outFile.delete()
                }
            },
        )
    }

    private fun deleteExistingDocumentIfPresent(
        context: Context,
        treeUri: Uri,
        parentDocUri: Uri,
        fileName: String,
    ) {
        val resolver = context.contentResolver
        val parentDocId = runCatching { DocumentsContract.getDocumentId(parentDocUri) }.getOrNull() ?: return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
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
                    val mime = cursor.getString(mimeCol) ?: ""
                    val name = cursor.getString(nameCol) ?: ""
                    if (mime != DocumentsContract.Document.MIME_TYPE_DIR &&
                        name.equals(fileName, ignoreCase = true)
                    ) {
                        val existingId = cursor.getString(idCol)
                        val existingUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, existingId)
                        runCatching { DocumentsContract.deleteDocument(resolver, existingUri) }
                    }
                }
            }
        }
    }

    private suspend fun processPreviewSimulation(
        item: WiiDiscItem,
        index: Int,
        total: Int,
        options: ConversionOptions,
        emit: suspend (WorkerEvent) -> Unit,
    ): Boolean {
        val targetBytes = item.estimatedIsoBytes
        val outName = CliCommandBuilder.buildOutputFileNames(item, options).first()

        if (options.verifyIntegrity) {
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.VERIFYING, 0.08f))
            emitLog(LogLevel.INFO, "${item.gameId}: [Vorschau] Prüfe RVZ-Header, SHA-1 & Zertifikat…", emit)
            delay(250)
            coroutineContext.ensureActive()
            emitLog(LogLevel.INFO, "${item.gameId}: [Vorschau] Integrität OK (${item.compressionInfo})", emit)
        }

        val steps = 20
        for (step in 1..steps) {
            coroutineContext.ensureActive()
            val fraction = step.toFloat() / steps.toFloat()
            val speedMbSec = 148.0 + ((step * 17 + index * 11) % 30) - 10.0
            val bytesDone = (targetBytes * fraction).roundToLong()
            val remainingMb = ((targetBytes - bytesDone).coerceAtLeast(0L)) / (1024.0 * 1024.0)
            val etaSec = ((remainingMb / speedMbSec) * 0.10).roundToLong().coerceAtLeast(if (step < steps) 1L else 0L)

            val overall = ((index + fraction) / total.toFloat()).coerceIn(0f, 1f)
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.CONVERTING, fraction))
            emit(
                WorkerEvent.ProgressTick(
                    itemIndex = index,
                    totalItems = total,
                    fileName = item.fileName,
                    phaseLabel = "Dekomprimiere RVZ -> ISO 1:1 Abbild",
                    fileProgress = fraction,
                    overallProgress = overall,
                    speedMbPerSec = speedMbSec,
                    etaSeconds = etaSec,
                )
            )
            delay(65)
        }

        val summary = "$outName · ${formatByteSize(targetBytes)}"
        emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.COMPLETED, 1f, summary))
        emitLog(LogLevel.SUCCESS, "${item.gameTitle} [${item.gameId}] fertig -> $summary", emit)
        return true
    }

    private suspend fun emitLog(
        level: LogLevel,
        message: String,
        emit: suspend (WorkerEvent) -> Unit,
    ) {
        emit(
            WorkerEvent.LogEmitted(
                level = level,
                timestamp = timeFormat.format(Date()),
                message = message,
            )
        )
    }
}
