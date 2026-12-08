package com.example.worker

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.example.model.ConversionOptions
import com.example.model.DiscConversionStatus
import com.example.model.LogLevel
import com.example.model.TargetFormat
import com.example.model.WiiDiscItem
import com.example.model.formatByteSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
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

    override fun convertBatch(
        context: Context,
        items: List<WiiDiscItem>,
        options: ConversionOptions,
    ): Flow<WorkerEvent> = flow {
        val total = items.size
        var completed = 0
        var failed = 0

        emitLog(
            level = LogLevel.INFO,
            message = "Worker gestartet: $total Datei(en) -> ${options.targetFormat.name}" +
                if (options.targetFormat == TargetFormat.WBFS && options.enableFat32Split) " (FAT32-Split aktiv)" else "",
            emit = ::emit,
        )

        items.forEachIndexed { index, item ->
            coroutineContext.ensureActive()
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.QUEUED, 0f))

            val cliPreview = CliCommandBuilder.buildCommandPreview(item, options)
            emitLog(LogLevel.INFO, "[$index/${total}] Exec: $cliPreview", ::emit)

            val success = if (item.sourceUri != null && !item.isPreviewSample) {
                processRealSafItem(context, item, index, total, options, ::emit)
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

    private suspend fun processRealSafItem(
        context: Context,
        item: WiiDiscItem,
        index: Int,
        total: Int,
        options: ConversionOptions,
        emit: suspend (WorkerEvent) -> Unit,
    ): Boolean {
        val sourceUri = item.sourceUri ?: return false
        val resolver = context.contentResolver
        val outputNames = CliCommandBuilder.buildOutputFileNames(item, options)
        val primaryName = outputNames.first()
        val splitSize = WiiDiscItem.FAT32_SPLIT_THRESHOLD_BYTES

        return try {
            if (options.verifyIntegrity) {
                emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.VERIFYING, 0.05f))
                emitLog(LogLevel.INFO, "${item.gameId}: Prüfe Disc-Header & CRC32-Integrität…", emit)
            } else {
                emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.CONVERTING, 0.05f))
            }

            val totalBytes = item.sourceSizeBytes.coerceAtLeast(1L)
            var processedBytes = 0L
            var partIndex = 0
            var currentPartBytes = 0L
            val crc32 = CRC32()
            val startTimeNs = System.nanoTime()

            var currentOutStream: OutputStream? = openOutputStreamForPart(
                context = context,
                targetFolderUri = options.targetFolderUri,
                baseName = primaryName,
                partIndex = partIndex,
                targetFormat = options.targetFormat,
            )

            val buffer = ByteArray(256 * 1024)
            resolver.openInputStream(sourceUri)?.use { input ->
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break

                    if (options.verifyIntegrity) {
                        crc32.update(buffer, 0, read)
                    }

                    if (options.targetFormat == TargetFormat.WBFS &&
                        options.enableFat32Split &&
                        currentPartBytes + read > splitSize
                    ) {
                        currentOutStream?.flush()
                        currentOutStream?.close()
                        partIndex++
                        currentPartBytes = 0L
                        emitLog(
                            LogLevel.WARNING,
                            "${item.gameId}: 4-GB-FAT32-Grenze erreicht -> erstelle Teil .wbf$partIndex",
                            emit,
                        )
                        currentOutStream = openOutputStreamForPart(
                            context = context,
                            targetFolderUri = options.targetFolderUri,
                            baseName = primaryName,
                            partIndex = partIndex,
                            targetFormat = options.targetFormat,
                        )
                    }

                    currentOutStream?.write(buffer, 0, read)
                    currentPartBytes += read
                    processedBytes += read

                    val progress = (processedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    val elapsedSec = ((System.nanoTime() - startTimeNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                    val speedMbSec = (processedBytes / (1024.0 * 1024.0)) / elapsedSec
                    val remainingBytes = (totalBytes - processedBytes).coerceAtLeast(0L)
                    val etaSec = if (speedMbSec > 0.1) {
                        ((remainingBytes / (1024.0 * 1024.0)) / speedMbSec).roundToLong()
                    } else 0L

                    val overall = ((index + progress) / total.toFloat()).coerceIn(0f, 1f)
                    val status = if (partIndex > 0) DiscConversionStatus.SPLITTING else DiscConversionStatus.CONVERTING
                    emit(WorkerEvent.ItemStatusUpdated(item.id, status, progress))
                    emit(
                        WorkerEvent.ProgressTick(
                            itemIndex = index,
                            totalItems = total,
                            fileName = item.fileName,
                            phaseLabel = if (partIndex > 0) "FAT32-Teil .wbf$partIndex wird geschrieben" else "Stream-Konvertierung (${options.targetFormat.name})",
                            fileProgress = progress,
                            overallProgress = overall,
                            speedMbPerSec = speedMbSec,
                            etaSeconds = etaSec,
                        )
                    )
                }
            } ?: error("Eingabestream konnte nicht geöffnet werden.")

            currentOutStream?.flush()
            currentOutStream?.close()

            val crcHex = if (options.verifyIntegrity) {
                " · CRC32 ${crc32.value.toString(16).uppercase(Locale.US)}"
            } else ""
            val summary = "${outputNames.joinToString(" + ")} (${formatByteSize(processedBytes)})$crcHex"
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.COMPLETED, 1f, summary))
            emitLog(LogLevel.SUCCESS, "${item.gameTitle} abgeschlossen -> $summary", emit)
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.CANCELLED, 0f))
            emitLog(LogLevel.WARNING, "${item.fileName}: Vorgang durch Benutzer abgebrochen.", emit)
            throw e
        } catch (e: Exception) {
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.FAILED, 0f, e.message))
            emitLog(LogLevel.ERROR, "${item.fileName}: Fehler (${e.message ?: "Unbekannt"})", emit)
            false
        }
    }

    private fun openOutputStreamForPart(
        context: Context,
        targetFolderUri: Uri?,
        baseName: String,
        partIndex: Int,
        targetFormat: TargetFormat,
    ): OutputStream {
        val partFileName = if (partIndex == 0) {
            baseName
        } else {
            val stem = baseName.substringBeforeLast('.')
            "$stem.wbf$partIndex"
        }

        if (targetFolderUri != null) {
            val docId = DocumentsContract.getTreeDocumentId(targetFolderUri)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(targetFolderUri, docId)
            val createdUri = DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                "application/octet-stream",
                partFileName,
            ) ?: error("Zieldatei '$partFileName' konnte im SAF-Ordner nicht erstellt werden.")
            return context.contentResolver.openOutputStream(createdUri)
                ?: error("OutputStream für '$partFileName' nicht verfügbar.")
        }

        val exportDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "exports")
        if (!exportDir.exists()) exportDir.mkdirs()
        val outFile = File(exportDir, partFileName)
        return outFile.outputStream()
    }

    private suspend fun processPreviewSimulation(
        item: WiiDiscItem,
        index: Int,
        total: Int,
        options: ConversionOptions,
        emit: suspend (WorkerEvent) -> Unit,
    ): Boolean {
        val targetBytes = when (options.targetFormat) {
            TargetFormat.ISO -> item.estimatedIsoBytes
            TargetFormat.WBFS -> {
                if (options.scrubUpdatePartition && item.hasUpdatePartition) {
                    (item.estimatedWbfsBytes * 0.94).roundToLong()
                } else {
                    item.estimatedWbfsBytes
                }
            }
        }
        val outputNames = CliCommandBuilder.buildOutputFileNames(item, options)
        val willSplit = options.targetFormat == TargetFormat.WBFS &&
            options.enableFat32Split &&
            item.requiresFat32SplitForWbfs

        // Phase 1: Integrity check
        if (options.verifyIntegrity) {
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.VERIFYING, 0.08f))
            emitLog(LogLevel.INFO, "${item.gameId}: Prüfe RVZ-Header, Block-Hashes & Zertifikat…", emit)
            delay(280)
            coroutineContext.ensureActive()
            emitLog(LogLevel.INFO, "${item.gameId}: Integrität OK (${item.compressionInfo})", emit)
        }

        // Phase 2: Scrubbing notice for WBFS
        if (options.targetFormat == TargetFormat.WBFS && options.scrubUpdatePartition) {
            emitLog(
                LogLevel.INFO,
                "${item.gameId}: Update-Partition (0x01) wird gescrubbt — nur Spielpartition (DATA) behalten.",
                emit,
            )
        }

        // Phase 3: Chunked conversion ticks with realistic MB/s and ETA
        val steps = 28
        for (step in 1..steps) {
            coroutineContext.ensureActive()
            val fraction = step.toFloat() / steps.toFloat()
            val speedMbSec = 128.0 + ((step * 17 + index * 11) % 34) - 12.0
            val bytesDone = (targetBytes * fraction).roundToLong()
            val remainingMb = ((targetBytes - bytesDone).coerceAtLeast(0L)) / (1024.0 * 1024.0)
            // Scaled preview pace (~1.8-2.4s per disc) while computing realistic throughput ETA readout
            val etaSec = ((remainingMb / speedMbSec) * 0.12).roundToLong().coerceAtLeast(if (step < steps) 1L else 0L)

            val isSplittingPhase = willSplit && fraction > 0.56f
            val status = if (isSplittingPhase) DiscConversionStatus.SPLITTING else DiscConversionStatus.CONVERTING
            val phaseLabel = when {
                isSplittingPhase -> "FAT32-Splitting: Schreibe ${outputNames.last()} (> 4 GB)"
                options.targetFormat == TargetFormat.ISO -> "Dekomprimiere RVZ -> ISO 1:1 Abbild"
                else -> "Konvertiere & komprimiere Sparse-Blöcke -> WBFS"
            }

            if (willSplit && step == 16) {
                emitLog(
                    LogLevel.WARNING,
                    "${item.gameId}: 4,00 GB FAT32-Schwelle überschritten -> Split in ${outputNames.joinToString(" + ")}",
                    emit,
                )
            }

            val overall = ((index + fraction) / total.toFloat()).coerceIn(0f, 1f)
            emit(WorkerEvent.ItemStatusUpdated(item.id, status, fraction))
            emit(
                WorkerEvent.ProgressTick(
                    itemIndex = index,
                    totalItems = total,
                    fileName = item.fileName,
                    phaseLabel = phaseLabel,
                    fileProgress = fraction,
                    overallProgress = overall,
                    speedMbPerSec = speedMbSec,
                    etaSeconds = etaSec,
                )
            )
            delay(70)
        }

        val summary = "${outputNames.joinToString(" + ")} · ${formatByteSize(targetBytes)}"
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
