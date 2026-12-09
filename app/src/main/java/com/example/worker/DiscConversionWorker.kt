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
import com.example.worker.codec.FileChannelSeekableSource
import com.example.worker.codec.RvzWiaDecoder
import com.example.worker.codec.SeekableByteSource
import com.example.worker.codec.WbfsCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.BufferedOutputStream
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
            message = "Konverter gestartet: $total Datei(en) -> ${options.targetFormat.name}" +
                if (options.targetFormat == TargetFormat.WBFS && options.enableFat32Split) " (FAT32-Split aktiv)" else "",
            emit = ::emit,
        )

        items.forEachIndexed { index, item ->
            coroutineContext.ensureActive()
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
        WBFS,
        WII_ISO,
        UNKNOWN,
    }

    private fun detectSourceFormat(source: SeekableByteSource): SourceContainerFormat {
        val head = source.readExactAt(0L, 0x20)
        if (head.size >= 4) {
            val isRvz = head[0] == 'R'.code.toByte() && head[1] == 'V'.code.toByte() && head[2] == 'Z'.code.toByte() && head[3] == 0x01.toByte()
            val isWia = head[0] == 'W'.code.toByte() && head[1] == 'I'.code.toByte() && head[2] == 'A'.code.toByte() && head[3] == 0x01.toByte()
            if (isRvz || isWia) return SourceContainerFormat.RVZ_OR_WIA

            val isWbfs = head[0] == 'W'.code.toByte() && head[1] == 'B'.code.toByte() && head[2] == 'F'.code.toByte() && head[3] == 'S'.code.toByte()
            if (isWbfs) return SourceContainerFormat.WBFS
        }
        if (head.size >= 0x1C &&
            head[0x18] == 0x5D.toByte() &&
            head[0x19] == 0x1C.toByte() &&
            head[0x1A] == 0x9E.toByte() &&
            head[0x1B] == 0xA3.toByte()
        ) {
            return SourceContainerFormat.WII_ISO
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
        val outputNames = CliCommandBuilder.buildOutputFileNames(item, options)
        val primaryName = outputNames.first()

        return try {
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.VERIFYING, 0.02f))
            emitLog(LogLevel.INFO, "${item.gameId}: Öffne Eingabe-Container via FileChannel…", emit)

            FileChannelSeekableSource.openUri(context, sourceUri).use { source ->
                val format = detectSourceFormat(source)
                emitLog(LogLevel.INFO, "${item.gameId}: Erkanntes Quellformat: ${format.name} (${formatByteSize(source.size)})", emit)

                when (format) {
                    SourceContainerFormat.RVZ_OR_WIA -> {
                        convertRvzOrWia(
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

                    SourceContainerFormat.WII_ISO -> {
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

                    SourceContainerFormat.WBFS -> {
                        convertWbfsSource(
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
                        error("Unbekanntes Disc-Image-Format (erwartet RVZ, WIA, WBFS oder Wii-ISO).")
                    }
                }
            }
            true
        } catch (e: CancellationException) {
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.CANCELLED, 0f))
            emitLog(LogLevel.WARNING, "${item.fileName}: Vorgang durch Benutzer abgebrochen.", emit)
            throw e
        } catch (e: Exception) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.FAILED, 0f, detail))
            emitLog(LogLevel.ERROR, "${item.fileName}: Konvertierungsfehler ($detail)", emit)
            false
        }
    }

    private suspend fun convertRvzOrWia(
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

        when (options.targetFormat) {
            TargetFormat.ISO -> {
                val crc32 = CRC32()
                var writtenBytes = 0L
                val outName = "${primaryName.substringBeforeLast('.')}.iso"
                openOutputStreamForPart(context, options.targetFolderUri, outName, 0).use { out ->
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
                            status = DiscConversionStatus.CONVERTING,
                            emit = emit,
                        )
                    }
                    out.flush()
                }
                val crcSuffix = if (options.verifyIntegrity) " · CRC32 ${crc32.value.toString(16).uppercase(Locale.US)}" else ""
                val summary = "$outName (${formatByteSize(writtenBytes)})$crcSuffix"
                emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.COMPLETED, 1f, summary))
                emitLog(LogLevel.SUCCESS, "${item.gameTitle} -> $summary", emit)
            }

            TargetFormat.WBFS -> {
                val session = decoder.openSession(meta)
                val partitions = WbfsCodec.readWiiPartitionTable { off, len ->
                    decoder.readDiscBlock(meta, off, len, session)
                }
                val keptBlocks = WbfsCodec.computeKeptBlockIndices(
                    isoFileSize = isoSize,
                    partitions = partitions,
                    scrubUpdatePartition = options.scrubUpdatePartition,
                )
                if (options.scrubUpdatePartition) {
                    val skippedUpdates = partitions.count { it.type != 0 }
                    emitLog(
                        LogLevel.INFO,
                        "${item.gameId}: Partition-Scrubbing aktiv ($skippedUpdates Update/Channel-Partition(en) übersprungen, ${keptBlocks.size} WBFS-Blöcke behalten).",
                        emit,
                    )
                }

                val discHeader256 = decoder.readDiscBlock(meta, 0L, 0x100, session)
                val sink = SafSplitOutputSink(context, options.targetFolderUri, primaryName)
                var lastPartNotified = 0
                val result = sink.use {
                    WbfsCodec.writeWbfsContainer(
                        isoFileSize = isoSize,
                        discHeader256 = discHeader256,
                        keptBlockIndices = keptBlocks,
                        enableFat32Split = options.enableFat32Split,
                        verifyCrc32 = options.verifyIntegrity,
                        readBlock = { blockIdx, blockSize ->
                            coroutineContext.ensureActive()
                            val off = blockIdx.toLong() * blockSize
                            val len = minOf(blockSize.toLong(), isoSize - off).toInt().coerceAtLeast(0)
                            if (len == 0) ByteArray(blockSize) else decoder.readDiscBlock(meta, off, len, session)
                        },
                        sink = sink,
                        onProgress = { blocksDone, totalBlocks, partIdx, bytesWritten ->
                            if (partIdx > lastPartNotified) {
                                lastPartNotified = partIdx
                                emitLog(
                                    LogLevel.WARNING,
                                    "${item.gameId}: 4-GiB FAT32-Grenze erreicht -> schreibe Segment .wbf$partIdx",
                                    emit,
                                )
                            }
                            emitProgress(
                                item = item,
                                index = index,
                                total = total,
                                bytesDone = blocksDone.toLong(),
                                bytesTotal = totalBlocks.toLong().coerceAtLeast(1L),
                                startNs = startNs,
                                phaseLabel = if (partIdx > 0) "FAT32-Splitting: Schreibe .wbf$partIdx" else "Schreibe WBFS-Blöcke ($blocksDone/$totalBlocks)",
                                status = if (partIdx > 0) DiscConversionStatus.SPLITTING else DiscConversionStatus.CONVERTING,
                                emit = emit,
                                overrideWrittenBytesForSpeed = bytesWritten,
                            )
                        },
                    )
                }
                val partLabel = if (result.partCount > 1) "${result.partCount} Teile (FAT32-Split)" else primaryName
                val crcSuffix = result.crc32Value?.let { " · CRC32 ${it.toString(16).uppercase(Locale.US)}" } ?: ""
                val summary = "$partLabel · ${formatByteSize(result.totalBytesWritten)}$crcSuffix"
                emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.COMPLETED, 1f, summary))
                emitLog(LogLevel.SUCCESS, "${item.gameTitle} -> $summary", emit)
            }
        }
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

        when (options.targetFormat) {
            TargetFormat.ISO -> {
                val outName = "${primaryName.substringBeforeLast('.')}.iso"
                val crc32 = CRC32()
                val buf = ByteArray(256 * 1024)
                var pos = 0L
                openOutputStreamForPart(context, options.targetFolderUri, outName, 0).use { out ->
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
                            status = DiscConversionStatus.CONVERTING,
                            emit = emit,
                        )
                    }
                    out.flush()
                }
                val crcSuffix = if (options.verifyIntegrity) " · CRC32 ${crc32.value.toString(16).uppercase(Locale.US)}" else ""
                val summary = "$outName (${formatByteSize(pos)})$crcSuffix"
                emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.COMPLETED, 1f, summary))
                emitLog(LogLevel.SUCCESS, "${item.gameTitle} -> $summary", emit)
            }

            TargetFormat.WBFS -> {
                val partitions = WbfsCodec.readWiiPartitionTable { off, len ->
                    source.readExactAt(off, len)
                }
                val keptBlocks = WbfsCodec.computeKeptBlockIndices(
                    isoFileSize = isoSize,
                    partitions = partitions,
                    scrubUpdatePartition = options.scrubUpdatePartition,
                )
                val discHeader256 = source.readExactAt(0L, 0x100)
                val sink = SafSplitOutputSink(context, options.targetFolderUri, primaryName)
                var lastPartNotified = 0
                val result = sink.use {
                    WbfsCodec.writeWbfsContainer(
                        isoFileSize = isoSize,
                        discHeader256 = discHeader256,
                        keptBlockIndices = keptBlocks,
                        enableFat32Split = options.enableFat32Split,
                        verifyCrc32 = options.verifyIntegrity,
                        readBlock = { blockIdx, blockSize ->
                            coroutineContext.ensureActive()
                            val off = blockIdx.toLong() * blockSize
                            val len = minOf(blockSize.toLong(), isoSize - off).toInt().coerceAtLeast(0)
                            if (len == 0) ByteArray(blockSize) else source.readExactAt(off, len)
                        },
                        sink = sink,
                        onProgress = { blocksDone, totalBlocks, partIdx, bytesWritten ->
                            if (partIdx > lastPartNotified) {
                                lastPartNotified = partIdx
                                emitLog(
                                    LogLevel.WARNING,
                                    "${item.gameId}: 4-GiB FAT32-Grenze erreicht -> schreibe Segment .wbf$partIdx",
                                    emit,
                                )
                            }
                            emitProgress(
                                item = item,
                                index = index,
                                total = total,
                                bytesDone = blocksDone.toLong(),
                                bytesTotal = totalBlocks.toLong().coerceAtLeast(1L),
                                startNs = startNs,
                                phaseLabel = if (partIdx > 0) "FAT32-Splitting: Schreibe .wbf$partIdx" else "ISO -> WBFS ($blocksDone/$totalBlocks Blöcke)",
                                status = if (partIdx > 0) DiscConversionStatus.SPLITTING else DiscConversionStatus.CONVERTING,
                                emit = emit,
                                overrideWrittenBytesForSpeed = bytesWritten,
                            )
                        },
                    )
                }
                val partLabel = if (result.partCount > 1) "${result.partCount} Teile (FAT32-Split)" else primaryName
                val crcSuffix = result.crc32Value?.let { " · CRC32 ${it.toString(16).uppercase(Locale.US)}" } ?: ""
                val summary = "$partLabel · ${formatByteSize(result.totalBytesWritten)}$crcSuffix"
                emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.COMPLETED, 1f, summary))
                emitLog(LogLevel.SUCCESS, "${item.gameTitle} -> $summary", emit)
            }
        }
    }

    private suspend fun convertWbfsSource(
        context: Context,
        source: SeekableByteSource,
        item: WiiDiscItem,
        primaryName: String,
        index: Int,
        total: Int,
        options: ConversionOptions,
        emit: suspend (WorkerEvent) -> Unit,
    ) {
        val startNs = System.nanoTime()
        if (options.targetFormat == TargetFormat.ISO) {
            val outName = "${primaryName.substringBeforeLast('.')}.iso"
            val crc32 = CRC32()
            var writtenBytes = 0L
            val estimatedTotal = item.estimatedIsoBytes.coerceAtLeast(WiiDiscItem.WII_SINGLE_LAYER_ISO_BYTES)
            openOutputStreamForPart(context, options.targetFolderUri, outName, 0).use { out ->
                WbfsCodec.streamWbfsAsIso(partSources = listOf(source)) { _, bytes, len ->
                    coroutineContext.ensureActive()
                    out.write(bytes, 0, len)
                    if (options.verifyIntegrity) crc32.update(bytes, 0, len)
                    writtenBytes += len
                    emitProgress(
                        item = item,
                        index = index,
                        total = total,
                        bytesDone = writtenBytes,
                        bytesTotal = estimatedTotal,
                        startNs = startNs,
                        phaseLabel = "Rekonstruiere ISO aus WBFS-Sektoren",
                        status = DiscConversionStatus.CONVERTING,
                        emit = emit,
                    )
                }
                out.flush()
            }
            val crcSuffix = if (options.verifyIntegrity) " · CRC32 ${crc32.value.toString(16).uppercase(Locale.US)}" else ""
            val summary = "$outName (${formatByteSize(writtenBytes)})$crcSuffix"
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.COMPLETED, 1f, summary))
            emitLog(LogLevel.SUCCESS, "${item.gameTitle} -> $summary", emit)
        } else {
            // WBFS -> WBFS (e.g. re-split for FAT32)
            val sink = SafSplitOutputSink(context, options.targetFolderUri, primaryName)
            val buf = ByteArray(256 * 1024)
            var pos = 0L
            val splitSize = WiiDiscItem.FAT32_SPLIT_THRESHOLD_BYTES
            var partIndex = 0
            var currentPartBytes = 0L
            var outStream = sink.openNextPart(partIndex)
            val crc32 = CRC32()
            sink.use {
                while (pos < source.size) {
                    coroutineContext.ensureActive()
                    val read = source.readAt(pos, buf, 0, buf.size)
                    if (read <= 0) break
                    if (options.enableFat32Split && currentPartBytes + read > splitSize) {
                        outStream.flush()
                        outStream.close()
                        partIndex++
                        currentPartBytes = 0L
                        outStream = sink.openNextPart(partIndex)
                    }
                    outStream.write(buf, 0, read)
                    if (options.verifyIntegrity) crc32.update(buf, 0, read)
                    currentPartBytes += read
                    pos += read
                    emitProgress(
                        item = item,
                        index = index,
                        total = total,
                        bytesDone = pos,
                        bytesTotal = source.size,
                        startNs = startNs,
                        phaseLabel = if (partIndex > 0) "FAT32-Splitting: .wbf$partIndex" else "Exportiere WBFS",
                        status = if (partIndex > 0) DiscConversionStatus.SPLITTING else DiscConversionStatus.CONVERTING,
                        emit = emit,
                    )
                }
                outStream.flush()
                outStream.close()
            }
            val crcSuffix = if (options.verifyIntegrity) " · CRC32 ${crc32.value.toString(16).uppercase(Locale.US)}" else ""
            val summary = "$primaryName (${formatByteSize(pos)})$crcSuffix"
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.COMPLETED, 1f, summary))
            emitLog(LogLevel.SUCCESS, "${item.gameTitle} -> $summary", emit)
        }
    }

    private var lastProgressEmitNs = 0L

    private suspend fun emitProgress(
        item: WiiDiscItem,
        index: Int,
        total: Int,
        bytesDone: Long,
        bytesTotal: Long,
        startNs: Long,
        phaseLabel: String,
        status: DiscConversionStatus,
        emit: suspend (WorkerEvent) -> Unit,
        overrideWrittenBytesForSpeed: Long? = null,
    ) {
        val nowNs = System.nanoTime()
        val isTerminal = bytesDone >= bytesTotal
        if (!isTerminal && nowNs - lastProgressEmitNs < 120_000_000L) {
            return
        }
        lastProgressEmitNs = nowNs

        val progress = (bytesDone.toFloat() / bytesTotal.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
        val elapsedSec = ((nowNs - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
        val speedSourceBytes = overrideWrittenBytesForSpeed ?: bytesDone
        val speedMbSec = (speedSourceBytes / (1024.0 * 1024.0)) / elapsedSec
        val remainingUnits = (bytesTotal - bytesDone).coerceAtLeast(0L)
        val etaSec = if (progress > 0.01f && remainingUnits > 0L) {
            ((elapsedSec / progress) * (1.0 - progress)).roundToLong()
        } else 0L

        val overall = ((index + progress) / total.toFloat()).coerceIn(0f, 1f)
        emit(WorkerEvent.ItemStatusUpdated(item.id, status, progress))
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

    private inner class SafSplitOutputSink(
        private val context: Context,
        private val targetFolderUri: Uri?,
        private val primaryName: String,
    ) : WbfsCodec.SplitOutputSink {
        private val opened = mutableListOf<OutputStream>()

        override fun openNextPart(partIndex: Int): OutputStream {
            val stream = openOutputStreamForPart(context, targetFolderUri, primaryName, partIndex)
            opened.add(stream)
            return stream
        }

        override fun close() {
            opened.forEach { runCatching { it.close() } }
        }
    }

    private fun openOutputStreamForPart(
        context: Context,
        targetFolderUri: Uri?,
        baseName: String,
        partIndex: Int,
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
            val rawOut = context.contentResolver.openOutputStream(createdUri)
                ?: error("OutputStream für '$partFileName' nicht verfügbar.")
            return BufferedOutputStream(rawOut, 256 * 1024)
        }

        val exportDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "exports")
        if (!exportDir.exists()) exportDir.mkdirs()
        val outFile = File(exportDir, partFileName)
        return BufferedOutputStream(outFile.outputStream(), 256 * 1024)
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

        if (options.verifyIntegrity) {
            emit(WorkerEvent.ItemStatusUpdated(item.id, DiscConversionStatus.VERIFYING, 0.08f))
            emitLog(LogLevel.INFO, "${item.gameId}: [Vorschau] Prüfe RVZ-Header, SHA-1 & Zertifikat…", emit)
            delay(250)
            coroutineContext.ensureActive()
            emitLog(LogLevel.INFO, "${item.gameId}: [Vorschau] Integrität OK (${item.compressionInfo})", emit)
        }

        if (options.targetFormat == TargetFormat.WBFS && options.scrubUpdatePartition) {
            emitLog(
                LogLevel.INFO,
                "${item.gameId}: [Vorschau] Update-Partition (0x01) gescrubbt — nur Spielpartition behalten.",
                emit,
            )
        }

        val steps = 24
        for (step in 1..steps) {
            coroutineContext.ensureActive()
            val fraction = step.toFloat() / steps.toFloat()
            val speedMbSec = 132.0 + ((step * 17 + index * 11) % 30) - 10.0
            val bytesDone = (targetBytes * fraction).roundToLong()
            val remainingMb = ((targetBytes - bytesDone).coerceAtLeast(0L)) / (1024.0 * 1024.0)
            val etaSec = ((remainingMb / speedMbSec) * 0.10).roundToLong().coerceAtLeast(if (step < steps) 1L else 0L)

            val isSplittingPhase = willSplit && fraction > 0.56f
            val status = if (isSplittingPhase) DiscConversionStatus.SPLITTING else DiscConversionStatus.CONVERTING
            val phaseLabel = when {
                isSplittingPhase -> "FAT32-Splitting: Schreibe ${outputNames.last()} (> 4 GB)"
                options.targetFormat == TargetFormat.ISO -> "Dekomprimiere RVZ -> ISO 1:1 Abbild"
                else -> "Konvertiere Sparse-Blöcke -> WBFS"
            }

            if (willSplit && step == 14) {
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
            delay(65)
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
